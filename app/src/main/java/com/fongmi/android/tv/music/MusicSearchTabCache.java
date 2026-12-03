package com.fongmi.android.tv.music;

/**
 * 席位页两档（歌曲/歌手）切签缓存的完成标记（升级版78 丁段，纯逻辑，可单测）。
 * 口径（审计 av78_audit_e §4.4）：每档一份 doneKey＝本次检索的键（LX＝关键词＋平台，
 * MF 无平台维、只含关键词），第 1 页落地后才写；切签时目标档 doneKey 等于当前键即
 * 命中——只换呈现、不重发已完成的检索；搜索钮/回车/切平台这类强刷落地本档的同时
 * 使另一档失效（{@link #invalidateOther(int)}）。缓存只活在持有它的 Activity 实例内，
 * 不落盘、不进 Setting，退出页面即弃。
 * mode 口径与席位页一致：0＝歌曲档、1＝歌手档，其余值按歌曲档处理。
 */
public class MusicSearchTabCache {

    public static final int MODE_SONG = 0;
    public static final int MODE_SINGER = 1;

    private String songDoneKey = "";
    private String singerDoneKey = "";

    /** 检索键：关键词＋平台（MF 无平台维时 platform 传空/null，键只随关键词变）。 */
    public static String keyOf(String keyword, String platform) {
        return (keyword == null ? "" : keyword) + "\n" + (platform == null ? "" : platform);
    }

    /** 目标档是否已在当前键下完成过一轮检索（命中即切签不重发）。 */
    public boolean isDone(int mode, String key) {
        if (key == null || key.isEmpty()) return false;
        return key.equals(mode == MODE_SINGER ? singerDoneKey : songDoneKey);
    }

    /** 一档第 1 页落地后写完成标记。 */
    public void markDone(int mode, String key) {
        if (key == null) return;
        if (mode == MODE_SINGER) singerDoneKey = key;
        else songDoneKey = key;
    }

    /** 强刷一档时使另一档失效（关键词/平台已变或用户明确重搜，旧缓存不许再命中）。 */
    public void invalidateOther(int mode) {
        if (mode == MODE_SINGER) songDoneKey = "";
        else singerDoneKey = "";
    }

    /** 两档全失效。 */
    public void invalidateAll() {
        songDoneKey = "";
        singerDoneKey = "";
    }
}
