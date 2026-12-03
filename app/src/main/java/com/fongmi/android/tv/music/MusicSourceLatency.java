package com.fongmi.android.tv.music;

import com.github.catvod.utils.Prefers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 音源「速度进化」账本（r611）：每次取链都记下每个源自己花了多久，成功/失败都记；
 * 用指数加权平均（新样本权重更大）保存，播放得越多，快的源越靠前。
 *
 * 只记耗时，不改源表本身（用户的手工顺序不丢）；媒体竞速与音源管理页都按这份分数排。
 * 新导入的源用「乐观初始分」，一定有机会被试到；失败次数按 MusicSourceSetting 的
 * 连续失败账再加罚分，坏源自然沉底（连续 10 次失败仍会被自动停用）。
 */
public final class MusicSourceLatency {

    private static final String KEY_LATENCY = "music_source_latency";

    /** 同一平台上次真正给出地址的源：下次先问它，避免每次都从全量源里重新海选。 */
    private static final String KEY_PLATFORM_BEST_PREFIX = "music_platform_best_";

    /** 没测过的源按这个分数排（比慢源靠前、比已知快源靠后），保证新源有机会。 */
    private static final long UNMEASURED_MS = 2000L;

    /** 每次失败加的罚分（连续失败越多越靠后；成功会清掉那本账，分数随之恢复）。 */
    private static final long FAIL_PENALTY_MS = 2000L;

    /** 体检没过的源额外后排（体检只验加载/连通，不代表取链一定行，所以罚分比连续失败轻）。 */
    private static final long PROBE_PENALTY_MS = 8000L;

    /** 单次样本上限，避免某次超长等待把分数永久拉坏。 */
    private static final long SAMPLE_CAP_MS = 30_000L;

    private static final class Stat {
        long ewmaMs;
        int samples;
        boolean probeBad;
    }

    private MusicSourceLatency() {
    }

    private static Map<String, Stat> read() {
        Map<String, Stat> out = new LinkedHashMap<>();
        String json = Prefers.getString(KEY_LATENCY, "{}");
        try {
            com.google.gson.JsonObject obj = com.google.gson.JsonParser.parseString(json == null ? "{}" : json).getAsJsonObject();
            for (String key : obj.keySet()) {
                com.google.gson.JsonElement value = obj.get(key);
                if (!value.isJsonObject()) continue;
                com.google.gson.JsonObject one = value.getAsJsonObject();
                Stat stat = new Stat();
                stat.ewmaMs = one.has("ms") ? one.get("ms").getAsLong() : 0;
                stat.samples = one.has("n") ? one.get("n").getAsInt() : 0;
                stat.probeBad = one.has("bad") && one.get("bad").getAsBoolean();
                out.put(key, stat);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void write(Map<String, Stat> stats) {
        com.google.gson.JsonObject obj = new com.google.gson.JsonObject();
        for (Map.Entry<String, Stat> entry : stats.entrySet()) {
            com.google.gson.JsonObject one = new com.google.gson.JsonObject();
            one.addProperty("ms", entry.getValue().ewmaMs);
            one.addProperty("n", entry.getValue().samples);
            one.addProperty("bad", entry.getValue().probeBad);
            obj.add(entry.getKey(), one);
        }
        Prefers.put(KEY_LATENCY, obj.toString());
    }

    /** 记一次实际耗时。失败也记（说明它确实等了这么久才失败）；失败罚分由 score() 按失败账现算。 */
    public static synchronized void record(String sourceId, long elapsedMs, boolean success) {
        if (sourceId == null || sourceId.isEmpty()) return;
        long sample = Math.max(0, Math.min(SAMPLE_CAP_MS, elapsedMs));
        Map<String, Stat> stats = read();
        Stat stat = stats.get(sourceId);
        if (stat == null) {
            stat = new Stat();
            stat.ewmaMs = sample;
            stats.put(sourceId, stat);
        } else if (stat.samples <= 0) {
            stat.ewmaMs = sample;
        } else {
            // alpha≈0.25：既跟得上源的变化，也不会被一次网络抖动带偏
            stat.ewmaMs = stat.ewmaMs + (sample - stat.ewmaMs) / 4;
        }
        stat.samples++;
        write(stats);
    }

    /** 记一次体检结论：没过的源排序时后排，重新体检过了就撤销罚分。 */
    public static synchronized void markProbe(String sourceId, boolean ok) {
        if (sourceId == null || sourceId.isEmpty()) return;
        Map<String, Stat> stats = read();
        Stat stat = stats.get(sourceId);
        if (stat == null) {
            stat = new Stat();
            stat.ewmaMs = ok ? 0 : UNMEASURED_MS;
            stats.put(sourceId, stat);
        }
        stat.probeBad = !ok;
        write(stats);
    }

    /** 平均耗时（毫秒）；没测过返回 0。 */
    public static synchronized long averageMs(String sourceId) {
        if (sourceId == null || sourceId.isEmpty()) return 0;
        Stat stat = read().get(sourceId);
        return stat == null || stat.samples <= 0 ? 0 : stat.ewmaMs;
    }

    /** 记住某平台最近一次真正出地址的源（成功才记，失败源不会被固化成首选）。 */
    public static synchronized void rememberPlatform(String platform, String sourceId) {
        if (platform == null || platform.trim().isEmpty() || sourceId == null || sourceId.isEmpty()) return;
        Prefers.put(KEY_PLATFORM_BEST_PREFIX + platform.trim(), sourceId);
    }

    /** 某平台上次成功的源 id；没记过返回空串。 */
    public static synchronized String preferredSource(String platform) {
        if (platform == null || platform.trim().isEmpty()) return "";
        String id = Prefers.getString(KEY_PLATFORM_BEST_PREFIX + platform.trim(), "");
        return id == null ? "" : id;
    }

    /** 按速度给源排序（稳定排序，不改原表；相同分数保持用户原来的顺序）。 */
    public static synchronized List<MusicSource> fastestFirst(List<MusicSource> sources) {
        List<MusicSource> out = new ArrayList<>();
        if (sources == null) return out;
        out.addAll(sources);
        final Map<String, Stat> stats = read();
        final Map<String, Long> scores = new HashMap<>();
        for (MusicSource source : out) {
            Stat stat = stats.get(source.getId());
            long base = (stat == null || stat.samples <= 0 || stat.ewmaMs <= 0) ? UNMEASURED_MS : stat.ewmaMs;
            scores.put(source.getId(), base
                    + (long) MusicSourceSetting.getFailCountOf(source.getId()) * FAIL_PENALTY_MS
                    + (stat != null && stat.probeBad ? PROBE_PENALTY_MS : 0));
        }
        Collections.sort(out, Comparator.comparingLong(source -> {
            Long value = scores.get(source.getId());
            return value == null ? UNMEASURED_MS : value;
        }));
        return out;
    }

    /** 供音源管理页展示「均速 x.xs」。 */
    public static String displayAverage(String sourceId) {
        long avg = averageMs(sourceId);
        if (avg <= 0) return "未测速";
        if (avg < 1000) return "均速 " + avg + "ms";
        return String.format(java.util.Locale.CHINA, "均速 %.1fs", avg / 1000.0);
    }
}
