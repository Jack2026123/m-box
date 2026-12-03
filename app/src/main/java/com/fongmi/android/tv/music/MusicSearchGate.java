package com.fongmi.android.tv.music;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 音乐混合搜索的并发门（升级版52 第 4 条，纯逻辑，可单测）：
 * 真机实证——同一次搜索被并发跑了两遍（两份汇总行、酷我计数 166/179 不一致），
 * 而搜索任务此前懒读可变的 selectedKey、又没有任何代际守卫，旧/重复任务的
 * 上屏回调可以覆盖更新的结果，最终只剩先行的站点。
 * 门的做法：同一关键词＋同一站点选择已有任务在跑时，重复触发直接忽略（返回 -1）；
 * 每次新搜索取一个递增代号，后台任务的上屏回调只有代号仍是最新时才生效，
 * 过期任务只记一行日志、绝不碰列表；站点选择在触发时快照，不再后台懒读。
 */
public class MusicSearchGate {

    private int latestSeq;
    private int runningSeq;
    private String runningKey;

    /** 开始一次搜索：返回代号；同一关键词＋同一选择已有任务在跑时返回 -1（重复触发忽略）。 */
    public synchronized int start(String keyword, String siteKey) {
        String key = (keyword == null ? "" : keyword) + "\n" + (siteKey == null ? "" : siteKey);
        if (runningKey != null && runningKey.equals(key)) return -1;
        latestSeq++;
        runningSeq = latestSeq;
        runningKey = key;
        return latestSeq;
    }

    /** 该代号是否仍是最新一次搜索（过期任务的上屏必须跳过）。 */
    public synchronized boolean isCurrent(int seq) {
        return seq == latestSeq;
    }

    /** 一次搜索的上屏完成：只有当前在跑的这一代才能清掉在跑标记（过期任务不得清掉新任务的标记）。 */
    public synchronized void finish(int seq) {
        if (seq == runningSeq) runningKey = null;
    }

    /**
     * 上屏计数汇总（供真机对账）：按曲目首次出现的站点顺序，逐站报渲染条数，
     * 如 "汽水:83 蛋播:30"；与逐站落地汇总行逐项对得上才算显示侧无丢弃。
     */
    public static String renderedSummary(List<InterfaceMusicTrack> tracks) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (tracks != null) {
            for (InterfaceMusicTrack track : tracks) {
                if (track == null) continue;
                String key = track.getSiteKey();
                counts.put(key, counts.getOrDefault(key, 0) + 1);
            }
        }
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) parts.add(entry.getKey() + ":" + entry.getValue());
        return String.join(" ", parts);
    }
}
