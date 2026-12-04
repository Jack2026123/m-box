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
 * 影廊：一面有深浅错落的画廊墙——倾斜 ±30°、透视 4×密度，
 * 奇数位下沉 36px 且缩到 0.94（更远），每张海报处在明显不同的
 * 前后深度上，像墙上挂着的一幅幅画、有深有浅。
 * 折叠：一块连起来折的折叠屏——倾斜 ±28°、透视 2.5×密度、
 * 只留横向三折叠（中间朝前、两边向内折，形成一个 V 形折面，
 * 三张贴紧成一组，中间留 4dp 细缝），不下沉，不做纵向折。
 * 折数 = 列数：1 列一折、2 列二折、3 列三折、4 列四折
 * （像华为 Mate XT 三折叠那样），列数切了折叠跟着变。
 * 两者一眼能分开：影廊是深浅错落的画廊墙，折叠是一块折起来的
 * 折叠屏；折叠比影廊更立体，靠的是“折”这个结构本身。
 */

// 影廊立体感参数（加强后）：倾斜 ±30°、下沉 36px、远景缩放 0.94。
const val GALLERY_TILT_DEG = 30f
const val GALLERY_SINK_PX = 36f
// 影廊远景缩放：奇数位海报缩到 0.94，看着更远，与偶数位拉开前后深度。
const val GALLERY_FAR_SCALE = 0.94f

// 折叠立体感参数：折角 ±28°（比 20° 加大，折面一眼能看出来，
// 但不到旧版 ±38° 那种大幅扭过去）；透视 2.5×密度（比影廊的 4×
// 更强，补立体感）。
const val FOLD_TILT_DEG = 28f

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

// 透视距离：越小透视越强。影廊 4×密度，折叠 2.5×密度（更强，折面更立体）。
@Composable
fun wallCameraDistance(): Float = 4f * LocalDensity.current.density

@Composable
fun foldCameraDistance(): Float = 2.5f * LocalDensity.current.density

// 影廊单张海报的墙面姿态：对称折角（col/columns）+ 交错下沉
// （index 奇数位下沉 36px 且缩到 0.94，更远）+ 小圆角
// （8dp，别盖住海报画面）。每张海报处在明显不同的前后深度上，
// 像墙上挂着的一幅幅画、有深有浅。
fun Modifier.wallPoster(col: Int, columns: Int, index: Int, cameraDistance: Float): Modifier {
    val rotationY = foldAngle(col, columns, GALLERY_TILT_DEG)
    val far = index % 2 != 0
    val translationY = if (far) GALLERY_SINK_PX else 0f
    val scale = if (far) GALLERY_FAR_SCALE else 1f
    return this
        .graphicsLayer {
            this.rotationY = rotationY
            this.translationY = translationY
            this.scaleX = scale
            this.scaleY = scale
            this.cameraDistance = cameraDistance
        }
        .clip(RoundedCornerShape(8.dp))
}

// 折叠单张海报的墙面姿态（双排墙面用，row = 第几排）：只有横向三折叠
// （中间朝前、两边向内折），不做纵向折（上下两排不再往反方向折，
// 看着干净、不乱）；不下沉，三张贴紧成一组，中间留 4dp 细缝。
fun Modifier.foldPoster(col: Int, columns: Int, row: Int, cameraDistance: Float): Modifier {
    val rotationY = foldAngle(col, columns, FOLD_TILT_DEG)
    return this
        .graphicsLayer {
            this.rotationY = rotationY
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

// 折叠单张海报的墙面姿态（列表页网格用）：只有横向三折叠，
// 不做纵向折（各行不再交替往反方向折，整页看着干净、不乱）；不下沉。
fun Modifier.foldGridPoster(index: Int, columns: Int, cameraDistance: Float): Modifier {
    val col = index % columns
    val rotationY = foldAngle(col, columns, FOLD_TILT_DEG)
    return this
        .graphicsLayer {
            this.rotationY = rotationY
            this.cameraDistance = cameraDistance
        }
        .clip(RoundedCornerShape(8.dp))
}

/**
 * 轮播顶部的海报墙页：一页 2 排、每排 columns 张，海报下面都带影片信息
 * （VodCard Stacked：海报图 + 右上集数徽章 + 下方标题），与分类行一致。
 * 没有深色底框，直接排在页面底色上；海报之间不重叠。
 * 影廊：缺口 6dp，透视倾斜 + 交错下沉（奇数位下沉 36px、缩 0.94，
 * 更远）。折叠：缺口 4dp（一条细缝），横向三折叠（折角 ±28°），
 * 立体感比影廊更强。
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
    val targetGap = if (fold) 4.dp else 6.dp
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
                    modifier = Modifier.padding(top = if (fold) 4.dp else 6.dp),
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
