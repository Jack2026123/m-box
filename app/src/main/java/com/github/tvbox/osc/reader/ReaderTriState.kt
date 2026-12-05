package com.github.tvbox.osc.reader

import android.content.Context
import com.github.tvbox.osc.api.loader.BrowserPlaySpider
import com.github.tvbox.osc.ui.page.jumpToDetail

/**
 * 推送三态（muse 1.10.30/1.10.31 那套）：
 * 同一篇推送内容（吃瓜、漫画、图文）的正文、图集、视频三种形态共用一张章节表
 * （同一个集数），集表即详情页的选集表。阅读器里翻到头或目录跳到非本态的集时，
 * 不在本阅读器里硬读 —— 而是把整表 + 目标集位重新打包进 browser_play 载荷，
 * 回详情页按起播位起播，由详情页的分发器（readerRouter）转到对应的阅读器/播放器。
 * 载荷里 ref/ua 留空：BrowserPlaySpider 的 bplayRef/bplayUa 静态表按 URL 存着
 * 原始 Referer/UA，重建载荷时不覆盖，播放器仍按原 URL 取头。
 */
object ReaderTriState {

    enum class Kind { NOVEL, COMIC, VIDEO }

    /** 集 URL → 形态：pics:// 图集、视频类地址 视频、其余（novel://、章节页）正文。 */
    fun kindOf(url: String): Kind {
        val u = url.trim()
        return when {
            u.startsWith("pics://") -> Kind.COMIC
            ReaderContentClassifier.isVideoLike(u) -> Kind.VIDEO
            else -> Kind.NOVEL
        }
    }

    /** 目录里的形态徽标。 */
    fun badge(url: String): String = when (kindOf(url)) {
        Kind.NOVEL -> "📖"
        Kind.COMIC -> "🖼"
        Kind.VIDEO -> "▶"
    }

    /**
     * 跨态分发：目标集不是本阅读器的形态时，把整张集表 + 目标集位打包回详情页
     * （起播位由 DetailViewModel 从载荷 start 字段读），返回 true —— 调用方
     * 随后应关掉当前阅读器（onBack），详情页分发器会转到对应形态；
     * 目标集是本态时返回 false，调用方按原来那样在本阅读器里读。
     */
    fun dispatchIfForeign(context: Context, session: ReaderSession, target: Int, selfKind: Kind): Boolean {
        if (target !in session.episodes.indices) return false
        if (kindOf(session.episodes[target].url) == selfKind) return false
        val urls = session.episodes.map { it.url }
        val payload = BrowserPlaySpider.browserPlayId(session.title, urls, "", "", target)
        if (payload.isEmpty()) return false
        context.jumpToDetail(payload, BrowserPlaySpider.KEY, session.title, session.picture, false, true, true)
        return true
    }
}
