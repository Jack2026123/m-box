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
 * 咪咕歌手线（升级版66 第 5 条）：与歌曲搜索同走 jadeite searchAll（同签名，2026-11-06 沙箱活测通过）。
 * 歌手搜索 = searchSwitch 切 singer 档（singerResultData：id/name/albumCount/songCount/singerPicUrl）；
 * 歌手专辑 = searchSwitch 切 album 档按歌手名查、按 singer 字段与歌手名精确过滤（albumResultData）；
 * 歌手歌曲 = 歌曲搜索按歌手名查、按条目 singerList 里含目标歌手 id 精确过滤——条目解析与
 * LxMgSearch 逐项同口径（audioFormats 档位、copyrightId 命门、缺 songId/copyrightId 丢弃），
 * 只是多了歌手过滤这一步，不拿相关歌曲冒充；
 * 专辑歌曲 = MIGUM2.0 queryAlbumSong（data.songList：newRateFormats 档位、length 时长文本），
 * 个别新专辑在专辑搜索里只有长资源 id、queryAlbumSong 查不到歌（实测《最伟大的作品》等），
 * 这类专辑由门面改走「歌曲搜索按专辑名过滤」的兜底路（parseAlbumSongsBySearch）。
 */
public class LxMgSinger {

    public static final String PLATFORM = "mg";

    private LxMgSinger() {
    }

    // ---------------- 歌手搜索 ----------------

    public static LxSearch.Req buildSingerSearchRequest(String keyword, int page, int limit) throws Exception {
        return buildSearchRequest(keyword, page, limit, LxSearchConstants.MG_SEARCH_SWITCH_SINGER_ENCODED);
    }

    public static LxSinger.SingerPage parseSingerSearch(String body) throws Exception {
        JsonObject root = checkCode(body);
        JsonObject data = root.has("singerResultData") && root.get("singerResultData").isJsonObject()
                ? root.getAsJsonObject("singerResultData") : new JsonObject();
        LxSinger.SingerPage page = new LxSinger.SingerPage();
        page.total = parseCount(data, "totalCount");
        JsonArray list = data.has("result") && data.get("result").isJsonArray() ? data.getAsJsonArray("result") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = text(item, "id");
            String name = text(item, "name");
            if (id.isEmpty() || name.isEmpty()) continue;
            page.singers.add(new LxSinger(PLATFORM, id, name, singerPic(item),
                    item.has("songCount") ? item.get("songCount").getAsInt() : -1,
                    item.has("albumCount") ? item.get("albumCount").getAsInt() : -1));
        }
        page.hasMore = !page.singers.isEmpty();
        return page;
    }

    /** 头像取 singerPicUrl 里 imgSizeType=02 的那张（01 太小、03 与 02 同源），没有就用第一张。 */
    private static String singerPic(JsonObject item) {
        if (!item.has("singerPicUrl") || !item.get("singerPicUrl").isJsonArray()) return "";
        String first = "";
        for (JsonElement element : item.getAsJsonArray("singerPicUrl")) {
            if (!element.isJsonObject()) continue;
            JsonObject pic = element.getAsJsonObject();
            String img = text(pic, "img");
            if (img.isEmpty()) continue;
            if (first.isEmpty()) first = img;
            if ("02".equals(text(pic, "imgSizeType"))) return img;
        }
        return first;
    }

    // ---------------- 歌手专辑 ----------------

    public static LxSearch.Req buildSingerAlbumsRequest(String singerName, int page, int limit) throws Exception {
        return buildSearchRequest(singerName, page, limit, LxSearchConstants.MG_SEARCH_SWITCH_ALBUM_ENCODED);
    }

    public static LxSinger.AlbumPage parseSingerAlbums(String body, LxSinger singer) throws Exception {
        JsonObject root = checkCode(body);
        JsonObject data = root.has("albumResultData") && root.get("albumResultData").isJsonObject()
                ? root.getAsJsonObject("albumResultData") : new JsonObject();
        LxSinger.AlbumPage page = new LxSinger.AlbumPage();
        page.total = parseCount(data, "totalCount");
        JsonArray list = data.has("result") && data.get("result").isJsonArray() ? data.getAsJsonArray("result") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (singer != null && !singer.name.equals(text(item, "singer"))) continue;
            String id = text(item, "id");
            String name = text(item, "name");
            if (id.isEmpty() || name.isEmpty()) continue;
            page.albums.add(new LxSinger.Album(PLATFORM, id, name, firstImg(item),
                    singer == null ? "" : singer.id, singer == null ? "" : singer.name, -1));
        }
        page.hasMore = page.total >= 0 ? !list.isEmpty() && page.albums.size() < page.total : !list.isEmpty();
        return page;
    }

    private static String firstImg(JsonObject item) {
        if (!item.has("imgItems") || !item.get("imgItems").isJsonArray()) return "";
        for (JsonElement element : item.getAsJsonArray("imgItems")) {
            if (element.isJsonObject()) {
                String img = text(element.getAsJsonObject(), "img");
                if (!img.isEmpty()) return img;
            }
        }
        return "";
    }

    // ---------------- 歌手歌曲（歌曲搜索 + 歌手 id 过滤） ----------------

    public static LxSinger.SongPage parseSingerSongs(String body, String singerId, String seatSourceId) throws Exception {
        JsonObject root = checkCode(body);
        JsonObject data = root.has("songResultData") && root.get("songResultData").isJsonObject()
                ? root.getAsJsonObject("songResultData") : new JsonObject();
        LxSinger.SongPage page = new LxSinger.SongPage();
        page.total = parseCount(data, "totalCount");
        JsonArray resultList = data.has("resultList") && data.get("resultList").isJsonArray()
                ? data.getAsJsonArray("resultList") : new JsonArray();
        Set<String> seen = new HashSet<>();
        for (JsonElement group : resultList) {
            if (!group.isJsonArray()) continue;
            for (JsonElement element : group.getAsJsonArray()) {
                if (!element.isJsonObject()) continue;
                JsonObject item = element.getAsJsonObject();
                if (!hasSinger(item, singerId)) continue;
                MusicSong song = parseSearchItem(item, seatSourceId, seen);
                if (song != null) page.songs.add(song);
            }
        }
        page.hasMore = page.total >= 0 ? rawCount(resultList) > 0 && page.songs.size() < page.total : !page.songs.isEmpty();
        return page;
    }

    private static int rawCount(JsonArray resultList) {
        int count = 0;
        for (JsonElement group : resultList) {
            if (group.isJsonArray()) count += group.getAsJsonArray().size();
        }
        return count;
    }

    private static boolean hasSinger(JsonObject item, String singerId) {
        if (singerId == null || singerId.isEmpty()) return false;
        if (!item.has("singerList") || !item.get("singerList").isJsonArray()) return false;
        for (JsonElement element : item.getAsJsonArray("singerList")) {
            if (element.isJsonObject() && singerId.equals(text(element.getAsJsonObject(), "id"))) return true;
        }
        return false;
    }

    /** 专辑歌曲兜底路的条目过滤：条目专辑名与目标专辑名（去括号后缀后）一致。 */
    public static LxSinger.SongPage parseAlbumSongsBySearch(String body, LxSinger.Album album, String seatSourceId) throws Exception {
        JsonObject root = checkCode(body);
        JsonObject data = root.has("songResultData") && root.get("songResultData").isJsonObject()
                ? root.getAsJsonObject("songResultData") : new JsonObject();
        LxSinger.SongPage page = new LxSinger.SongPage();
        page.total = parseCount(data, "totalCount");
        String wanted = normalizeAlbumName(album == null ? "" : album.name);
        JsonArray resultList = data.has("resultList") && data.get("resultList").isJsonArray()
                ? data.getAsJsonArray("resultList") : new JsonArray();
        Set<String> seen = new HashSet<>();
        for (JsonElement group : resultList) {
            if (!group.isJsonArray()) continue;
            for (JsonElement element : group.getAsJsonArray()) {
                if (!element.isJsonObject()) continue;
                JsonObject item = element.getAsJsonObject();
                if (!wanted.equals(normalizeAlbumName(text(item, "album")))) continue;
                if (album != null && !album.singerId.isEmpty() && !hasSinger(item, album.singerId)) continue;
                MusicSong song = parseSearchItem(item, seatSourceId, seen);
                if (song != null) page.songs.add(song);
            }
        }
        page.hasMore = page.total >= 0 ? rawCount(resultList) > 0 && page.songs.size() < page.total : !page.songs.isEmpty();
        return page;
    }

    /** 专辑名归一：截掉「（…）/(…)」后缀（专辑搜索给的名字带宣传后缀，歌曲条目里是干净名）。 */
    static String normalizeAlbumName(String name) {
        if (name == null) return "";
        String value = name.trim();
        int cut = value.length();
        int full = value.indexOf('（');
        if (full >= 0) cut = Math.min(cut, full);
        int half = value.indexOf('(');
        if (half >= 0) cut = Math.min(cut, half);
        return value.substring(0, cut).trim();
    }

    /** 歌曲搜索条目 → MusicSong：与 LxMgSearch.parseItem 逐项同口径（档位表/copyrightId 命门/去重）。 */
    static MusicSong parseSearchItem(JsonObject data, String seatSourceId, Set<String> seen) {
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
        if (!img.isEmpty() && !img.startsWith("http")) img = "http://d.musicapp.migu.cn" + img;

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

    // ---------------- 专辑歌曲（queryAlbumSong） ----------------

    public static LxSearch.Req buildAlbumSongsRequest(String albumId, int page) {
        String url = LxSearchConstants.MG_ALBUM_SONG_URL
                + "?albumId=" + LxSearch.urlEncode(albumId) + "&pageNo=" + page;
        return LxSearch.Req.get(url);
    }

    public static LxSinger.SongPage parseAlbumSongs(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || !"000000".equals(root.get("code").getAsString())) throw new Exception("mg album songs code");
        JsonObject data = root.has("data") && root.get("data").isJsonObject() ? root.getAsJsonObject("data") : new JsonObject();
        LxSinger.SongPage page = new LxSinger.SongPage();
        page.total = data.has("totalCount") ? data.get("totalCount").getAsInt() : -1;
        JsonArray list = data.has("songList") && data.get("songList").isJsonArray() ? data.getAsJsonArray("songList") : new JsonArray();
        Set<String> seen = new HashSet<>();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = parseAlbumItem(element.getAsJsonObject(), seatSourceId, seen);
            if (song != null) page.songs.add(song);
        }
        page.hasMore = page.total >= 0 ? !page.songs.isEmpty() && page.songs.size() < page.total : !page.songs.isEmpty();
        return page;
    }

    /** queryAlbumSong 条目：songId/copyrightId 命门、newRateFormats 档位（ZQ 与 ZQ24 都按 flac24bit，照洛雪 mg filter 口径）、length 是 HH:MM:SS 文本。 */
    static MusicSong parseAlbumItem(JsonObject data, String seatSourceId, Set<String> seen) {
        String songId = text(data, "songId");
        String copyrightId = text(data, "copyrightId");
        if (songId.isEmpty() || copyrightId.isEmpty() || !seen.add(copyrightId)) return null;
        List<String> types = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        if (data.has("newRateFormats") && data.get("newRateFormats").isJsonArray()) {
            for (JsonElement format : data.getAsJsonArray("newRateFormats")) {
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
                    case "ZQ":
                    case "ZQ24":
                        type = "flac24bit";
                        break;
                    default:
                        continue;
                }
                if (types.contains(type)) continue;
                long size = longOf(fmt, "size");
                if (size == 0) size = longOf(fmt, "androidSize");
                types.add(type);
                sizes.add(LxSearchText.sizeFormat(size));
            }
        }
        List<String> singerNames = new ArrayList<>();
        if (data.has("artists") && data.get("artists").isJsonArray()) {
            for (JsonElement singer : data.getAsJsonArray("artists")) {
                if (singer.isJsonObject()) singerNames.add(text(singer.getAsJsonObject(), "name"));
            }
        }
        String singer = singerNames.isEmpty() ? text(data, "singer") : LxSearchText.joinSingers(singerNames);
        String name = text(data, "songName");
        if (name.isEmpty()) return null;
        String albumName = text(data, "album");
        String albumId = text(data, "albumId");
        long durationMs = parseLengthMs(text(data, "length"));
        String img = "";
        if (data.has("albumImgs") && data.get("albumImgs").isJsonArray() && data.getAsJsonArray("albumImgs").size() > 0) {
            JsonElement first = data.getAsJsonArray("albumImgs").get(0);
            if (first.isJsonObject()) img = text(first.getAsJsonObject(), "img");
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

        MusicSong song = new MusicSong(songId, name, singer, albumName, img, durationMs, seatSourceId, "", PLATFORM);
        song.setQualities(LxSearchText.sortQualitiesDesc(types));
        song.setExtras(extras);
        return song;
    }

    /** "00:03:02"/"03:02" 时长文本 → 毫秒；认不出返回 0。 */
    static long parseLengthMs(String length) {
        if (length == null || length.isEmpty()) return 0;
        try {
            String[] parts = length.trim().split(":");
            long seconds = 0;
            for (String part : parts) seconds = seconds * 60 + Long.parseLong(part.trim());
            return seconds * 1000L;
        } catch (Exception e) {
            return 0;
        }
    }

    // ---------------- 共用 ----------------

    private static LxSearch.Req buildSearchRequest(String keyword, int page, int limit, String switchEncoded) throws Exception {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String url = LxSearchConstants.MG_SEARCH_URL
                + "?isCorrect=0&isCopyright=1&searchSwitch=" + switchEncoded
                + "&pageSize=" + limit + "&text=" + LxSearch.urlEncode(keyword)
                + "&pageNo=" + page + "&sort=0&sid=USS";
        LxSearch.Req req = LxSearch.Req.get(url);
        req.headers.put("uiVersion", LxSearchConstants.MG_UI_VERSION);
        req.headers.put("deviceId", LxSearchConstants.MG_DEVICE_ID);
        req.headers.put("timestamp", timestamp);
        req.headers.put("sign", LxMgSearch.sign(keyword, timestamp));
        req.headers.put("channel", LxSearchConstants.MG_CHANNEL);
        req.headers.put("User-Agent", LxSearchConstants.MG_UA);
        return req;
    }

    private static JsonObject checkCode(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("code") || !"000000".equals(root.get("code").getAsString())) {
            throw new Exception("mg singer code " + (root.has("info") ? root.get("info").getAsString() : ""));
        }
        return root;
    }

    private static int parseCount(JsonObject obj, String key) {
        try {
            return obj.has(key) ? Integer.parseInt(obj.get(key).getAsString()) : -1;
        } catch (Exception e) {
            return -1;
        }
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
