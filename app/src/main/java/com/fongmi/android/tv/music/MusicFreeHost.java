package com.fongmi.android.tv.music;

import android.util.Log;

import com.github.catvod.net.OkHttp;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.whl.quickjs.wrapper.JSArray;
import com.whl.quickjs.wrapper.JSCallFunction;
import com.whl.quickjs.wrapper.JSFunction;
import com.whl.quickjs.wrapper.JSObject;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * MusicFree 插件宿主：给插件提供 require 白名单（axios/crypto-js/qs/big-integer/dayjs/he/cheerio）与 env，
 * 插件代码原样执行（CommonJS：module.exports / exports），搜歌/取地址/取歌词走统一翻译层。
 * 未知 require 模块返回空对象并记日志（插件后续调用失败时记为源错误，不会崩入口页）。
 */
public class MusicFreeHost extends JsMusicHost {

    private static final String TAG = "MusicFreeHost";
    private static final Gson GSON = new GsonBuilder().create();

    private JSObject exports;
    private String platform = "";
    private String version = "";
    private String name = "";

    /** r427：本实例对应的音乐源（用于读取它自己的用户变量，如 cookie/token）。 */
    private MusicSource source;

    public void setSource(MusicSource source) {
        this.source = source;
    }

    /**
     * 最小 timer（升级版75 P0）：whl QuickJS 包装本身不带 setTimeout（单测
     * Upgrade75MfEngineTest.wrapperHasNoSetTimeoutByDefault 锁定），酷狗 search
     * 直接因此抛错、网易/QQ 取链竞速同样依赖。只补 setTimeout/clearTimeout，不补
     * setInterval。回调一律经宿主工作队列在 JS 线程上跑（JS 值不许跨线程碰）；
     * 到期后由调度线程 submit 进队列，工作线程等 Promise 时边等边泵，竞速 Promise
     * 能正常兑现；超时仍受宿主 30 秒总预算管。
     */
    private ScheduledExecutorService timerExecutor;
    private final AtomicInteger nextTimerId = new AtomicInteger(0);
    private final ConcurrentHashMap<Integer, TimerEntry> timers = new ConcurrentHashMap<>();
    private volatile boolean timersShutdown;

    private static class TimerEntry {
        final ScheduledFuture<?> future;
        final JSFunction func;

        TimerEntry(ScheduledFuture<?> future, JSFunction func) {
            this.future = future;
            this.func = func;
        }
    }

    @Override
    public void destroy() {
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
        super.destroy();
    }

    /** 加载插件代码（原样执行），并读出 platform/version/name（name 为 exports 自报名）。 */
    public void load(String code) throws Exception {
        createContext();
        registerPrimitives();
        evaluate(MusicFreePrelude.CODE);
        registerRequire();
        evaluate("var module = {exports: {}}; var exports = module.exports;\n" + code);
        exports = (JSObject) submit(() -> {
            JSObject module = (JSObject) ctx.getProperty(ctx.getGlobalObject(), "module");
            return ctx.getProperty(module, "exports");
        }).get();
        // Parcel 打包的插件只导出 default（如小秋音乐）：default 带 search 时以它为准
        exports = (JSObject) submit(() -> {
            try {
                JSObject def = exports.getJSObject("default");
                if (def != null && def.getJSFunction("search") != null) return def;
            } catch (Exception ignored) {
            }
            return exports;
        }).get();
        String metaJson = stringifyOnJsThread(exports);
        MusicFreeItemParser.Meta meta = MusicFreeItemParser.parseMeta(metaJson);
        platform = meta.platform;
        version = meta.version;
        name = meta.name;
    }

    public String getPlatform() {
        return platform;
    }

    public String getVersion() {
        return version;
    }

    public String getName() {
        return name;
    }

    public JSObject getExports() {
        return exports;
    }

    /** 调用插件导出函数（search/getMediaSource/getLyric 等），返回 JSON 字符串（Promise 已等到 settle）。 */
    public String callJson(String name, Object... args) throws Exception {
        Object result = callMethod(exports, name, args);
        if (result == null) return "";
        if (result instanceof String) return (String) result;
        if (result instanceof Number || result instanceof Boolean) return String.valueOf(result);
        return stringifyOnJsThread(result);
    }

    /** 插件是否导出指定函数。 */
    public boolean hasFunction(String name) throws Exception {
        return submit(() -> exports.getJSFunction(name) != null).get();
    }

    /**
     * 给 getMediaSource 入参的 qualities 数组补上字符串键属性。
     * MusicFree 现行格式里 qualities 是对象映射（{low: {size}, standard: {...}}），插件以 qualities[quality] 判档位；
     * 老格式则是字符串数组（以 includes 判档位）。数组本身再挂同名 true 属性后两种判法都成立，互不干扰。
     */
    public void decorateQualities(JSObject item, java.util.List<String> qualities) throws Exception {
        if (item == null || qualities == null) return;
        submit(() -> {
            JSArray array = item.getJSArray("qualities");
            if (array == null) return null;
            for (String quality : qualities) {
                if (quality != null && !quality.isEmpty()) array.setProperty(quality, true);
            }
            return null;
        }).get();
    }

    private void registerRequire() throws Exception {
        // 注意：require 回调本身就跑在 JS 线程内，必须直接碰 ctx，绝不能再 submit().get()（会自锁）。
        JSCallFunction requireFn = args -> {
            try {
                String name = args != null && args.length > 0 && args[0] != null ? String.valueOf(args[0]) : "";
                switch (name) {
                    case "axios":
                        return ctx.getProperty(ctx.getGlobalObject(), "__fuzi_axios");
                    case "crypto-js":
                        return ctx.getProperty(ctx.getGlobalObject(), "CryptoJS");
                    case "qs":
                        return ctx.getProperty(ctx.getGlobalObject(), "__fuzi_qs");
                    case "big-integer":
                        return ctx.getProperty(ctx.getGlobalObject(), "__fuzi_biginteger");
                    case "dayjs":
                        return ctx.getProperty(ctx.getGlobalObject(), "__fuzi_dayjs");
                    case "he":
                        return ctx.getProperty(ctx.getGlobalObject(), "__fuzi_he");
                    case "cheerio":
                        return ctx.getProperty(ctx.getGlobalObject(), "__fuzi_cheerio");
                    default:
                        Log.w(TAG, "unsupported require: " + name);
                        return ctx.createNewJSObject();
                }
            } catch (Exception e) {
                Log.w(TAG, "require failed", e);
                return null;
            }
        };
        submit(() -> {
            ctx.getGlobalObject().setProperty("require", requireFn);
            ctx.getGlobalObject().setProperty("env", getEnvObject());
            return null;
        }).get();
    }

    private JSObject getEnvObject() throws Exception {
        JSObject env = ctx.createNewJSObject();
        // r427：返回真实用户变量（cookie/token 等）。原实现永远返回空对象，
        // 导致「能搜到歌但取不到播放地址」—— MusicFree 插件取链普遍依赖这里的凭据。
        env.setProperty("getUserVariables", (JSCallFunction) args -> {
            try {
                JSObject vars = ctx.createNewJSObject();
                java.util.Map<String, String> saved = MusicSourceUserVars.get(source == null ? "" : source.getId());
                for (java.util.Map.Entry<String, String> entry : saved.entrySet()) {
                    vars.setProperty(entry.getKey(), entry.getValue());
                }
                return vars;
            } catch (Exception e) {
                return null;
            }
        });
        return env;
    }

    private void registerPrimitives() throws Exception {
        submit(() -> {
            JSObject global = ctx.getGlobalObject();
            global.setProperty("__fuzi_http", (JSCallFunction) args -> http(asString(args, 0)));
            global.setProperty("__fuzi_md5", (JSCallFunction) args -> {
                try {
                    return MusicCrypto.md5Hex(asString(args, 0));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            global.setProperty("__fuzi_sha256", (JSCallFunction) args -> {
                try {
                    return MusicCrypto.sha256Hex(asString(args, 0));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            global.setProperty("__fuzi_hmac", (JSCallFunction) args -> {
                try {
                    return MusicCrypto.hmacSha256Hex(asString(args, 0), asString(args, 1));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            global.setProperty("__fuzi_aes", (JSCallFunction) args -> {
                try {
                    return MusicCrypto.aesHex(asString(args, 0), "enc".equals(asString(args, 1)), asString(args, 2), asString(args, 3), asString(args, 4), asString(args, 5));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            global.setProperty("__fuzi_random", (JSCallFunction) args -> MusicCrypto.randomHex(asInt(args, 0, 8)));
            global.setProperty("__fuzi_bigint", (JSCallFunction) args -> {
                try {
                    String op = asString(args, 0);
                    switch (op) {
                        case "from":
                            return MusicCrypto.bigintFromBase(asString(args, 1), asInt(args, 4, 10));
                        case "to":
                            return MusicCrypto.bigintToBase(asString(args, 1), asInt(args, 4, 10));
                        case "modPow":
                            return MusicCrypto.bigintModPow(asString(args, 1), asString(args, 2), asString(args, 3));
                        case "add":
                            return new java.math.BigInteger(asString(args, 1)).add(new java.math.BigInteger(asString(args, 2))).toString(10);
                        case "sub":
                            return new java.math.BigInteger(asString(args, 1)).subtract(new java.math.BigInteger(asString(args, 2))).toString(10);
                        case "mul":
                            return new java.math.BigInteger(asString(args, 1)).multiply(new java.math.BigInteger(asString(args, 2))).toString(10);
                        case "pow":
                            return new java.math.BigInteger(asString(args, 1)).pow(asInt(args, 2, 0)).toString(10);
                        default:
                            throw new RuntimeException("unknown bigint op: " + op);
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            global.setProperty("__fuzi_log", (JSCallFunction) args -> {
                Log.d(TAG, asString(args, 0));
                return null;
            });
            // 最小 timer（升级版75 P0，见字段注释）：回调经工作队列在 JS 线程上执行。
            global.setProperty("setTimeout", (JSCallFunction) args -> {
                if (args == null || args.length == 0 || !(args[0] instanceof JSFunction)) return 0;
                if (timersShutdown) return 0;
                final JSFunction func = (JSFunction) args[0];
                final Object[] callArgs = new Object[Math.max(0, args.length - 2)];
                if (args.length > 2) System.arraycopy(args, 2, callArgs, 0, callArgs.length);
                int delay = Math.max(0, asInt(args, 1, 0));
                final int id = nextTimerId.incrementAndGet();
                if (timerExecutor == null || timerExecutor.isShutdown()) {
                    timerExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
                        Thread t = new Thread(r, "fuzi-js-timer");
                        t.setDaemon(true);
                        return t;
                    });
                }
                ScheduledFuture<?> future = timerExecutor.schedule(() -> {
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
                        } catch (Exception e2) {
                            // 忽略
                        }
                    }
                }, delay, TimeUnit.MILLISECONDS);
                timers.put(id, new TimerEntry(future, func));
                return id;
            });
            global.setProperty("clearTimeout", (JSCallFunction) args -> {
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
            // he / cheerio 原语（JS 包装层在 MusicFreePrelude；引擎在 MusicHe / MusicCheerio，均可单测）
            global.setProperty("__fuzi_he_decode", (JSCallFunction) args -> MusicHe.decode(asString(args, 0)));
            global.setProperty("__fuzi_he_encode", (JSCallFunction) args -> MusicHe.encode(asString(args, 0)));
            global.setProperty("__fuzi_cheerio_parse", (JSCallFunction) args -> String.valueOf(MusicCheerio.parse(asString(args, 0))));
            global.setProperty("__fuzi_cheerio_select", (JSCallFunction) args -> MusicCheerio.select(asLong(args, 0, -1), asString(args, 1), asString(args, 2)));
            global.setProperty("__fuzi_cheerio_text", (JSCallFunction) args -> MusicCheerio.text(asLong(args, 0, -1), asInt(args, 1, -1)));
            global.setProperty("__fuzi_cheerio_attr", (JSCallFunction) args -> MusicCheerio.attr(asLong(args, 0, -1), asInt(args, 1, -1), asString(args, 2)));
            return null;
        }).get();
    }

    private String http(String requestJson) {
        try {
            JsonObject req = JsonParser.parseString(requestJson).getAsJsonObject();
            String url = req.has("url") ? req.get("url").getAsString() : "";
            String method = req.has("method") ? req.get("method").getAsString() : "get";
            String data = req.has("data") ? req.get("data").getAsString() : "";
            Request.Builder builder = new Request.Builder().url(url);
            if (req.has("headers") && req.get("headers").isJsonObject()) {
                JsonObject headers = req.getAsJsonObject("headers");
                for (Map.Entry<String, com.google.gson.JsonElement> entry : headers.entrySet()) {
                    // r425：剥离插件自带的 Accept-Encoding —— OkHttp 仅在「自己添加」该头时才做透明 gzip 解压；
                    // 调用方自带该头会禁用解压，响应体变成 gzip 二进制，按 UTF-8 解码成乱码 → 插件 JSON.parse 失败
                    // → 搜索恒返回 0 条（实测：kugou.js/6yueting.js 自带该头 → 0 条；xiaoqiu.js 不带 → 20 条）。
                    if ("Accept-Encoding".equalsIgnoreCase(entry.getKey())) continue;
                    builder.header(entry.getKey(), entry.getValue().getAsString());
                }
            }
            if ("get".equalsIgnoreCase(method) || "delete".equalsIgnoreCase(method)) {
                builder.method(method.toUpperCase(), null);
            } else {
                String contentType = req.has("headers") && req.getAsJsonObject("headers").has("Content-Type")
                        ? req.getAsJsonObject("headers").get("Content-Type").getAsString() : "application/x-www-form-urlencoded";
                builder.method(method.toUpperCase(), RequestBody.create(data, MediaType.parse(contentType)));
            }
            try (Response res = OkHttp.client(15000).newCall(builder.build()).execute()) {
                // 升级版75：body 必须按字节取——插件可能用 responseType:'arraybuffer'
                // 探音频魔数（如 5sing 的 probeUrl）；string() 会把二进制按 UTF-8 有损解码，
                // 魔数字节会被替换成 U+FFFD 导致校验恒败。dataString 保持原有 UTF-8 文本语义，
                // 另附 dataHex 供 prelude 在 arraybuffer/blob 时无损还原字节。
                byte[] bytes = res.body() == null ? new byte[0] : res.body().bytes();
                String body = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
                Map<String, String> headers = new HashMap<>();
                for (String name : res.headers().names()) headers.put(name, res.header(name, ""));
                JsonObject out = new JsonObject();
                out.addProperty("status", res.code());
                out.addProperty("dataString", body);
                out.addProperty("dataHex", bytesToHex(bytes));
                out.add("headers", GSON.toJsonTree(headers));
                return GSON.toJson(out);
            }
        } catch (Exception e) {
            JsonObject out = new JsonObject();
            out.addProperty("status", 0);
            out.addProperty("dataString", "");
            out.addProperty("error", String.valueOf(e.getMessage()));
            return GSON.toJson(out);
        }
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        return sb.toString();
    }

    private static String asString(Object[] args, int index) {
        if (args == null || args.length <= index || args[index] == null) return "";
        return String.valueOf(args[index]);
    }

    private static int asInt(Object[] args, int index, int fallback) {
        if (args == null || args.length <= index || args[index] == null) return fallback;
        try {
            if (args[index] instanceof Number) return ((Number) args[index]).intValue();
            return (int) Double.parseDouble(String.valueOf(args[index]));
        } catch (Exception e) {
            return fallback;
        }
    }

    private static long asLong(Object[] args, int index, long fallback) {
        if (args == null || args.length <= index || args[index] == null) return fallback;
        try {
            if (args[index] instanceof Number) return ((Number) args[index]).longValue();
            return (long) Double.parseDouble(String.valueOf(args[index]));
        } catch (Exception e) {
            return fallback;
        }
    }
}
