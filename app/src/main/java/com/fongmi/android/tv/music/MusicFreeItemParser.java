package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * MusicFree 插件返回结构的翻译层（纯逻辑，可单测）。
 * 输入是宿主把插件返回值 JSON.stringify 后的字符串；输出是统一接口模型。
 * 注意：插件 duration 单位不统一（有毫秒有秒），按阈值换算：数值 > 10000 视为毫秒，否则视为秒×1000。
 * 10 秒内的短音频两种读法结果相同；1 小时以上的长音频按秒读会偏大，但歌曲场景可忽略。
 */
public class MusicFreeItemParser {

    /** 插件元信息（module.exports 里读出的 platform/version/name；name 为插件自报名，升级版76丙段补读）。 */
    public static class Meta {
        public String platform = "";
        public String version = "";
        public String name = "";
    }

    private MusicFreeItemParser() {
    }

    public static Meta parseMeta(String json) {
        Meta meta = new Meta();
        JsonObject obj = asObject(json);
        if (obj == null) return meta;
        meta.platform = optString(obj, "platform");
        meta.version = optString(obj, "version");
        meta.name = optString(obj, "name");
        return meta;
    }

    /** search 返回 {isEnd, data[]} → 歌曲列表（isEnd 由调用方另行读取 parseIsEnd）。 */
    public static List<MusicSong> parseSearch(String json, String sourceId, String sourceName, String platform) {
        JsonObject obj = asObject(json);
        if (obj == null) return new ArrayList<>();
        JsonArray data = obj.has("data") && obj.get("data").isJsonArray() ? obj.getAsJsonArray("data") : null;
        if (data == null) return new ArrayList<>();
        return parseSongItems(data, sourceId, sourceName, platform);
    }

    /** 榜单详情返回 {musicList[]}（无 musicList 时退化读 data[]）→ 歌曲列表，同样原样保留附加字段。 */
    public static List<MusicSong> parseTopListDetail(String json, String sourceId, String sourceName, String platform) {
        JsonObject obj = asObject(json);
        if (obj == null) return new ArrayList<>();
        JsonArray data = null;
        if (obj.has("musicList") && obj.get("musicList").isJsonArray()) data = obj.getAsJsonArray("musicList");
        else if (obj.has("data") && obj.get("data").isJsonArray()) data = obj.getAsJsonArray("data");
        if (data == null) return new ArrayList<>();
        return parseSongItems(data, sourceId, sourceName, platform);
    }

    /** 榜单组返回 [{title, data:[{id, title, description, ...}]}] → 榜单卡片（rawJson 供详情接口原样回传）。 */
    public static List<MusicTopList> parseTopLists(String json) {
        List<MusicTopList> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (Exception e) {
            return out;
        }
        JsonArray groups = null;
        if (root.isJsonArray()) groups = root.getAsJsonArray();
        else if (root.isJsonObject() && root.getAsJsonObject().has("data") && root.getAsJsonObject().get("data").isJsonArray()) {
            groups = root.getAsJsonObject().getAsJsonArray("data");
        }
        if (groups == null) return out;
        for (JsonElement groupElement : groups) {
            if (!groupElement.isJsonObject()) continue;
            JsonObject group = groupElement.getAsJsonObject();
            String groupTitle = optString(group, "title");
            if (!group.has("data") || !group.get("data").isJsonArray()) continue;
            for (JsonElement itemElement : group.getAsJsonArray("data")) {
                if (!itemElement.isJsonObject()) continue;
                JsonObject item = itemElement.getAsJsonObject();
                MusicTopList top = new MusicTopList();
                top.setGroupTitle(groupTitle);
                top.setId(optString(item, "id"));
                top.setTitle(optString(item, "title"));
                top.setDescription(optString(item, "description"));
                // 升级版76 甲段：网易/QQ 真样本里封面在 artwork/coverImg 而不在 cover（av76_mf_samples），按序兜底。
                String cover = optString(item, "cover");
                if (cover.isEmpty()) cover = optString(item, "coverImg");
                if (cover.isEmpty()) cover = optString(item, "artwork");
                top.setCover(cover);
                top.setRawJson(item.toString());
                if (!top.getId().isEmpty() || !top.getTitle().isEmpty()) out.add(top);
            }
        }
        return out;
    }

    /** 歌曲条目数组 → 歌曲列表：标准字段照常翻译，其余字段原样保留进 extras（取地址时交回插件）。 */
    public static List<MusicSong> parseSongItems(JsonArray data, String sourceId, String sourceName, String platform) {
        List<MusicSong> songs = new ArrayList<>();
        for (JsonElement element : data) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            MusicSong song = new MusicSong();
            song.setId(optString(item, "id"));
            song.setTitle(optString(item, "title"));
            song.setArtist(parseArtist(item.get("artist")));
            song.setAlbum(optString(item, "album"));
            song.setArtwork(optString(item, "artwork"));
            song.setDurationMs(parseDuration(item));
            song.setSourceId(sourceId);
            song.setSourceName(sourceName);
            song.setPlatform(platform);
            song.setQualities(parseQualities(item));
            JsonObject extras = new JsonObject();
            for (Map.Entry<String, JsonElement> entry : item.entrySet()) {
                String key = entry.getKey();
                if (key.equals("id") || key.equals("title") || key.equals("artist") || key.equals("album")
                        || key.equals("artwork") || key.equals("duration") || key.equals("qualities")) {
                    continue;
                }
                extras.add(key, entry.getValue());
            }
            if (extras.size() > 0) song.setExtras(extras);
            // r428：整份原始条目留档，取链时原样回传（保住 _src/_srcOrder 等插件内部字段）
            song.setRawItem(item.deepCopy());
            if (!song.getId().isEmpty() || !song.getTitle().isEmpty()) songs.add(song);
        }
        return songs;
    }

    public static boolean parseIsEnd(String json) {
        JsonObject obj = asObject(json);
        if (obj == null) return true;
        return obj.has("isEnd") && obj.get("isEnd").isJsonPrimitive() && obj.get("isEnd").getAsBoolean();
    }

    /** getMediaSource 返回 {url, size, quality}；返回 false/null/空对象视为不可用。 */
    public static MusicMedia parseMediaSource(String json) {
        JsonObject obj = asObject(json);
        if (obj == null) return null;
        String url = optString(obj, "url");
        if (url.isEmpty()) return null;
        String quality = optString(obj, "quality");
        long size = 0;
        try {
            if (obj.has("size") && obj.get("size").isJsonPrimitive()) size = obj.get("size").getAsLong();
        } catch (Exception ignored) {
        }
        return new MusicMedia(url, quality, size, MusicHeaders.parse(obj));
    }

    /** getLyric 返回 {rawLrc, translation} → 原始歌词文本（可能为空）。 */
    public static String parseLyric(String json) {
        JsonObject obj = asObject(json);
        if (obj == null) return "";
        return optString(obj, "rawLrc");
    }

    private static String parseArtist(JsonElement element) {
        if (element == null || element.isJsonNull()) return "";
        if (element.isJsonPrimitive()) return element.getAsString();
        if (element.isJsonArray()) {
            List<String> names = new ArrayList<>();
            for (JsonElement item : element.getAsJsonArray()) {
                if (item.isJsonPrimitive()) names.add(item.getAsString());
                else if (item.isJsonObject()) names.add(optString(item.getAsJsonObject(), "name"));
            }
            return join(names, "、");
        }
        if (element.isJsonObject()) return optString(element.getAsJsonObject(), "name");
        return "";
    }

    private static long parseDuration(JsonObject item) {
        if (!item.has("duration")) return 0;
        try {
            double value = item.get("duration").getAsDouble();
            if (value <= 0) return 0;
            return value > 10000 ? (long) value : (long) (value * 1000);
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 档位解析（升级版75 修）：对象形 qualities 只认 low/standard/high/super 四键
     * 时，插件的 128k/320k/flac 等档会被丢光，pickMfQuality 只能回落传 standard——
     * 插件侧拿不到自己宣称的档，取链按错位档位走。改为：四档仍优先按四档顺序收，
     * 其余键按音质等级升序收（最低档在前，取链回落先取最易得的档），一个不少。
     */
    private static List<String> parseQualities(JsonObject item) {
        List<String> qualities = new ArrayList<>();
        if (!item.has("qualities")) return qualities;
        JsonElement element = item.get("qualities");
        if (element.isJsonArray()) {
            for (JsonElement q : element.getAsJsonArray()) {
                if (q.isJsonPrimitive()) qualities.add(q.getAsString());
            }
        } else if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            for (String key : new String[]{"low", "standard", "high", "super"}) {
                if (obj.has(key)) qualities.add(key);
            }
            List<String> rest = new ArrayList<>();
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                String key = entry.getKey();
                if (!qualities.contains(key)) rest.add(key);
            }
            rest.sort((a, b) -> Integer.compare(MusicQuality.rankOf(a), MusicQuality.rankOf(b)));
            qualities.addAll(rest);
        }
        return qualities;
    }

    private static JsonObject asObject(String json) {
        if (json == null || json.trim().isEmpty() || "false".equals(json.trim()) || "null".equals(json.trim())) return null;
        try {
            JsonElement element = JsonParser.parseString(json);
            return element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String optString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return "";
        try {
            return obj.get(key).getAsString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String item : items) {
            if (item == null || item.isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(item);
        }
        return sb.toString();
    }
}
