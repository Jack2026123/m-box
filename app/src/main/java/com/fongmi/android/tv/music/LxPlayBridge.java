package com.fongmi.android.tv.music;

import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 洛雪解析桥（升级版65）：把启用中的洛雪源接到现行播放链上。
 * 歌曲（平台＋原生编号＋音质）→ 按序试启用源换链：歌曲所属席位源优先，其余按 v45 去门槛口径
 * （声明覆盖该平台的排前、其余启用源也参与，成败由脚本自身决定，单个失败只跳过该源）。
 * 失败分层沿用 MusicRepository.MediaOutcome 的既有口径（人话 notice 现成），不另造一套。
 * 脚本实例按源 id+代码指纹缓存，源被改/删后自动失效；所有方法必须在后台线程调用（含 JS 执行与网络）。
 */
public class LxPlayBridge {

    private static final Map<String, LxScript> CACHE = new LinkedHashMap<>();

    private LxPlayBridge() {
    }

    /** 配置变更后调用：丢弃全部已加载脚本（下次解析按新配置重载）；DNS 避让表一并全清（升级版77 丁段：手动刷新即解除避让）。 */
    public static synchronized void refresh() {
        for (LxScript script : CACHE.values()) script.destroy();
        CACHE.clear();
        LxDnsAvoid.clearAll();
    }

    private static synchronized LxScript script(MusicSource source) {
        String key = source.getId() + "|" + (source.getCode() == null ? 0 : source.getCode().hashCode());
        LxScript script = CACHE.get(key);
        if (script == null) {
            script = new LxScript(source);
            CACHE.put(key, script);
        }
        return script;
    }

    /** 解析顺序（纯逻辑，可单测）：席位源在最前，其余启用洛雪源按覆盖优先（MusicSourceStore.enabledLx 口径）。 */
    public static List<MusicSource> orderedCandidates(List<MusicSource> sources, MusicSong song) {
        List<MusicSource> ordered = MusicSourceStore.enabledLx(sources, song.getPlatform());
        MusicSource seat = MusicSourceStore.find(sources, song.getSourceId());
        if (seat != null && seat.isLx() && seat.isEnabled()) {
            ordered.remove(seat);
            ordered.add(0, seat);
        }
        return ordered;
    }

    /**
     * 为一首歌挑音质档（纯逻辑，可单测）：
     * 候选 = 歌曲自带档位 ∩ 脚本声明档位（脚本未声明时用歌曲档位，歌曲也没有时用脚本档位，都空则 128k 保底）；
     * 先按全局偏好（存的是档名字符串，MusicQualityPref 的同名/就近口径对 128k/320k/flac/24bit 同样认）挑，
     * 没偏好或挑不到时取不高于 320k 的最高档，再没有取最低档。
     */
    public static String pickType(MusicSong song, List<String> scriptQualitys, String preferredFlagName) {
        List<String> songTypes = song.getQualities() == null ? new ArrayList<>() : song.getQualities();
        List<String> candidates = new ArrayList<>();
        if (scriptQualitys != null && !scriptQualitys.isEmpty()) {
            for (String type : songTypes) {
                if (scriptQualitys.contains(type)) candidates.add(type);
            }
            if (candidates.isEmpty()) candidates.addAll(scriptQualitys);
        } else {
            candidates.addAll(songTypes);
        }
        if (candidates.isEmpty()) return "128k";
        String picked = MusicQualityPref.resolve(preferredFlagName, candidates);
        if (picked != null) return picked;
        String best = null;
        int bestRank = -1;
        int cap = MusicQuality.rankOf("320k");
        for (String type : candidates) {
            int rank = MusicQuality.rankOf(type);
            if (rank <= cap && rank > bestRank) {
                best = type;
                bestRank = rank;
            }
        }
        if (best != null) return best;
        String lowest = candidates.get(0);
        for (String type : candidates) {
            if (MusicQuality.rankOf(type) < MusicQuality.rankOf(lowest)) lowest = type;
        }
        return lowest;
    }

    /** 取播放地址：成功返回带 url+headers 的 MediaOutcome，失败带分层原因（notice() 是人话）。 */
    public static MusicRepository.MediaOutcome resolve(MusicSong song) {
        List<MusicSource> sources = MusicSourceSetting.getSources();
        List<MusicSource> candidates = orderedCandidates(sources, song);
        if (song.getPlatform() == null || song.getPlatform().isEmpty()) {
            return new MusicRepository.MediaOutcome(null, MusicRepository.Failure.NO_MAPPING, new ArrayList<>(), false);
        }
        if (candidates.isEmpty()) {
            return new MusicRepository.MediaOutcome(null, MusicRepository.Failure.NO_LX_SOURCE, new ArrayList<>(), false);
        }
        String preferred = InterfaceMusicStore.getMusicQualityPref();
        long totalStart = System.currentTimeMillis();
        // 升级版77 丁段：串行逐源改并行竞速（纪律 (a) 先成先出声）——候选集合与排序
        // 逐字不变、单源分段预算（JS 30s/HTTP 15s/预解析 15s）一概不碰，只改等待的
        // 组织方式：整轮由最快成功源封顶，慢源迟到结果作废（其日志即留痕），不打断、
        // 不跳过（避让窗外）任何候选。失败细因各自写入按下标分开的槽位，全败或裁定后
        // 按候选原序组装 attempts（成功时只含胜出前已完成的失败，与串行先成即回同理）。
        MusicRepository.Attempt[] slots = new MusicRepository.Attempt[candidates.size()];
        int[] tryOf = new int[candidates.size()];
        Arrays.fill(tryOf, -1);
        List<LxResolveRace.Attempt<MusicMedia>> tries = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            MusicSource lx = candidates.get(i);
            // 纪律 (b)：DNS 直败避让窗内暂缓问（不是除名）——槽位先记 AVOIDED_DNS 分层并留避让行。
            if (LxDnsAvoid.shouldSkipNow(lx.getId(), song.getPlatform())) {
                long remainSec = (LxDnsAvoid.remainingMsNow(lx.getId(), song.getPlatform()) + 999) / 1000;
                if (SpiderDebug.isEnabled())
                    SpiderDebug.log(LxPreResolve.TAG, "platform=%s source=%s DNS避让中 跳过本轮 剩余=%ds",
                            song.getPlatform(), displayName(lx), remainSec);
                slots[i] = new MusicRepository.Attempt(displayName(lx), MusicRepository.AttemptResult.AVOIDED_DNS);
                continue;
            }
            final int index = i;
            tryOf[i] = tries.size();
            tries.add(() -> tryResolveSource(song, lx, preferred, totalStart, slots, index));
        }
        LxResolveRace.Result<MusicMedia> race = LxResolveRace.race(tries);
        List<MusicRepository.Attempt> attempts = new ArrayList<>();
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] == null) continue;
            // 避让槽位（tryOf<0）本就是已定格的记录；竞速槽位只收裁定前已完成的（全败时全部完成）。
            if (race.value == null || tryOf[i] < 0 || race.finished[tryOf[i]]) attempts.add(slots[i]);
        }
        if (race.value != null) {
            return new MusicRepository.MediaOutcome(race.value, null, attempts, false);
        }
        if (SpiderDebug.isEnabled())
            SpiderDebug.log(LxPreResolve.TAG, "platform=%s 全部源换链失败 总耗时=%dms", song.getPlatform(), System.currentTimeMillis() - totalStart);
        return new MusicRepository.MediaOutcome(null, MusicRepository.Failure.LX_FAILED, attempts, false);
    }

    /**
     * 单个洛雪源的一次并行尝试（升级版77 丁段）：成功返回可用地址，未成返回 null 并把
     * 失败分层写入 slots[index]（每下标只有一个写者，与竞速器的完成标记有 Future 的
     * happens-before 保证）。日志与分层口径与串行时代逐字一致；DNS 直败额外记避让。
     * 本方法只动本源的脚本实例（各源宿主独立），不共享可变状态。
     */
    private static MusicMedia tryResolveSource(MusicSong song, MusicSource lx, String preferred, long totalStart,
                                               MusicRepository.Attempt[] slots, int index) {
        LxScript script = script(lx);
        // 升级版66 第 8 条：逐源耗时入 lx-resolve 日志（脚本加载/单源换链分开记），真机慢在哪段一眼可见。
        long loadStart = System.currentTimeMillis();
        try {
            script.ensureLoaded();
            script.syncPlatform();
        } catch (Exception e) {
            if (SpiderDebug.isEnabled())
                SpiderDebug.log(LxPreResolve.TAG, "platform=%s source=%s 脚本加载失败 耗时=%dms error=%s",
                        song.getPlatform(), displayName(lx), System.currentTimeMillis() - loadStart, e.getMessage());
            if (LxDnsAvoid.isDnsFailure(e)) LxDnsAvoid.recordDnsFailureNow(lx.getId(), song.getPlatform());
            slots[index] = new MusicRepository.Attempt(displayName(lx),
                    MusicRepository.isTimeout(e) ? MusicRepository.AttemptResult.TIMEOUT : MusicRepository.AttemptResult.LOAD_FAILED);
            return null;
        }
        long loadMs = System.currentTimeMillis() - loadStart;
        long resolveStart = System.currentTimeMillis();
        try {
            String type = pickType(song, script.qualitysOf(song.getPlatform()), preferred);
            MusicMedia media = script.resolveUrl(song.getPlatform(), song, type);
            long resolveMs = System.currentTimeMillis() - resolveStart;
            if (media != null && media.isValid()) {
                if (SpiderDebug.isEnabled())
                    SpiderDebug.log(LxPreResolve.TAG, "platform=%s source=%s 换链成功 加载=%dms 换链=%dms 总耗时=%dms",
                            song.getPlatform(), displayName(lx), loadMs, resolveMs, System.currentTimeMillis() - totalStart);
                // 升级版66 第 1 条：中转端点在桥内预解析真链（探不到保留原址，绝不判死刑）。
                LxPreResolve.Probe probe = LxPreResolve.preResolveDetailed(song.getPlatform(), media);
                // 升级版67 第 4 条：终点明回授权类拒绝＝这个源对这类歌已经关门，地址给播放器
                // 也只会换来笼统报错；把事实记进 attempts 并续试下一个源，全军覆没时由
                // MediaOutcome.notice 如实呈报「源后端拒绝（未授权客户端）」。普通探不到
                // （超时/网页/不明类型）仍按 66 口径保留原址交播放器，不在此列。
                if (probe.isAuthRefused()) {
                    if (SpiderDebug.isEnabled())
                        SpiderDebug.log(LxPreResolve.TAG, "platform=%s source=%s 授权拒绝 msg=%s",
                                song.getPlatform(), displayName(lx), probe.authRefusal);
                    slots[index] = new MusicRepository.Attempt(displayName(lx), MusicRepository.AttemptResult.AUTH_REJECTED);
                    return null;
                }
                return probe.media;
            }
            if (SpiderDebug.isEnabled())
                SpiderDebug.log(LxPreResolve.TAG, "platform=%s source=%s 换链空结果 加载=%dms 换链=%dms",
                        song.getPlatform(), displayName(lx), loadMs, resolveMs);
            slots[index] = new MusicRepository.Attempt(displayName(lx), MusicRepository.AttemptResult.EMPTY);
            return null;
        } catch (Exception e) {
            if (SpiderDebug.isEnabled())
                SpiderDebug.log(LxPreResolve.TAG, "platform=%s source=%s 换链失败 加载=%dms 换链=%dms error=%s",
                        song.getPlatform(), displayName(lx), loadMs, System.currentTimeMillis() - resolveStart, e.getMessage());
            if (LxDnsAvoid.isDnsFailure(e)) LxDnsAvoid.recordDnsFailureNow(lx.getId(), song.getPlatform());
            slots[index] = new MusicRepository.Attempt(displayName(lx),
                    MusicRepository.isTimeout(e) ? MusicRepository.AttemptResult.TIMEOUT : MusicRepository.AttemptResult.ERROR);
            return null;
        }
    }

    /** 取歌词：席位源优先、其余启用源随后，第一个给非空者胜（脚本没歌词动作就走现有关键词歌词链兜底，这里不强求）。 */
    public static String lyric(MusicSong song) {
        for (MusicSource lx : orderedCandidates(MusicSourceSetting.getSources(), song)) {
            try {
                String lyric = script(lx).lyric(song.getPlatform(), song);
                if (lyric != null && !lyric.isEmpty()) return lyric;
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    /** 取封面（脚本 pic 动作）：搜索没带封面的平台（kw/kg）靠它补；失败返回空串，调用方用占位。 */
    public static String pic(MusicSong song) {
        for (MusicSource lx : orderedCandidates(MusicSourceSetting.getSources(), song)) {
            try {
                String pic = script(lx).pic(song.getPlatform(), song);
                if (pic != null && !pic.isEmpty()) return pic;
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    private static String displayName(MusicSource source) {
        String name = source.getName();
        if (name != null && !name.isEmpty()) return name;
        return source.getId() == null ? "" : source.getId();
    }
}
