package com.github.tvbox.osc.ui.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.Image
import com.github.tvbox.osc.bean.Movie
import com.github.tvbox.osc.ui.components.VodCard
import com.github.tvbox.osc.ui.components.VodCardStyle

/**
 * 海报墙（轮播顶部与分类行共用）：海报带 3D 透视倾斜、上下交错，
 * 排在页面底色上，不套深色底框；每张海报都是独立的，零重叠，
 * 前一张不盖后一张；每张海报下面都带影片信息（标题、集数徽章）。
 * 立体感只靠倾斜角度和透视，不靠重叠。
 * 只改排布和视觉样式，不改数据源、分类逻辑和点击跳转。
 */

// 交错倾斜：按位置取不同的 rotationY / 上下位移，肉眼一看就斜着立起来了。
fun wallTilt(index: Int): Pair<Float, Float> {
    val rotationY = ((index % 3) - 1) * 22f // -22 / 0 / +22 循环
    val translationY = if (index % 2 == 0) 0f else 16f // 奇数位下沉 16px
    return rotationY to translationY
}

// 透视距离：越小透视越强（默认 8f * density，5f 明显更有纵深）。
@Composable
fun wallCameraDistance(): Float = 5f * LocalDensity.current.density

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

/**
 * 轮播顶部的海报墙页：一页 2 排、每排 3 张，海报下面都带影片信息
 * （VodCard Stacked：海报图 + 右上集数徽章 + 下方标题），与分类行一致。
 * 没有深色底框，直接排在页面底色上；海报之间零重叠。
 */
@Composable
fun PosterWallPage(
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onPosterImage: ((Movie.Video, Image) -> Unit)? = null,
    onCardLongClick: (Movie.Video) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val cameraDistance = wallCameraDistance()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cardWidth = (maxWidth - 32.dp) / 3
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            WallRow(
                videos = videos.take(3),
                startIndex = 0,
                cardWidth = cardWidth,
                cameraDistance = cameraDistance,
                onCardClick = onCardClick,
                onCardLongClick = onCardLongClick,
                onPosterImage = onPosterImage,
            )
            if (videos.size > 3) {
                WallRow(
                    videos = videos.drop(3).take(3),
                    startIndex = 1,
                    cardWidth = cardWidth,
                    cameraDistance = cameraDistance,
                    onCardClick = onCardClick,
                    onCardLongClick = onCardLongClick,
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
    onCardLongClick: (Movie.Video) -> Unit,
    onPosterImage: ((Movie.Video, Image) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        videos.forEachIndexed { i, video ->
            val index = startIndex + i
            VodCard(
                video = video,
                onClick = { onCardClick(video) },
                onLongClick = { onCardLongClick(video) },
                modifier = Modifier
                    .width(cardWidth)
                    .wallPoster(index, cameraDistance),
                style = VodCardStyle.Stacked,
                onPosterImage = onPosterImage?.let { handler ->
                    { image: Image -> handler(video, image) }
                },
            )
        }
    }
}
