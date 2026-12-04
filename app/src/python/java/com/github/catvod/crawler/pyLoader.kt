package com.github.catvod.crawler

import android.os.Build
import android.util.Log

import com.github.catvod.crawler.python.IPyLoader
import com.github.tvbox.osc.base.App
import com.github.tvbox.osc.util.LOG
import com.github.tvbox.osc.util.SpiderReaper
import com.undcover.freedom.pyramid.PythonLoader
import com.undcover.freedom.pyramid.PythonSpider

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class pyLoader : IPyLoader {
    // 2026-12-04 搜索提速：删掉全局 creationLock。之前建蜘蛛全串行——一个蜘蛛
    // init 慢/卡住（远端 .py 下载、模块导入，最多等 30 秒）就堵住其他所有站的
    // 创建，前 32 个信号量全占着，搜 18 秒界面还是空的。muse 的 PyLoader 就是
    // 锁外创建 + putIfAbsent 去重（“某蜘蛛 init 缓慢或卡住，不再堵住其他站点”）。
    // 这里照做：创建在锁外，spiders 是 ConcurrentHashMap，putIfAbsent 去重；
    // Python 解释器是单例，GIL 会串行 Python 层的导入，HTTP 部分释放 GIL 可并行。
    @Volatile
    private var pythonLoader: PythonLoader? = null
    private val spiders: ConcurrentHashMap<String, Spider> = ConcurrentHashMap()
    private var lastConfig: String? = null // 记录上次的配置
    private val clearGeneration: AtomicLong = AtomicLong(0)

    override fun clear() {
        clearGeneration.incrementAndGet()
        spiders.clear()
        lastConfig = null
        recentPyKey = null
        pythonLoader?.invalidate()
    }

    override fun setConfig(jsonStr: String?) {
        if (!isPythonSupported()) {
            Log.w("PyLoader", "python32 is disabled on Android 16+ 32-bit process.")
            return
        }
        if (jsonStr != null && jsonStr != lastConfig) {
            Log.i("PyLoader", "echo-setConfig 初始化json ")
            getPythonLoader().setConfig(jsonStr)
            lastConfig = jsonStr
        }
    }

    private var recentPyKey: String? = null

    override fun setRecentPyKey(key: String?) {
        recentPyKey = key
    }

    override fun getSpider(key: String, cls: String?, ext: String?): Spider {
        if (!isPythonSupported()) {
            Log.w("PyLoader", "python32 is disabled on Android 16+ 32-bit process.")
            return SpiderNull()
        }
        val cached = spiders[key]
        if (cached != null) {
            Log.i("PyLoader", "echo-getSpider spider缓存: $key")
            return cached
        }
        val generation = clearGeneration.get()
        val sp: Spider
        try {
            Log.i("PyLoader", "echo-getSpider url: $cls")
            // 锁外创建：不复用全局 creationLock，慢蜘蛛不再堵住其他站。
            sp = getPythonLoader().getSpider(key, cls, ext)
        } catch (th: Throwable) {
            LOG.e("pyLoader", th)
            return SpiderNull()
        }
        if (sp is SpiderNull) return sp
        if (generation != clearGeneration.get()) return SpiderNull()
        Log.i("PyLoader", "echo-getSpider 加载spider: $key")
        return spiders.putIfAbsent(key, sp) ?: sp
    }

    override fun proxyInvoke(params: Map<String, String>?): Array<Any?>? {
        return proxyInvoke(params, recentPyKey)
    }

    override fun proxyInvoke(params: Map<String, String>?, key: String?): Array<Any?>? {
        if (!isPythonSupported()) return null
        if (key == null || key.isEmpty()) return null
        LOG.i("echo-recentPyKey$key")
        try {
            val spider = spiders[key]
            if (spider !is PythonSpider) return null
            return SpiderReaper.track(spider) { spider.proxyLocal(params) }
        } catch (th: Throwable) {
            LOG.i("echo-proxyInvoke_Throwable:---" + th.message)
            LOG.e("pyLoader", th)
        }
        return null
    }

    private fun getPythonLoader(): PythonLoader {
        val cached = pythonLoader
        if (cached != null) return cached
        // 只锁单例初始化本身（解释器启动一次），不锁蜘蛛创建。
        synchronized(this) {
            val again = pythonLoader
            if (again != null) return again
            val app = requireNotNull(App.getInstance()) { "app instance not ready" }
            val created = PythonLoader.getInstance().setApplication(app)
            pythonLoader = created
            return created
        }
    }

    private fun isPythonSupported(): Boolean {
        if (Build.VERSION.SDK_INT < 36) return true
        if (Build.VERSION.SDK_INT < 23) return true
        return android.os.Process.is64Bit()
    }
}
