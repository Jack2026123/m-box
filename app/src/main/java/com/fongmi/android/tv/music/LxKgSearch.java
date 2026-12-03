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
 * 酷狗搜索对接（升级版65）：对照洛雪 kg/musicSearch.js。
 * 搜索本身无签名；Grp 子数组是同歌的其他版本——洛雪原版此处有个笔误（去重键误用父条目的
 * Audioid+FileHash，导致子条目永远被跳过），这里按其注释本意用子条目自己的键去重展开（已在说明中披露）。
 * 命门：每个音质档各带自己的 hash（FileHash/HQFileHash/SQFileHash/ResFileHash），必须整表带走，
 * 播放时脚本按档取 hash 换链，漏一档断一档。
 * 封面用返回里的 Image 模板（{size}→400）——仅展示用，不进解析契约（洛雪原版此项置空）。
 */
public class LxKgSearch {

    public static final String PLATFORM = "kg";

    private LxKgSearch() {
    }

    public static LxSearch.Req buildRequest(String keyword, int page, int limit) {
        String url = LxSearchConstants.KG_SEARCH_URL
                + "?keyword=" + LxSearch.urlEncode(keyword)
                + "&page=" + page + "&pagesize=" + limit
                + "&userid=0&clientver=&platform=WebFilter&filter=2&iscorrection=1&privilege_filter=0&area_code=1";
        return LxSearch.Req.get(url);
    }

    public static LxSearchPage parse(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("error_code") || root.get("error_code").getAsInt() != 0) throw new Exception("kg search error_code");
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxSearchPage result = new LxSearchPage(PLATFORM);
        result.total = data.has("total") ? data.get("total").getAsInt() : 0;
        JsonArray lists = data.has("lists") && data.get("lists").isJsonArray() ? data.getAsJsonArray("lists") : new JsonArray();
        Set<String> seen = new HashSet<>();
        for (JsonElement element : lists) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            addItem(result, item, seen, seatSourceId);
            if (item.has("Grp") && item.get("Grp").isJsonArray()) {
                for (JsonElement child : item.getAsJsonArray("Grp")) {
                    if (child.isJsonObject()) addItem(result, child.getAsJsonObject(), seen, seatSourceId);
                }
            }
        }
        return result;
    }

    private static void addItem(LxSearchPage result, JsonObject item, Set<String> seen, String seatSourceId) {
        String audioId = text(item, "Audioid");
        String fileHash = text(item, "FileHash");
        String key = audioId + fileHash;
        if (!seen.add(key)) return;
        result.songs.add(filterData(item, seatSourceId));
    }

    private static MusicSong filterData(JsonObject raw, String seatSourceId) {
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        addType(types, sizes, hashes, "128k", longOf(raw, "FileSize"), text(raw, "FileHash"));
        addType(types, sizes, hashes, "320k", longOf(raw, "HQFileSize"), text(raw, "HQFileHash"));
        addType(types, sizes, hashes, "flac", longOf(raw, "SQFileSize"), text(raw, "SQFileHash"));
        addType(types, sizes, hashes, "flac24bit", longOf(raw, "ResFileSize"), text(raw, "ResFileHash"));

        List<String> singerNames = new ArrayList<>();
        if (raw.has("Singers") && raw.get("Singers").isJsonArray()) {
            for (JsonElement singer : raw.getAsJsonArray("Singers")) {
                if (singer.isJsonObject()) singerNames.add(text(singer.getAsJsonObject(), "name"));
            }
        }
        String singer = LxSearchText.joinSingers(singerNames);
        String suffix = text(raw, "Suffix");
        String name = LxSearchText.decodeName(text(raw, "OriSongName") + (suffix.isEmpty() ? "" : " " + suffix));
        String albumName = LxSearchText.decodeName(text(raw, "AlbumName"));
        String albumId = text(raw, "AlbumID");
        String songmid = text(raw, "Audioid");
        String hash = text(raw, "FileHash");
        long durationSec = longOf(raw, "Duration");
        String image = text(raw, "Image");
        String artwork = image.isEmpty() ? "" : image.replace("{size}", "400");

        JsonObject extras = new JsonObject();
        extras.addProperty("source", PLATFORM);
        extras.addProperty("songmid", songmid);
        extras.addProperty("hash", hash);
        extras.addProperty("albumId", albumId);
        extras.addProperty("albumName", albumName);
        extras.addProperty("name", name);
        extras.addProperty("singer", singer);
        LxSearchText.putTypes(extras, types, sizes, hashes);

        MusicSong song = new MusicSong(songmid, name, singer, albumName, artwork, durationSec * 1000L, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(types));
        song.setExtras(extras);
        return song;
    }

    private static void addType(List<String> types, List<String> sizes, List<String> hashes, String type, long size, String hash) {
        if (size == 0) return;
        types.add(type);
        sizes.add(LxSearchText.sizeFormat(size));
        hashes.add(hash);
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
