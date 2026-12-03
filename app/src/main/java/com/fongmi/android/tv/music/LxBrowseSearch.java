package com.fongmi.android.tv.music;

import com.github.catvod.net.OkHttp;

import java.util.List;
import java.util.Map;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 洛雪浏览线门面（升级版67 第 3 条）：按平台分发到 LxKwBrowse/LxKgBrowse/LxTxBrowse/
 * LxWyBrowse/LxMgBrowse（洛雪 songList/leaderboard 模块的对照移植），执行与重试口径与
 * 歌手线门面一致（tx 最多 5 次，其余 3 次）。平台类经 Fetcher 发请求，可在类内组合
 * 多步流程（kg 详情两段式、wy 详情切片补全、tx 榜单 period 刮取等）。
 * 供数实况以 supports() 为准（口径见 LxBrowse 类注释）：不支持的段 UI 根本不渲染，
 * 绝不拿别家数据或假数据充数。所有方法必须在后台线程调用（含网络）。
 */
public class LxBrowseSearch {

    private LxBrowseSearch() {
    }

    /** 平台类发请求的统一出口（生产实现走 OkHttp，单测可替换）。 */
    public interface Fetcher {
        String execute(LxSearch.Req req) throws Exception;
    }

    /** 生产 Fetcher：与歌手线门面同一个执行口径（15 秒客户端）。 */
    public static final Fetcher FETCHER = LxBrowseSearch::executeHttp;

    /** 该平台有没有这段歌单（推荐/热门）。排行榜/歌单详情/歌单搜索五家全有，不经此问。 */
    public static boolean supports(String platform, int kind) {
        if (platform == null) return false;
        switch (platform) {
            case "kw":
            case "kg":
            case "tx":
                return kind == LxBrowse.KIND_RECOMMEND || kind == LxBrowse.KIND_HOT;
            case "wy":
                // 无独立推荐接口：只有热门（广场 order=hot 一条路）。
                return kind == LxBrowse.KIND_HOT;
            case "mg":
                // 无独立热门排序/热门歌单接口：只有推荐广场。
                return kind == LxBrowse.KIND_RECOMMEND;
            default:
                return false;
        }
    }

    private static int maxAttempts(String platform) {
        return "tx".equals(platform) ? 5 : 3;
    }

    private interface Call<T> {
        T run() throws Exception;
    }

    private static <T> T withRetry(String platform, Call<T> call) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < maxAttempts(platform); attempt++) {
            try {
                return call.run();
            } catch (Exception e) {
                last = e;
            }
        }
        throw last == null ? new Exception("lx browse failed") : last;
    }

    // ---------------- 歌单段（推荐/热门） ----------------

    public static LxBrowse.PlaylistPage playlists(String platform, int kind, int page) throws Exception {
        if (!supports(platform, kind)) {
            LxBrowse.PlaylistPage empty = new LxBrowse.PlaylistPage();
            empty.total = 0;
            return empty;
        }
        return withRetry(platform, () -> {
            switch (platform == null ? "" : platform) {
                case "kw":
                    return LxKwBrowse.playlists(FETCHER, kind, page);
                case "kg":
                    return LxKgBrowse.playlists(FETCHER, kind, page);
                case "tx":
                    return LxTxBrowse.playlists(FETCHER, kind, page);
                case "wy":
                    return LxWyBrowse.playlists(FETCHER, kind, page);
                case "mg":
                    return LxMgBrowse.playlists(FETCHER, kind, page);
                default:
                    throw new Exception("unsupported lx browse platform " + platform);
            }
        });
    }

    // ---------------- 排行榜 ----------------

    public static List<LxBrowse.BoardCard> boards(String platform) throws Exception {
        return withRetry(platform, () -> {
            switch (platform == null ? "" : platform) {
                case "kw":
                    return LxKwBrowse.boards(FETCHER);
                case "kg":
                    return LxKgBrowse.boards(FETCHER);
                case "tx":
                    return LxTxBrowse.boards(FETCHER);
                case "wy":
                    return LxWyBrowse.boards(FETCHER);
                case "mg":
                    return LxMgBrowse.boards(FETCHER);
                default:
                    throw new Exception("unsupported lx browse platform " + platform);
            }
        });
    }

    public static LxSinger.SongPage boardSongs(String platform, String bangid, int page, String seatSourceId) throws Exception {
        return withRetry(platform, () -> {
            switch (platform == null ? "" : platform) {
                case "kw":
                    return LxKwBrowse.boardSongs(FETCHER, bangid, page, seatSourceId);
                case "kg":
                    return LxKgBrowse.boardSongs(FETCHER, bangid, page, seatSourceId);
                case "tx":
                    return LxTxBrowse.boardSongs(FETCHER, bangid, page, seatSourceId);
                case "wy":
                    return LxWyBrowse.boardSongs(FETCHER, bangid, page, seatSourceId);
                case "mg":
                    return LxMgBrowse.boardSongs(FETCHER, bangid, page, seatSourceId);
                default:
                    throw new Exception("unsupported lx browse platform " + platform);
            }
        });
    }

    // ---------------- 歌单详情 ----------------

    public static LxBrowse.Detail playlistDetail(String platform, String playlistId, int page, String seatSourceId) throws Exception {
        return withRetry(platform, () -> {
            switch (platform == null ? "" : platform) {
                case "kw":
                    return LxKwBrowse.playlistDetail(FETCHER, playlistId, page, seatSourceId);
                case "kg":
                    return LxKgBrowse.playlistDetail(FETCHER, playlistId, page, seatSourceId);
                case "tx":
                    return LxTxBrowse.playlistDetail(FETCHER, playlistId, page, seatSourceId);
                case "wy":
                    return LxWyBrowse.playlistDetail(FETCHER, playlistId, page, seatSourceId);
                case "mg":
                    return LxMgBrowse.playlistDetail(FETCHER, playlistId, page, seatSourceId);
                default:
                    throw new Exception("unsupported lx browse platform " + platform);
            }
        });
    }

    // ---------------- 歌单搜索 ----------------

    public static LxBrowse.PlaylistPage searchPlaylists(String platform, String keyword, int page) throws Exception {
        return withRetry(platform, () -> {
            switch (platform == null ? "" : platform) {
                case "kw":
                    return LxKwBrowse.searchPlaylists(FETCHER, keyword, page);
                case "kg":
                    return LxKgBrowse.searchPlaylists(FETCHER, keyword, page);
                case "tx":
                    return LxTxBrowse.searchPlaylists(FETCHER, keyword, page);
                case "wy":
                    return LxWyBrowse.searchPlaylists(FETCHER, keyword, page);
                case "mg":
                    return LxMgBrowse.searchPlaylists(FETCHER, keyword, page);
                default:
                    throw new Exception("unsupported lx browse platform " + platform);
            }
        });
    }

    private static String executeHttp(LxSearch.Req req) throws Exception {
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
