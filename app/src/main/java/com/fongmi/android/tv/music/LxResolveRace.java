package com.fongmi.android.tv.music;

import java.util.List;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 洛雪换链并行竞速器（升级版77 丁段，纯逻辑、可注入执行器单测）。
 * 纪律 (a)「先成先出声」的落点：全部尝试并行发起，第一个取得可用结果的立即返回，
 * 整轮耗时由「最快成功者」封顶，不再被排在前面的慢尝试串行拖住（修复前主路/借链路
 * 都是逐源串行求和，见 fix_batch_av77_log 丁段盘点）。全部未成才等全部完成——
 * 失败出口需要每个尝试的真实结果，不许提前收摊。
 * 红线：本类不设任何全局时限、不中断在途尝试——单源自身的超时预算（JS 承诺等待
 * 30 秒、脚本内 HTTP 15 秒、预解析 15 秒）一概不碰；裁定后迟到的尝试继续在后台
 * 跑完，结果只进无人再读的 Future（仅作废，尝试自身的日志即留痕），不许抢占
 * 已返回的成功。尝试约定：返回非空＝成功；返回 null 或抛异常＝未成。
 * 尝试之间不许共享可变状态（失败细因各自写入调用方按下标分开的槽位），
 * 本类只负责等待的组织方式，不认识歌曲/源/地址。
 */
public final class LxResolveRace {

    /** 一次尝试：非空返回值＝成功，null/异常＝未成。 */
    public interface Attempt<T> {
        T run() throws Exception;
    }

    /** 竞速结论：胜出值与胜出下标（无胜出时 value=null、winnerIndex=-1）；finished 标记裁定时刻已完成的尝试（全败时全真）。 */
    public static final class Result<T> {
        public final T value;
        public final int winnerIndex;
        public final boolean[] finished;

        Result(T value, int winnerIndex, boolean[] finished) {
            this.value = value;
            this.winnerIndex = winnerIndex;
            this.finished = finished;
        }
    }

    private static final class Indexed<T> {
        final int index;
        final T value;

        Indexed(int index, T value) {
            this.index = index;
            this.value = value;
        }
    }

    private LxResolveRace() {
    }

    /**
     * 在给定执行器上并行跑全部尝试：首个成功立即返回；无上限版本仍等全部未成尝试结束。
     * 点歌生产路必须走带 timeoutMs 的版本，返回后慢尝试继续后台跑完但不回填。
     */
    public static <T> Result<T> race(List<? extends Attempt<T>> attempts, ExecutorService executor) {
        return race(attempts, executor, Long.MAX_VALUE);
    }

    /**
     * 带总时长硬上限的竞速：首个成功仍立即返回；到点还没有成功者就直接返回失败，
     * 慢尝试不中断、继续在后台跑完，但结果不再回填主链路。点歌不能再被 57 秒才
     * 响应的慢脚本拖死；慢源自己的耗时/失败账仍由调用方在 attempt 内记。
     */
    public static <T> Result<T> race(List<? extends Attempt<T>> attempts, ExecutorService executor, long timeoutMs) {
        int count = attempts == null ? 0 : attempts.size();
        boolean[] finished = new boolean[count];
        if (count == 0) return new Result<>(null, -1, finished);
        long deadline = timeoutMs == Long.MAX_VALUE
                ? Long.MAX_VALUE
                : System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMs));
        ExecutorCompletionService<Indexed<T>> service = new ExecutorCompletionService<>(executor);
        for (int i = 0; i < count; i++) {
            final int index = i;
            final Attempt<T> attempt = attempts.get(i);
            service.submit(() -> {
                try {
                    return new Indexed<>(index, attempt.run());
                } catch (Exception e) {
                    return new Indexed<>(index, null);
                }
            });
        }
        T value = null;
        int winnerIndex = -1;
        try {
            for (int received = 0; received < count; received++) {
                long remain = deadline - System.nanoTime();
                if (remain <= 0) break;
                Future<Indexed<T>> completed = service.poll(remain, TimeUnit.NANOSECONDS);
                if (completed == null) break;
                Indexed<T> one = completed.get();
                if (one.index >= 0 && one.index < count) finished[one.index] = true;
                if (one.value != null) {
                    value = one.value;
                    winnerIndex = one.index;
                    break;
                }
            }
            if (value != null) {
                // 已裁定：把恰好同时完成的也标完（不阻塞），其余在途者留给后台跑完作废。
                Future<Indexed<T>> ready;
                while ((ready = service.poll()) != null) {
                    Indexed<T> one = ready.get();
                    if (one.index >= 0 && one.index < count) finished[one.index] = true;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // 单个 Future 的执行异常已在提交处收敛为未成；这里只兜 ExecutionException 的边角。
        }
        return new Result<>(value, winnerIndex, finished);
    }

    /**
     * 生产路便捷版：按尝试数新建守护线程池跑竞速，裁定后 shutdown（只关门不中断——
     * 在途的慢尝试继续跑完后线程池自行收摊，迟到结果作废）。
     */
    public static <T> Result<T> race(List<? extends Attempt<T>> attempts) {
        return race(attempts, Long.MAX_VALUE);
    }

    /** 生产路便捷版（带总时长硬上限）：到点没成功者就收摊，在途慢尝试继续后台跑完作废。 */
    public static <T> Result<T> race(List<? extends Attempt<T>> attempts, long timeoutMs) {
        int count = attempts == null ? 0 : attempts.size();
        if (count == 0) return new Result<>(null, -1, new boolean[0]);
        ExecutorService executor = Executors.newFixedThreadPool(count, new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger();

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "lx-resolve-race-" + seq.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            }
        });
        try {
            return race(attempts, executor, timeoutMs);
        } finally {
            executor.shutdown();
        }
    }
}
