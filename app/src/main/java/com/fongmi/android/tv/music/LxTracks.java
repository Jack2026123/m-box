package com.fongmi.android.tv.music;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * 洛雪歌曲在两套模型之间的转换（升级版65，纯逻辑，可单测）。
 * 搜索/解析层用 MusicSong（平台＋extras 契约＋音质表），经典音乐 UI 只认 InterfaceMusicTrack
 * （siteKey/siteName/vodId/name/pic/remarks＋落盘）。转换契约：
 * - siteKey = 洛雪源 id（MusicSource.getId()，形如 "lx:xxx"），既是站点行席位键，也是回播时找源的键；
 * - vodId = 平台 + ":" + 平台主编号（酷狗再 + ":" + FileHash——同 Audioid 的多版本靠它区分，
 *   与洛雪搜索的去重键 Audioid+FileHash 同口径）；咪咕用 copyrightId（洛雪的去重身份）；
 * - 换链原料全量装进曲目的 lxExtras（extras 原文）+ lxPlatform + lxQualities，随落盘带走，
 *   回播时 toSong 凭它重建 MusicSong——丢了 extras 就换不出链，这是本文件存在的全部理由。
 */
public class LxTracks {

    private LxTracks() {
    }

    /** siteKey 是否洛雪席位键（洛雪源 id 的既有格式）。 */
    public static boolean isLxKey(String siteKey) {
        return siteKey != null && siteKey.startsWith(MusicSource.KIND_LX + ":");
    }

    /**
     * 是否身份残缺的洛雪记录（升级版68 第 4 件）：siteKey 是洛雪键、却没有平台身份——
     * 升级版67 及之前收藏/喜欢/歌单时 lxExtras 等换链原料已被剥掉且不可逆丢失，这类记录
     * 与真洛雪曲目（isLx）区别只在此：不能再冒充能播，也不能误报成站点失效，
     * 起播落点据此给如实提示（删后重藏）。接口站/钉选站键不以 lx: 开头，永不命中。
     */
    public static boolean isBrokenLxRecord(InterfaceMusicTrack track) {
        return track != null && isLxKey(track.getSiteKey()) && !track.isLx();
    }

    /** 歌曲的曲目身份 vodId（见类注释的口径）。 */
    public static String vodIdOf(MusicSong song) {
        String platform = song.getPlatform() == null ? "" : song.getPlatform();
        JsonObject extras = song.getExtras();
        switch (platform) {
            case "kg": {
                String hash = extra(extras, "hash");
                return "kg:" + song.getId() + (hash.isEmpty() ? "" : ":" + hash);
            }
            case "mg": {
                String copyrightId = extra(extras, "copyrightId");
                return "mg:" + (copyrightId.isEmpty() ? song.getId() : copyrightId);
            }
            default:
                return platform + ":" + song.getId();
        }
    }

    /** MusicSong → InterfaceMusicTrack（seat 是这首歌所属席位的洛雪源，定 siteKey/siteName）。 */
    public static InterfaceMusicTrack toTrack(MusicSong song, MusicSource seat) {
        InterfaceMusicTrack track = new InterfaceMusicTrack(
                seat.getId(), seat.getName(), vodIdOf(song),
                song.getTitle() == null ? "" : song.getTitle(),
                song.getArtwork() == null ? "" : song.getArtwork(),
                song.getArtist() == null ? "" : song.getArtist(),
                0L, "");
        track.setSong(true);
        // 升级版73 X3：洛雪 MusicSong 的 title/artist 本就是成对结构化字段，同步落
        // 成对位（纯歌名直用、歌手经 sanitizePerformer 与 flatten 同源判废）——
        // 此前只落 name/remarks，identityFromTrack 对洛雪曲目也只能走 remarks 兜底。
        track.setSongTitle(song.getTitle() == null ? "" : song.getTitle());
        track.setPerformer(InterfaceMusicApi.sanitizePerformer(
                song.getArtist(), song.getTitle() == null ? "" : song.getTitle()));
        track.setLxPlatform(song.getPlatform() == null ? "" : song.getPlatform());
        track.setLxExtras(song.getExtras() == null ? "" : song.getExtras().toString());
        track.setLxQualities(song.getQualities());
        // 升级版67 第 2 条：行式列表要显时长——五家解析本来都算了 durationMs，此前转换时丢弃，现带入（仅内存）。
        track.setLxDurationText(song.getDurationText());
        return track;
    }

    /** InterfaceMusicTrack → MusicSong（回播重建；非洛雪曲目返回 null）。 */
    public static MusicSong toSong(InterfaceMusicTrack track) {
        if (track == null || !track.isLx()) return null;
        JsonObject extras = null;
        try {
            if (!track.getLxExtras().isEmpty()) extras = JsonParser.parseString(track.getLxExtras()).getAsJsonObject();
        } catch (Exception ignored) {
        }
        String id = extra(extras, "songmid");
        if (id.isEmpty()) id = vodIdTail(track.getVodId());
        String artist = extra(extras, "singer");
        // 升级版73 X3：extras 无 singer 时成对表演者优先于 remarks 兜底
        if (artist.isEmpty()) artist = track.getPerformer();
        if (artist.isEmpty()) artist = track.getRemarks();
        String album = extra(extras, "albumName");
        MusicSong song = new MusicSong(id, track.getName(), artist, album, track.getPic(), 0,
                track.getSiteKey(), track.getSiteName(), track.getLxPlatform());
        song.setExtras(extras);
        song.setQualities(track.getLxQualities());
        return song;
    }

    /**
     * 一个洛雪源要搜的平台表（纯逻辑）：脚本 inited 声明过的平台（MusicSource.platform 逗号串）
     * 与五家取交集、按洛雪固定序排；没声明过（还没加载过脚本）就五家全搜——搜索不依赖脚本，
     * 声明只用来少搜它明确不支持的平台。
     */
    public static java.util.List<String> platformsOf(MusicSource source) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String declared = source == null ? null : source.getPlatform();
        if (declared == null || declared.trim().isEmpty()) {
            for (String platform : LxSearchConstants.PLATFORM_ORDER) out.add(platform);
            return out;
        }
        java.util.Set<String> declaredSet = new java.util.HashSet<>();
        for (String part : declared.split(",")) declaredSet.add(part.trim());
        for (String platform : LxSearchConstants.PLATFORM_ORDER) {
            if (declaredSet.contains(platform)) out.add(platform);
        }
        return out.isEmpty() ? platformsOf(null) : out;
    }

    /**
     * 洛雪直达队列（播放三处共用：点歌起播、会话列表推进、播放页内列表推进）：
     * 单行队列——行即这首歌本身，launchUrl 是已解析的直链，播放器按直达路消费；
     * historyKey 与站点队列同口径（站键+条目号+配置号），续播/历史键不特殊化。
     */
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
        // 升级版72 L5：换链产物自带的脚本请求头随队列带走（防御拷贝）——会话侧
        // 经 jumpTo 重播洛雪行时凭 queue.lxHeaders 带头，不再恒传 null；
        // media 无头/空头时不写（队列保持空表，与旧行为等价）。
        if (media != null && media.getHeaders() != null && !media.getHeaders().isEmpty()) {
            queue.lxHeaders = new java.util.LinkedHashMap<>(media.getHeaders());
        }
        MusicSong song = toSong(track);
        String artist = song == null ? "" : song.getArtist();
        // 升级版66 第 9 条：行标题改纯歌名（此前 queueRowTitle 把「歌名 – 歌手」合并，
        // 舞台主标题因此连写）；歌手改走队列级显式字段（queue.performer），身份推导
        // 不再拿 vodName/行名猜。行 name 置空：洛雪推进按下标走（会话 jumpTo 用
        // index+launchUrl、页内推进按曲目对象），name 无定位职责；置空后队列页/
        // 迷你条按行造的喜欢身份与洛雪曲目本身（episode 恒空）对齐，不再把歌名当选集。
        queue.performer = artist == null ? "" : artist;
        // 升级版68 第 4 件残留：三件套随队列带走——舞台/队列/迷你条按队列重构出的
        // 洛雪曲目（喜欢/加歌单）凭它可播，此前队列不存、重构只剩空壳。
        queue.lxPlatform = track.getLxPlatform();
        queue.lxExtras = track.getLxExtras();
        queue.lxQualities = new java.util.ArrayList<>(track.getLxQualities());
        // 升级版69 第 1 件：行级结构化身份与队列级 performer 同源同值（纯歌名＋真歌手），
        // 续播身份推导在行级即可闭环，不再依赖任何显示串拆分。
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
     * 混合搜索结果里某个洛雪曲目的「来源结果块」（升级版68 第 5 件第 4 点，纯逻辑）：
     * 混合搜索按席位×平台逐组追加结果，同一组在整表里是连续段——以被点曲目为锚，
     * 向两侧扩展到同席位（siteKey）同平台（lxPlatform）的洛雪曲目为止，返回该段
     * （保持原顺序的新表）；锚点下标用返回段在原表中的起点偏移换算（调用方以
     * 原下标减去段在原表的首下标）。非洛雪曲目/空表返回空表——接口站行不经此路。
     */
    public static java.util.List<InterfaceMusicTrack> lxBlockAround(java.util.List<InterfaceMusicTrack> tracks, int index) {
        java.util.List<InterfaceMusicTrack> out = new java.util.ArrayList<>();
        if (tracks == null || index < 0 || index >= tracks.size()) return out;
        InterfaceMusicTrack anchor = tracks.get(index);
        if (anchor == null || !anchor.isLx()) return out;
        int start = index;
        while (start > 0 && sameLxBlock(tracks.get(start - 1), anchor)) start--;
        int end = index;
        while (end + 1 < tracks.size() && sameLxBlock(tracks.get(end + 1), anchor)) end++;
        for (int i = start; i <= end; i++) out.add(tracks.get(i));
        return out;
    }

    private static boolean sameLxBlock(InterfaceMusicTrack track, InterfaceMusicTrack anchor) {
        return track != null && track.isLx()
                && track.getSiteKey().equals(anchor.getSiteKey())
                && track.getLxPlatform().equals(anchor.getLxPlatform());
    }

    private static String vodIdTail(String vodId) {
        if (vodId == null) return "";
        int first = vodId.indexOf(':');
        if (first < 0) return vodId;
        int second = vodId.indexOf(':', first + 1);
        return second < 0 ? vodId.substring(first + 1) : vodId.substring(first + 1, second);
    }

    private static String extra(JsonObject extras, String key) {
        try {
            return extras != null && extras.has(key) && extras.get(key).isJsonPrimitive() ? extras.get(key).getAsString() : "";
        } catch (Exception e) {
            return "";
        }
    }
}
