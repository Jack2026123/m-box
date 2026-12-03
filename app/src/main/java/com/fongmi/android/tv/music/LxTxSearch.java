package com.fongmi.android.tv.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * QQ 音乐搜索对接（升级版65）：对照洛雪 tx/musicSearch.js + tx/utils/crypto.js 的 zzcSign + tx/utils/index.js 的 signRequest。
 * zzc 是纯变换签名（SHA1 后按固定下标表抽字 + 固定字节表 XOR 后 Base64 去符号），无密钥；
 * 下标表里有个 40 超出 SHA1 十六进制串长度，JS 里取到 undefined 拼成空串——这里照实复刻（越界跳过）。
 * 请求体 comm 里的登录令牌恒为空串（匿名搜索），字段顺序与洛雪一致（签名是对整串算的，顺序不能变）。
 * 命门字段：strMediaMid（file.media_mid）必须带走，缺它的条目洛雪直接丢弃，这里同样丢弃。
 */
public class LxTxSearch {

    public static final String PLATFORM = "tx";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Random RANDOM = new Random();

    private LxTxSearch() {
    }

    /** zzc 签名（纯函数，可单测）：入参是请求体 JSON 原文。 */
    public static String zzcSign(String text) throws Exception {
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
        byte[] digest = sha1.digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format("%02x", b & 0xff));
        String hash = hex.toString();
        String part1 = pick(hash, LxSearchConstants.TX_ZZC_PART1_INDEXES);
        String part2 = pick(hash, LxSearchConstants.TX_ZZC_PART2_INDEXES);
        byte[] scrambled = new byte[LxSearchConstants.TX_ZZC_SCRAMBLE.length];
        for (int i = 0; i < scrambled.length; i++) {
            int hashByte = Integer.parseInt(hash.substring(i * 2, i * 2 + 2), 16);
            scrambled[i] = (byte) (LxSearchConstants.TX_ZZC_SCRAMBLE[i] ^ hashByte);
        }
        String b64 = base64(scrambled).replace("/", "").replace("+", "").replace("=", "").replace("\\", "");
        return ("zzc" + part1 + b64 + part2).toLowerCase(java.util.Locale.US);
    }

    /** 标准 Base64 编码（纯 Java 实现：签名函数要能在单测里脱离 Android 运行时验证）。 */
    static String base64(byte[] data) {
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

    private static String pick(String hash, int[] indexes) {
        StringBuilder sb = new StringBuilder();
        for (int index : indexes) {
            if (index >= 0 && index < hash.length()) sb.append(hash.charAt(index));
        }
        return sb.toString();
    }

    /** searchid：32 位大写十六进制 + 5 位补零随机数（洛雪 getSearchId 的形状）。 */
    static String newSearchId() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++) sb.append(Integer.toString(RANDOM.nextInt(16), 16));
        sb.append(String.format("%05d", RANDOM.nextInt(100000)));
        return sb.toString().toUpperCase(java.util.Locale.US);
    }

    /** 请求体 JSON 原文（字段顺序与洛雪一致，签名按此串计算）。 */
    public static String buildBody(String keyword, int page, int limit) {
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
        param.addProperty("search_type", 0);
        param.addProperty("searchid", newSearchId());
        JsonObject module = new JsonObject();
        module.addProperty("module", "music.search.SearchCgiService");
        module.addProperty("method", "DoSearchForQQMusicDesktop");
        module.add("param", param);
        JsonObject root = new JsonObject();
        root.add("comm", comm);
        root.add("music.search.SearchCgiService", module);
        return GSON.toJson(root);
    }

    public static LxSearch.Req buildRequest(String keyword, int page, int limit) throws Exception {
        String body = buildBody(keyword, page, limit);
        String url = LxSearchConstants.TX_SEARCH_URL + "?sign=" + zzcSign(body);
        LxSearch.Req req = LxSearch.Req.post(url, body, "application/json; charset=utf-8");
        req.headers.put("User-Agent", LxSearchConstants.TX_UA);
        return req;
    }

    public static LxSearchPage parse(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 0) throw new Exception("tx search code");
        JsonObject req = null;
        if (root.has("music.search.SearchCgiService") && root.get("music.search.SearchCgiService").isJsonObject()) {
            req = root.getAsJsonObject("music.search.SearchCgiService");
        } else if (root.has("req") && root.get("req").isJsonObject()) {
            req = root.getAsJsonObject("req");
        }
        if (req == null || !req.has("code") || req.get("code").getAsInt() != 0) throw new Exception("tx search req code");
        JsonObject data = req.has("data") && req.get("data").isJsonObject() ? req.getAsJsonObject("data") : new JsonObject();
        LxSearchPage result = new LxSearchPage(PLATFORM);
        if (data.has("meta") && data.get("meta").isJsonObject() && data.getAsJsonObject("meta").has("sum")) {
            result.total = data.getAsJsonObject("meta").get("sum").getAsInt();
        }
        JsonArray list = new JsonArray();
        if (data.has("body") && data.get("body").isJsonObject()) {
            JsonObject bodyObj = data.getAsJsonObject("body");
            if (bodyObj.has("song") && bodyObj.get("song").isJsonObject()
                    && bodyObj.getAsJsonObject("song").has("list") && bodyObj.getAsJsonObject("song").get("list").isJsonArray()) {
                list = bodyObj.getAsJsonObject("song").getAsJsonArray("list");
            }
        }
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = parseItem(element.getAsJsonObject(), seatSourceId);
            if (song != null) result.songs.add(song);
        }
        return result;
    }

    /** 条目解析（升级版66 第 5 条起歌手线同包复用：歌手歌曲/专辑歌曲的条目与搜索同构）。 */
    static MusicSong parseItem(JsonObject item, String seatSourceId) {
        JsonObject file = item.has("file") && item.get("file").isJsonObject() ? item.getAsJsonObject("file") : new JsonObject();
        String strMediaMid = text(file, "media_mid");
        if (strMediaMid.isEmpty()) return null;
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        addType(types, sizes, "128k", longOf(file, "size_128mp3"));
        addType(types, sizes, "320k", longOf(file, "size_320mp3"));
        addType(types, sizes, "flac", longOf(file, "size_flac"));
        addType(types, sizes, "flac24bit", longOf(file, "size_hires"));

        List<String> singerNames = new ArrayList<>();
        String firstSingerMid = "";
        if (item.has("singer") && item.get("singer").isJsonArray()) {
            for (JsonElement singer : item.getAsJsonArray("singer")) {
                if (!singer.isJsonObject()) continue;
                singerNames.add(text(singer.getAsJsonObject(), "name"));
                if (firstSingerMid.isEmpty()) firstSingerMid = text(singer.getAsJsonObject(), "mid");
            }
        }
        String singer = LxSearchText.joinSingers(singerNames);
        String albumName = "";
        String albumId = "";
        if (item.has("album") && item.get("album").isJsonObject()) {
            albumName = text(item.getAsJsonObject("album"), "name");
            albumId = text(item.getAsJsonObject("album"), "mid");
        }
        String songmid = text(item, "mid");
        String name = text(item, "title");
        long durationSec = longOf(item, "interval");
        String img;
        if (albumId.isEmpty() || "空".equals(albumId)) {
            img = firstSingerMid.isEmpty() ? "" : "https://y.gtimg.cn/music/photo_new/T001R500x500M000" + firstSingerMid + ".jpg";
        } else {
            img = "https://y.gtimg.cn/music/photo_new/T002R500x500M000" + albumId + ".jpg";
        }

        JsonObject extras = new JsonObject();
        extras.addProperty("source", PLATFORM);
        extras.addProperty("songmid", songmid);
        extras.addProperty("strMediaMid", strMediaMid);
        if (item.has("id")) extras.add("songId", item.get("id"));
        extras.addProperty("albumMid", albumId);
        extras.addProperty("albumId", albumId);
        extras.addProperty("albumName", albumName);
        extras.addProperty("name", name);
        extras.addProperty("singer", singer);
        LxSearchText.putTypes(extras, types, sizes, null);

        MusicSong song = new MusicSong(songmid, name, singer, albumName, img, durationSec * 1000L, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(types));
        song.setExtras(extras);
        return song;
    }

    private static void addType(List<String> types, List<String> sizes, String type, long size) {
        if (size == 0) return;
        types.add(type);
        sizes.add(LxSearchText.sizeFormat(size));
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
