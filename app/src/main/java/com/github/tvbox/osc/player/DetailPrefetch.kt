package com.github.tvbox.osc.player

import com.github.tvbox.osc.util.LOG
import org.json.JSONObject

/**
 * 秒播优化：详情页预取。
 * 进详情页、详情加载完成后，在后台拿默认线路/续播集的播放地址，结果存在这里；
 * 点播放时 PlaybackPreload.consumeResult 先查下一集缓存、再查这里，命中就直接走
 * 已解析的结果，跳过整轮蜘蛛解析。NB 限时地址不进缓存（3 秒作废），见
 * DetailViewModel.onDetailPrefetchResult 的校验。
 * 与 PreloadCoordinator 的下一集缓存同一套 TTL/容量策略（180 秒、最多 5 条）。
 */
object DetailPrefetch {

    private class Entry(val info: JSONObject, val at: Long)

    private val cache = LinkedHashMap<String, Entry>()

    @Synchronized
    fun put(key: String, info: JSONObject) {
        val now = System.currentTimeMillis()
        val it = cache.entries.iterator()
        while (it.hasNext()) {
            if (PreloadCachePolicy.isExpired(now, it.next().value.at)) it.remove()
        }
        cache[key] = Entry(info, now)
        val keys = cache.keys.iterator()
        while (PreloadCachePolicy.sizeExceeded(cache.size) && keys.hasNext()) {
            keys.next()
            keys.remove()
        }
        LOG.i("echo-detail-prefetch-put: " + key + " size=" + cache.size)
    }

    @Synchronized
    fun consume(key: String?): JSONObject? {
        if (key == null) return null
        val entry = cache.remove(key) ?: return null
        if (PreloadCachePolicy.isExpired(System.currentTimeMillis(), entry.at)) {
            LOG.i("echo-detail-prefetch-expired: " + key)
            return null
        }
        LOG.i("echo-detail-prefetch-hit: " + key)
        return entry.info
    }

    @Synchronized
    fun clear() {
        cache.clear()
    }
}
