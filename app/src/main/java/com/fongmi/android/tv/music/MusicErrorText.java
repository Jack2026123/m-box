package com.fongmi.android.tv.music;

/**
 * 源失败原因 → 页面显示的人话（紧凑单行用）。
 * 页面上一律不再显示原始英文报错文本；原始信息只留在日志里，不上页面。
 * 不依赖 Android，可单测。
 */
public class MusicErrorText {

    private MusicErrorText() {
    }

    /** 任意异常/原始信息 → 一句话人话。 */
    public static String toHuman(Throwable e) {
        return toHuman(e == null ? null : e.getMessage());
    }

    public static String toHuman(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "暂时用不了";
        String lower = raw.toLowerCase();
        if (lower.contains("network") || lower.contains("timeout") || lower.contains("timed out")
                || lower.contains("connection") || lower.contains("unreachable") || lower.contains("econnrefused")) {
            return "网络不通";
        }
        return "暂时用不了";
    }

    /** 多个失败源名 → 紧凑单行（如“好听轻音乐、小枸音乐暂时用不了”）。 */
    public static String joinFailedNames(java.util.List<String> names, String human) {
        if (names == null || names.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String name : names) {
            if (name == null || name.isEmpty()) continue;
            if (sb.length() > 0) sb.append("、");
            sb.append(name);
        }
        if (sb.length() == 0) return "";
        return sb.toString() + human;
    }
}
