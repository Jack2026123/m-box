package com.fongmi.android.tv.music;

/**
 * 音乐台（沉浸音频舞台）是否显示的纯逻辑判定（可单测）。
 * 规则：沉浸音频模式关着时一律不显示（保持现有行为）；
 * 开着时，音乐入口点歌强制显示（forceAudio），不再依赖标题/地址文本猜测；
 * 非音乐入口仍走原有标题/地址文本启发式（audioOnly / musicLike）。
 */
public class MusicStageGate {

    private MusicStageGate() {
    }

    public static boolean shouldShow(boolean immersiveOn, boolean forceAudio, boolean audioOnly, boolean musicLike) {
        if (!immersiveOn) return false;
        return forceAudio || audioOnly || musicLike;
    }
}
