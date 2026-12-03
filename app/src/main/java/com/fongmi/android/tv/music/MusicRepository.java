package com.fongmi.android.tv.music;

import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Request;
import okhttp3.Response;

/**
 * 统一音乐源仓库：入口页只跟它打交道。
 * 搜歌：聚合所有启用的 MusicFree 插件（洛雪脚本没有搜索动作，不参与搜歌）；单个源失败只记错误，不中断其它源。
 * 取播放地址：先走歌曲自身源；失败则按平台映射试启用的洛雪源回退（尽力而为，id 格式互通以真机为准）。
 * 自身源取链失败不静默（升级版76 乙段）：记 music-trace 并以 OWN_FAILED＋真实原因摘要为最终失败出口。
 * 取歌词：同理先自身源，后洛雪回退。
 * 所有方法都必须在后台线程调用（内含网络与 JS 执行）。
 */
public class MusicRepository {

    /** 搜索结果：歌曲 + 按源 id 记录的失败原因（入口页展示“某源失败”提示用，管理页可据此停用坏源）。 */
    public static class SearchResult {
        public final List<MusicSong> songs = new ArrayList<>();
        public final Map<String, String> errors = new LinkedHashMap<>();
    }

    /** 订阅里的一个插件条目（plugins.json 的 {name, url, version}）。 */
    public static class SubscriptionPlugin {
        public String name = "";
        public String url = "";
        public String version = "";
    }

    private static final Gson GSON = new GsonBuilder().create();

    /** 取链竞速总预算：首个成功立即返回；到点还没成功就收摊，绝不让 57 秒才回来的慢源拖死点歌。 */
    public static final long MEDIA_RACE_BUDGET_MS = 8_000L;

    /** 无候选/无映射时等自身源的上限，避免自身插件卡住时整条链路无响应。 */
    private static final long OWN_AWAIT_BUDGET_MS = 6_000L;

    private final Map<String, MusicFreePlugin> mfCache = new LinkedHashMap<>();
    private final Map<String, LxScript> lxCache = new LinkedHashMap<>();

    /**
     * 跨入口共用的仓库单例（升级版75）：播放页/会话的 MF 换链与入口页搜索共用同一份
     * 插件缓存，同一源只加载一次；与 LxPlayBridge 的静态 CACHE 同口径。
     */
    private static final MusicRepository SHARED = new MusicRepository();

    public static MusicRepository shared() {
        return SHARED;
    }

    /** 配置变更（增删开关）后调用：丢弃已加载的宿主，下次使用时按新配置重载；DNS 避让表一并全清（升级版77 丁段：手动刷新即解除避让）。 */
    public synchronized void refresh() {
        for (MusicFreePlugin plugin : mfCache.values()) plugin.destroy();
        for (LxScript script : lxCache.values()) script.destroy();
        mfCache.clear();
        lxCache.clear();
        LxDnsAvoid.clearAll();
    }

    public synchronized void destroy() {
        refresh();
    }

    /** 单个 MF 源的搜索（升级版75 占席/混合搜索用；停用的源返回空结果不报错）。 */
    public SearchResult searchOne(MusicSource source, String keyword) {
        SearchResult result = new SearchResult();
        if (source == null || !source.isMusicFree() || !source.isEnabled()) return result;
        try {
            MusicFreePlugin plugin = mfPlugin(source);
            result.songs.addAll(plugin.search(keyword, 1));
        } catch (Exception e) {
            result.errors.put(source.getId(), shortMessage(e));
        }
        return result;
    }

    public SearchResult search(List<MusicSource> sources, String keyword) {
        return search(sources, keyword, null);
    }

    /**
     * 按平台过滤搜索（首页平台标签联动）：platform 为洛雪平台 id（kw/kg/tx/wy/mg），
     * 非空时只搜覆盖该平台的 MusicFree 源（通过 MusicPlatform.toLxId 把源平台映射后比对）。
     */
    public SearchResult search(List<MusicSource> sources, String keyword, String platform) {
        SearchResult result = new SearchResult();
        for (MusicSource source : MusicSourceStore.enabledOfKind(sources, MusicSource.KIND_MUSICFREE)) {
            if (platform != null && !platform.isEmpty()) {
                String lxId = MusicPlatform.toLxId(source.getPlatform());
                if (!platform.equals(lxId)) continue;
            }
            SearchResult one = searchOne(source, keyword);
            result.songs.addAll(one.songs);
            result.errors.putAll(one.errors);
        }
        return result;
    }

    /**
     * 订阅清单过滤已删源（升级版75）：id 在排除名单里的条目不出现在选单里，
     * 删后重拉订阅不会把它摆回用户面前；恢复须用户在清单里显式重选。
     */
    public List<SubscriptionPlugin> filterRemovedPlugins(List<SubscriptionPlugin> plugins, List<String> removedIds) {
        List<SubscriptionPlugin> result = new ArrayList<>();
        if (plugins == null) return result;
        for (SubscriptionPlugin plugin : plugins) {
            if (plugin == null || plugin.url == null) continue;
            if (MusicSourceStore.isRemovedId(removedIds, MusicSource.KIND_MUSICFREE + ":" + plugin.url)) continue;
            result.add(plugin);
        }
        return result;
    }

    /** 单个洛雪源一次取地址尝试的结果（失败分层可见用）。 */
    public enum AttemptResult {
        LOAD_FAILED, TIMEOUT, ERROR, EMPTY,
        /** 源后端明确回了授权类拒绝（如 403 JSON「未授权客户端」）——事实标注用（升级版67 第 4 条）。 */
        AUTH_REJECTED,
        /** 该源近期以 DNS 直败收场、本轮在避让窗内暂缓问（升级版77 丁段）——暂缓不是除名，候选集口径不变。 */
        AVOIDED_DNS
    }

    /** 一个洛雪源的取地址尝试：源名 + 结果（成功时不记入 attempts）。sourceId 供健康度记账按源归位。 */
    public static class Attempt {
        public final String sourceName;
        public final AttemptResult result;
        public final String sourceId;

        public Attempt(String sourceName, AttemptResult result) {
            this(sourceName, result, "");
        }

        public Attempt(String sourceName, AttemptResult result, String sourceId) {
            this.sourceName = sourceName;
            this.result = result;
            this.sourceId = sourceId == null ? "" : sourceId;
        }
    }

    /** 取播放地址失败的大类（成功时 failure 为 null）。 */
    public enum Failure {
        /** 歌曲平台没有对应的洛雪线路（映射为空）。只许在自身源未取链失败、且回退线路确实无映射时出现（升级版76 乙段）。 */
        NO_MAPPING,
        /** 自身源失败且没有任何启用的洛雪源。 */
        NO_LX_SOURCE,
        /** 洛雪源都试过但全部失败（细因见 attempts）。 */
        LX_FAILED,
        /** 自身源取链失败（升级版76 乙段）：真实原因摘要见 MediaOutcome.ownFailure；自身失败后回退也失败时出口恒为本类，不许被 NO_MAPPING 等回退文案顶替。 */
        OWN_FAILED
    }

    /** 取播放地址的分层结果：地址（成功时）+ 失败大类 + 每个洛雪源的尝试结果。 */
    public static class MediaOutcome {
        public final MusicMedia media;
        public final Failure failure;
        public final List<Attempt> attempts;
        /** 是否试过自身源（用于组织“自身源也失败”的说法；自身源缺失/停用时为 false）。 */
        public final boolean ownAttempted;
        /**
         * 自身源取链失败的真实原因摘要（升级版76 乙段）：异常类名＋单行化消息，
         * 或「返回空地址」；未尝试/未失败时为空串。与 music-trace 的 own-resolve
         * 失败行同文——查日志与看结果是同一份原因，不再两处各说一套。
         */
        public final String ownFailure;
        /**
         * 借链来源（升级版77 甲段）：自身源取链失败、洛雪回退成功（借链）时为借出源
         * 正名（MusicSourceNames.displayNameOf 口径）；自身成功或未发生回退时为空串。
         * 借来的地址属于借出源的后端（如念心分享链），但歌曲的源账仍是自身源——
         * 上层（会话认领/日志）据此区分「借链起播」与「自身源直出」。
         */
        public final String borrowedFrom;
        /**
         * 实际给出地址的那个源的正名（自身源或某个洛雪源）；失败时为空串。
         * 上层据此在播放页标「音源：谁」，不再弹「当前音源不可用」之类的提示。
         */
        public final String servedBy;

        public MediaOutcome(MusicMedia media, Failure failure, List<Attempt> attempts, boolean ownAttempted) {
            this(media, failure, attempts, ownAttempted, "");
        }

        public MediaOutcome(MusicMedia media, Failure failure, List<Attempt> attempts, boolean ownAttempted, String ownFailure) {
            this(media, failure, attempts, ownAttempted, ownFailure, "");
        }

        public MediaOutcome(MusicMedia media, Failure failure, List<Attempt> attempts, boolean ownAttempted, String ownFailure, String borrowedFrom) {
            this(media, failure, attempts, ownAttempted, ownFailure, borrowedFrom, "");
        }

        public MediaOutcome(MusicMedia media, Failure failure, List<Attempt> attempts, boolean ownAttempted, String ownFailure, String borrowedFrom, String servedBy) {
            this.media = media;
            this.failure = failure;
            this.attempts = attempts;
            this.ownAttempted = ownAttempted;
            this.ownFailure = ownFailure == null ? "" : ownFailure;
            this.borrowedFrom = borrowedFrom == null ? "" : borrowedFrom;
            this.servedBy = servedBy == null ? "" : servedBy;
        }

        public boolean isSuccess() {
            return media != null && media.isValid();
        }

        /** 失败时入口页底部显示的人话（成功时为空串；绝不含原始异常文本）。 */
        public String notice() {
            if (isSuccess() || failure == null) return "";
            switch (failure) {
                case NO_MAPPING:
                    return "这首歌没有对应的洛雪线路，换个源或换首歌试试";
                case NO_LX_SOURCE:
                    return ownAttempted ? "自身源暂时用不了，也没有可用的洛雪源，换个源或换首歌试试"
                            : "没有可用的洛雪源，换个源或换首歌试试";
                case OWN_FAILED: {
                    // 升级版76 乙段：自身源失败以自身名义报——回退尝试的细因仍附在后面，不顶替首要原因。
                    StringBuilder own = new StringBuilder("自身源取播放地址失败，换个源或换首歌试试");
                    if (!attempts.isEmpty()) {
                        own.append("（");
                        for (int i = 0; i < attempts.size(); i++) {
                            if (i > 0) own.append("；");
                            Attempt a = attempts.get(i);
                            own.append(a.sourceName).append("：").append(shortWord(a.result));
                        }
                        own.append("）");
                    }
                    return own.toString();
                }
                default:
                    break;
            }
            String primary = primaryReason();
            StringBuilder sb = new StringBuilder(primary);
            if (!attempts.isEmpty()) {
                sb.append("（");
                for (int i = 0; i < attempts.size(); i++) {
                    if (i > 0) sb.append("；");
                    Attempt a = attempts.get(i);
                    sb.append(a.sourceName).append("：").append(shortWord(a.result));
                }
                sb.append("）");
            }
            return sb.toString();
        }

        private String primaryReason() {
            boolean hasTimeout = false;
            boolean hasLoadFailed = false;
            boolean hasError = false;
            boolean hasAuthRejected = false;
            boolean hasAvoidedDns = false;
            for (Attempt a : attempts) {
                if (a.result == AttemptResult.TIMEOUT) hasTimeout = true;
                else if (a.result == AttemptResult.LOAD_FAILED) hasLoadFailed = true;
                else if (a.result == AttemptResult.ERROR) hasError = true;
                else if (a.result == AttemptResult.AUTH_REJECTED) hasAuthRejected = true;
                else if (a.result == AttemptResult.AVOIDED_DNS) hasAvoidedDns = true;
            }
            // 升级版77 丁段：全部候选都在 DNS 避让窗内（暂缓问、非除名）时如实说域名——
            // 不许跌回「没给到播放地址」的笼统话，让用户误以为源被删了或歌没资源。
            if (hasAvoidedDns && !attempts.isEmpty()) {
                boolean allAvoided = true;
                for (Attempt a : attempts) {
                    if (a.result != AttemptResult.AVOIDED_DNS) allAvoided = false;
                }
                if (allAvoided) return "洛雪源的域名暂时解析不了，过几分钟再试或换个源试试";
            }
            // 升级版67 第 4 条：授权类拒绝是后端明说的原因，如实呈报，不许埋进笼统失败里；
            // 只有尝试过的源全军覆没于这一类时才升为首要原因（混杂失败仍按原有口径）。
            if (hasAuthRejected && !hasTimeout && !hasLoadFailed && !hasError) {
                boolean onlyRejectedOrEmpty = true;
                for (Attempt a : attempts) {
                    if (a.result != AttemptResult.AUTH_REJECTED && a.result != AttemptResult.EMPTY) onlyRejectedOrEmpty = false;
                }
                if (onlyRejectedOrEmpty) return "源后端拒绝（未授权客户端），这个源暂时用不了，换个源试试";
            }
            if (hasTimeout) return "洛雪源取地址超时，换个源或换首歌试试";
            if (hasLoadFailed) return "洛雪脚本没能加载，换个源或换首歌试试";
            if (hasError) return "洛雪源取地址出错，换个源或换首歌试试";
            return "洛雪源没给到播放地址，换个源或换首歌试试";
        }

        private String shortWord(AttemptResult result) {
            switch (result) {
                case LOAD_FAILED:
                    return "没能加载";
                case TIMEOUT:
                    return "超时";
                case ERROR:
                    return "报错";
                case AUTH_REJECTED:
                    return "被后端拒绝";
                case AVOIDED_DNS:
                    return "域名暂不可达";
                default:
                    return "返回空";
            }
        }
    }

    /** 取播放地址：自身源优先，洛雪回退；全部失败返回 null（分层原因见 mediaDetailed）。 */
    public MusicMedia media(List<MusicSource> sources, MusicSong song, String quality) {
        return mediaDetailed(sources, song, quality).media;
    }

    /**
     * 取播放地址（分层版）：自身源优先，洛雪回退。
     * 去门槛（升级版45）：启用的洛雪源全部参与取地址，不再以就绪信号或取地址处理
     * 识别为参与前提——声明覆盖平台的排前面，其余排后面；单个源失败只跳过该源，
     * 失败原因按源记入 attempts，不再静默吞掉。
     */
    public MediaOutcome mediaDetailed(List<MusicSource> sources, MusicSong song, String quality) {
        return mediaDetailed(sources, song, quality, null);
    }

    /**
     * 落雪同款「targetMusicInfo」：同一首歌上次真正出过地址的源，下一轮直接排第一。
     * 不传就用平台级快源账本，兼容所有旧调用。
     */
    public MediaOutcome mediaDetailed(List<MusicSource> sources, MusicSong song, String quality, String forcedSourceId) {
        MusicSource own = MusicSourceStore.find(sources, song.getSourceId());
        boolean ownAttempted = false;
        // 升级版76 乙段：自身源取链失败不再静默——失败原因摘要在此定格（异常摘要或
        // 「返回空地址」），同步打一条 music-trace 失败行（own-resolve），且最终失败
        // 出口恒以 OWN_FAILED＋这份摘要为准，回退的 NO_MAPPING/NO_LX_SOURCE/LX_FAILED
        // 不许再顶替它。回退本身（v45 口径）保留：回退成功仍是成功。
        String ownFailure = "";
        // r610：自身 MusicFree 源不再挡在洛雪竞速前面串行等——另起一线程同时跑，
        // 并作为 0 号尝试并入竞速，谁先出地址用谁；自身源坏了不再拖慢整轮。
        java.util.concurrent.Future<OwnTry> ownFuture = null;
        if (own != null && own.isEnabled() && own.isMusicFree()) {
            ownAttempted = true;
            final MusicSource ownSource = own;
            ownFuture = OWN_EXECUTOR.submit(() -> tryOwnMusicFree(ownSource, song, pickMfQuality(song, quality)));
        }
        String lxId = MusicPlatform.isLxId(song.getPlatform()) ? song.getPlatform() : MusicPlatform.toLxId(song.getPlatform());
        if (lxId.isEmpty()) {
            // NO_MAPPING 只许在自身源未取链失败时出现：自身已失败的歌出口是 OWN_FAILED（真实原因在 ownFailure）。
            OwnTry ownTry = awaitOwn(ownFuture);
            if (ownTry != null && ownTry.media != null) {
                return new MediaOutcome(ownTry.media, null, new ArrayList<>(), true, "", "", displayName(own));
            }
            ownFailure = ownTry == null ? "" : ownTry.failure;
            return new MediaOutcome(null, failureAfterFallback(ownFailure, Failure.NO_MAPPING), new ArrayList<>(), ownAttempted, ownFailure);
        }
        syncLxPlatforms(sources);
        // r611：覆盖该平台的源按「实测响应速度」排——播得越多，快的越靠前，先开跑先出声；
        // 不覆盖该平台、只被拉来碰运气的源仍排后面（分数口径见 MusicSourceLatency）。
        List<MusicSource> covering = MusicSourceLatency.fastestFirst(MusicSourceStore.enabledLxCovering(sources, lxId));
        List<MusicSource> ranked = new ArrayList<>(covering);
        for (MusicSource source : MusicSourceStore.enabledLx(sources, lxId)) {
            if (!covering.contains(source)) ranked.add(source);
        }
        // 同一首歌上次真正出过地址的源插到最前（落雪 toggleMusicInfo 的等价实现）；
        // 没有单曲记录时退回平台级快源账本。命中后通常 1 秒内出链。
        String preferredId = forcedSourceId == null || forcedSourceId.isEmpty()
                ? MusicSourceLatency.preferredSource(lxId)
                : forcedSourceId;
        if (!preferredId.isEmpty()) {
            for (int i = 0; i < ranked.size(); i++) {
                if (!preferredId.equals(ranked.get(i).getId())) continue;
                MusicSource preferred = ranked.remove(i);
                ranked.add(0, preferred);
                break;
            }
        }
        // 导了几十个源时不能全量并发：38 个脚本同时跑会互相抢锁和网络，反而更慢。
        // 按实测速度取前 5 个（快的在前、体检异常/多次失败的后排），歌曲自身源永远保留在候选里。
        if (ranked.size() > 5) ranked = new ArrayList<>(ranked.subList(0, 5));
        if (own != null && own.isLx() && !ranked.contains(own)) {
            if (ranked.size() >= 5) ranked.remove(ranked.size() - 1);
            ranked.add(0, own);
        }
        // 上次成功源即使被健康度排到第 5 名之外也必须保留，并且必须排第 0：
        // 这是「二次点歌秒播」的关键。own 插入也不能把它挤下去。
        if (!preferredId.isEmpty()) {
            MusicSource forced = MusicSourceStore.find(sources, preferredId);
            if (forced != null && forced.isEnabled() && forced.isLx()) {
                int at = -1;
                for (int i = 0; i < ranked.size(); i++) {
                    if (preferredId.equals(ranked.get(i).getId())) { at = i; break; }
                }
                if (at >= 0) ranked.remove(at);
                else if (ranked.size() >= 5) ranked.remove(ranked.size() - 1);
                ranked.add(0, forced);
            }
        }
        final List<MusicSource> candidates = ranked;
        if (candidates.isEmpty()) {
            OwnTry ownTry = awaitOwn(ownFuture);
            if (ownTry != null && ownTry.media != null) {
                return new MediaOutcome(ownTry.media, null, new ArrayList<>(), true, "", "", displayName(own));
            }
            ownFailure = ownTry == null ? "" : ownTry.failure;
            return new MediaOutcome(null, failureAfterFallback(ownFailure, Failure.NO_LX_SOURCE), new ArrayList<>(), ownAttempted, ownFailure);
        }
        // 升级版77 丁段：洛雪回退段由串行改并行竞速（裁定见 fix_batch_av77_log 丁段——
        // 串行「先成即回」在慢源排前时仍会被挡，与主路同病）。候选集与覆盖优先序逐字
        // 不变、单源预算不碰；甲段语义逐字保留：borrow 行只为胜出借链打一次（from＝
        // 胜出源正名）、borrowedFromFor/failureAfterFallback 与 OWN_FAILED 出口不变。
        // 失败细因各自写入按下标分开的槽位，全败或裁定后按候选原序组装 attempts。
        Attempt[] slots = new Attempt[candidates.size()];
        int[] tryOf = new int[candidates.size()];
        Arrays.fill(tryOf, -1);
        List<Integer> candidateOfTry = new ArrayList<>();
        List<LxResolveRace.Attempt<MusicMedia>> tries = new ArrayList<>();
        // r610：自身 MusicFree 源的尝试排 0 号，和全部洛雪源同场竞速。
        final OwnTry[] ownSlot = new OwnTry[1];
        final java.util.concurrent.Future<OwnTry> ownAwait = ownFuture;
        int ownTryIndex = -1;
        if (ownAwait != null) {
            ownTryIndex = tries.size();
            tries.add(() -> {
                ownSlot[0] = awaitOwn(ownAwait);
                return ownSlot[0] == null ? null : ownSlot[0].media;
            });
        }
        for (int i = 0; i < candidates.size(); i++) {
            MusicSource lx = candidates.get(i);
            // 纪律 (b)：DNS 直败避让窗内暂缓问（不是除名）——槽位先记 AVOIDED_DNS 分层并留避让行。
            if (LxDnsAvoid.shouldSkipNow(lx.getId(), lxId)) {
                long remainSec = (LxDnsAvoid.remainingMsNow(lx.getId(), lxId) + 999) / 1000;
                if (SpiderDebug.isEnabled())
                    SpiderDebug.log(LxPreResolve.TAG, "platform=%s source=%s DNS避让中 跳过本轮 剩余=%ds",
                            lxId, displayName(lx), remainSec);
                slots[i] = new Attempt(displayName(lx), AttemptResult.AVOIDED_DNS, lx.getId());
                continue;
            }
            final int index = i;
            tryOf[i] = tries.size();
            candidateOfTry.add(i);
            tries.add(() -> tryBorrowSource(lx, lxId, song, quality, slots, index, song.getSourceId()));
        }
        // 8 秒硬上限：之前全败时等所有脚本跑完，真机上被一个 57 秒才响应的慢源拖死。
        // 到点慢源仍在后台跑完并记账（耗时会被 latency 账本压到后排），但主链路立即返回。
        LxResolveRace.Result<MusicMedia> race = LxResolveRace.race(tries, MEDIA_RACE_BUDGET_MS);
        if (race.value != null) {
            MusicMedia media = race.value;
            boolean ownWon = race.winnerIndex == ownTryIndex;
            MusicSource lender = ownWon ? own : candidates.get(candidateOfTry.get(race.winnerIndex));
            if (lender != null) MusicSourceLatency.rememberPlatform(lxId, lender.getId());
            // 升级版77 甲段：借链留痕——自身源已失败而回退成功即借链：MediaOutcome
            // 带 borrowedFrom（借出源正名），并打一条 borrow 返回行（只记主机，
            // 不记分享链本体/参数）。自身未失败时 borrowedFrom 恒空、不打行，
            // 直出与 NO_MAPPING 口径都不受污染。
            // r610：自身源若尚未返回就被别的源抢先，不等它——按「没及时给地址」记这一轮，
            // 真实成败由它自己那条线程随后记账。
            OwnTry ownTry = ownSlot[0];
            ownFailure = ownTry != null ? ownTry.failure
                    : (ownAttempted ? "timeout: 自身源未及时返回地址" : "");
            String borrowedFrom = borrowedFromFor(ownFailure, MusicSourceNames.displayNameOf(lender));
            if (!borrowedFrom.isEmpty()) {
                MusicTrace.ret(MusicTrace.currentOp(), "borrow", true, -1,
                        "from=" + borrowedFrom
                                + " host=" + MusicTrace.hostOf(media.getUrl())
                                + " kind=" + MusicTrace.kindOf(song.getSourceId())
                                + " identity=" + (song.getTitle() == null ? "" : song.getTitle())
                                + "/" + (song.getArtist() == null ? "" : song.getArtist()));
            }
            List<Attempt> attempts = new ArrayList<>();
            for (int i = 0; i < slots.length; i++) {
                if (slots[i] == null) continue;
                if (race.value == null || tryOf[i] < 0 || race.finished[tryOf[i]]) attempts.add(slots[i]);
            }
            return new MediaOutcome(media, null, attempts, ownAttempted, ownFailure, borrowedFrom, displayName(lender));
        }
        // 自身源已失败时真实原因优先于回退细因：出口 OWN_FAILED，洛雪 attempts 原样保留备查。
        OwnTry ownTry = ownSlot[0];
        ownFailure = ownTry == null ? "" : ownTry.failure;
        List<Attempt> attempts = new ArrayList<>();
        for (Attempt slot : slots) {
            if (slot != null) attempts.add(slot);
        }
        return new MediaOutcome(null, failureAfterFallback(ownFailure, Failure.LX_FAILED), attempts, ownAttempted, ownFailure, "", "");
    }

    /** 自身 MusicFree 源一次取链的结果（单槽：媒体地址或失败摘要，二者取一）。 */
    private static final class OwnTry {
        MusicMedia media;
        String failure = "";
    }

    /** 自身 MusicFree 源取链的专用线程（守护）：只为让它和洛雪竞速并行，不占竞速线程池。 */
    private static final java.util.concurrent.ExecutorService OWN_EXECUTOR = java.util.concurrent.Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "mf-own-resolve");
        thread.setDaemon(true);
        return thread;
    });

    /** 等自身 MusicFree 源的结果（全败出口与无洛雪候选时必须等到它的真实结论）。 */
    private static OwnTry awaitOwn(java.util.concurrent.Future<OwnTry> future) {
        if (future == null) return null;
        try {
            return future.get(OWN_AWAIT_BUDGET_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            OwnTry out = new OwnTry();
            out.failure = "timeout: 自身源未及时返回地址";
            return out;
        }
    }

    /**
     * 自身 MusicFree 源取链（r610 起在自己的线程跑）：成功清自己的失败计数，
     * 失败记一次（真实原因进 trace）——哪怕这一轮别的源救场成功，自身源的账照记。
     */
    private OwnTry tryOwnMusicFree(MusicSource own, MusicSong song, String quality) {
        OwnTry out = new OwnTry();
        long started = System.currentTimeMillis();
        try {
            MusicMedia media = mfPlugin(own).media(song, quality);
            if (media != null && media.isValid()) {
                out.media = media;
                MusicSourceLatency.record(own.getId(), System.currentTimeMillis() - started, true);
                MusicSourceSetting.clearFailCount(own.getId());
                return out;
            }
            out.failure = "empty: 自身源返回空地址";
        } catch (Exception e) {
            out.failure = ownFailureSummary(e);
        }
        MusicSourceLatency.record(own.getId(), System.currentTimeMillis() - started, false);
        if (!out.failure.isEmpty()) {
            MusicTrace.fail(MusicTrace.currentOp(), "own-resolve",
                    out.failure.startsWith("empty:") ? "empty" : "exception",
                    "kind=" + MusicTrace.kindOf(own.getId())
                            + " source=" + (own.getId() == null ? "" : own.getId())
                            + " title=" + (song.getTitle() == null ? "" : song.getTitle())
                            + " ownFailure=" + out.failure);
            account(own, "", song.getSourceId(), false, out.failure.startsWith("empty:") ? AttemptResult.EMPTY : AttemptResult.ERROR);
        }
        return out;
    }

    /**
     * 源健康度记账（单源口径，r610）：每个源只对自己的结果负责——自己取到地址才清零，
     * 自己失败就记一次，哪怕这一轮别的源救场成功（旧逻辑「只要有人救场就清零」，
     * 坏源永远到不了 10 次，所以「当前音源不可用」天天见）。
     * 不记的情况：DNS 避让只是暂缓、不是新败；不覆盖该平台、又被拉来碰运气的洛雪脚本，
     * 它给不出这首歌的地址不算它坏（只有歌曲自身源例外——自家搜出来的歌自家放不了，就是它的问题）。
     */
    private void account(MusicSource source, String lxId, String ownId, boolean ok, AttemptResult result) {
        if (source == null || source.getId() == null || source.getId().isEmpty()) return;
        if (ok) {
            MusicSourceSetting.clearFailCount(source.getId());
            return;
        }
        if (result == null || result == AttemptResult.AVOIDED_DNS) return;
        boolean isOwn = source.getId().equals(ownId);
        if (!isOwn && source.isLx() && !source.coversPlatform(lxId)) return;
        MusicSourceSetting.recordFail(source.getId(), wordOf(result));
    }

    /** 健康度用的失败短语（进源管理页的停用原因，不带原始异常文本）。 */
    static String wordOf(AttemptResult result) {
        if (result == null) return "取地址失败";
        switch (result) {
            case LOAD_FAILED:
                return "脚本没能加载";
            case TIMEOUT:
                return "取地址超时";
            case ERROR:
                return "取地址出错";
            case AUTH_REJECTED:
                return "被后端拒绝";
            default:
                return "没给到播放地址";
        }
    }

    /**
     * 借链路单个洛雪源的一次并行尝试（升级版77 丁段）：成功返回脚本地址（此路不做
     * 预解析，与串行时代一致），未成返回 null 并把失败分层写入 slots[index]
     * （每下标只有一个写者）。分层口径与串行时代逐字一致；DNS 直败额外记避让。
     * 各源脚本实例独立（lxCache 按源 id 分开），尝试之间不共享可变状态。
     * r610：成败在此就地记账——裁定后迟到的失败也要算，否则「慢到超时」的坏源永远记不上。
     */
    private MusicMedia tryBorrowSource(MusicSource lx, String lxId, MusicSong song, String quality,
                                       Attempt[] slots, int index, String ownId) {
        LxScript script = lxScript(lx);
        long started = System.currentTimeMillis();
        try {
            script.ensureLoaded();
        } catch (Exception e) {
            if (LxDnsAvoid.isDnsFailure(e)) LxDnsAvoid.recordDnsFailureNow(lx.getId(), lxId);
            AttemptResult result = isTimeout(e) ? AttemptResult.TIMEOUT : AttemptResult.LOAD_FAILED;
            slots[index] = new Attempt(displayName(lx), result, lx.getId());
            MusicSourceLatency.record(lx.getId(), System.currentTimeMillis() - started, false);
            account(lx, lxId, ownId, false, result);
            return null;
        }
        try {
            List<String> qualitys = script.qualitysOf(lxId);
            String lxType = qualitys.isEmpty() ? MusicQuality.toLxType(quality) : MusicQuality.pickLxType(quality, qualitys);
            if (lxType == null) {
                slots[index] = new Attempt(displayName(lx), AttemptResult.EMPTY, lx.getId());
                return null;
            }
            MusicMedia media = script.resolveUrl(lxId, song, lxType);
            long elapsed = System.currentTimeMillis() - started;
            if (media != null && media.isValid()) {
                MusicSourceLatency.record(lx.getId(), elapsed, true);
                account(lx, lxId, ownId, true, null);
                return media;
            }
            slots[index] = new Attempt(displayName(lx), AttemptResult.EMPTY, lx.getId());
            MusicSourceLatency.record(lx.getId(), elapsed, false);
            account(lx, lxId, ownId, false, AttemptResult.EMPTY);
            return null;
        } catch (Exception e) {
            if (LxDnsAvoid.isDnsFailure(e)) LxDnsAvoid.recordDnsFailureNow(lx.getId(), lxId);
            AttemptResult result = isTimeout(e) ? AttemptResult.TIMEOUT : AttemptResult.ERROR;
            slots[index] = new Attempt(displayName(lx), result, lx.getId());
            MusicSourceLatency.record(lx.getId(), System.currentTimeMillis() - started, false);
            account(lx, lxId, ownId, false, result);
            return null;
        }
    }

    /**
     * 借链来源判定（纯函数，升级版77 甲段）：自身源取链失败（ownFailure 非空）且洛雪
     * 回退成功时，这次成功是「借链」，来源记借出源正名；自身未失败（直出或未尝试）
     * 恒返回空串——借链留痕只许出现在真借链上，不许污染自身成功与 NO_MAPPING 口径。
     */
    static String borrowedFromFor(String ownFailure, String lenderName) {
        if (ownFailure == null || ownFailure.isEmpty()) return "";
        return lenderName == null ? "" : lenderName;
    }

    /**
     * 回退全败时的出口大类（纯函数，升级版77 甲段）：自身源已失败时恒 OWN_FAILED
     * （76 乙段口径：真实原因优先，回退细因不许顶替）；自身未失败时回退细因原样
     * （NO_MAPPING/NO_LX_SOURCE/LX_FAILED）。mediaDetailed 三处回退失败出口共用。
     */
    static Failure failureAfterFallback(String ownFailure, Failure fallback) {
        return ownFailure != null && !ownFailure.isEmpty() ? Failure.OWN_FAILED : fallback;
    }

    /**
     * 自身源失败原因摘要（纯函数，升级版76 乙段）：异常类名＋消息，消息单行化
     * （换行/回车折空格）并截断至 120 字，保证进 trace 一行不破版；
     * 无消息只给类名，null 给空串。与 trace 的 ownFailure= 同文。
     */
    static String ownFailureSummary(Throwable e) {
        if (e == null) return "";
        String name = e.getClass().getSimpleName();
        String message = e.getMessage();
        if (message == null || message.trim().isEmpty()) return name;
        String oneLine = message.replace('\n', ' ').replace('\r', ' ').trim();
        if (oneLine.length() > 120) oneLine = oneLine.substring(0, 120);
        return name + ": " + oneLine;
    }

    /** 超时类异常判定：异常类名或链上信息含 timeout（宿主 30 秒预算、OkHttp 超时均属此类）。 */
    static boolean isTimeout(Throwable e) {
        for (int i = 0; i < 6 && e != null; i++) {
            String name = e.getClass().getSimpleName().toLowerCase();
            if (name.contains("timeout")) return true;
            String message = e.getMessage();
            if (message != null) {
                String lower = message.toLowerCase();
                if (lower.contains("timeout") || lower.contains("timed out")) return true;
            }
            e = e.getCause();
        }
        return false;
    }

    private String displayName(MusicSource source) {
        String name = source.getName();
        if (name != null && !name.isEmpty()) return name;
        return source.getId() == null ? "" : source.getId();
    }

    /** 取歌词：自身源优先，洛雪回退；全部失败返回空串。 */
    public String lyric(List<MusicSource> sources, MusicSong song) {
        MusicSource own = MusicSourceStore.find(sources, song.getSourceId());
        if (own != null && own.isEnabled() && own.isMusicFree()) {
            try {
                String lyric = mfPlugin(own).lyric(song);
                if (lyric != null && !lyric.isEmpty()) return lyric;
            } catch (Exception e) {
                // 升级版76 乙段（相邻解析路同口径）：自身源取词失败不许静默——记 trace 后再走洛雪回退。
                String ownFailure = ownFailureSummary(e);
                MusicTrace.fail(MusicTrace.currentOp(), "own-lyric", "exception",
                        "kind=" + MusicTrace.kindOf(own.getId())
                                + " source=" + (own.getId() == null ? "" : own.getId())
                                + " ownFailure=" + ownFailure);
            }
        }
        String lxId = MusicPlatform.isLxId(song.getPlatform()) ? song.getPlatform() : MusicPlatform.toLxId(song.getPlatform());
        if (lxId.isEmpty()) return "";
        syncLxPlatforms(sources);
        for (MusicSource lx : MusicSourceStore.enabledLx(sources, lxId)) {
            try {
                String lyric = lxScript(lx).lyric(lxId, song);
                if (lyric != null && !lyric.isEmpty()) return lyric;
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    /**
     * 取播放地址失败后的跨源兜底：拿歌名（+歌手）去其它启用的 MusicFree 源搜同名歌，
     * 命中就取它的播放地址。自身源已在 mediaDetailed 里试过并失败，这里只试「别的源」，
     * 避免重复与递归。逐个源串行尝试，任一成功即返回（结果含来源源信息，便于上层展示）。
     */
    public MediaOutcome resolveWithFallback(List<MusicSource> sources, MusicSong song, String quality) {
        // 先走常规：自身源优先 + 洛雪回退
        MediaOutcome first = mediaDetailed(sources, song, quality);
        if (first.isSuccess()) return first;
        return borrowFromMusicFree(sources, song, quality, first);
    }

    /**
     * 只做跨源兜底（r610）：媒体解析（mediaDetailed）已经做过并失败时直接调这一口，
     * 不再把整轮解析重跑一遍——旧实现在这里重跑，同一批脚本被白白问两次。
     */
    public MediaOutcome borrowFromMusicFree(List<MusicSource> sources, MusicSong song, String quality, MediaOutcome first) {
        String ownId = song.getSourceId();
        for (MusicSource source : MusicSourceStore.enabledOfKind(sources, MusicSource.KIND_MUSICFREE)) {
            MediaOutcome borrowed = borrowFromOne(source, song, quality, first, ownId);
            if (borrowed.isSuccess()) return borrowed;
        }
        return first;
    }

    /**
     * 单个 MusicFree 源借链：搜同名歌 → 取该候选播放地址；成功返回带地址的 outcome，
     * 否则原样返回 first。供上层并行借链（每个源一个任务）与串行旧路径共用。
     */
    public MediaOutcome borrowFromOne(MusicSource source, MusicSong song, String quality, MediaOutcome first, String ownId) {
        if (source == null || !source.isEnabled() || !source.isMusicFree()) return first;
        if (source.getId() != null && source.getId().equals(ownId)) return first; // 跳过自身源
        String keyword = fallbackKeyword(song);
        if (keyword.isEmpty()) return first;
        long started = System.currentTimeMillis();
        boolean ok = false;
        try {
            SearchResult r = searchOne(source, keyword);
            if (!r.errors.isEmpty()) {
                // 健康：搜都搜不出来的源记一次（能借到链的源在下面清零）
                String err = r.errors.get(source.getId());
                MusicSourceSetting.recordFail(source.getId(), "搜不到歌：" + (err == null ? "" : err));
            }
            if (r.songs.isEmpty()) return first;
            for (MusicSong candidate : r.songs) {
                if (candidate.getSourceId() == null || !candidate.getSourceId().equals(source.getId())) continue;
                try {
                    MusicMedia media = mfPlugin(source).media(candidate, pickMfQuality(candidate, quality));
                    if (media != null && media.isValid()) {
                        // 成功：借用该源的地址；borrowedFrom 记借出源正名
                        String lenderName = MusicSourceNames.displayNameOf(source);
                        ok = true;
                        MusicSourceSetting.clearFailCount(source.getId());
                        return new MediaOutcome(media, null, first.attempts, first.ownAttempted, first.ownFailure, lenderName, lenderName);
                    }
                } catch (Exception ignored) {
                }
            }
            return first;
        } finally {
            MusicSourceLatency.record(source.getId(), System.currentTimeMillis() - started, ok);
        }
    }

    /** 跨源搜索关键词：优先「歌手 歌名」，无歌手则歌名。 */
    private String fallbackKeyword(MusicSong song) {
        String title = song.getTitle() == null ? "" : song.getTitle().trim();
        String artist = song.getArtist() == null ? "" : song.getArtist().trim();
        if (title.isEmpty()) return "";
        return artist.isEmpty() ? title : artist + " " + title;
    }

    /**
     * 取歌词失败后的跨源兜底：自身源与洛雪都没词时，用歌名（+歌手）去其它启用的
     * MusicFree 源搜同名歌再取其歌词。与 lyric 同进程内调用，避免递归（只试别的源）。
     */
    public String lyricWithFallback(List<MusicSource> sources, MusicSong song) {
        String first = lyric(sources, song);
        if (first != null && !first.isEmpty()) return first;

        String keyword = fallbackKeyword(song);
        if (keyword.isEmpty()) return "";
        String ownId = song.getSourceId();

        for (MusicSource source : MusicSourceStore.enabledOfKind(sources, MusicSource.KIND_MUSICFREE)) {
            if (source.getId() != null && source.getId().equals(ownId)) continue;
            SearchResult r = searchOne(source, keyword);
            if (r.songs.isEmpty()) continue;
            for (MusicSong candidate : r.songs) {
                if (candidate.getSourceId() == null || !candidate.getSourceId().equals(source.getId())) continue;
                try {
                    String lyric = mfPlugin(source).lyric(candidate);
                    if (lyric != null && !lyric.isEmpty()) return lyric;
                } catch (Exception ignored) {
                }
            }
        }
        return "";
    }

    /** 拉订阅 plugins.json，返回插件条目列表（网络失败抛异常，调用方提示）。 */
    public List<SubscriptionPlugin> fetchSubscription(String subscriptionUrl) throws Exception {
        String body = httpGet(subscriptionUrl);
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonArray plugins = root.has("plugins") && root.get("plugins").isJsonArray() ? root.getAsJsonArray("plugins") : new JsonArray();
        List<SubscriptionPlugin> result = new ArrayList<>();
        for (JsonElement element : plugins) {
            if (!element.isJsonObject()) continue;
            JsonObject obj = element.getAsJsonObject();
            SubscriptionPlugin plugin = new SubscriptionPlugin();
            plugin.name = obj.has("name") ? obj.get("name").getAsString() : "";
            plugin.url = obj.has("url") ? obj.get("url").getAsString() : "";
            plugin.version = obj.has("version") ? obj.get("version").getAsString() : "";
            if (!plugin.url.isEmpty()) result.add(plugin);
        }
        return result;
    }

    /** 下载单个插件代码（网络失败抛异常）。 */
    public String downloadCode(String url) throws Exception {
        return httpGet(url);
    }

    private String httpGet(String url) throws Exception {
        // r428：jsdelivr 主域在部分网络（含移动网络）下会被重置（SocketException: Connection reset），
        // 首次失败后自动改用镜像域重试——否则插件/洛雪源链接永远导入失败。
        Exception last = null;
        java.util.List<String> candidates = downloadCandidates(url);
        for (int i = 0; i < candidates.size(); i++) {
            String candidate = candidates.get(i);
            // r428：原域 15s；镜像用更短超时（10s），避免 4 个候选叠加成 60s 空等
            int timeout = i == 0 ? 15000 : 10000;
            try {
                Request request = new Request.Builder().url(candidate).get().build();
                try (Response res = OkHttp.client(timeout).newCall(request).execute()) {
                    if (!res.isSuccessful() || res.body() == null) throw new Exception("HTTP " + res.code());
                    String body = res.body().string();
                    if (!candidate.equals(url)) {
                        com.github.catvod.crawler.DebugLogStore.add("music", "[r428] 原域失败已改用镜像：" + candidate);
                    }
                    return body;
                }
            } catch (Exception e) {
                last = e;
                com.github.catvod.crawler.DebugLogStore.add("music", "[r428] 下载失败(" + candidate + ")：" + e);
            }
        }
        throw last == null ? new Exception("下载失败") : last;
    }

    /** r428：下载候选地址——jsdelivr 主域在前，失败后依次尝试可用镜像域。 */
    private static java.util.List<String> downloadCandidates(String url) {
        java.util.List<String> out = new java.util.ArrayList<>();
        out.add(url);
        if (url != null && url.contains("cdn.jsdelivr.net")) {
            out.add(url.replace("cdn.jsdelivr.net", "fastly.jsdelivr.net"));
            out.add(url.replace("cdn.jsdelivr.net", "gcore.jsdelivr.net"));
            out.add(url.replace("cdn.jsdelivr.net", "cdn.jsdelivr.net.cn"));
        }
        return out;
    }

    private synchronized MusicFreePlugin mfPlugin(MusicSource source) {
        MusicFreePlugin plugin = mfCache.get(source.getId());
        // 升级版75：刷新改了代码后旧宿主仍按旧代码跑（盘点 C R-LX-2 在 MF 的同款），
        // 同 id 但代码变了即重建宿主；代码不变复用缓存。
        if (plugin != null && plugin.getSource() != null) {
            String oldCode = plugin.getSource().getCode();
            String newCode = source.getCode();
            if ((oldCode == null && newCode != null) || (oldCode != null && !oldCode.equals(newCode))) {
                plugin.destroy();
                mfCache.remove(source.getId());
                plugin = null;
            }
        }
        if (plugin == null) {
            plugin = new MusicFreePlugin(source);
            mfCache.put(source.getId(), plugin);
        }
        return plugin;
    }

    /**
     * 取地址/歌词前刷新各洛雪源的覆盖平台：脚本的 inited 可能在加载后才到
     * （野草的 inited 来自加载后才完成的 urlinfo 请求），不刷新则覆盖判定用的是旧的空平台。
     * 加载失败的源跳过，不中断其它源。
     */
    private void syncLxPlatforms(List<MusicSource> sources) {
        if (sources == null) return;
        for (MusicSource source : sources) {
            if (!source.isLx() || !source.isEnabled()) continue;
            // r611：只同步**已加载**的脚本。旧实现在这里对全部源逐个 ensureLoaded()，
            // 用户导了 38 个源时，每次点歌先串行建 38 个 QuickJS，几十秒就没了。
            // 未加载的源由竞速里的 resolveUrl 自己加载（各源并行），不需要在这里排队。
            LxScript script = lxCache.get(source.getId());
            if (script == null || !script.isLoaded()) continue;
            try {
                script.syncPlatform();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 复用已加载的洛雪脚本宿主（同一源只加载一次）：播放页取地址/音质也走这里，
     * 避免每次都新建 LxScript + ensureLoaded（QuickJS 全量加载是切歌慢、连点卡顿的主因）。
     */
    public synchronized LxScript scriptFor(MusicSource source) {
        return lxScript(source);
    }

    private synchronized LxScript lxScript(MusicSource source) {
        LxScript script = lxCache.get(source.getId());
        if (script == null) {
            script = new LxScript(source);
            lxCache.put(source.getId(), script);
        }
        return script;
    }

    private String pickMfQuality(MusicSong song, String quality) {
        if (quality != null && !quality.isEmpty()) return quality;
        if (song.getQualities() != null && song.getQualities().contains(MusicQuality.MF_STANDARD)) return MusicQuality.MF_STANDARD;
        if (song.getQualities() != null && !song.getQualities().isEmpty()) return song.getQualities().get(0);
        return MusicQuality.MF_STANDARD;
    }

    /** 榜单分组卡片（源有 getTopLists 才返回内容，否则空表；失败抛给调用方记人话错误）。 */
    public List<MusicTopList> topLists(MusicSource source) throws Exception {
        return mfPlugin(source).topLists();
    }

    /** 榜单详情歌曲（卡片原始 JSON 原样回传；失败抛给调用方记人话错误）。 */
    public List<MusicSong> topListDetail(MusicSource source, MusicTopList top) throws Exception {
        List<MusicSong> songs = mfPlugin(source).topListDetail(top);
        return songs;
    }

    /** 源失败原因只记人话（页面上不再出现原始英文报错文本；原始信息仅留日志）。 */
    private String shortMessage(Exception e) {
        return MusicErrorText.toHuman(e);
    }
}
