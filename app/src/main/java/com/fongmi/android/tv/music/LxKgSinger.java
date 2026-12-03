package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 酷狗歌手线（升级版66 第 5 条）：mobilecdn/mobiles 的 singer 路，无签名（2026-11-06 沙箱活测通过，
 * 与洛雪 kg/singer.js 同源口径）。
 * 歌手搜索 = /api/v3/search/singer——只给名字与 singerid、且不分页（page 参数被服务端忽略，恒返前 10），
 * 头像与歌曲/专辑计数在点进歌手页后由 /api/v5/singer/info 补齐；
 * 歌手歌曲/歌手专辑/专辑歌曲 = v3 的 singer/song、singer/album、album/song，三者条目同一种
 * 小写字段格式（audio_id + 每档独立 hash：hash/320hash/sqhash/hash_high），与歌曲搜索的
 * 大写字段格式不同，单独解析，但产出的 extras 契约（songmid/hash/每档 hash）与歌曲搜索一致。
 * 命门：条目缺 audio_id 或缺 128k 的 hash 就换不出链，直接丢弃。
 */
public class LxKgSinger {

    public static final String PLATFORM = "kg";

    private LxKgSinger() {
    }

    // ---------------- 歌手搜索 ----------------

    public static LxSearch.Req buildSingerSearchRequest(String keyword) {
        String url = LxSearchConstants.KG_SINGER_SEARCH_URL
                + "?keyword=" + LxSearch.urlEncode(keyword) + "&page=1&pagesize=30";
        return LxSearch.Req.get(url);
    }

    public static LxSinger.SingerPage parseSingerSearch(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("errcode") || root.get("errcode").getAsInt() != 0) throw new Exception("kg singer search errcode");
        LxSinger.SingerPage page = new LxSinger.SingerPage();
        JsonArray list = root.has("data") && root.get("data").isJsonArray() ? root.getAsJsonArray("data") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = text(item, "singerid");
            String name = text(item, "singername");
            if (id.isEmpty() || name.isEmpty() || "0".equals(id)) continue;
            page.singers.add(new LxSinger(PLATFORM, id, name, "", -1, -1));
        }
        // 服务端不分页：这一页就是全部。
        page.total = page.singers.size();
        page.hasMore = false;
        return page;
    }

    // ---------------- 歌手信息（歌手页点头像/计数） ----------------

    public static LxSearch.Req buildSingerInfoRequest(String singerId) {
        return LxSearch.Req.get(LxSearchConstants.KG_SINGER_INFO_URL + "?singerid=" + LxSearch.urlEncode(singerId));
    }

    public static LxSinger parseSingerInfo(String body, String singerId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        String name = text(data, "singername");
        if (name.isEmpty()) throw new Exception("kg singer info empty");
        String img = text(data, "imgurl");
        if (!img.isEmpty()) img = img.replace("{size}", "480");
        return new LxSinger(PLATFORM, singerId, name, img,
                data.has("songcount") ? data.get("songcount").getAsInt() : -1,
                data.has("albumcount") ? data.get("albumcount").getAsInt() : -1);
    }

    // ---------------- 歌手歌曲 / 专辑歌曲（同格式） ----------------

    public static LxSearch.Req buildSingerSongsRequest(String singerId, int page, int limit) {
        String url = LxSearchConstants.KG_SINGER_SONG_URL
                + "?singerid=" + LxSearch.urlEncode(singerId) + "&page=" + page + "&pagesize=" + limit;
        return LxSearch.Req.get(url);
    }

    public static LxSearch.Req buildAlbumSongsRequest(String albumId, int page, int limit) {
        String url = LxSearchConstants.KG_ALBUM_SONG_URL
                + "?version=9108&albumid=" + LxSearch.urlEncode(albumId) + "&plat=0&pagesize=" + limit
                + "&area_code=0&page=" + page + "&with_res_tag=0";
        return LxSearch.Req.get(url);
    }

    public static LxSinger.SongPage parseSongList(String body, String seatSourceId, String singerNameFallback) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxSinger.SongPage page = new LxSinger.SongPage();
        page.total = data.has("total") ? data.get("total").getAsInt() : -1;
        JsonArray list = data.has("info") && data.get("info").isJsonArray() ? data.getAsJsonArray("info") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = parseV3Item(element.getAsJsonObject(), seatSourceId, singerNameFallback);
            if (song != null) page.songs.add(song);
        }
        page.hasMore = page.total >= 0 ? !page.songs.isEmpty() && page.songs.size() < page.total : !page.songs.isEmpty();
        return page;
    }

    /** v3 条目（小写字段）→ 与歌曲搜索同契约的 MusicSong；每档 hash 各带各的，缺主 hash 丢弃。 */
    static MusicSong parseV3Item(JsonObject item, String seatSourceId, String singerNameFallback) {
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

        // filename 是「歌手 - 歌名」连写；拆不开时歌名用全串、歌手用页面上下文兜底。
        String filename = LxSearchText.decodeName(text(item, "filename"));
        String singer = singerNameFallback == null ? "" : singerNameFallback;
        String name = filename;
        int split = filename.indexOf(" - ");
        if (split > 0) {
            singer = filename.substring(0, split).trim();
            name = filename.substring(split + 3).trim();
        }
        if (name.isEmpty()) return null;
        String albumName = LxSearchText.decodeName(text(item, "album_name"));
        String albumId = text(item, "album_id");
        long durationSec = longOf(item, "duration");
        String artwork = "";
        if (item.has("trans_param") && item.get("trans_param").isJsonObject()) {
            String cover = text(item.getAsJsonObject("trans_param"), "union_cover");
            if (!cover.isEmpty()) artwork = cover.replace("{size}", "400");
        }

        JsonObject extras = new JsonObject();
        extras.addProperty("source", PLATFORM);
        extras.addProperty("songmid", audioId);
        extras.addProperty("hash", hash);
        extras.addProperty("albumId", albumId);
        extras.addProperty("albumName", albumName);
        extras.addProperty("name", name);
        extras.addProperty("singer", singer);
        LxSearchText.putTypes(extras, types, sizes, hashes);

        MusicSong song = new MusicSong(audioId, name, singer, albumName, artwork, durationSec * 1000L, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(types));
        song.setExtras(extras);
        return song;
    }

    // ---------------- 歌手专辑 ----------------

    public static LxSearch.Req buildSingerAlbumsRequest(String singerId, int page, int limit) {
        String url = LxSearchConstants.KG_SINGER_ALBUM_URL
                + "?singerid=" + LxSearch.urlEncode(singerId) + "&page=" + page + "&pagesize=" + limit;
        return LxSearch.Req.get(url);
    }

    public static LxSinger.AlbumPage parseSingerAlbums(String body, LxSinger singer) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxSinger.AlbumPage page = new LxSinger.AlbumPage();
        page.total = data.has("total") ? data.get("total").getAsInt() : -1;
        JsonArray list = data.has("info") && data.get("info").isJsonArray() ? data.getAsJsonArray("info") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = text(item, "albumid");
            String name = LxSearchText.decodeName(text(item, "albumname"));
            if (id.isEmpty() || name.isEmpty()) continue;
            String img = text(item, "imgurl");
            if (!img.isEmpty()) img = img.replace("{size}", "400");
            page.albums.add(new LxSinger.Album(PLATFORM, id, name, img,
                    singer == null ? "" : singer.id,
                    singer == null ? text(item, "singername") : singer.name,
                    item.has("songcount") ? item.get("songcount").getAsInt() : -1));
        }
        page.hasMore = page.total >= 0 ? !page.albums.isEmpty() && page.albums.size() < page.total : !page.albums.isEmpty();
        return page;
    }

    private static void addType(List<String> types, List<String> sizes, List<String> hashes, String type, long size, String hash) {
        if (size == 0 || hash == null || hash.isEmpty()) return;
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
