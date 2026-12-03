package com.fongmi.android.tv.music;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 移植说明：昏黄影视的 MusicSession（2419 行）与本机播放服务（PlaybackService/PlayerManager）
 * 深度绑定，AVBox 侧播放由自身的 ExoPlayer 承担，故此处只保留其「队列」数据模型（字段口径完全一致），
 * 供 LxTracks / MfTracks / MusicTrace 使用；会话编排逻辑在 Compose 侧以 Kotlin 重写。
 */
public class MusicSession {

    public static int listIndex() {
        return 0;
    }

    public static int listSize() {
        return 0;
    }

    public static boolean storedLyricsBelongs(String lyricsRowKey, Object row) {
        return false;
    }

    public static class Queue {

        public String siteKey = "";
        public String siteName = "";
        public String vodId = "";
        public String vodName = "";
        public String vodPic = "";
        public String historyKey = "";
        public String launchUrl = "";
        public String performer = "";
        public String lyrics = "";
        public String lyricsRowKey = "";
        public Map<String, String> lxHeaders = new LinkedHashMap<>();
        public String lxPlatform = "";
        public String lxExtras = "";
        public List<String> lxQualities = new ArrayList<>();
        public List<InterfaceMusicApi.EpisodeRow> items = new ArrayList<>();
        public int index;

        public InterfaceMusicApi.EpisodeRow current() {
            return items != null && index >= 0 && index < items.size() ? items.get(index) : null;
        }
    }
}
