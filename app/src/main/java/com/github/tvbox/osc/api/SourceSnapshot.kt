package com.github.tvbox.osc.api

import com.github.tvbox.osc.base.App
import com.github.tvbox.osc.bean.SourceBean
import com.github.tvbox.osc.util.MD5
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.File

/**
 * 1.64：源列表快照。每次配置加载完 / 切源后，把当前订阅的源列表（key/name/api/type/ext）
 * 和上次选的源 key 存到磁盘，按订阅地址分文件（三个订阅互不干扰）。
 * 启动或切订阅时先显示快照，后台配置加载完再替换，不用对着“暂无订阅”干等重扫重载。
 */
object SourceSnapshot {
    private const val PREFIX = "source_snapshot_"

    data class Snapshot(val apiUrl: String, val homeKey: String, val sites: List<SourceBean>)

    private fun fileFor(apiUrl: String): File? {
        val app = App.getInstance() ?: return null
        val md5 = try {
            MD5.encode(apiUrl)
        } catch (_: Throwable) {
            null
        } ?: return null
        return File(app.filesDir, PREFIX + md5)
    }

    fun save(apiUrl: String, sites: List<SourceBean>, homeKey: String) {
        if (apiUrl.isEmpty() || sites.isEmpty()) return
        val file = fileFor(apiUrl) ?: return
        try {
            val root = JsonObject()
            root.addProperty("apiUrl", apiUrl)
            root.addProperty("homeKey", homeKey)
            val arr = JsonArray()
            for (s in sites) {
                val o = JsonObject()
                o.addProperty("key", s.key)
                o.addProperty("name", s.name)
                o.addProperty("api", s.api)
                o.addProperty("type", s.type)
                o.addProperty("ext", s.ext)
                arr.add(o)
            }
            root.add("sites", arr)
            file.writeText(Gson().toJson(root))
        } catch (_: Throwable) {
        }
    }

    /** 删订阅时一起删掉它的快照文件（Jack：删订阅能删干净就可以）。 */
    fun delete(apiUrl: String) {
        if (apiUrl.isEmpty()) return
        try {
            fileFor(apiUrl)?.let { if (it.exists()) it.delete() }
        } catch (_: Throwable) {
        }
    }

    fun load(apiUrl: String): Snapshot? {
        if (apiUrl.isEmpty()) return null
        val file = fileFor(apiUrl) ?: return null
        if (!file.exists()) return null
        return try {
            val root = Gson().fromJson(file.readText(), JsonObject::class.java) ?: return null
            if (root.get("apiUrl")?.asString != apiUrl) return null
            val homeKey = root.get("homeKey")?.asString ?: ""
            val arr = root.getAsJsonArray("sites") ?: return null
            val sites = ArrayList<SourceBean>()
            for (el in arr) {
                if (!el.isJsonObject) continue
                val o = el.asJsonObject
                val bean = SourceBean()
                bean.key = o.get("key")?.asString
                bean.name = o.get("name")?.asString
                bean.api = o.get("api")?.asString
                bean.type = o.get("type")?.asInt ?: 0
                bean.ext = o.get("ext")?.asString
                sites.add(bean)
            }
            if (sites.isEmpty()) null else Snapshot(apiUrl, homeKey, sites)
        } catch (_: Throwable) {
            null
        }
    }
}
