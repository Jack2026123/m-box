package com.github.tvbox.osc.api

import android.os.Environment
import com.github.catvod.utils.Prefers
import com.github.tvbox.osc.io.toClanApi
import com.github.tvbox.osc.util.HawkConfig
import com.github.tvbox.osc.util.KV
import com.google.gson.JsonObject

object LocalSourceHook {

    @JvmStatic
    fun inject(configUrl: String, obj: JsonObject) {
        try {
            if (!Prefers.getBoolean("local_source_enabled", false)) return
            val settings = LocalSource.loadSettings()
            if (LocalSource.enabledDirs(settings).isEmpty()) return
            if (isUserOwnedLocalConfig(configUrl)) return
            val generated = LocalSource.buildCached(Prefers.getBoolean("local_source_auto", true)) ?: return
            LocalSource.expandConfigPaths(obj, configUrl)
            LocalSource.pruneForeignLocal(obj, configUrl)
            // 2.01 起彻底分开：不再把本地生成的站追加进在线接口，
            // 每个接口只看自己的站（a 接口不出现 b 订阅接口的东西）。
            LocalSource.writeBack(generated, false)
        } catch (ignored: Throwable) {
        }
    }

    // 1.41：扫描后自动建本地源订阅——每文件夹一份生成文件，订阅里就是几个接口。
    // 条目名按文件夹区分（自动本地源-最新 / 自动本地源-海豚湾）；自定义文件名同样生效。
    // 已存在同 URL 的条目时不重复建；名字还是默认的「自动本地源」时换成带文件夹的区分名，用户改过的名字不动。
    @JvmStatic
    fun ensureLocalSubscription(generatedPath: String?) {
        try {
            if (generatedPath.isNullOrEmpty()) return
            val storageRoot = Environment.getExternalStorageDirectory().absolutePath
            val url = toClanApi(generatedPath, storageRoot) ?: return
            val list = ArrayList(KV.get(HawkConfig.SUBSCRIBE_LIST, ArrayList<String>()))
            val entryName = LocalSource.generatedEntryName(generatedPath)
            val idx = list.indexOfFirst { it.substringAfter("\t", "") == url }
            if (idx < 0) {
                list.add("$entryName\t$url")
                KV.put(HawkConfig.SUBSCRIBE_LIST, list)
            } else {
                val oldName = list[idx].substringBefore("\t", "")
                if (oldName == "自动本地源" && oldName != entryName) {
                    list[idx] = "$entryName\t$url"
                    KV.put(HawkConfig.SUBSCRIBE_LIST, list)
                }
            }
        } catch (ignored: Throwable) {
        }
    }

    // 1.41：按文件夹生成时，每文件夹的生成文件各建一条订阅（勾几个文件夹就建几个）。
    @JvmStatic
    fun ensureLocalSubscriptions(paths: List<String>?) {
        if (paths == null) return
        for (p in paths) ensureLocalSubscription(p)
    }

    private fun isUserOwnedLocalConfig(configUrl: String?): Boolean {
        val url = configUrl?.trim().orEmpty()
        if (url.isEmpty()) return false
        val path = LocalSource.configFilePath(url)
        if (path.isEmpty()) return false
        // 1.41：任一文件夹的自动本地源.json 都算生成的（不是用户自己的订阅）。
        return !LocalSource.isGeneratedPath(path)
    }
}
