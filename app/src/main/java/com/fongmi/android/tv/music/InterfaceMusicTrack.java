package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 接口音乐站点的一条曲目（纯数据，不依赖 Android，可单测）。
 * 来源是接口音乐站点或钉选本地站点的一条视频点播条目；播放时凭 siteKey 找回站点、凭 vodId 取详情。
 */
public class InterfaceMusicTrack {

    private String siteKey;
    private String siteName;
    private String vodId;
    private String name;
    private String pic;
    private String remarks;
    /** 最近播放：播放时间；收藏/喜欢：标记时间。 */
    private long time;
    /**
     * 选集名（升级版52 第 7 条＋升级版53）：实际播的那首选集的原始名——容器条目（歌手/专辑/歌单）
     * 点开后最近播放记的是起播的那首选集，而不是容器本身，回播时凭它在容器详情里定位选集；
     * 同站点同条目下多首歌靠它区分（去重键含选集）。条目本身就是一首歌时为空串。
     */
    private String episode;
    /**
     * 是否单曲（升级版53）：true = 可独立播放的一首歌，false = 歌手/专辑/歌单等下钻容器。
     * 收藏/喜欢/最近播放/歌单只收单曲；行上的喜欢只对单曲显示。老数据缺该字段时按 true（保留）。
     */
    private boolean song;
    /**
     * 播放器歌单打通（升级版54 第 4 条）：播放器侧的直达播放地址与线路标记。
     * 播放器写入统一歌单时带上，使条目在播放器面板仍能按地址点播；
     * 首页按详情路播放走 siteKey/vodId/episode，不依赖这两个字段。
     * 可选字段：为空时不落键，老数据无此字段读回为空串，不影响最近/喜欢/收藏语义。
     */
    private String playUrl;
    private String playFlag;
    /** 播放器歌单条目自带的歌词文本（Entry.lyrics 的对应位）；仅歌单条目用，其余列表为空。 */
    private String lyrics;
    /**
     * 成对身份（升级版73 X3）：纯歌名＋真歌手，与 EpisodeRow 的 songTitle/performer
     * 同范式——来源只许结构化渠道（详情 Vod.actor、洛雪 MusicSong 的 title/artist、
     * 播放器歌单 Entry 的 title/artist、队列行级结构化身份），与 flattenEpisodes 的
     * sanitizePerformer＋pureSongTitle 同源清洗，不从显示串猜拆。此前存储模型只有
     * name（可为「歌名 - 歌手」合串）＋remarks（可为专辑/榜单名），identityFromTrack
     * 只能拿 remarks 充 performer；成对字段在手后优先成对、remarks 退兜底。
     * 可选字段：为空时不落键，老数据无此二字段读回为空串，行为与旧版一致。
     */
    private String songTitle = "";
    private String performer = "";

    public InterfaceMusicTrack() {
    }

    public InterfaceMusicTrack(String siteKey, String siteName, String vodId, String name, String pic, String remarks, long time) {
        this(siteKey, siteName, vodId, name, pic, remarks, time, "");
    }

    public InterfaceMusicTrack(String siteKey, String siteName, String vodId, String name, String pic, String remarks, long time, String episode) {
        this.siteKey = siteKey == null ? "" : siteKey;
        this.siteName = siteName == null ? "" : siteName;
        this.vodId = vodId == null ? "" : vodId;
        this.name = name == null ? "" : name;
        this.pic = pic == null ? "" : pic;
        this.remarks = remarks == null ? "" : remarks;
        this.time = time;
        this.episode = episode == null ? "" : episode;
    }

    /** 去重键：同一站点同一条目同一选集只算一条（单曲靠选集区分，容器选集为空）。 */
    public String key() {
        return getSiteKey() + "\n" + getVodId() + "\n" + getEpisode();
    }

    public String getSiteKey() {
        return siteKey == null ? "" : siteKey;
    }

    public String getSiteName() {
        return siteName == null ? "" : siteName;
    }

    public String getVodId() {
        return vodId == null ? "" : vodId;
    }

    public String getName() {
        return name == null ? "" : name;
    }

    public String getPic() {
        return pic == null ? "" : pic;
    }

    public void setPic(String pic) {
        this.pic = pic == null ? "" : pic;
    }

    public String getRemarks() {
        return remarks == null ? "" : remarks;
    }

    public void setRemarks(String remarks) {
        this.remarks = remarks == null ? "" : remarks;
    }

    public long getTime() {
        return time;
    }

    public String getEpisode() {
        return episode == null ? "" : episode;
    }

    public void setEpisode(String episode) {
        this.episode = episode == null ? "" : episode;
    }

    public void setTime(long time) {
        this.time = time;
    }

    public boolean isSong() {
        return song;
    }

    public void setSong(boolean song) {
        this.song = song;
    }

    // ---------------------------------------------------------------
    // 喜欢按钮判定（升级版55 第 1 条）：全 App 收敛到这一处纯函数，不再各行各判。
    // 背景：真单曲丢按钮的根因是判定看错了对象——带选集的记录（从歌手/专辑容器里
    // 实际播出的那一首）身份在容器条目上，按父条目的详情（多选集）核验必然判成容器，
    // 再把它的键塞进已核验容器集合，行上按钮就被藏掉（进程重启才恢复，属误判非数据坏）。
    // 口径：记录已带选集名 = 已定位到具体一首歌，父条目是不是容器与它无关；
    // 没有选集名的条目级记录才看单曲标记与备注签名；详情选集数核验也只对这类记录生效
    // （见 InterfaceMusicApi.isContainerTrackCounts，门序与此处一致）。
    // ---------------------------------------------------------------

    /** 歌手统计备注的匹配：备注里带「歌曲 N」或「专辑 N」计数（N 为数字）。 */
    private static final java.util.regex.Pattern CONTAINER_STAT_REMARKS =
            java.util.regex.Pattern.compile("歌曲\\s*\\d+|专辑\\s*\\d+");

    /**
     * 备注是否是容器统计口径：歌手条目的备注形如「歌曲 1709 · 专辑 45」（歌曲数＋专辑数），
     * 单曲的备注只是歌手名/专辑名/榜单名，不带计数，凭此可在列表层直接认出歌手行。
     */
    public static boolean hasContainerStatRemarks(String remarks) {
        return remarks != null && !remarks.isEmpty() && CONTAINER_STAT_REMARKS.matcher(remarks).find();
    }

    /**
     * 本条记录本身是否就是容器行（只看记录字段，不查详情）：带选集名的记录已定位到
     * 具体一首歌，永远不算容器（哪怕备注带着父容器的统计口径）；无选集名时，
     * 显式非单曲标记、或备注是歌手统计口径，即为容器。
     */
    public boolean isContainerRow() {
        if (!getEpisode().isEmpty()) return false;
        if (!isSong()) return true;
        return hasContainerStatRemarks(getRemarks());
    }

    /** 行上是否显示喜欢按钮：是单曲且本身不是容器行（已核验容器键的叠加判断在适配器侧）。 */
    public boolean showLikeButton() {
        return isSong() && !isContainerRow();
    }

    public void setName(String name) {
        this.name = name == null ? "" : name;
    }

    public String getPlayUrl() {
        return playUrl == null ? "" : playUrl;
    }

    public void setPlayUrl(String playUrl) {
        this.playUrl = playUrl == null ? "" : playUrl;
    }

    public String getPlayFlag() {
        return playFlag == null ? "" : playFlag;
    }

    public void setPlayFlag(String playFlag) {
        this.playFlag = playFlag == null ? "" : playFlag;
    }

    public String getLyrics() {
        return lyrics == null ? "" : lyrics;
    }

    public void setLyrics(String lyrics) {
        this.lyrics = lyrics == null ? "" : lyrics;
    }

    /** 成对身份的纯歌名（升级版73 X3）；无可信结构化来源时为空串。 */
    public String getSongTitle() {
        return songTitle == null ? "" : songTitle;
    }

    public void setSongTitle(String songTitle) {
        this.songTitle = songTitle == null ? "" : songTitle;
    }

    /** 成对身份的真歌手（升级版73 X3）；无可信结构化来源时为空串。 */
    public String getPerformer() {
        return performer == null ? "" : performer;
    }

    public void setPerformer(String performer) {
        this.performer = performer == null ? "" : performer;
    }

    /** 是否已带成对身份（纯歌名或真歌手任一在手即算，与 EpisodeRow.hasStructuredIdentity 同口径）。 */
    public boolean hasPairedIdentity() {
        return !getSongTitle().isEmpty() || !getPerformer().isEmpty();
    }

    // ---------------------------------------------------------------
    // 洛雪身份（升级版65）：接口站点曲目这三项恒为空、行为不变；洛雪曲目的 siteKey 是
    // 洛雪源 id（lx:...），换链原料（平台＋原生编号＋按档 hash 等契约字段）装不进站点身份
    // 三元组，随曲目落盘带走，落盘后回播时凭它重建 MusicSong 交给脚本解析（见 LxTracks）。
    // ---------------------------------------------------------------

    /** 洛雪平台 id（kw/kg/tx/wy/mg）；非洛雪曲目为空串。 */
    private String lxPlatform = "";
    /** 洛雪契约字段 JSON（即 MusicSong.extras 的原文）；非洛雪曲目为空串。 */
    private String lxExtras = "";
    /** 该歌可用的洛雪音质档（高→低）；非洛雪曲目为空表。 */
    private java.util.List<String> lxQualities = new java.util.ArrayList<>();
    /**
     * 展示用时长文本（mm:ss，升级版67 第 2 条行式列表用）：只活在内存里，不落盘——
     * 搜索/歌单等现场列表由 LxTracks 转换时从 MusicSong 带入；落盘读回的曲目为空串，
     * 行上不显时长即可，不为一个展示字段动落盘格式。非洛雪曲目恒为空串。
     */
    private String lxDurationText = "";

    public String getLxPlatform() {
        return lxPlatform == null ? "" : lxPlatform;
    }

    public void setLxPlatform(String lxPlatform) {
        this.lxPlatform = lxPlatform == null ? "" : lxPlatform;
    }

    public String getLxExtras() {
        return lxExtras == null ? "" : lxExtras;
    }

    public void setLxExtras(String lxExtras) {
        this.lxExtras = lxExtras == null ? "" : lxExtras;
    }

    public java.util.List<String> getLxQualities() {
        return lxQualities == null ? new java.util.ArrayList<>() : lxQualities;
    }

    public void setLxQualities(java.util.List<String> lxQualities) {
        this.lxQualities = lxQualities == null ? new java.util.ArrayList<>() : lxQualities;
    }

    public String getLxDurationText() {
        return lxDurationText == null ? "" : lxDurationText;
    }

    public void setLxDurationText(String lxDurationText) {
        this.lxDurationText = lxDurationText == null ? "" : lxDurationText;
    }

    /** 是否洛雪曲目（siteKey 是洛雪源 id 且带平台身份）。 */
    public boolean isLx() {
        return getSiteKey().startsWith("lx:") && !getLxPlatform().isEmpty();
    }

    /**
     * 全字段拷贝，只换时间戳（升级版68 第 4 件）：收藏/喜欢/歌单落盘前的复制统一走这里，
     * 不再在存储层手工拼构造器——升级版67 及之前 withTime 只复制 8 个基础字段＋song，
     * 洛雪三件套（lxPlatform/lxExtras/lxQualities）与 playUrl/playFlag/lyrics 在写入前被剥掉，
     * 存进去的洛雪曲目只剩 siteKey 空壳、isLx() 变 false、起播必然落空。
     * 本方法逐字段复制（含仅内存的 lxDurationText），单测锁住「同时间戳拷贝落盘逐字不变」，
     * 新增字段时必须同步补进这里。可选字段对接口站曲目恒为空、空不落键，落盘格式不变。
     */
    public InterfaceMusicTrack copyWithTime(long time) {
        InterfaceMusicTrack copy = new InterfaceMusicTrack(getSiteKey(), getSiteName(), getVodId(),
                getName(), getPic(), getRemarks(), time, getEpisode());
        copy.setSong(isSong());
        copy.setPlayUrl(getPlayUrl());
        copy.setPlayFlag(getPlayFlag());
        copy.setLyrics(getLyrics());
        // 升级版73 X3：成对身份随全字段拷贝带走（与洛雪三件套同一纪律，漏抄即落盘剥身份）
        copy.setSongTitle(getSongTitle());
        copy.setPerformer(getPerformer());
        copy.setLxPlatform(getLxPlatform());
        copy.setLxExtras(getLxExtras());
        copy.setLxQualities(new java.util.ArrayList<>(getLxQualities()));
        copy.setLxDurationText(getLxDurationText());
        return copy;
    }

    public String displayLine() {
        return getName();
    }

    public String subLine() {
        StringBuilder sub = new StringBuilder();
        if (!getSiteName().isEmpty()) sub.append(getSiteName());
        if (!getRemarks().isEmpty()) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(getRemarks());
        }
        return sub.toString();
    }

    /**
     * 落盘形态（手工拼装，键名写死）：绝不能走反射按字段名生成——正式包字段名会被改写，
     * 反射写出的键与手工读取的键对不上，记录会整表读不回来（升级版49 第 5 条根因）。
     */
    public JsonObject toElement() {
        JsonObject object = new JsonObject();
        object.addProperty("siteKey", getSiteKey());
        object.addProperty("siteName", getSiteName());
        object.addProperty("vodId", getVodId());
        object.addProperty("name", getName());
        object.addProperty("pic", getPic());
        object.addProperty("remarks", getRemarks());
        object.addProperty("time", getTime());
        object.addProperty("song", isSong());
        object.addProperty("episode", getEpisode());
        // 升级版54 第 4 条：播放字段为空不落键——最近/喜欢/收藏的老落盘格式逐字不变。
        if (!getPlayUrl().isEmpty()) object.addProperty("playUrl", getPlayUrl());
        if (!getPlayFlag().isEmpty()) object.addProperty("playFlag", getPlayFlag());
        if (!getLyrics().isEmpty()) object.addProperty("lyrics", getLyrics());
        // 升级版73 X3：成对身份为空不落键——无成对身份的老落盘格式逐字不变。
        if (!getSongTitle().isEmpty()) object.addProperty("songTitle", getSongTitle());
        if (!getPerformer().isEmpty()) object.addProperty("performer", getPerformer());
        // 升级版65：洛雪身份为空不落键——接口站点曲目的老落盘格式逐字不变。
        if (!getLxPlatform().isEmpty()) object.addProperty("lxPlatform", getLxPlatform());
        if (!getLxExtras().isEmpty()) object.addProperty("lxExtras", getLxExtras());
        if (!getLxQualities().isEmpty()) {
            JsonArray qualities = new JsonArray();
            for (String quality : getLxQualities()) qualities.add(quality);
            object.add("lxQualities", qualities);
        }
        return object;
    }

    public String toJson() {
        return toElement().toString();
    }

    /** 曲目列表的落盘文本（数组，逐条手工拼装）；存储层只经这里进出，保证格式与读取口径一致。 */
    public static String listToJson(List<InterfaceMusicTrack> tracks) {
        JsonArray array = new JsonArray();
        if (tracks != null) {
            for (InterfaceMusicTrack track : tracks) {
                if (track != null) array.add(track.toElement());
            }
        }
        return array.toString();
    }

    /** 落盘文本读回曲目列表；单条坏数据跳过，不拖垮整表。 */
    public static List<InterfaceMusicTrack> listFromJson(String json) {
        List<InterfaceMusicTrack> out = new ArrayList<>();
        try {
            JsonElement element = JsonParser.parseString(json == null ? "[]" : json);
            if (element != null && element.isJsonArray()) {
                for (JsonElement item : element.getAsJsonArray()) {
                    InterfaceMusicTrack track = fromElement(item);
                    if (track != null) out.add(track);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static InterfaceMusicTrack fromJson(String json) {
        try {
            return fromElement(JsonParser.parseString(json == null ? "" : json));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 升级版53 迁移用：该条原始 JSON 是否显式带 song 标记。
     * 带标记的是升级版52 及之后的数据；不带的是更早的老数据（容器/单曲分不清）。
     */
    public static boolean hasSongField(JsonElement element) {
        try {
            return element != null && element.isJsonObject() && element.getAsJsonObject().has("song");
        } catch (Exception e) {
            return false;
        }
    }

    public static InterfaceMusicTrack fromElement(JsonElement element) {
        try {
            if (element == null || !element.isJsonObject()) return null;
            JsonObject object = element.getAsJsonObject();
            InterfaceMusicTrack track = parseObject(object);
            if (track.getVodId().isEmpty() || track.getSiteKey().isEmpty()) track = fromLegacyElement(object);
            return track == null || track.getVodId().isEmpty() || track.getSiteKey().isEmpty() ? null : track;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 歌单专用解析（升级版54 第 4 条）：歌单是播放器与首页的统一存储，播放器侧迁入的老条目
     * 没有站点身份（siteKey/vodId 为空），不能按最近/喜欢的严格口径（缺身份即丢弃）读，
     * 否则老歌单成员会在统一存储里被读没。这里只做字段直读：不走旧短名抢救、不要求身份非空；
     * 仅当条目空无一物（歌名/选集/播放地址全空）时才判坏数据丢弃。
     */
    public static InterfaceMusicTrack fromPlaylistElement(JsonElement element) {
        try {
            if (element == null || !element.isJsonObject()) return null;
            InterfaceMusicTrack track = parseObject(element.getAsJsonObject());
            if (track.getName().isEmpty() && track.getEpisode().isEmpty() && track.getPlayUrl().isEmpty()) return null;
            return track;
        } catch (Exception e) {
            return null;
        }
    }

    /** 字段直读（字面键）：fromElement 的严格口径与歌单宽松口径共用，保证写读同一套键名。 */
    private static InterfaceMusicTrack parseObject(JsonObject object) {
        InterfaceMusicTrack track = new InterfaceMusicTrack(
                getString(object, "siteKey"), getString(object, "siteName"),
                getString(object, "vodId"), getString(object, "name"),
                getString(object, "pic"), getString(object, "remarks"),
                object.has("time") ? object.get("time").getAsLong() : 0L,
                getString(object, "episode"));
        // 升级版52 第 3 / 7 条：老数据没有 song 标记，按单曲保留；新数据一律带标记。
        track.setSong(!object.has("song") || getBoolean(object, "song"));
        track.setPlayUrl(getString(object, "playUrl"));
        track.setPlayFlag(getString(object, "playFlag"));
        track.setLyrics(getString(object, "lyrics"));
        // 升级版73 X3：成对身份（老数据无此二键，读回为空、走旧口径，向后兼容）。
        track.setSongTitle(getString(object, "songTitle"));
        track.setPerformer(getString(object, "performer"));
        // 升级版65：洛雪身份（老数据无此三键，读回为空、行为与旧版一致）。
        track.setLxPlatform(getString(object, "lxPlatform"));
        track.setLxExtras(getString(object, "lxExtras"));
        if (object.has("lxQualities") && object.get("lxQualities").isJsonArray()) {
            java.util.List<String> qualities = new java.util.ArrayList<>();
            for (JsonElement item : object.getAsJsonArray("lxQualities")) {
                if (item.isJsonPrimitive()) qualities.add(item.getAsString());
            }
            track.setLxQualities(qualities);
        }
        return track;
    }

    /**
     * 旧落盘格式抢救：升级版47/48 的正式包里本类字段被改写，反射写出的键是改写后的短名
     * （经当版映射核对：a=站点键、b=站点名、c=条目号、d=歌名、e=封面、f=备注，时间字段已被优化掉）。
     * 字面键读不到时按这套短名再读一次，让那两版攒下的记录升级后还能读回来。
     */
    private static InterfaceMusicTrack fromLegacyElement(JsonObject object) {
        try {
            InterfaceMusicTrack track = new InterfaceMusicTrack(
                    getString(object, "a"), getString(object, "b"),
                    getString(object, "c"), getString(object, "d"),
                    getString(object, "e"), getString(object, "f"), 0L);
            track.setSong(true);
            return track;
        } catch (Exception e) {
            return null;
        }
    }

    private static String getString(JsonObject object, String key) {
        try {
            return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean getBoolean(JsonObject object, String key) {
        try {
            return object.has(key) && object.get(key).isJsonPrimitive() && object.get(key).getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof InterfaceMusicTrack)) return false;
        return key().equals(((InterfaceMusicTrack) o).key());
    }

    @Override
    public int hashCode() {
        return Objects.hash(key());
    }
}
