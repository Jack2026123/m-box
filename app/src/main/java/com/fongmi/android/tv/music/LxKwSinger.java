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
 * 酷我歌手线（升级版66 第 5 条）：与歌曲搜索同域 search.kuwo.cn（2026-11-06 沙箱活测通过）。
 * 歌手搜索 = 歌曲搜索同路换 ft=artist（真 JSON，abslist 里 ARTISTID/PICPATH/SONGNUM/ALBUMNUM）；
 * 歌手歌曲 = stype=artist2music（objStr 格式经 LxKwObjStr 转 JSON；条目 musicrid 即 songmid、
 * N_MINFO 与歌曲搜索同口径解析音质；total 是歌手歌曲真实总数）；
 * 歌手专辑 = ft=album 的专辑搜索按歌手名查、按 artistid 精确过滤（objStr 格式；该路不给总数，
 * 靠 SHOW 与请求条数对账判断还有没有下一页）；
 * 专辑歌曲 = stype=albuminfo（objStr；条目 id 即 songmid、N_MINFO 同口径；整专辑一次取回）。
 */
public class LxKwSinger {

    public static final String PLATFORM = "kw";

    private static final Pattern MINFO = Pattern.compile("level:(\\w+),bitrate:(\\d+),format:(\\w+),size:([\\w.]+)");

    private LxKwSinger() {
    }

    // ---------------- 歌手搜索 ----------------

    public static LxSearch.Req buildSingerSearchRequest(String keyword, int page, int limit) {
        String url = LxSearchConstants.KW_RS_URL
                + "?client=kt&all=" + LxSearch.urlEncode(keyword)
                + "&pn=" + (page - 1) + "&rn=" + limit
                + "&uid=" + LxSearchConstants.KW_UID
                + "&ver=" + LxSearchConstants.KW_VER
                + "&vipver=1&show_copyright_off=1&newver=1&ft=artist&cluster=0&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1&issubtitle=1";
        return LxSearch.Req.get(url);
    }

    public static LxSinger.SingerPage parseSingerSearch(String body) throws Exception {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        LxSinger.SingerPage page = new LxSinger.SingerPage();
        page.total = parseInt(text(root, "TOTAL"), -1);
        String base = text(root, "BASEPICPATH");
        if (base.isEmpty()) base = LxSearchConstants.KW_STARHEADS_BASE;
        JsonArray list = root.has("abslist") && root.get("abslist").isJsonArray() ? root.getAsJsonArray("abslist") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String id = text(item, "ARTISTID");
            String name = LxSearchText.decodeName(text(item, "ARTIST"));
            if (id.isEmpty() || name.isEmpty()) continue;
            String picPath = text(item, "PICPATH");
            String pic = picPath.isEmpty() ? "" : base + picPath;
            page.singers.add(new LxSinger(PLATFORM, id, name, pic,
                    parseInt(text(item, "SONGNUM"), -1), parseInt(text(item, "ALBUMNUM"), -1)));
        }
        page.hasMore = !page.singers.isEmpty();
        return page;
    }

    // ---------------- 歌手歌曲 ----------------

    public static LxSearch.Req buildSingerSongsRequest(String singerId, int page, int limit) {
        String url = LxSearchConstants.KW_RS_URL
                + "?pn=" + (page - 1) + "&rn=" + limit
                + "&stype=artist2music&artistid=" + LxSearch.urlEncode(singerId) + "&encoding=utf8";
        return LxSearch.Req.get(url);
    }

    public static LxSinger.SongPage parseSingerSongs(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(LxKwObjStr.toJson(body)).getAsJsonObject();
        LxSinger.SongPage page = new LxSinger.SongPage();
        page.total = parseInt(text(root, "total"), -1);
        JsonArray list = root.has("musiclist") && root.get("musiclist").isJsonArray() ? root.getAsJsonArray("musiclist") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            MusicSong song = parseObjStrItem(element.getAsJsonObject(), seatSourceId, text(element.getAsJsonObject(), "musicrid"));
            if (song != null) page.songs.add(song);
        }
        page.hasMore = page.total >= 0 ? !page.songs.isEmpty() && page.songs.size() < page.total : !page.songs.isEmpty();
        return page;
    }

    // ---------------- 歌手专辑 ----------------

    /** 专辑搜索这一路必须带 rformat=json：缺了它服务端返回二进制流而非文本（2026-11-06 实测）。 */
    public static LxSearch.Req buildSingerAlbumsRequest(String singerName, int page, int limit) {
        String url = LxSearchConstants.KW_RS_URL
                + "?all=" + LxSearch.urlEncode(singerName)
                + "&ft=album&itemset=web_2013&client=kt&pn=" + (page - 1) + "&rn=" + limit
                + "&rformat=json&encoding=utf8&show_copyright_off=1&vipver=MUSIC_9.0.5";
        return LxSearch.Req.get(url);
    }

    public static LxSinger.AlbumPage parseSingerAlbums(String body, LxSinger singer, int limit) throws Exception {
        JsonObject root = JsonParser.parseString(LxKwObjStr.toJson(body)).getAsJsonObject();
        LxSinger.AlbumPage page = new LxSinger.AlbumPage();
        page.total = -1;
        int shown = parseInt(text(root, "SHOW"), 0);
        JsonArray list = root.has("albumlist") && root.get("albumlist").isJsonArray() ? root.getAsJsonArray("albumlist") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (singer != null && !singer.id.equals(text(item, "artistid"))) continue;
            String id = text(item, "albumid");
            String name = LxSearchText.decodeName(text(item, "name"));
            if (id.isEmpty() || name.isEmpty()) continue;
            String pic = text(item, "hts_img");
            if (pic.isEmpty()) pic = text(item, "img");
            page.albums.add(new LxSinger.Album(PLATFORM, id, name, pic,
                    singer == null ? "" : singer.id, singer == null ? "" : singer.name,
                    parseInt(text(item, "musiccnt"), -1)));
        }
        page.hasMore = shown >= limit && limit > 0;
        return page;
    }

    // ---------------- 专辑歌曲 ----------------

    public static LxSearch.Req buildAlbumSongsRequest(String albumId) {
        String url = LxSearchConstants.KW_RS_URL
                + "?pn=0&rn=100&stype=albuminfo&albumid=" + LxSearch.urlEncode(albumId)
                + "&show_copyright_off=0&encoding=utf8&vipver=MUSIC_9.1.0";
        return LxSearch.Req.get(url);
    }

    public static LxSinger.SongPage parseAlbumSongs(String body, String seatSourceId) throws Exception {
        JsonObject root = JsonParser.parseString(LxKwObjStr.toJson(body)).getAsJsonObject();
        LxSinger.SongPage page = new LxSinger.SongPage();
        String albumName = LxSearchText.decodeName(text(root, "name"));
        String albumId = text(root, "albumid");
        JsonArray list = root.has("musiclist") && root.get("musiclist").isJsonArray() ? root.getAsJsonArray("musiclist") : new JsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            MusicSong song = parseObjStrItem(item, seatSourceId, text(item, "id"));
            if (song == null) continue;
            // 条目自带专辑名缺位时用专辑页头的信息兜底（extras 的专辑口径以整专辑为准）。
            if (song.getAlbum().isEmpty() && !albumName.isEmpty()) {
                song = withAlbum(song, albumName, albumId);
            }
            page.songs.add(song);
        }
        int songnum = parseInt(text(root, "songnum"), -1);
        page.total = songnum >= 0 ? songnum : page.songs.size();
        page.hasMore = false;
        return page;
    }

    // ---------------- 共用 ----------------

    /**
     * objStr 路的歌曲条目（artist2music 的 musicrid / albuminfo 的 id 作 songmid 参数传入）：
     * 字段是小写名 + 大写 N_MINFO，音质解析与歌曲搜索逐项同口径；缺 N_MINFO 或 songmid 丢弃。
     */
    static MusicSong parseObjStrItem(JsonObject info, String seatSourceId, String songmid) {
        String minfo = text(info, "N_MINFO");
        if (minfo.isEmpty() || songmid == null || songmid.isEmpty()) return null;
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
        List<String> orderedTypes = new ArrayList<>();
        List<String> orderedSizes = new ArrayList<>();
        for (int i = types.size() - 1; i >= 0; i--) {
            orderedTypes.add(types.get(i));
            orderedSizes.add(sizes.get(i));
        }
        String name = LxSearchText.decodeName(text(info, "name"));
        if (name.isEmpty()) name = LxSearchText.decodeName(text(info, "songname"));
        if (name.isEmpty()) return null;
        String singer = LxSearchText.decodeName(text(info, "artist")).replace("&", "、");
        String albumName = LxSearchText.decodeName(text(info, "album"));
        String albumId = LxSearchText.decodeName(text(info, "albumid"));
        if (albumId.isEmpty()) albumId = LxSearchText.decodeName(text(info, "albumId"));
        int durationSec = parseInt(text(info, "duration"), 0);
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

    private static MusicSong withAlbum(MusicSong song, String albumName, String albumId) {
        song.setAlbum(albumName);
        JsonObject extras = song.getExtras();
        if (extras != null) {
            extras.addProperty("albumName", albumName);
            if (!albumId.isEmpty()) extras.addProperty("albumId", albumId);
        }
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
