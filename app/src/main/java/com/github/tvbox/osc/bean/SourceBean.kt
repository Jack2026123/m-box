package com.github.tvbox.osc.bean

import java.util.ArrayList
import java.util.Collections

class SourceBean {

    var key: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var name: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var api: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var type: Int = 0

    private var searchable: Int = 0

    private var quickSearch: Int = 0

    private var changeable: Int = 1

    var filterable: Int = 0

    var playerUrl: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var ext: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var jar: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var categories: ArrayList<String>? = null

    var playerType: Int = 0

    var timeout: Int = 0

    var clickSelector: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var style: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var icon: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var homePageUrl: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    // P0-2：muse 的 webPlay/webPage 标记。webPlay=1 时该源剧集一律走网页播，不解析；
    // webPage 是播放页模板 URL（如 https://.../{id}...），{id} 换成剧集 id。
    var webPlay: Int = 0

    var webPage: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    fun isWebPlay(): Boolean = webPlay == 1

    // 1.37 WebHome 移植（B 只搬核心）：fm 桥接的 chrome 配置（鱼壳 Site.getWebHomeChrome/getChromeMode 的对应物）。
    // webHomeChrome 是 JSON 字符串（如 {"mode":"edge","statusBarStyle":"dark"}），chromeMode 是模式（normal/edge/immersive）。
    var webHomeChrome: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var chromeMode: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    fun hasHomePage(): Boolean = !homePageUrl.isNullOrEmpty()

    private var hide: Int = 0

    private var indexs: Int = 0

    private var danmaku: Int = 1

    var header: MutableMap<String, String>? = null
        get() = field ?: Collections.emptyMap<String, String>()

    private fun safeString(value: String?): String = value ?: ""

    fun isSearchable(): Boolean = searchable != 0

    fun setSearchable(value: Int) {
        searchable = value
    }

    fun isQuickSearch(): Boolean = quickSearch != 0

    fun setQuickSearch(value: Int) {
        quickSearch = value
    }

    fun isChangeable(): Boolean = changeable != 0

    fun setChangeable(value: Int) {
        changeable = value
    }

    val isIndexSource: Boolean
        get() = indexs == 1

    fun setIndexs(value: Int) {
        indexs = value
    }

    fun isHidden(): Boolean = hide == 1

    fun setHide(value: Int) {
        hide = value
    }

    fun isDanmakuEnabled(): Boolean = danmaku != 0

    fun setDanmaku(value: Int) {
        danmaku = value
    }

    fun getPlayTimeoutSeconds(): Int = if (timeout > 0) Math.max(5, Math.min(60, timeout)) else 15
}
