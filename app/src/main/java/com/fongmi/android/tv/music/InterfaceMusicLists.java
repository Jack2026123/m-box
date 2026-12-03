package com.fongmi.android.tv.music;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 接口音乐曲目列表的纯函数（不依赖 Android，可单测）：
 * 最近播放（最新在前、去重、上限）、收藏/喜欢（开关标记）、钉选键集合维护。
 */
public class InterfaceMusicLists {

    private InterfaceMusicLists() {
    }

    /**
     * 毫秒 → "分:秒"（升级版52 第 2 条：迷你条时间显示，已播/总长共用；分不封顶，
     * 如 60:00；负数按 0 计）。纯函数，可单测。
     */
    public static String formatTime(long ms) {
        long total = Math.max(0, ms) / 1000;
        return (total / 60) + ":" + String.format("%02d", total % 60);
    }

    /** 最近播放：新曲目放最前，同条去重，超上限从末尾截断。 */
    public static List<InterfaceMusicTrack> addRecent(List<InterfaceMusicTrack> current, InterfaceMusicTrack track, int cap) {
        List<InterfaceMusicTrack> out = new ArrayList<>();
        if (track != null && !track.getVodId().isEmpty() && !track.getSiteKey().isEmpty()) out.add(track);
        if (current != null) {
            for (InterfaceMusicTrack item : current) {
                if (item != null && !item.key().equals(track == null ? "" : track.key())) out.add(item);
            }
        }
        int limit = cap <= 0 ? 50 : cap;
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    /** 最近播放删除单条（升级版54 第 3 条）：按曲目身份（key()，含选集）匹配移除；不在列表中返回 false、列表不变。 */
    public static boolean removeRecent(List<InterfaceMusicTrack> current, InterfaceMusicTrack track) {
        return removeMark(current, track);
    }

    /** 收藏/喜欢开关：已在列表中则移除（返回 false），不在则加到最前（返回 true）。 */
    public static boolean toggleMark(List<InterfaceMusicTrack> current, InterfaceMusicTrack track) {
        if (current == null || track == null) return false;
        for (int i = 0; i < current.size(); i++) {
            if (current.get(i) != null && current.get(i).key().equals(track.key())) {
                current.remove(i);
                return false;
            }
        }
        current.add(0, track);
        return true;
    }

    public static boolean removeMark(List<InterfaceMusicTrack> current, InterfaceMusicTrack track) {
        if (current == null || track == null) return false;
        for (int i = 0; i < current.size(); i++) {
            if (current.get(i) != null && current.get(i).key().equals(track.key())) {
                current.remove(i);
                return true;
            }
        }
        return false;
    }

    public static boolean contains(List<InterfaceMusicTrack> current, InterfaceMusicTrack track) {
        if (current == null || track == null) return false;
        for (InterfaceMusicTrack item : current) {
            if (item != null && item.key().equals(track.key())) return true;
        }
        return false;
    }

    /**
     * 剥掉选集名开头的线路前缀（升级版56 第 2 条 d 款，纯函数）。
     * 多线路详情的选集标题形如“无损音质 · 稻香 - 魔杰座”；老记录经 53 版缺选集回填后，
     * 选集字段可能就是这份带前缀的标题，而新记录的选集是原名“稻香 - 魔杰座”——
     * 同一首歌因此出现两条 key 不同的记录。只剥第一段“X · ”前缀；无“ · ”分隔符原样返回。
     * 注意：歌名本身含“ - ”（如“稻香 - 魔杰座”）不受影响，分隔符只认“ · ”。
     */
    public static String stripLinePrefix(String episode) {
        if (episode == null) return "";
        int cut = episode.indexOf(" · ");
        if (cut <= 0) return episode;
        return episode.substring(cut + 3);
    }

    /** 按歌本身的去重键：站点＋条目＋剥掉线路前缀后的选集名（音质档不拆份）。 */
    public static String songMergeKey(InterfaceMusicTrack track) {
        if (track == null) return "";
        return track.getSiteKey() + "\n" + track.getVodId() + "\n" + stripLinePrefix(track.getEpisode());
    }

    /**
     * 合并同歌重复记录（升级版56 第 2 条 d 款，纯函数，不丢数据）。
     * 同 songMergeKey 的多条只留一条：顺序保持首次出现位置；若留下的那条选集带线路前缀、
     * 而重复条是不带前缀的原名，选集字段改写为原名（使回播按原名定位）；留下的条目
     * 封面/备注为空时用重复条的非空值补齐（喜欢取并集：字段级并，不丢数据）。
     * 返回新列表；输入为空返回空列表。
     */
    public static List<InterfaceMusicTrack> mergeSongDuplicates(List<InterfaceMusicTrack> current) {
        List<InterfaceMusicTrack> out = new ArrayList<>();
        if (current == null) return out;
        for (InterfaceMusicTrack track : current) {
            if (track == null) continue;
            String key = songMergeKey(track);
            InterfaceMusicTrack kept = null;
            for (InterfaceMusicTrack item : out) {
                if (songMergeKey(item).equals(key)) {
                    kept = item;
                    break;
                }
            }
            if (kept == null) {
                out.add(track);
                continue;
            }
            if (!kept.getEpisode().equals(track.getEpisode())
                    && kept.getEpisode().contains(" · ")
                    && stripLinePrefix(kept.getEpisode()).equals(track.getEpisode())) {
                kept.setEpisode(track.getEpisode());
            }
            if (kept.getPic().isEmpty() && !track.getPic().isEmpty()) kept.setPic(track.getPic());
            if (kept.getRemarks().isEmpty() && !track.getRemarks().isEmpty()) kept.setRemarks(track.getRemarks());
            // 升级版73 X3：成对身份同口径补齐——留下的条目缺成对字段时用重复条的非空值补，不丢身份
            if (kept.getSongTitle().isEmpty() && !track.getSongTitle().isEmpty()) kept.setSongTitle(track.getSongTitle());
            if (kept.getPerformer().isEmpty() && !track.getPerformer().isEmpty()) kept.setPerformer(track.getPerformer());
        }
        return out;
    }

    /** 钉选键：去重保序；available 为当前可解析的键集合，缺失的旧键在解析后被清掉。 */
    public static List<String> prunePins(List<String> pinned, Set<String> availableKeys) {
        List<String> out = new ArrayList<>();
        if (pinned == null || availableKeys == null) return out;
        Set<String> seen = new LinkedHashSet<>();
        for (String key : pinned) {
            if (key != null && !key.isEmpty() && availableKeys.contains(key) && seen.add(key)) out.add(key);
        }
        return out;
    }

    // ---------------------------------------------------------------
    // 断点位置（升级版51 第 3 条）：按歌曲身份存播放位置，最新在前、上限淘汰
    // ---------------------------------------------------------------

    /** 一条断点记录：歌曲身份键＋位置（毫秒）。 */
    public static class ResumePos {
        public final String key;
        public final long pos;

        public ResumePos(String key, long pos) {
            this.key = key == null ? "" : key;
            this.pos = pos;
        }
    }

    /** 写入/更新一条断点：同键覆盖并移到最前，超上限从末尾淘汰。 */
    public static List<ResumePos> putResume(List<ResumePos> current, String key, long pos, int cap) {
        List<ResumePos> out = new ArrayList<>();
        if (key != null && !key.isEmpty() && pos > 0) out.add(new ResumePos(key, pos));
        if (current != null) {
            for (ResumePos item : current) {
                if (item != null && !item.key.equals(key == null ? "" : key)) out.add(item);
            }
        }
        int limit = cap <= 0 ? 200 : cap;
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    public static List<ResumePos> removeResume(List<ResumePos> current, String key) {
        List<ResumePos> out = new ArrayList<>();
        if (current == null) return out;
        for (ResumePos item : current) {
            if (item != null && !item.key.equals(key == null ? "" : key)) out.add(item);
        }
        return out;
    }

    /** 精确键查断点位置；没有返回 0。 */
    public static long resumeOf(List<ResumePos> list, String key) {
        if (list == null || key == null) return 0;
        for (ResumePos item : list) {
            if (item != null && item.key.equals(key)) return item.pos;
        }
        return 0;
    }

    public static List<String> togglePin(List<String> pinned, String key) {
        List<String> out = pinned == null ? new ArrayList<>() : new ArrayList<>(pinned);
        if (key == null || key.isEmpty()) return out;
        if (out.remove(key)) return out;
        out.add(key);
        return out;
    }
}
