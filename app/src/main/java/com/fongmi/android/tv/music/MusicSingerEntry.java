package com.fongmi.android.tv.music;

/**
 * 混合搜索歌手页签的一条结果（升级版78 丁段，纯数据，可单测）。
 * 五要素：歌手名＋所属源正名标签＋头像＋源内歌手 id＋所属源键（seatId），外加路由附带项
 * （LX 的 platform、MF 的 {@code mfRawJson}——MF 歌手页路由命脉，只拿 LxSinger 拼不出来）。
 * 正名标签在工厂里一处算齐，UI 层不再各自拼、更不许直读 {@code seat.getName()}
 * （pc 错名教训，见 {@link MusicSourceNames} 类头）：
 * LX＝{@code displayNameOf(seat)＋" · "＋platformName(platform)}（同席五平台同名歌手靠平台正名区分行），
 * MF＝{@code displayNameOf(seat)}。
 * 空名条目工厂直接拒（返回 null 不入表）：LX 解析层已以 name 非空为入选门，MF 解析层
 * 只以 id/name 任一非空为门、name 可能为空，混合页口径在此收口。
 */
public class MusicSingerEntry {

    public final String name;
    public final String pic;
    public final String singerId;
    public final String platform;
    public final String seatId;
    public final MusicSourceKind kind;
    /** 所属源正名标签（采集时算好，行上直接显示）。 */
    public final String sourceLabel;
    public final int songCount;
    public final int albumCount;
    /** 仅 MF：插件歌手条目原始 JSON（路由回传用）；LX 条目恒为空串。 */
    public final String mfRawJson;

    private MusicSingerEntry(String name, String pic, String singerId, String platform, String seatId,
                             MusicSourceKind kind, String sourceLabel, int songCount, int albumCount, String mfRawJson) {
        this.name = name;
        this.pic = pic;
        this.singerId = singerId;
        this.platform = platform;
        this.seatId = seatId;
        this.kind = kind;
        this.sourceLabel = sourceLabel;
        this.songCount = songCount;
        this.albumCount = albumCount;
        this.mfRawJson = mfRawJson;
    }

    /** LX 歌手 → 条目（seat 为当前洛雪席，singer 为 LxSingerSearch 的一页结果之一）。 */
    public static MusicSingerEntry fromLx(MusicSource seat, LxSinger singer) {
        if (seat == null || singer == null) return null;
        String name = singer.name == null ? "" : singer.name.trim();
        if (name.isEmpty()) return null;
        String label = MusicSourceNames.displayNameOf(seat) + " · " + LxSearchConstants.platformName(singer.platform);
        return new MusicSingerEntry(name, singer.pic == null ? "" : singer.pic,
                singer.id == null ? "" : singer.id, singer.platform == null ? "" : singer.platform,
                seat.getId() == null ? "" : seat.getId(), MusicSourceKind.LX, label,
                singer.songCount, singer.albumCount, "");
    }

    /** MF 歌手 → 条目（ArtistEntry.rawJson 平行保存进 mfRawJson 以便路由）。 */
    public static MusicSingerEntry fromMf(MusicSource seat, MfBrowse.ArtistEntry entry) {
        if (seat == null || entry == null || entry.singer == null) return null;
        LxSinger singer = entry.singer;
        String name = singer.name == null ? "" : singer.name.trim();
        if (name.isEmpty()) return null;
        return new MusicSingerEntry(name, singer.pic == null ? "" : singer.pic,
                singer.id == null ? "" : singer.id, singer.platform == null ? "" : singer.platform,
                seat.getId() == null ? "" : seat.getId(), MusicSourceKind.MUSICFREE,
                MusicSourceNames.displayNameOf(seat),
                singer.songCount, singer.albumCount, entry.rawJson == null ? "" : entry.rawJson);
    }

    public boolean isLx() {
        return kind == MusicSourceKind.LX;
    }

    /** 还原 LX 路由入参（MusicLxSingerActivity.start 只需席位 id＋LxSinger 六字段）。 */
    public LxSinger toLxSinger() {
        return new LxSinger(platform, singerId, name, pic, songCount, albumCount);
    }

    /** 还原 MF 路由入参（rawJson 原样带回，MusicMfSingerActivity.start 用）。 */
    public MfBrowse.ArtistEntry toArtistEntry() {
        return new MfBrowse.ArtistEntry(toLxSinger(), mfRawJson);
    }
}
