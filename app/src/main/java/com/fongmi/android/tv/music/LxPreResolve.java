package com.fongmi.android.tv.music;

import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 洛雪中转链桥内预解析（升级版66 第 1 条）。
 * 洛雪脚本换链纯本地拼链，产出常是 php 中转端点（…/wy.php?id=…、…/share/ceshi/kw.php?…）：
 * 真正的音频地址要跟完重定向才知道，某些后端还会把分享页 HTML 当成最终响应。
 * 起播前先在桥里用应用 OkHttp 跟完整条链（只读响应头、不读体），拿到最终媒体地址再喂播放器，
 * 顺带把两跳重定向从播放器临界路径上拿掉。
 * 红线：任何探不到/探错（异常、超时、非 2xx、HTML 或不明类型）一律保留脚本原址原样返回，
 * 交播放器再试——绝不因预解析失败判歌曲死刑（慢源/怪源优先）。
 * 全部日志走 SpiderDebug 的 lx-resolve tag：平台、原始 host、每跳状态码、最终状态/类型/host、
 * 采用真链还是保留原址、耗时——真机靠这份日志钉中转链路。
 * 本类方法必须在后台线程调用（含网络）。
 */
public class LxPreResolve {

    public static final String TAG = "lx-resolve";

    /** 预解析的连接/读取超时（毫秒）：给足慢源，仍不许无限等。 */
    static final long TIMEOUT_MS = 15000;

    /** 桌面浏览器 UA：中转端点对客户端敏感，探链时按桌面浏览器口径出现（脚本自带 UA 时以脚本为准）。 */
    static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    /** 常见音/视频文件扩展名（小写、无点）：带这些扩展名的直链跳过预解析。 */
    private static final Set<String> MEDIA_EXTENSIONS = new HashSet<>(Arrays.asList(
            "mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "ape", "wma",
            "m3u8", "mp4", "m4v", "webm", "mkv", "ts", "mov"));

    private LxPreResolve() {
    }

    // ---------------------------------------------------------------
    // 纯函数判定（可单测）
    // ---------------------------------------------------------------

    /** URL 的路径部分（不含 query/fragment）；解析不了返回空串。 */
    public static String pathOf(String url) {
        if (url == null) return "";
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed != null) return parsed.encodedPath();
        String s = url;
        int scheme = s.indexOf("://");
        if (scheme >= 0) {
            int slash = s.indexOf('/', scheme + 3);
            s = slash >= 0 ? s.substring(slash) : "/";
        }
        int cut = s.length();
        int q = s.indexOf('?');
        if (q >= 0) cut = Math.min(cut, q);
        int f = s.indexOf('#');
        if (f >= 0) cut = Math.min(cut, f);
        return s.substring(0, cut);
    }

    /** 路径末段的文件扩展名（小写、无点）；末段没有扩展名返回空串。 */
    public static String extensionOf(String path) {
        if (path == null) return "";
        String segment = path;
        int slash = segment.lastIndexOf('/');
        if (slash >= 0) segment = segment.substring(slash + 1);
        int dot = segment.lastIndexOf('.');
        if (dot < 0 || dot == segment.length() - 1) return "";
        return segment.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** URL 路径带常见媒体扩展名（直链特征）。 */
    public static boolean hasMediaExtension(String url) {
        return MEDIA_EXTENSIONS.contains(extensionOf(pathOf(url)));
    }

    /**
     * 是否「解析端点形态」（需要预解析）：路径以 .php 结尾，或路径末段不带任何文件扩展名。
     * 带媒体扩展名的直链返回 false（跳过预解析）；其它带扩展名的路径（如 .html）不是直链特征，
     * 仍按端点处理——预解析探不到自然保留原址，不会误伤。
     */
    public static boolean isRelayEndpoint(String url) {
        String path = pathOf(url);
        if (path.toLowerCase(Locale.ROOT).endsWith(".php")) return true;
        String ext = extensionOf(path);
        if (ext.isEmpty()) return true;
        return !MEDIA_EXTENSIONS.contains(ext);
    }

    /** 预解析结论（升级版67 第 4 条）：media 为最终采用的地址；authRefusal 非空＝终点明回了授权类拒绝，其值是后端原话（如「未授权客户端」）。 */
    public static class Probe {
        public final MusicMedia media;
        public final String authRefusal;

        Probe(MusicMedia media, String authRefusal) {
            this.media = media;
            this.authRefusal = authRefusal == null ? "" : authRefusal;
        }

        public boolean isAuthRefused() {
            return !authRefusal.isEmpty();
        }
    }

    /**
     * 授权类拒绝定性（纯函数，可单测）：终点响应是否在明说「你没资格」。
     * 只认 JSON 报错体：HTTP 401/403 且 JSON 的 msg 带授权类措辞（或 JSON 自报 code 401/403）；
     * 或 HTTP 虽 200 但 JSON 自报 code 401/403 且 msg 带授权类措辞（咪咕那类 200+JSON 报错体）。
     * 命中返回后端 msg 原话，否则返回空串——普通网络失败/网页/空体一律不算，维持原口径。
     */
    public static String authRefusalOf(int code, String contentType, String body) {
        if (body == null || body.trim().isEmpty()) return "";
        com.google.gson.JsonObject json;
        try {
            com.google.gson.JsonElement parsed = com.google.gson.JsonParser.parseString(body.trim());
            if (parsed == null || !parsed.isJsonObject()) return "";
            json = parsed.getAsJsonObject();
        } catch (Exception e) {
            return "";
        }
        String msg = "";
        for (String key : new String[]{"msg", "message"}) {
            if (json.has(key) && json.get(key).isJsonPrimitive()) {
                msg = json.get(key).getAsString();
                if (msg != null && !msg.trim().isEmpty()) break;
                msg = "";
            }
        }
        if (msg == null || msg.trim().isEmpty()) return "";
        int jsonCode = -1;
        if (json.has("code") && json.get("code").isJsonPrimitive()) {
            try {
                jsonCode = json.get("code").getAsInt();
            } catch (Exception ignored) {
            }
        }
        String lower = msg.toLowerCase(Locale.ROOT);
        boolean authWords = msg.contains("未授权") || msg.contains("未登录") || msg.contains("未登陆")
                || msg.contains("签名") || lower.contains("unauthorized") || lower.contains("not authorized")
                || lower.contains("invalid signature") || lower.contains("not logged in");
        boolean httpAuth = code == 401 || code == 403;
        boolean jsonAuth = jsonCode == 401 || jsonCode == 403;
        if ((httpAuth || jsonAuth) && authWords) return msg.trim();
        return "";
    }

    /**
     * 预解析结果是否可采用为真链：最终响应 2xx，且
     * Content-Type 以 audio/ 或 video/ 开头、或为 application/octet-stream、或最终 URL 路径带媒体扩展名。
     * text/html 等页面型响应（分享页被当媒体的典型形态）在最终 URL 无媒体扩展名时判失败。
     */
    public static boolean isMediaResult(int code, String contentType, String finalUrl) {
        if (code < 200 || code >= 300) return false;
        String type = contentType == null ? "" : contentType;
        int semi = type.indexOf(';');
        if (semi >= 0) type = type.substring(0, semi);
        type = type.trim().toLowerCase(Locale.ROOT);
        if (type.startsWith("audio/") || type.startsWith("video/")) return true;
        if (type.equals("application/octet-stream")) return true;
        return hasMediaExtension(finalUrl);
    }

    // ---------------------------------------------------------------
    // 预解析动作（后台线程）
    // ---------------------------------------------------------------

    /**
     * 对 media 的地址做桥内预解析：端点形态才探；成功返回换上最终地址的新 MusicMedia
     * （quality/size/headers 沿用脚本原样），其余一切情况原样返回入参 media。
     */
    public static MusicMedia preResolve(String platform, MusicMedia media) {
        return preResolveDetailed(platform, media).media;
    }

    /** 同 preResolve，但把「终点明回授权类拒绝」这一事实一并带出（升级版67 第 4 条），供桥侧如实标注。 */
    public static Probe preResolveDetailed(String platform, MusicMedia media) {
        if (media == null || !media.isValid()) return new Probe(media, "");
        String url = media.getUrl();
        String host = hostOf(url);
        if (!isRelayEndpoint(url)) {
            if (SpiderDebug.isEnabled())
                SpiderDebug.log(TAG, "platform=%s host=%s 直链跳过预解析", platform, host);
            return new Probe(media, "");
        }
        long start = System.currentTimeMillis();
        if (SpiderDebug.isEnabled())
            SpiderDebug.log(TAG, "platform=%s 预解析开始 host=%s url=%s", platform, host, url);
        try {
            Request.Builder builder = new Request.Builder().url(url).get();
            boolean scriptUa = false;
            Map<String, String> headers = media.getHeaders();
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) continue;
                    if ("User-Agent".equalsIgnoreCase(entry.getKey())) scriptUa = true;
                    // r425：同 MusicFreeHost —— 剥离 Accept-Encoding（OkHttp 自带该头时不解压）
                    if ("Accept-Encoding".equalsIgnoreCase(entry.getKey())) continue;
                    builder.header(entry.getKey(), entry.getValue());
                }
            }
            if (!scriptUa) builder.header("User-Agent", DESKTOP_UA);
            OkHttpClient client = OkHttp.client(TIMEOUT_MS).newBuilder()
                    .addNetworkInterceptor(chain -> {
                        Response hop = chain.proceed(chain.request());
                        if (SpiderDebug.isEnabled())
                            SpiderDebug.log(TAG, "platform=%s hop status=%d host=%s", platform, hop.code(), hop.request().url().host());
                        return hop;
                    })
                    .build();
            // 媒体结果只读响应头不读体：拿到最终状态/类型/地址后即关（try-with-resources 关 body）。
            // 非媒体结果才多看一眼小段体（peek 不消费）：只为把授权类拒绝定性出来（升级版67 第 4 条），
            // 定性不改变「探不到就保留原址」的红线，结论由桥侧决定怎么呈现。
            try (Response response = client.newCall(builder.build()).execute()) {
                int code = response.code();
                String contentType = response.header("Content-Type");
                String finalUrl = response.request().url().toString();
                long cost = System.currentTimeMillis() - start;
                boolean adopt = isMediaResult(code, contentType, finalUrl);
                String refusal = "";
                if (!adopt) {
                    try {
                        refusal = authRefusalOf(code, contentType, response.peekBody(4096).string());
                    } catch (Exception ignored) {
                    }
                }
                if (SpiderDebug.isEnabled())
                    SpiderDebug.log(TAG, "platform=%s 预解析完成 status=%d type=%s finalHost=%s 采用=%s 耗时=%dms%s",
                            platform, code, contentType, hostOf(finalUrl), adopt ? "真链" : "保留原址", cost,
                            refusal.isEmpty() ? "" : " 授权拒绝=" + refusal);
                if (!adopt) return new Probe(media, refusal);
                if (finalUrl.equals(url)) return new Probe(media, "");
                return new Probe(new MusicMedia(finalUrl, media.getQuality(), media.getSize(), media.getHeaders()), "");
            }
        } catch (Exception e) {
            long cost = System.currentTimeMillis() - start;
            if (SpiderDebug.isEnabled())
                SpiderDebug.log(TAG, "platform=%s 预解析失败保留原址 host=%s 耗时=%dms error=%s", platform, host, cost, e.getMessage());
            return new Probe(media, "");
        }
    }

    private static String hostOf(String url) {
        HttpUrl parsed = url == null ? null : HttpUrl.parse(url);
        return parsed == null ? "" : parsed.host();
    }
}
