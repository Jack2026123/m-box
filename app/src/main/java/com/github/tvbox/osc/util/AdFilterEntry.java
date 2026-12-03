package com.github.tvbox.osc.util;

import android.util.Base64;

import androidx.media3.common.MediaItem;

import com.fongmi.android.tv.setting.Setting;
import com.github.catvod.Proxy;

import java.net.URI;

/**
 * r156：去广入口。把 m3u8 播放地址改写成走本机过滤代理（127.0.0.1:Nano/adfilter），
 * 代理只改写清单文本、分片仍直连原 CDN，因此不影响播放头与 CDN 侧带宽。
 */
public final class AdFilterEntry {

    public static final String PATH = "/adfilter";
    private static final int FLAGS = Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING;

    private AdFilterEntry() {
    }

    public static MediaItem route(MediaItem item) {
        try {
            if (item == null || !Setting.isAdblock()) return item;
            if (item.localConfiguration == null || item.localConfiguration.uri == null) return item;
            String url = item.localConfiguration.uri.toString();
            if (!isFilterable(url) || url.contains(PATH + "?")) return item;
            String wrapped = wrap(url);
            if (wrapped == null) return item;
            return item.buildUpon().setUri(wrapped).build();
        } catch (Throwable e) {
            return item;
        }
    }

    /** r211：会吃掉一次性签名的 query 参数，命中任一即不交给去广代理。 */
    private static final String[] SIGN_PARAMS = {"time=", "token=", "sign=", "sig=", "auth=", "expire=", "exp=", "hash=", "hmac=", "nonce="};

    /**
     * r211：只有「静态清单文件」才交给去广代理。
     *
     * <p>接口型地址（/getM3u8、/m3u8/xxx、带 time/token/sign/hash 等一次性签名参数）一律不代理：
     * 这类链接往往只能用一次，代理先拉一遍就把签名用掉了，播放器随后拿到的是「链接失效」页面，
     * 表现为「这个源 Exo 播不了，换 mpv（不走去广代理）就能播」。</p>
     */
    public static boolean isFilterable(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            URI uri = URI.create(url);
            String path = uri.getPath();
            if (path == null) return false;
            if (!path.toLowerCase(java.util.Locale.US).endsWith(".m3u8")) return false;
            String query = uri.getQuery();
            if (query == null || query.isEmpty()) return true;
            String q = query.toLowerCase(java.util.Locale.US);
            for (String sign : SIGN_PARAMS) if (q.contains(sign)) return false;
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    public static boolean isM3u8(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            URI uri = URI.create(url);
            String path = uri.getPath();
            if (path != null && path.toLowerCase(java.util.Locale.US).contains(".m3u8")) return true;
        } catch (Throwable ignored) {
        }
        String lower = url.toLowerCase(java.util.Locale.US);
        return lower.contains(".m3u8");
    }

    public static String wrap(String url) {
        try {
            int port = Proxy.getPort();
            if (port <= 0 || url == null || url.isEmpty()) return null;
            String encoded = Base64.encodeToString(url.getBytes("UTF-8"), FLAGS);
            return "http://127.0.0.1:" + port + PATH + "?u=" + encoded;
        } catch (Throwable e) {
            return null;
        }
    }

    public static String unwrap(String encoded) {
        try {
            if (encoded == null || encoded.isEmpty()) return null;
            return new String(Base64.decode(encoded, FLAGS), "UTF-8");
        } catch (Throwable e) {
            return null;
        }
    }
}
