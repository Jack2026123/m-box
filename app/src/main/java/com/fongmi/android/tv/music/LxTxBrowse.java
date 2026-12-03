package com.fongmi.android.tv.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * QQ 音乐浏览线（升级版67 第 3 条）：对照洛雪 tx/songList.js + tx/leaderboard.js 移植。
 * 浏览线走 musicu.fcg（GET 把模块 JSON 放 data 参数、POST 发 JSON 体），全程不带 sign、
 * 不用搜索线的 zzc 签名（两个入口完全不同，别混）。
 * - 推荐歌单：专用接口 PlaylistSquare.GetRecommendWhole（Feed 流，FromLimit 是 Feed 口径总数，
 *   hasMore 只能按本页是否满 36 条估算）。
 * - 热门歌单：洛雪排序表「最热 3 / 最新 2」在现行实现里会被当成分类 id 发出（实测分别拿到
 *   英语/粤语分类歌单，不是热度排序，口径已坏，不照抄）；本类改走分类接口
 *   PlayListCategoryServer.get_category_content 的「官方歌单」分类（category_id=3317，
 *   平台自有官方精选歌单，天然偏热门），这是本批的定案口径。
 * - 歌单详情：主路径 fcg_ucc_getcdinfo_byids_cp 一次拉全；code/subcode 非 0 或无 cdlist 时
 *   走备用 uniform_get_Dissinfo（song_num=100000）。
 * - 排行榜：动态榜单接口优先（带 picUrl 封面），失败回退硬编码 25 榜（洛雪 leaderboard.js
 *   的 boardList，只有名与 bangid、无封面）；榜内歌曲先刮 top.html 的各榜 period，
 *   再 POST ToplistInfoServer.GetDetail 一次拉 300 首。
 * - 歌单搜索：soso 的 client_music_search_songlist。
 * 歌曲条目与搜索同构，全部复用 LxTxSearch.parseItem（命门 strMediaMid 同口径过滤）。
 */
public class LxTxBrowse {

    public static final String PLATFORM = "tx";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static final String MUSICU_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg";
    private static final String MUSICU_GET_PREFIX = MUSICU_URL
            + "?loginUin=0&hostUin=0&format=json&inCharset=utf-8&outCharset=utf-8&notice=0&platform=wk_v15.json&needNewCode=0&data=";
    private static final int LIST_LIMIT = 36;
    /** 热门段借用的分类 id：「官方歌单」（见类注释的定案说明）。 */
    private static final int HOT_CATEGORY_ID = 3317;
    private static final int SEARCH_LIMIT = 20;
    private static final int BOARD_LIMIT = 300;
    private static final String PERIOD_URL = "https://c.y.qq.com/node/pc/wk_v15/top.html";
    private static final String BOARDS_URL = "https://c.y.qq.com/v8/fcg-bin/fcg_myqq_toplist.fcg?g_tk=1928093487&inCharset=utf-8&outCharset=utf-8&notice=0&format=json&uin=0&needNewCode=1&platform=h5";
    private static final String OLD_IE_UA = "Mozilla/5.0 (compatible; MSIE 9.0; Windows NT 6.1; WOW64; Trident/5.0)";

    private static final Pattern PERIOD_TAG = Pattern.compile(
            "<i class=\"play_cover__btn c_tx_link js_icon_play\" data-listkey=\".+?\" data-listname=\".+?\" data-tid=\".+?\" data-date=\".+?\" .+?</i>");
    private static final Pattern PERIOD_VALUE = Pattern.compile(
            "data-listname=\"(.+?)\" data-tid=\".*?/(.+?)\" data-date=\"(.+?)\"");

    /** period 表进程内缓存（整页榜一起刮，口径同洛雪 leaderboard.js 的 periods）。 */
    private static volatile Map<String, String> periodCache;

    private LxTxBrowse() {
    }

    // ---------------- 歌单段（推荐/热门） ----------------

    public static LxBrowse.PlaylistPage playlists(LxBrowseSearch.Fetcher fetcher, int kind, int page) throws Exception {
        if (kind == LxBrowse.KIND_HOT) {
            return parseCategory(fetcher.execute(buildCategoryRequest(HOT_CATEGORY_ID, page)), page);
        }
        // 门面 supports() 已挡掉不支持的 kind；除热门外都按推荐走。
        return parseRecommend(fetcher.execute(buildRecommendRequest(page)), page);
    }

    /** 推荐歌单请求（GET musicu，data 参数为模块 JSON 的 URL 编码）。 */
    public static LxSearch.Req buildRecommendRequest(int page) {
        JsonObject feedReq = new JsonObject();
        feedReq.addProperty("From", (page - 1) * LIST_LIMIT);
        feedReq.addProperty("Size", LIST_LIMIT);
        JsonObject param = new JsonObject();
        param.addProperty("IsReqFeed", true);
        param.add("FeedReq", feedReq);
        JsonObject playlist = new JsonObject();
        playlist.addProperty("module", "music.playlist.PlaylistSquare");
        playlist.addProperty("method", "GetRecommendWhole");
        playlist.add("param", param);
        JsonObject root = new JsonObject();
        root.add("comm", comm1602());
        root.add("playlist", playlist);
        return LxSearch.Req.get(MUSICU_GET_PREFIX + LxSearch.urlEncode(GSON.toJson(root)));
    }

    public static LxBrowse.PlaylistPage parseRecommend(String body, int page) throws Exception {
        JsonObject data = playlistData(body);
        JsonObject feedRsp = data.has("FeedRsp") && data.get("FeedRsp").isJsonObject()
                ? data.getAsJsonObject("FeedRsp") : new JsonObject();
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        result.total = intOf(feedRsp, "FromLimit", -1);
        JsonArray list = feedRsp.has("List") && feedRsp.get("List").isJsonArray()
                ? feedRsp.getAsJsonArray("List") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject entry = element.getAsJsonObject();
            if (!entry.has("Playlist") || !entry.get("Playlist").isJsonObject()) continue;
            JsonObject playlist = entry.getAsJsonObject("Playlist");
            if (!playlist.has("basic") || !playlist.get("basic").isJsonObject()) continue;
            LxBrowse.PlaylistCard card = parseBasic(playlist.getAsJsonObject("basic"));
            if (card != null) result.cards.add(card);
        }
        // Feed 流没有精确的剩余量口径：本页满额就认为还有下一页。
        result.hasMore = result.cards.size() >= LIST_LIMIT;
        return result;
    }

    /** 分类歌单请求（热门段借「官方歌单」分类，见类注释）。 */
    public static LxSearch.Req buildCategoryRequest(int categoryId, int page) {
        JsonObject param = new JsonObject();
        param.addProperty("titleid", categoryId);
        param.addProperty("caller", "0");
        param.addProperty("category_id", categoryId);
        param.addProperty("size", LIST_LIMIT);
        param.addProperty("page", page - 1);
        param.addProperty("use_page", 1);
        JsonObject playlist = new JsonObject();
        playlist.addProperty("method", "get_category_content");
        playlist.add("param", param);
        playlist.addProperty("module", "playlist.PlayListCategoryServer");
        JsonObject root = new JsonObject();
        root.add("comm", comm1602());
        root.add("playlist", playlist);
        return LxSearch.Req.get(MUSICU_GET_PREFIX + LxSearch.urlEncode(GSON.toJson(root)));
    }

    public static LxBrowse.PlaylistPage parseCategory(String body, int page) throws Exception {
        JsonObject data = playlistData(body);
        JsonObject content = data.has("content") && data.get("content").isJsonObject()
                ? data.getAsJsonObject("content") : new JsonObject();
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        result.total = intOf(content, "total_cnt", -1);
        JsonArray items = content.has("v_item") && content.get("v_item").isJsonArray()
                ? content.getAsJsonArray("v_item") : new JsonArray();
        for (JsonElement element : items) {
            if (!element.isJsonObject()) continue;
            JsonObject entry = element.getAsJsonObject();
            if (!entry.has("basic") || !entry.get("basic").isJsonObject()) continue;
            LxBrowse.PlaylistCard card = parseBasic(entry.getAsJsonObject("basic"));
            if (card != null) result.cards.add(card);
        }
        result.hasMore = result.total >= 0
                ? (long) page * LIST_LIMIT < result.total
                : result.cards.size() >= LIST_LIMIT;
        return result;
    }

    private static JsonObject comm1602() {
        JsonObject comm = new JsonObject();
        comm.addProperty("cv", 1602);
        comm.addProperty("ct", 20);
        return comm;
    }

    private static JsonObject playlistData(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 0) throw new Exception("tx browse code");
        if (!root.has("playlist") || !root.get("playlist").isJsonObject()) throw new Exception("tx browse no playlist");
        JsonObject playlist = root.getAsJsonObject("playlist");
        if (playlist.has("code") && playlist.get("code").getAsInt() != 0) throw new Exception("tx browse playlist code");
        return playlist.has("data") && playlist.get("data").isJsonObject()
                ? playlist.getAsJsonObject("data") : new JsonObject();
    }

    /** 推荐/分类共用的 basic 结构 → 歌单卡（与洛雪 filter 口径一致）。 */
    private static LxBrowse.PlaylistCard parseBasic(JsonObject basic) {
        String id = text(basic, "tid");
        if (id.isEmpty()) return null;
        String img = "";
        if (basic.has("cover") && basic.get("cover").isJsonObject()) {
            JsonObject cover = basic.getAsJsonObject("cover");
            img = text(cover, "medium_url");
            if (img.isEmpty()) img = text(cover, "default_url");
        }
        String author = "";
        if (basic.has("creator") && basic.get("creator").isJsonObject()) {
            author = LxSearchText.decodeName(text(basic.getAsJsonObject("creator"), "nick"));
        }
        return new LxBrowse.PlaylistCard(PLATFORM, id,
                LxSearchText.decodeName(text(basic, "title")), img, author,
                LxBrowse.formatPlayCount(longOf(basic, "play_cnt")),
                cleanDesc(text(basic, "desc")),
                intOf(basic, "song_cnt", -1));
    }

    // ---------------- 歌单详情 ----------------

    public static LxBrowse.Detail playlistDetail(LxBrowseSearch.Fetcher fetcher, String playlistId, int page, String seatSourceId) throws Exception {
        String body = fetcher.execute(buildPlaylistDetailRequest(playlistId));
        try {
            return parsePlaylistDetail(body, seatSourceId);
        } catch (Exception mainFailed) {
            // 主路径 code/subcode 非 0 或无 cdlist：走备用 uniform_get_Dissinfo（洛雪同口径）。
            String backupBody = fetcher.execute(buildPlaylistDetailBackupRequest(playlistId));
            return parsePlaylistDetailBackup(backupBody, seatSourceId);
        }
    }

    public static LxSearch.Req buildPlaylistDetailRequest(String playlistId) {
        String url = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&new_format=1&disstid="
                + LxSearch.urlEncode(playlistId)
                + "&loginUin=0&hostUin=0&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0";
        LxSearch.Req req = LxSearch.Req.get(url);
        req.headers.put("Origin", "https://y.qq.com");
        req.headers.put("Referer", "https://y.qq.com/n/yqq/playsquare/" + playlistId + ".html");
        return req;
    }

    public static LxBrowse.Detail parsePlaylistDetail(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 0) throw new Exception("tx detail code");
        if (!root.has("subcode") || root.get("subcode").getAsInt() != 0) throw new Exception("tx detail subcode");
        if (!root.has("cdlist") || !root.get("cdlist").isJsonArray() || root.getAsJsonArray("cdlist").isEmpty()) {
            throw new Exception("tx detail no cdlist");
        }
        JsonObject cd = root.getAsJsonArray("cdlist").get(0).getAsJsonObject();
        LxBrowse.Detail detail = new LxBrowse.Detail();
        detail.name = LxSearchText.decodeName(text(cd, "dissname"));
        detail.img = text(cd, "logo");
        detail.author = LxSearchText.decodeName(text(cd, "nickname"));
        detail.playCount = LxBrowse.formatPlayCount(longOf(cd, "visitnum"));
        detail.desc = cleanDesc(text(cd, "desc"));
        JsonArray songs = cd.has("songlist") && cd.get("songlist").isJsonArray()
                ? cd.getAsJsonArray("songlist") : new JsonArray();
        detail.total = songs.size();
        for (JsonElement element : songs) {
            if (!element.isJsonObject()) continue;
            MusicSong song = LxTxSearch.parseItem(element.getAsJsonObject(), seatSourceId);
            if (song != null) detail.songs.add(song);
        }
        detail.hasMore = false;
        return detail;
    }

    public static LxSearch.Req buildPlaylistDetailBackupRequest(String playlistId) {
        JsonObject comm = new JsonObject();
        comm.addProperty("cv", 4747474);
        comm.addProperty("ct", 24);
        comm.addProperty("format", "json");
        comm.addProperty("inCharset", "utf-8");
        comm.addProperty("outCharset", "utf-8");
        comm.addProperty("platform", "yqq.json");
        comm.addProperty("needNewCode", 1);
        comm.addProperty("uin", 0);
        JsonObject param = new JsonObject();
        param.addProperty("disstid", Long.parseLong(playlistId.trim()));
        param.addProperty("userinfo", 1);
        param.addProperty("tag", 1);
        param.addProperty("orderlist", 1);
        param.addProperty("song_begin", 0);
        param.addProperty("song_num", 100000);
        param.addProperty("onlysonglist", 0);
        param.addProperty("enc_host_uin", "");
        JsonObject req1 = new JsonObject();
        req1.addProperty("module", "music.srfDissInfo.aiDissInfo");
        req1.addProperty("method", "uniform_get_Dissinfo");
        req1.add("param", param);
        JsonObject root = new JsonObject();
        root.add("comm", comm);
        root.add("req_1", req1);
        LxSearch.Req req = LxSearch.Req.post(MUSICU_URL, GSON.toJson(root), "application/json; charset=utf-8");
        req.headers.put("Origin", "https://y.qq.com");
        req.headers.put("Referer", "https://y.qq.com/n/yqq/playsquare/" + playlistId + ".html");
        return req;
    }

    public static LxBrowse.Detail parsePlaylistDetailBackup(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 0) throw new Exception("tx detail backup code");
        if (!root.has("req_1") || !root.get("req_1").isJsonObject()) throw new Exception("tx detail backup no req_1");
        JsonObject req1 = root.getAsJsonObject("req_1");
        if (req1.has("code") && req1.get("code").getAsInt() != 0) throw new Exception("tx detail backup req code");
        JsonObject data = req1.has("data") && req1.get("data").isJsonObject()
                ? req1.getAsJsonObject("data") : new JsonObject();
        LxBrowse.Detail detail = new LxBrowse.Detail();
        if (data.has("dirinfo") && data.get("dirinfo").isJsonObject()) {
            JsonObject info = data.getAsJsonObject("dirinfo");
            detail.name = LxSearchText.decodeName(text(info, "title"));
            detail.img = text(info, "picurl");
            detail.author = LxSearchText.decodeName(text(info, "host_nick"));
            detail.playCount = LxBrowse.formatPlayCount(longOf(info, "listennum"));
            detail.desc = cleanDesc(text(info, "desc"));
        }
        JsonArray songs = data.has("songlist") && data.get("songlist").isJsonArray()
                ? data.getAsJsonArray("songlist") : new JsonArray();
        detail.total = intOf(data, "total_song_num", songs.size());
        for (JsonElement element : songs) {
            if (!element.isJsonObject()) continue;
            MusicSong song = LxTxSearch.parseItem(element.getAsJsonObject(), seatSourceId);
            if (song != null) detail.songs.add(song);
        }
        detail.hasMore = false;
        return detail;
    }

    // ---------------- 排行榜 ----------------

    public static List<LxBrowse.BoardCard> boards(LxBrowseSearch.Fetcher fetcher) throws Exception {
        try {
            List<LxBrowse.BoardCard> dynamic = parseBoards(fetcher.execute(buildBoardsRequest()));
            if (!dynamic.isEmpty()) return dynamic;
        } catch (Exception ignored) {
            // 动态榜单接口失败/为空时回退硬编码榜表（无封面）。
        }
        return hardcodedBoards();
    }

    public static LxSearch.Req buildBoardsRequest() {
        return LxSearch.Req.get(BOARDS_URL);
    }

    public static List<LxBrowse.BoardCard> parseBoards(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 0) throw new Exception("tx boards code");
        JsonObject data = root.has("data") && root.get("data").isJsonObject()
                ? root.getAsJsonObject("data") : new JsonObject();
        JsonArray list = data.has("topList") && data.get("topList").isJsonArray()
                ? data.getAsJsonArray("topList") : new JsonArray();
        List<LxBrowse.BoardCard> boards = new ArrayList<>();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = text(item, "id");
            if (id.isEmpty() || "201".equals(id)) continue; // 排除 MV 榜（洛雪同口径）
            String name = text(item, "topTitle");
            if (name.startsWith("巅峰榜·")) name = name.substring("巅峰榜·".length());
            if (!name.endsWith("榜")) name = name + "榜";
            if (name.isEmpty() || "榜".equals(name)) continue;
            boards.add(new LxBrowse.BoardCard(PLATFORM, id, name, text(item, "picUrl")));
        }
        if (boards.isEmpty()) throw new Exception("tx boards empty");
        return boards;
    }

    /** 硬编码 25 榜（洛雪 tx/leaderboard.js 的 boardList 原表；只有名与 bangid、无封面）。 */
    public static List<LxBrowse.BoardCard> hardcodedBoards() {
        List<LxBrowse.BoardCard> boards = new ArrayList<>();
        boards.add(new LxBrowse.BoardCard(PLATFORM, "4", "流行指数榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "26", "热歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "27", "新歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "62", "飙升榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "58", "说唱榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "57", "喜力电音榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "28", "网络歌曲榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "5", "内地榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "3", "欧美榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "59", "香港地区榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "16", "韩国榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "60", "抖快榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "29", "影视金曲榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "17", "日本榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "52", "腾讯音乐人原创榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "36", "K歌金曲榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "61", "台湾地区榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "63", "DJ舞曲榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "64", "综艺新歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "65", "国风热歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "67", "听歌识曲榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "72", "动漫音乐榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "73", "游戏音乐榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "75", "有声榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "131", "校园音乐人排行榜", ""));
        return boards;
    }

    public static LxSinger.SongPage boardSongs(LxBrowseSearch.Fetcher fetcher, String bangid, int page, String seatSourceId) throws Exception {
        String period = periodOf(fetcher, bangid);
        String body = fetcher.execute(buildBoardSongsRequest(bangid, period));
        return parseBoardSongs(body, seatSourceId);
    }

    /** 取某榜的 period：先查进程内缓存，没有就整页刮一次；刮不到该榜时用空串试探（调用方直接发请求，失败才抛）。 */
    private static String periodOf(LxBrowseSearch.Fetcher fetcher, String bangid) {
        Map<String, String> cache = periodCache;
        if (cache == null) {
            try {
                cache = parsePeriods(fetcher.execute(buildPeriodRequest()));
                if (!cache.isEmpty()) periodCache = cache;
            } catch (Exception ignored) {
                cache = new LinkedHashMap<>();
            }
        }
        String period = cache.get(bangid);
        return period == null ? "" : period;
    }

    public static LxSearch.Req buildPeriodRequest() {
        return LxSearch.Req.get(PERIOD_URL);
    }

    /** 从 top.html 里抠各榜 period（正则与洛雪 leaderboard.js 的 regExps 一致）：bangid → period。 */
    public static Map<String, String> parsePeriods(String html) {
        Map<String, String> periods = new LinkedHashMap<>();
        if (html == null) return periods;
        Matcher tags = PERIOD_TAG.matcher(html);
        while (tags.find()) {
            Matcher value = PERIOD_VALUE.matcher(tags.group());
            if (value.find()) periods.put(value.group(2), value.group(3));
        }
        return periods;
    }

    public static LxSearch.Req buildBoardSongsRequest(String bangid, String period) {
        JsonObject param = new JsonObject();
        param.addProperty("topid", Integer.parseInt(bangid.trim()));
        param.addProperty("num", BOARD_LIMIT);
        param.addProperty("period", period == null ? "" : period);
        JsonObject toplist = new JsonObject();
        toplist.addProperty("module", "musicToplist.ToplistInfoServer");
        toplist.addProperty("method", "GetDetail");
        toplist.add("param", param);
        JsonObject comm = new JsonObject();
        comm.addProperty("uin", 0);
        comm.addProperty("format", "json");
        comm.addProperty("ct", 20);
        comm.addProperty("cv", 1859);
        JsonObject root = new JsonObject();
        root.add("toplist", toplist);
        root.add("comm", comm);
        LxSearch.Req req = LxSearch.Req.post(MUSICU_URL, GSON.toJson(root), "application/json; charset=utf-8");
        req.headers.put("User-Agent", OLD_IE_UA);
        return req;
    }

    public static LxSinger.SongPage parseBoardSongs(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 0) throw new Exception("tx board songs code");
        JsonObject data = new JsonObject();
        if (root.has("toplist") && root.get("toplist").isJsonObject()) {
            JsonObject toplist = root.getAsJsonObject("toplist");
            if (toplist.has("code") && toplist.get("code").getAsInt() != 0) throw new Exception("tx board songs toplist code");
            if (toplist.has("data") && toplist.get("data").isJsonObject()) data = toplist.getAsJsonObject("data");
        }
        JsonArray list = data.has("songInfoList") && data.get("songInfoList").isJsonArray()
                ? data.getAsJsonArray("songInfoList") : new JsonArray();
        LxSinger.SongPage result = new LxSinger.SongPage();
        result.total = list.size();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = LxTxSearch.parseItem(element.getAsJsonObject(), seatSourceId);
            if (song != null) result.songs.add(song);
        }
        if (result.songs.isEmpty() && result.total > 0) throw new Exception("tx board songs unusable");
        if (result.total == 0) throw new Exception("tx board songs empty");
        result.hasMore = false;
        return result;
    }

    // ---------------- 歌单搜索 ----------------

    public static LxBrowse.PlaylistPage searchPlaylists(LxBrowseSearch.Fetcher fetcher, String keyword, int page) throws Exception {
        return parseSearchPlaylists(fetcher.execute(buildSearchPlaylistsRequest(keyword, page)), page);
    }

    public static LxSearch.Req buildSearchPlaylistsRequest(String keyword, int page) {
        String url = "http://c.y.qq.com/soso/fcgi-bin/client_music_search_songlist?page_no=" + (page - 1)
                + "&num_per_page=" + SEARCH_LIMIT + "&format=json&query=" + LxSearch.urlEncode(keyword)
                + "&remoteplace=txt.yqq.playlist&inCharset=utf8&outCharset=utf-8";
        LxSearch.Req req = LxSearch.Req.get(url);
        req.headers.put("User-Agent", OLD_IE_UA);
        req.headers.put("Referer", "http://y.qq.com/portal/search.html");
        return req;
    }

    public static LxBrowse.PlaylistPage parseSearchPlaylists(String body, int page) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 0) throw new Exception("tx search playlists code");
        JsonObject data = root.has("data") && root.get("data").isJsonObject()
                ? root.getAsJsonObject("data") : new JsonObject();
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        result.total = intOf(data, "sum", -1);
        JsonArray list = data.has("list") && data.get("list").isJsonArray()
                ? data.getAsJsonArray("list") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = text(item, "dissid");
            if (id.isEmpty()) continue;
            String author = "";
            if (item.has("creator") && item.get("creator").isJsonObject()) {
                author = LxSearchText.decodeName(text(item.getAsJsonObject("creator"), "name"));
            }
            // 洛雪对 introduction 做了两遍实体解码（原文里实体被转义了两次），照此复刻。
            String desc = LxSearchText.decodeName(LxSearchText.decodeName(text(item, "introduction")))
                    .replace("<br>", "\n");
            result.cards.add(new LxBrowse.PlaylistCard(PLATFORM, id,
                    LxSearchText.decodeName(text(item, "dissname")), text(item, "imgurl"), author,
                    LxBrowse.formatPlayCount(longOf(item, "listennum")), desc,
                    intOf(item, "song_count", -1)));
        }
        result.hasMore = result.total >= 0
                ? (long) page * SEARCH_LIMIT < result.total
                : !result.cards.isEmpty();
        return result;
    }

    // ---------------- 共用 ----------------

    private static String cleanDesc(String raw) {
        return LxSearchText.decodeName(raw == null ? "" : raw).replace("<br>", "\n");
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
            return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsLong() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static int intOf(JsonObject obj, String key, int fallback) {
        try {
            return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsInt() : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }
}
