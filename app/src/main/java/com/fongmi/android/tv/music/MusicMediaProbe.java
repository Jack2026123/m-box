package com.fongmi.android.tv.music;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 播放直链可达性快检。
 *
 * 脚本返回 http(s) 地址只说明「脚本认为自己拿到了链」，不代表这条链此刻真能出声：
 * 直链可能已过期、被防盗链拦成一张 HTML、或返回 403/404。旧逻辑把这种地址当成成功，
 * 竞速就此收工，播放页显示「音源：谁」却永远 0:00。
 *
 * 这里在源线程里做一次极短的 Range 请求，只要响应头证明是音频流就放行；
 * HTML/JSON 错误页、非 2xx、超时都算这条源本轮没拿到可用链，竞速继续问下一个源。
 */
public final class MusicMediaProbe {

    private static final OkHttpClient CLIENT = com.github.catvod.net.OkHttp.client()
            .newBuilder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .callTimeout(3, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build();

    private MusicMediaProbe() {
    }

    public static boolean playable(MusicMedia media) {
        if (media == null) return false;
        String url = media.getUrl();
        if (url == null || url.isEmpty()) return false;
        // 本地文件/content:// 由播放器直接读，不需要网络探测。
        if (!url.startsWith("http://") && !url.startsWith("https://")) return true;
        try {
            Request.Builder builder = new Request.Builder().url(url);
            if (media.getHeaders() != null) {
                for (String key : media.getHeaders().keySet()) {
                    String value = media.getHeaders().get(key);
                    if (key != null && value != null) builder.header(key, value);
                }
            }
            // 只取响应头：服务端真要回整首也无所谓，close 掉即可。
            builder.header("Range", "bytes=0-2047");
            try (Response response = CLIENT.newCall(builder.build()).execute()) {
                int code = response.code();
                if (code != 200 && code != 206 && code != 204) return false;
                String type = response.header("Content-Type");
                if (type != null) {
                    String lower = type.toLowerCase(java.util.Locale.ROOT);
                    if (lower.contains("text/html") || lower.contains("application/json")
                            || lower.contains("text/xml")) return false;
                }
                return true;
            }
        } catch (Exception ignored) {
            return false;
        }
    }
}
