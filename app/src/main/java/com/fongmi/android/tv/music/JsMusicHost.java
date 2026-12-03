package com.fongmi.android.tv.music;

import com.fongmi.quickjs.method.Console;
import com.whl.quickjs.wrapper.JSCallFunction;
import com.whl.quickjs.wrapper.JSFunction;
import com.whl.quickjs.wrapper.JSObject;
import com.whl.quickjs.wrapper.QuickJSContext;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 音乐源 QuickJS 宿主基类（线程模型照搬 Spider：单线程，所有 JS 操作都在该线程内完成）。
 * Promise 处理照搬 Async 的思路：调用返回 JSObject 且带 then 时挂 then/catch 回调等结果；
 * 非 Promise 的普通对象直接返回（插件里 await 非 Promise 值语义等价）。
 * 所有跨线程调用统一 30 秒超时，悬挂的脚本只会让单个源报错，不会卡住入口页。
 * 关键一点：等 Promise 的线程就是 JS 工作线程本身时，不能干等——Promise 的兑现
 * （例如洛雪取地址的网络回调）恰恰要排队到同一条工作队列里执行，干等即死锁
 * （等 30 秒超时才失败）。因此工作线程等待时改为“边等边泵”：从队列里取出待办任务
 * 就地执行，直到等到结果或超时；非工作线程仍用普通阻塞等待。
 */
public class JsMusicHost {

    protected static final long CALL_TIMEOUT_SECONDS = 30;

    private final LinkedBlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
    private volatile Thread workerThread;
    private volatile boolean destroyed;

    protected QuickJSContext ctx;

    {
        Thread worker = new Thread(() -> {
            workerThread = Thread.currentThread();
            while (!destroyed) {
                try {
                    Runnable task = queue.take();
                    task.run();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Throwable ignored) {
                }
            }
        }, "fuzi-js-host");
        worker.setDaemon(true);
        worker.start();
    }

    protected void createContext() throws Exception {
        submit(() -> {
            ctx = QuickJSContext.create();
            ctx.setConsole(new Console());
            return null;
        }).get();
    }

    protected <T> java.util.concurrent.Future<T> submit(java.util.concurrent.Callable<T> callable) {
        FutureTask<T> task = new FutureTask<>(callable);
        queue.add(task);
        return task;
    }

    /** 等一个 Promise 结果：工作线程内边等边泵队列，非工作线程普通阻塞等。 */
    private Object awaitResult(CompletableFuture<Object> future) throws Exception {
        return awaitResult(future, CALL_TIMEOUT_SECONDS);
    }

    /**
     * 按指定预算（秒）等一个 Promise 结果：预算到点即抛超时，由调用方记为本次失败；
     * 脚本自身不受影响，迟到的结果只是无人再读。取歌词/取封面用短预算——它们与取播放地址
     * 共用同一个脚本实例锁，挂着 30 秒会把下一首取链一直堵在门外。
     */
    private Object awaitResult(CompletableFuture<Object> future, long timeoutSeconds) throws Exception {
        if (Thread.currentThread() != workerThread) {
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (!future.isDone()) {
            long remain = deadline - System.nanoTime();
            if (remain <= 0) break;
            Runnable task = queue.poll(Math.min(remain, 50_000_000L), TimeUnit.NANOSECONDS);
            if (task != null) {
                try {
                    task.run();
                } catch (Throwable ignored) {
                }
            }
        }
        return future.get(0, TimeUnit.MILLISECONDS);
    }

    /** 在 JS 线程内把 JS 值 JSON.stringify（读插件返回值的统一通道，照搬 Spider 的 stringify 思路）。 */
    protected String stringifyOnJsThread(Object value) throws Exception {
        return submit(() -> {
            JSObject global = ctx.getGlobalObject();
            JSFunction fn = global.getJSFunction("__fuzi_json");
            if (fn == null) return "";
            try {
                Object result = fn.call(value);
                return result == null ? "" : String.valueOf(result);
            } finally {
                fn.release();
            }
        }).get();
    }

    /** 调用某 JS 对象上的方法，返回结果（Promise 会被等到 settle；超时抛异常由调用方记为源错误）。 */
    protected Object callMethod(JSObject target, String name, Object... args) throws Exception {
        return submit(() -> {
            JSFunction fn = target.getJSFunction(name);
            if (fn == null) return null;
            try {
                Object result = fn.call(args);
                return awaitResult(awaitPromise(result));
            } finally {
                fn.release();
            }
        }).get();
    }

    /** 直接调用一个 JSFunction 值（洛雪 request handler、回调等场景）。 */
    protected Object callFunction(JSFunction fn, Object... args) throws Exception {
        return submit(() -> {
            try {
                Object result = fn.call(args);
                return awaitResult(awaitPromise(result));
            } finally {
                fn.release();
            }
        }).get();
    }

    /** 调用 JSFunction 但不释放（长期持有的 handler，如洛雪 on() 注册的回调）。 */
    protected Object callFunctionKept(JSFunction fn, Object... args) throws Exception {
        return callFunctionKept(CALL_TIMEOUT_SECONDS, fn, args);
    }

    /** 同上，但按本次调用自定等待预算（秒）；非正数按默认 30 秒。 */
    protected Object callFunctionKept(long timeoutSeconds, JSFunction fn, Object... args) throws Exception {
        final long budget = timeoutSeconds > 0 ? timeoutSeconds : CALL_TIMEOUT_SECONDS;
        return submit(() -> {
            Object result = fn.call(args);
            return awaitResult(awaitPromise(result), budget);
        }).get();
    }

    private CompletableFuture<Object> awaitPromise(Object result) {
        CompletableFuture<Object> future = new CompletableFuture<>();
        if (!(result instanceof JSObject)) {
            future.complete(result);
            return future;
        }
        JSObject promise = (JSObject) result;
        JSFunction then = promise.getJSFunction("then");
        if (then == null) {
            future.complete(result);
            return future;
        }
        JSCallFunction success = args -> {
            future.complete(args != null && args.length > 0 ? args[0] : null);
            return null;
        };
        JSCallFunction error = args -> {
            String msg = args != null && args.length > 0 && args[0] != null ? args[0].toString() : "";
            future.completeExceptionally(new Exception(msg));
            return null;
        };
        try {
            then.call(success);
        } finally {
            then.release();
        }
        JSFunction catcher = promise.getJSFunction("catch");
        if (catcher != null) {
            try {
                catcher.call(error);
            } finally {
                catcher.release();
            }
        }
        return future;
    }

    protected JSObject newObject() throws Exception {
        return submit(ctx::createNewJSObject).get();
    }

    protected void setFunction(JSObject target, String name, JSCallFunction fn) throws Exception {
        submit(() -> {
            target.setProperty(name, fn);
            return null;
        }).get();
    }

    protected void setString(JSObject target, String name, String value) throws Exception {
        submit(() -> {
            target.setProperty(name, value);
            return null;
        }).get();
    }

    protected Object getGlobalProperty(String name) throws Exception {
        return submit(() -> ctx.getProperty(ctx.getGlobalObject(), name)).get();
    }

    protected void evaluate(String code) throws Exception {
        submit(() -> {
            ctx.evaluate(code);
            return null;
        }).get();
    }

    protected void evaluateModule(String code, String name) throws Exception {
        submit(() -> {
            ctx.evaluateModule(code, name);
            return null;
        }).get();
    }

    /** 解析 JSON 字符串为 JS 对象（给插件传结构化入参时用，与 Spider.getExt 的 ctx.parse 一致）。 */
    protected JSObject parseJson(String json) throws Exception {
        return submit(() -> (JSObject) ctx.parse(json)).get();
    }

    public void destroy() {
        try {
            submit(() -> {
                if (ctx != null) ctx.destroy();
                return null;
            }).get();
        } catch (Exception ignored) {
        } finally {
            destroyed = true;
            if (workerThread != null) workerThread.interrupt();
            queue.clear();
        }
    }
}
