package com.fongmi.android.tv.music;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一音乐源内部接口的歌曲模型。
 * 音乐入口页与播放只跟该模型打交道，不直接碰任一源格式（MusicFree 插件 / 洛雪脚本）。
 * durationMs：毫秒；来源插件给秒时由解析层统一换算（见 MusicFreeItemParser）。
 */
public class MusicSong {

    /** 歌曲在原源内的 id（MusicFree 插件 item.id；洛雪解析时对应 songmid/hash 等平台 id）。 */
    private String id;
    private String title;
    private String artist;
    private String album;
    private String artwork;
    private long durationMs;
    /** 所属源 id（MusicSource.getId），用于取播放地址与歌词。 */
    private String sourceId;
    /** 所属源显示名（搜索结果里标明来源用）。 */
    private String sourceName;
    /** 平台标识：MusicFree 插件的 platform；洛雪源为 kw/kg/tx/wy/mg/local。 */
    private String platform;
    /** 该源宣称的音质档位（MusicFree：low/standard/high/super；洛雪：128k/320k/flac…）。 */
    private List<String> qualities = new ArrayList<>();
    /**
     * 搜歌原始条目里除标准字段外的其余字段原样保留（如 songmid 等插件主键类字段）。
     * 取地址/歌词时原样交回给插件——插件取地址接口常依赖这些字段，丢了就取不到地址。
     */
    private JsonObject extras;

    /**
     * 插件返回的**原始条目**（整份 JSON）。
     * r428：MusicFree 规范要求宿主原样保存搜索条目并在取链时原样回传——
     * 插件取链读取的内部字段（如 qq 源的 _src / _srcOrder 候选源配置）不在标准字段里，
     * 仅靠 extras 拼装的条目会丢这些字段，导致「聚合取链失败：所有可用源均未取得播放链接」。
     */
    private JsonObject rawItem;

    public MusicSong() {
    }

    public MusicSong(String id, String title, String artist, String album, String artwork, long durationMs, String sourceId, String sourceName, String platform) {
        this.id = id;
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.artwork = artwork;
        this.durationMs = durationMs;
        this.sourceId = sourceId;
        this.sourceName = sourceName;
        this.platform = platform;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getArtist() {
        return artist;
    }

    public void setArtist(String artist) {
        this.artist = artist;
    }

    public String getAlbum() {
        return album;
    }

    public void setAlbum(String album) {
        this.album = album;
    }

    public String getArtwork() {
        return artwork;
    }

    public void setArtwork(String artwork) {
        this.artwork = artwork;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(long durationMs) {
        this.durationMs = durationMs;
    }

    public String getSourceId() {
        return sourceId;
    }

    public void setSourceId(String sourceId) {
        this.sourceId = sourceId;
    }

    public String getSourceName() {
        return sourceName;
    }

    public void setSourceName(String sourceName) {
        this.sourceName = sourceName;
    }

    public String getPlatform() {
        return platform;
    }

    public void setPlatform(String platform) {
        this.platform = platform;
    }

    public JsonObject getExtras() {
        return extras;
    }

    public void setExtras(JsonObject extras) {
        this.extras = extras;
    }

    public List<String> getQualities() {
        return qualities;
    }

    public void setQualities(List<String> qualities) {
        this.qualities = qualities == null ? new ArrayList<>() : qualities;
    }

    /** 展示用时长 mm:ss；未知时长返回空串。 */
    public String getDurationText() {
        if (durationMs <= 0) return "";
        long total = durationMs / 1000;
        return String.format("%d:%02d", total / 60, total % 60);
    }

    /** 展示用标题行：歌名 - 歌手（无歌手时只剩歌名）。 */
    public String getDisplayLine() {
        if (artist == null || artist.isEmpty()) return title == null ? "" : title;
        return (title == null ? "" : title) + " - " + artist;
    }

    public JsonObject getRawItem() {
        return rawItem;
    }

    public void setRawItem(JsonObject rawItem) {
        this.rawItem = rawItem;
    }
}
