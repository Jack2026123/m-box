package com.github.tvbox.osc.api

import android.text.TextUtils

import com.github.tvbox.osc.bean.SourceBean
import com.github.tvbox.osc.util.LOG

import java.util.HashSet
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WarmQueue(private val owner: ApiConfig, private val spiderLoader: SpiderLoader) {

    private companion object {
        // 1.52 并发预热：最多 10 个蜘蛛并行加载，不再一个一个等。
        private const val WARM_CONCURRENCY = 10
        private const val WARM_TOTAL_TIMEOUT_MS = 15_000L
    }

    private val warmExecutor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "spider-warm") }
    private val warmItemExecutor: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "spider-warm-item") }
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
            // 先收集符合条件的蜘蛛（最多 10 个），再 10 并发一起预热。
            val eligible = ArrayList<SourceBean>()
            // 1.54：首页源的蜘蛛排第一个预热——之前把它排除了，getSort 到首页时才现创建
            // 蜘蛛（py/js 引擎初始化慢），首页就一直转圈。预热后 getCSP 直接拿缓存的蜘蛛。
            // 不要求 searchable：首页加载（homeContent）本来就要用这个蜘蛛。
            if (home != null && home.type == 3 &&
                !sharedSpiderApis.contains(home.jar + "|" + home.api)) {
                val homeWarmKey = home.key + "|" + home.api + "|" + home.jar + "|" + home.ext
                if (spiderLoader.markWarmed(homeWarmKey)) {
                    LOG.i("echo-warm-spider load(home first):" + homeWarmKey)
                    eligible.add(home)
                }
            }
            for (source in sources) {
                if (generation != configGeneration.get()) {
                    LOG.i("echo-warm-spider stop: config changed")
                    return@Runnable
                }
                if (source == null || source.type != 3 || !source.isSearchable()) continue
                if (home != null && TextUtils.equals(home.key, source.key)) continue
                if (sharedSpiderApis.contains(source.jar + "|" + source.api)) continue
                if (eligible.size >= WARM_CONCURRENCY) break
                val warmKey = source.key + "|" + source.api + "|" + source.jar + "|" + source.ext
                if (!spiderLoader.markWarmed(warmKey)) continue
                LOG.i("echo-warm-spider load:" + warmKey)
                eligible.add(source)
            }
            if (eligible.isEmpty()) return@Runnable
            // 10 并发加载：每蜘蛛最多等 10 秒，整批最多等 15 秒，超时不阻塞首页。
            val futures = eligible.map { source ->
                warmItemExecutor.submit(Runnable {
                    if (generation != configGeneration.get()) {
                        LOG.i("echo-warm-spider drop:" + source.key)
                        return@Runnable
                    }
                    // 1.55：暂停时跳过（点的源正在前台加载，后台不再抢资源；resume 会补扫剩下的）。
                    if (paused.get()) {
                        LOG.i("echo-warm-spider skip(paused):" + source.key)
                        return@Runnable
                    }
                    try {
                        owner.getCSP(source)
                    } catch (e: Throwable) {
                        LOG.e("echo-warm-search-spider-error " + source.key + ":" + e.message)
                    }
                })
            }
            val deadline = System.currentTimeMillis() + WARM_TOTAL_TIMEOUT_MS
            for (future in futures) {
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) break
                try {
                    future.get(remain, TimeUnit.MILLISECONDS)
                } catch (e: TimeoutException) {
                    LOG.e("echo-warm-spider timeout")
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                } catch (e: ExecutionException) {
                    LOG.e("echo-warm-search-spider-error:" + e.message)
                }
            }
            LOG.i("echo-warm-spider done")
        })
    }
}
