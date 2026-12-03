package com.fongmi.android.tv.music;

import com.github.catvod.net.OkHttp;

import java.util.Map;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 洛雪歌手线门面（升级版66 第 5 条）：按平台分发到 LxWySinger/LxTxSinger/LxKgSinger/LxKwSinger/LxMgSinger，
 * 执行与重试口径与歌曲搜索门面一致（tx 最多 5 次，其余 3 次）。五家歌手线 2026-11-06 沙箱活测
 * 全部通过，没有禁用平台；isSupported 是给以后平台策略变化留的口子（返回 false 时页面给
 * 「该平台暂不支持歌手」的人话提示，绝不拿歌曲结果冒充）。
 * 所有方法必须在后台线程调用（含网络）。
 */
public class LxSingerSearch {

    private LxSingerSearch() {
    }

    /** 该平台有没有歌手线（当前五家全有）。 */
    public static boolean isSupported(String platform) {
        if (platform == null) return false;
        switch (platform) {
            case "kw":
            case "kg":
            case "tx":
            case "wy":
            case "mg":
                return true;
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
        throw last == null ? new Exception("lx singer failed") : last;
    }

    // ---------------- 歌手搜索 ----------------

    public static LxSinger.SingerPage searchSingers(String platform, String keyword, int page, String seatSourceId) throws Exception {
        return withRetry(platform, () -> {
            LxSinger.SingerPage result;
            switch (platform == null ? "" : platform) {
                case "kw":
                    result = LxKwSinger.parseSingerSearch(execute(LxKwSinger.buildSingerSearchRequest(keyword, page, LxSearchConstants.SINGER_LIMIT)));
                    break;
                case "kg":
                    result = LxKgSinger.parseSingerSearch(execute(LxKgSinger.buildSingerSearchRequest(keyword)));
                    break;
                case "tx":
                    result = LxTxSinger.parseSingerSearch(execute(LxTxSinger.buildSearchRequest(keyword, page, LxSearchConstants.SINGER_LIMIT, LxSearchConstants.TX_SEARCH_TYPE_SINGER)));
                    break;
                case "wy":
                    result = LxWySinger.parseSingerSearch(execute(LxWySinger.buildSingerSearchRequest(keyword, page, LxSearchConstants.SINGER_LIMIT)));
                    break;
                case "mg":
                    result = LxMgSinger.parseSingerSearch(execute(LxMgSinger.buildSingerSearchRequest(keyword, page, LxSearchConstants.SINGER_LIMIT)));
                    break;
                default:
                    throw new Exception("unsupported lx singer platform " + platform);
            }
            // 续页对账：有真实总数时按页号×页大小与总数对账，解析层给的粗略值以此为准。
            if (result.total >= 0 && !"kg".equals(platform)) {
                result.hasMore = page * LxSearchConstants.SINGER_LIMIT < result.total;
            }
            return result;
        });
    }

    /** 歌手信息补全（目前只有酷狗需要：其歌手搜索不给头像/计数；其余平台原样返回入参）。 */
    public static LxSinger singerInfo(String platform, LxSinger singer) throws Exception {
        if (singer == null) throw new Exception("no singer");
        if (!"kg".equals(platform)) return singer;
        return withRetry(platform, () -> LxKgSinger.parseSingerInfo(execute(LxKgSinger.buildSingerInfoRequest(singer.id)), singer.id));
    }

    // ---------------- 歌手歌曲 ----------------

    public static LxSinger.SongPage singerSongs(String platform, LxSinger singer, int page, String seatSourceId) throws Exception {
        LxSinger.SongPage result = withRetry(platform, () -> {
            switch (platform == null ? "" : platform) {
                case "kw":
                    return LxKwSinger.parseSingerSongs(execute(LxKwSinger.buildSingerSongsRequest(singer.id, page, LxSearchConstants.SINGER_LIMIT)), seatSourceId);
                case "kg":
                    return LxKgSinger.parseSongList(execute(LxKgSinger.buildSingerSongsRequest(singer.id, page, LxSearchConstants.SINGER_LIMIT)), seatSourceId, singer.name);
                case "tx":
                    return LxTxSinger.parseSingerSongs(execute(LxTxSinger.buildSingerSongsRequest(singer.id, page, LxSearchConstants.SINGER_LIMIT)), seatSourceId);
                case "wy":
                    return LxWySinger.parseSingerSongs(execute(LxWySinger.buildSingerSongsRequest(singer.id, page, LxSearchConstants.SINGER_LIMIT)), seatSourceId);
                case "mg": {
                    // 歌手歌曲 = 歌曲搜索（页大小用歌曲搜索自己的 limit）按歌手 id 过滤。
                    LxSearch.Req req = LxMgSearch.buildRequest(singer.name, page, LxSearchConstants.MG_LIMIT);
                    return LxMgSinger.parseSingerSongs(execute(req), singer.id, seatSourceId);
                }
                default:
                    throw new Exception("unsupported lx singer platform " + platform);
            }
        });
        logCounts("singerSongs", platform, page, result);
        return result;
    }

    /**
     * 升级版67 第 1 条观测行：真机「专辑/歌手歌曲只有一首」的截断点在沙箱无法复现
     * （五家真 parse 对活测原始响应十路全量保留，定因报告 lx67_singer_diag），故在门面
     * 出口留一行计数日志（平台/路别/页/解析产出数/vodId 唯一数/响应自报总数），真机复现
     * 一次即可判定截断在平台响应侧还是 App 侧。纯日志，不改任何数据口径。
     */
    private static void logCounts(String route, String platform, int page, LxSinger.SongPage result) {
        if (!com.github.catvod.crawler.SpiderDebug.isEnabled() || result == null) return;
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (MusicSong song : result.songs) ids.add(LxTracks.vodIdOf(song));
        com.github.catvod.crawler.SpiderDebug.log("lx-singer",
                "route=%s platform=%s page=%d parsed=%d uniqueVodIds=%d total=%d",
                route, platform, page, result.songs.size(), ids.size(), result.total);
    }

    // ---------------- 歌手专辑 ----------------

    public static LxSinger.AlbumPage singerAlbums(String platform, LxSinger singer, int page) throws Exception {
        return withRetry(platform, () -> {
            switch (platform == null ? "" : platform) {
                case "kw":
                    return LxKwSinger.parseSingerAlbums(execute(LxKwSinger.buildSingerAlbumsRequest(singer.name, page, LxSearchConstants.SINGER_LIMIT)), singer, LxSearchConstants.SINGER_LIMIT);
                case "kg":
                    return LxKgSinger.parseSingerAlbums(execute(LxKgSinger.buildSingerAlbumsRequest(singer.id, page, LxSearchConstants.SINGER_LIMIT)), singer);
                case "tx":
                    return LxTxSinger.parseSingerAlbums(execute(LxTxSinger.buildSearchRequest(singer.name, page, LxSearchConstants.SINGER_LIMIT, LxSearchConstants.TX_SEARCH_TYPE_ALBUM)), singer, page, LxSearchConstants.SINGER_LIMIT);
                case "wy":
                    return LxWySinger.parseSingerAlbums(execute(LxWySinger.buildSingerAlbumsRequest(singer.id, page, LxSearchConstants.SINGER_LIMIT)), singer);
                case "mg":
                    return LxMgSinger.parseSingerAlbums(execute(LxMgSinger.buildSingerAlbumsRequest(singer.name, page, LxSearchConstants.SINGER_LIMIT)), singer);
                default:
                    throw new Exception("unsupported lx singer platform " + platform);
            }
        });
    }

    // ---------------- 专辑歌曲 ----------------

    public static LxSinger.SongPage albumSongs(String platform, LxSinger.Album album, int page, String seatSourceId) throws Exception {
        LxSinger.SongPage out = withRetry(platform, () -> {
            switch (platform == null ? "" : platform) {
                case "kw": {
                    return LxKwSinger.parseAlbumSongs(execute(LxKwSinger.buildAlbumSongsRequest(album.id)), seatSourceId);
                }
                case "kg":
                    return LxKgSinger.parseSongList(execute(LxKgSinger.buildAlbumSongsRequest(album.id, page, LxSearchConstants.SINGER_LIMIT)), seatSourceId, album.singerName);
                case "tx":
                    return LxTxSinger.parseAlbumSongs(execute(LxTxSinger.buildAlbumSongsRequest(album.id, page, LxSearchConstants.SINGER_LIMIT)), seatSourceId);
                case "wy": {
                    return LxWySinger.parseAlbumSongs(execute(LxWySinger.buildAlbumSongsRequest(album.id)), seatSourceId);
                }
                case "mg": {
                    LxSinger.SongPage result = LxMgSinger.parseAlbumSongs(execute(LxMgSinger.buildAlbumSongsRequest(album.id, page)), seatSourceId);
                    if (page == 1 && result.songs.isEmpty()) {
                        // 长资源 id 的新专辑 queryAlbumSong 无数据：改走歌曲搜索按专辑名+歌手 id 过滤的兜底路。
                        LxSearch.Req req = LxMgSearch.buildRequest(album.singerName + " " + LxMgSinger.normalizeAlbumName(album.name), 1, LxSearchConstants.MG_LIMIT);
                        LxSinger.SongPage fallback = LxMgSinger.parseAlbumSongsBySearch(execute(req), album, seatSourceId);
                        if (!fallback.songs.isEmpty()) return fallback;
                    }
                    return result;
                }
                default:
                    throw new Exception("unsupported lx singer platform " + platform);
            }
        });
        logCounts("albumSongs", platform, page, out);
        return out;
    }

    private static String execute(LxSearch.Req req) throws Exception {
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
