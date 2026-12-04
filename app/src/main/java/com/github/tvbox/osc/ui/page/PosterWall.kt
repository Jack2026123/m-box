package com.github.tvbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.Image
import com.github.tvbox.osc.bean.Movie
import com.github.tvbox.osc.ui.components.PosterSize
import com.github.tvbox.osc.ui.components.VodPoster
import com.github.tvbox.osc.ui.theme.EffectsState

/**
 * 海报墙（Mike 截图样式）：海报带 3D 透视倾斜、上下交错、左右重叠，
 * 衬在深色底上。轮播顶部与每分类行共用同一套排布，不按分类各做一套。
 * 只改排布和视觉样式，不改数据源、分类逻辑和点击跳转。
 */

// 墙底：深色渐变，像截图里影院海报墙的暗背景。
private val wallBackgroundBrush = Brush.verticalGradient(
    colors = listOf(Color(0xFF1B1B24), Color(0xFF0A0A0F)),
)

fun Modifier.wallBackground(): Modifier =
    this
        .clip(RoundedCornerShape(18.dp))
        .background(wallBackgroundBrush)

// 交错倾斜：按位置取不同的 rotationY / 上下位移，像截图里海报东倒西歪贴在墙上。
fun wallTilt(index: Int): Pair<Float, Float> {
    val rotationY = ((index % 3) - 1) * 13f // -13 / 0 / +13 循环
    val translationY = if (index % 2 == 0) 0f else 12f // 奇数位下沉 12px
    return rotationY to translationY
}

// 透视距离：rotationY 要有纵深感必须设 cameraDistance，默认太平。
@Composable
fun wallCameraDistance(): Float = 8f * LocalDensity.current.density

// 单张海报的墙面姿态：透视倾斜 + 交错位移 + 圆角。
fun Modifier.wallPoster(index: Int, cameraDistance: Float): Modifier {
    val (rotationY, translationY) = wallTilt(index)
    return this
        .graphicsLayer {
            this.rotationY = rotationY
            this.translationY = translationY
            this.cameraDistance = cameraDistance
        }
        .clip(RoundedCornerShape(14.dp))
}

/**
 * 轮播顶部的海报墙页：一页 2 排、每排 3 张交错重叠的海报。
 * 第二排倾斜序号错一位，墙面看起来更错落。
 */
@Composable
fun PosterWallPage(
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onPosterImage: ((Movie.Video, Image) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val cameraDistance = wallCameraDistance()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cardWidth = (maxWidth - 8.dp) / 3
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .wallBackground()
                .padding(vertical = 14.dp, horizontal = 10.dp),
        ) {
            WallRow(
                videos = videos.take(3),
                startIndex = 0,
                cardWidth = cardWidth,
                cameraDistance = cameraDistance,
                onCardClick = onCardClick,
                onPosterImage = onPosterImage,
            )
            if (videos.size > 3) {
                WallRow(
                    videos = videos.drop(3).take(3),
                    startIndex = 1,
                    cardWidth = cardWidth,
                    cameraDistance = cameraDistance,
                    onCardClick = onCardClick,
                    onPosterImage = onPosterImage,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun WallRow(
    videos: List<Movie.Video>,
    startIndex: Int,
    cardWidth: Dp,
    cameraDistance: Float,
    onCardClick: (Movie.Video) -> Unit,
    onPosterImage: ((Movie.Video, Image) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy((-8).dp),
    ) {
        videos.forEachIndexed { i, video ->
            val index = startIndex + i
            Box(
                modifier = Modifier
                    .width(cardWidth)
                    .aspectRatio(EffectsState.config.posterAspectRatio)
                    .wallPoster(index, cameraDistance)
                    .clickable { onCardClick(video) },
            ) {
                VodPoster(
                    name = video.name,
                    pic = video.pic,
                    modifier = Modifier.fillMaxSize(),
                    size = PosterSize.LARGE,
                    year = video.year,
                    sourceKey = video.sourceKey,
                    tmdbCacheOnly = true,
                    altName = video.en,
                    onImage = onPosterImage?.let { handler ->
                        { image: Image -> handler(video, image) }
                    },
                )
            }
        }
    }
}
