package com.fongmi.android.tv.music;

import com.github.catvod.utils.Prefers;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * 音乐播放历史持久化（Prefers + JSON 字符串）。
 * 与搜索历史（MusicSourceSetting 里的 List&lt;String&gt;）分开存——播放历史要带歌曲
 * 完整字段（标题/歌手/封面/sourceId/platform/songId），点历史可直接重新解析播放。
 * 类型字段（music/video/novel）为「影视/音乐/小说」分类铺垫，当前只写 music。
 */
public class MusicPlayHistoryStore {

    /** 一条播放历史。 */
    public static class Entry {
        /** 类型：music / video / novel。 */
        public String type = "music";
        /** 歌曲在源内的 id（重新取链用）。 */
        public String songId = "";
        public String title = "";
        public String artist = "";
        public String album = "";
        public String artwork = "";
        public long durationMs = 0L;
        /** 所属源 id（MusicSource.getId），重新解析播放时定位源。 */
        public String sourceId = "";
        public String sourceName = "";
        /** 平台标识（kw/kg/tx/wy/mg 或插件 platform）。 */
        public String platform = "";
        /** 播放时间戳（排序用）。 */
        public long time = 0L;

        public Entry() {
        }

        /** 展示行：歌名 - 歌手。 */
        public String displayLine() {
            if (artist == null || artist.isEmpty()) return title == null ? "" : title;
            return (title == null ? "" : title) + " - " + artist;
        }
    }

    private static final String KEY = "music_play_history";
    private static final Gson GSON = new Gson();
    private static final Type TYPE = new TypeToken<List<Entry>>() {
    }.getType();

    private static final int MAX_SIZE = 50;

    private MusicPlayHistoryStore() {
    }

    public static List<Entry> getAll() {
        try {
            List<Entry> list = GSON.fromJson(Prefers.getString(KEY, "[]"), TYPE);
            return list == null ? new ArrayList<>() : list;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** 按类型取历史（music/video/novel）。 */
    public static List<Entry> getByType(String type) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : getAll()) {
            if (type == null || type.equals(e.type)) out.add(e);
        }
        return out;
    }

    private static void put(List<Entry> list) {
        Prefers.put(KEY, GSON.toJson(list == null ? new ArrayList<>() : list));
    }

    /** 记录一次播放（去重：同 songId+sourceId 提到最前；最近在前；上限 50）。 */
    public static void record(Entry entry) {
        if (entry == null) return;
        List<Entry> list = getAll();
        List<Entry> next = new ArrayList<>();
        // 去掉同一条（同 sourceId+songId）旧记录
        for (Entry e : list) {
            if (e.sourceId.equals(entry.sourceId) && e.songId.equals(entry.songId)) continue;
            next.add(e);
        }
        entry.time = System.currentTimeMillis();
        next.add(0, entry);
        while (next.size() > MAX_SIZE) next.remove(next.size() - 1);
        put(next);
    }

    /** 从 MusicSong 构建一条历史（type 默认 music）。 */
    public static Entry fromSong(MusicSong song, String type) {
        Entry e = new Entry();
        e.type = type == null || type.isEmpty() ? "music" : type;
        e.songId = song.getId() == null ? "" : song.getId();
        e.title = song.getTitle() == null ? "" : song.getTitle();
        e.artist = song.getArtist() == null ? "" : song.getArtist();
        e.album = song.getAlbum() == null ? "" : song.getAlbum();
        e.artwork = song.getArtwork() == null ? "" : song.getArtwork();
        e.durationMs = song.getDurationMs();
        e.sourceId = song.getSourceId() == null ? "" : song.getSourceId();
        e.sourceName = song.getSourceName() == null ? "" : song.getSourceName();
        e.platform = song.getPlatform() == null ? "" : song.getPlatform();
        return e;
    }

    /** 把一条历史还原成 MusicSong（重新解析播放用；extras/rawItem 无法还原，取链时靠 songId）。 */
    public static MusicSong toSong(Entry e) {
        MusicSong song = new MusicSong();
        song.setId(e.songId);
        song.setTitle(e.title);
        song.setArtist(e.artist);
        song.setAlbum(e.album);
        song.setArtwork(e.artwork);
        song.setDurationMs(e.durationMs);
        song.setSourceId(e.sourceId);
        song.setSourceName(e.sourceName);
        song.setPlatform(e.platform);
        return song;
    }

    /** 清空某类型历史。 */
    public static void clear(String type) {
        if (type == null || type.isEmpty()) {
            put(new ArrayList<>());
            return;
        }
        List<Entry> next = new ArrayList<>();
        for (Entry e : getAll()) {
            if (type.equals(e.type)) continue;
            next.add(e);
        }
        put(next);
    }

    /** 删除单条历史（同 sourceId+songId）。 */
    public static void remove(String sourceId, String songId) {
        List<Entry> next = new ArrayList<>();
        for (Entry e : getAll()) {
            if (e.sourceId.equals(sourceId) && e.songId.equals(songId)) continue;
            next.add(e);
        }
        put(next);
    }
}
