package com.fongmi.android.tv.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 网易歌手线（升级版66 第 5 条）：与歌曲搜索同走 eapi（接口/签名 2026-11-06 沙箱活测通过）。
 * 歌手搜索 = cloudsearch 的 type=100 档（result.artists + artistCount）；
 * 歌手歌曲 = /api/v1/artist/songs（条目是 artists/album/duration/hMusic 系的另一套字段，单独解析，
 * 音质判定仍按 privilege 的 maxbr/maxBrLevel 穿越口径，与歌曲搜索一致）；
 * 歌手专辑 = /api/artist/albums/{id}（hotAlbums + more 续页标志，总数取歌手对象上的 albumSize）；
 * 专辑歌曲 = /api/v1/album/{id}（条目与搜索 simpleSongData 完全同构，直接复用 LxWySearch.parseItem，整专辑一次返回不分页）。
 */
public class LxWySinger {

    public static final String PLATFORM = "wy";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private LxWySinger() {
    }

    // ---------------- 歌手搜索 ----------------

    public static String buildSingerSearchParamJson(String keyword, int page, int limit) {
        JsonObject param = new JsonObject();
        param.addProperty("s", keyword);
        param.addProperty("type", 100);
        param.addProperty("offset", limit * (page - 1));
        param.addProperty("limit", limit);
        param.addProperty("total", page == 1);
        return GSON.toJson(param);
    }

    public static LxSearch.Req buildSingerSearchRequest(String keyword, int page, int limit) throws Exception {
        return eapiRequest(LxSearchConstants.WY_CLOUDSEARCH_PATH, buildSingerSearchParamJson(keyword, page, limit));
    }

    public static LxSinger.SingerPage parseSingerSearch(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("result") || !root.get("result").isJsonObject()) throw new Exception("wy singer search result");
        JsonObject result = root.getAsJsonObject("result");
        LxSinger.SingerPage page = new LxSinger.SingerPage();
        page.total = result.has("artistCount") ? result.get("artistCount").getAsInt() : -1;
        JsonArray artists = result.has("artists") && result.get("artists").isJsonArray() ? result.getAsJsonArray("artists") : new JsonArray();
        for (JsonElement element : artists) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = item.has("id") ? item.get("id").getAsString() : "";
            String name = text(item, "name");
            if (id.isEmpty() || name.isEmpty()) continue;
            page.singers.add(new LxSinger(PLATFORM, id, name, text(item, "picUrl"),
                    item.has("musicSize") ? item.get("musicSize").getAsInt() : -1,
                    item.has("albumSize") ? item.get("albumSize").getAsInt() : -1));
        }
        // hasMore 由门面按页号×页大小与 total 对账后定夺（解析层只管本页数据）。
        page.hasMore = !page.singers.isEmpty();
        return page;
    }

    // ---------------- 歌手歌曲 ----------------

    public static String buildSingerSongsParamJson(String singerId, int page, int limit) {
        JsonObject param = new JsonObject();
        param.addProperty("id", Long.parseLong(singerId));
        param.addProperty("order", "hot");
        param.addProperty("offset", limit * (page - 1));
        param.addProperty("limit", limit);
        param.addProperty("total", page == 1);
        return GSON.toJson(param);
    }

    public static LxSearch.Req buildSingerSongsRequest(String singerId, int page, int limit) throws Exception {
        return eapiRequest(LxSearchConstants.WY_ARTIST_SONGS_PATH, buildSingerSongsParamJson(singerId, page, limit));
    }

    public static LxSinger.SongPage parseSingerSongs(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        LxSinger.SongPage page = new LxSinger.SongPage();
        page.total = root.has("total") ? root.get("total").getAsInt() : -1;
        JsonArray songs = root.has("songs") && root.get("songs").isJsonArray() ? root.getAsJsonArray("songs") : new JsonArray();
        for (JsonElement element : songs) {
            if (!element.isJsonObject()) continue;
            MusicSong song = parseArtistSong(element.getAsJsonObject(), seatSourceId);
            if (song != null) page.songs.add(song);
        }
        page.hasMore = root.has("more") && root.get("more").getAsBoolean();
        return page;
    }

    /** 歌手歌曲条目（artists/album/duration + hMusic 系档位字段）→ 与搜索同契约的 MusicSong。 */
    static MusicSong parseArtistSong(JsonObject item, String seatSourceId) {
        String songmid = item.has("id") ? item.get("id").getAsString() : "";
        String name = text(item, "name");
        if (songmid.isEmpty() || name.isEmpty()) return null;
        JsonObject privilege = item.has("privilege") && item.get("privilege").isJsonObject() ? item.getAsJsonObject("privilege") : new JsonObject();
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        if ("hires".equals(text(privilege, "maxBrLevel"))) {
            types.add("flac24bit");
            sizes.add(musicSize(item, "hrMusic"));
        }
        long maxbr = longOf(privilege, "maxbr");
        if (maxbr == 999000) {
            types.add("flac");
            sizes.add(musicSize(item, "sqMusic"));
            types.add("320k");
            sizes.add(musicSize(item, "hMusic"));
            types.add("128k");
            sizes.add(musicSize(item, "lMusic"));
        } else if (maxbr == 320000) {
            types.add("320k");
            sizes.add(musicSize(item, "hMusic"));
            types.add("128k");
            sizes.add(musicSize(item, "lMusic"));
        } else if (maxbr == 192000 || maxbr == 128000) {
            types.add("128k");
            sizes.add(musicSize(item, "lMusic"));
        }
        List<String> orderedTypes = new ArrayList<>();
        List<String> orderedSizes = new ArrayList<>();
        for (int i = types.size() - 1; i >= 0; i--) {
            orderedTypes.add(types.get(i));
            orderedSizes.add(sizes.get(i));
        }
        List<String> singerNames = new ArrayList<>();
        if (item.has("artists") && item.get("artists").isJsonArray()) {
            for (JsonElement singer : item.getAsJsonArray("artists")) {
                if (singer.isJsonObject()) singerNames.add(text(singer.getAsJsonObject(), "name"));
            }
        }
        String singer = LxSearchText.joinSingers(singerNames);
        String albumName = "";
        String albumId = "";
        String pic = "";
        if (item.has("album") && item.get("album").isJsonObject()) {
            JsonObject al = item.getAsJsonObject("album");
            albumName = text(al, "name");
            albumId = al.has("id") ? al.get("id").getAsString() : "";
            pic = text(al, "picUrl");
        }
        long durationMs = longOf(item, "duration");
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

    // ---------------- 歌手专辑 ----------------

    public static String buildSingerAlbumsParamJson(int page, int limit) {
        JsonObject param = new JsonObject();
        param.addProperty("offset", limit * (page - 1));
        param.addProperty("limit", limit);
        param.addProperty("total", page == 1);
        return GSON.toJson(param);
    }

    public static LxSearch.Req buildSingerAlbumsRequest(String singerId, int page, int limit) throws Exception {
        return eapiRequest(LxSearchConstants.WY_ARTIST_ALBUMS_PREFIX + singerId, buildSingerAlbumsParamJson(page, limit));
    }

    public static LxSinger.AlbumPage parseSingerAlbums(String body, LxSinger singer) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        LxSinger.AlbumPage page = new LxSinger.AlbumPage();
        page.total = singer == null ? -1 : singer.albumCount;
        JsonArray albums = root.has("hotAlbums") && root.get("hotAlbums").isJsonArray() ? root.getAsJsonArray("hotAlbums") : new JsonArray();
        for (JsonElement element : albums) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = item.has("id") ? item.get("id").getAsString() : "";
            String name = text(item, "name");
            if (id.isEmpty() || name.isEmpty()) continue;
            page.albums.add(new LxSinger.Album(PLATFORM, id, name, text(item, "picUrl"),
                    singer == null ? "" : singer.id, singer == null ? "" : singer.name,
                    item.has("size") ? item.get("size").getAsInt() : -1));
        }
        page.hasMore = root.has("more") && root.get("more").getAsBoolean();
        return page;
    }

    // ---------------- 专辑歌曲 ----------------

    public static LxSearch.Req buildAlbumSongsRequest(String albumId) throws Exception {
        return eapiRequest(LxSearchConstants.WY_ALBUM_PREFIX + albumId, "{}");
    }

    public static LxSinger.SongPage parseAlbumSongs(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        LxSinger.SongPage page = new LxSinger.SongPage();
        JsonArray songs = root.has("songs") && root.get("songs").isJsonArray() ? root.getAsJsonArray("songs") : new JsonArray();
        for (JsonElement element : songs) {
            if (!element.isJsonObject()) continue;
            page.songs.add(LxWySearch.parseItem(element.getAsJsonObject(), seatSourceId));
        }
        page.total = page.songs.size();
        page.hasMore = false;
        return page;
    }

    // ---------------- 共用 ----------------

    private static LxSearch.Req eapiRequest(String path, String paramJson) throws Exception {
        String params = LxWySearch.eapiParams(path, paramJson);
        LxSearch.Req req = LxSearch.Req.post(LxSearchConstants.WY_EAPI_URL, "params=" + params, "application/x-www-form-urlencoded");
        req.headers.put("User-Agent", LxSearchConstants.WY_UA);
        req.headers.put("origin", LxSearchConstants.WY_ORIGIN);
        return req;
    }

    private static String musicSize(JsonObject item, String key) {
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
