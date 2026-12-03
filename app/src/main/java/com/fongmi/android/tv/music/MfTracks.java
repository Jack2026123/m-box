package com.fongmi.android.tv.music;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * MF 歌曲在两套模型之间的转换（升级版75，纯逻辑，可单测；与洛雪的 LxTracks 同构）。
 * 搜索/解析层用 MusicSong（平台＋extras 契约＋音质表），经典音乐 UI 只认 InterfaceMusicTrack
 * （siteKey/siteName/vodId/name/pic/remarks＋落盘）。转换契约：
 * - siteKey = MF 源 id（MusicSource.getId()，形如 "musicfree:..."），既是站点行席位键，也是回播时找源的键；
 * - vodId = 插件条目 id 原样（5sing 复合 id {@code songId|songType} 等一并原样带走，不拆不改）；
 * - 换链原料全量装进曲目的 lxExtras（extras 原文）+ lxPlatform + lxQualities，随落盘带走，
 *   回播时 toSong 凭它重建 MusicSong——丢了 extras 就换不出链（与 LxTracks 同一理由）。
 *   复用 lx* 三字段存 MF 原料是刻意的：isLx() 只认 siteKey 以 "lx:" 起头，MF 键永不命中，
 *   会话侧的洛雪分支（isLxKey 门）不会误认 MF 行；MF 分支另有 isMfKey 门。
 * - 身份成对（升级版73 X3 口径）：songTitle/performer 与 MusicSong 的 title/artist 同源，
 *   经 sanitizePerformer 与 flatten 同源判废，不再靠显示串猜拆。
 * - 封面只用条目自带 artwork（与既有口径一致）；无封面不编造，起播后不另补
 *   （getMusicInfo/getAlbumInfo 全宿主无人调用，见 av75_audit_b §1.2.4）。
 */
public class MfTracks {

    private MfTracks() {
    }

    /** siteKey 是否 MF 席位键（MF 源 id 的既有格式）。 */
    public static boolean isMfKey(String siteKey) {
        return siteKey != null && siteKey.startsWith(MusicSource.KIND_MUSICFREE + ":");
    }

    /** 是否 MF 曲目（席位键＋条目号在手；平台可为空——未加载过的源 platform 尚未回填）。 */
    public static boolean isMfTrack(InterfaceMusicTrack track) {
        return track != null && isMfKey(track.getSiteKey()) && !track.getVodId().isEmpty();
    }

    /** 是否身份残缺的 MF 记录（席位键在、条目号已丢，换链原料不可逆丢失，不能再冒充能播）。 */
    public static boolean isBrokenMfRecord(InterfaceMusicTrack track) {
        return track != null && isMfKey(track.getSiteKey()) && track.getVodId().isEmpty();
    }

    /** MusicSong → InterfaceMusicTrack（seat 是这首歌所属席位的 MF 源，定 siteKey/siteName；siteName 走整源正名，冻结进曲目前先正名，升级版76丙段）。 */
    public static InterfaceMusicTrack toTrack(MusicSong song, MusicSource seat) {
        InterfaceMusicTrack track = new InterfaceMusicTrack(
                seat.getId(), MusicSourceNames.displayNameOf(seat), song.getId() == null ? "" : song.getId(),
                song.getTitle() == null ? "" : song.getTitle(),
                song.getArtwork() == null ? "" : song.getArtwork(),
                song.getArtist() == null ? "" : song.getArtist(),
                0L, "");
        track.setSong(true);
        track.setSongTitle(song.getTitle() == null ? "" : song.getTitle());
        track.setPerformer(InterfaceMusicApi.sanitizePerformer(
                song.getArtist(), song.getTitle() == null ? "" : song.getTitle()));
        track.setLxPlatform(song.getPlatform() == null ? "" : song.getPlatform());
        track.setLxExtras(song.getExtras() == null ? "" : song.getExtras().toString());
        track.setLxQualities(song.getQualities());
        track.setLxDurationText(song.getDurationText());
        return track;
    }

    /** InterfaceMusicTrack → MusicSong（回播重建；非 MF 曲目返回 null）。 */
    public static MusicSong toSong(InterfaceMusicTrack track) {
        if (track == null || !isMfTrack(track)) return null;
        MusicSong song = new MusicSong();
        song.setId(track.getVodId());
        String title = !track.getSongTitle().isEmpty() ? track.getSongTitle() : track.getName();
        song.setTitle(title);
        String artist = !track.getPerformer().isEmpty() ? track.getPerformer() : track.getRemarks();
        song.setArtist(artist);
        song.setArtwork(track.getPic());
        song.setDurationMs(parseDurationText(track.getLxDurationText()));
        song.setSourceId(track.getSiteKey());
        song.setSourceName(track.getSiteName());
        song.setPlatform(track.getLxPlatform());
        if (track.getLxExtras() != null && !track.getLxExtras().isEmpty()) {
            try {
                JsonObject extras = JsonParser.parseString(track.getLxExtras()).getAsJsonObject();
                song.setExtras(extras);
            } catch (Exception ignored) {
            }
        }
        song.setQualities(track.getLxQualities());
        return song;
    }

    /** "m:ss" 时长文本 → 毫秒；非法/空返回 0（时长只作展示，不参与换链）。 */
    static long parseDurationText(String text) {
        if (text == null || text.isEmpty()) return 0;
        try {
            String[] parts = text.split(":");
            if (parts.length == 2) {
                return (Long.parseLong(parts[0]) * 60 + Long.parseLong(parts[1])) * 1000;
            }
            return Long.parseLong(text) * 1000;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 直达队列（与 LxTracks.buildQueue 同构，唯 siteKey/换链原料为 MF）：单行＋直链，行带结构化身份。 */
    public static MusicSession.Queue buildQueue(InterfaceMusicTrack track, MusicMedia media, String pic) {
        return buildQueue(track, media, pic, com.github.tvbox.osc.web.FmCompat.cid().hashCode());
    }

    /** 同 buildQueue，配置号由调用方给（纯组装，单测可直接覆盖；生产路径恒走上一个）。 */
    static MusicSession.Queue buildQueue(InterfaceMusicTrack track, MusicMedia media, String pic, int cid) {
        MusicSession.Queue queue = new MusicSession.Queue();
        queue.siteKey = track.getSiteKey();
        queue.siteName = track.getSiteName();
        queue.vodId = track.getVodId();
        queue.vodName = track.getName();
        queue.vodPic = pic == null ? "" : pic;
        queue.launchUrl = media == null ? "" : media.getUrl();
        if (media != null && media.getHeaders() != null && !media.getHeaders().isEmpty()) {
            queue.lxHeaders = new java.util.LinkedHashMap<>(media.getHeaders());
        }
        MusicSong song = toSong(track);
        String artist = song == null ? "" : song.getArtist();
        queue.performer = artist == null ? "" : artist;
        queue.lxPlatform = track.getLxPlatform();
        queue.lxExtras = track.getLxExtras();
        queue.lxQualities = new java.util.ArrayList<>(track.getLxQualities());
        queue.items.add(new InterfaceMusicApi.EpisodeRow("",
                track.getVodId(),
                track.getName() == null ? "" : track.getName(),
                "",
                track.getName() == null ? "" : track.getName(),
                artist == null ? "" : artist));
        queue.index = 0;
        queue.historyKey = track.getSiteKey() + com.github.tvbox.osc.web.FmCompat.HISTORY_SYMBOL
                + track.getVodId() + com.github.tvbox.osc.web.FmCompat.HISTORY_SYMBOL
                + cid;
        return queue;
    }

    /**
     * 混合搜索结果里某个 MF 曲目的「来源结果块」（与 LxTracks.lxBlockAround 同构）：
     * 混合搜索按席位逐组追加结果，同一席位在整表里是连续段——以被点曲目为锚，
     * 向两侧扩展到同席位（siteKey）的 MF 曲目为止，返回该段（保持原顺序的新表）。
     * 非 MF 曲目/空表返回空表——接口站行不经此路。
     */
    public static java.util.List<InterfaceMusicTrack> mfBlockAround(java.util.List<InterfaceMusicTrack> tracks, int index) {
        java.util.List<InterfaceMusicTrack> out = new java.util.ArrayList<>();
        if (tracks == null || index < 0 || index >= tracks.size()) return out;
        InterfaceMusicTrack anchor = tracks.get(index);
        if (anchor == null || !isMfTrack(anchor)) return out;
        int start = index;
        while (start > 0 && sameMfBlock(tracks.get(start - 1), anchor)) start--;
        int end = index;
        while (end + 1 < tracks.size() && sameMfBlock(tracks.get(end + 1), anchor)) end++;
        for (int i = start; i <= end; i++) out.add(tracks.get(i));
        return out;
    }

    private static boolean sameMfBlock(InterfaceMusicTrack track, InterfaceMusicTrack anchor) {
        return track != null && isMfTrack(track)
                && track.getSiteKey().equals(anchor.getSiteKey());
    }
}
