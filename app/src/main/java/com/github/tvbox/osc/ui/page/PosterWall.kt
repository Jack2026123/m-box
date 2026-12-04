package com.github.tvbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.Image
import com.github.tvbox.osc.bean.Movie
import com.github.tvbox.osc.ui.components.PosterSize
import com.github.tvbox.osc.ui.components.VodCard
import com.github.tvbox.osc.ui.components.VodCardStyle
import com.github.tvbox.osc.ui.components.VodPoster
import com.github.tvbox.osc.ui.components.appCardShape
import com.github.tvbox.osc.ui.components.fxEngravedTextStyle
import com.github.tvbox.osc.ui.components.ratingBadgeText
import com.github.tvbox.osc.ui.components.wallpaperCardBackground
import com.github.tvbox.osc.ui.theme.EffectsState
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
 * 1 列是单张海报对折（不是书）：一张海报在中间对折，左右两半
 * 在折痕处折出 ±20°，书脊朝前、两边向后微曲，像一张折起来的卡片。
 * 两者一眼能分开：影廊是深浅错落的画廊墙，折叠是一块折起来的
 * 折叠屏；折叠比影廊更立体，靠的是“折”这个结构本身。
 */

// 影廊立体感参数（加强后）：倾斜 ±30°、下沉 36px、远景缩放 0.94。
const val GALLERY_TILT_DEG = 30f
const val GALLERY_SINK_PX = 36f
// 影廊远景缩放：奇数位海报缩到 0.94，看着更远，与偶数位拉开前后深度。
const val GALLERY_FAR_SCALE = 0.94f

// 1 列：一排只有一张海报，折叠也没东西可折——海报放大、居中，
// 像一张主打海报/大封面，带一点轻微倾斜（保留 3D 感），标题和集数
// 在下面。宽度收一收（内容宽的一半），别做成满宽大海报，不然一张
// 海报竖向占大半屏、一屏只能看一张。
const val SINGLE_COLUMN_WIDTH_FRACTION = 0.5f
const val SINGLE_COLUMN_TILT_DEG = 14f

// 折叠 1 列：单张海报对折——一张海报在中间对折，左右两半在中间折痕处
// 折出 ±20°，书脊朝前、两边向后微曲，像一张折起来的卡片，带 3D 折感。
// 左半 rotationY = -20°（右边缘 = 折痕朝前），右半 +20°（左边缘 = 折痕
// 朝前），转轴都在折痕边；透视 2.5×（折叠同款）。
const val SINGLE_FOLD_TILT_DEG = 20f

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

// 1 列单张海报的姿态：轻微倾斜（保留 3D 感），不下沉、不缩放。
// 影廊和折叠在 1 列时都一样——一张大海报，没东西可折。
fun Modifier.singleColumnPoster(tiltDeg: Float, cameraDistance: Float): Modifier {
    return this
        .graphicsLayer {
            this.rotationY = tiltDeg
            this.cameraDistance = cameraDistance
        }
        .clip(RoundedCornerShape(8.dp))
}

// 1 列时的倾斜方向：第 position 张左右交替，-14°/+14°。
fun singleColumnTilt(position: Int): Float =
    if (position % 2 == 0) -SINGLE_COLUMN_TILT_DEG else SINGLE_COLUMN_TILT_DEG

// 折叠 1 列的单张对折海报：一列时只显示一张海报，但这张海报本身在
// 中间对折——左右两半在折痕处折出 ±20°，像一张折起来的卡片；
// 折痕（中间）朝前、两边向后微曲，带 3D 折感。标题在海报下面、
// 集数徽章在海报右上（和 VodCard Stacked 一样）。
// 点按进详情、长按出菜单（和 VodCard 一样）。
@Composable
fun FoldedSinglePoster(
    video: Movie.Video,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit = {},
    onPosterImage: ((Movie.Video, Image) -> Unit)? = null,
    cameraDistance: Float,
    modifier: Modifier = Modifier,
) {
    val aspect = EffectsState.config.posterAspectRatio
    Column(
        modifier = modifier.combinedClickable(
            onClick = { onCardClick(video) },
            onLongClick = { onCardLongClick(video) },
        ),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val fullW = maxWidth
            val fullH = fullW / aspect
            Box(modifier = Modifier.fillMaxWidth().height(fullH)) {
                Row(modifier = Modifier.fillMaxSize()) {
                    // 左半：右边缘（折痕）朝前、左边缘向后微曲。
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clipToBounds()
                            .graphicsLayer {
                                rotationY = -SINGLE_FOLD_TILT_DEG
                                transformOrigin = TransformOrigin(1f, 0.5f)
                                this.cameraDistance = cameraDistance
                            },
                    ) {
                        VodPoster(
                            video.name, video.pic,
                            year = video.year, sourceKey = video.sourceKey,
                            tmdbCacheOnly = true, altName = video.en,
                            size = PosterSize.LARGE, warp = true,
                            onImage = onPosterImage?.let { handler ->
                                { image: Image -> handler(video, image) }
                            },
                            modifier = Modifier.width(fullW).height(fullH),
                        )
                    }
                    // 右半：左边缘（折痕）朝前、右边缘向后微曲。
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clipToBounds()
                            .graphicsLayer {
                                rotationY = SINGLE_FOLD_TILT_DEG
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                this.cameraDistance = cameraDistance
                            },
                    ) {
                        VodPoster(
                            video.name, video.pic,
                            year = video.year, sourceKey = video.sourceKey,
                            tmdbCacheOnly = true, altName = video.en,
                            size = PosterSize.LARGE, warp = true,
                            onImage = onPosterImage?.let { handler ->
                                { image: Image -> handler(video, image) }
                            },
                            modifier = Modifier.width(fullW).height(fullH).offset(x = -fullW / 2),
                        )
                    }
                }
                // 集数徽章（右上，和 VodCard Stacked 同款，不跟随折面转，字看得清）。
                FoldedPosterBadge(video, Modifier.align(Alignment.TopEnd))
            }
        }
        Text(
            text = video.name ?: "",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

// 集数徽章：和 VodCard.RatingBadge 同款（右上小胶囊，备注里的集数/评分）。
@Composable
private fun FoldedPosterBadge(video: Movie.Video, modifier: Modifier = Modifier) {
    val badge = ratingBadgeText(video.note) ?: return
    Text(
        text = badge,
        style = fxEngravedTextStyle(MaterialTheme.typography.labelMedium),
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        modifier = modifier
            .padding(8.dp)
            .clip(appCardShape(12.dp))
            .background(wallpaperCardBackground(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), highTransparent = true))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/**
 * 轮播顶部的海报墙页：一页 2 排、每排 columns 张，海报下面都带影片信息
 * （VodCard Stacked：海报图 + 右上集数徽章 + 下方标题），与分类行一致。
 * 没有深色底框，直接排在页面底色上；海报之间不重叠。
 * 影廊：缺口 6dp，透视倾斜 + 交错下沉（奇数位下沉 36px、缩 0.94，
 * 更远）。折叠：缺口 4dp（一条细缝），横向三折叠（折角 ±28°），
 * 立体感比影廊更强。
 * 1 列：折叠是单张海报对折——一页只显示一张海报，这张海报本身在
 * 中间对折（左右两半在折痕处折出 ±20°，像一张折起来的卡片）；
 * 自动翻页靠轮播 4 秒一切（就是翻页），用户左右滑手动翻页；
 * 影廊是一页一张海报（轮播那种 cover-flow：中间一张、两边露出小海报，
 * 轻微倾斜 ±14° 按页交替），左右自动翻（4 秒翻一张），也能手动左右滑着翻，
 * 不要上下两排大海报竖着排；海报不用特意放大，按轮播的尺寸来。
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
    // 影廊 1 列单张海报的倾斜方向按页交替（-14°/+14°）。
    pageIndex: Int = 0,
) {
    val cameraDistance = if (fold) foldCameraDistance() else wallCameraDistance()
    val tiltDeg = if (fold) FOLD_TILT_DEG else GALLERY_TILT_DEG
    val targetGap = if (fold) 4.dp else 6.dp
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cols = columns.coerceIn(1, 4)
        if (cols == 1) {
            if (fold) {
                // 折叠 1 列：单张海报对折——一页只显示一张海报，这张海报
                // 本身在中间对折（左右两半在折痕处折出 ±20°，像一张折起
                // 来的卡片）；自动翻页靠轮播 4 秒一切（就是翻页），用户
                // 左右滑手动翻页。海报内容、标题和集数看得清。
                val video = videos.firstOrNull()
                if (video != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        FoldedSinglePoster(
                            video = video,
                            onCardClick = onCardClick,
                            onCardLongClick = onCardLongClick,
                            onPosterImage = onPosterImage,
                            cameraDistance = cameraDistance,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                // 影廊 1 列：一页一张海报，轮播那种 cover-flow——中间一张、
                // 两边露出小海报（ pager 内容边距 72dp + 离中心越远越小越淡，
                // 见 CarouselWallHero）；左右自动翻（4 秒翻一张，轮播的
                // 自动切就是翻页），也能手动左右滑着翻，不要上下两排
                // 大海报竖着排。海报不用特意放大，按轮播的尺寸来；
                // 倾斜方向按页交替（-14°/+14°），保留 3D 感。
                val video = videos.firstOrNull()
                if (video != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        VodCard(
                            video = video,
                            onClick = { onCardClick(video) },
                            onLongClick = { onCardLongClick(video) },
                            modifier = Modifier.fillMaxWidth()
                                .singleColumnPoster(singleColumnTilt(pageIndex), cameraDistance),
                            style = VodCardStyle.Stacked,
                            onPosterImage = onPosterImage?.let { handler ->
                                { image: Image -> handler(video, image) }
                            },
                        )
                    }
                }
            }
            return@BoxWithConstraints
        }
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
