package com.fongmi.android.tv.music;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 取链点击的「处理中」登记表（升级版77 乙段，纯逻辑）：慢网络下点歌后该行立即
 * 进处理中态（主色高亮＋行内转圈），不再点了没动静。单槽纪律——同一时刻只许
 * 最后被点的一行处于处理中：每次取链发起 mark 领新代次并作废旧 pending，
 * 代次与 MusicPlayHelper.playLaunchSeq 一一对应（每个取链入口在领起播序号的
 * 同一点 mark 一次，本表 seq 即该次起播的反馈代次）。
 *
 * 清除三路都过代次/键守卫，过期落地不许误清新 pending：
 * 1) 起播成功落地：发起方以领号 token 调 clearSeq（仅当 token 仍是当前代次才清）；
 *    会话落地（MusicSession jumpTo/jumpToListTrack）以 clearKey 清（仅当 pending
 *    键与落地行键相等才清，stale 落地在会话代次校验处已先行丢弃）。
 * 2) 取链失败：各 Notify 出口同点清（同守卫）。
 * 3) 页面退出：clearAll 全清。
 * bind 时按行身份（曲目 key()/队列行键）查 isPending，不按位置缓存视图状态。
 */
public final class MusicPendingPlay {

    private static String pendingKey = "";
    private static int pendingSeq = 0;
    private static int seqCounter = 0;
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private MusicPendingPlay() {
    }

    /** 取链发起登记：领新代次、作废旧 pending，返回本次代次 token。 */
    public static synchronized int mark(String key) {
        pendingKey = key == null ? "" : key;
        pendingSeq = ++seqCounter;
        notifyChanged();
        return pendingSeq;
    }

    public static synchronized boolean isPending(String key) {
        return key != null && !key.isEmpty() && !pendingKey.isEmpty() && pendingKey.equals(key);
    }

    public static synchronized String pendingKey() {
        return pendingKey;
    }

    public static synchronized int pendingSeq() {
        return pendingSeq;
    }

    /** 以代次清：仅当 token 仍是当前 pending 的代次才清（过期落地恒 no-op）。 */
    public static synchronized boolean clearSeq(int seq) {
        if (seq <= 0 || pendingSeq == 0 || seq != pendingSeq) return false;
        pendingKey = "";
        pendingSeq = 0;
        notifyChanged();
        return true;
    }

    /** 以键清：仅当 pending 键与给定键相等才清（会话落地用）。 */
    public static synchronized boolean clearKey(String key) {
        if (key == null || key.isEmpty() || !key.equals(pendingKey)) return false;
        pendingKey = "";
        pendingSeq = 0;
        notifyChanged();
        return true;
    }

    /** 页面退出全清。 */
    public static synchronized void clearAll() {
        if (pendingKey.isEmpty() && pendingSeq == 0) return;
        pendingKey = "";
        pendingSeq = 0;
        notifyChanged();
    }

    public static void addListener(Runnable listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public static void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private static void notifyChanged() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (Exception ignored) {
            }
        }
    }
}
