package com.github.tvbox.osc.ui.page

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * 海报墙（分类行用）：海报带 3D 透视倾斜、上下交错，排在页面底色上，
 * 不套深色底框。顶部轮播已恢复原样，不再走海报墙。
 * 只改排布和视觉样式，不改数据源、分类逻辑和点击跳转。
 */

// 交错倾斜：按位置取不同的 rotationY / 上下位移，像海报东倒西歪贴在墙上。
fun wallTilt(index: Int): Pair<Float, Float> {
    val rotationY = ((index % 3) - 1) * 13f // -13 / 0 / +13 循环
    val translationY = if (index % 2 == 0) 0f else 12f // 奇数位下沉 12px
    return rotationY to translationY
}

// 透视距离：rotationY 要有纵深感必须设 cameraDistance，默认太平。
@Composable
fun wallCameraDistance(): Float = 8f * LocalDensity.current.density

// 单张海报的墙面姿态：透视倾斜 + 交错位移 + 小圆角（8dp，别盖住海报画面）。
fun Modifier.wallPoster(index: Int, cameraDistance: Float): Modifier {
    val (rotationY, translationY) = wallTilt(index)
    return this
        .graphicsLayer {
            this.rotationY = rotationY
            this.translationY = translationY
            this.cameraDistance = cameraDistance
        }
        .clip(RoundedCornerShape(8.dp))
}
