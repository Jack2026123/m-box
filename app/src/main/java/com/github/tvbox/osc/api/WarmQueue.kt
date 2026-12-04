package com.github.tvbox.osc.api

import android.text.TextUtils

import com.github.tvbox.osc.bean.SourceBean
import com.github.tvbox.osc.util.LOG

import java.util.HashSet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WarmQueue(private val owner: ApiConfig, private val spiderLoader: SpiderLoader) {

    private companion object {
        // 2026-12-04 切源秒开：WARM_CONCURRENCY 现在是后台 worker 数（10 并发建蜘蛛），
        // 不再是“只预热 10 个”的总量上限。原来每轮只收 10 个、整批最多等 15 秒就停，
        // 728 个源里绝大多数 py 源永远是冷的，切过去现建蜘蛛（Python 初始化 + 下
        // 载 .py + 导入）要转圈几秒到几十秒，JAR 源没有这一步所以秒开。
        // 现在：后台 10 worker 持续把全部 py 源的蜘蛛建完进缓存（建一次复用），
        // 切源命中缓存就秒开；前台切源/搜索不依赖预热（直通执行），预热只是让缓存提前热起来。
        private const val WARM_CONCURRENCY = 10
    }

    private val warmExecutor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "spider-warm") }
    // 有界 worker 池：10 线程持续建蜘蛛；原来是无界 cached 池，一次提交几百个会起几百线程。
    private val warmItemExecutor: ExecutorService = Executors.newFixedThreadPool(WARM_CONCURRENCY) { r -> Thread(r, "spider-warm-item") }
    private val configGeneration = AtomicInteger()
    // 1.55：点源暂停后台预热——点哪个源就停下并发预热，集中火力先加载点的那个，
    // 加载完再继续并发其余源。paused 时新任务直接跳过（已在跑的不打断，等它自己完），
    // resume 时重新触发一轮预热（markWarmed 会跳过已预热的，只补剩下的）。
    private val paused = AtomicBoolean(false)

    fun setPaused(p: Boolean) {
        paused.set(p)
        LOG.i("echo-warm-spider paused=$p")
    }

    fun isPaused(): Boolean = paused.get()

    fun bumpGeneration() {
        configGeneration.incrementAndGet()
    }

    fun warmSearchSpiders(sources: List<SourceBean?>, home: SourceBean?) {
        val sharedSpiderApis: MutableSet<String> = HashSet()
        val spiderApis: MutableSet<String> = HashSet()
        for (source in sources) {
            if (source == null || source.type != 3) continue
            val spiderApiKey = source.jar + "|" + source.api
            if (!spiderApis.add(spiderApiKey)) sharedSpiderApis.add(spiderApiKey)
        }
        val generation = configGeneration.get()
        warmExecutor.execute(Runnable {
            LOG.i("echo-warm-spider start")
            // 收集全部符合条件的 py 源（不再只收 10 个）：首页源排第一，其余按配置顺序。
            // 1.54：首页源的蜘蛛排第一个预热——之前把它排除了，getSort 到首页时才现创建
            // 蜘蛛（py/js 引擎初始化慢），首页就一直转圈。预热后 getCSP 直接拿缓存的蜘蛛。
            // 不要求 searchable：首页加载（homeContent）本来就要用这个蜘蛛；切源也可能
            // 切到不可搜的源，所以这里全部 type==3 的源都预热，不只搜得到的。
            val eligible = ArrayList<Pair<SourceBean, String>>()
            if (home != null && home.type == 3 &&
                !sharedSpiderApis.contains(home.jar + "|" + home.api)) {
                val homeWarmKey = home.key + "|" + home.api + "|" + home.jar + "|" + home.ext
                if (spiderLoader.markWarmed(homeWarmKey)) {
                    LOG.i("echo-warm-spider load(home first):" + homeWarmKey)
                    eligible.add(home to homeWarmKey)
                }
            }
            for (source in sources) {
                if (generation != configGeneration.get()) {
                    LOG.i("echo-warm-spider stop: config changed")
                    return@Runnable
                }
                if (source == null || source.type != 3) continue
                if (home != null && TextUtils.equals(home.key, source.key)) continue
                if (sharedSpiderApis.contains(source.jar + "|" + source.api)) continue
                val warmKey = source.key + "|" + source.api + "|" + source.jar + "|" + source.ext
                if (!spiderLoader.markWarmed(warmKey)) continue
                eligible.add(source to warmKey)
            }
            if (eligible.isEmpty()) return@Runnable
            // 全部提交给 10 worker 后台持续建，不再等 15 秒就停：前台不阻塞，
            // worker 池慢慢把队列排完，建好的蜘蛛进缓存，切源/搜索命中缓存就秒开。
            LOG.i("echo-warm-spider submit: " + eligible.size + " sources")
            for ((source, warmKey) in eligible) {
                warmItemExecutor.submit(Runnable {
                    if (generation != configGeneration.get()) {
                        LOG.i("echo-warm-spider drop:" + source.key)
                        return@Runnable
                    }
                    // 1.55：暂停时跳过（点的源正在前台加载，后台不再抢资源）。
                    // 跳过时取消已标记，让 resume 重新触发时再补（否则这个源永远不再预热）。
                    if (paused.get()) {
                        LOG.i("echo-warm-spider skip(paused):" + source.key)
                        spiderLoader.unmarkWarmed(warmKey)
                        return@Runnable
                    }
                    try {
                        owner.getCSP(source)
                    } catch (e: Throwable) {
                        LOG.e("echo-warm-search-spider-error " + source.key + ":" + e.message)
                    }
                })
            }
            LOG.i("echo-warm-spider submitted")
        })
    }
}
