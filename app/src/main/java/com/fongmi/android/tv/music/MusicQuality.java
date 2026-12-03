package com.fongmi.android.tv.music;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 音质档位映射（纯逻辑，可单测）。
 * MusicFree 档位：low / standard / high / super。
 * 洛雪档位：128k / 320k / flac / flac24bit（个别源还有 64k 等低档）。
 * 档位按音质从低到高排等级，跨格式回退时优先取“映射档位”，没有则取“不高于请求的最高档”，再没有则取最低档。
 */
public class MusicQuality {

    public static final String MF_LOW = "low";
    public static final String MF_STANDARD = "standard";
    public static final String MF_HIGH = "high";
    public static final String MF_SUPER = "super";

    /** MusicFree 档位 → 洛雪档位。 */
    private static final Map<String, String> MF_TO_LX = new HashMap<>();

    /** 洛雪档位等级（越大音质越高）。 */
    private static final Map<String, Integer> LX_RANK = new HashMap<>();

    static {
        MF_TO_LX.put(MF_LOW, "128k");
        MF_TO_LX.put(MF_STANDARD, "128k");
        MF_TO_LX.put(MF_HIGH, "320k");
        MF_TO_LX.put(MF_SUPER, "flac");
        LX_RANK.put("64k", 0);
        LX_RANK.put("128k", 1);
        LX_RANK.put("192k", 2);
        LX_RANK.put("320k", 3);
        LX_RANK.put("flac", 4);
        LX_RANK.put("flac24bit", 5);
        LX_RANK.put("hires", 5);
        LX_RANK.put("master", 6);
        LX_RANK.put("atmos", 6);
    }

    private MusicQuality() {
    }

    /** MusicFree 档位对应的洛雪档位；未知档位返回 128k 保底。 */
    public static String toLxType(String mfQuality) {
        if (mfQuality == null) return "128k";
        String lx = MF_TO_LX.get(mfQuality);
        return lx == null ? "128k" : lx;
    }

    /**
     * 在洛雪源宣称的档位列表里为请求的 MusicFree 档位选一个最合适的档位：
     * 先取映射档位；没有则取不高于映射档位等级的最高档；再没有则取最低档；列表为空返回 null。
     */
    public static String pickLxType(String mfQuality, List<String> available) {
        if (available == null || available.isEmpty()) return null;
        String target = toLxType(mfQuality);
        if (available.contains(target)) return target;
        int targetRank = rankOf(target);
        String best = null;
        int bestRank = -1;
        for (String type : available) {
            int rank = rankOf(type);
            if (rank <= targetRank && rank > bestRank) {
                best = type;
                bestRank = rank;
            }
        }
        if (best != null) return best;
        String lowest = available.get(0);
        for (String type : available) {
            if (rankOf(type) < rankOf(lowest)) lowest = type;
        }
        return lowest;
    }

    /** 洛雪档位等级；未知档位按 128k 计。 */
    public static int rankOf(String lxType) {
        if (lxType == null) return 1;
        Integer rank = LX_RANK.get(lxType);
        return rank == null ? 1 : rank;
    }

    /** 档位展示名（入口页与管理里共用）。 */
    public static String displayName(String quality) {
        if (quality == null) return "";
        switch (quality) {
            case MF_LOW:
            case "128k":
                return "标准";
            case MF_STANDARD:
                return "标准";
            case MF_HIGH:
            case "320k":
                return "高品质";
            case "192k":
                return "高品质";
            case MF_SUPER:
            case "flac":
                return "无损";
            case "flac24bit":
            case "hires":
                return "Hi-Res";
            case "master":
                return "母带";
            case "atmos":
                return "全景声";
            default:
                return quality;
        }
    }

    /** MusicFree 四档全集（管理/测试用）。 */
    public static List<String> allMfQualities() {
        return Arrays.asList(MF_LOW, MF_STANDARD, MF_HIGH, MF_SUPER);
    }
}
