package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 咪咕浏览线（升级版67 第 3 条）：对照洛雪 mg/songList.js 与 mg/leaderboard.js 移植。
 * 浏览线全程无签（只带 songList.js 的 defaultHeaders），只有歌单搜索走 jadeite 并复用
 * LxMgSearch 的头签口径。供数实况：只有推荐歌单（专用 playlist-square-recommend 接口，
 * 一页 payload 内递归收集歌单节点），没有独立热门歌单——门面收到 KIND_HOT 返回空页；
 * 排行榜动态接口优先取封面、失败/为空回退洛雪硬编码 10 榜；歌单详情真分页 30/页，
 * 歌曲走 filterMusicInfoListV5 口径但 formatType 同时认 ZQ 与 ZQ24（洛雪 V5 版漏 ZQ24，
 * 详情接口实测就是 ZQ24，见 lx_browse_research.md mg 节）；榜内歌曲走 filterMusicInfoList
 * 口径，其条目形态与 LxMgSinger.parseAlbumItem（queryAlbumSong 条目）逐项同构，直接复用。
 * 歌曲命门是 copyrightId，缺 songId/copyrightId 的条目一律丢弃。
 */
public class LxMgBrowse {

    public static final String PLATFORM = "mg";

    /** songList.js 的 defaultHeaders（浏览线共用）。 */
    private static final String UA_DEFAULT = "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/13.0.3 Mobile/15E148 Safari/604.1";
    private static final String REFERER_DEFAULT = "https://m.music.migu.cn/";
    /** leaderboard.js getBoardsData 的请求头口径。 */
    private static final String UA_BOARDS = "Mozilla/5.0 (Linux; Android 5.1.1; Nexus 6 Build/LYZ28E) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/59.0.3071.115 Mobile Safari/537.36";
    private static final String REFERER_BOARDS = "https://app.c.nf.migu.cn/";

    private static final String RECOMMEND_URL = "https://app.c.nf.migu.cn/pc/bmw/page-data/playlist-square-recommend/v1.0";
    private static final String PLAYLIST_SONGS_URL = "https://app.c.nf.migu.cn/MIGUM3.0/resource/playlist/song/v2.0";
    private static final String PLAYLIST_INFO_URL = "https://c.musicapp.migu.cn/MIGUM3.0/resource/playlist/v2.0";
    private static final String BOARDS_URL = "https://app.c.nf.migu.cn/pc/bmw/rank/rank-index/v1.0";
    private static final String BOARD_SONGS_URL = "https://app.c.nf.migu.cn/MIGUM2.0/v1.0/content/querycontentbyId.do";
    /** 歌单搜索的 searchSwitch 编码原文（songList.js search()：只有 songlist:1）。 */
    private static final String SEARCH_SWITCH_SONGLIST_ENCODED = "%7B%22song%22%3A0%2C%22album%22%3A0%2C%22singer%22%3A0%2C%22tagSong%22%3A0%2C%22mvSong%22%3A0%2C%22bestShow%22%3A0%2C%22songlist%22%3A1%2C%22lyricSong%22%3A0%7D";
    private static final int PLAYLIST_SONG_LIMIT = 30;
    private static final int SEARCH_LIMIT = 20;

    private LxMgBrowse() {
    }

    // ---------------- 推荐歌单 ----------------

    public static LxSearch.Req buildRecommendRequest(int page) {
        LxSearch.Req req = LxSearch.Req.get(RECOMMEND_URL + "?templateVersion=2&pageNo=" + page);
        putDefaultHeaders(req);
        return req;
    }

    public static LxBrowse.PlaylistPage playlists(LxBrowseSearch.Fetcher fetcher, int kind, int page) throws Exception {
        if (kind != LxBrowse.KIND_RECOMMEND) {
            // mg 没有独立热门排序/热门歌单接口（洛雪 sortList 只剩推荐一项），不拿推荐冒充热门。
            LxBrowse.PlaylistPage empty = new LxBrowse.PlaylistPage();
            empty.total = 0;
            return empty;
        }
        return parseRecommendPlaylists(fetcher.execute(buildRecommendRequest(page)));
    }

    /** 推荐响应 → 歌单页：递归遍历 data.contents 内容树，收集 resType=2021 的歌单节点并按 resId 去重（filterList2 口径）。 */
    public static LxBrowse.PlaylistPage parseRecommendPlaylists(String body) throws Exception {
        JsonObject root = checkCode(body);
        LxBrowse.PlaylistPage page = new LxBrowse.PlaylistPage();
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        if (data.has("contents") && data.get("contents").isJsonArray()) {
            collectRecommend(data.getAsJsonArray("contents"), page.cards, new HashSet<>());
        }
        // 洛雪口径 total 写死 99999（模板 payload 无真实总数）；我们侧 total=-1，hasMore 按本页有无新卡估算。
        page.total = -1;
        page.hasMore = !page.cards.isEmpty();
        return page;
    }

    private static void collectRecommend(JsonArray list, List<LxBrowse.PlaylistCard> out, Set<String> seen) {
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (item.has("contents") && item.get("contents").isJsonArray()) {
                collectRecommend(item.getAsJsonArray("contents"), out, seen);
            } else if ("2021".equals(text(item, "resType"))) {
                String id = text(item, "resId");
                if (id.isEmpty() || !seen.add(id)) continue;
                // filterList2 口径：只有 id/name/img/desc，author/play_count/total 全无。
                out.add(new LxBrowse.PlaylistCard(PLATFORM, id, text(item, "txt"), text(item, "img"), "", "", text(item, "txt2"), -1));
            }
        }
    }

    // ---------------- 排行榜 ----------------

    public static LxSearch.Req buildBoardsRequest() {
        LxSearch.Req req = LxSearch.Req.get(BOARDS_URL);
        req.headers.put("Referer", REFERER_BOARDS);
        req.headers.put("User-Agent", UA_BOARDS);
        req.headers.put("channel", LxSearchConstants.MG_CHANNEL);
        return req;
    }

    public static List<LxBrowse.BoardCard> boards(LxBrowseSearch.Fetcher fetcher) throws Exception {
        try {
            List<LxBrowse.BoardCard> dynamic = parseBoards(fetcher.execute(buildBoardsRequest()));
            if (!dynamic.isEmpty()) return dynamic;
        } catch (Exception ignored) {
            // 动态榜单失败不让整段排行榜消失：回退硬编码榜表（榜内取歌接口与硬编码 id 已实测可用）。
        }
        return hardcodedBoards();
    }

    /** 动态榜单响应 → 榜卡：递归走 data.contents 收集带 rankId 的节点（name=rankName，img=imageUrl 优先、img 兜底），按 rankId 去重。 */
    public static List<LxBrowse.BoardCard> parseBoards(String body) throws Exception {
        JsonObject root = checkCode(body);
        List<LxBrowse.BoardCard> out = new ArrayList<>();
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        if (data.has("contents") && data.get("contents").isJsonArray()) {
            collectBoards(data.getAsJsonArray("contents"), out, new HashSet<>());
        }
        return out;
    }

    private static void collectBoards(JsonArray list, List<LxBrowse.BoardCard> out, Set<String> seen) {
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String rankId = text(item, "rankId");
            if (!rankId.isEmpty()) {
                if (seen.add(rankId)) {
                    String img = text(item, "imageUrl");
                    if (img.isEmpty()) img = text(item, "img");
                    out.add(new LxBrowse.BoardCard(PLATFORM, rankId, text(item, "rankName"), img));
                }
            } else if (item.has("contents") && item.get("contents").isJsonArray()) {
                collectBoards(item.getAsJsonArray("contents"), out, seen);
            }
        }
    }

    /** 洛雪 leaderboard.js 现行 boardList 硬编码 10 榜（无封面），动态接口失败/为空时兜底。 */
    public static List<LxBrowse.BoardCard> hardcodedBoards() {
        List<LxBrowse.BoardCard> out = new ArrayList<>();
        out.add(new LxBrowse.BoardCard(PLATFORM, "27553319", "新歌榜", ""));
        out.add(new LxBrowse.BoardCard(PLATFORM, "27186466", "热歌榜", ""));
        out.add(new LxBrowse.BoardCard(PLATFORM, "27553408", "原创榜", ""));
        out.add(new LxBrowse.BoardCard(PLATFORM, "75959118", "音乐风向榜", ""));
        out.add(new LxBrowse.BoardCard(PLATFORM, "76557036", "彩铃分贝榜", ""));
        out.add(new LxBrowse.BoardCard(PLATFORM, "76557745", "会员臻爱榜", ""));
        out.add(new LxBrowse.BoardCard(PLATFORM, "23189800", "港台榜", ""));
        out.add(new LxBrowse.BoardCard(PLATFORM, "23189399", "内地榜", ""));
        out.add(new LxBrowse.BoardCard(PLATFORM, "19190036", "欧美榜", ""));
        out.add(new LxBrowse.BoardCard(PLATFORM, "83176390", "国风金曲榜", ""));
        return out;
    }

    // ---------------- 榜内歌曲 ----------------

    public static LxSearch.Req buildBoardSongsRequest(String bangid) {
        LxSearch.Req req = LxSearch.Req.get(BOARD_SONGS_URL + "?columnId=" + LxSearch.urlEncode(bangid) + "&needAll=0");
        putDefaultHeaders(req);
        return req;
    }

    public static LxSinger.SongPage boardSongs(LxBrowseSearch.Fetcher fetcher, String bangid, int page, String seatSourceId) throws Exception {
        // 洛雪 getList 收 page 不用：querycontentbyId 一次拉全，无分页参数。
        return parseBoardSongs(fetcher.execute(buildBoardSongsRequest(bangid)), seatSourceId);
    }

    /** 榜单响应 → 歌曲页：columnInfo.contents[].objectInfo 经 filterMusicInfoList 同口径映射（复用 LxMgSinger.parseAlbumItem）。 */
    public static LxSinger.SongPage parseBoardSongs(String body, String seatSourceId) throws Exception {
        JsonObject root = checkCode(body);
        LxSinger.SongPage page = new LxSinger.SongPage();
        JsonObject columnInfo = root.has("columnInfo") && root.get("columnInfo").isJsonObject()
                ? root.getAsJsonObject("columnInfo") : new JsonObject();
        JsonArray contents = columnInfo.has("contents") && columnInfo.get("contents").isJsonArray()
                ? columnInfo.getAsJsonArray("contents") : new JsonArray();
        Set<String> seen = new HashSet<>();
        for (JsonElement element : contents) {
            if (!element.isJsonObject()) continue;
            JsonObject wrapper = element.getAsJsonObject();
            if (!wrapper.has("objectInfo") || !wrapper.get("objectInfo").isJsonObject()) continue;
            MusicSong song = LxMgSinger.parseAlbumItem(wrapper.getAsJsonObject("objectInfo"), seatSourceId, seen);
            if (song != null) page.songs.add(song);
        }
        // 一次拉全：total 写返回条数，没有下一页。
        page.total = page.songs.size();
        page.hasMore = false;
        return page;
    }

    // ---------------- 歌单详情 ----------------

    public static LxSearch.Req buildPlaylistSongsRequest(String playlistId, int page) {
        LxSearch.Req req = LxSearch.Req.get(PLAYLIST_SONGS_URL + "?pageNo=" + page + "&pageSize=" + PLAYLIST_SONG_LIMIT
                + "&playlistId=" + LxSearch.urlEncode(playlistId));
        putDefaultHeaders(req);
        return req;
    }

    public static LxSearch.Req buildPlaylistInfoRequest(String playlistId) {
        LxSearch.Req req = LxSearch.Req.get(PLAYLIST_INFO_URL + "?playlistId=" + LxSearch.urlEncode(playlistId));
        putDefaultHeaders(req);
        return req;
    }

    public static LxBrowse.Detail playlistDetail(LxBrowseSearch.Fetcher fetcher, String playlistId, int page, String seatSourceId) throws Exception {
        // 洛雪 getListDetail 把歌曲路与信息路 Promise.all 并取；这里经同一 Fetcher 两路都取，歌曲路失败抛错走门面重试，信息路失败只留空头部。
        LxSinger.SongPage songs = parsePlaylistSongs(fetcher.execute(buildPlaylistSongsRequest(playlistId, page)), seatSourceId, page);
        LxBrowse.Detail detail = new LxBrowse.Detail();
        detail.songs.addAll(songs.songs);
        detail.total = songs.total;
        detail.hasMore = songs.hasMore;
        try {
            LxBrowse.Detail info = parsePlaylistInfo(fetcher.execute(buildPlaylistInfoRequest(playlistId)));
            detail.name = info.name;
            detail.img = info.img;
            detail.author = info.author;
            detail.playCount = info.playCount;
            detail.desc = info.desc;
        } catch (Exception ignored) {
        }
        return detail;
    }

    /** 歌单歌曲响应 → 歌曲页（按第 1 页口径算 hasMore）。 */
    public static LxSinger.SongPage parsePlaylistSongs(String body, String seatSourceId) throws Exception {
        return parsePlaylistSongs(body, seatSourceId, 1);
    }

    /** 歌单歌曲响应 → 歌曲页：data.songList 经 filterMusicInfoListV5 口径映射（ZQ/ZQ24 双认），total=data.totalCount 真分页 30/页。 */
    public static LxSinger.SongPage parsePlaylistSongs(String body, String seatSourceId, int pageNo) throws Exception {
        JsonObject root = checkCode(body);
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxSinger.SongPage page = new LxSinger.SongPage();
        page.total = parseCount(data, "totalCount");
        JsonArray list = data.has("songList") && data.get("songList").isJsonArray() ? data.getAsJsonArray("songList") : new JsonArray();
        Set<String> seen = new HashSet<>();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = parseMusicInfoV5(element.getAsJsonObject(), seatSourceId, seen);
            if (song != null) page.songs.add(song);
        }
        page.hasMore = page.total >= 0 ? !page.songs.isEmpty() && (long) pageNo * PLAYLIST_SONG_LIMIT < page.total : !page.songs.isEmpty();
        return page;
    }

    /** 歌单信息响应 → Detail 头部（name/img/author/playCount/desc），歌曲留空。 */
    public static LxBrowse.Detail parsePlaylistInfo(String body) throws Exception {
        JsonObject root = checkCode(body);
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxBrowse.Detail detail = new LxBrowse.Detail();
        detail.name = text(data, "title");
        if (data.has("imgItem") && data.get("imgItem").isJsonObject()) {
            detail.img = text(data.getAsJsonObject("imgItem"), "img");
        }
        if (detail.img.isEmpty()) detail.img = text(data, "originalImgUrl");
        detail.desc = text(data, "summary");
        detail.author = text(data, "ownerName");
        long playNum = 0;
        if (data.has("opNumItem") && data.get("opNumItem").isJsonObject()) {
            playNum = longOf(data.getAsJsonObject("opNumItem"), "playNum");
        }
        detail.playCount = LxBrowse.formatPlayCount(playNum);
        return detail;
    }

    /**
     * filterMusicInfoListV5 条目 → MusicSong：songmid=songId、copyrightId 命门、singerList 拼歌手、
     * duration 秒、img3||img2||img1（相对路径补咪咕域名，与 LxMgSearch 同口径）；
     * 音质看 audioFormats 的 formatType，PQ→128k、HQ→320k、SQ→flac、ZQ/ZQ24→flac24bit。
     */
    static MusicSong parseMusicInfoV5(JsonObject data, String seatSourceId, Set<String> seen) {
        String songId = text(data, "songId");
        String copyrightId = text(data, "copyrightId");
        if (songId.isEmpty() || copyrightId.isEmpty() || !seen.add(copyrightId)) return null;
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        if (data.has("audioFormats") && data.get("audioFormats").isJsonArray()) {
            for (JsonElement format : data.getAsJsonArray("audioFormats")) {
                if (!format.isJsonObject()) continue;
                JsonObject fmt = format.getAsJsonObject();
                String type;
                switch (text(fmt, "formatType")) {
                    case "PQ":
                        type = "128k";
                        break;
                    case "HQ":
                        type = "320k";
                        break;
                    case "SQ":
                        type = "flac";
                        break;
                    case "ZQ":
                    case "ZQ24":
                        type = "flac24bit";
                        break;
                    default:
                        continue;
                }
                if (types.contains(type)) continue;
                types.add(type);
                sizes.add(LxSearchText.sizeFormat(formatSize(fmt)));
            }
        }
        List<String> singerNames = new ArrayList<>();
        if (data.has("singerList") && data.get("singerList").isJsonArray()) {
            for (JsonElement singer : data.getAsJsonArray("singerList")) {
                if (singer.isJsonObject()) singerNames.add(text(singer.getAsJsonObject(), "name"));
            }
        }
        String singer = LxSearchText.joinSingers(singerNames);
        String name = text(data, "songName");
        String albumName = text(data, "album");
        String albumId = text(data, "albumId");
        long durationSec = longOf(data, "duration");
        String img = firstNonEmpty(text(data, "img3"), text(data, "img2"), text(data, "img1"));
        if (!img.isEmpty() && !img.startsWith("http")) img = "http://d.musicapp.migu.cn" + img;

        JsonObject extras = new JsonObject();
        extras.addProperty("source", PLATFORM);
        extras.addProperty("songmid", songId);
        extras.addProperty("copyrightId", copyrightId);
        extras.addProperty("albumId", albumId);
        extras.addProperty("albumName", albumName);
        extras.addProperty("name", name);
        extras.addProperty("singer", singer);
        if (!text(data, "lrcUrl").isEmpty()) extras.addProperty("lrcUrl", text(data, "lrcUrl"));
        if (!text(data, "mrcUrl").isEmpty()) extras.addProperty("mrcUrl", text(data, "mrcUrl"));
        if (!text(data, "trcUrl").isEmpty()) extras.addProperty("trcUrl", text(data, "trcUrl"));
        LxSearchText.putTypes(extras, types, sizes, null);

        MusicSong song = new MusicSong(songId, name, singer, albumName, img, durationSec * 1000L, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(types));
        song.setExtras(extras);
        return song;
    }

    /** 音质条目大小：不同接口字段不一（size/androidSize/asize/isize），取第一个非零。 */
    private static long formatSize(JsonObject fmt) {
        long size = longOf(fmt, "size");
        if (size == 0) size = longOf(fmt, "androidSize");
        if (size == 0) size = longOf(fmt, "asize");
        if (size == 0) size = longOf(fmt, "isize");
        return size;
    }

    // ---------------- 歌单搜索 ----------------

    public static LxSearch.Req buildSearchPlaylistsRequest(String keyword, int page) throws Exception {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String url = LxSearchConstants.MG_SEARCH_URL
                + "?isCorrect=1&isCopyright=1&searchSwitch=" + SEARCH_SWITCH_SONGLIST_ENCODED
                + "&pageSize=" + SEARCH_LIMIT + "&text=" + LxSearch.urlEncode(keyword)
                + "&pageNo=" + page + "&sort=0&sid=USS";
        LxSearch.Req req = LxSearch.Req.get(url);
        req.headers.put("uiVersion", LxSearchConstants.MG_UI_VERSION);
        req.headers.put("deviceId", LxSearchConstants.MG_DEVICE_ID);
        req.headers.put("timestamp", timestamp);
        req.headers.put("sign", LxMgSearch.sign(keyword, timestamp));
        req.headers.put("channel", LxSearchConstants.MG_CHANNEL);
        req.headers.put("User-Agent", LxSearchConstants.MG_UA);
        return req;
    }

    public static LxBrowse.PlaylistPage searchPlaylists(LxBrowseSearch.Fetcher fetcher, String keyword, int page) throws Exception {
        return parseSearchPlaylists(fetcher.execute(buildSearchPlaylistsRequest(keyword, page)), page);
    }

    /** 歌单搜索响应 → 歌单页：songListResultData.result 经 filterSongListResult 映射，total=totalCount。 */
    public static LxBrowse.PlaylistPage parseSearchPlaylists(String body, int page) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("songListResultData") || !root.get("songListResultData").isJsonObject()) {
            throw new Exception("mg songlist search failed");
        }
        JsonObject data = root.getAsJsonObject("songListResultData");
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        result.total = parseCount(data, "totalCount");
        JsonArray list = data.has("result") && data.get("result").isJsonArray() ? data.getAsJsonArray("result") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = text(item, "id");
            if (id.isEmpty()) continue;
            long playNum = longOf(item, "playNum");
            result.cards.add(new LxBrowse.PlaylistCard(PLATFORM, id, text(item, "name"), text(item, "musicListPicUrl"),
                    text(item, "userName"), LxBrowse.formatPlayCount(playNum), "", parseCount(item, "musicNum")));
        }
        result.hasMore = result.total >= 0 ? !result.cards.isEmpty() && (long) page * SEARCH_LIMIT < result.total : !result.cards.isEmpty();
        return result;
    }

    // ---------------- 共用 ----------------

    private static void putDefaultHeaders(LxSearch.Req req) {
        req.headers.put("User-Agent", UA_DEFAULT);
        req.headers.put("Referer", REFERER_DEFAULT);
    }

    private static JsonObject checkCode(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || !"000000".equals(root.get("code").getAsString())) {
            throw new Exception("mg browse code " + (root.has("info") ? root.get("info").getAsString() : ""));
        }
        return root;
    }

    private static int parseCount(JsonObject obj, String key) {
        try {
            return obj.has(key) && obj.get(key).isJsonPrimitive() ? Integer.parseInt(obj.get(key).getAsString().trim()) : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.isEmpty()) return value;
        }
        return "";
    }

    private static String text(JsonObject obj, String key) {
        try {
            return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private static long longOf(JsonObject obj, String key) {
        try {
            if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return 0;
            String value = obj.get(key).getAsString();
            return value == null || value.isEmpty() ? 0 : Long.parseLong(value.trim());
        } catch (Exception e) {
            return 0;
        }
    }
}
