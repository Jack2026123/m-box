package com.github.tvbox.osc.player.imagesearch

import android.graphics.Bitmap
import com.github.catvod.net.OkHttp
import com.github.tvbox.osc.util.HawkConfig
import com.github.tvbox.osc.util.KV
import com.github.tvbox.osc.util.LOG
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import java.util.Collections

/**
 * 识图二合一之二：找图出处（反向识图），跟 avscan 的找片并列。
 *
 * 1.94：识图页顶上 找片 / 找图出处 切换；播放页 🔍 截帧、分享图进来都能切。
 * 找图走两个服务并行（有兜底：一个挂了只回另一个的结果）：
 * - IQDB（iqdb.org）：免费、不用 key，搜 Danbooru / Gelbooru / Sankaku /
 *   yande.re / e-shuushuu / Zerochan / Konachan 等图站，POST 传图回 HTML，
 *   每条一个 div>table，里面有 "NN% similarity"、图站链接和缩略图。
 * - SauceNAO（saucenao.com）：要用户自己填免费 Key（跟 AI 助手填 key 一个
 *   路子，saucenao.com 注册就有，免费每天 200 次），POST 传图回 JSON，
 *   results[].header.similarity + data.ext_urls。没填 key 就只用 IQDB。
 * ascii2d 试过：POST 直接回 Cloudflare 403（带 token 也一样），App 里
 * 过不去，不要了。
 *
 * IQDB 跟 avscan 一个毛病：任何图都回一堆低分结果，必须按相似度分档显示，
 * 不许假装搜到了——分档照抄 ImageSearchApi（>=85 可信 / >=70 参考）。
 * 缩略图走 OkHttp 内存直取（不落盘），回调跑在后台线程，调用方自己贴回主线程。
 */
object ReverseImageApi {

    /** 识图页的模式：找片（avscan）/ 找图出处（反搜）。播放页弹窗和分享页共用。 */
    enum class ImageSearchMode { VIDEO, REVERSE }

    data class ReverseMatch(
        val title: String,
        val url: String,
        val similarity: Double,
        val service: String,
        val thumb: String,
    )

    /** 回调跑在后台线程，调用方自己 post 回主线程（仿 ImageSearchApi 的回调套路）。 */
    interface SearchCallback {
        fun onSuccess(results: List<ReverseMatch>, ms: Long)
        fun onError(message: String)
    }

    private const val IQDB_BASE = "https://iqdb.org"
    private const val SAUCENAO_BASE = "https://saucenao.com"
    private const val READ_TIMEOUT_MS = 60_000L

    const val UA = ImageSearchApi.UA

    /** SauceNAO 免费 Key：用户自己填，不填就只用 IQDB。 */
    fun sauceNaoKey(): String = KV.get(HawkConfig.SAUCENAO_API_KEY, "")

    fun setSauceNaoKey(value: String) {
        KV.put(HawkConfig.SAUCENAO_API_KEY, value.trim())
    }

    private fun shortErr(e: Exception): String {
        return e.javaClass.simpleName + "：" + (e.message ?: "").take(60)
    }

    /**
     * 上传一张 JPEG 找图出处。IQDB 和 SauceNAO（有 key 才跑）并行，
     * 合并后按相似度倒序、按链接去重、只留前 10。两个都失败才回错，
     * 一个失败只回另一个的结果（有兜底）。
     */
    fun search(jpgBytes: ByteArray, callback: SearchCallback) {
        if (jpgBytes.size < 100) {
            callback.onError("图片太小或读不出来")
            return
        }
        Thread({
            val t0 = System.currentTimeMillis()
            val results = Collections.synchronizedList(ArrayList<ReverseMatch>())
            val errors = Collections.synchronizedList(ArrayList<String>())
            val jobs = ArrayList<Thread>()
            jobs.add(Thread({
                try {
                    results.addAll(searchIqdb(jpgBytes))
                } catch (e: Exception) {
                    errors.add("IQDB：" + shortErr(e))
                    LOG.i("[revsrch] iqdb fail " + shortErr(e))
                }
            }, "revsrch-iqdb"))
            val key = sauceNaoKey()
            if (key.isNotBlank()) {
                jobs.add(Thread({
                    try {
                        results.addAll(searchSauceNao(jpgBytes, key))
                    } catch (e: Exception) {
                        errors.add("SauceNAO：" + shortErr(e))
                        LOG.i("[revsrch] saucenao fail " + shortErr(e))
                    }
                }, "revsrch-saucenao"))
            }
            jobs.forEach { it.start() }
            jobs.forEach { it.join(75_000L) }
            val merged = results
                .distinctBy { if (it.url.isNotEmpty()) it.url else it.title + it.similarity }
                .sortedByDescending { it.similarity }
                .take(10)
            val cost = System.currentTimeMillis() - t0
            LOG.i("[revsrch] done " + merged.size + " 条 " + cost + "ms err=" + errors.joinToString("；"))
            if (merged.isEmpty()) {
                callback.onError(if (errors.isEmpty()) "没搜到" else errors.joinToString("；"))
            } else {
                callback.onSuccess(merged, cost)
            }
        }, "revsrch-search").start()
    }

    /** IQDB：POST 传图，回 HTML 结果页。 */
    private fun searchIqdb(jpgBytes: ByteArray): List<ReverseMatch> {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "shot.jpg", jpgBytes.toRequestBody("image/jpeg".toMediaTypeOrNull()))
            .build()
        val request = Request.Builder()
            .url("$IQDB_BASE/")
            .post(body)
            .addHeader("User-Agent", UA)
            .addHeader("Referer", "$IQDB_BASE/")
            .addHeader("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()
        OkHttp.client(READ_TIMEOUT_MS).newCall(request).execute().use { res ->
            if (res.code != 200) throw IllegalStateException("HTTP " + res.code)
            return parseIqdb(res.body.string())
        }
    }

    /**
     * IQDB 结果页：每条一个 div>table，
     * <tr><td class='image'><a href='图站链接'><img src='缩略图' alt='Rating: .. Tags: ..'>
     * <tr><td><img class='service-icon'>图站名
     * <tr><td>WxH [分级]
     * <tr><td>NN% similarity
     * 只认带 similarity 的表，没相似度的不要。
     */
    private fun parseIqdb(html: String): List<ReverseMatch> {
        val out = ArrayList<ReverseMatch>()
        val doc = Jsoup.parse(html)
        val simRe = Regex("(\\d+(?:\\.\\d+)?)%")
        for (table in doc.select("div > table")) {
            val simCell = table.select("td:contains(similarity)").firstOrNull() ?: continue
            val sim = simRe.find(simCell.text())?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            val link = table.select("td.image a[href]").firstOrNull() ?: continue
            val url = link.attr("href").trim()
            if (url.isEmpty()) continue
            val img = table.select("td.image img[src]").firstOrNull()
            val thumbRaw = img?.attr("src")?.trim().orEmpty()
            val serviceCell = table.select("td:has(img.service-icon)").firstOrNull()
            val service = serviceCell?.ownText()?.trim().orEmpty().ifEmpty { "IQDB" }
            val alt = img?.attr("alt")?.trim().orEmpty()
            val title = alt.removePrefix("Rating:").trim().take(120).ifEmpty { service }
            out.add(
                ReverseMatch(
                    title = title,
                    url = url,
                    similarity = sim,
                    service = "IQDB · $service",
                    thumb = thumbRaw,
                ),
            )
        }
        return out
    }

    /** SauceNAO：POST 传图，回 JSON（output_type=2）。 */
    private fun searchSauceNao(jpgBytes: ByteArray, apiKey: String): List<ReverseMatch> {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "shot.jpg", jpgBytes.toRequestBody("image/jpeg".toMediaTypeOrNull()))
            .build()
        val url = "$SAUCENAO_BASE/search.php?output_type=2&numres=8&db=999&api_key=" + apiKey
        val request = Request.Builder()
            .url(url)
            .post(body)
            .addHeader("User-Agent", UA)
            .addHeader("Accept", "application/json")
            .build()
        OkHttp.client(READ_TIMEOUT_MS).newCall(request).execute().use { res ->
            if (res.code != 200) throw IllegalStateException("HTTP " + res.code)
            return parseSauceNao(res.body.string())
        }
    }

    /**
     * SauceNAO JSON：header.status 非 0 是报错（没 key 是 -1，key 错、超限
     * 也有对应文案），results[] 每条 header.similarity 是字符串分数、
     * header.thumbnail 是缩略图、data.ext_urls[0] 是出处链接、data.title
     * 没有时拿 member_name / source 顶。
     */
    private fun parseSauceNao(json: String): List<ReverseMatch> {
        val out = ArrayList<ReverseMatch>()
        val root = JSONObject(json)
        val header = root.optJSONObject("header")
        if (header != null && header.optInt("status", -1) != 0) {
            throw IllegalStateException(header.optString("message", "SauceNAO 报错").take(80))
        }
        val results = root.optJSONArray("results") ?: return out
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val h = item.optJSONObject("header") ?: continue
            val sim = h.optString("similarity", "0").toDoubleOrNull() ?: 0.0
            val thumb = h.optString("thumbnail", "")
            val d = item.optJSONObject("data") ?: continue
            val title = d.optString("title", "").ifEmpty {
                d.optString("member_name", "").ifEmpty { d.optString("source", "") }
            }.take(120)
            val urls = d.optJSONArray("ext_urls")
            val url = if (urls != null && urls.length() > 0) urls.optString(0, "") else ""
            if (url.isEmpty() && title.isEmpty()) continue
            out.add(
                ReverseMatch(
                    title = title.ifEmpty { "SauceNAO" },
                    url = url,
                    similarity = sim,
                    service = "SauceNAO",
                    thumb = thumb,
                ),
            )
        }
        return out
    }

    /**
     * 缩略图内存直取（不落盘）：IQDB 的是站内相对路径（/danbooru/...），
     * SauceNAO 的是绝对地址；相对的补 IQDB 前缀，// 开头的补 https:。
     * 照 ImageSearchApi.fetchThumb 的路子，进程内缓存超 240 条清空。
     */
    private val thumbCache = LinkedHashMap<String, Bitmap>()

    fun fetchThumb(rawUrl: String, callback: (Bitmap?) -> Unit) {
        val url = when {
            rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
            rawUrl.startsWith("//") -> "https:" + rawUrl
            rawUrl.startsWith("/") -> IQDB_BASE + rawUrl
            rawUrl.isEmpty() -> {
                callback(null)
                return
            }
            else -> rawUrl
        }
        synchronized(thumbCache) {
            thumbCache[url]?.let {
                callback(it)
                return
            }
        }
        Thread({
            try {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .addHeader("User-Agent", UA)
                    .addHeader("Referer", if (url.contains("saucenao.com")) "$SAUCENAO_BASE/" else "$IQDB_BASE/")
                    .build()
                var done = false
                OkHttp.client(READ_TIMEOUT_MS).newCall(request).execute().use { res ->
                    if (res.code == 200) {
                        val bytes = res.body.bytes()
                        if (bytes.isNotEmpty()) {
                            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                synchronized(thumbCache) {
                                    if (thumbCache.size > 240) thumbCache.clear()
                                    thumbCache[url] = bmp
                                }
                                callback(bmp)
                                done = true
                            }
                        }
                    }
                    if (!done) callback(null)
                }
            } catch (e: Exception) {
                LOG.e("revsrch", e)
                callback(null)
            }
        }, "revsrch-thumb").start()
    }
}
