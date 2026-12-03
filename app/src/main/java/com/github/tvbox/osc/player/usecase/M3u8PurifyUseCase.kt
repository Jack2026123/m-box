package com.github.tvbox.osc.player.usecase

import android.content.Context
import android.widget.Toast
import com.github.tvbox.osc.R
import com.github.tvbox.osc.base.App
import com.github.tvbox.osc.server.ControlManager
import com.github.tvbox.osc.server.RemoteServer
import com.github.tvbox.osc.util.FloatLog
import com.github.tvbox.osc.util.LOG
import com.github.tvbox.osc.util.LanguageManager
import com.github.tvbox.osc.util.M3u8
import com.github.tvbox.osc.util.RegexUtils
import com.github.tvbox.osc.util.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.MalformedURLException
import java.net.URL
import java.util.HashMap
import kotlin.coroutines.coroutineContext

class M3u8PurifyUseCase(context: Context, private val callback: Callback) {

    interface Callback {
        fun startPlayUrl(url: String?, headers: HashMap<String, String>?)

        fun onM3u8ProxyUrl(proxyUrl: String?, sourceUrl: String?)
    }

    private fun str(resId: Int, vararg args: Any?): String {
        val app = App.getInstance() ?: return ""
        return LanguageManager.localized(app).getString(resId, *args)
    }

    private val context: Context = context.applicationContext

    private val scope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    fun playM3u8(url: String, headers: HashMap<String, String>?) {
        if (url.contains("url=")) {
            callback.startPlayUrl(url, headers)
            return
        }
        cancelActive()
        FloatLog.append("app", null, "m3u8 purify start url=" + url)
        val round = scope.launch {
            val content = try {
                request(url, headers)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LOG.e("echo-m3u8请求错误1: " + e)
                FloatLog.append("app", null, "m3u8 purify fetch error fallback url=" + url)
                deliver { callback.startPlayUrl(url, headers) }
                return@launch
            }
            if (!content.startsWith("#EXTM3U")) {
                deliver { callback.startPlayUrl(url, headers) }
                return@launch
            }
            val forwardUrl = extractForwardUrl(url, content)
            // 修复 m3u8 净化卡死（净化无兜底）：processM3u8Content / fetchAndProcessForwardUrl
            // 原先不在 try-catch 里，M3u8.purify 一旦抛异常协程直接死掉，回调一次都不走，播放器
            // 永远收不到地址。包起来，异常时回落到播原地址（有广告也比黑屏强）。
            try {
                if (forwardUrl.isEmpty()) {
                    LOG.i("echo-m3u81-to-play")
                    processM3u8Content(url, content, headers)
                } else {
                    FloatLog.append("app", null, "m3u8 purify forward=" + forwardUrl)
                    fetchAndProcessForwardUrl(forwardUrl, headers, url)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LOG.e("echo-m3u8净化异常回落原地址: " + e)
                FloatLog.append("app", null, "m3u8 purify error fallback url=" + url + " err=" + e)
                deliver { callback.startPlayUrl(url, headers) }
            }
        }
        activeJob = round
    }

    private suspend fun deliver(block: () -> Unit) {
        if (activeJob === coroutineContext[Job]) activeJob = null
        block()
    }

    private suspend fun request(url: String, headers: HashMap<String, String>?): String {
        return Http.get(url) {
            if (headers != null) {
                for ((key, value) in headers) {
                    this.headers(key, value)
                }
            }
        }
    }

    private fun extractForwardUrl(baseUrl: String, content: String): String {
        val lines = RegexUtils.getPattern("\\r?\\n").split(content, -1)
        for (i in lines.indices) {
            val line = lines[i].trim { it <= ' ' }
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                for (j in i + 1 until lines.size) {
                    val targetLine = lines[j].trim { it <= ' ' }
                    if (targetLine.isEmpty()) continue
                    if (isValidM3u8Line(targetLine)) {
                        return resolveForwardUrl(baseUrl, targetLine)
                    }
                }
            }
        }
        return ""
    }

    private fun isValidM3u8Line(line: String): Boolean {
        return !line.startsWith("#") && (line.endsWith(".m3u8") || line.contains(".m3u8?"))
    }

    private suspend fun processM3u8Content(url: String, content: String, headers: HashMap<String, String>?) {
        val basePath = getBasePath(url)
        val (purified, adCount) = purifyLock.withLock {
            withContext(Dispatchers.IO) {
                val result = M3u8.purify(basePath, content, url, headers)
                result to M3u8.currentAdCount
            }
        }
        if (purified == null || adCount == 0) {
            LOG.i("echo-m3u8内容解析：未检测到广告")
            FloatLog.append("app", null, "m3u8 purify no ad, play original url=" + url)
            deliver { callback.startPlayUrl(url, headers) }
        } else {
            val key = RemoteServer.putM3u8Content(purified)
            val proxyUrl = ControlManager.get().getAddress(true) + "proxyM3u8?k=" + key
            FloatLog.append("app", null, "m3u8 purify removed=" + adCount + " proxy=" + proxyUrl)
            deliver {
                callback.onM3u8ProxyUrl(proxyUrl, url)
                callback.startPlayUrl(proxyUrl, headers)
            }
            Toast.makeText(context, str(R.string.toast_ads_removed, adCount), Toast.LENGTH_SHORT).show()
        }
    }

    private suspend fun fetchAndProcessForwardUrl(
        forwardUrl: String,
        headers: HashMap<String, String>?,
        fallbackUrl: String,
    ) {
        val content = try {
            request(forwardUrl, headers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.e("echo-重定向 m3u8 请求错误: " + e)
            FloatLog.append("app", null, "m3u8 purify forward fetch error fallback=" + fallbackUrl)
            deliver { callback.startPlayUrl(fallbackUrl, headers) }
            return
        }
        LOG.i("echo-m3u82-to-play")
        processM3u8Content(forwardUrl, content, headers)
    }

    private fun getBasePath(url: String): String {
        // 修复 basePath 是错的：旧实现只取 split("/")[0] + "/"，对 https 地址只会得到 "https:/"，
        // M3u8.purify 拿它去 UriUtil.resolve 相对分片地址，解析出来的地址没有 host，净化后的列表
        // 根本播不了。改成真正的目录基地址（scheme + host + 到最后一个 / 为止的路径），以 / 开头
        // 的绝对路径分片和不以 / 开头的相对分片都能正确解析成完整 https 地址。
        return try {
            val u = URL(url)
            val path = u.path ?: ""
            val dir = if (path.contains("/")) path.substring(0, path.lastIndexOf('/') + 1) else "/"
            val port = if (u.port != -1) ":" + u.port else ""
            u.protocol + "://" + u.host + port + dir
        } catch (e: Exception) {
            val slash = url.lastIndexOf('/')
            if (slash > 0) url.substring(0, slash + 1) else url
        }
    }

    private fun resolveForwardUrl(baseUrl: String, line: String): String {
        return try {
            val base = URL(baseUrl)
            val resolved = URL(base, line)
            resolved.toString()
        } catch (e: MalformedURLException) {
            LOG.e("echo-resolveForwardUrl异常: " + e.message)
            line
        }
    }

    companion object {

        private val purifyLock = Mutex()

        @Volatile
        private var activeJob: Job? = null

        fun cancelActive() {
            activeJob?.cancel()
        }
    }
}
