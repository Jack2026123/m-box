package com.github.tvbox.osc.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// 与 WindowSize.LARGE_SCREEN_MIN_WIDTH_DP 同值，放 util 避免 util→ui 依赖
internal const val TABLET_MIN_WIDTH_DP = 600

internal const val VALUE_LAYOUT_HORIZONTAL = "horizontal"

internal const val VALUE_LAYOUT_VERTICAL = "vertical"

internal const val VALUE_LAYOUT_SIMPLE = "simple"

internal const val VALUE_LAYOUT_CAROUSEL = "carousel"

internal const val VALUE_LAYOUT_GALLERY = "gallery"

internal const val VALUE_LAYOUT_FOLD = "fold"


internal fun resolveHomeLayoutVertical(stored: String?, smallestWidthDp: Int): Boolean = when (stored) {
    VALUE_LAYOUT_HORIZONTAL -> false
    VALUE_LAYOUT_VERTICAL -> true
    else -> smallestWidthDp >= TABLET_MIN_WIDTH_DP
}

object HomeSettings {

    enum class HomeLayout { Horizontal, Vertical, Simple, Carousel, Gallery, Fold }

    /** 网格类布局（普通/简约）：分区按需加载、只刷新当前分区，与沉浸区分。 */
    fun isGridLayout(layout: HomeLayout): Boolean = layout != HomeLayout.Horizontal

    /** 1.92：需要加载全部分区的布局（沉浸/轮播/影廊/折叠）：首页要显示所有分类。 */
    fun loadsAllPartitions(layout: HomeLayout): Boolean =
        layout == HomeLayout.Horizontal || layout == HomeLayout.Carousel ||
            layout == HomeLayout.Gallery || layout == HomeLayout.Fold

    // 3.14：首页界面选择整套已删（HomeInterface / home_interface / setInterface
    // 连同立体 Toast 一起拿掉）。界面就是主题：首页一律经典 Grid；立体三维主题
    // 3.17 已删。已存 home_interface 的老 KV 再也没人读，不删（旧键永不删口径）。
    // home_layout（横排/竖排）不受影响。
    private const val KEY_LAYOUT = "home_layout"

    private val defaultLayout: HomeLayout =
        if (resolveHomeLayoutVertical(null, smallestWidthDp())) HomeLayout.Vertical else HomeLayout.Horizontal

    private val mutableLayout = MutableStateFlow(current())

    val layoutFlow: StateFlow<HomeLayout> = mutableLayout

    fun current(): HomeLayout = when (KV.get(KEY_LAYOUT, "")) {
        VALUE_LAYOUT_HORIZONTAL -> HomeLayout.Horizontal
        VALUE_LAYOUT_VERTICAL -> HomeLayout.Vertical
        VALUE_LAYOUT_SIMPLE -> HomeLayout.Simple
        VALUE_LAYOUT_CAROUSEL -> HomeLayout.Carousel
        VALUE_LAYOUT_GALLERY -> HomeLayout.Gallery
        VALUE_LAYOUT_FOLD -> HomeLayout.Fold
        else -> defaultLayout
    }

    fun setLayout(layout: HomeLayout) {
        KV.put(
            KEY_LAYOUT,
            when (layout) {
                HomeLayout.Horizontal -> VALUE_LAYOUT_HORIZONTAL
                HomeLayout.Vertical -> VALUE_LAYOUT_VERTICAL
                HomeLayout.Simple -> VALUE_LAYOUT_SIMPLE
                HomeLayout.Carousel -> VALUE_LAYOUT_CAROUSEL
                HomeLayout.Gallery -> VALUE_LAYOUT_GALLERY
                HomeLayout.Fold -> VALUE_LAYOUT_FOLD
            },
        )
        mutableLayout.value = layout
    }

    // 海报墙列数（影廊/折叠）：1/2/3/4 列；默认 3 列；换页、重启后还在。
    // 折叠的折数就是列数：1 列一折、2 列二折、3 列三折、4 列四折。
    private const val KEY_WALL_COLUMNS = "wall_columns"

    private val mutableWallColumns = MutableStateFlow(wallColumns())

    val wallColumnsFlow: StateFlow<Int> = mutableWallColumns

    fun wallColumns(): Int = KV.get(KEY_WALL_COLUMNS, "3").toIntOrNull()?.coerceIn(1, 4) ?: 3

    fun setWallColumns(columns: Int) {
        val n = columns.coerceIn(1, 4)
        KV.put(KEY_WALL_COLUMNS, n.toString())
        mutableWallColumns.value = n
    }

    /** 切回默认主题时复位：回到设备默认值（平板竖排、手机沉浸横排），与 current() 无 KV 时的兜底同值。 */
    fun resetToDefault() {
        setLayout(defaultLayout)
    }

    private fun smallestWidthDp(): Int =
        AppContextHolder.context()?.resources?.configuration?.smallestScreenWidthDp ?: 0
}
