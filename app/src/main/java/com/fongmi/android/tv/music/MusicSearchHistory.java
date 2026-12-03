package com.fongmi.android.tv.music;

import java.util.ArrayList;
import java.util.List;

/**
 * 搜歌历史的纯逻辑层（不碰 Android，可单测；持久化由 MusicSourceSetting 经 Prefers 落盘）。
 * 规则：去重（同一词再次搜则提到最前）、最近的在前、上限 20 条、空词不记。
 */
public class MusicSearchHistory {

    public static final int MAX_SIZE = 20;

    private MusicSearchHistory() {
    }

    public static List<String> add(List<String> history, String keyword) {
        List<String> out = new ArrayList<>();
        if (keyword != null) {
            String word = keyword.trim();
            if (!word.isEmpty()) out.add(word);
        }
        if (history != null) {
            for (String item : history) {
                if (item == null) continue;
                String word = item.trim();
                if (word.isEmpty() || out.contains(word)) continue;
                out.add(word);
            }
        }
        while (out.size() > MAX_SIZE) out.remove(out.size() - 1);
        return out;
    }
}
