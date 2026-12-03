package com.fongmi.android.tv.music;

import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * 洛雪源 DNS 直败短避让（升级版77 丁段，纪律 (b)；纯逻辑可单测）。
 * 只记一类失败：「无此主机」级解析直败（UnknownHost 级）——域名根本解析不出来时，
 * 同一首歌/下一首歌再问同一后端只会再吃一遍解析失败甚至 30 秒级超时（用户日志
 * op16–22：野花源 flower.tempmusics.tk 首轮 474ms 直败、随后各轮演变成 30–48 秒
 * 超时打底）。记避让后窗口内暂缓问该源，不是除名：候选集合与排序不变，跳过时
 * attempts 里记 AVOIDED_DNS 分层、日志留避让行，过窗自动恢复。
 * 粒度裁定＝源 id＋平台：失败点能确知的只有「哪个源问哪个平台时整次尝试以 DNS
 * 直败收场」；同源不同平台的后端端点不同（wy.php/tx.php…），按平台分键避免一个
 * 平台的死域名连坐同源其它平台。按后端 host 记账需从异常文本抠主机名（脚本包装
 * 层数不定、形态不稳），不取。
 * 窗口 5 分钟。业务性失败（403 未授权、取链空结果、一般异常）与超时一律不进表
 * ——慢源可能有独家内容，超时更不许当死刑（站规红线）。解除：refresh 全清
 * （LxPlayBridge.refresh / MusicRepository.refresh 调用 clearAll），源管理手动
 * 刷新单个源清该源全部分键（clearForSource）。
 */
public final class LxDnsAvoid {

    /** 避让窗口：5 分钟（派工口径）。 */
    public static final long WINDOW_MS = 5 * 60_000L;

    /** key＝源 id＋平台 → 避让截止时刻（毫秒，调用方时钟）。 */
    private static final Map<String, Long> UNTIL = new HashMap<>();

    private LxDnsAvoid() {
    }

    private static String key(String sourceId, String platform) {
        return (sourceId == null ? "" : sourceId) + "|" + (platform == null ? "" : platform);
    }

    /**
     * DNS 直败判定（纯函数）：异常链任一层是 UnknownHostException，或任一层消息含
     * OkHttp/Android 的解析直败原文（「Unable to resolve host」/「No address associated
     * with hostname」——脚本包装后类名常被吞掉、只剩这句消息，必须认）。只认这一级：
     * 超时、403、空结果、一般异常全部为假。
     */
    public static boolean isDnsFailure(Throwable error) {
        for (int depth = 0; depth < 8 && error != null; depth++) {
            if (error instanceof UnknownHostException) return true;
            String message = error.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("unable to resolve host")
                        || lower.contains("no address associated with hostname")) return true;
            }
            Throwable cause = error.getCause();
            if (cause == error) break;
            error = cause;
        }
        return false;
    }

    /** 记录一次 DNS 直败：该源＋平台自 now 起进入避让窗口。 */
    public static synchronized void recordDnsFailure(String sourceId, String platform, long nowMs) {
        UNTIL.put(key(sourceId, platform), nowMs + WINDOW_MS);
    }

    /** 记当下的一次 DNS 直败（生产路口）。 */
    public static void recordDnsFailureNow(String sourceId, String platform) {
        recordDnsFailure(sourceId, platform, System.currentTimeMillis());
    }

    /** 距避让解除还剩多少毫秒；不在窗内（含已过期，顺手清掉）返回 0。 */
    public static synchronized long remainingMs(String sourceId, String platform, long nowMs) {
        String key = key(sourceId, platform);
        Long until = UNTIL.get(key);
        if (until == null) return 0;
        long remaining = until - nowMs;
        if (remaining <= 0) {
            UNTIL.remove(key);
            return 0;
        }
        return remaining;
    }

    /** 当下还剩多少毫秒（生产路口）。 */
    public static long remainingMsNow(String sourceId, String platform) {
        return remainingMs(sourceId, platform, System.currentTimeMillis());
    }

    /** 窗内是否应暂缓问该源＋平台。 */
    public static boolean shouldSkip(String sourceId, String platform, long nowMs) {
        return remainingMs(sourceId, platform, nowMs) > 0;
    }

    /** 当下是否暂缓（生产路口）。 */
    public static boolean shouldSkipNow(String sourceId, String platform) {
        return remainingMsNow(sourceId, platform) > 0;
    }

    /** 清掉某个源的全部分键（源管理手动刷新该源时调用）。 */
    public static synchronized void clearForSource(String sourceId) {
        String prefix = (sourceId == null ? "" : sourceId) + "|";
        Iterator<String> it = UNTIL.keySet().iterator();
        while (it.hasNext()) {
            if (it.next().startsWith(prefix)) it.remove();
        }
    }

    /** 全清（配置刷新面：LxPlayBridge.refresh / MusicRepository.refresh）。 */
    public static synchronized void clearAll() {
        UNTIL.clear();
    }
}
