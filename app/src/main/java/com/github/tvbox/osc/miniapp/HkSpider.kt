package com.github.tvbox.osc.miniapp

import android.content.Context
import android.util.Log
import com.github.catvod.crawler.Spider
import com.github.tvbox.osc.miniapp.engine.MiniAppEngine
import com.github.tvbox.osc.miniapp.engine.MiniAppListItem
import com.github.tvbox.osc.miniapp.engine.MiniAppRule
import com.github.tvbox.osc.miniapp.engine.headerDimension
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 1.51 魔影海阔小程序整套逻辑移植：
 * 规则当 [hk] 源，走标准 Spider 接口 + 标准界面（首页/分类/详情/搜索/播放）。
 * 映射照魔影 HkSiteAdapter：home/category/detail/search/player + toVods/pickCards/pickEpisodes。
 * JS 引擎用现成的 MiniAppHost（Rhino，1.49）。旧的 MiniAppRunActivity 已删，不再自绘列表。
 *
 * 魔影的映射要点（HkSiteAdapter）：
 * - home：分类来自规则 class_name/class_url；列表只取卡片（pickCards：先按规则 colType 筛，
 *   再筛掉动作链接 toast/copy/input/confirm/select/download/hiker://empty，最后全量兜底）；
 *   toVods 只收标题+链接都非空的项，无链接的纯文本（“当前选中…”）和搜索入口卡自然被滤掉。
 * - category：find_rule 按分类+页码跑，同样 pickCards + toVods。
 * - detail：detail_find_rule 跑出详情项，pickEpisodes 取剧集（优先 text_5，否则排除
 *   button/input/header/tab/title/text_1 且链接是 http/@lazyRule=/@rule=/js: 的项）。
 * - search：searchFind 跑搜索（为空时 MiniAppEngine 已兜底用 find_rule）。
 * - player：@lazyRule= 走 resolveLazy 解析出直链，@rule= 走 actionForItem。
 */
class HkSpider(
    private val srcKey: String?,
    private val srcApi: String?,
) : Spider() {

    companion object {
        const val SCHEME = "hk://"
        private const val TAG = "hk-spider"
        private const val CACHE_MAX = 600

        /** vod_id -> 列表项，供详情页取标题/海报/集数用（魔影 HkSiteAdapter.CACHE 同款）。 */
        private val CACHE = ConcurrentHashMap<String, MiniAppListItem>()

        fun ruleTitleOf(api: String?): String = (api ?: "").removePrefix(SCHEME).trim()

        fun ruleFor(api: String?): MiniAppRule? {
            val title = ruleTitleOf(api)
            if (title.isEmpty()) return null
            val item = MiniAppStore.items.value.firstOrNull { it.name == title } ?: return null
            return try {
                MiniAppRule.fromJson(item.ruleJson)
            } catch (e: Throwable) {
                null
            }
        }

        fun typeDisplayName(rule: MiniAppRule): String {
            val t = rule.type.trim()
            if (t.isEmpty() || t.equals("other", ignoreCase = true)) return "小程序"
            return t
        }

        /** 魔影 siteOf 同款站名：标题⁽ʰᵏ⁾┃[类型]。 */
        fun siteName(ruleTitle: String, rule: MiniAppRule): String =
            "$ruleTitle⁽ʰᵏ⁾┃[${typeDisplayName(rule)}]"

        internal fun stripHtml(raw: String): String {
            var s = raw.replace(Regex("<[^>]*>"), "")
            s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&#34;", "\"")
            s = s.trim()
            if (s.startsWith("\"\"")) s = s.substring(2).trim()
            return s
        }

        /** 魔影 isActionUrl：动作链接不是内容。 */
        private fun isActionUrl(url: String): Boolean {
            val u = url.trim().lowercase()
            return u.startsWith("toast://") || u.startsWith("copy://") ||
                u.startsWith("input://") || u.startsWith("confirm://") ||
                u.startsWith("select://") || u.startsWith("download://") ||
                u == "hiker://empty"
        }

        private fun usable(item: MiniAppListItem): Boolean =
            item.title.isNotBlank() && item.url.isNotBlank()
    }

    private var rule: MiniAppRule? = null
    private lateinit var engine: MiniAppEngine

    override fun init(context: Context?) {
        super.init(context)
        val ctx = context?.applicationContext ?: context
        if (ctx != null) {
            engine = MiniAppEngine(ctx)
        }
        rule = ruleFor(srcApi)
        siteKey = srcKey
    }

    private fun engineOrNull(): MiniAppEngine? =
        if (::engine.isInitialized) engine else null

    // ---------- 魔影 pickCards / toVods ----------

    private fun pickCards(items: List<MiniAppListItem>, rule: MiniAppRule): List<MiniAppListItem> {
        if (items.isEmpty()) return emptyList()
        val colType = rule.colType.trim()
        if (colType.isNotEmpty()) {
            val byCol = items.filter { it.type.equals(colType, ignoreCase = true) && usable(it) }
            if (byCol.isNotEmpty()) return byCol
        }
        val noAction = items.filter { usable(it) && !isActionUrl(it.url) }
        if (noAction.isNotEmpty()) return noAction
        return items.filter { usable(it) }
    }

    private fun toVod(item: MiniAppListItem, ruleTitle: String): JSONObject? {
        val id = item.url.trim()
        val name = stripHtml(item.title).trim()
        if (id.isEmpty() || name.isEmpty()) return null
        if (CACHE.size > CACHE_MAX) CACHE.clear()
        CACHE[id] = item
        val j = JSONObject()
        j.put("vod_id", id)
        j.put("vod_name", name)
        j.put("vod_pic", item.pic.trim())
        val remarks = stripHtml(if (item.descMore.isNotEmpty()) item.descMore else item.desc)
        j.put("vod_remarks", remarks)
        j.put("vod_content", stripHtml(item.content))
        j.put("type_name", ruleTitle)
        return j
    }

    private fun toVodList(items: List<MiniAppListItem>, ruleTitle: String): JSONArray {
        val arr = JSONArray()
        for (item in items) {
            toVod(item, ruleTitle)?.let { arr.put(it) }
        }
        return arr
    }

    // ---------- 分类 / 筛选 ----------

    /** 规则 class_name/class_url -> (type_id=classUrl, type_name=className)，魔影 g22.f() 同款。 */
    private fun classesOf(rule: MiniAppRule): List<Pair<String, String>> {
        val names = rule.className.split("&").map { it.trim() }
        val values = rule.classUrl.split("&").map { it.trim() }
        val out = ArrayList<Pair<String, String>>()
        for (i in names.indices) {
            val n = names[i]
            if (n.isEmpty()) continue
            val v = if (i < values.size) values[i] else ""
            out.add(v to n)
        }
        if (out.isEmpty()) out.add("" to rule.title)
        return out
    }

    /**
     * 首页 header 项 -> 标准 filters：{typeId: [{key, name, value: [{n, v}]}]}。
     * 只收 area/year/sort 三个维度；class 维度是分类 tab，不进筛选。
     * tab 行（一项内含 & 分隔的全部选项）拆成多个选项；单项即一个选项。
     */
    private fun filtersOf(items: List<MiniAppListItem>, classes: List<Pair<String, String>>): JSONObject {
        val byDim = LinkedHashMap<String, LinkedHashMap<String, String>>()
        for (item in items) {
            if (item.type != "header") continue
            val dim = headerDimension(item.desc) ?: continue
            if (dim == "class") continue
            val opts = byDim.getOrPut(dim) { LinkedHashMap() }
            if (item.title.contains("&") && item.url.contains("&")) {
                val names = item.title.split("&")
                val values = item.url.split("&")
                for (i in names.indices) {
                    if (i >= values.size) break
                    val n = stripHtml(names[i]).trim()
                    if (n.isNotEmpty()) opts[n] = values[i].trim()
                }
            } else {
                val n = stripHtml(item.title).trim()
                if (n.isNotEmpty()) opts[n] = item.url.trim()
            }
        }
        val filters = JSONObject()
        if (byDim.isEmpty()) return filters
        val arr = JSONArray()
        for ((dim, opts) in byDim) {
            if (opts.isEmpty()) continue
            val f = JSONObject()
            f.put("key", dim)
            f.put("name", when (dim) {
                "area" -> "地区"
                "year" -> "年份"
                "sort" -> "排序"
                else -> dim
            })
            val values = JSONArray()
            for ((n, v) in opts) {
                val o = JSONObject()
                o.put("n", n)
                o.put("v", v)
                values.put(o)
            }
            f.put("value", values)
            arr.put(f)
        }
        for ((typeId, _) in classes) {
            filters.put(typeId, arr)
        }
        return filters
    }

    private fun loadHomeItems(rule: MiniAppRule, page: Int): List<MiniAppListItem>? {
        val eng = engineOrNull() ?: return null
        return when (val res = eng.loadHome(rule, page)) {
            is MiniAppEngine.PageResult.ListPage -> res.items
            is MiniAppEngine.PageResult.Error -> {
                Log.d(TAG, "loadHome fail rule=${rule.title} page=$page err=${res.message}")
                null
            }
        }
    }

    // ---------- Spider 接口 ----------

    override fun homeContent(filter: Boolean): String? {
        val r = rule ?: return null
        val classes = classesOf(r)
        val classArr = JSONArray()
        for ((typeId, typeName) in classes) {
            val c = JSONObject()
            c.put("type_id", typeId)
            c.put("type_name", typeName)
            classArr.put(c)
        }
        val items = loadHomeItems(r, 1) ?: return JSONObject()
            .put("class", classArr)
            .put("filters", JSONObject())
            .put("list", JSONArray()).toString()
        val cards = pickCards(items, r)
        val root = JSONObject()
        root.put("class", classArr)
        root.put("filters", if (filter) filtersOf(items, classes) else JSONObject())
        root.put("list", toVodList(cards, r.title))
        return root.toString()
    }

    override fun homeVideoContent(): String? {
        val r = rule ?: return null
        val items = loadHomeItems(r, 1) ?: return JSONObject().put("list", JSONArray()).toString()
        return JSONObject().put("list", toVodList(pickCards(items, r), r.title)).toString()
    }

    override fun categoryContent(
        tid: String?,
        pg: String,
        filter: Boolean,
        extend: HashMap<String, String>?,
    ): String? {
        val r = rule ?: return null
        val page = pg.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val copy = r.copy()
        if (!tid.isNullOrEmpty()) copy.classUrl = tid
        if (extend != null) {
            for ((k, v) in extend) {
                when (k) {
                    "area" -> copy.areaUrl = v
                    "year" -> copy.yearUrl = v
                    "sort" -> copy.sortUrl = v
                    "class" -> copy.classUrl = v
                }
            }
        }
        val items = loadHomeItems(copy, page) ?: return JSONObject()
            .put("list", JSONArray()).put("page", page).put("pagecount", 9999)
            .put("total", 9999).toString()
        val root = JSONObject()
        root.put("list", toVodList(pickCards(items, copy), r.title))
        root.put("page", page)
        root.put("pagecount", 9999)
        root.put("limit", 20)
        root.put("total", 9999)
        return root.toString()
    }

    // ---------- 详情 / 剧集 ----------

    /** 魔影 pickEpisodes：优先 text_5，否则排除 button/input/header/tab/title/text_1 且链接是可播地址的项。 */
    private fun pickEpisodes(items: List<MiniAppListItem>): List<MiniAppListItem> {
        val usableItems = items.filter { usable(it) }
        val text5 = usableItems.filter { it.type.trim().equals("text_5", ignoreCase = true) }
        if (text5.isNotEmpty()) return text5
        return usableItems.filter { item ->
            val t = item.type.lowercase()
            if (t.contains("button") || t.contains("input") || t.contains("header") ||
                t.contains("tab") || t.contains("title") || t == "text_1"
            ) return@filter false
            val u = item.url.trim()
            if (isActionUrl(u)) return@filter false
            u.startsWith("http://") || u.startsWith("https://") ||
                u.contains("@lazyRule=") || u.contains("@rule=") || u.startsWith("js:")
        }
    }

    override fun detailContent(ids: List<String>?): String? {
        val r = rule ?: return null
        val eng = engineOrNull() ?: return null
        val id = ids?.firstOrNull()?.trim().orEmpty()
        if (id.isEmpty()) return null
        val item = CACHE[id] ?: MiniAppListItem(url = id)
        val detailItems: List<MiniAppListItem> = when {
            id.startsWith("hiker://page/") -> {
                val subRule = eng.routePage(r, id, item) ?: return null
                when (val res = eng.loadHome(subRule, 1)) {
                    is MiniAppEngine.PageResult.ListPage -> res.items
                    is MiniAppEngine.PageResult.Error -> return null
                }
            }
            else -> {
                val dRule = r.copyForDetail(item, 1)
                when (val res = eng.loadHome(dRule, 1)) {
                    is MiniAppEngine.PageResult.ListPage -> res.items
                    is MiniAppEngine.PageResult.Error -> return null
                }
            }
        }
        val vodName = stripHtml(item.title).ifEmpty {
            stripHtml(detailItems.firstOrNull { it.title.isNotBlank() }?.title ?: r.title)
        }
        val vodPic = item.pic.ifEmpty {
            detailItems.firstOrNull { it.pic.isNotBlank() && it.pic != "*" }?.pic ?: ""
        }
        val vodContent = stripHtml(item.content).ifEmpty {
            detailItems.filter { it.type.startsWith("text") || it.type == "long_text" }
                .mapNotNull { stripHtml(it.content.ifEmpty { it.desc }).takeIf { s -> s.isNotEmpty() } }
                .firstOrNull() ?: stripHtml(item.desc)
        }
        val episodes = pickEpisodes(detailItems)
        val playUrl = episodes.joinToString("#") { ep ->
            "${stripHtml(ep.title).trim()}\$${ep.url.trim()}"
        }
        val vod = JSONObject()
        vod.put("vod_id", id)
        vod.put("vod_name", vodName)
        vod.put("vod_pic", vodPic)
        vod.put("vod_content", vodContent)
        vod.put("vod_remarks", stripHtml(if (item.descMore.isNotEmpty()) item.descMore else item.desc))
        vod.put("type_name", r.title)
        vod.put("vod_play_from", "默认")
        vod.put("vod_play_url", playUrl)
        return JSONObject().put("list", JSONArray().put(vod)).toString()
    }

    // ---------- 搜索 ----------

    private fun searchPage(keyword: String, page: Int): String? {
        val r = rule ?: return null
        val eng = engineOrNull() ?: return null
        return when (val res = eng.search(r, keyword, page)) {
            is MiniAppEngine.PageResult.ListPage -> {
                val root = JSONObject()
                root.put("list", toVodList(pickCards(res.items, r), r.title))
                root.put("page", page)
                root.put("pagecount", 9999)
                root.put("total", 9999)
                root.toString()
            }
            is MiniAppEngine.PageResult.Error -> {
                Log.d(TAG, "search fail rule=${r.title} kw=$keyword err=${res.message}")
                JSONObject().put("list", JSONArray()).toString()
            }
        }
    }

    override fun searchContent(key: String?, quick: Boolean): String? =
        searchPage(key ?: "", 1)

    override fun searchContent(key: String?, quick: Boolean, pg: String?): String? =
        searchPage(key ?: "", pg?.toIntOrNull()?.coerceAtLeast(1) ?: 1)

    // ---------- 播放 ----------

    private fun playerJson(url: String, headers: Map<String, String>, parse: Int = 0): String {
        val root = JSONObject()
        root.put("parse", parse)
        root.put("url", url)
        if (headers.isNotEmpty()) {
            val h = JSONObject()
            for ((k, v) in headers) h.put(k, v)
            root.put("header", h)
        }
        return root.toString()
    }

    override fun playerContent(flag: String?, id: String, vipFlags: List<String>?): String? {
        val r = rule ?: return null
        val eng = engineOrNull() ?: return null
        val raw = id.trim()
        if (raw.isEmpty()) return null
        // @lazyRule=：走 resolveLazy 解析出直链（魔影 search/player 同款）。
        if (raw.contains("@lazyRule=")) {
            return when (val lazy = eng.resolveLazy(r, raw)) {
                is MiniAppEngine.LazyResult.Play -> playerJson(lazy.url, lazy.headers)
                is MiniAppEngine.LazyResult.Route -> playerJson(lazy.url, emptyMap(), parse = 1)
                else -> null
            }
        }
        // @rule=：走 actionForItem 解析。
        if (raw.contains("@rule=")) {
            val item = MiniAppListItem(url = raw)
            return when (val act = eng.actionForItem(r, item, 1)) {
                is MiniAppEngine.ItemAction.Play -> playerJson(act.url, act.headers)
                else -> playerJson(raw, emptyMap(), parse = 1)
            }
        }
        // 直链。
        val (url, headers) = eng.playDataForUrl(raw)
        return playerJson(url, headers)
    }
}
