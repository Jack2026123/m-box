package com.github.tvbox.osc.miniapp.engine

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.github.tvbox.osc.util.LOG
import com.github.tvbox.osc.util.DiagLog

/**
 * 小程序 WebView 嗅探：加载页面，从网络请求中抓取 m3u8/mp4 等真实地址。
 * WebView 以 1px 挂到 Activity decorView，不打断当前 UI。
 */
class MiniAppWebSniffer(
    private val activity: Activity,
    private val onFound: (url: String, headers: Map<String, String>) -> Unit,
    private val onFail: (message: String) -> Unit,
    private val timeoutMs: Long = 15_000L,
) {
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var finished = false
    private var timeoutRunnable: Runnable? = null
    // 1.61：先到的普通视频地址（可能是广告）先记下当兜底，等一小会儿看有没有
    // 视频 CDN 的真地址；真地址一到立刻用它，2 秒内没等到才用兜底。
    private var fallbackUrl: String? = null
    private var fallbackHeaders: Map<String, String>? = null
    private var graceRunnable: Runnable? = null
    // 1.65：嗅探诊断日志——记请求数/候选数，超时时能看到底是没抓到地址
    // 还是抓到的是广告/错地址。
    private var checkedRequests = 0
    private var videoCandidates = 0

    @SuppressLint("SetJavaScriptEnabled")
    fun start(pageUrl: String, headers: Map<String, String> = emptyMap()) {
        if (pageUrl.isBlank()) {
            DiagLog.log("miniapp-sniff: start fail, empty pageUrl")
            onFail("嗅探地址为空")
            return
        }
        DiagLog.log("miniapp-sniff: start pageUrl=$pageUrl")
        main.post {
            if (finished) return@post
            destroyInternal()
            val w = WebView(activity)
            web = w
            val s = w.settings
            s.javaScriptEnabled = true
            s.domStorageEnabled = true
            s.databaseEnabled = true
            s.blockNetworkImage = true
            s.mediaPlaybackRequiresUserGesture = false
            s.javaScriptCanOpenWindowsAutomatically = true
            s.loadsImagesAutomatically = false
            s.useWideViewPort = true
            s.loadWithOverviewMode = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }
            s.cacheMode = WebSettings.LOAD_DEFAULT
            // 1.69：WebView 的 UA 也取各家优点。调用方传了规则 UA 就用规则
            // 的；没传就用固定现代 UA（MiniAppUa.MOBILE，和魔影引擎默认
            // 那个一模一样），别用手机自带的魅族 UA——CDN 只认像浏览器的
            // 请求，设备 UA 太杂反而不兼容。
            s.userAgentString = headers["User-Agent"].takeUnless { it.isNullOrEmpty() } ?: MiniAppUa.MOBILE

            w.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    val u = request.url?.toString() ?: return null
                    checkedRequests++
                    if (isAdUrl(u)) {
                        DiagLog.log("miniapp-sniff: skip ad url=$u")
                        return null
                    }
                    if (!isVideoUrl(u)) return null
                    videoCandidates++
                    DiagLog.log("miniapp-sniff: candidate #$videoCandidates url=$u cdn=${isVideoCdnUrl(u)}")
                    // 1.67：只留播放器真正需要的头。WebView 原始请求头里有个过期的
                    // Range（它当时请求的分片位置），传给播放器后，播放器自己又按
                    // 播放位置算一个 Range 加上去，请求里就有了两个 Range，CDN
                    // 直接拒（Bad HTTP Status，可能是 416）。sec-ch-ua* 是
                    // WebView 专用的客户端提示，播放器用不上，也去掉。只留
                    // Referer / User-Agent / Accept，调用方传的头照旧补位。
                    val h = HashMap<String, String>()
                    request.requestHeaders?.let { rh ->
                        for ((k, v) in rh) {
                            if (k.equals("Referer", ignoreCase = true) ||
                                k.equals("User-Agent", ignoreCase = true) ||
                                k.equals("Accept", ignoreCase = true)
                            ) {
                                h[k] = v
                            }
                        }
                    }
                    if (!h.keys.any { it.equals("Referer", true) }) {
                        h["Referer"] = pageUrl
                    }
                    // 保留调用方传入的常用头
                    headers.forEach { (k, v) ->
                        if (!h.containsKey(k)) h[k] = v
                    }
                    // 1.69：Referer 强制用播放页地址（魔影做法）。WebView 自己的
                    // Referer 可能是内嵌 iframe 地址，CDN 不认会 403；播放页
                    // 地址（1234sp.cc）才是 CDN 认的来源。1.68 只留三头还是
                    // Bad HTTP Status，说明问题不在头多少，在 Referer 值。
                    // UA 不在这里写死：playOrSniff 已经把规则的 UA 放进调用
                    // 方 headers，WebView 的 UA 就是规则的 UA，过滤保留的
                    // User-Agent 自然就是规则那个。
                    h["Referer"] = pageUrl
                    // 1.69：再补 Accept-Language。海阔引擎抓页面默认就带
                    // Accept-Language: zh-CN,zh;q=0.9，魔影解析完 6 个头里
                    // 有它；AVBox 之前一个语言头都没传，请求看着不像浏览器。
                    h["Accept-Language"] = "zh-CN,zh;q=0.9"
                    // 1.69：Accept 也兜底。WebView 要视频一般会带 Accept，
                    // 万一没带就补 */*，别让播放器发一个没 Accept 的请求。
                    if (h.keys.none { it.equals("Accept", ignoreCase = true) }) {
                        h["Accept"] = "*/*"
                    }
                    main.post { onVideoUrl(u, h) }
                    return null
                }

                @Deprecated("Deprecated in Java")
                override fun shouldInterceptRequest(view: WebView, url: String): WebResourceResponse? {
                    checkedRequests++
                    if (isAdUrl(url)) {
                        DiagLog.log("miniapp-sniff: skip ad url=$url")
                        return null
                    }
                    if (isVideoUrl(url)) {
                        videoCandidates++
                        DiagLog.log("miniapp-sniff: candidate #$videoCandidates url=$url cdn=${isVideoCdnUrl(url)}")
                        val h = HashMap<String, String>()
                        if (!headers.containsKey("Referer")) h["Referer"] = pageUrl
                        headers.forEach { (k, v) -> h[k] = v }
                        main.post { onVideoUrl(url, h) }
                    }
                    return null
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: android.webkit.WebResourceError,
                ) {
                    DiagLog.log("miniapp-sniff: page load error url=${request.url} code=${error.errorCode} desc=${error.description}")
                }

                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    DiagLog.log("miniapp-sniff: page http error url=${request.url} code=${errorResponse.statusCode}")
                }

                // 魔影同款：证书有问题也继续加载，不让 WebView 停在 SSL 报错上。
                // 播放页/iframe 的证书出问题时，不放行就永远抓不到视频地址。
                override fun onReceivedSslError(
                    view: WebView,
                    handler: android.webkit.SslErrorHandler,
                    error: android.net.http.SslError,
                ) {
                    DiagLog.log("miniapp-sniff: ssl error, proceed url=${error.url}")
                    handler.proceed()
                }

                override fun onPageFinished(view: WebView, url: String) {
                    DiagLog.log("miniapp-sniff: page finished url=$url checked=$checkedRequests candidates=$videoCandidates")
                }
            }

            // 1px 挂载，部分站点依赖 WebView 真正 attach
            try {
                val decor = activity.window.decorView as ViewGroup
                val lp = FrameLayout.LayoutParams(1, 1)
                w.layoutParams = lp
                decor.addView(w)
            } catch (_: Throwable) {
            }

            val headerMap = HashMap<String, String>()
            headers.forEach { (k, v) -> headerMap[k] = v }
            if (headerMap.isNotEmpty()) {
                w.loadUrl(pageUrl, headerMap)
            } else {
                w.loadUrl(pageUrl)
            }

            val task = Runnable {
                if (!finished) {
                    finished = true
                    destroyInternal()
                    DiagLog.log("miniapp-sniff: timeout ${timeoutMs}ms, checked=$checkedRequests candidates=$videoCandidates fallback=$fallbackUrl")
                    onFail("嗅探超时")
                }
            }
            timeoutRunnable = task
            main.postDelayed(task, timeoutMs)
        }
    }

    fun cancel() {
        main.post {
            finished = true
            graceRunnable?.let { main.removeCallbacks(it) }
            graceRunnable = null
            destroyInternal()
        }
    }

    // 1.61：视频地址分两档——视频 CDN 的地址（无后缀也是真视频）立刻采用；
    // 普通 .mp4/.m3u8 地址先当兜底记下，等 2 秒看有没有 CDN 真地址，
    // 2 秒内没等到才用兜底（先到的普通地址可能是广告）。
    // 魔影同款：/video/tos（抖音 CDN 路径）也是真视频，立刻采用，不等 2 秒。
    private fun onVideoUrl(url: String, headers: Map<String, String>) {
        if (finished) return
        if (isVideoCdnUrl(url) || isVideoTosUrl(url)) {
            DiagLog.log("miniapp-sniff: cdn url found, use immediately url=$url")
            graceRunnable?.let { main.removeCallbacks(it) }
            graceRunnable = null
            completeFound(url, headers)
            return
        }
        if (fallbackUrl == null) {
            DiagLog.log("miniapp-sniff: fallback url saved, wait 2s for cdn url=$url")
            fallbackUrl = url
            fallbackHeaders = headers
            val task = Runnable {
                graceRunnable = null
                if (!finished) {
                    val u = fallbackUrl
                    val h = fallbackHeaders
                    if (u != null && h != null) completeFound(u, h)
                }
            }
            graceRunnable = task
            main.postDelayed(task, 2_000L)
        }
    }

    private fun completeFound(url: String, headers: Map<String, String>) {
        if (finished) return
        finished = true
        timeoutRunnable?.let { main.removeCallbacks(it) }
        graceRunnable?.let { main.removeCallbacks(it) }
        graceRunnable = null
        destroyInternal()
        // 1.69：把 Referer 值也记下来（之前只记了键名，看不出值对不对）。
        DiagLog.log("miniapp-sniff: found url=$url headers=${headers.keys} referer=${headers["Referer"]}")
        onFound(url, headers)
    }

    private fun destroyInternal() {
        timeoutRunnable?.let { main.removeCallbacks(it) }
        timeoutRunnable = null
        val w = web ?: return
        web = null
        try {
            w.stopLoading()
            w.loadUrl("about:blank")
            (w.parent as? ViewGroup)?.removeView(w)
            w.removeAllViews()
            w.destroy()
        } catch (_: Throwable) {
        }
    }

    companion object {
        // 1.61：视频 CDN——这些域名下的地址即使没有 .mp4/.m3u8 后缀也是视频
        // （如抖音 CDN v3-colds.douyinvod.com/.../hash/ 返回 Content-Type: video/mp4，
        // 1234 的真视频地址就是这种无后缀地址）。只认后缀会漏掉真视频，嗅探就抓不到。
        private val VIDEO_CDN_HOSTS = setOf(
            "douyinvod.com",
            "v3-colds.douyinvod.com",
        )

        fun isVideoCdnUrl(url: String): Boolean {
            val host = try {
                java.net.URI(url.lowercase()).host ?: return false
            } catch (_: Throwable) {
                return false
            }
            return VIDEO_CDN_HOSTS.any { host == it || host.endsWith("." + it) }
        }

        // 魔影同款：抖音 CDN 视频地址路径里带 /video/tos（不管是哪个 host），
        // 或 query 里带 mime=video，都是真视频。1.61 只认 host 会漏掉
        // 换了 host 的抖音地址；魔影的嗅探正则是直接认这两个特征。
        fun isVideoTosUrl(url: String): Boolean {
            val u = url.lowercase()
            return u.contains("/video/tos") || u.contains("mime=video")
        }

        // 1.63：广告域名黑名单——这些域名下的视频地址直接跳过，连兜底都不当，
        // 防嗅探抓到广告视频先播广告。只列知名广告/统计域名，不碰视频 CDN。
        private val AD_HOSTS = setOf(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "google-analytics.com",
            "googletagmanager.com",
            "adservice.google.com",
            "pos.baidu.com",
            "cpro.baidu.com",
            "hm.baidu.com",
            "adnxs.com",
            "adsrvr.org",
            "serving-sys.com",
        )

        fun isAdUrl(url: String): Boolean {
            val host = try {
                java.net.URI(url.lowercase()).host ?: return false
            } catch (_: Throwable) {
                return false
            }
            return AD_HOSTS.any { host == it || host.endsWith("." + it) }
        }

        fun isVideoUrl(url: String): Boolean {
            if (isAdUrl(url)) return false
            if (isVideoCdnUrl(url)) return true
            if (isVideoTosUrl(url)) return true
            val u = url.lowercase()
            if (u.startsWith("data:") || u.startsWith("blob:")) return false
            // 排除静态资源
            if (u.contains(".js") || u.contains(".css") || u.contains(".png") ||
                u.contains(".jpg") || u.contains(".jpeg") || u.contains(".gif") ||
                u.contains(".webp") || u.contains(".ico") || u.contains(".woff") ||
                u.contains(".html") || u.contains(".htm?") || u.endsWith(".htm")
            ) {
                // 仍允许 path 里带 html 但 query 是 m3u8 的情况
                if (!(u.contains(".m3u8") || u.contains(".mp4") || u.contains(".flv"))) {
                    return false
                }
            }
            return u.contains(".m3u8") ||
                u.contains(".mp4") ||
                u.contains(".flv") ||
                u.contains(".mkv") ||
                u.contains(".webm") ||
                u.contains(".mov") ||
                u.contains(".m4v") ||
                u.contains(".avi") ||
                u.contains(".ts") ||
                u.contains(".m4s") ||
                u.contains(".wmv") ||
                u.contains(".mpg") ||
                u.contains(".mpeg") ||
                u.contains(".3gp") ||
                u.contains(".f4v") ||
                u.contains(".ogv") ||
                u.contains("application/vnd.apple.mpegurl") ||
                u.contains("application/x-mpegurl") ||
                u.contains("video/mp4") ||
                u.contains("video/mpeg") ||
                u.contains("video/webm") ||
                u.contains("video/quicktime") ||
                u.contains("video/x-msvideo") ||
                u.contains("video/mp2t") ||
                u.contains("video/iso.segment") ||
                u.contains("video/x-m4v") ||
                u.contains("video/x-ms-wmv") ||
                u.contains("video/3gpp") ||
                u.contains("video/ogg")
        }
    }
}
