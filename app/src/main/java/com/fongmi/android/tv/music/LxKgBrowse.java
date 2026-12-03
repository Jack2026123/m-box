package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 酷狗浏览线（升级版67 第 3 条）：对照洛雪 kg/songList.js 与 kg/leaderboard.js 移植，全部无签名。
 * 广场：推荐 t=5 / 热门 t=6（每页 20 条）；推荐且第 1 页时再合并专用推荐接口
 * guess_special_recommend（请求体与 UA 是洛雪写死值，失败/异常只跳过合并、带一次重试），
 * 其 special_list 走同一 filterList 前置合并、按歌单 id 去重——合并口径与详情定案都写在下面。
 * 歌单详情（本批定案，不走洛雪主路径的网关 album_audio 二段补全）：详情页 HTML 里
 * global.data 的内嵌清单字段本身齐全（hash/audio_id/各档 filesize 与 hash 都在），直接按
 * songList.js 现成的 filterData 映射成本类解析；歌单名/封面抠 global={...} 的 name/pic，
 * 简介抠 specailIntroduceWrap div，一次拉全、hasMore=false。
 * 详情页域名按 2026-11-07 沙箱活测纠偏：洛雪源码写 www2.kugou.com（单 kugou），实测该域名
 * 已 404（错误页里没有 global.data），与广场同名的 www2.kugou.kugou.com（双 kugou）返回 200、
 * 页面字节数与调研记录的 112KB 吻合，故详情走双 kugou 域名；广场域名双 kugou 是源码原样。
 * 排行榜动态接口优先（只收 isvol==1、imgurl 的 {size} 换 240 作封面），失败/为空回退洛雪
 * 硬编码 51 榜（无封面）；榜内歌曲 rank/song 真分页 100/页。歌单搜索走 msearchretry。
 * 歌曲命门与搜索/歌手线同契约：songmid=audio_id、hash 主档、_types 每档带自己的 hash，
 * 缺 audio_id 或主 hash 的条目一律丢弃。
 */
public class LxKgBrowse {

    public static final String PLATFORM = "kg";

    private static final int PLAYLIST_LIMIT = 20;
    private static final int BOARD_LIMIT = 100;
    private static final int SEARCH_LIMIT = 20;

    private static final String SPECIAL_URL = "http://www2.kugou.kugou.com/yueku/v9/special/getSpecial";
    private static final String RECOMMEND_URL = "http://everydayrec.service.kugou.com/guess_special_recommend";
    private static final String RECOMMEND_UA = "KuGou2012-8275-web_browser_event_handler";
    /** 推荐接口请求体（songList.js 写死值，含写死的 userid/clienttime，原样照抄）。 */
    private static final String RECOMMEND_BODY = "{\"appid\":1001,\"clienttime\":1566798337219,\"clientver\":8275,"
            + "\"key\":\"f1f93580115bb106680d2375f8032d96\",\"mid\":\"21511157a05844bd085308bc76ef3343\","
            + "\"platform\":\"pc\",\"userid\":\"262643156\",\"return_min\":6,\"return_max\":15}";
    private static final String DETAIL_URL_PREFIX = "http://www2.kugou.kugou.com/yueku/v9/special/single/";
    /** gcid 全球歌单（移动端分享链接 gcid_xxx）详情页：m.kugou.com/songlist/gcid_xxx/。 */
    private static final String GCID_DETAIL_URL_PREFIX = "https://m.kugou.com/songlist/";
    private static final String BOARDS_URL = "http://mobilecdnbj.kugou.com/api/v5/rank/list?version=9108&plat=0&showtype=2&parentid=0&apiver=6&area_code=1&withsong=1";
    private static final String BOARD_SONGS_URL = "http://mobilecdnbj.kugou.com/api/v3/rank/song";
    private static final String SEARCH_URL = "http://msearchretry.kugou.com/api/v3/search/special";

    private static final Pattern LIST_DATA = Pattern.compile("global\\.data = (\\[.+]);");
    private static final Pattern LIST_INFO = Pattern.compile("global = \\{[\\s\\S]+?name: \"(.+)\"[\\s\\S]+?pic: \"(.+)\"[\\s\\S]+?\\};");
    private static final String DESC_PREFIX = "<div class=\"pc_specail_text pc_singer_tab_content\" id=\"specailIntroduceWrap\">";

    private LxKgBrowse() {
    }

    // ---------------- 歌单广场（推荐/热门） ----------------

    public static LxSearch.Req buildPlaylistsRequest(int kind, int page) {
        int t = kind == LxBrowse.KIND_HOT ? 6 : 5;
        return LxSearch.Req.get(SPECIAL_URL + "?is_ajax=1&cdn=cdn&t=" + t + "&c=&p=" + page);
    }

    public static LxSearch.Req buildRecommendRequest() {
        LxSearch.Req req = LxSearch.Req.post(RECOMMEND_URL, RECOMMEND_BODY, "application/json");
        req.headers.put("User-Agent", RECOMMEND_UA);
        return req;
    }

    public static LxBrowse.PlaylistPage playlists(LxBrowseSearch.Fetcher fetcher, int kind, int page) throws Exception {
        LxBrowse.PlaylistPage result = parsePlaylists(fetcher.execute(buildPlaylistsRequest(kind, page)));
        if (kind == LxBrowse.KIND_RECOMMEND && page == 1) {
            // 专用推荐只在无标签+第 1 页+推荐排序时触发（洛雪 getList 口径）：失败就只用广场结果。
            try {
                List<LxBrowse.PlaylistCard> recommend = fetchRecommend(fetcher);
                if (!recommend.isEmpty()) {
                    Set<String> seen = new HashSet<>();
                    List<LxBrowse.PlaylistCard> merged = new ArrayList<>();
                    for (LxBrowse.PlaylistCard card : recommend) {
                        if (seen.add(card.id)) merged.add(card);
                    }
                    for (LxBrowse.PlaylistCard card : result.cards) {
                        if (seen.add(card.id)) merged.add(card);
                    }
                    result.cards.clear();
                    result.cards.addAll(merged);
                }
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    /** 推荐接口带一次重试（2026-11-07 活测首打曾连接被断、重试即通，链路略毛躁）。 */
    private static List<LxBrowse.PlaylistCard> fetchRecommend(LxBrowseSearch.Fetcher fetcher) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                return parseRecommendPlaylists(fetcher.execute(buildRecommendRequest()));
            } catch (Exception e) {
                last = e;
            }
        }
        throw last == null ? new Exception("kg recommend failed") : last;
    }

    /** 广场响应 → 歌单页：special_db[] 经 filterList 映射；广场响应不带总数，hasMore 按本页满 20 条估算。 */
    public static LxBrowse.PlaylistPage parsePlaylists(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("status") || root.get("status").getAsInt() != 1) throw new Exception("kg special status");
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        JsonArray list = root.has("special_db") && root.get("special_db").isJsonArray() ? root.getAsJsonArray("special_db") : new JsonArray();
        result.cards.addAll(filterList(list));
        result.total = -1;
        result.hasMore = result.cards.size() >= PLAYLIST_LIMIT;
        return result;
    }

    /** 推荐响应 → 歌单卡：data.special_list[] 走与广场同一个 filterList。 */
    public static List<LxBrowse.PlaylistCard> parseRecommendPlaylists(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("status") || root.get("status").getAsInt() != 1) throw new Exception("kg recommend status");
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        JsonArray list = data.has("special_list") && data.get("special_list").isJsonArray() ? data.getAsJsonArray("special_list") : new JsonArray();
        return filterList(list);
    }

    /**
     * filterList（广场与推荐共用）：id='id_'+specialid、author=nickname、img=img||imgurl
     * （{size} 统一换 240）、play_count=total_play_count（已格式化文本）|| formatPlayCount(play_count)、
     * desc=intro。歌曲数口径：广场实测 songcount 字段缺失、song_count 恒 0，都不可用时 total=-1。
     */
    private static List<LxBrowse.PlaylistCard> filterList(JsonArray list) {
        List<LxBrowse.PlaylistCard> out = new ArrayList<>();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String specialId = text(item, "specialid");
            String name = LxSearchText.decodeName(text(item, "specialname"));
            if (specialId.isEmpty() || name.isEmpty()) continue;
            String img = text(item, "img");
            if (img.isEmpty()) img = text(item, "imgurl");
            if (!img.isEmpty()) img = img.replace("{size}", "240");
            String playCount = text(item, "total_play_count");
            if (playCount.isEmpty()) playCount = playCountText(text(item, "play_count"));
            long songCount = longOf(item, "songcount");
            if (songCount <= 0) songCount = longOf(item, "song_count");
            out.add(new LxBrowse.PlaylistCard(PLATFORM, "id_" + specialId, name, img,
                    LxSearchText.decodeName(text(item, "nickname")), playCount,
                    LxSearchText.decodeName(text(item, "intro")), songCount > 0 ? (int) songCount : -1));
        }
        return out;
    }

    // ---------------- 排行榜列表 ----------------

    public static LxSearch.Req buildBoardsRequest() {
        return LxSearch.Req.get(BOARDS_URL);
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

    /** 动态榜单响应 → 榜卡：data.info[] 只收 isvol==1，id=rankid、imgurl 的 {size} 换 240 作封面。 */
    public static List<LxBrowse.BoardCard> parseBoards(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("errcode") || root.get("errcode").getAsInt() != 0) throw new Exception("kg boards errcode");
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        List<LxBrowse.BoardCard> out = new ArrayList<>();
        JsonArray list = data.has("info") && data.get("info").isJsonArray() ? data.getAsJsonArray("info") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (longOf(item, "isvol") != 1) continue;
            String id = text(item, "rankid");
            String name = text(item, "rankname");
            if (id.isEmpty() || name.isEmpty()) continue;
            String img = text(item, "imgurl");
            if (!img.isEmpty()) img = img.replace("{size}", "240");
            out.add(new LxBrowse.BoardCard(PLATFORM, id, name, img));
        }
        return out;
    }

    /** 洛雪 leaderboard.js 现行 boardList 硬编码 51 榜（无封面），动态接口失败/为空时兜底。 */
    public static List<LxBrowse.BoardCard> hardcodedBoards() {
        String[][] boards = {
                {"8888", "TOP500"}, {"6666", "飙升榜"}, {"59703", "蜂鸟流行音乐榜"}, {"52144", "抖音热歌榜"},
                {"52767", "快手热歌榜"}, {"24971", "DJ热歌榜"}, {"23784", "网络红歌榜"}, {"44412", "说唱先锋榜"},
                {"31308", "内地榜"}, {"33160", "电音榜"}, {"31313", "香港地区榜"}, {"51341", "民谣榜"},
                {"54848", "台湾地区榜"}, {"31310", "欧美榜"}, {"33162", "ACG新歌榜"}, {"31311", "韩国榜"},
                {"31312", "日本榜"}, {"49225", "80后热歌榜"}, {"49223", "90后热歌榜"}, {"49224", "00后热歌榜"},
                {"33165", "粤语金曲榜"}, {"33166", "欧美金曲榜"}, {"33163", "影视金曲榜"}, {"51340", "伤感榜"},
                {"35811", "会员专享榜"}, {"37361", "雷达榜"}, {"21101", "分享榜"}, {"46910", "综艺新歌榜"},
                {"30972", "酷狗音乐人原创榜"}, {"60170", "闽南语榜"}, {"65234", "儿歌榜"}, {"4681", "美国BillBoard榜"},
                {"25028", "Beatport电子舞曲榜"}, {"4680", "英国单曲榜"}, {"38623", "韩国Melon音乐榜"}, {"42807", "joox本地热歌榜"},
                {"36107", "小语种热歌榜"}, {"4673", "日本公信榜"}, {"46868", "日本SPACE SHOWER榜"}, {"42808", "KKBOX风云榜"},
                {"60171", "越南语榜"}, {"60172", "泰语榜"}, {"59895", "R&B榜"}, {"59896", "摇滚榜"},
                {"59897", "爵士榜"}, {"59898", "乡村音乐榜"}, {"59900", "纯音乐榜"}, {"59899", "古典榜"},
                {"22603", "5sing音乐榜"}, {"21335", "繁星音乐榜"}, {"33161", "古风新歌榜"},
        };
        List<LxBrowse.BoardCard> out = new ArrayList<>();
        for (String[] board : boards) out.add(new LxBrowse.BoardCard(PLATFORM, board[0], board[1], ""));
        return out;
    }

    // ---------------- 榜内歌曲 ----------------

    public static LxSearch.Req buildBoardSongsRequest(String bangid, int page) {
        String url = BOARD_SONGS_URL + "?version=9108&ranktype=1&plat=0&pagesize=" + BOARD_LIMIT
                + "&area_code=1&page=" + page + "&rankid=" + LxSearch.urlEncode(bangid)
                + "&with_res_tag=0&show_portrait_mv=1";
        return LxSearch.Req.get(url);
    }

    public static LxSinger.SongPage boardSongs(LxBrowseSearch.Fetcher fetcher, String bangid, int page, String seatSourceId) throws Exception {
        return parseBoardSongs(fetcher.execute(buildBoardSongsRequest(bangid, page)), page, seatSourceId);
    }

    /** 榜单歌曲响应 → 歌曲页：data.info[] 映射，data.total 真总数、每页 100 真分页。 */
    public static LxSinger.SongPage parseBoardSongs(String body, int page, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("errcode") || root.get("errcode").getAsInt() != 0) throw new Exception("kg board songs errcode");
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxSinger.SongPage result = new LxSinger.SongPage();
        result.total = (int) longOf(data, "total");
        if (!data.has("total")) result.total = -1;
        JsonArray list = data.has("info") && data.get("info").isJsonArray() ? data.getAsJsonArray("info") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = parseBoardItem(element.getAsJsonObject(), seatSourceId);
            if (song != null) result.songs.add(song);
        }
        result.hasMore = result.total >= 0 ? !result.songs.isEmpty() && (long) page * BOARD_LIMIT < result.total
                : !result.songs.isEmpty();
        return result;
    }

    /**
     * 榜内条目 → MusicSong（leaderboard.js filterData 口径）：songmid=audio_id、hash=hash、
     * singer=authors 拼接、albumName=remark（实测常与歌名相同，并非真专辑名，照源码原样）、
     * 音质键 filesize/'320filesize'/sqfilesize/filesize_high 配 hash/'320hash'/sqhash/hash_high。
     */
    static MusicSong parseBoardItem(JsonObject item, String seatSourceId) {
        String audioId = text(item, "audio_id");
        String hash = text(item, "hash");
        if (audioId.isEmpty() || hash.isEmpty()) return null;
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        addType(types, sizes, hashes, "128k", longOf(item, "filesize"), hash);
        addType(types, sizes, hashes, "320k", longOf(item, "320filesize"), text(item, "320hash"));
        addType(types, sizes, hashes, "flac", longOf(item, "sqfilesize"), text(item, "sqhash"));
        addType(types, sizes, hashes, "flac24bit", longOf(item, "filesize_high"), text(item, "hash_high"));
        List<String> singerNames = new ArrayList<>();
        if (item.has("authors") && item.get("authors").isJsonArray()) {
            for (JsonElement author : item.getAsJsonArray("authors")) {
                if (author.isJsonObject()) singerNames.add(text(author.getAsJsonObject(), "author_name"));
            }
        }
        String singer = LxSearchText.joinSingers(singerNames);
        String name = LxSearchText.decodeName(text(item, "songname"));
        if (name.isEmpty()) return null;
        String albumName = LxSearchText.decodeName(text(item, "remark"));
        String albumId = text(item, "album_id");
        long durationSec = longOf(item, "duration");
        return buildSong(audioId, hash, name, singer, albumName, albumId, durationSec * 1000L, seatSourceId, types, sizes, hashes);
    }

    // ---------------- 歌单详情（HTML 直抠，不走网关二段补全） ----------------

    public static LxSearch.Req buildPlaylistDetailRequest(String playlistId) {
        String specialId = playlistId == null ? "" : playlistId.trim();
        // gcid 全球歌单（带 gcid_ 前缀的字母数字混合 id）：走移动端 songlist 详情页，与纯数字 specialid 两套 URL。
        if (specialId.startsWith("gcid_")) {
            return LxSearch.Req.get(GCID_DETAIL_URL_PREFIX + LxSearch.urlEncode(specialId) + "/");
        }
        if (specialId.startsWith("id_")) specialId = specialId.substring(3);
        return LxSearch.Req.get(DETAIL_URL_PREFIX + LxSearch.urlEncode(specialId) + "-5-9999.html");
    }

    public static LxBrowse.Detail playlistDetail(LxBrowseSearch.Fetcher fetcher, String playlistId, int page, String seatSourceId) throws Exception {
        // page 在主路径里不用：详情页一次带全量清单（9999 上限），本地整单返回。
        String id = playlistId == null ? "" : playlistId.trim();
        if (id.startsWith("gcid_")) {
            // 完整链路：gcid 解码成 global_collection_id → 匿名分页接口拉全量歌曲；失败回退 HTML 预览（前 10 首）。
            try {
                return fetchGcidDetail(fetcher, id, seatSourceId);
            } catch (Exception e) {
                return parseGcidHtml(fetcher.execute(buildPlaylistDetailRequest(id)), seatSourceId);
            }
        }
        return parseDetailHtml(fetcher.execute(buildPlaylistDetailRequest(id)), seatSourceId);
    }

    /**
     * 详情页 HTML → Detail：正则抠 global.data 歌曲清单（filterData 直映射，不走网关补全）、
     * global={...} 的 name/pic、specailIntroduceWrap div 的简介；抠不到清单视为页面失效抛错。
     */
    public static LxBrowse.Detail parseDetailHtml(String html, String seatSourceId) throws Exception {
        if (html == null) throw new Exception("kg detail empty");
        Matcher listMatcher = LIST_DATA.matcher(html);
        if (!listMatcher.find()) throw new Exception("kg detail global.data not found");
        JsonArray list = JsonParser.parseString(listMatcher.group(1)).getAsJsonArray();
        LxBrowse.Detail detail = new LxBrowse.Detail();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = parseDetailItem(element.getAsJsonObject(), seatSourceId);
            if (song != null) detail.songs.add(song);
        }
        Matcher infoMatcher = LIST_INFO.matcher(html);
        if (infoMatcher.find()) {
            detail.name = LxSearchText.decodeName(infoMatcher.group(1));
            detail.img = infoMatcher.group(2);
        }
        detail.desc = parseHtmlDesc(html);
        detail.total = detail.songs.size();
        detail.hasMore = false;
        return detail;
    }

    /** 简介 div 抠取（songList.js parseHtmlDesc 口径）：前缀定位后取到第一个 </div> 为止。 */
    static String parseHtmlDesc(String html) {
        int index = html.indexOf(DESC_PREFIX);
        if (index < 0) return "";
        String after = html.substring(index + DESC_PREFIX.length());
        int end = after.indexOf("</div>");
        if (end < 0) return "";
        return LxSearchText.decodeName(after.substring(0, end).trim());
    }

    // ---------------- gcid 完整拉取（解码 + 匿名分页接口，洛雪 getUserListDetail2 链路） ----------------

    /** gcid 解码接口：t.kugou.com/v1/songlist/batch_decode，POST JSON。 */
    private static final String GCID_DECODE_URL = "https://t.kugou.com/v1/songlist/batch_decode";
    /** global_collection_id 分页拉歌接口：pubsongscdn.tx.kugou.com/v2/get_other_list_file。 */
    private static final String GCID_SONGS_URL = "http://pubsongscdn.tx.kugou.com/v2/get_other_list_file";
    /** android 签名盐（洛雪 util.js signatureParams）。 */
    private static final String KG_SIGN_ANDROID = "OIlwieks28dk2k092lksi2UIkp";

    /**
     * 洛雪 kg signatureParams：md5(盐 + 排序后的参数字段串(无 & 连接) + body + 盐)。
     * 参数串按 & 拆分后字典序排序；body 为 JSON 串（GET 无 body 传空）。
     */
    static String kgSignature(String params, String body) {
        String[] fields = params.split("&");
        java.util.Arrays.sort(fields);
        StringBuilder sb = new StringBuilder();
        for (String f : fields) sb.append(f);
        String input = KG_SIGN_ANDROID + sb + (body == null ? "" : body) + KG_SIGN_ANDROID;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(input.getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b & 0xFF));
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** gcid_xxx → global_collection_id（如 collection_3_2102271687_8_0）。 */
    static String decodeGcid(LxBrowseSearch.Fetcher fetcher, String gcid) throws Exception {
        String params = "dfid=-&appid=1005&mid=0&clientver=20109&clienttime="
                + System.currentTimeMillis() + "&uuid=-";
        String body = "{\"ret_info\":1,\"data\":[{\"id\":\"" + gcid + "\",\"id_type\":2}]}";
        String url = GCID_DECODE_URL + "?" + params + "&signature=" + kgSignature(params, body);
        LxSearch.Req req = LxSearch.Req.post(url, body, "application/json");
        req.headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 10; HUAWEI HMA-AL00) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/83.0.4103.106 Mobile Safari/537.36");
        req.headers.put("Referer", "https://m.kugou.com/");
        String resp = fetcher.execute(req);
        JsonObject root = JsonParser.parseString(resp).getAsJsonObject();
        if (root.has("err_code") && root.get("err_code").getAsInt() != 0) throw new Exception("kg gcid decode " + root.get("err_code").getAsInt());
        JsonArray list = root.has("data") && root.getAsJsonObject("data").has("list")
                ? root.getAsJsonObject("data").getAsJsonArray("list") : new JsonArray();
        if (list.size() == 0 || !list.get(0).isJsonObject()) throw new Exception("kg gcid decode empty");
        String id = text(list.get(0).getAsJsonObject(), "global_collection_id");
        if (id.isEmpty()) throw new Exception("kg gcid decode no id");
        return id;
    }

    /** global_collection_id → 全量歌曲（get_other_list_file 分页，单页最多 300）。 */
    static List<MusicSong> fetchGcidSongs(LxBrowseSearch.Fetcher fetcher, String globalCollectionId, String seatSourceId) throws Exception {
        List<MusicSong> out = new ArrayList<>();
        int page = 1;
        int count = Integer.MAX_VALUE;
        while (out.size() < count) {
            String params = "specialid=0&need_sort=1&module=CloudMusic&clientver=11409&pagesize=300"
                    + "&global_collection_id=" + globalCollectionId + "&userid=0&page=" + page
                    + "&type=1&area_code=1&appid=1005";
            String url = GCID_SONGS_URL + "?" + params + "&signature=" + kgSignature(params, "");
            String resp = fetcher.execute(LxSearch.Req.get(url));
            JsonObject root = JsonParser.parseString(resp).getAsJsonObject();
            if (root.has("error_code") && root.get("error_code").getAsInt() != 0) throw new Exception("kg gcid songs " + root.get("error_code").getAsInt());
            JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
            if (data.has("count")) count = data.get("count").getAsInt();
            JsonArray info = data.has("info") && data.get("info").isJsonArray() ? data.getAsJsonArray("info") : new JsonArray();
            if (info.size() == 0) break;
            for (JsonElement e : info) {
                if (!e.isJsonObject()) continue;
                MusicSong song = parseGcidItem(e.getAsJsonObject(), seatSourceId);
                if (song != null) out.add(song);
            }
            page++;
        }
        return out;
    }

    /** gcid 完整详情：decodeGcid + 分页拉全量，头信息从详情页 HTML 兜底（name/author/img）。 */
    static LxBrowse.Detail fetchGcidDetail(LxBrowseSearch.Fetcher fetcher, String gcid, String seatSourceId) throws Exception {
        String globalCollectionId = decodeGcid(fetcher, gcid);
        List<MusicSong> songs = fetchGcidSongs(fetcher, globalCollectionId, seatSourceId);
        LxBrowse.Detail detail = new LxBrowse.Detail();
        detail.songs.addAll(songs);
        detail.total = songs.size();
        detail.hasMore = false;
        // 头信息（名称/封面/作者）：优先从详情页 HTML 抠，抠不到也不影响歌曲播放。
        try {
            String html = fetcher.execute(buildPlaylistDetailRequest(gcid));
            LxBrowse.Detail head = parseGcidHtml(html, seatSourceId);
            detail.name = head.name;
            detail.img = head.img;
            detail.author = head.author;
            detail.desc = head.desc;
            if (detail.total <= 0) detail.total = head.total;
        } catch (Exception ignored) {
        }
        return detail;
    }

    // ---------------- gcid 全球歌单详情（移动端分享链接，specialid=0 的用户自建歌单） ----------------

    /**
     * gcid 详情页 HTML → Detail：抠 listinfo 头块（name/pic/author）与 songs[] 清单。
     * gcid 页面服务端只内嵌前 10 首（预览数据），完整清单需登录态 cloudlist 接口——
     * 这里取到多少放多少，能播放的放出来，绝不因拿不全就整单失败。
     */
    public static LxBrowse.Detail parseGcidHtml(String html, String seatSourceId) throws Exception {
        if (html == null) throw new Exception("kg gcid detail empty");
        LxBrowse.Detail detail = new LxBrowse.Detail();
        // listinfo 头块：括号匹配抠完整 JSON 对象。
        int infoStart = html.indexOf("\"listinfo\":{");
        if (infoStart >= 0) {
            int brace = html.indexOf('{', infoStart);
            int infoEnd = matchBrace(html, brace, '{', '}');
            if (infoEnd > brace) {
                String block = html.substring(brace + 1, infoEnd);
                detail.name = LxSearchText.decodeName(decodeJsonString(extractJsonString(block, "name")));
                String pic = decodeJsonString(extractJsonString(block, "pic"));
                if (!pic.isEmpty()) detail.img = pic.replace("{size}", "240");
                detail.author = LxSearchText.decodeName(decodeJsonString(extractJsonString(block, "list_create_username")));
                detail.desc = LxSearchText.decodeName(decodeJsonString(extractJsonString(block, "intro")));
                // count 是数字字段（非字符串），单独抠。
                Matcher countMatcher = Pattern.compile("\"count\"\\s*:\\s*(\\d+)").matcher(block);
                if (countMatcher.find()) {
                    try {
                        detail.total = Integer.parseInt(countMatcher.group(1));
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        // songs[] 清单：括号匹配抠完整数组。
        int songsKey = html.indexOf("\"songs\":[");
        if (songsKey < 0) throw new Exception("kg gcid songs not found");
        int bracket = html.indexOf('[', songsKey);
        int songsEnd = matchBrace(html, bracket, '[', ']');
        if (songsEnd <= bracket) throw new Exception("kg gcid songs malformed");
        JsonArray list = JsonParser.parseString(html.substring(bracket, songsEnd + 1)).getAsJsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = parseGcidItem(element.getAsJsonObject(), seatSourceId);
            if (song != null) detail.songs.add(song);
        }
        detail.hasMore = false;
        return detail;
    }

    /** 从 openIdx 起做 open/close 括号配对，返回配对 close 的下标；配不上返回 -1。 */
    private static int matchBrace(String s, int openIdx, char open, char close) {
        if (openIdx < 0 || openIdx >= s.length()) return -1;
        int depth = 0;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == open) depth++;
            else if (c == close) {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    /**
     * gcid songs[] 条目 → MusicSong（对照 songList.js 契约）：
     * songmid=audio_id、hash=hash（128k 主档）、音质档来自 relate_goods[]（每项 bitrate+hash+size，
     * bitrate 128→128k、320→320k、898→flac、1601→flac24bit）、singer=singerinfo[].name 拼接、
     * albumName=albuminfo.name、duration=timelen（毫秒，已与搜索线同单位）。
     */
    static MusicSong parseGcidItem(JsonObject item, String seatSourceId) {
        String audioId = text(item, "audio_id");
        String hash = text(item, "hash");
        if (audioId.isEmpty() || hash.isEmpty()) return null;
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        // relate_goods 里每档带自己的 hash；缺 relate_goods 时退回主 hash 单档 128k，保证可播。
        boolean hasRelate = item.has("relate_goods") && item.get("relate_goods").isJsonArray();
        if (hasRelate) {
            for (JsonElement good : item.getAsJsonArray("relate_goods")) {
                if (!good.isJsonObject()) continue;
                JsonObject g = good.getAsJsonObject();
                String type = bitrateToType(longOf(g, "bitrate"));
                if (type == null) continue;
                addType(types, sizes, hashes, type, longOf(g, "size"), text(g, "hash"));
            }
        }
        if (types.isEmpty()) {
            addType(types, sizes, hashes, "128k", longOf(item, "size"), hash);
        }
        List<String> singerNames = new ArrayList<>();
        if (item.has("singerinfo") && item.get("singerinfo").isJsonArray()) {
            for (JsonElement singer : item.getAsJsonArray("singerinfo")) {
                if (singer.isJsonObject()) singerNames.add(text(singer.getAsJsonObject(), "name"));
            }
        }
        String singer = LxSearchText.joinSingers(singerNames);
        String name = LxSearchText.decodeName(text(item, "name"));
        // remark 是纯歌名（接口版字段，如 "Big Big World"），有则优先作歌名，name 拆歌手。
        String remark = LxSearchText.decodeName(text(item, "remark"));
        if (name.isEmpty() && remark.isEmpty()) return null;
        String title = name;
        if (singer.isEmpty() && name.contains(" - ")) {
            int idx = name.indexOf(" - ");
            singer = name.substring(0, idx).trim();
            title = name.substring(idx + 3).trim();
        }
        if (!remark.isEmpty()) title = remark;
        String albumName = "";
        if (item.has("albuminfo") && item.get("albuminfo").isJsonObject()) {
            albumName = LxSearchText.decodeName(text(item.getAsJsonObject("albuminfo"), "name"));
        }
        String albumId = text(item, "album_id");
        long durationMs = longOf(item, "timelen");
        String cover = text(item, "cover");
        if (!cover.isEmpty()) cover = cover.replace("{size}", "400");
        JsonObject extras = new JsonObject();
        extras.addProperty("source", PLATFORM);
        extras.addProperty("songmid", audioId);
        extras.addProperty("hash", hash);
        extras.addProperty("albumId", albumId);
        extras.addProperty("albumName", albumName);
        extras.addProperty("name", title);
        extras.addProperty("singer", singer);
        LxSearchText.putTypes(extras, types, sizes, hashes);
        MusicSong song = new MusicSong(audioId, title, singer, albumName, cover, durationMs, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(types));
        song.setExtras(extras);
        return song;
    }

    /** relate_goods 的 bitrate → 洛雪音质档名；识别不了返回 null（该档跳过）。 */
    private static String bitrateToType(long bitrate) {
        if (bitrate <= 0) return null;
        if (bitrate <= 128) return "128k";
        if (bitrate <= 320) return "320k";
        if (bitrate <= 1000) return "flac";
        return "flac24bit";
    }

    /** 从「"key":"value"」样式的内嵌 JSON 块里抠某 key 的原始字符串值（未解义）。 */
    private static String extractJsonString(String block, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").matcher(block);
        return m.find() ? m.group(1) : "";
    }

    /** 解义内嵌 JSON 里的 \\uXXXX 转义串（listinfo 的 name/pic 是二次转义）。 */
    private static String decodeJsonString(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if (!raw.contains("\\u")) return raw;
        try {
            return JsonParser.parseString("\"" + raw + "\"").getAsString();
        } catch (Exception e) {
            return raw;
        }
    }

    /**
     * global.data 条目 → MusicSong（songList.js 现成 filterData 口径）：songmid=audio_id、hash=hash、
     * singer=singername、albumName=album_name、duration 是毫秒（与榜内歌曲的秒不同）、
     * 音质 filesize/filesize_320/filesize_ape/filesize_flac 配 hash/hash_320/hash_ape/hash_flac
     * （ape 档是该 filter 的原生命名，照原样保留）。
     */
    static MusicSong parseDetailItem(JsonObject item, String seatSourceId) {
        String audioId = text(item, "audio_id");
        String hash = text(item, "hash");
        if (audioId.isEmpty() || hash.isEmpty()) return null;
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        addType(types, sizes, hashes, "128k", longOf(item, "filesize"), hash);
        addType(types, sizes, hashes, "320k", longOf(item, "filesize_320"), text(item, "hash_320"));
        addType(types, sizes, hashes, "ape", longOf(item, "filesize_ape"), text(item, "hash_ape"));
        addType(types, sizes, hashes, "flac", longOf(item, "filesize_flac"), text(item, "hash_flac"));
        String name = LxSearchText.decodeName(text(item, "songname"));
        if (name.isEmpty()) return null;
        String singer = LxSearchText.decodeName(text(item, "singername"));
        String albumName = LxSearchText.decodeName(text(item, "album_name"));
        String albumId = text(item, "album_id");
        long durationMs = longOf(item, "duration");
        return buildSong(audioId, hash, name, singer, albumName, albumId, durationMs, seatSourceId, types, sizes, hashes);
    }

    // ---------------- 歌单搜索 ----------------

    public static LxSearch.Req buildSearchPlaylistsRequest(String keyword, int page) {
        String url = SEARCH_URL + "?keyword=" + LxSearch.urlEncode(keyword)
                + "&page=" + page + "&pagesize=" + SEARCH_LIMIT + "&showtype=10&filter=0&version=7910&sver=2";
        return LxSearch.Req.get(url);
    }

    public static LxBrowse.PlaylistPage searchPlaylists(LxBrowseSearch.Fetcher fetcher, String keyword, int page) throws Exception {
        return parseSearchPlaylists(fetcher.execute(buildSearchPlaylistsRequest(keyword, page)), page);
    }

    /** 歌单搜索响应 → 歌单页：data.info[] 映射（id='id_'+specialid、play_count=formatPlayCount(playcount)），总数 data.total。 */
    public static LxBrowse.PlaylistPage parseSearchPlaylists(String body, int page) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("errcode") || root.get("errcode").getAsInt() != 0) throw new Exception("kg search special errcode");
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        result.total = data.has("total") ? (int) longOf(data, "total") : -1;
        JsonArray list = data.has("info") && data.get("info").isJsonArray() ? data.getAsJsonArray("info") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String specialId = text(item, "specialid");
            String name = LxSearchText.decodeName(text(item, "specialname"));
            if (specialId.isEmpty() || name.isEmpty()) continue;
            String img = text(item, "imgurl");
            if (!img.isEmpty()) img = img.replace("{size}", "240");
            long songCount = longOf(item, "songcount");
            result.cards.add(new LxBrowse.PlaylistCard(PLATFORM, "id_" + specialId, name, img,
                    LxSearchText.decodeName(text(item, "nickname")), playCountText(text(item, "playcount")),
                    LxSearchText.decodeName(text(item, "intro")), songCount > 0 ? (int) songCount : -1));
        }
        result.hasMore = result.total >= 0 ? !result.cards.isEmpty() && (long) page * SEARCH_LIMIT < result.total
                : !result.cards.isEmpty();
        return result;
    }

    // ---------------- 共用 ----------------

    private static MusicSong buildSong(String audioId, String hash, String name, String singer, String albumName,
                                       String albumId, long durationMs, String seatSourceId,
                                       List<String> types, List<String> sizes, List<String> hashes) {
        JsonObject extras = new JsonObject();
        extras.addProperty("source", PLATFORM);
        extras.addProperty("songmid", audioId);
        extras.addProperty("hash", hash);
        extras.addProperty("albumId", albumId);
        extras.addProperty("albumName", albumName);
        extras.addProperty("name", name);
        extras.addProperty("singer", singer);
        LxSearchText.putTypes(extras, types, sizes, hashes);
        MusicSong song = new MusicSong(audioId, name, singer, albumName, "", durationMs, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(types));
        song.setExtras(extras);
        return song;
    }

    private static void addType(List<String> types, List<String> sizes, List<String> hashes, String type, long size, String hash) {
        if (size == 0 || hash == null || hash.isEmpty()) return;
        types.add(type);
        sizes.add(LxSearchText.sizeFormat(size));
        hashes.add(hash);
    }

    /** 播放量文本：纯数字走 LxBrowse.formatPlayCount 万/亿口径，已是文本的原样保留。 */
    private static String playCountText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        try {
            return LxBrowse.formatPlayCount(Long.parseLong(raw.trim()));
        } catch (Exception e) {
            return raw;
        }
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
}
