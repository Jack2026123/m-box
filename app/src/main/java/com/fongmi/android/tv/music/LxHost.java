package com.fongmi.android.tv.music;

import android.util.Log;

import com.github.catvod.net.OkHttp;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.whl.quickjs.wrapper.JSArray;
import com.whl.quickjs.wrapper.JSCallFunction;
import com.whl.quickjs.wrapper.JSFunction;
import com.whl.quickjs.wrapper.JSObject;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 洛雪脚本宿主：脚本原样执行（不改写、不反混淆），提供 globalThis.lx。
 * lx 结构按洛雪 UserApi：EVENT_NAMES（inited/request/updateAlert）、on/send、request 回调式 HTTP、
 * env（字符串，拼 User-Agent 用）、version、currentScriptInfo（脚本头部信息）、utils（crypto/buffer 尽力版）。
 * 另补一个同步 fetch（脚本若用全局 fetch，await 已决议 Promise 语义等价）。
 * 脚本只负责解析（musicUrl/lyric/pic 三个动作，没有搜索动作——这是洛雪接口本身的设计，见说明文档）。
 * 两点按真实洛雪行为对齐（否则野草类脚本在宿主里直接失败）：
 * utils.buffer 必须同时有 from 与 bufToString（野草取地址时用 bufToString 算请求头）；
 * lx.request 必须异步派发（真实洛雪的请求在 JS 让出后才真正发出，脚本常在同一次同步执行里
 * 先发请求、后补请求头；宿主若同步立即发出，补的请求头就赶不上那次请求）。
 */
public class LxHost extends JsMusicHost {

    private static final String TAG = "LxHost";

    // ===== r440：JS 侧最小 timer =====
    // whl QuickJS 包装本身不带 setTimeout/clearTimeout，而洛雪脚本的换链竞速依赖它——
    // 真机日志实证："所有API均失败(320k) [... mobi.s:'setTimeout' is not defined]" → 切歌换链全失败。
    // MusicFreeHost 早已补过同样一段（见其字段注释），此处给洛雪宿主补齐。
    private java.util.concurrent.ScheduledExecutorService timerExecutor;
    private final java.util.concurrent.atomic.AtomicInteger nextTimerId = new java.util.concurrent.atomic.AtomicInteger(0);
    private final java.util.concurrent.ConcurrentHashMap<Integer, TimerEntry> timers = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile boolean timersShutdown;

    private static final class TimerEntry {
        final java.util.concurrent.ScheduledFuture<?> future;
        final com.whl.quickjs.wrapper.JSFunction func;

        TimerEntry(java.util.concurrent.ScheduledFuture<?> future, com.whl.quickjs.wrapper.JSFunction func) {
            this.future = future;
            this.func = func;
        }
    }

    private void shutdownTimers() {
        timersShutdown = true;
        for (TimerEntry entry : timers.values()) {
            if (entry.future != null) entry.future.cancel(false);
            if (entry.func != null) {
                try {
                    entry.func.release();
                } catch (Exception ignored) {
                }
            }
        }
        timers.clear();
        if (timerExecutor != null) timerExecutor.shutdownNow();
    }
    private static final Gson GSON = new GsonBuilder().create();

    /** inited 声明的源：源 id → {name, qualitys[]}。 */
    public static class LxSourceInfo {
        public String name = "";
        public java.util.List<String> qualitys = new java.util.ArrayList<>();
    }

    private final Map<String, JSFunction> handlers = new HashMap<>();
    private String initedJson = "";
    private final Map<String, LxSourceInfo> initedSources = new LinkedHashMap<>();
    private String updateAlert = "";

    /** 原样执行脚本；随后短暂等待 inited（同步脚本在 evaluate 内已发；异步脚本靠后续调用时补到）。必须在后台线程调用（含 1 秒等待）。 */
    public void load(String code, LxHeaderParser.Header header) throws Exception {
        createContext();
        registerFetchPrimitive();
        buildLxObject(code, header);
        evaluate(code);
        waitForInited();
    }

    /** inited 已声明的源（未收到 inited 时为空，解析仍可按 handler 直调）。 */
    public Map<String, LxSourceInfo> getInitedSources() {
        return initedSources;
    }

    /** 脚本是否注册了 request handler（未发 inited 的脚本靠它判断是否兜底覆盖平台）。 */
    public boolean hasRequestHandler() {
        return handlers.containsKey("request");
    }

    public String getUpdateAlert() {
        return updateAlert;
    }

    /**
     * 调 request handler 取原始结果。
     *
     * @param source   洛雪源 id（kw/kg/tx/wy/mg/local）
     * @param action   musicUrl / lyric / pic
     * @param musicInfo 歌曲信息 JSON（songmid/hash 等平台 id + 标题/歌手/专辑）
     * @param type     音质档位（musicUrl 时用，如 128k/320k/flac；其它动作可为空）
     * @return 原始结果：字符串原样返回；对象返回 JSON 字符串；无结果返回空串（各动作的字段解析由 LxScript 做）
     */
    public String requestRaw(String source, String action, String musicInfoJson, String type) throws Exception {
        return requestRaw(source, action, musicInfoJson, type, 0);
    }

    /** 同上；timeoutSeconds 大于 0 时本次调用最多等这么久（取词/取图用短预算，别占着脚本锁）。 */
    public String requestRaw(String source, String action, String musicInfoJson, String type, long timeoutSeconds) throws Exception {
        JSFunction handler = handlers.get("request");
        if (handler == null) throw new Exception("lx request handler 未注册");
        JsonObject event = new JsonObject();
        event.addProperty("source", source);
        event.addProperty("action", action);
        JsonObject info = new JsonObject();
        try {
            JsonElement musicInfo = JsonParser.parseString(musicInfoJson);
            info.add("musicInfo", musicInfo);
        } catch (Exception e) {
            info.addProperty("musicInfo", musicInfoJson);
        }
        if (type != null) info.addProperty("type", type);
        event.add("info", info);
        JSObject eventObj = parseJson(GSON.toJson(event));
        Object result = callFunctionKept(timeoutSeconds, handler, eventObj);
        if (result == null) return "";
        if (result instanceof String) return (String) result;
        if (result instanceof Number || result instanceof Boolean) return String.valueOf(result);
        return stringifyOnJsThread(result);
    }

    private void waitForInited() {
        // 升级版66 第 8 条：轮询粒度 200ms→50ms（上限仍 1 秒），脚本早声明 inited 就早放行，不再白等一整格。
        for (int i = 0; i < 20 && initedJson.isEmpty(); i++) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private void buildLxObject(String code, LxHeaderParser.Header header) throws Exception {
        submit(() -> {
            JSObject lx = ctx.createNewJSObject();
            JSObject eventNames = ctx.createNewJSObject();
            eventNames.setProperty("inited", "inited");
            eventNames.setProperty("request", "request");
            eventNames.setProperty("updateAlert", "updateAlert");
            lx.setProperty("EVENT_NAMES", eventNames);
            lx.setProperty("env", "mobile");
            lx.setProperty("version", "2.0.0");
            JsonObject info = new JsonObject();
            info.addProperty("name", header.name);
            info.addProperty("version", header.version);
            info.addProperty("description", header.description);
            info.addProperty("author", header.author);
            // 与官方对齐：currentScriptInfo 总是带 homepage 与 rawScript（脚本全文）两键；
            // 野草读 rawScript，但缺失不影响网易取地址——补齐只是对齐，不依赖它。
            info.addProperty("homepage", header.homepage == null ? "" : header.homepage);
            info.addProperty("rawScript", code == null ? "" : code);
            lx.setProperty("currentScriptInfo", (JSObject) ctx.parse(GSON.toJson(info)));
            lx.setProperty("on", (JSCallFunction) args -> {
                try {
                    if (args != null && args.length >= 2 && args[1] instanceof JSFunction) {
                        JSFunction old = handlers.put(String.valueOf(args[0]), (JSFunction) args[1]);
                        if (old != null) old.release();
                    }
                } catch (Exception e) {
                    Log.w(TAG, "lx.on failed", e);
                }
                return null;
            });
            lx.setProperty("send", (JSCallFunction) args -> {
                try {
                    String event = args != null && args.length > 0 ? String.valueOf(args[0]) : "";
                    if ("inited".equals(event) && args.length > 1) {
                        String json = stringifyDirect(args[1]);
                        initedJson = json;
                        parseInited(json);
                    } else if ("updateAlert".equals(event) && args.length > 1) {
                        updateAlert = String.valueOf(args[1]);
                    }
                } catch (Exception e) {
                    Log.w(TAG, "lx.send failed", e);
                }
                return null;
            });
            lx.setProperty("request", (JSCallFunction) args -> {
                try {
                    return lxRequest(args);
                } catch (Exception e) {
                    Log.w(TAG, "lx.request failed", e);
                    return null;
                }
            });
            lx.setProperty("utils", buildUtils());
            ctx.getGlobalObject().setProperty("lx", lx);

            // r440：补齐 JS timer（洛雪换链竞速依赖）
            JSObject jsGlobal = ctx.getGlobalObject();
            jsGlobal.setProperty("setTimeout", (com.whl.quickjs.wrapper.JSCallFunction) args -> {
                if (args == null || args.length == 0 || !(args[0] instanceof com.whl.quickjs.wrapper.JSFunction)) return 0;
                if (timersShutdown) return 0;
                final com.whl.quickjs.wrapper.JSFunction func = (com.whl.quickjs.wrapper.JSFunction) args[0];
                final Object[] callArgs = new Object[Math.max(0, args.length - 2)];
                if (args.length > 2) System.arraycopy(args, 2, callArgs, 0, callArgs.length);
                int delay = 0;
                try {
                    delay = args.length > 1 && args[1] instanceof Number ? ((Number) args[1]).intValue() : 0;
                } catch (Throwable ignored) {
                }
                final int id = nextTimerId.incrementAndGet();
                if (timerExecutor == null || timerExecutor.isShutdown()) {
                    timerExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                        Thread t = new Thread(r, "lx-js-timer");
                        t.setDaemon(true);
                        return t;
                    });
                }
                java.util.concurrent.ScheduledFuture<?> future = timerExecutor.schedule(() -> {
                    timers.remove(id);
                    if (timersShutdown) {
                        try {
                            func.release();
                        } catch (Exception ignored) {
                        }
                        return;
                    }
                    try {
                        submit(() -> {
                            try {
                                func.call(callArgs);
                            } finally {
                                try {
                                    func.release();
                                } catch (Exception ignored) {
                                }
                            }
                            return null;
                        });
                    } catch (Exception ignored) {
                        try {
                            func.release();
                        } catch (Exception ignored2) {
                        }
                    }
                }, Math.max(0, delay), java.util.concurrent.TimeUnit.MILLISECONDS);
                timers.put(id, new TimerEntry(future, func));
                return id;
            });
            jsGlobal.setProperty("clearTimeout", (com.whl.quickjs.wrapper.JSCallFunction) args -> {
                if (args == null || args.length == 0 || args[0] == null) return null;
                int id;
                try {
                    id = args[0] instanceof Number ? ((Number) args[0]).intValue() : Integer.parseInt(String.valueOf(args[0]));
                } catch (Exception e) {
                    return null;
                }
                TimerEntry entry = timers.remove(id);
                if (entry != null) {
                    if (entry.future != null) entry.future.cancel(false);
                    if (entry.func != null) {
                        try {
                            entry.func.release();
                        } catch (Exception ignored) {
                        }
                    }
                }
                return null;
            });
            com.github.catvod.crawler.DebugLogStore.add("music", "[r440] LxHost 已注入 setTimeout/clearTimeout");
            // 全局 fetch（同步版，await 已决议 Promise 语义等价）
            ctx.evaluate("globalThis.fetch = function (url, opts) {"
                    + "var r = JSON.parse(__fuzi_fetchSync(url, opts ? JSON.stringify(opts) : '{}'));"
                    + "if (r.error) return Promise.reject(new Error(r.error));"
                    + "return Promise.resolve({ok: r.status >= 200 && r.status < 300, status: r.status, headers: r.headers || {},"
                    + " text: function () { return Promise.resolve(r.body); },"
                    + " json: function () { return Promise.resolve(JSON.parse(r.body)); }});"
                    + "};");
            return null;
        }).get();
    }

    /** 在 JS 线程内直接 stringify（调用方保证已在 JS 线程；跨线程调用请用 JsMusicHost.stringifyOnJsThread）。 */
    private String stringifyDirect(Object value) {
        try {
            JSObject global = ctx.getGlobalObject();
            JSFunction fn = global.getJSFunction("__fuzi_json");
            if (fn == null) return "";
            try {
                Object result = fn.call(value);
                return result == null ? "" : String.valueOf(result);
            } finally {
                fn.release();
            }
        } catch (Exception e) {
            return "";
        }
    }

    private void parseInited(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            if (!obj.has("sources") || !obj.get("sources").isJsonObject()) return;
            JsonObject sources = obj.getAsJsonObject("sources");
            for (Map.Entry<String, JsonElement> entry : sources.entrySet()) {
                LxSourceInfo info = new LxSourceInfo();
                if (entry.getValue().isJsonObject()) {
                    JsonObject s = entry.getValue().getAsJsonObject();
                    if (s.has("name")) info.name = s.get("name").getAsString();
                    if (s.has("qualitys") && s.get("qualitys").isJsonArray()) {
                        for (JsonElement q : s.getAsJsonArray("qualitys")) info.qualitys.add(q.getAsString());
                    }
                }
                initedSources.put(entry.getKey(), info);
            }
        } catch (Exception e) {
            Log.w(TAG, "parse inited failed", e);
        }
    }

    private void registerFetchPrimitive() throws Exception {
        submit(() -> {
            JSObject global = ctx.getGlobalObject();
            global.setProperty("__fuzi_fetchSync", (JSCallFunction) args -> fetchSync(args));
            return null;
        }).get();
        // __fuzi_json 用 JS 原生 JSON.stringify 实现（不依赖 wrapper 是否给 JSObject 提供 stringify 方法）
        evaluate("globalThis.__fuzi_json = function (v) { try { return JSON.stringify(v); } catch (e) { return ''; } };");
    }

    /**
     * lx.request 回调式 HTTP（回调 (err, response)，response.body 为解析后 JSON 或原串）。
     * 派发是异步的：只记下请求，真正发出放在本次 JS 执行完成之后——与真实洛雪一致，
     * 脚本在同一次同步执行里后补的请求头（如野草的 tag）才能赶上这次请求。
     * 回调仍在单线程 executor（即 JS 线程）内执行，脚本的 Promise 等待逻辑不受影响。
     */
    private Object lxRequest(Object[] args) throws Exception {
        String url = args != null && args.length > 0 ? String.valueOf(args[0]) : "";
        JSObject options = null;
        JSFunction callback = null;
        if (args != null && args.length >= 3 && args[1] instanceof JSObject && args[2] instanceof JSFunction) {
            options = (JSObject) args[1];
            callback = (JSFunction) args[2];
        } else if (args != null && args.length >= 2 && args[1] instanceof JSFunction) {
            callback = (JSFunction) args[1];
        }
        if (callback == null) return null;
        final JSObject opts = options;
        final JSFunction cb = callback;
        submit(() -> {
            try {
                // 已在 JS 线程内：直接 stringify，绝不能再走 submit().get()（单线程 executor 会死锁）。
                String optionsJson = opts == null ? "{}" : stringifyDirect(opts);
                String resultJson = fetchSync(new Object[]{url, optionsJson});
                JsonObject result = JsonParser.parseString(resultJson).getAsJsonObject();
                if (result.has("error")) {
                    cb.call(result.get("error").getAsString(), null);
                } else {
                    String body = result.has("body") ? result.get("body").getAsString() : "";
                    JSObject response = ctx.createNewJSObject();
                    try {
                        response.setProperty("body", (JSObject) ctx.parse(body));
                    } catch (Exception e) {
                        response.setProperty("body", body);
                    }
                    response.setProperty("statusCode", result.has("status") ? result.get("status").getAsInt() : 0);
                    // 与官方回调对齐：响应头与状态文本也透传给脚本（此前全部丢弃；
                    // 若后端某步依赖前序响应头如 cookie，丢弃即断链）。
                    if (result.has("headers") && result.get("headers").isJsonObject()) {
                        try {
                            response.setProperty("headers", (JSObject) ctx.parse(GSON.toJson(result.getAsJsonObject("headers"))));
                        } catch (Exception ignored) {
                        }
                    }
                    if (result.has("message")) {
                        response.setProperty("statusMessage", result.get("message").getAsString());
                    }
                    cb.call(null, response);
                }
            } catch (Exception e) {
                try {
                    cb.call(String.valueOf(e.getMessage()), null);
                } catch (Exception ignored) {
                }
            } finally {
                try {
                    cb.release();
                } catch (Exception ignored) {
                }
                if (opts != null) {
                    try {
                        opts.release();
                    } catch (Exception ignored) {
                    }
                }
            }
            return null;
        });
        return null;
    }

    private String fetchSync(Object[] args) {
        try {
            String url = args != null && args.length > 0 ? String.valueOf(args[0]) : "";
            String optsJson = args != null && args.length > 1 ? String.valueOf(args[1]) : "{}";
            JsonObject opts = JsonParser.parseString(optsJson).getAsJsonObject();
            String method = opts.has("method") ? opts.get("method").getAsString() : "GET";
            String body = opts.has("body") ? opts.get("body").getAsString() : "";
            Request.Builder builder = new Request.Builder().url(url);
            if (opts.has("headers") && opts.get("headers").isJsonObject()) {
                JsonObject headers = opts.getAsJsonObject("headers");
                for (Map.Entry<String, JsonElement> entry : headers.entrySet()) {
                    // r425：同 MusicFreeHost —— 剥离 Accept-Encoding，否则 OkHttp 不解压 gzip，响应体乱码
                    if ("Accept-Encoding".equalsIgnoreCase(entry.getKey())) continue;
                    builder.header(entry.getKey(), entry.getValue().getAsString());
                }
            }
            if ("GET".equalsIgnoreCase(method)) {
                builder.get();
            } else {
                builder.method(method.toUpperCase(), RequestBody.create(body, MediaType.parse("application/json")));
            }
            try (Response res = OkHttp.client(15000).newCall(builder.build()).execute()) {
                String text = res.body() == null ? "" : res.body().string();
                JsonObject out = new JsonObject();
                out.addProperty("status", res.code());
                out.addProperty("message", res.message() == null ? "" : res.message());
                out.addProperty("body", text);
                Map<String, String> headers = new HashMap<>();
                for (String name : res.headers().names()) headers.put(name, res.header(name, ""));
                out.add("headers", GSON.toJsonTree(headers));
                return GSON.toJson(out);
            }
        } catch (Exception e) {
            JsonObject out = new JsonObject();
            out.addProperty("error", String.valueOf(e.getMessage()));
            return GSON.toJson(out);
        }
    }

    /**
     * utils 尽力版：crypto（md5/sha256 字符串→hex）与 buffer（from/bufToString/toString）。
     * buffer 用纯 JS 实现（JS 线程内求值）：from 返回 {bytes, length, toString}，
     * bufToString(buf, enc) 按 hex/base64/utf8 转回字符串——野草取地址时同时用两者，
     * 只有 from 没有 bufToString 时其取地址会直接抛“不是函数”而失败。
     * JS 求值失败时退回只有 from 的旧版（不比原来差）。
     */
    private static final String JS_BUFFER_FACTORY =
            "(function(){"
            + "function utf8Encode(s){var o=[],i=0,c,c2,cp;for(;i<s.length;i++){c=s.charCodeAt(i);"
            + "if(c<128)o.push(c);else if(c<2048)o.push(192|(c>>6),128|(c&63));"
            + "else if(c>=55296&&c<57344&&i+1<s.length){c2=s.charCodeAt(i+1);"
            + "if(c2>=56320&&c2<57344){cp=65536+((c-55296)<<10)+(c2-56320);"
            + "o.push(240|(cp>>18),128|((cp>>12)&63),128|((cp>>6)&63),128|(cp&63));i++;}"
            + "else o.push(224|(c>>12),128|((c>>6)&63),128|(c&63));}"
            + "else o.push(224|(c>>12),128|((c>>6)&63),128|(c&63));}return o;}"
            + "function utf8Decode(b){var s='',i=0,x;while(i<b.length){x=b[i++];"
            + "if(x<128)s+=String.fromCharCode(x);"
            + "else if((x&224)===192)s+=String.fromCharCode(((x&31)<<6)|(b[i++]&63));"
            + "else if((x&240)===224)s+=String.fromCharCode(((x&15)<<12)|((b[i++]&63)<<6)|(b[i++]&63));"
            + "else{var cp=((x&7)<<18)|((b[i++]&63)<<12)|((b[i++]&63)<<6)|(b[i++]&63);cp-=65536;"
            + "s+=String.fromCharCode(55296+(cp>>10),56320+(cp&1023));}}return s;}"
            + "var H='0123456789abcdef';"
            + "function hexEncode(b){var s='';for(var i=0;i<b.length;i++)s+=H[b[i]>>4]+H[b[i]&15];return s;}"
            + "function hexDecode(h){var o=[];for(var i=0;i+1<h.length;i+=2)o.push(parseInt(h.substr(i,2),16));return o;}"
            + "var B64='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';"
            + "function b64Encode(b){var s='';for(var i=0;i<b.length;i+=3){"
            + "var n=(b[i]<<16)|((i+1<b.length?b[i+1]:0)<<8)|(i+2<b.length?b[i+2]:0);"
            + "s+=B64[(n>>18)&63]+B64[(n>>12)&63]+(i+1<b.length?B64[(n>>6)&63]:'=')+(i+2<b.length?B64[n&63]:'=');}return s;}"
            + "function b64Decode(s){var o=[];var clean=s.replace(/[^A-Za-z0-9+/=]/g,'');"
            + "for(var i=0;i<clean.length;i+=4){var v0=B64.indexOf(clean[i]),v1=B64.indexOf(clean[i+1]),"
            + "v2=clean[i+2]==='='?-1:B64.indexOf(clean[i+2]),v3=clean[i+3]==='='?-1:B64.indexOf(clean[i+3]);"
            + "o.push((v0<<2)|(v1>>4));if(v2>=0)o.push(((v1&15)<<4)|(v2>>2));if(v3>=0)o.push(((v2&3)<<6)|v3);}return o;}"
            + "function bytesOf(buf){if(!buf)return [];if(buf.bytes)return buf.bytes;"
            + "if(typeof buf==='string')return utf8Encode(buf);"
            + "if(buf.length!==undefined){var o=[];for(var i=0;i<buf.length;i++)o.push(buf[i]&255);return o;}return [];}"
            + "function bufToString(buf,enc){var b=bytesOf(buf);"
            + "if(enc==='hex')return hexEncode(b);if(enc==='base64')return b64Encode(b);return utf8Decode(b);}"
            + "function makeBuf(bytes){return {bytes:bytes,length:bytes.length,"
            + "toString:function(enc){return bufToString(this,enc);}};}"
            + "function from(data,enc){var bytes;if(typeof data==='string'){"
            + "if(enc==='hex')bytes=hexDecode(data);else if(enc==='base64')bytes=b64Decode(data);else bytes=utf8Encode(data);}"
            + "else bytes=bytesOf(data);return makeBuf(bytes);}"
            + "return {from:from,bufToString:bufToString};})()";

    private JSObject buildUtils() throws Exception {
        JSObject utils = ctx.createNewJSObject();
        JSObject crypto = ctx.createNewJSObject();
        crypto.setProperty("md5", (JSCallFunction) args -> {
            try {
                String input = args != null && args.length > 0 ? String.valueOf(args[0]) : "";
                return MusicCrypto.md5Hex(MusicCrypto.bytesToHex(input.getBytes("UTF-8")));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        crypto.setProperty("sha256", (JSCallFunction) args -> {
            try {
                String input = args != null && args.length > 0 ? String.valueOf(args[0]) : "";
                return MusicCrypto.sha256Hex(MusicCrypto.bytesToHex(input.getBytes("UTF-8")));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        utils.setProperty("crypto", crypto);
        JSObject buffer = null;
        try {
            Object evaluated = ctx.evaluate(JS_BUFFER_FACTORY);
            if (evaluated instanceof JSObject) buffer = (JSObject) evaluated;
        } catch (Exception e) {
            Log.w(TAG, "js buffer failed, fallback to from-only", e);
        }
        if (buffer == null) {
            buffer = ctx.createNewJSObject();
            buffer.setProperty("from", (JSCallFunction) args -> {
                try {
                    String data = args != null && args.length > 0 ? String.valueOf(args[0]) : "";
                    String enc = args != null && args.length > 1 ? String.valueOf(args[1]) : "utf8";
                    byte[] bytes;
                    if ("hex".equalsIgnoreCase(enc)) bytes = MusicCrypto.hexToBytes(data);
                    else if ("base64".equalsIgnoreCase(enc)) bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT);
                    else bytes = data.getBytes("UTF-8");
                    JSObject buf = ctx.createNewJSObject();
                    JSArray arr = ctx.createNewJSArray();
                    for (int i = 0; i < bytes.length; i++) arr.set((int) bytes[i], i);
                    buf.setProperty("bytes", arr);
                    buf.setProperty("length", bytes.length);
                    final byte[] held = bytes;
                    buf.setProperty("toString", (JSCallFunction) toArgs -> {
                        try {
                            String e = toArgs != null && toArgs.length > 0 ? String.valueOf(toArgs[0]) : "utf8";
                            if ("hex".equalsIgnoreCase(e)) return MusicCrypto.bytesToHex(held);
                            if ("base64".equalsIgnoreCase(e)) return android.util.Base64.encodeToString(held, android.util.Base64.NO_WRAP);
                            return new String(held, "UTF-8");
                        } catch (Exception ex) {
                            return "";
                        }
                    });
                    return buf;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
        utils.setProperty("buffer", buffer);
        return utils;
    }

    @Override
    public void destroy() {
        for (JSFunction fn : handlers.values()) {
            try {
                fn.release();
            } catch (Exception ignored) {
            }
        }
        handlers.clear();
        super.destroy();
    }
}
