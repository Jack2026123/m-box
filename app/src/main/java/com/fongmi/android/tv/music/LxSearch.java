package com.fongmi.android.tv.music;

import com.github.catvod.net.OkHttp;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 洛雪五家搜索门面（升级版65）：按平台分发到 LxKwSearch/LxKgSearch/LxTxSearch/LxWySearch/LxMgSearch，
 * 统一执行 HTTP（OkHttp）与重试（洛雪各家口径：kw/kg/wy/mg 最多 3 次，tx 请求层最多 5 次）。
 * 这一层是我们自己写的「洛雪 App 内置搜索 SDK」的等价物：洛雪脚本本身没有搜索动作，
 * 搜索永远由壳完成，脚本只在播放时按歌曲的平台原生编号换链。
 * 所有方法必须在后台线程调用（含网络）。
 */
public class LxSearch {

    /** 一个待发请求（纯数据，各平台 buildRequest 的产出，可单测）。 */
    public static class Req {
        public final String url;
        public final String body;
        public final String contentType;
        public final Map<String, String> headers = new LinkedHashMap<>();

        private Req(String url, String body, String contentType) {
            this.url = url;
            this.body = body;
            this.contentType = contentType;
        }

        public static Req get(String url) {
            return new Req(url, null, null);
        }

        public static Req post(String url, String body, String contentType) {
            return new Req(url, body, contentType);
        }

        public boolean isPost() {
            return body != null;
        }
    }

    private LxSearch() {
    }

    public static String urlEncode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return value == null ? "" : value;
        }
    }

    /** 平台默认页大小（洛雪各家 limit）。 */
    public static int limitOf(String platform) {
        switch (platform == null ? "" : platform) {
            case "kw":
                return LxSearchConstants.KW_LIMIT;
            case "kg":
                return LxSearchConstants.KG_LIMIT;
            case "tx":
                return LxSearchConstants.TX_LIMIT;
            case "wy":
                return LxSearchConstants.WY_LIMIT;
            case "mg":
                return LxSearchConstants.MG_LIMIT;
            default:
                return 30;
        }
    }

    private static int maxAttempts(String platform) {
        return "tx".equals(platform) ? 5 : 3;
    }

    /** 搜一页（带重试）；失败抛异常（人话化由调用方经 MusicErrorText 处理）。 */
    public static LxSearchPage searchPage(String platform, String keyword, int page, String seatSourceId) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < maxAttempts(platform); attempt++) {
            try {
                Req req = buildRequest(platform, keyword, page, limitOf(platform));
                String body = execute(req);
                return parse(platform, body, seatSourceId);
            } catch (Exception e) {
                last = e;
            }
        }
        throw last == null ? new Exception("lx search failed") : last;
    }

    /**
     * 收集一个平台的全部结果（混合/单席搜索用）：逐页拉到平台报的 total 拿满为止，
     * 页数上限 maxPages 防失控（洛雪 App 是懒分页，这里是聚合搜索才整表收集，口径不同但停止条件同样按真实 total）。
     */
    public static List<MusicSong> searchAll(String platform, String keyword, String seatSourceId, int maxPages) throws Exception {
        List<MusicSong> out = new ArrayList<>();
        int page = 1;
        int total = Integer.MAX_VALUE;
        while (out.size() < total && page <= maxPages) {
            LxSearchPage result = searchPage(platform, keyword, page, seatSourceId);
            total = result.total;
            if (result.songs.isEmpty()) break;
            out.addAll(result.songs);
            page++;
        }
        return out;
    }

    static Req buildRequest(String platform, String keyword, int page, int limit) throws Exception {
        switch (platform == null ? "" : platform) {
            case "kw":
                return LxKwSearch.buildRequest(keyword, page, limit);
            case "kg":
                return LxKgSearch.buildRequest(keyword, page, limit);
            case "tx":
                return LxTxSearch.buildRequest(keyword, page, limit);
            case "wy":
                return LxWySearch.buildRequest(keyword, page, limit);
            case "mg":
                return LxMgSearch.buildRequest(keyword, page, limit);
            default:
                throw new Exception("unknown lx platform " + platform);
        }
    }

    static LxSearchPage parse(String platform, String body, String seatSourceId) throws Exception {
        switch (platform == null ? "" : platform) {
            case "kw":
                return LxKwSearch.parse(body, seatSourceId);
            case "kg":
                return LxKgSearch.parse(body, seatSourceId);
            case "tx":
                return LxTxSearch.parse(body, seatSourceId);
            case "wy":
                return LxWySearch.parse(body, seatSourceId);
            case "mg":
                return LxMgSearch.parse(body, seatSourceId);
            default:
                throw new Exception("unknown lx platform " + platform);
        }
    }

    private static String execute(Req req) throws Exception {
        Request.Builder builder = new Request.Builder().url(req.url);
        for (Map.Entry<String, String> header : req.headers.entrySet()) {
            builder.header(header.getKey(), header.getValue());
        }
        if (req.isPost()) {
            builder.post(RequestBody.create(req.body, MediaType.parse(req.contentType)));
        } else {
            builder.get();
        }
        try (Response res = OkHttp.client(15000).newCall(builder.build()).execute()) {
            if (!res.isSuccessful() || res.body() == null) throw new Exception("HTTP " + res.code());
            return res.body().string();
        }
    }
}
