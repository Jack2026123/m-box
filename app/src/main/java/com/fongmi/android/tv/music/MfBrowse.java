package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MusicFree 浏览线数据模型＋解析（升级版76 甲段，纯逻辑，可单测）。
 * 形状全部按 av76_mf_samples/ 的真实抓取样本（2026-11-09 以 75 期同款沙箱宿主实跑用户 7 插件）写，
 * 不按规范想象：
 * - getRecommendSheetTags → {pinned:[tag], data:[{title, data:[tag]}]}，tag={id,title,platform}；
 * - getRecommendSheetsByTag / search(type=sheet) → {isEnd, data:[歌单条目]}，
 *   条目={id,title,artist,artwork,worksNum?,playCount?,description?}；
 * - getMusicSheetInfo → {isEnd, sheetItem:条目, musicList:[歌曲]}（喜马拉雅无 sheetItem，只有 musicList）；
 * - getAlbumInfo → {isEnd, albumItem|album:条目, musicList:[歌曲]}（蜻蜓头部键是 album；喜马拉雅无头部）；
 * - search(type=artist) → {isEnd, data:[{id,name|title,avatar|artwork,worksNum?}]}；
 * - search(type=album) → {isEnd, data:[专辑条目]}（与歌单条目同形，title/artist/artwork/worksNum）；
 * - getArtistWorks(type=music) → {isEnd, data:[歌曲]}；type=album → {isEnd, data:[专辑条目]}；
 * - getArtistInfo → 歌手条目本体（不带包裹）。
 * 产出对齐洛雪页既有模型（LxBrowse.PlaylistCard/Detail、LxSinger），页面/adaper 直接复用洛雪套件。
 * 歌单/歌手/专辑条目点进详情时须把原始 JSON 原样回传插件——PlaylistCard/LxSinger 没有 rawJson 字段，
 * 故解析时另产出按 id 查回的原始 JSON（SheetPage.rawById / Entry.rawJson），页面内保留。
 */
public class MfBrowse {

    private MfBrowse() {
    }

    /** 一个推荐标签（原始 JSON 供回传 getRecommendSheetsByTag）。 */
    public static class Tag {
        public String id = "";
        public String title = "";
        public String rawJson = "";
    }

    /** 一组推荐标签（getRecommendSheetTags 的 data[] 一项）。 */
    public static class TagGroup {
        public String title = "";
        public final List<Tag> tags = new ArrayList<>();
    }

    /** 推荐标签全量：置顶标签＋分组标签。 */
    public static class Tags {
        public final List<Tag> pinned = new ArrayList<>();
        public final List<TagGroup> groups = new ArrayList<>();

        /** 全部标签平铺（置顶在前），页面选标签/取默认标签用。 */
        public List<Tag> all() {
            List<Tag> out = new ArrayList<>(pinned);
            for (TagGroup group : groups) out.addAll(group.tags);
            return out;
        }

        public boolean isEmpty() {
            return pinned.isEmpty() && groups.isEmpty();
        }
    }

    /** 一页歌单卡＋按卡 id 查回的条目原始 JSON。 */
    public static class SheetPage {
        public final LxBrowse.PlaylistPage page = new LxBrowse.PlaylistPage();
        public final Map<String, String> rawById = new LinkedHashMap<>();
    }

    /** 一个歌手条目＋原始 JSON（回传 getArtistWorks/getArtistInfo 用）。 */
    public static class ArtistEntry {
        public final LxSinger singer;
        public final String rawJson;

        ArtistEntry(LxSinger singer, String rawJson) {
            this.singer = singer;
            this.rawJson = rawJson;
        }
    }

    /** 一页歌手条目。 */
    public static class ArtistPage {
        public final List<ArtistEntry> artists = new ArrayList<>();
        public boolean hasMore;
    }

    /** 一个专辑条目＋原始 JSON（回传 getAlbumInfo 用）。 */
    public static class AlbumEntry {
        public final LxSinger.Album album;
        public final String rawJson;

        AlbumEntry(LxSinger.Album album, String rawJson) {
            this.album = album;
            this.rawJson = rawJson;
        }
    }

    /** 一页专辑条目。 */
    public static class AlbumPage {
        public final List<AlbumEntry> albums = new ArrayList<>();
        public boolean hasMore;
    }

    // ---------- 解析 ----------

    public static Tags parseTags(String json) {
        Tags tags = new Tags();
        JsonElement root = parse(json);
        if (root == null) return tags;
        if (root.isJsonArray()) {
            TagGroup group = new TagGroup();
            for (JsonElement el : root.getAsJsonArray()) {
                Tag tag = parseTag(el);
                if (tag != null) group.tags.add(tag);
            }
            if (!group.tags.isEmpty()) tags.groups.add(group);
            return tags;
        }
        if (!root.isJsonObject()) return tags;
        JsonObject obj = root.getAsJsonObject();
        if (obj.has("pinned") && obj.get("pinned").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("pinned")) {
                Tag tag = parseTag(el);
                if (tag != null) tags.pinned.add(tag);
            }
        }
        if (obj.has("data") && obj.get("data").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("data")) {
                if (!el.isJsonObject()) continue;
                JsonObject g = el.getAsJsonObject();
                // 分组形 {title, data:[tag]}；若 data 不是数组则这一项本身就是标签。
                if (g.has("data") && g.get("data").isJsonArray()) {
                    TagGroup group = new TagGroup();
                    group.title = optString(g, "title");
                    for (JsonElement t : g.getAsJsonArray("data")) {
                        Tag tag = parseTag(t);
                        if (tag != null) group.tags.add(tag);
                    }
                    if (!group.tags.isEmpty()) tags.groups.add(group);
                } else {
                    Tag tag = parseTag(el);
                    if (tag != null) tags.pinned.add(tag);
                }
            }
        }
        return tags;
    }

    private static Tag parseTag(JsonElement el) {
        if (el == null || !el.isJsonObject()) return null;
        JsonObject obj = el.getAsJsonObject();
        Tag tag = new Tag();
        tag.id = optString(obj, "id");
        tag.title = firstNonEmpty(obj, "title", "name");
        tag.rawJson = obj.toString();
        return (tag.id.isEmpty() && tag.title.isEmpty()) ? null : tag;
    }

    /** {isEnd, data:[歌单条目]} → 歌单卡页（getRecommendSheetsByTag 与 search sheet 共用）。 */
    public static SheetPage parseSheets(String json, String platform) {
        SheetPage out = new SheetPage();
        JsonObject obj = asObject(json);
        if (obj == null) return out;
        JsonArray data = arrayOf(obj, "data");
        if (data == null) return out;
        for (JsonElement el : data) {
            if (!el.isJsonObject()) continue;
            JsonObject item = el.getAsJsonObject();
            LxBrowse.PlaylistCard card = parseSheetCard(item, platform);
            if (card == null) continue;
            out.page.cards.add(card);
            out.rawById.put(card.id, item.toString());
        }
        out.page.hasMore = !isEnd(obj);
        out.page.total = out.page.hasMore ? -1 : out.page.cards.size();
        return out;
    }

    private static LxBrowse.PlaylistCard parseSheetCard(JsonObject item, String platform) {
        String id = optString(item, "id");
        String name = firstNonEmpty(item, "title", "name");
        if (id.isEmpty() && name.isEmpty()) return null;
        LxBrowse.PlaylistCard card = new LxBrowse.PlaylistCard();
        card.platform = platform == null ? "" : platform;
        card.id = id;
        card.name = name;
        card.img = firstNonEmpty(item, "artwork", "coverImg", "cover", "pic");
        card.author = optString(item, "artist");
        card.desc = optString(item, "description");
        card.total = parseInt(item, "worksNum", -1);
        card.playCount = formatCount(item.get("playCount"));
        return card;
    }

    /** {sheetItem, musicList} → 歌单详情（头部缺失时只带歌曲，页头由调用方用卡面信息兜底）。 */
    public static LxBrowse.Detail parseSheetInfo(String json, String sourceId, String sourceName, String platform) {
        JsonObject obj = asObject(json);
        LxBrowse.Detail detail = new LxBrowse.Detail();
        if (obj == null) return detail;
        JsonObject head = objectOf(obj, "sheetItem");
        if (head == null) head = objectOf(obj, "sheet");
        fillDetailHead(detail, head);
        fillDetailSongs(detail, obj, sourceId, sourceName, platform);
        return detail;
    }

    /** {albumItem|album, musicList} → 专辑详情（同 Detail 形状，author 位放歌手名）。 */
    public static LxBrowse.Detail parseAlbumInfo(String json, String sourceId, String sourceName, String platform) {
        JsonObject obj = asObject(json);
        LxBrowse.Detail detail = new LxBrowse.Detail();
        if (obj == null) return detail;
        JsonObject head = objectOf(obj, "albumItem");
        if (head == null) head = objectOf(obj, "album");
        fillDetailHead(detail, head);
        fillDetailSongs(detail, obj, sourceId, sourceName, platform);
        return detail;
    }

    private static void fillDetailHead(LxBrowse.Detail detail, JsonObject head) {
        if (head == null) return;
        detail.name = firstNonEmpty(head, "title", "name");
        detail.img = firstNonEmpty(head, "artwork", "coverImg", "cover", "pic");
        detail.author = optString(head, "artist");
        detail.desc = optString(head, "description");
        detail.playCount = formatCount(head.get("playCount"));
        int total = parseInt(head, "worksNum", -1);
        if (total >= 0) detail.total = total;
    }

    private static void fillDetailSongs(LxBrowse.Detail detail, JsonObject obj, String sourceId, String sourceName, String platform) {
        JsonArray list = arrayOf(obj, "musicList");
        if (list == null) list = arrayOf(obj, "data");
        if (list != null) {
            detail.songs.addAll(MusicFreeItemParser.parseSongItems(list, sourceId, sourceName, platform));
        }
        detail.hasMore = !isEnd(obj);
        if (!detail.hasMore && detail.total < 0) detail.total = detail.songs.size();
        if (detail.hasMore && detail.total >= 0 && detail.songs.size() >= detail.total && detail.total > 0) {
            detail.hasMore = false;
        }
    }

    /** {isEnd, data:[歌手条目]} → 歌手页（search artist）。 */
    public static ArtistPage parseArtists(String json, String platform) {
        ArtistPage out = new ArtistPage();
        JsonObject obj = asObject(json);
        if (obj == null) return out;
        JsonArray data = arrayOf(obj, "data");
        if (data == null) return out;
        for (JsonElement el : data) {
            if (!el.isJsonObject()) continue;
            JsonObject item = el.getAsJsonObject();
            LxSinger singer = parseSinger(item, platform);
            if (singer != null) out.artists.add(new ArtistEntry(singer, item.toString()));
        }
        out.hasMore = !isEnd(obj);
        return out;
    }

    /** getArtistInfo 的裸条目 → 歌手（补头像/计数用）。 */
    public static LxSinger parseArtistInfo(String json, String platform) {
        JsonObject obj = asObject(json);
        if (obj == null) return null;
        return parseSinger(obj, platform);
    }

    private static LxSinger parseSinger(JsonObject item, String platform) {
        String id = optString(item, "id");
        String name = firstNonEmpty(item, "name", "title");
        if (id.isEmpty() && name.isEmpty()) return null;
        LxSinger singer = new LxSinger();
        singer.platform = platform == null ? "" : platform;
        singer.id = id;
        singer.name = name;
        singer.pic = firstNonEmpty(item, "avatar", "artwork", "pic", "coverImg");
        singer.songCount = parseInt(item, "worksNum", -1);
        if (singer.songCount < 0) singer.songCount = parseInt(item, "songCount", -1);
        singer.albumCount = parseInt(item, "albumCount", -1);
        return singer;
    }

    /** {isEnd, data:[专辑条目]} → 专辑页（search album）。 */
    public static AlbumPage parseAlbums(String json, String platform) {
        AlbumPage out = new AlbumPage();
        JsonObject obj = asObject(json);
        if (obj == null) return out;
        JsonArray data = arrayOf(obj, "data");
        if (data == null) return out;
        for (JsonElement el : data) {
            if (!el.isJsonObject()) continue;
            JsonObject item = el.getAsJsonObject();
            AlbumEntry entry = parseAlbumEntry(item, platform);
            if (entry != null) out.albums.add(entry);
        }
        out.hasMore = !isEnd(obj);
        return out;
    }

    /** getArtistWorks(type=album) 与 search album 同形。 */
    public static AlbumPage parseArtistAlbums(String json, String platform) {
        return parseAlbums(json, platform);
    }

    /** getArtistWorks(type=music) → 歌曲页（与歌手歌曲共用 LxSinger.SongPage）。 */
    public static LxSinger.SongPage parseArtistSongs(String json, String sourceId, String sourceName, String platform) {
        LxSinger.SongPage page = new LxSinger.SongPage();
        JsonObject obj = asObject(json);
        if (obj == null) return page;
        JsonArray data = arrayOf(obj, "data");
        if (data == null) data = arrayOf(obj, "musicList");
        if (data != null) page.songs.addAll(MusicFreeItemParser.parseSongItems(data, sourceId, sourceName, platform));
        page.hasMore = !isEnd(obj);
        page.total = page.hasMore ? -1 : page.songs.size();
        return page;
    }

    private static AlbumEntry parseAlbumEntry(JsonObject item, String platform) {
        String id = optString(item, "id");
        String name = firstNonEmpty(item, "title", "name");
        if (id.isEmpty() && name.isEmpty()) return null;
        LxSinger.Album album = new LxSinger.Album();
        album.platform = platform == null ? "" : platform;
        album.id = id;
        album.name = name;
        album.pic = firstNonEmpty(item, "artwork", "coverImg", "cover", "pic");
        album.singerName = optString(item, "artist");
        album.songCount = parseInt(item, "worksNum", -1);
        return new AlbumEntry(album, item.toString());
    }

    /** 榜单卡 → 统一卡面（PlaylistCard 形状；原始 JSON 由页面侧 Map 按 id 查回 MusicTopList）。 */
    public static LxBrowse.PlaylistCard toBoardCard(MusicTopList top, String platform) {
        LxBrowse.PlaylistCard card = new LxBrowse.PlaylistCard();
        card.platform = platform == null ? "" : platform;
        card.id = top.getId();
        card.name = top.getTitle();
        card.img = top.getCover();
        card.author = top.getGroupTitle();
        card.desc = top.getDescription();
        return card;
    }

    // ---------- 小工具（与 MusicFreeItemParser 同口径） ----------

    private static JsonElement parse(String json) {
        if (json == null || json.trim().isEmpty() || "false".equals(json.trim()) || "null".equals(json.trim())) return null;
        try {
            return JsonParser.parseString(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonObject asObject(String json) {
        JsonElement el = parse(json);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private static JsonObject objectOf(JsonObject obj, String key) {
        return obj != null && obj.has(key) && obj.get(key).isJsonObject() ? obj.getAsJsonObject(key) : null;
    }

    private static JsonArray arrayOf(JsonObject obj, String key) {
        return obj != null && obj.has(key) && obj.get(key).isJsonArray() ? obj.getAsJsonArray(key) : null;
    }

    private static boolean isEnd(JsonObject obj) {
        return obj.has("isEnd") && obj.get("isEnd").isJsonPrimitive() && obj.get("isEnd").getAsBoolean();
    }

    private static String optString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return "";
        try {
            return obj.get(key).getAsString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String firstNonEmpty(JsonObject obj, String... keys) {
        for (String key : keys) {
            String value = optString(obj, key);
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static int parseInt(JsonObject obj, String key, int fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return fallback;
        try {
            return (int) obj.get(key).getAsDouble();
        } catch (Exception e) {
            return fallback;
        }
    }

    /** 播放量：数字 → 万/亿口径（LxBrowse.formatPlayCount）；已是文本则原样。 */
    private static String formatCount(JsonElement el) {
        if (el == null || el.isJsonNull()) return "";
        try {
            if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
                return LxBrowse.formatPlayCount(el.getAsLong());
            }
            String text = el.getAsString().trim();
            if (text.isEmpty()) return "";
            try {
                return LxBrowse.formatPlayCount(Long.parseLong(text));
            } catch (NumberFormatException e) {
                return text;
            }
        } catch (Exception e) {
            return "";
        }
    }
}
