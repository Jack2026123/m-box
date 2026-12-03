package com.fongmi.android.tv.music;

/**
 * 源种判定（升级版76 乙段，纯函数）：把此前散在首播入口（MusicPlayHelper.playStoredTrack）
 * 与会话推进（MusicSession.jumpToListTrack）两处各自手写的 isLx/isMfTrack/isBroken* 谓词链
 * 收敛成一份判定——两处入口都只问本类、不再各自拼谓词；双入口本身保留
 * （首播建语境 vs 会话内推进，语境不同，不合并）。
 *
 * <p>判定只看曲目/歌曲自带的身份字段（席位键、条目号、平台身份），不查配置、不碰网络，
 * 任何入参形态都不抛异常（null 给 UNKNOWN）。BROKEN_* 是身份残缺的存量记录：
 * 席位键在、换链原料已丢，不能冒充能播、也不能误报成站点失效，两个入口据此给如实提示。</p>
 */
public enum MusicSourceKind {

    /** MusicFree 自有源曲目（席位键 musicfree:＋条目号在手）。 */
    MUSICFREE,
    /** 洛雪曲目（席位键 lx:＋平台身份在手）。 */
    LX,
    /** 接口站／钉选本地站曲目（站点详情路）。 */
    INTERFACE,
    /** 残缺洛雪记录（洛雪键在、平台/换链原料已丢）。 */
    BROKEN_LX,
    /** 残缺 MF 记录（MF 键在、条目号已丢）。 */
    BROKEN_MF,
    /** 判不出（null／空身份）。 */
    UNKNOWN;

    /** 曲目（InterfaceMusicTrack）的源种：首播与会话推进两处共用这一份判定。 */
    public static MusicSourceKind of(InterfaceMusicTrack track) {
        if (track == null) return UNKNOWN;
        if (track.isLx()) return LX;
        if (LxTracks.isBrokenLxRecord(track)) return BROKEN_LX;
        if (MfTracks.isMfTrack(track)) return MUSICFREE;
        if (MfTracks.isBrokenMfRecord(track)) return BROKEN_MF;
        return INTERFACE;
    }

    /** 只凭席位键的源种（trace 的 kind= 字段与队列键判定用）：lx:→LX、musicfree:→MUSICFREE、其余非空→INTERFACE、空→UNKNOWN。 */
    public static MusicSourceKind ofKey(String siteKey) {
        if (siteKey == null || siteKey.isEmpty()) return UNKNOWN;
        if (LxTracks.isLxKey(siteKey)) return LX;
        if (MfTracks.isMfKey(siteKey)) return MUSICFREE;
        return INTERFACE;
    }

    /**
     * 歌曲（MusicSong）的源种（仓库 mediaDetailed 用）：所属源在册时以源的 kind 为准；
     * 不在册时凭 sourceId 前缀判，洛雪平台 id 在手也算洛雪线路；
     * 都对不上时 sourceId 非空按一般来源（INTERFACE）处理、为空给 UNKNOWN。
     */
    public static MusicSourceKind ofSong(MusicSong song, MusicSource own) {
        if (song == null) return UNKNOWN;
        if (own != null) {
            if (own.isMusicFree()) return MUSICFREE;
            if (own.isLx()) return LX;
        }
        String sourceId = song.getSourceId();
        if (sourceId != null && !sourceId.isEmpty()) {
            if (MfTracks.isMfKey(sourceId)) return MUSICFREE;
            if (LxTracks.isLxKey(sourceId)) return LX;
            if (MusicPlatform.isLxId(song.getPlatform())) return LX;
            return INTERFACE;
        }
        return MusicPlatform.isLxId(song.getPlatform()) ? LX : UNKNOWN;
    }
}
