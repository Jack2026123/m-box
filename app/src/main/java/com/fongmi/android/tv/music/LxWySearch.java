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

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * 网易云搜索对接（升级版65）：对照洛雪 wy/musicSearch.js + wy/utils/crypto.js 的 eapi + wy/utils/index.js 的 eapiRequest。
 * eapi 报文：参数 JSON 先按 `nobody<路径>use<参数JSON>md5forencrypt` 做 MD5 摘要，
 * 再把 `<路径>-36cd479b6b5-<参数JSON>-36cd479b6b5-<摘要>` 整串 AES-128-ECB 加密转十六进制大写作 params 表单发出。
 * 填充口径：洛雪移动端标注 ECB_128_NoPadding，但其原生模块常量映射到 JCE 的 "AES"（即 ECB+PKCS 填充），
 * 桌面端 Node 实现也是 createCipheriv 默认 PKCS 填充——两边互证，这里用 PKCS5Padding（与 PKCS7 等价实现）。
 * 参数 JSON 的字段顺序会影响摘要，按洛雪 musicSearch 里的字面顺序固定拼装。
 * 音质判定照洛雪的 switch 穿越写法：maxbr=999000 会连带补出 flac/320k/128k 三档。
 */
public class LxWySearch {

    public static final String PLATFORM = "wy";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private LxWySearch() {
    }

    /** eapi 的 params 值（纯函数，可单测）：apiPath 是站内路径，paramJson 是参数 JSON 原文。 */
    public static String eapiParams(String apiPath, String paramJson) throws Exception {
        String message = "nobody" + apiPath + "use" + paramJson + "md5forencrypt";
        String digest = md5Hex(message);
        String data = apiPath + "-" + LxSearchConstants.WY_EAPI_SALT + "-" + paramJson + "-" + LxSearchConstants.WY_EAPI_SALT + "-" + digest;
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(LxSearchConstants.WY_EAPI_KEY.getBytes(StandardCharsets.UTF_8), "AES"));
        byte[] encrypted = cipher.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : encrypted) hex.append(String.format("%02X", b & 0xff));
        return hex.toString();
    }

    static String md5Hex(String text) throws Exception {
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        byte[] digest = md5.digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format("%02x", b & 0xff));
        return hex.toString();
    }

    /** 参数 JSON 原文（字段顺序与洛雪一致：keyword/needCorrect/channel/offset/scene/total/limit）。 */
    public static String buildParamJson(String keyword, int page, int limit) {
        JsonObject param = new JsonObject();
        param.addProperty("keyword", keyword);
        param.addProperty("needCorrect", "1");
        param.addProperty("channel", "typing");
        param.addProperty("offset", limit * (page - 1));
        param.addProperty("scene", "normal");
        param.addProperty("total", page == 1);
        param.addProperty("limit", limit);
        return GSON.toJson(param);
    }

    public static LxSearch.Req buildRequest(String keyword, int page, int limit) throws Exception {
        String params = eapiParams(LxSearchConstants.WY_SEARCH_PATH, buildParamJson(keyword, page, limit));
        LxSearch.Req req = LxSearch.Req.post(LxSearchConstants.WY_EAPI_URL, "params=" + params, "application/x-www-form-urlencoded");
        req.headers.put("User-Agent", LxSearchConstants.WY_UA);
        req.headers.put("origin", LxSearchConstants.WY_ORIGIN);
        return req;
    }

    public static LxSearchPage parse(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || root.get("code").getAsInt() != 200) throw new Exception("wy search code");
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxSearchPage result = new LxSearchPage(PLATFORM);
        result.total = data.has("totalCount") ? data.get("totalCount").getAsInt() : 0;
        JsonArray resources = data.has("resources") && data.get("resources").isJsonArray() ? data.getAsJsonArray("resources") : new JsonArray();
        for (JsonElement element : resources) {
            if (!element.isJsonObject()) continue;
            JsonObject resource = element.getAsJsonObject();
            if (!resource.has("baseInfo") || !resource.get("baseInfo").isJsonObject()) continue;
            JsonObject baseInfo = resource.getAsJsonObject("baseInfo");
            if (!baseInfo.has("simpleSongData") || !baseInfo.get("simpleSongData").isJsonObject()) continue;
            result.songs.add(parseItem(baseInfo.getAsJsonObject("simpleSongData"), seatSourceId));
        }
        return result;
    }

    /** 条目解析（升级版66 第 5 条起歌手线同包复用：专辑歌曲的条目与搜索 simpleSongData 同构）。 */
    static MusicSong parseItem(JsonObject item, String seatSourceId) {
        JsonObject privilege = item.has("privilege") && item.get("privilege").isJsonObject() ? item.getAsJsonObject("privilege") : new JsonObject();
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        if ("hires".equals(text(privilege, "maxBrLevel"))) {
            types.add("flac24bit");
            sizes.add(sizeOf(item, "hr"));
        }
        long maxbr = longOf(privilege, "maxbr");
        // 洛雪原版是 switch 穿越（无 break）：999000 连带补 320k 与 128k，320000 连带补 128k
        if (maxbr == 999000) {
            types.add("flac");
            sizes.add(sizeOf(item, "sq"));
            types.add("320k");
            sizes.add(sizeOf(item, "h"));
            types.add("128k");
            sizes.add(sizeOf(item, "l"));
        } else if (maxbr == 320000) {
            types.add("320k");
            sizes.add(sizeOf(item, "h"));
            types.add("128k");
            sizes.add(sizeOf(item, "l"));
        } else if (maxbr == 192000 || maxbr == 128000) {
            types.add("128k");
            sizes.add(sizeOf(item, "l"));
        }
        // 洛雪 handleResult 末尾 reverse
        List<String> orderedTypes = new ArrayList<>();
        List<String> orderedSizes = new ArrayList<>();
        for (int i = types.size() - 1; i >= 0; i--) {
            orderedTypes.add(types.get(i));
            orderedSizes.add(sizes.get(i));
        }

        List<String> singerNames = new ArrayList<>();
        if (item.has("ar") && item.get("ar").isJsonArray()) {
            for (JsonElement singer : item.getAsJsonArray("ar")) {
                if (singer.isJsonObject()) singerNames.add(text(singer.getAsJsonObject(), "name"));
            }
        }
        String singer = LxSearchText.joinSingers(singerNames);
        String name = text(item, "name");
        String albumName = "";
        String albumId = "";
        String pic = "";
        if (item.has("al") && item.get("al").isJsonObject()) {
            JsonObject al = item.getAsJsonObject("al");
            albumName = text(al, "name");
            albumId = al.has("id") ? al.get("id").getAsString() : "";
            pic = text(al, "picUrl");
        }
        String songmid = item.has("id") ? item.get("id").getAsString() : "";
        long durationMs = longOf(item, "dt");

        JsonObject extras = new JsonObject();
        extras.addProperty("source", PLATFORM);
        extras.addProperty("songmid", songmid);
        extras.addProperty("albumId", albumId);
        extras.addProperty("albumName", albumName);
        extras.addProperty("name", name);
        extras.addProperty("singer", singer);
        LxSearchText.putTypes(extras, orderedTypes, orderedSizes, null);

        MusicSong song = new MusicSong(songmid, name, singer, albumName, pic, durationMs, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(orderedTypes));
        song.setExtras(extras);
        return song;
    }

    private static String sizeOf(JsonObject item, String key) {
        if (!item.has(key) || !item.get(key).isJsonObject()) return "";
        JsonObject tier = item.getAsJsonObject(key);
        return tier.has("size") ? LxSearchText.sizeFormat(tier.get("size").getAsLong()) : "";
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
