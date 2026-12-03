package com.fongmi.android.tv.music;

import java.util.List;

/**
 * 音乐全局音质偏好（升级版56 第 2 条，纯逻辑，可单测）。
 * 音乐站的“线路”即音质档，档名以站点为准（例如“标准音质”“无损音质”），
 * 偏好只存档名一个字符串，不按站点拆份。
 * 起播选档口径：
 * 1. 当前站有同名档 → 用它；
 * 2. 没有同名档 → 按档位等级就近往下退（取不高于偏好等级的最高档），退到有为止；
 * 3. 全站档位都高于偏好等级 → 取最低档；偏好档名未知（排不上等级）→ 取本站默认首档；
 * 4. 档位表为空 → 返回 null，调用方保持原有选择，永不因此播不了。
 * 等级只认档名里的常见关键词，未知档名不猜等级（只走同名或首档两条路）。
 */
public class MusicQualityPref {

    private MusicQualityPref() {
    }

    /** 档位等级：越大音质越高；未知档名返回 -1。 */
    public static int rankOf(String flagName) {
        if (flagName == null) return -1;
        String name = flagName.toLowerCase();
        if (name.contains("母带") || name.contains("hires") || name.contains("hi-res") || name.contains("24bit")) return 4;
        if (name.contains("无损") || name.contains("flac") || name.contains("至臻") || name.contains("臻")) return 3;
        if (name.contains("高品质") || name.contains("极高") || name.contains("超高") || name.contains("320")) return 2;
        if (name.contains("标准") || name.contains("流畅") || name.contains("普通") || name.contains("128")) return 1;
        if (name.contains("低音质") || name.contains("64k")) return 0;
        return -1;
    }

    /**
     * 在本站实际档位表里为偏好选一档（见类注释 1–4 步）。
     * available 保持本站详情原顺序（首档即本站默认档）。
     */
    public static String resolve(String preferred, List<String> available) {
        if (available == null || available.isEmpty()) return null;
        if (preferred == null || preferred.isEmpty()) return null;
        for (String flag : available) {
            if (flag != null && flag.equals(preferred)) return flag;
        }
        int targetRank = rankOf(preferred);
        if (targetRank >= 0) {
            String best = null;
            int bestRank = -1;
            for (String flag : available) {
                int rank = rankOf(flag);
                if (rank >= 0 && rank <= targetRank && rank > bestRank) {
                    best = flag;
                    bestRank = rank;
                }
            }
            if (best != null) return best;
            String lowest = null;
            int lowestRank = Integer.MAX_VALUE;
            for (String flag : available) {
                int rank = rankOf(flag);
                if (rank >= 0 && rank < lowestRank) {
                    lowest = flag;
                    lowestRank = rank;
                }
            }
            if (lowest != null) return lowest;
        }
        return available.get(0);
    }
}
