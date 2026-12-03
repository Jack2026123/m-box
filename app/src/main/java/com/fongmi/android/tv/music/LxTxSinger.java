package com.fongmi.android.tv.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * QQ 歌手线（升级版66 第 5 条）：与歌曲搜索同走 musicu + zzc 签名（2026-11-06 沙箱活测通过）。
 * 歌手搜索 = DoSearchForQQMusicDesktop 的 search_type=1（body.singer.list，id 是 singerMID，总数 meta.sum）；
 * 歌手专辑 = 同接口 search_type=2 的专辑搜索按歌手名查、按 singerMID 精确过滤（专辑条自带 singerMID，
 * 同名歌手不会串）；歌手歌曲 = music.web_singer_info_svr.get_singer_detail_info（songlist 与搜索条目
 * 完全同构，复用 LxTxSearch.parseItem，命门 strMediaMid 同口径过滤；总数 total_song）；
 * 专辑歌曲 = music.musichallAlbum.AlbumSongList.GetAlbumSongList（songList[].songInfo 同构，总数 totalNum）。
 */
public class LxTxSinger {

    public static final String PLATFORM = "tx";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private LxTxSinger() {
    }

    // ---------------- 搜索（歌手/专辑共用请求体，只差 search_type） ----------------

    /** 请求体 JSON 原文（comm 与歌曲搜索逐字一致，签名按此串计算）。 */
    public static String buildSearchBody(String keyword, int page, int limit, int searchType) {
        JsonObject comm = new JsonObject();
        comm.addProperty("_channelid", "0");
        comm.addProperty("_os_version", "6.2.9200-2");
        comm.addProperty("ct", "19");
        comm.addProperty("cv", "2151");
        comm.addProperty("guid", LxSearchConstants.TX_COMM_GUID);
        comm.addProperty("patch", "118");
        comm.addProperty("psrf_access_token_expiresAt", 0);
        comm.addProperty("psrf_qqaccess_token", "");
        comm.addProperty("psrf_qqopenid", "");
        comm.addProperty("psrf_qqunionid", "");
        comm.addProperty("tmeAppID", "qqmusic");
        comm.addProperty("tmeLoginType", 0);
        comm.addProperty("uin", "0");
        comm.addProperty("wid", LxSearchConstants.TX_COMM_WID);
        JsonObject param = new JsonObject();
        param.addProperty("grp", 1);
        param.addProperty("num_per_page", limit);
        param.addProperty("page_num", page);
        param.addProperty("query", keyword);
        param.addProperty("remoteplace", "txt.newclient.top");
        param.addProperty("search_type", searchType);
        param.addProperty("searchid", LxTxSearch.newSearchId());
        JsonObject module = new JsonObject();
        module.addProperty("module", "music.search.SearchCgiService");
        module.addProperty("method", "DoSearchForQQMusicDesktop");
        module.add("param", param);
        JsonObject root = new JsonObject();
        root.add("comm", comm);
        root.add("music.search.SearchCgiService", module);
        return GSON.toJson(root);
    }

    public static LxSearch.Req buildSearchRequest(String keyword, int page, int limit, int searchType) throws Exception {
        String body = buildSearchBody(keyword, page, limit, searchType);
        String url = LxSearchConstants.TX_SEARCH_URL + "?sign=" + LxTxSearch.zzcSign(body);
        LxSearch.Req req = LxSearch.Req.post(url, body, "application/json; charset=utf-8");
        req.headers.put("User-Agent", LxSearchConstants.TX_UA);
        return req;
    }

    private static JsonObject searchData(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 0) throw new Exception("tx singer code");
        JsonObject req = root.has("music.search.SearchCgiService") && root.get("music.search.SearchCgiService").isJsonObject()
                ? root.getAsJsonObject("music.search.SearchCgiService") : null;
        if (req == null || !req.has("code") || req.get("code").getAsInt() != 0) throw new Exception("tx singer req code");
        return req.has("data") && req.get("data").isJsonObject() ? req.getAsJsonObject("data") : new JsonObject();
    }

    private static int searchSum(JsonObject data) {
        try {
            return data.has("meta") && data.get("meta").isJsonObject() && data.getAsJsonObject("meta").has("sum")
                    ? data.getAsJsonObject("meta").get("sum").getAsInt() : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private static JsonArray searchList(JsonObject data, String section) {
        try {
            JsonObject bodyObj = data.has("body") && data.get("body").isJsonObject() ? data.getAsJsonObject("body") : new JsonObject();
            if (bodyObj.has(section) && bodyObj.get(section).isJsonObject()
                    && bodyObj.getAsJsonObject(section).has("list") && bodyObj.getAsJsonObject(section).get("list").isJsonArray()) {
                return bodyObj.getAsJsonObject(section).getAsJsonArray("list");
            }
        } catch (Exception ignored) {
        }
        return new JsonArray();
    }

    public static LxSinger.SingerPage parseSingerSearch(String body) throws Exception {
        JsonObject data = searchData(body);
        LxSinger.SingerPage page = new LxSinger.SingerPage();
        page.total = searchSum(data);
        for (JsonElement element : searchList(data, "singer")) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String mid = text(item, "singerMID");
            String name = text(item, "singerName");
            if (mid.isEmpty() || name.isEmpty()) continue;
            page.singers.add(new LxSinger(PLATFORM, mid, name, text(item, "singerPic"),
                    item.has("songNum") ? item.get("songNum").getAsInt() : -1,
                    item.has("albumNum") ? item.get("albumNum").getAsInt() : -1));
        }
        page.hasMore = !page.singers.isEmpty();
        return page;
    }

    /** 歌手专辑：专辑搜索结果按 singerMID 过滤；total/hasMore 是专辑搜索那一路的原始口径。 */
    public static LxSinger.AlbumPage parseSingerAlbums(String body, LxSinger singer, int page, int limit) throws Exception {
        JsonObject data = searchData(body);
        LxSinger.AlbumPage result = new LxSinger.AlbumPage();
        int sum = searchSum(data);
        result.total = sum;
        for (JsonElement element : searchList(data, "album")) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (singer != null && !singer.id.equals(text(item, "singerMID"))) continue;
            String mid = text(item, "albumMID");
            String name = text(item, "albumName");
            if (mid.isEmpty() || name.isEmpty()) continue;
            String pic = text(item, "albumPic");
            if (pic.isEmpty()) pic = "https://y.gtimg.cn/music/photo_new/T002R500x500M000" + mid + ".jpg";
            result.albums.add(new LxSinger.Album(PLATFORM, mid, name, pic,
                    singer == null ? "" : singer.id, singer == null ? "" : singer.name,
                    item.has("song_count") ? item.get("song_count").getAsInt() : -1));
        }
        result.hasMore = sum >= 0 ? page * limit < sum : !result.albums.isEmpty();
        return result;
    }

    // ---------------- 歌手歌曲 ----------------

    public static String buildSingerSongsBody(String singerMid, int page, int limit) {
        JsonObject param = new JsonObject();
        param.addProperty("singermid", singerMid);
        param.addProperty("sort", 5);
        param.addProperty("start", limit * (page - 1));
        param.addProperty("num", limit);
        JsonObject req = new JsonObject();
        req.addProperty("module", LxSearchConstants.TX_SINGER_MODULE);
        req.addProperty("method", LxSearchConstants.TX_SINGER_METHOD);
        req.add("param", param);
        JsonObject root = new JsonObject();
        root.add("comm", miniComm());
        root.add("req", req);
        return GSON.toJson(root);
    }

    public static LxSearch.Req buildSingerSongsRequest(String singerMid, int page, int limit) throws Exception {
        String body = buildSingerSongsBody(singerMid, page, limit);
        String url = LxSearchConstants.TX_SEARCH_URL + "?sign=" + LxTxSearch.zzcSign(body);
        LxSearch.Req req = LxSearch.Req.post(url, body, "application/json; charset=utf-8");
        req.headers.put("User-Agent", LxSearchConstants.TX_UA);
        return req;
    }

    public static LxSinger.SongPage parseSingerSongs(String body, String seatSourceId) throws Exception {
        JsonObject data = reqData(body, "req");
        LxSinger.SongPage page = new LxSinger.SongPage();
        page.total = data.has("total_song") ? data.get("total_song").getAsInt() : -1;
        JsonArray list = data.has("songlist") && data.get("songlist").isJsonArray() ? data.getAsJsonArray("songlist") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = LxTxSearch.parseItem(element.getAsJsonObject(), seatSourceId);
            if (song != null) page.songs.add(song);
        }
        page.hasMore = page.total >= 0 ? !page.songs.isEmpty() && page.songs.size() < page.total : !page.songs.isEmpty();
        return page;
    }

    // ---------------- 专辑歌曲 ----------------

    public static String buildAlbumSongsBody(String albumMid, int page, int limit) {
        JsonObject param = new JsonObject();
        param.addProperty("albumMid", albumMid);
        param.addProperty("albumID", 0);
        param.addProperty("begin", limit * (page - 1));
        param.addProperty("num", limit);
        param.addProperty("order", 2);
        JsonObject req = new JsonObject();
        req.addProperty("module", LxSearchConstants.TX_ALBUM_MODULE);
        req.addProperty("method", LxSearchConstants.TX_ALBUM_METHOD);
        req.add("param", param);
        JsonObject root = new JsonObject();
        root.add("comm", miniComm());
        root.add("albumSonglist", req);
        return GSON.toJson(root);
    }

    public static LxSearch.Req buildAlbumSongsRequest(String albumMid, int page, int limit) throws Exception {
        String body = buildAlbumSongsBody(albumMid, page, limit);
        String url = LxSearchConstants.TX_SEARCH_URL + "?sign=" + LxTxSearch.zzcSign(body);
        LxSearch.Req req = LxSearch.Req.post(url, body, "application/json; charset=utf-8");
        req.headers.put("User-Agent", LxSearchConstants.TX_UA);
        return req;
    }

    public static LxSinger.SongPage parseAlbumSongs(String body, String seatSourceId) throws Exception {
        JsonObject data = reqData(body, "albumSonglist");
        LxSinger.SongPage page = new LxSinger.SongPage();
        page.total = data.has("totalNum") ? data.get("totalNum").getAsInt() : -1;
        JsonArray list = data.has("songList") && data.get("songList").isJsonArray() ? data.getAsJsonArray("songList") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (!item.has("songInfo") || !item.get("songInfo").isJsonObject()) continue;
            MusicSong song = LxTxSearch.parseItem(item.getAsJsonObject("songInfo"), seatSourceId);
            if (song != null) page.songs.add(song);
        }
        page.hasMore = page.total >= 0 ? !page.songs.isEmpty() && page.songs.size() < page.total : !page.songs.isEmpty();
        return page;
    }

    // ---------------- 共用 ----------------

    /** web 模块路的 comm（活测口径：只带客户端标识，不带任何账号凭据）。 */
    private static JsonObject miniComm() {
        JsonObject comm = new JsonObject();
        comm.addProperty("ct", "19");
        comm.addProperty("cv", "2151");
        comm.addProperty("uin", "0");
        comm.addProperty("tmeAppID", "qqmusic");
        comm.addProperty("guid", LxSearchConstants.TX_COMM_GUID);
        return comm;
    }

    private static JsonObject reqData(String body, String key) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 0) throw new Exception("tx singer module code");
        JsonObject req = root.has(key) && root.get(key).isJsonObject() ? root.getAsJsonObject(key) : null;
        if (req == null || !req.has("code") || req.get("code").getAsInt() != 0) throw new Exception("tx singer module req code");
        return req.has("data") && req.get("data").isJsonObject() ? req.getAsJsonObject("data") : new JsonObject();
    }

    private static String text(JsonObject obj, String key) {
        try {
            return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : "";
        } catch (Exception e) {
            return "";
        }
    }
}
