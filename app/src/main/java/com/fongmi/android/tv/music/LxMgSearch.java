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
 * 咪咕搜索对接（升级版65）：对照洛雪 mg/musicSearch.js（v3 接口）。
 * 签名在请求头：sign = MD5(关键词 + 盐A + "yyapp2" + 盐B + 设备号 + 时间戳毫秒)，盐与设备号写死在洛雪源码里（见常量区）。
 * 返回 songResultData.resultList 是嵌套数组（一组候选里多条），双层展开、按 copyrightId 去重、
 * 缺 songId/copyrightId 的丢弃；成功码是字符串 "000000"。命门字段 copyrightId 必须带走。
 */
public class LxMgSearch {

    public static final String PLATFORM = "mg";

    private LxMgSearch() {
    }

    /** 请求头签名（纯函数，可单测）。 */
    public static String sign(String keyword, String timestamp) throws Exception {
        String raw = keyword + LxSearchConstants.MG_SIGN_SALT_A + LxSearchConstants.MG_SIGN_APP
                + LxSearchConstants.MG_SIGN_SALT_B + LxSearchConstants.MG_DEVICE_ID + timestamp;
        return LxWySearch.md5Hex(raw);
    }

    public static LxSearch.Req buildRequest(String keyword, int page, int limit) throws Exception {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String url = LxSearchConstants.MG_SEARCH_URL
                + "?isCorrect=0&isCopyright=1&searchSwitch=" + LxSearchConstants.MG_SEARCH_SWITCH_ENCODED
                + "&pageSize=" + limit + "&text=" + LxSearch.urlEncode(keyword)
                + "&pageNo=" + page + "&sort=0&sid=USS";
        LxSearch.Req req = LxSearch.Req.get(url);
        req.headers.put("uiVersion", LxSearchConstants.MG_UI_VERSION);
        req.headers.put("deviceId", LxSearchConstants.MG_DEVICE_ID);
        req.headers.put("timestamp", timestamp);
        req.headers.put("sign", sign(keyword, timestamp));
        req.headers.put("channel", LxSearchConstants.MG_CHANNEL);
        req.headers.put("User-Agent", LxSearchConstants.MG_UA);
        return req;
    }

    public static LxSearchPage parse(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || !"000000".equals(root.get("code").getAsString())) {
            throw new Exception("mg search code " + (root.has("info") ? root.get("info").getAsString() : ""));
        }
        JsonObject songResultData = root.has("songResultData") && root.get("songResultData").isJsonObject()
                ? root.getAsJsonObject("songResultData") : new JsonObject();
        LxSearchPage result = new LxSearchPage(PLATFORM);
        result.total = songResultData.has("totalCount") ? Integer.parseInt(songResultData.get("totalCount").getAsString()) : 0;
        JsonArray resultList = songResultData.has("resultList") && songResultData.get("resultList").isJsonArray()
                ? songResultData.getAsJsonArray("resultList") : new JsonArray();
        Set<String> seen = new HashSet<>();
        for (JsonElement group : resultList) {
            if (!group.isJsonArray()) continue;
            for (JsonElement element : group.getAsJsonArray()) {
                if (!element.isJsonObject()) continue;
                MusicSong song = parseItem(element.getAsJsonObject(), seatSourceId, seen);
                if (song != null) result.songs.add(song);
            }
        }
        return result;
    }

    private static MusicSong parseItem(JsonObject data, String seatSourceId, Set<String> seen) {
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
                    case "ZQ24":
                        type = "flac24bit";
                        break;
                    default:
                        continue;
                }
                if (types.contains(type)) continue;
                long size = longOf(fmt, "asize");
                if (size == 0) size = longOf(fmt, "isize");
                types.add(type);
                sizes.add(LxSearchText.sizeFormat(size));
            }
        }

        List<String> singerNames = new ArrayList<>();
        if (data.has("singerList") && data.get("singerList").isJsonArray()) {
            for (JsonElement singer : data.getAsJsonArray("singerList")) {
                if (singer.isJsonObject()) singerNames.add(text(singer.getAsJsonObject(), "name"));
            }
        }
        String singer = LxSearchText.joinSingers(singerNames);
        String name = text(data, "name");
        String albumName = text(data, "album");
        String albumId = text(data, "albumId");
        long durationSec = longOf(data, "duration");
        String img = firstNonEmpty(text(data, "img3"), text(data, "img2"), text(data, "img1"));
        // 洛雪口径：选中的图不是 http 开头就补咪咕域名前缀
        if (!img.isEmpty() && !img.startsWith("http")) {
            img = "http://d.musicapp.migu.cn" + img;
        }

        JsonObject extras = new JsonObject();
        extras.addProperty("source", PLATFORM);
        extras.addProperty("songmid", songId);
        extras.addProperty("copyrightId", copyrightId);
        extras.addProperty("albumId", albumId);
        extras.addProperty("albumName", albumName);
        extras.addProperty("name", name);
        extras.addProperty("singer", singer);
        if (!text(data, "lrcUrl").isEmpty()) extras.addProperty("lrcUrl", text(data, "lrcUrl"));
        LxSearchText.putTypes(extras, types, sizes, null);

        MusicSong song = new MusicSong(songId, name, singer, albumName, img, durationSec * 1000L, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(types));
        song.setExtras(extras);
        return song;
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
