package com.fongmi.android.tv.music;

import com.github.catvod.utils.Prefers;

import java.util.List;

/**
 * 音乐源配置的持久化（参照本地源管理的做法：Prefers + JSON 字符串）。
 * 订阅默认地址就是用户找过的聚合订阅；用户可在管理里改。
 */
public class MusicSourceSetting {

    private static final String KEY_SOURCES = "music_sources";
    private static final String KEY_SUBSCRIPTION = "music_subscription";
    private static final String KEY_SEARCH_HISTORY = "music_search_history";
    /** 已删源排除名单（升级版75）：源 id 的 JSON 数组，与源表同级存放。 */
    private static final String KEY_REMOVED_IDS = "music_removed_ids";
    /** 源连续失败计数（sourceId -> 次数），达到阈值自动停用该源。取地址失败与歌词失败均计数。 */
    private static final String KEY_FAIL_COUNTS = "music_fail_counts";
    /** 连续失败达到该次数即自动停用该源。 */
    private static final int FAIL_THRESHOLD = 10;
    /**
     * 接口音乐站点自动加载总开关（升级版77 戊段⑦）：全局设置（不挂 cid/接口 url，
     * 跨接口切换保持），默认开＝现状行为。关时只有「接口自动认领」那一路
     * （InterfaceMusicSites.getInterfaceMusicSites 的 [音乐] 标记认领）被闸住；
     * 洛雪/MF 各源开关、本地钉选、影视侧与活会话均不读本键。
     */
    private static final String KEY_INTERFACE_AUTO_LOAD = "music_interface_auto_load";

    public static final String DEFAULT_SUBSCRIPTION = "https://musicfreepluginshub.2020818.xyz/plugins.json";

    private MusicSourceSetting() {
    }

    public static List<MusicSource> getSources() {
        return MusicSourceStore.fromJson(Prefers.getString(KEY_SOURCES, "[]"));
    }

    public static void putSources(List<MusicSource> sources) {
        Prefers.put(KEY_SOURCES, MusicSourceStore.toJson(sources));
    }

    /** 接口音乐站点自动加载（升级版77 戊段⑦）：无存值时默认 true（开＝现状行为）。 */
    public static boolean isInterfaceAutoLoad() {
        return Prefers.getBoolean(KEY_INTERFACE_AUTO_LOAD, true);
    }

    public static void putInterfaceAutoLoad(boolean autoLoad) {
        Prefers.put(KEY_INTERFACE_AUTO_LOAD, autoLoad);
    }

    public static String getSubscription() {
        String url = Prefers.getString(KEY_SUBSCRIPTION, DEFAULT_SUBSCRIPTION).trim();
        return url.isEmpty() ? DEFAULT_SUBSCRIPTION : url;
    }

    /** 已删源排除名单（升级版75）：删源时记 id，订阅清单与导入入口凭它拦截静默恢复。 */
    public static List<String> getRemovedIds() {
        String json = Prefers.getString(KEY_REMOVED_IDS, "[]");
        try {
            List<String> out = new java.util.ArrayList<>();
            com.google.gson.JsonElement element = com.google.gson.JsonParser.parseString(json == null ? "[]" : json);
            if (element.isJsonArray()) {
                for (com.google.gson.JsonElement item : element.getAsJsonArray()) {
                    if (item.isJsonPrimitive()) out.add(item.getAsString());
                }
            }
            return out;
        } catch (Exception e) {
            return new java.util.ArrayList<>();
        }
    }

    public static void putRemovedIds(List<String> ids) {
        Prefers.put(KEY_REMOVED_IDS, new com.google.gson.Gson().toJson(ids == null ? new java.util.ArrayList<>() : ids));
    }

    /** 记一条已删 id（去重）。 */
    public static void addRemovedId(String id) {
        putRemovedIds(MusicSourceStore.addRemovedId(getRemovedIds(), id));
    }

    /** 移出一条已删 id（用户显式恢复时用）。 */
    public static void removeRemovedId(String id) {
        putRemovedIds(MusicSourceStore.removeRemovedId(getRemovedIds(), id));
    }

    /** 清空已删名单（兜底口：误删进名单的源由此恢复可见；不另开页面，挂在订阅管理处）。 */
    public static void clearRemovedIds() {
        Prefers.put(KEY_REMOVED_IDS, "[]");
    }

    /**
     * 删除一个源并记入排除名单（升级版75，甲段删除确认后调这一口）：
     * 源表删条目＋名单记 id，两步同落盘。只删源表，不清理收藏/最近里引用该源的
     * 曲目——那些记录起播时走 mediaDetailed 的自有降级（自身源缺失→洛雪回退或
     * 如实报 NO_MAPPING/NO_LX_SOURCE），不崩不坏播，故不删（见施工日志核实）。
     */
    public static void deleteSource(String id) {
        if (id == null || id.isEmpty()) return;
        putSources(MusicSourceStore.remove(getSources(), id));
        addRemovedId(id);
    }

    /** 用户在订阅清单里显式重选一个已删源：先移出名单，再走正常导入入库。 */
    public static void restoreRemovedId(String id) {
        removeRemovedId(id);
    }

    public static void putSubscription(String url) {
        Prefers.put(KEY_SUBSCRIPTION, url == null ? "" : url.trim());
    }

    public static List<String> getSearchHistory() {
        String json = Prefers.getString(KEY_SEARCH_HISTORY, "[]");
        try {
            List<String> out = new java.util.ArrayList<>();
            com.google.gson.JsonElement element = com.google.gson.JsonParser.parseString(json == null ? "[]" : json);
            if (element.isJsonArray()) {
                for (com.google.gson.JsonElement item : element.getAsJsonArray()) {
                    if (item.isJsonPrimitive()) out.add(item.getAsString());
                }
            }
            return out;
        } catch (Exception e) {
            return new java.util.ArrayList<>();
        }
    }

    public static void addSearchHistory(String keyword) {
        List<String> updated = MusicSearchHistory.add(getSearchHistory(), keyword);
        Prefers.put(KEY_SEARCH_HISTORY, new com.google.gson.Gson().toJson(updated));
    }

    public static void clearSearchHistory() {
        Prefers.put(KEY_SEARCH_HISTORY, "[]");
    }

    // ---- 源失败计数与自动停用（取地址失败 + 歌词失败都计数，达到阈值自动停用并在管理页注明） ----
    // r610：口径改为「每个源只对自己的结果负责」——自己取到地址才清零，自己失败就记一次，
    // 不再「只要有人救场就清零」。四个方法同一把类锁：各源并行取链时会同时记账。

    /** 自动停用时写进 error 的前缀（管理页据此识别「自动停用」而非别的错误）。 */
    public static final String AUTO_DISABLED_PREFIX = "连续失败自动停用";

    /** 达到该次数即自动停用。 */
    public static int failThreshold() {
        return FAIL_THRESHOLD;
    }

    /** 某源当前连续失败次数（0 表示健康或没记过）。 */
    public static int getFailCountOf(String sourceId) {
        if (sourceId == null || sourceId.isEmpty()) return 0;
        Integer count = getFailCounts().get(sourceId);
        return count == null ? 0 : Math.max(0, count);
    }

    private static synchronized java.util.Map<String, Integer> getFailCounts() {
        java.util.Map<String, Integer> out = new java.util.LinkedHashMap<>();
        String json = Prefers.getString(KEY_FAIL_COUNTS, "{}");
        try {
            com.google.gson.JsonObject obj = com.google.gson.JsonParser.parseString(json == null ? "{}" : json).getAsJsonObject();
            for (String key : obj.keySet()) {
                out.put(key, obj.get(key).getAsInt());
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void putFailCounts(java.util.Map<String, Integer> counts) {
        Prefers.put(KEY_FAIL_COUNTS, new com.google.gson.Gson().toJson(counts == null ? new java.util.LinkedHashMap<>() : counts));
    }

    /** 清除某源的失败计数：只在该源**自己**取到地址后调用。 */
    public static synchronized void clearFailCount(String sourceId) {
        if (sourceId == null || sourceId.isEmpty()) return;
        java.util.Map<String, Integer> counts = getFailCounts();
        if (counts.remove(sourceId) != null) putFailCounts(counts);
    }

    /**
     * 记录一次源失败；累计达到阈值（10 次）时自动停用该源并在 error 字段注明原因。
     * 返回 true 表示本次触发了自动停用。
     */
    public static synchronized boolean recordFail(String sourceId, String reason) {
        if (sourceId == null || sourceId.isEmpty()) return false;
        java.util.Map<String, Integer> counts = getFailCounts();
        int next = counts.getOrDefault(sourceId, 0) + 1;
        counts.put(sourceId, next);
        putFailCounts(counts);
        if (next < FAIL_THRESHOLD) return false;
        // 达到阈值：自动停用 + 注明原因
        List<MusicSource> sources = getSources();
        MusicSource target = MusicSourceStore.find(sources, sourceId);
        if (target == null) return false;
        if (target.isEnabled()) {
            target.setEnabled(false);
            String why = (reason == null || reason.isEmpty()) ? AUTO_DISABLED_PREFIX : AUTO_DISABLED_PREFIX + "：" + reason;
            target.setError(why);
            putSources(sources);
        }
        // 触发后清零计数，避免重复触发
        counts.put(sourceId, 0);
        putFailCounts(counts);
        return true;
    }

    /** 用户重新启用某源时调用：清掉自动停用的注明与计数，从头观察。 */
    public static synchronized void resetOnEnable(String sourceId) {
        if (sourceId == null || sourceId.isEmpty()) return;
        java.util.Map<String, Integer> counts = getFailCounts();
        if (counts.remove(sourceId) != null) putFailCounts(counts);
    }
}
