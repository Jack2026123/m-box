package com.github.tvbox.osc.web;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.data.CurrentSubscription;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.KV;
import com.github.tvbox.osc.util.MD5;
import com.github.tvbox.osc.util.ScreenUtils;
import com.google.gson.Gson;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import coil3.SingletonImageLoader;
import coil3.request.ImageRequest;

/**
 * 1.37 WebHome 移植（B 只搬核心）：FongMi → AVBox 的胶水层。
 * 鱼壳 webhtv 的 WebHome 代码调的 FongMi 全局方法（App.post/App.gson/Setting/Task/PlayerHelper.getUa/
 * AppCache/Util.isLeanback/VodConfig.getCid），AVBox 没有，全部集中在这里转调 AVBox 的等价物。
 * 移植文件只允许调 FmCompat，不允许各自造轮子。
 */
public final class FmCompat {

    private FmCompat() {
    }

    // ---- 1.37：鱼壳 HomeWebBridge.resourceUrl 用的 /webResource 前缀与 Server 地址 ----
    /** 本地 HTTP 服务器地址（ControlManager），与 fish 的 Server.get().getAddress() 对应。 */
    public static String serverAddress(String path) {
        try {
            String base = com.github.tvbox.osc.server.ControlManager.get().getAddress(false);
            if (TextUtils.isEmpty(base)) base = com.github.tvbox.osc.server.ControlManager.get().getAddress(true);
            if (TextUtils.isEmpty(base)) return "";
            if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
            return base + path;
        } catch (Throwable ignored) {
            return "";
        }
    }

    // ---- Gson 单例（App.gson() 的替代） ----
    private static volatile Gson sGson;

    public static Gson gson() {
        Gson g = sGson;
        if (g == null) {
            synchronized (FmCompat.class) {
                g = sGson;
                if (g == null) {
                    g = new Gson();
                    sGson = g;
                }
            }
        }
        return g;
    }

    // ---- 主线程 post（App.post() 的替代） ----
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void post(Runnable r) {
        if (r == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else MAIN.post(r);
    }

    // ---- 后台线程池（Task.execute() 的替代） ----
    private static volatile ExecutorService sPool;

    public static void execute(Runnable r) {
        if (r == null) return;
        ExecutorService pool = sPool;
        if (pool == null) {
            synchronized (FmCompat.class) {
                pool = sPool;
                if (pool == null) {
                    pool = Executors.newCachedThreadPool();
                    sPool = pool;
                }
            }
        }
        pool.execute(r);
    }

    // ---- 默认 UA（PlayerHelper.getUa() 的替代；与 BrowserPlaySpider.FALLBACK_UA 一致） ----
    public static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    public static String ua() {
        return UA;
    }

    // ---- cid（VodConfig.getCid() 的替代；AVBox 没有配置 id，用当前订阅的 cid） ----
    public static String cid() {
        try {
            return CurrentSubscription.INSTANCE.cid();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 配置指纹（备用）：API_URL 的 MD5。 */
    public static String configFingerprint() {
        try {
            String url = KV.get(HawkConfig.API_URL, "");
            String md5 = MD5.encode(url == null ? "" : url);
            return md5 == null ? "" : md5;
        } catch (Throwable ignored) {
            return "";
        }
    }

    // ---- TV 判断（Util.isLeanback() 的替代） ----
    public static boolean isLeanback(Context context) {
        try {
            Context ctx = context != null ? context : App.getInstance();
            return ctx != null && ScreenUtils.isTv(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ---- 海报预加载（ImgUtil.preload() 的替代；Coil 只 enqueue 不贴到 View） ----
    public static void preloadImage(Activity activity, String url) {
        try {
            if (activity == null || TextUtils.isEmpty(url)) return;
            Context ctx = activity.getApplicationContext();
            SingletonImageLoader.get(ctx).enqueue(new ImageRequest.Builder(ctx).data(url).build());
        } catch (Throwable ignored) {
        }
    }

    // ---- 模板缓存（AppCache 的替代；KV 实现，key 拼装与 CacheRequestProcess 一致） ----
    public static String cacheKey(String rule, String key) {
        return "cache_" + (TextUtils.isEmpty(rule) ? "" : rule + "_") + (key == null ? "" : key);
    }

    public static String cacheGet(String key) {
        try {
            return KV.get(key, "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static void cachePut(String key, String value) {
        try {
            KV.put(key, value == null ? "" : value);
        } catch (Throwable ignored) {
        }
    }

    public static void cacheDel(String key) {
        try {
            KV.delete(key);
        } catch (Throwable ignored) {
        }
    }

    // ---- 观看历史列表（History.get() 的替代；Room 是 suspend，桥接已在后台线程，用 runBlocking 同步读） ----
    // 实现在 FmHistory.kt（Kotlin 的 runBlocking 从 Java 调不方便）。
    public static List<VodInfo> historyListSync() {
        try {
            return FmHistoryKt.historyListBlocking();
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ---- 常量 ----
    /** 历史 key 分隔符（AppDatabase.SYMBOL 的替代；沿用 FongMi 的 "@@@"）。 */
    public static final String HISTORY_SYMBOL = "@@@";
    /** push 源 key 常量（SiteApi.PUSH 的替代）。 */
    public static final String PUSH_KEY = "push";
    /** BuildConfig.FLAVOR_mode 的替代（B 方案写死 phone，见 PORT_PLAN §7-1）。 */
    public static final String FLAVOR_MODE = "phone";
}
