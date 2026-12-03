package com.github.tvbox.osc.api.loader

import com.github.catvod.utils.Prefers
import org.json.JSONArray
import org.json.JSONObject

// 3.71：AI 去广告“标记广告”存储（按站存用户手工标记的广告元素）。
//
// 存储：Prefers 键 ai_ad_marks，一份 JSON，按 host 分桶：
//   {"example.com": [{"sel": "...", "url": "...", "at": 1234567890}, ...]}
//   sel —— 元素选择器（优先 id，其次特征 class，最后 tag+序号）；
//   url —— 标记时所在页面 URL（只做展示，不参与拦截）；
//   at  —— 标记时间（毫秒时间戳）。
// 每站上限 100 条，超了删最旧的。选择器校验复用 AiAdRuleStore.isPlayerSelector
// （禁命中 video/播放器容器 + 过宽选择器），长度 ≤200。
// BrowserActivity 是 Java 调用方：全部公开方法均加 @JvmStatic。
object AiAdMarkStore {

    const val KEY_MARKS = "ai_ad_marks"
    const val MAX_PER_HOST = 100

    data class Mark(
        val selector: String,
        val pageUrl: String,
        val markedAt: Long
    )

    @JvmStatic
    fun mark(host: String?, selector: String?, pageUrl: String?): Boolean {
        val h = AiAdRuleStore.normalizeHost(host)
        val sel = selector?.trim() ?: ""
        if (h.isEmpty() || sel.isEmpty() || sel.length > 200) return false
        if (AiAdRuleStore.isPlayerSelector(sel)) return false
        val root = loadRoot()
        val arr = root.optJSONArray(h) ?: JSONArray()
        // 已存在同选择器则刷新时间，不重复记。
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (sel == o.optString("sel", "")) {
                o.put("at", System.currentTimeMillis())
                o.put("url", pageUrl ?: "")
                saveRoot(root)
                return true
            }
        }
        val obj = JSONObject()
        obj.put("sel", sel)
        obj.put("url", pageUrl ?: "")
        obj.put("at", System.currentTimeMillis())
        arr.put(obj)
        // 超上限删最旧的（按 at 升序）。
        while (arr.length() > MAX_PER_HOST) {
            var oldest = 0
            var oldestAt = Long.MAX_VALUE
            for (i in 0 until arr.length()) {
                val at = arr.optJSONObject(i)?.optLong("at", Long.MAX_VALUE) ?: Long.MAX_VALUE
                if (at < oldestAt) { oldestAt = at; oldest = i; }
            }
            arr.remove(oldest)
        }
        root.put(h, arr)
        saveRoot(root)
        return true
    }

    @JvmStatic
    fun unmark(host: String?, selector: String?): Boolean {
        val h = AiAdRuleStore.normalizeHost(host)
        val sel = selector?.trim() ?: ""
        if (h.isEmpty() || sel.isEmpty()) return false
        val root = loadRoot()
        val arr = root.optJSONArray(h) ?: return false
        var removed = false
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            if (sel == o.optString("sel", "")) { arr.remove(i); removed = true; }
        }
        if (arr.length() == 0) root.remove(h) else root.put(h, arr)
        if (removed) saveRoot(root)
        return removed
    }

    @JvmStatic
    fun getMarks(host: String?): List<Mark> {
        val h = AiAdRuleStore.normalizeHost(host)
        val out = ArrayList<Mark>()
        if (h.isEmpty()) return out
        val arr = loadRoot().optJSONArray(h) ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sel = o.optString("sel", "")
            if (sel.isEmpty()) continue
            out.add(Mark(sel, o.optString("url", ""), o.optLong("at", 0L)))
        }
        out.sortByDescending { it.markedAt }
        return out
    }

    @JvmStatic
    fun hasMarks(host: String?): Boolean = getMarks(host).isNotEmpty()

    @JvmStatic
    fun clearHost(host: String?) {
        val h = AiAdRuleStore.normalizeHost(host)
        if (h.isEmpty()) return
        val root = loadRoot()
        root.remove(h)
        saveRoot(root)
    }

    @JvmStatic
    fun clearAll() {
        Prefers.put(KEY_MARKS, "")
    }

    // 本站已标记选择器的隐藏 JS（onPageFinished 里注；AI 记录开关关着时也生效，
    // 标记不依赖记录开关）。display:none + remove + MutationObserver 持续清扫，
    // 写法与 AiAdRuleStore.buildSiteJs 的 hide/clean 同款。
    @JvmStatic
    fun buildMarksJs(host: String?): String {
        val marks = getMarks(host)
        if (marks.isEmpty()) return ""
        val sels = JSONArray()
        for (m in marks) sels.put(m.selector)
        return "(function(){if(window.__aiMarkHide)return;window.__aiMarkHide=true;" +
            "var S=" + sels.toString() + ";" +
            "function hide(el){try{el.style.display='none';el.remove();}catch(e){}}" +
            "function clean(root){try{for(var i=0;i<S.length;i++){try{var els=root.querySelectorAll(S[i]);for(var j=0;j<els.length;j++)hide(els[j]);}catch(e){}}}catch(e){}}" +
            "clean(document);" +
            "try{var ob=new MutationObserver(function(){clean(document);});if(document.documentElement)ob.observe(document.documentElement,{childList:true,subtree:true});}catch(e){}" +
            "})();"
    }

    private fun loadRoot(): JSONObject {
        return try {
            val text = Prefers.getString(KEY_MARKS, "")
            if (text.isEmpty()) JSONObject() else JSONObject(text)
        } catch (ignored: Throwable) {
            JSONObject()
        }
    }

    private fun saveRoot(root: JSONObject) {
        try {
            Prefers.put(KEY_MARKS, root.toString())
        } catch (ignored: Throwable) {
        }
    }
}
