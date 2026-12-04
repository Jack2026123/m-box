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
import kotlin.math.PI
import kotlin.math.cos

/**
 * 海报墙（影廊/折叠共用）：海报带 3D 透视倾斜、上下交错，
 * 排在页面底色上，不套深色底框；每张海报都是独立的，
 * 前一张不盖后一张；每张海报下面都带影片信息（标题、集数徽章）。
 * 立体感只靠倾斜角度和透视，不靠重叠。
 * 只改排布和视觉样式，不改数据源、分类逻辑和点击跳转。
 *
 * 影廊：倾斜 ±30°、透视 4×密度、下沉 24px（奇数位），立体感
 * 比之前（±22°/5×/16px）更强，一眼就看得出斜着立起来了。
 * 折叠：比影廊更立体——倾斜 ±38°、透视 3.5×密度、再加纵向折
 * （上排 +16°、下排 -16°，两排在中间顶出一条横向折棱），不下沉，
 * 三张贴紧成一组。折数 = 列数：1 列一折、2 列二折、3 列三折、
 * 4 列四折（像华为 Mate XT 三折叠那样），列数切了折叠跟着变。
 */

// 影廊立体感参数（加强后）。
const val GALLERY_TILT_DEG = 30f
const val GALLERY_SINK_PX = 24f

// 折叠立体感参数（比影廊更深、更明显）。
const val FOLD_TILT_DEG = 38f
const val FOLD_X_DEG = 16f

// 对称折角：第 col 列（共 columns 列）的 rotationY；中间朝前、两边向内折，
// 最外侧为 ±tiltDeg；1 列时只有一块面板，朝前（0°）。
// 折数 = 列数：1 列一折、2 列二折、3 列三折、4 列四折。
fun foldAngle(col: Int, columns: Int, tiltDeg: Float): Float {
    if (columns <= 1) return 0f
    return (2 * col - (columns - 1)) * tiltDeg / (columns - 1)
}

// 行宽 W、列数 n、折角 θ、目标缺口 targetGap → (卡片宽, 行间距)。
// 斜着的海报投影每边收进 (C/2)*(1-cosθ)，卡片加宽、间距取负值把它补回，
// 让相邻海报投影之间的缺口正好是 targetGap（0 = 贴紧成一组，不重叠）。
fun wallRowMetrics(rowWidth: Dp, columns: Int, tiltDeg: Float, targetGap: Dp): Pair<Dp, Dp> {
    val k = (1f - cos(tiltDeg * PI.toFloat() / 180f)) / 2f
    val n = columns.coerceAtLeast(1)
    val cardWidth = (rowWidth.value - (n - 1) * targetGap.value) / (n - (n - 1) * k)
    val spacing = targetGap.value - k * cardWidth
    return cardWidth.dp to spacing.dp
}

// 滚动行（分类行）的行间距：卡片宽已知，直接按目标缺口算。
fun tiltSpacing(cardWidth: Dp, tiltDeg: Float, targetGap: Dp): Dp {
    val inset = cardWidth.value * (1f - cos(tiltDeg * PI.toFloat() / 180f)) / 2f
    return (targetGap.value - inset).dp
}

// 透视距离：越小透视越强。影廊 4×密度，折叠 3.5×密度（更深）。
@Composable
fun wallCameraDistance(): Float = 4f * LocalDensity.current.density

@Composable
fun foldCameraDistance(): Float = 3.5f * LocalDensity.current.density

// 影廊单张海报的墙面姿态：对称折角（col/columns）+ 交错下沉
// （index 奇数位下沉 24px）+ 小圆角（8dp，别盖住海报画面）。
fun Modifier.wallPoster(col: Int, columns: Int, index: Int, cameraDistance: Float): Modifier {
    val rotationY = foldAngle(col, columns, GALLERY_TILT_DEG)
    val translationY = if (index % 2 == 0) 0f else GALLERY_SINK_PX
    return this
        .graphicsLayer {
            this.rotationY = rotationY
            this.translationY = translationY
            this.cameraDistance = cameraDistance
        }
        .clip(RoundedCornerShape(8.dp))
}

// 折叠单张海报的墙面姿态（双排墙面用，row = 第几排）：横向折叠 +
// 纵向折（上排 +16°、下排 -16°，两排在中间顶出一条横向折棱）；
// 不下沉，三张贴紧成一组。
fun Modifier.foldPoster(col: Int, columns: Int, row: Int, cameraDistance: Float): Modifier {
    val rotationY = foldAngle(col, columns, FOLD_TILT_DEG)
    val rotationX = if (row % 2 == 0) FOLD_X_DEG else -FOLD_X_DEG
    return this
        .graphicsLayer {
            this.rotationY = rotationY
            this.rotationX = rotationX
            this.cameraDistance = cameraDistance
        }
        .clip(RoundedCornerShape(8.dp))
}

// 折叠单张海报的墙面姿态（单排行，分类行用）：只有横向折叠，没有纵向折；不下沉。
fun Modifier.foldPosterRow(col: Int, columns: Int, cameraDistance: Float): Modifier {
    val rotationY = foldAngle(col, columns, FOLD_TILT_DEG)
    return this
        .graphicsLayer {
            this.rotationY = rotationY
            this.cameraDistance = cameraDistance
        }
        .clip(RoundedCornerShape(8.dp))
}

// 折叠单张海报的墙面姿态（列表页网格用）：横向折叠 + 纵向折按行交替
// （偶数行 +16°、奇数行 -16°，整页像手风琴一样折下去）；不下沉。
fun Modifier.foldGridPoster(index: Int, columns: Int, cameraDistance: Float): Modifier {
    val col = index % columns
    val row = index / columns
    val rotationY = foldAngle(col, columns, FOLD_TILT_DEG)
    val rotationX = if (row % 2 == 0) FOLD_X_DEG else -FOLD_X_DEG
    return this
        .graphicsLayer {
            this.rotationY = rotationY
            this.rotationX = rotationX
            this.cameraDistance = cameraDistance
        }
        .clip(RoundedCornerShape(8.dp))
}

/**
 * 轮播顶部的海报墙页：一页 2 排、每排 columns 张，海报下面都带影片信息
 * （VodCard Stacked：海报图 + 右上集数徽章 + 下方标题），与分类行一致。
 * 没有深色底框，直接排在页面底色上；海报之间不重叠。
 * 影廊：缺口 6dp，透视倾斜 + 交错下沉。折叠：缺口 0（贴紧成一组），
 * 横向三折叠 + 纵向折，立体感更强。
 */
@Composable
fun PosterWallPage(
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onPosterImage: ((Movie.Video, Image) -> Unit)? = null,
    onCardLongClick: (Movie.Video) -> Unit = {},
    modifier: Modifier = Modifier,
    columns: Int = 3,
    fold: Boolean = false,
) {
    val cameraDistance = if (fold) foldCameraDistance() else wallCameraDistance()
    val tiltDeg = if (fold) FOLD_TILT_DEG else GALLERY_TILT_DEG
    val targetGap = if (fold) 0.dp else 6.dp
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cols = columns.coerceIn(1, 4)
        val (cardWidth, spacing) = wallRowMetrics(maxWidth - 32.dp, cols, tiltDeg, targetGap)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            WallRow(
                videos = videos.take(cols),
                startIndex = 0,
                row = 0,
                columns = cols,
                cardWidth = cardWidth,
                spacing = spacing,
                cameraDistance = cameraDistance,
                onCardClick = onCardClick,
                onCardLongClick = onCardLongClick,
                onPosterImage = onPosterImage,
                fold = fold,
            )
            if (videos.size > cols) {
                WallRow(
                    videos = videos.drop(cols).take(cols),
                    startIndex = cols,
                    row = 1,
                    columns = cols,
                    cardWidth = cardWidth,
                    spacing = spacing,
                    cameraDistance = cameraDistance,
                    onCardClick = onCardClick,
                    onCardLongClick = onCardLongClick,
                    onPosterImage = onPosterImage,
                    modifier = Modifier.padding(top = if (fold) 0.dp else 6.dp),
                    fold = fold,
                )
            }
        }
    }
}

@Composable
private fun WallRow(
    videos: List<Movie.Video>,
    startIndex: Int,
    row: Int,
    columns: Int,
    cardWidth: Dp,
    spacing: Dp,
    cameraDistance: Float,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit,
    onPosterImage: ((Movie.Video, Image) -> Unit)?,
    modifier: Modifier = Modifier,
    fold: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing),
    ) {
        videos.forEachIndexed { i, video ->
            val index = startIndex + i
            VodCard(
                video = video,
                onClick = { onCardClick(video) },
                onLongClick = { onCardLongClick(video) },
                modifier = Modifier
                    .width(cardWidth)
                    .let {
                        if (fold) it.foldPoster(i, columns, row, cameraDistance)
                        else it.wallPoster(i, columns, index, cameraDistance)
                    },
                style = VodCardStyle.Stacked,
                onPosterImage = onPosterImage?.let { handler ->
                    { image: Image -> handler(video, image) }
                },
            )
        }
    }
}
