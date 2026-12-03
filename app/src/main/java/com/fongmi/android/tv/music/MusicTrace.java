package com.fongmi.android.tv.music;

import com.github.catvod.crawler.SpiderDebug;

import java.net.URI;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 升级版72 丙段：音乐全程步骤日志（统一标签 {@code music-trace}，沿用 SpiderDebug
 * 通道与开关，不新造导出方式）。
 *
 * <p>读法：一次用户动作在入口领一个操作序号 op（{@link #begin()}），该次操作的
 * 动作行（act=）、系统返回行（ret=）与切歌关口前后的状态行（state=，内容为
 * {@link #describe(MusicSession.Queue)} 一行摘要）都带同一 {@code op=N}，凭序号
 * 串读即是一次操作的完整链。</p>
 *
 * <p>跨异步边界口径：少数返回点（后台回调、服务回调）结构上无法把 op 透传过去，
 * 这类落点就近用当时 current op（静态 volatile 字段保存最近一次 begin 的号，
 * {@link #currentOp()}）打行，并同时带身份字段（站/条目/标题/表演者）——读日志
 * 时以身份字段与序号就近对读，不要假定这类行的 op 必与最初点击严格同号。</p>
 *
 * <p>纪律：全部输出先过 {@code SpiderDebug.isEnabled()} 守卫，关时零输出；
 * 描述串只在开启时才拼。日志代码零行为影响——不缓存、不改任何字段语义、
 * 内部 try 兜住一切异常，绝不让日志打崩播放。只记状态/计数/身份/成败/耗时；
 * 播放地址一律不记本体，需要提地址时只记 {@link #hostOf(String)} 的协议+主机；
 * 不记 cookie/token/完整签名参数/完整 URL。</p>
 *
 * <p>begin() 本身不是输出：它只做一次原子计数（序号分配），即使调试关着也照常
 * 递增，保证中途开日志时序号仍单调、不会与已打出的行撞号。</p>
 */
public final class MusicTrace {

    public static final String TAG = "music-trace";

    private static final AtomicLong SEQ = new AtomicLong();
    private static volatile long current;

    private MusicTrace() {
    }

    // ---------------------------------------------------------------
    // 操作序号
    // ---------------------------------------------------------------

    /** 每次用户动作入口调一次：领一个新 op 号并记为 current，返回该号。 */
    public static long begin() {
        long op = SEQ.incrementAndGet();
        current = op;
        return op;
    }

    /** 最近一次 begin 的 op 号（跨异步边界无法透传 op 的返回点就近对读用）；从未 begin 返回 0。 */
    public static long currentOp() {
        return current;
    }

    // ---------------------------------------------------------------
    // 纯函数：状态快照与地址脱敏（可单测，不依赖日志开关）
    // ---------------------------------------------------------------

    /**
     * 源种标签（纯函数，升级版76 乙段）：只凭席位键判——{@code lx:}→{@code lx}、
     * {@code musicfree:}→{@code mf}、其余非空→{@code site}、空/null→{@code none}。
     * 判定本体在 {@link MusicSourceKind#ofKey(String)}，本处只做标签映射；
     * describe/trackInfo 两处身份串都拼它，全部既有落点自动带 kind= 字段。
     * 注意与 resolve 行手写的 kind=direct/player 区分：那是解析方式、不是源种。
     */
    public static String kindOf(String siteKey) {
        switch (MusicSourceKind.ofKey(siteKey)) {
            case LX:
                return "lx";
            case MUSICFREE:
                return "mf";
            case INTERFACE:
                return "site";
            default:
                return "none";
        }
    }

    /**
     * 「当前歌曲」全套状态一行摘要（纯函数）：站 siteKey、源种 kind（升级版76 乙段）、条目 vodId、队列序号
     * index 与队列长度 size、列表序号 listIndex/listSize（取自 MusicSession 列表
     * 账的现行静态值）、当前行标题 title 与表演者 performer（行级结构化字段优先、
     * 队列级 performer 兜底）、存词（lyricsLen 词长、lyricsLines 行数、
     * belongs＝lyricsRowKey 与当前行行键是否合，经 MusicSession.storedLyricsBelongs
     * 同一把尺）、封面有无 pic=yes/no。
     * q 为 null 给 {@code queue=null} 空态；当前行取不到给 {@code row=none} 标记；
     * 任何入参形态都不抛异常。
     */
    public static String describe(MusicSession.Queue q) {
        if (q == null) return "queue=null";
        StringBuilder sb = new StringBuilder();
        try {
            InterfaceMusicApi.EpisodeRow row = q.current();
            sb.append("site=").append(clean(q.siteKey));
            sb.append(" kind=").append(kindOf(q.siteKey));
            sb.append(" vod=").append(clean(q.vodId));
            sb.append(" index=").append(q.index);
            sb.append(" size=").append(q.items == null ? 0 : q.items.size());
            sb.append(" listIndex=").append(MusicSession.listIndex());
            sb.append(" listSize=").append(MusicSession.listSize());
            if (row == null) {
                sb.append(" row=none");
                sb.append(" title=");
                sb.append(" performer=");
            } else {
                String title = !row.title.isEmpty() ? row.title : !row.name.isEmpty() ? row.name : (q.vodName == null ? "" : q.vodName);
                sb.append(" title=").append(clean(title));
                String performer = !row.performer.isEmpty() ? row.performer : (q.performer == null ? "" : q.performer);
                sb.append(" performer=").append(clean(performer));
            }
            String lyrics = q.lyrics == null ? "" : q.lyrics;
            sb.append(" lyricsLen=").append(lyrics.length());
            sb.append(" lyricsLines=").append(lyrics.isEmpty() ? 0 : lyrics.split("\n", -1).length);
            sb.append(" belongs=").append(MusicSession.storedLyricsBelongs(q.lyricsRowKey, row));
            sb.append(" pic=").append(q.vodPic != null && !q.vodPic.isEmpty() ? "yes" : "no");
        } catch (Throwable ignored) {
            // 快照是只读拼串，任何意外只截断本行，绝不冒泡打崩播放。
            sb.append(" describe=partial");
        }
        return sb.toString();
    }

    /**
     * 地址脱敏（纯函数）：只保留协议+主机（含非默认端口），路径/参数一律丢弃。
     * null/空/无协议/无主机/畸形入参一律返回空串，不抛异常。
     */
    public static String hostOf(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            URI uri = new URI(url.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || scheme.isEmpty() || host == null || host.isEmpty()) return "";
            int port = uri.getPort();
            return port > 0 ? scheme + "://" + host + ":" + port : scheme + "://" + host;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 曲目身份短串（纯函数）：站/源种/条目/曲名/选集名，供动作行带输入身份；不含任何地址。 */
    public static String trackInfo(InterfaceMusicTrack track) {
        if (track == null) return "track=null";
        return "site=" + clean(track.getSiteKey())
                + " kind=" + kindOf(track.getSiteKey())
                + " vod=" + clean(track.getVodId())
                + " title=" + clean(track.getName())
                + " episode=" + clean(track.getEpisode());
    }

    /** 队列行身份短串（纯函数）：线路/标题/表演者，供关口行带目标行身份；不含行地址本体。 */
    public static String rowInfo(InterfaceMusicApi.EpisodeRow row) {
        if (row == null) return "row=null";
        return "flag=" + clean(row.flag)
                + " title=" + clean(!row.title.isEmpty() ? row.title : row.name)
                + " performer=" + clean(row.performer);
    }

    // ---------------------------------------------------------------
    // 三类日志行（动作/返回/状态）＋失败行；全部先过开关守卫
    // ---------------------------------------------------------------

    /** 动作行：用户动作逐步一条，带输入身份。格式 {@code op=N act=<what> <detail>}。 */
    public static void act(long op, String what, String detail) {
        if (!on()) return;
        try {
            SpiderDebug.log(TAG, "op=%d act=%s %s", op, clean(what), detail == null ? "" : detail);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 返回行：系统返回逐步一条，带成败/耗时/最终身份。
     * 格式 {@code op=N ret=<what> ok=<true|false> ms=<耗时，无干净起讫点记 -1> <detail>}。
     */
    public static void ret(long op, String what, boolean ok, long ms, String detail) {
        if (!on()) return;
        try {
            SpiderDebug.log(TAG, "op=%d ret=%s ok=%s ms=%d %s", op, clean(what), ok, ms, detail == null ? "" : detail);
        } catch (Throwable ignored) {
        }
    }

    /** 失败行（返回行的失败特化）：带原因类目。格式 {@code op=N ret=<what> ok=false reason=<category> <detail>}。 */
    public static void fail(long op, String what, String category, String detail) {
        if (!on()) return;
        try {
            SpiderDebug.log(TAG, "op=%d ret=%s ok=false reason=%s %s", op, clean(what), clean(category), detail == null ? "" : detail);
        } catch (Throwable ignored) {
        }
    }

    /** 状态行：切歌关口前后各一份当前歌曲全套快照。格式 {@code op=N state=<phase> <describe>}。 */
    public static void state(long op, String phase, MusicSession.Queue queue) {
        if (!on()) return;
        try {
            SpiderDebug.log(TAG, "op=%d state=%s %s", op, clean(phase), describe(queue));
        } catch (Throwable ignored) {
        }
    }

    private static boolean on() {
        try {
            return SpiderDebug.isEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 单行化：换行/回车折成空格，保证一行日志一条记录；null 归一空串。 */
    private static String clean(String value) {
        if (value == null) return "";
        return value.replace('\n', ' ').replace('\r', ' ');
    }
}
