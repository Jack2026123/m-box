package com.github.tvbox.osc.ui.navbar

import com.github.tvbox.osc.ui.WindowWidthClass
import com.github.tvbox.osc.ui.theme.GLASS_BACKDROP_BAND_MARGIN_DP
import com.github.tvbox.osc.util.KV
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object NavMetrics {

    // 1.92：侧边栏位置（左/右/下），存在 KV，默认左边；选“下”时导航走底部栏。
    enum class RailSide { Left, Right, Bottom }

    private const val KEY_RAIL_SIDE = "nav_rail_side"

    private val mutableRailSide = MutableStateFlow(currentRailSide())

    val railSideFlow: StateFlow<RailSide> = mutableRailSide

    fun currentRailSide(): RailSide = when (KV.get(KEY_RAIL_SIDE, "left")) {
        "right" -> RailSide.Right
        "bottom" -> RailSide.Bottom
        else -> RailSide.Left
    }

    fun setRailSide(side: RailSide) {
        KV.put(
            KEY_RAIL_SIDE,
            when (side) {
                RailSide.Right -> "right"
                RailSide.Bottom -> "bottom"
                RailSide.Left -> "left"
            },
        )
        mutableRailSide.value = side
    }

    const val MARGIN_DP = 12

    const val BAR_CROSS_DP = 64

    const val FLOATING_OVERLAY_DP = BAR_CROSS_DP + MARGIN_DP

    const val SURFACE_RAIL_WIDTH_DP = 80

    const val BAND_EXTENT_DP = FLOATING_OVERLAY_DP + GLASS_BACKDROP_BAND_MARGIN_DP

    fun axisFor(widthClass: WindowWidthClass): NavAxis =
        if (widthClass == WindowWidthClass.Compact) NavAxis.Horizontal else NavAxis.Vertical

    fun actionSlotFor(tabCount: Int): Int = tabCount / 2 + 1

    fun slotIndexOfTab(tab: Int, actionSlot: Int?): Int =
        if (actionSlot != null && tab >= actionSlot) tab + 1 else tab

    fun tabIndexOfSlot(slot: Int, actionSlot: Int?): Int =
        if (actionSlot != null && slot > actionSlot) slot - 1 else slot

    fun reserveDp(glassEnabled: Boolean, axis: NavAxis): Int = when {
        axis == NavAxis.Vertical -> if (glassEnabled) FLOATING_OVERLAY_DP else SURFACE_RAIL_WIDTH_DP
        glassEnabled -> FLOATING_OVERLAY_DP
        else -> 0
    }

    fun scrimOpaqueAtStart(axis: NavAxis): Boolean = axis == NavAxis.Vertical
}
