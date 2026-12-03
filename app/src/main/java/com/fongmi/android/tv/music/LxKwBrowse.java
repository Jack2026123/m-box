package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * 酷我浏览线（升级版67 第 3 条）：对照洛雪 kw/songList.js 与 kw/leaderboard.js 移植。
 * 广场（推荐 order=new / 热门 order=hot，同一 getRcmPlayList 接口）、歌单详情（按复合 id 的
 * digest 分发：8 主路径 pl.svc 一次 rn=1000 拉全、5 走 qukudata 两步、13 是专辑——本批歌单卡
 * 不产生 13，遇到返回空 Detail；纯数字 id 按 digest 8）、歌单搜索（search.kuwo.cn ft=playlist，
 * objStr 格式经 LxKwObjStr 转 JSON）均无签名；排行榜动态接口优先（qukudata tree，只收
 * source=='1' 节点并保留 pic 封面——洛雪 filter 把 pic 丢了，我们留着），失败/为空回退洛雪
 * 硬编码 43 榜（无封面）；榜内歌曲走 wbd 加密接口（kw/util.js 的 wbdCrypto）：请求体 JSON 的
 * 原始字节做 AES-128-ECB/PKCS7 加密后 Base64 得 data 参数（密钥 = Base64 解码
 * cFcnPcf6Kb85RC1y3V6M5A== 的 16 字节；洛雪原生封装名义 NoPadding 且先 Base64 再加密，
 * 2026-11-07 沙箱用 Node 标准 crypto 实测等价于此，见 lx_browse_research.md），
 * sign = MD5(appId + data + time) 大写；响应是 URL 编码的 Base64 密文，同密钥解密得 JSON。
 * 歌曲命门与歌手线同构：歌单详情条目直接复用 LxKwSinger.parseObjStrItem（读大写 N_MINFO）；
 * 榜内条目字段不同（n_minfo 小写、albumId 驼峰、带 pic 封面），在本类单独解析，音质正则同口径。
 * 披露：digest 5 两步按洛雪源码实现，第二步与主路径同为 pl.svc 同解析（已活测）；第一步
 * ninfo 接口在 2026-11-07 沙箱活测时无真实 digest 5 样本可验（广场前 9 页与标签页样本全为
 * digest 8，ninfo 对非 digest5 节点只回 {}），其解析按源码 child[0].sourceid 口径写。
 */
public class LxKwBrowse {

    public static final String PLATFORM = "kw";

    private static final int PLAYLIST_LIMIT = 36;
    private static final int DETAIL_LIMIT = 1000;
    private static final int BOARD_LIMIT = 100;
    private static final int SEARCH_LIMIT = 20;

    private static final String PLAYLISTS_URL = "http://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList";
    private static final String BOARDS_URL = "http://qukudata.kuwo.cn/q.k?op=query&cont=tree&node=2&pn=0&rn=1000&fmt=json&level=2";
    private static final String DETAIL_URL = "http://nplserver.kuwo.cn/pl.svc";
    private static final String DIGEST5_INFO_URL = "http://qukudata.kuwo.cn/q.k?op=query&cont=ninfo";
    private static final String BOARD_SONGS_URL = "https://wbd.kuwo.cn/api/bd/bang/bang_info";
    private static final String SEARCH_URL = "http://search.kuwo.cn/r.s";

    /** wbdCrypto 常量（kw/util.js）。 */
    private static final String WBD_APP_ID = "y67sprxhhpws";
    private static final String WBD_KEY_BASE64 = "cFcnPcf6Kb85RC1y3V6M5A==";

    private static final Pattern MINFO = Pattern.compile("level:(\\w+),bitrate:(\\d+),format:(\\w+),size:([\\w.]+)");
    private static final Pattern PLAYLIST_LINK = Pattern.compile("^.+/playlist(?:_detail)?/(\\d+)(?:\\?.*|&.*$|#.*$|$)");

    private LxKwBrowse() {
    }

    // ---------------- 歌单广场（推荐/热门） ----------------

    public static LxSearch.Req buildPlaylistsRequest(int kind, int page) {
        String order = kind == LxBrowse.KIND_HOT ? "hot" : "new";
        String url = PLAYLISTS_URL + "?loginUid=0&loginSid=0&appUid=76039576&&pn=" + page
                + "&rn=" + PLAYLIST_LIMIT + "&order=" + order;
        return LxSearch.Req.get(url);
    }

    public static LxBrowse.PlaylistPage playlists(LxBrowseSearch.Fetcher fetcher, int kind, int page) throws Exception {
        return parsePlaylists(fetcher.execute(buildPlaylistsRequest(kind, page)), page);
    }

    /** 广场响应 → 歌单页：data.data[] 经 filterList 映射，id 拼 digest-{digest}__{id}，总数 data.total。 */
    public static LxBrowse.PlaylistPage parsePlaylists(String body, int page) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 200) throw new Exception("kw playlists code");
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        result.total = parseInt(text(data, "total"), -1);
        JsonArray list = data.has("data") && data.get("data").isJsonArray() ? data.getAsJsonArray("data") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = text(item, "id");
            String name = LxSearchText.decodeName(text(item, "name"));
            if (id.isEmpty() || name.isEmpty()) continue;
            String playCount = playCountText(text(item, "listencnt"));
            result.cards.add(new LxBrowse.PlaylistCard(PLATFORM, "digest-" + text(item, "digest") + "__" + id,
                    name, text(item, "img"), LxSearchText.decodeName(text(item, "uname")),
                    playCount, LxSearchText.decodeName(text(item, "desc")), parseInt(text(item, "total"), -1)));
        }
        result.hasMore = result.total >= 0 ? !result.cards.isEmpty() && (long) page * PLAYLIST_LIMIT < result.total
                : !result.cards.isEmpty();
        return result;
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

    /** 动态榜单响应 → 榜卡：root.child[] 只收 source=='1'，id=sourceid、保留 pic 作封面。 */
    public static List<LxBrowse.BoardCard> parseBoards(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        List<LxBrowse.BoardCard> out = new ArrayList<>();
        JsonArray list = root.has("child") && root.get("child").isJsonArray() ? root.getAsJsonArray("child") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (!"1".equals(text(item, "source"))) continue;
            String id = text(item, "sourceid");
            String name = text(item, "name");
            if (id.isEmpty() || name.isEmpty()) continue;
            out.add(new LxBrowse.BoardCard(PLATFORM, id, name, text(item, "pic")));
        }
        return out;
    }

    /** 洛雪 leaderboard.js 现行 boardList 硬编码 43 榜（无封面），动态接口失败/为空时兜底。 */
    public static List<LxBrowse.BoardCard> hardcodedBoards() {
        String[][] boards = {
                {"93", "飙升榜"}, {"17", "新歌榜"}, {"16", "热歌榜"}, {"158", "抖音热歌榜"},
                {"292", "铃声榜"}, {"284", "热评榜"}, {"290", "ACG新歌榜"}, {"286", "台湾KKBOX榜"},
                {"279", "冬日暖心榜"}, {"281", "巴士随身听榜"}, {"255", "KTV点唱榜"}, {"280", "家务进行曲榜"},
                {"282", "熬夜修仙榜"}, {"283", "枕边轻音乐榜"}, {"278", "古风音乐榜"}, {"264", "Vlog音乐榜"},
                {"242", "电音榜"}, {"187", "流行趋势榜"}, {"204", "现场音乐榜"}, {"186", "ACG神曲榜"},
                {"185", "最强翻唱榜"}, {"26", "经典怀旧榜"}, {"104", "华语榜"}, {"182", "粤语榜"},
                {"22", "欧美榜"}, {"184", "韩语榜"}, {"183", "日语榜"}, {"145", "会员畅听榜"},
                {"153", "网红新歌榜"}, {"64", "影视金曲榜"}, {"176", "DJ嗨歌榜"}, {"106", "真声音"},
                {"12", "Billboard榜"}, {"49", "iTunes音乐榜"}, {"180", "beatport电音榜"}, {"13", "英国UK榜"},
                {"164", "百大DJ榜"}, {"246", "YouTube音乐排行榜"}, {"265", "韩国Genie榜"}, {"14", "韩国M-net榜"},
                {"8", "香港电台榜"}, {"15", "日本公信榜"}, {"151", "腾讯音乐人原创榜"},
        };
        List<LxBrowse.BoardCard> out = new ArrayList<>();
        for (String[] board : boards) out.add(new LxBrowse.BoardCard(PLATFORM, board[0], board[1], ""));
        return out;
    }

    // ---------------- 榜内歌曲（wbd 加密） ----------------

    public static LxSearch.Req buildBoardSongsRequest(String bangid, int page) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("uid", "");
        body.addProperty("devId", "");
        body.addProperty("sFrom", "kuwo_sdk");
        body.addProperty("user_type", "AP");
        body.addProperty("carSource", "kwplayercar_ar_6.0.1.0_apk_keluze.apk");
        body.addProperty("id", bangid == null ? "" : bangid);
        body.addProperty("pn", page - 1);
        body.addProperty("rn", BOARD_LIMIT);
        String data = wbdEncrypt(body.toString());
        long time = System.currentTimeMillis();
        String sign = md5Upper(WBD_APP_ID + data + time);
        String url = BOARD_SONGS_URL + "?data=" + LxSearch.urlEncode(data)
                + "&time=" + time + "&appId=" + WBD_APP_ID + "&sign=" + sign;
        return LxSearch.Req.get(url);
    }

    public static LxSinger.SongPage boardSongs(LxBrowseSearch.Fetcher fetcher, String bangid, int page, String seatSourceId) throws Exception {
        return parseBoardSongs(fetcher.execute(buildBoardSongsRequest(bangid, page)), page, seatSourceId);
    }

    /** wbd 原始响应（URL 编码的 Base64 密文）→ 解密 → 歌曲页。 */
    public static LxSinger.SongPage parseBoardSongs(String rawBody, int page, String seatSourceId) throws Exception {
        return parseBoardSongsJson(decodeBoardSongsBody(rawBody), page, seatSourceId);
    }

    /** wbd 响应解密：百分号解码（不把 '+' 转空格，Base64 字母表不含 '%'）→ Base64 解码 → AES-128-ECB 解密。 */
    public static String decodeBoardSongsBody(String rawBody) throws Exception {
        String encoded = percentDecode(rawBody == null ? "" : rawBody.trim());
        byte[] cipherBytes = base64Decode(encoded);
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(wbdKey(), "AES"));
        return new String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8);
    }

    /** 解密后 JSON → 歌曲页：data.musiclist[] 映射，data.total 是榜内真实总数、每页 100 真分页。 */
    public static LxSinger.SongPage parseBoardSongsJson(String json, int page, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 200) throw new Exception("kw board songs code");
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxSinger.SongPage result = new LxSinger.SongPage();
        result.total = parseInt(text(data, "total"), -1);
        JsonArray list = data.has("musiclist") && data.get("musiclist").isJsonArray() ? data.getAsJsonArray("musiclist") : new JsonArray();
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
     * 榜内条目 → MusicSong（leaderboard.js filterData 口径）：songmid=item.id、albumId 驼峰、
     * img=item.pic、音质解析小写字段 n_minfo（与歌单详情的大写 N_MINFO 不同，同一套正则）。
     */
    static MusicSong parseBoardItem(JsonObject item, String seatSourceId) {
        String minfo = text(item, "n_minfo");
        String songmid = text(item, "id");
        if (minfo.isEmpty() || songmid.isEmpty()) return null;
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        for (String segment : minfo.split(";")) {
            Matcher matcher = MINFO.matcher(segment);
            if (!matcher.find()) continue;
            String type;
            switch (matcher.group(2)) {
                case "4000":
                    type = "flac24bit";
                    break;
                case "2000":
                    type = "flac";
                    break;
                case "320":
                    type = "320k";
                    break;
                case "128":
                    type = "128k";
                    break;
                default:
                    continue;
            }
            if (types.contains(type)) continue;
            types.add(type);
            sizes.add(matcher.group(4));
        }
        List<String> orderedTypes = new ArrayList<>();
        List<String> orderedSizes = new ArrayList<>();
        for (int i = types.size() - 1; i >= 0; i--) {
            orderedTypes.add(types.get(i));
            orderedSizes.add(sizes.get(i));
        }
        String name = LxSearchText.decodeName(text(item, "name"));
        if (name.isEmpty()) return null;
        String singer = LxSearchText.decodeName(text(item, "artist")).replace("&", "、");
        String albumName = LxSearchText.decodeName(text(item, "album"));
        String albumId = text(item, "albumId");
        int durationSec = parseInt(text(item, "duration"), 0);
        String artwork = text(item, "pic");

        JsonObject extras = new JsonObject();
        extras.addProperty("source", PLATFORM);
        extras.addProperty("songmid", songmid);
        extras.addProperty("albumId", albumId);
        extras.addProperty("albumName", albumName);
        extras.addProperty("name", name);
        extras.addProperty("singer", singer);
        List<String> upperSizes = new ArrayList<>();
        for (String size : orderedSizes) upperSizes.add(size.toUpperCase(java.util.Locale.US));
        LxSearchText.putTypes(extras, orderedTypes, upperSizes, null);

        MusicSong song = new MusicSong(songmid, name, singer, albumName, artwork, durationSec * 1000L, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(orderedTypes));
        song.setExtras(extras);
        return song;
    }

    private static String wbdEncrypt(String json) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(wbdKey(), "AES"));
        return base64Encode(cipher.doFinal(json.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] wbdKey() {
        return base64Decode(WBD_KEY_BASE64);
    }

    /** 标准 Base64 编码（纯 Java 实现，与 LxTxSearch 同口径：minSdk 24 无 java.util.Base64，且要能在单测里脱离 Android 运行时验证）。 */
    static String base64Encode(byte[] data) {
        char[] table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i += 3) {
            int b0 = data[i] & 0xff;
            int b1 = i + 1 < data.length ? data[i + 1] & 0xff : 0;
            int b2 = i + 2 < data.length ? data[i + 2] & 0xff : 0;
            sb.append(table[b0 >> 2]);
            sb.append(table[((b0 & 0x03) << 4) | (b1 >> 4)]);
            sb.append(i + 1 < data.length ? table[((b1 & 0x0f) << 2) | (b2 >> 6)] : '=');
            sb.append(i + 2 < data.length ? table[b2 & 0x3f] : '=');
        }
        return sb.toString();
    }

    /** 标准 Base64 解码（纯 Java 实现）：跳过字母表外字符（含空白），'=' 填充按标准口径收尾。 */
    static byte[] base64Decode(String value) {
        int[] table = new int[128];
        java.util.Arrays.fill(table, -1);
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        for (int i = 0; i < alphabet.length(); i++) table[alphabet.charAt(i)] = i;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '=') break;
            if (c >= 128 || table[c] < 0) continue;
            buffer = (buffer << 6) | table[c];
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buffer >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }

    private static String md5Upper(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder();
        for (byte b : digest) out.append(String.format("%02X", b));
        return out.toString();
    }

    private static String percentDecode(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%' && i + 2 < value.length()) {
                try {
                    out.append((char) Integer.parseInt(value.substring(i + 1, i + 3), 16));
                    i += 2;
                    continue;
                } catch (Exception ignored) {
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    // ---------------- 歌单详情（按 digest 分发） ----------------

    public static LxSearch.Req buildPlaylistDetailRequest(String pid, int page) {
        String url = DETAIL_URL + "?op=getlistinfo&pid=" + LxSearch.urlEncode(pid)
                + "&pn=" + (page - 1) + "&rn=" + DETAIL_LIMIT
                + "&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=MUSIC_9.0.5.0_W1&newver=1";
        return LxSearch.Req.get(url);
    }

    public static LxSearch.Req buildDigest5InfoRequest(String nodeId) {
        String url = DIGEST5_INFO_URL + "?op=query&cont=ninfo&node=" + LxSearch.urlEncode(nodeId)
                + "&pn=0&rn=1&fmt=json&src=mbox&level=2";
        return LxSearch.Req.get(url);
    }

    /** digest5 第二步请求：与主路径同一个 pl.svc（洛雪源码此分支 pn 多打了一个 '}'，服务端宽容，这里写正）。 */
    public static LxSearch.Req buildDigest5DetailRequest(String pid, int page) {
        String url = DETAIL_URL + "?op=getlistinfo&pid=" + LxSearch.urlEncode(pid)
                + "&pn=" + (page - 1) + "&rn=" + DETAIL_LIMIT
                + "&encode=utf-8&keyset=pl2012&identity=kuwo&pcmp4=1";
        return LxSearch.Req.get(url);
    }

    public static LxBrowse.Detail playlistDetail(LxBrowseSearch.Fetcher fetcher, String playlistId, int page, String seatSourceId) throws Exception {
        String id = playlistId == null ? "" : playlistId.trim();
        String digest = "";
        if (id.startsWith("digest-")) {
            int split = id.indexOf("__");
            if (split > 0) {
                digest = id.substring("digest-".length(), split);
                id = id.substring(split + 2);
            }
        } else if (id.contains("/")) {
            Matcher matcher = PLAYLIST_LINK.matcher(id);
            if (matcher.matches()) id = matcher.group(1);
        }
        if ("13".equals(digest)) {
            // digest 13 是专辑，走专辑模块，不在歌单详情口径内；本批广场/搜索产出的歌单卡不会带 13。
            LxBrowse.Detail empty = new LxBrowse.Detail();
            empty.total = 0;
            return empty;
        }
        if (digest.isEmpty() || "8".equals(digest)) {
            return parsePlaylistDetail(fetcher.execute(buildPlaylistDetailRequest(id, page)), page, seatSourceId);
        }
        // digest 5 及其余：qukudata 两步——先 ninfo 取 sourceid，再用 sourceid 调 pl.svc。
        String sourceId = parseDigest5SourceId(fetcher.execute(buildDigest5InfoRequest(id)));
        if (sourceId.isEmpty()) throw new Exception("kw digest5 sourceid empty");
        return parsePlaylistDetail(fetcher.execute(buildDigest5DetailRequest(sourceId, page)), page, seatSourceId);
    }

    /** ninfo 响应 → child[0].sourceid（无 child 时空串）。 */
    public static String parseDigest5SourceId(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonArray child = root.has("child") && root.get("child").isJsonArray() ? root.getAsJsonArray("child") : new JsonArray();
        if (child.size() == 0 || !child.get(0).isJsonObject()) return "";
        return text(child.get(0).getAsJsonObject(), "sourceid");
    }

    /**
     * pl.svc 响应 → Detail：result 须为 ok；musiclist[] 逐条复用歌手线的 parseObjStrItem
     * （songmid 取条目 id、大写 N_MINFO 同口径）；info 取 title/pic/info/uname/playnum。
     * hasMore 按页容量口径：total 超过 page*1000 才有下一页。
     */
    public static LxBrowse.Detail parsePlaylistDetail(String body, int page, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!"ok".equals(text(root, "result"))) throw new Exception("kw playlist detail result");
        LxBrowse.Detail detail = new LxBrowse.Detail();
        detail.name = LxSearchText.decodeName(text(root, "title"));
        detail.img = text(root, "pic");
        detail.desc = LxSearchText.decodeName(text(root, "info"));
        detail.author = LxSearchText.decodeName(text(root, "uname"));
        detail.playCount = playCountText(text(root, "playnum"));
        detail.total = parseInt(text(root, "total"), -1);
        JsonArray list = root.has("musiclist") && root.get("musiclist").isJsonArray() ? root.getAsJsonArray("musiclist") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            MusicSong song = LxKwSinger.parseObjStrItem(item, seatSourceId, text(item, "id"));
            if (song != null) detail.songs.add(song);
        }
        detail.hasMore = detail.total >= 0 && (long) page * DETAIL_LIMIT < detail.total;
        return detail;
    }

    // ---------------- 歌单搜索 ----------------

    public static LxSearch.Req buildSearchPlaylistsRequest(String keyword, int page) {
        String url = SEARCH_URL + "?all=" + LxSearch.urlEncode(keyword)
                + "&pn=" + (page - 1) + "&rn=" + SEARCH_LIMIT
                + "&rformat=json&encoding=utf8&ver=mbox&vipver=MUSIC_8.7.7.0_BCS37&plat=pc&devid=28156413&ft=playlist&pay=0&needliveshow=0";
        return LxSearch.Req.get(url);
    }

    public static LxBrowse.PlaylistPage searchPlaylists(LxBrowseSearch.Fetcher fetcher, String keyword, int page) throws Exception {
        return parseSearchPlaylists(fetcher.execute(buildSearchPlaylistsRequest(keyword, page)), page);
    }

    /** 歌单搜索响应（objStr 格式）→ 歌单页：abslist[] 经 search 的 filterList 映射，id 是裸数字（详情按 digest 8），总数 TOTAL。 */
    public static LxBrowse.PlaylistPage parseSearchPlaylists(String body, int page) throws Exception {
        JsonObject root = JsonParser.parseString(LxKwObjStr.toJson(body)).getAsJsonObject();
        LxBrowse.PlaylistPage result = new LxBrowse.PlaylistPage();
        result.total = parseInt(text(root, "TOTAL"), -1);
        JsonArray list = root.has("abslist") && root.get("abslist").isJsonArray() ? root.getAsJsonArray("abslist") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = text(item, "playlistid");
            String name = LxSearchText.decodeName(text(item, "name"));
            if (id.isEmpty() || name.isEmpty()) continue;
            result.cards.add(new LxBrowse.PlaylistCard(PLATFORM, id, name, text(item, "pic"),
                    LxSearchText.decodeName(text(item, "nickname")), playCountText(text(item, "playcnt")),
                    LxSearchText.decodeName(text(item, "intro")), parseInt(text(item, "songnum"), -1)));
        }
        result.hasMore = result.total >= 0 ? !result.cards.isEmpty() && (long) page * SEARCH_LIMIT < result.total
                : !result.cards.isEmpty();
        return result;
    }

    // ---------------- 共用 ----------------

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

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
