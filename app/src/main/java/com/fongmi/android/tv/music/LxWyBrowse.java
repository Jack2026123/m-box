package com.fongmi.android.tv.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 网易云浏览线（升级版67 第 3 条）：对照洛雪 wy/songList.js + wy/leaderboard.js +
 * wy/musicDetail.js + wy/utils/crypto.js 移植。浏览线用 weapi/linuxapi，与搜索线的 eapi
 * 不是一套，别混（只有歌单搜索仍走 eapi 的 cloudsearch，与洛雪一致）。
 * - 歌单广场：weapi playlist/list，order=hot 一条路（order=new 实测返回 0 条，已死）；
 *   网易没有独立推荐接口，playlists() 收到 KIND_RECOMMEND 返回空页，门面 supports() 也只放行热门。
 * - 歌单详情：linuxapi 转发 api/v3/playlist/detail 只取 trackIds 与头部信息——响应里的
 *   tracks/privileges 哪怕 n=100000 也只回前 10 首，绝不能直接用；按本地分页（每页 1000）
 *   切 trackIds，逐片用 weapi v3/song/detail 补全，songs 与 privileges 按下标对位
 *   （id 不符按 id 回查）解析音质。
 * - 排行榜：动态 weapi/toplist 优先（带 coverImgUrl），失败回退硬编码 42 榜（洛雪
 *   leaderboard.js 的 topList，bangid 即歌单 id、无封面）；榜内歌曲 = weapi
 *   v3/playlist/detail 取全部 trackIds 后一次性 song/detail 补全，本地一页拉全。
 * - 歌曲条目复用 LxWySearch.parseItem：它读条目内嵌的单个 privilege 字段，而 song/detail
 *   响应是 songs[] 与 privileges[] 两条平行数组、条目本身不带 privilege，所以本类在调用前
 *   把对位 privilege 注入条目副本，音质档（hires→flac24bit、999000→flac+320k+128k 穿越、
 *   大小取 hr/sq/h/l）随 parseItem 一并产出；云盘歌曲（pc）先按洛雪口径把 pc.sn/ar/alb
 *   规整回 name/ar/al 再注入。
 * weapi/linuxapi 常量抄 wy/utils/crypto.js 原文，只许放在本类（与搜索线常量的集中口径一致，
 * 浏览线是另一套，不进 LxSearchConstants 混放）：presetKey/IV/linuxapiKey 与 RSA 公钥
 * （模数/指数由 crypto.js 的公钥 PEM 解出）。
 */
public class LxWyBrowse {

    public static final String PLATFORM = "wy";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static final String WEAPI_BASE = "https://music.163.com/weapi";
    private static final String LINUX_FORWARD_URL = "https://music.163.com/api/linux/forward";
    private static final int LIST_LIMIT = 30;
    private static final int DETAIL_PAGE_SIZE = 1000;
    private static final int SEARCH_LIMIT = 20;

    // ---- weapi/linuxapi 固定参数（wy/utils/crypto.js）----
    private static final String WEAPI_PRESET_KEY = "0CoJUm6Qyw8W8jud";
    private static final String WEAPI_IV = "0102030405060708";
    private static final String LINUXAPI_KEY = "rFgB&h#%2?^eDg:Q";
    /** RSA 公钥模数（crypto.js 公钥 PEM 解出，1024 位）与指数。 */
    private static final String RSA_MODULUS_HEX =
            "e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b72515"
                    + "2b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ec"
                    + "bda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d8"
                    + "13cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7";
    private static final BigInteger RSA_EXPONENT = BigInteger.valueOf(65537);
    private static final String SECRET_ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private LxWyBrowse() {
    }

    // ---------------- 加密（weapi / linuxapi） ----------------

    /** 随机 16 位字母数字 secretKey（SecureRandom）。 */
    static String newSecretKey() {
        StringBuilder sb = new StringBuilder(16);
        for (int i = 0; i < 16; i++) {
            sb.append(SECRET_ALPHABET.charAt(SECURE_RANDOM.nextInt(SECRET_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static byte[] aesCbcEncrypt(String text, String key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE,
                new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES"),
                new IvParameterSpec(WEAPI_IV.getBytes(StandardCharsets.UTF_8)));
        return cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
    }

    /** encSecKey：secretKey 反序、左补零至 128 字节、RSA NoPadding 公钥加密转 hex（小写，256 字符）。 */
    public static String encSecKey(String secretKey) {
        byte[] secret = secretKey.getBytes(StandardCharsets.UTF_8);
        byte[] padded = new byte[128];
        for (int i = 0; i < secret.length && i < 128; i++) {
            padded[128 - secret.length + i] = secret[secret.length - 1 - i];
        }
        BigInteger value = new BigInteger(1, padded);
        BigInteger encrypted = value.modPow(RSA_EXPONENT, new BigInteger(RSA_MODULUS_HEX, 16));
        String hex = encrypted.toString(16);
        StringBuilder sb = new StringBuilder(256);
        for (int i = hex.length(); i < 256; i++) sb.append('0');
        return sb.append(hex).toString();
    }

    /** weapi 表单体（随机 secretKey 版）：params=&encSecKey=，值做 URL 编码。 */
    public static String weapiForm(String paramJson) throws Exception {
        return weapiForm(paramJson, newSecretKey());
    }

    /** weapi 表单体（固定 secretKey 版，供单测做等值/回解验证）。 */
    public static String weapiForm(String paramJson, String secretKey) throws Exception {
        String first = LxTxSearch.base64(aesCbcEncrypt(paramJson, WEAPI_PRESET_KEY));
        String params = LxTxSearch.base64(aesCbcEncrypt(first, secretKey));
        return "params=" + LxSearch.urlEncode(params) + "&encSecKey=" + encSecKey(secretKey);
    }

    /** linuxapi 表单体：{method,url,params} 的 JSON 做 AES-128-ECB 加密，密文 hex 大写为 eparams。 */
    public static String linuxapiForm(String payloadJson) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(LINUXAPI_KEY.getBytes(StandardCharsets.UTF_8), "AES"));
        byte[] encrypted = cipher.doFinal(payloadJson.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : encrypted) hex.append(String.format("%02X", b & 0xff));
        return "eparams=" + hex;
    }

    private static LxSearch.Req weapiRequest(String path, String paramJson) throws Exception {
        LxSearch.Req req = LxSearch.Req.post(WEAPI_BASE + path, weapiForm(paramJson),
                "application/x-www-form-urlencoded");
        req.headers.put("User-Agent", LxSearchConstants.WY_UA);
        req.headers.put("origin", LxSearchConstants.WY_ORIGIN);
        return req;
    }

    // ---------------- 歌单广场（只有热门） ----------------

    public static LxBrowse.PlaylistPage playlists(LxBrowseSearch.Fetcher fetcher, int kind, int page) throws Exception {
        if (kind == LxBrowse.KIND_RECOMMEND) {
            // 无独立推荐接口：返回空页（门面 supports() 本就不会放行，这里兜底）。
            LxBrowse.PlaylistPage empty = new LxBrowse.PlaylistPage();
            empty.total = 0;
            return empty;
        }
        return parsePlaylistList(fetcher.execute(buildPlaylistListRequest(page)), page);
    }

    public static String buildPlaylistListParamJson(int page) {
        JsonObject param = new JsonObject();
        param.addProperty("cat", "全部");
        param.addProperty("order", "hot");
        param.addProperty("limit", LIST_LIMIT);
        param.addProperty("offset", LIST_LIMIT * (page - 1));
        param.addProperty("total", true);
        return GSON.toJson(param);
    }

    public static LxSearch.Req buildPlaylistListRequest(int page) throws Exception {
        return weapiRequest("/playlist/list", buildPlaylistListParamJson(page));
    }

    public static LxBrowse.PlaylistPage parsePlaylistList(String body, int page) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 200) throw new Exception("wy playlist list code");
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        result.total = intOf(root, "total", -1);
        JsonArray list = root.has("playlists") && root.get("playlists").isJsonArray()
                ? root.getAsJsonArray("playlists") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            LxBrowse.PlaylistCard card = parsePlaylistCard(element.getAsJsonObject());
            if (card != null) result.cards.add(card);
        }
        result.hasMore = result.total >= 0
                ? (long) page * LIST_LIMIT < result.total
                : !result.cards.isEmpty();
        return result;
    }

    /** 广场/搜索共用的歌单卡映射（洛雪 filterList 口径）。 */
    static LxBrowse.PlaylistCard parsePlaylistCard(JsonObject item) {
        String id = item.has("id") && item.get("id").isJsonPrimitive() ? item.get("id").getAsString() : "";
        if (id.isEmpty()) return null;
        String author = "";
        if (item.has("creator") && item.get("creator").isJsonObject()) {
            author = LxSearchText.decodeName(text(item.getAsJsonObject("creator"), "nickname"));
        }
        String desc = item.has("description") && item.get("description").isJsonPrimitive()
                ? LxSearchText.decodeName(item.get("description").getAsString()) : "";
        return new LxBrowse.PlaylistCard(PLATFORM, id,
                LxSearchText.decodeName(text(item, "name")), text(item, "coverImgUrl"), author,
                LxBrowse.formatPlayCount(longOf(item, "playCount")), desc,
                intOf(item, "trackCount", -1));
    }

    // ---------------- 歌单详情 ----------------

    /** 歌单详情头部信息 + 全部 trackIds（linuxapi 单响应的解析产出）。 */
    public static class PlaylistInfo {
        public final LxBrowse.Detail head = new LxBrowse.Detail();
        public final List<String> trackIds = new ArrayList<>();
    }

    public static LxBrowse.Detail playlistDetail(LxBrowseSearch.Fetcher fetcher, String playlistId, int page, String seatSourceId) throws Exception {
        PlaylistInfo info = parsePlaylistInfo(fetcher.execute(buildLinuxDetailRequest(playlistId)));
        LxBrowse.Detail detail = info.head;
        detail.total = info.trackIds.size();
        int from = (page - 1) * DETAIL_PAGE_SIZE;
        if (from < info.trackIds.size()) {
            int to = Math.min(info.trackIds.size(), from + DETAIL_PAGE_SIZE);
            List<String> slice = info.trackIds.subList(from, to);
            String songsBody = fetcher.execute(buildSongDetailRequest(slice));
            detail.songs.addAll(parseSongDetail(songsBody, seatSourceId));
        }
        detail.hasMore = (long) page * DETAIL_PAGE_SIZE < info.trackIds.size();
        return detail;
    }

    public static String buildLinuxDetailPayloadJson(String playlistId) {
        JsonObject params = new JsonObject();
        params.addProperty("id", playlistId);
        params.addProperty("n", 100000);
        params.addProperty("s", 8);
        JsonObject payload = new JsonObject();
        payload.addProperty("method", "POST");
        payload.addProperty("url", "https://music.163.com/api/v3/playlist/detail");
        payload.add("params", params);
        return GSON.toJson(payload);
    }

    public static LxSearch.Req buildLinuxDetailRequest(String playlistId) throws Exception {
        LxSearch.Req req = LxSearch.Req.post(LINUX_FORWARD_URL, linuxapiForm(buildLinuxDetailPayloadJson(playlistId)),
                "application/x-www-form-urlencoded");
        req.headers.put("User-Agent", LxSearchConstants.WY_UA);
        req.headers.put("Cookie", "MUSIC_U=");
        return req;
    }

    public static PlaylistInfo parsePlaylistInfo(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 200) throw new Exception("wy playlist detail code");
        if (!root.has("playlist") || !root.get("playlist").isJsonObject()) throw new Exception("wy playlist detail no playlist");
        JsonObject playlist = root.getAsJsonObject("playlist");
        PlaylistInfo info = new PlaylistInfo();
        info.head.name = LxSearchText.decodeName(text(playlist, "name"));
        info.head.img = text(playlist, "coverImgUrl");
        info.head.desc = playlist.has("description") && playlist.get("description").isJsonPrimitive()
                ? LxSearchText.decodeName(playlist.get("description").getAsString()) : "";
        if (playlist.has("creator") && playlist.get("creator").isJsonObject()) {
            info.head.author = LxSearchText.decodeName(text(playlist.getAsJsonObject("creator"), "nickname"));
        }
        info.head.playCount = LxBrowse.formatPlayCount(longOf(playlist, "playCount"));
        info.trackIds.addAll(parseTrackIds(body));
        info.head.total = info.trackIds.size();
        return info;
    }

    /** 歌单/榜单详情响应里的全部 trackIds（playlist.trackIds[].id）。 */
    public static List<String> parseTrackIds(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        List<String> ids = new ArrayList<>();
        if (!root.has("playlist") || !root.get("playlist").isJsonObject()) return ids;
        JsonObject playlist = root.getAsJsonObject("playlist");
        JsonArray trackIds = playlist.has("trackIds") && playlist.get("trackIds").isJsonArray()
                ? playlist.getAsJsonArray("trackIds") : new JsonArray();
        for (JsonElement element : trackIds) {
            if (!element.isJsonObject()) continue;
            JsonObject entry = element.getAsJsonObject();
            if (entry.has("id") && entry.get("id").isJsonPrimitive()) ids.add(entry.get("id").getAsString());
        }
        return ids;
    }

    // ---------------- 批量歌曲详情（详情/榜单共用补全） ----------------

    public static String buildSongDetailParamJson(List<String> ids) {
        StringBuilder c = new StringBuilder("[");
        StringBuilder idList = new StringBuilder("[");
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) {
                c.append(',');
                idList.append(',');
            }
            c.append("{\"id\":").append(ids.get(i)).append('}');
            idList.append(ids.get(i));
        }
        c.append(']');
        idList.append(']');
        JsonObject param = new JsonObject();
        param.addProperty("c", c.toString());
        param.addProperty("ids", idList.toString());
        return GSON.toJson(param);
    }

    public static LxSearch.Req buildSongDetailRequest(List<String> ids) throws Exception {
        return weapiRequest("/v3/song/detail", buildSongDetailParamJson(ids));
    }

    /**
     * song/detail 响应解析：songs[] 与 privileges[] 按下标对位、id 不符按 id 回查，
     * 把 privilege 注入条目副本后复用 LxWySearch.parseItem；无对位 privilege 的条目
     * 按洛雪口径跳过（不产出无音质档的残歌）。
     */
    public static List<MusicSong> parseSongDetail(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 200) throw new Exception("wy song detail code");
        JsonArray songs = root.has("songs") && root.get("songs").isJsonArray()
                ? root.getAsJsonArray("songs") : new JsonArray();
        JsonArray privileges = root.has("privileges") && root.get("privileges").isJsonArray()
                ? root.getAsJsonArray("privileges") : new JsonArray();
        List<MusicSong> result = new ArrayList<>();
        for (int i = 0; i < songs.size(); i++) {
            if (!songs.get(i).isJsonObject()) continue;
            JsonObject item = songs.get(i).getAsJsonObject();
            JsonObject privilege = privilegeFor(item, privileges, i);
            if (privilege == null) continue;
            MusicSong song = LxWySearch.parseItem(withPrivilege(item, privilege), seatSourceId);
            if (song != null) result.add(song);
        }
        return result;
    }

    private static JsonObject privilegeFor(JsonObject item, JsonArray privileges, int index) {
        String id = item.has("id") && item.get("id").isJsonPrimitive() ? item.get("id").getAsString() : "";
        if (index < privileges.size() && privileges.get(index).isJsonObject()) {
            JsonObject candidate = privileges.get(index).getAsJsonObject();
            String candidateId = candidate.has("id") && candidate.get("id").isJsonPrimitive()
                    ? candidate.get("id").getAsString() : "";
            if (candidateId.equals(id)) return candidate;
        }
        for (JsonElement element : privileges) {
            if (!element.isJsonObject()) continue;
            JsonObject candidate = element.getAsJsonObject();
            if (candidate.has("id") && candidate.get("id").isJsonPrimitive()
                    && candidate.get("id").getAsString().equals(id)) return candidate;
        }
        return null;
    }

    /** 条目深拷贝 + 注入 privilege；云盘歌曲先把 pc.sn/ar/alb 规整成普通条目形状（洛雪 pc 分支口径）。 */
    private static JsonObject withPrivilege(JsonObject item, JsonObject privilege) {
        JsonObject copy = JsonParser.parseString(GSON.toJson(item)).getAsJsonObject();
        if (copy.has("pc") && copy.get("pc").isJsonObject()) {
            JsonObject pc = copy.getAsJsonObject("pc");
            if (pc.has("sn") && pc.get("sn").isJsonPrimitive()) copy.add("name", pc.get("sn"));
            if (pc.has("ar") && pc.get("ar").isJsonPrimitive()) {
                JsonObject singer = new JsonObject();
                singer.add("name", pc.get("ar"));
                JsonArray ar = new JsonArray();
                ar.add(singer);
                copy.add("ar", ar);
            }
            if (pc.has("alb") && pc.get("alb").isJsonPrimitive()
                    && copy.has("al") && copy.get("al").isJsonObject()) {
                copy.getAsJsonObject("al").add("name", pc.get("alb"));
            }
        }
        copy.add("privilege", privilege);
        return copy;
    }

    // ---------------- 排行榜 ----------------

    public static List<LxBrowse.BoardCard> boards(LxBrowseSearch.Fetcher fetcher) throws Exception {
        try {
            List<LxBrowse.BoardCard> dynamic = parseBoards(fetcher.execute(buildToplistRequest()));
            if (!dynamic.isEmpty()) return dynamic;
        } catch (Exception ignored) {
            // 动态榜单接口失败/为空时回退硬编码榜表（无封面）。
        }
        return hardcodedBoards();
    }

    public static LxSearch.Req buildToplistRequest() throws Exception {
        return weapiRequest("/toplist", "{}");
    }

    public static List<LxBrowse.BoardCard> parseBoards(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 200) throw new Exception("wy toplist code");
        JsonArray list = root.has("list") && root.get("list").isJsonArray()
                ? root.getAsJsonArray("list") : new JsonArray();
        List<LxBrowse.BoardCard> boards = new ArrayList<>();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = item.has("id") && item.get("id").isJsonPrimitive() ? item.get("id").getAsString() : "";
            String name = text(item, "name");
            if (id.isEmpty() || name.isEmpty()) continue;
            boards.add(new LxBrowse.BoardCard(PLATFORM, id, LxSearchText.decodeName(name), text(item, "coverImgUrl")));
        }
        if (boards.isEmpty()) throw new Exception("wy toplist empty");
        return boards;
    }

    /** 硬编码 42 榜（洛雪 wy/leaderboard.js 的 topList 原表；bangid 即歌单 id、无封面）。 */
    public static List<LxBrowse.BoardCard> hardcodedBoards() {
        List<LxBrowse.BoardCard> boards = new ArrayList<>();
        boards.add(new LxBrowse.BoardCard(PLATFORM, "19723756", "飙升榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "3779629", "新歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "2884035", "原创榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "3778678", "热歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "991319590", "说唱榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "71384707", "古典榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "1978921795", "电音榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "5453912201", "黑胶VIP爱听榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "71385702", "ACG榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "745956260", "韩语榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "10520166", "国电榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "180106", "UK排行榜周榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "60198", "美国Billboard榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "3812895", "Beatport全球电子舞曲榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "21845217", "KTV唛榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "60131", "日本Oricon榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "2809513713", "欧美热歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "2809577409", "欧美新歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "27135204", "法国 NRJ Vos Hits 周榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "3001835560", "ACG动画榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "3001795926", "ACG游戏榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "3001890046", "ACG VOCALOID榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "3112516681", "中国新乡村音乐排行榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "5059644681", "日语榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "5059633707", "摇滚榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "5059642708", "国风榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "5338990334", "潜力爆款榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "5059661515", "民谣榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "6688069460", "听歌识曲榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "6723173524", "网络热歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "6732051320", "俄语榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "6732014811", "越南语榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "6886768100", "中文DJ榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "6939992364", "俄罗斯top hit流行音乐榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "7095271308", "泰语榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "7356827205", "BEAT排行榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "7325478166", "编辑推荐榜VOL.44 天才女子摇滚乐队boygenius剖白卑微心迹", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "7603212484", "LOOK直播歌曲榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "7775163417", "赏音榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "7785123708", "黑胶VIP新歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "7785066739", "黑胶VIP热歌榜", ""));
        boards.add(new LxBrowse.BoardCard(PLATFORM, "7785091694", "黑胶VIP爱搜榜", ""));
        return boards;
    }

    public static LxSinger.SongPage boardSongs(LxBrowseSearch.Fetcher fetcher, String bangid, int page, String seatSourceId) throws Exception {
        String detailBody = fetcher.execute(buildBoardDetailRequest(bangid));
        JsonObject root = JsonParser.parseString(detailBody).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 200) throw new Exception("wy board detail code");
        List<String> trackIds = parseTrackIds(detailBody);
        LxSinger.SongPage result = new LxSinger.SongPage();
        if (!trackIds.isEmpty()) {
            String songsBody = fetcher.execute(buildSongDetailRequest(trackIds));
            result.songs.addAll(parseSongDetail(songsBody, seatSourceId));
        }
        result.total = result.songs.size();
        result.hasMore = false;
        return result;
    }

    public static String buildBoardDetailParamJson(String bangid) {
        JsonObject param = new JsonObject();
        param.addProperty("id", bangid);
        param.addProperty("n", 100000);
        param.addProperty("p", 1);
        return GSON.toJson(param);
    }

    public static LxSearch.Req buildBoardDetailRequest(String bangid) throws Exception {
        return weapiRequest("/v3/playlist/detail", buildBoardDetailParamJson(bangid));
    }

    // ---------------- 歌单搜索（eapi cloudsearch，type=1000 歌单档） ----------------

    public static LxBrowse.PlaylistPage searchPlaylists(LxBrowseSearch.Fetcher fetcher, String keyword, int page) throws Exception {
        return parseSearchPlaylists(fetcher.execute(buildSearchPlaylistsRequest(keyword, page)), page);
    }

    public static String buildSearchPlaylistsParamJson(String keyword, int page, int limit) {
        JsonObject param = new JsonObject();
        param.addProperty("s", keyword);
        param.addProperty("type", 1000);
        param.addProperty("limit", limit);
        param.addProperty("total", page == 1);
        param.addProperty("offset", limit * (page - 1));
        return GSON.toJson(param);
    }

    public static LxSearch.Req buildSearchPlaylistsRequest(String keyword, int page) throws Exception {
        String params = LxWySearch.eapiParams(LxSearchConstants.WY_CLOUDSEARCH_PATH,
                buildSearchPlaylistsParamJson(keyword, page, SEARCH_LIMIT));
        LxSearch.Req req = LxSearch.Req.post(LxSearchConstants.WY_EAPI_URL, "params=" + params,
                "application/x-www-form-urlencoded");
        req.headers.put("User-Agent", LxSearchConstants.WY_UA);
        req.headers.put("origin", LxSearchConstants.WY_ORIGIN);
        return req;
    }

    public static LxBrowse.PlaylistPage parseSearchPlaylists(String body, int page) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 200) throw new Exception("wy search playlists code");
        JsonObject resultObj = root.has("result") && root.get("result").isJsonObject()
                ? root.getAsJsonObject("result") : new JsonObject();
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        result.total = intOf(resultObj, "playlistCount", -1);
        JsonArray list = resultObj.has("playlists") && resultObj.get("playlists").isJsonArray()
                ? resultObj.getAsJsonArray("playlists") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            LxBrowse.PlaylistCard card = parsePlaylistCard(element.getAsJsonObject());
            if (card != null) result.cards.add(card);
        }
        result.hasMore = result.total >= 0
                ? (long) page * SEARCH_LIMIT < result.total
                : !result.cards.isEmpty();
        return result;
    }

    // ---------------- 共用 ----------------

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
