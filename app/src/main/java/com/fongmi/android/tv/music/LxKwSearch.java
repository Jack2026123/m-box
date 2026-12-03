package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 酷我搜索对接（升级版65）：1:1 对照洛雪 kw/musicSearch.js。
 * 裸 GET 无签名；音质靠返回里 N_MINFO 文本正则解析（bitrate 4000→flac24bit、2000→flac、320→320k、128→128k）。
 * 封面（升级版69 补接）：洛雪原版 handleResult 把 img 硬写 null，但搜索响应 abslist 条目本身
 * 自带 web_albumpic_short（专辑封面短路径）——65 版照抄洛雪口径漏接，导致 kw 搜索行只有色块。
 * 现按 kw 家族既有拼法补接：KW_ALBUMCOVER_BASE + web_albumpic_short，与歌手线
 * LxKwSinger.parseObjStrItem 同字段同图床同口径（2026-11-07 沙箱实测拼出的地址回 200 image/jpeg）；
 * 字段缺失/为空时保持空封面，行回落首字色块，与此前行为一致。
 */
public class LxKwSearch {

    public static final String PLATFORM = "kw";

    private static final Pattern MINFO = Pattern.compile("level:(\\w+),bitrate:(\\d+),format:(\\w+),size:([\\w.]+)");

    private LxKwSearch() {
    }

    public static LxSearch.Req buildRequest(String keyword, int page, int limit) {
        String url = LxSearchConstants.KW_SEARCH_URL
                + "?client=kt&all=" + LxSearch.urlEncode(keyword)
                + "&pn=" + (page - 1) + "&rn=" + limit
                + "&uid=" + LxSearchConstants.KW_UID
                + "&ver=" + LxSearchConstants.KW_VER
                + "&vipver=1&show_copyright_off=1&newver=1&ft=music&cluster=0&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1&issubtitle=1";
        return LxSearch.Req.get(url);
    }

    /** 解析一页响应；形态不对（SHOW=0 的空壳页、条目缺 N_MINFO）按洛雪口径整页判失败抛异常，由门面重试。 */
    public static LxSearchPage parse(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        String totalText = text(root, "TOTAL");
        String show = text(root, "SHOW");
        if (!"0".equals(totalText) && "0".equals(show)) throw new Exception("kw empty shell page");
        LxSearchPage result = new LxSearchPage(PLATFORM);
        result.total = parseInt(totalText, 0);
        JsonArray list = root.has("abslist") && root.get("abslist").isJsonArray() ? root.getAsJsonArray("abslist") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            result.songs.add(parseItem(element.getAsJsonObject(), seatSourceId));
        }
        return result;
    }

    private static MusicSong parseItem(JsonObject info, String seatSourceId) throws Exception {
        String minfo = text(info, "N_MINFO");
        if (minfo.isEmpty()) throw new Exception("kw item missing N_MINFO");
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
        // 洛雪 handleResult 末尾 reverse 成由高到低
        List<String> orderedTypes = new ArrayList<>();
        List<String> orderedSizes = new ArrayList<>();
        for (int i = types.size() - 1; i >= 0; i--) {
            orderedTypes.add(types.get(i));
            orderedSizes.add(sizes.get(i));
        }
        String songmid = text(info, "MUSICRID").replace("MUSIC_", "");
        String name = LxSearchText.decodeName(text(info, "SONGNAME"));
        String singer = LxSearchText.decodeName(text(info, "ARTIST")).replace("&", "、");
        String albumName = LxSearchText.decodeName(text(info, "ALBUM"));
        String albumId = LxSearchText.decodeName(text(info, "ALBUMID"));
        int durationSec = parseInt(text(info, "DURATION"), 0);
        // 升级版69：响应自带的专辑封面短路径，按 kw 家族既有图床拼法补接（歌手线同口径）。
        String picShort = text(info, "web_albumpic_short");
        String artwork = picShort.isEmpty() ? "" : LxSearchConstants.KW_ALBUMCOVER_BASE + picShort;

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
