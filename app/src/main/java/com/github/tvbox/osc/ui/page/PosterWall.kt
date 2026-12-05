package com.github.tvbox.osc.ui.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.Image
import com.github.tvbox.osc.bean.Movie
import com.github.tvbox.osc.ui.components.ControlElementKind
import com.github.tvbox.osc.ui.components.VodCard
import com.github.tvbox.osc.ui.components.VodCardStyle
import com.github.tvbox.osc.ui.components.resolveElementEffects
import com.github.tvbox.osc.ui.theme.EffectsConfig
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
 * 折叠：一块连起来折的折叠屏——倾斜 ±15°、透视 2.5×密度、
 * 只留横向三折叠，不下沉，不做纵向折。海报与海报之间都有缝
 * （10dp，先保证缝：海报可以收窄，缝不能省）；缝里不放铰链销，
 * 就是一条干净的缝，折的时候绕竖直折线转。
 * 1/2/3/4 列全部用同一个三折叠格式（Mike 手绘图那个——
 * 上段上宽下窄、中段竖直、下段上窄下宽，外边朝前、中间在后，
 * 像一本打开的书（山谷形）；横向三折叠，折线竖直，只绕 Y 轴折，
 * 不做 rotationX）。列数一切样式不变，只有列数变。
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

// 1 列：一排只有一张海报，折叠也没东西可折——海报放大、居中，
// 像一张主打海报/大封面，带一点轻微倾斜（保留 3D 感），标题和集数
// 在下面。宽度收一收（内容宽的一半），别做成满宽大海报，不然一张
// 海报竖向占大半屏、一屏只能看一张。
const val SINGLE_COLUMN_WIDTH_FRACTION = 0.5f
const val SINGLE_COLUMN_TILT_DEG = 14f

// 折叠立体感参数：折角 ±15°（原来 ±28° 歪得太厉害，Mike 说减小，
// 15° 左右歪得轻、折的感觉还在）；透视 2.5×密度（比影廊的 4×
// 更强，补立体感）。
const val FOLD_TILT_DEG = 15f

// 曲面/悬浮立体接线（3.15）：墙面与列表页海报读卡片组的曲面/浮雕——
// 主题设置里调的就是卡片组；总开关关/种类不在范围时 resolveElementEffects
// 回落全局，和首页海报行同一份值。elementId 只用来定种类
// （resolveUserKind 不看 id），墙面行级读数没有单张海报的 id，走这个固定 id。
@Composable
fun wallPosterEffects(): EffectsConfig =
    resolveElementEffects("poster_wall", ControlElementKind.POSTER)

// 墙面折角倍率：曲面开关关 = 1.0（现在的角度原样）；
// 开 = 1 + 0.5 × 曲率 magnitude（滑杆 100 → 1.5 倍，200 → 2 倍）。
// 折角变了缺口算法也跟着变（foldRowMetrics/wallRowMetrics/foldGapAfter
// 都拿 tiltDeg 当参数），缝还是保得住。
@Composable
fun wallTiltScale(): Float =
    1f + 0.5f * wallPosterEffects().curvatureMagnitude

// 对称折角：第 col 列（共 columns 列）的 rotationY；中间朝前、两边向内折，
// 最外侧为 ±tiltDeg；1 列时只有一块面板，朝前（0°）。
// 折数 = 列数：1 列一折、2 列二折、3 列三折、4 列四折。
// 注意：这是影廊的折角，折叠不用这个（见 foldStyleAngle）。
fun foldAngle(col: Int, columns: Int, tiltDeg: Float): Float {
    if (columns <= 1) return 0f
    return (2 * col - (columns - 1)) * tiltDeg / (columns - 1)
}

// 折叠三折叠的折角（1/2/3/4 列全部统一成同一个格式，
// 就是 Mike 手绘图那个山谷形）：外边朝前、中间在后，
// 像一本打开的书。手绘图是竖着画的、横着看：图里上段 = 左边海报、
// 中段 = 中间海报、下段 = 右边海报；横向三折叠，铰链竖直。
// 3 列是 [外边 +15°，中间 0°，外边 −15°]；单列就是平的（0°）。
// 2 列是 [+15°，−15°]；4 列是 [+15°，+5°，−5°，−15°]。
// rotationY 正 = 右边缘向后、左边缘朝前；负 = 左边缘向后、右边缘朝前。
fun foldStyleAngle(col: Int, columns: Int, tiltDeg: Float): Float {
    if (columns <= 1) return 0f
    return -(2 * col - (columns - 1)) * tiltDeg / (columns - 1)
}

// 折角 θ 的投影收进系数 k：斜着的海报每边投影收进 (C/2)*(1-cosθ) = C*k。
fun foldTiltK(tiltDeg: Float): Float =
    (1f - cos(tiltDeg * PI.toFloat() / 180f)) / 2f

// 第 col 列（共 columns 列）海报的收进系数（折叠样式的折角，
// 见 foldStyleAngle；影廊不用这个）。
fun foldAngleK(col: Int, columns: Int, tiltDeg: Float): Float =
    foldTiltK(foldStyleAngle(col, columns, tiltDeg))

// 折叠双排墙面：一行 n 张、行宽 W、目标缺口 targetGap → (卡片宽, 行间距)。
// 每对相邻海报的投影缺口 = 行间距 + C*(k_i + k_j)，k 各不相同
// （中间的海报斜得少、收进少，缺口容易贴上）；卡片宽按 k 的总和算，
// 行间距按最挤的那对（k 之和最大）算，保证每对的投影缺口都不小于
// targetGap。返回的行间距是“保底”的：最挤的那对正好是 targetGap，
// 其他对的缺口只会比它大一点（不会贴上，也不会差太多）。
// 4 列 15°、10dp、行宽 328dp：卡片 75.29dp、行间距 8.57dp，
// 三对投影缺口 [10.0, 8.86, 10.0]dp；2 列：卡片 161.76dp。
fun foldRowMetrics(rowWidth: Dp, columns: Int, tiltDeg: Float, targetGap: Dp): Pair<Dp, Dp> {
    val n = columns.coerceAtLeast(1)
    // 注意：这里不用 sumOf/maxOfOrNull（lambda 返回 Float 时重载歧义，
    // 编译不过），直接用显式循环累加，类型都写死成 Float。
    var kSum = 0f
    var maxPairK = 0f
    for (i in 0 until n - 1) {
        val pairK = foldAngleK(i, n, tiltDeg) + foldAngleK(i + 1, n, tiltDeg)
        kSum += pairK
        if (pairK > maxPairK) maxPairK = pairK
    }
    val cardWidth = (rowWidth.value - (n - 1) * targetGap.value) / (n - kSum)
    val spacing = targetGap.value - maxPairK * cardWidth
    return Dp(cardWidth) to Dp(spacing)
}

// 折叠第 i 对海报（第 i 张和第 i+1 张之间）的行内补齐量：
// 投影缺口 = 补齐量 + C*(k_i + k_{i+1})，要它正好等于 targetGap。
// 每对各补各的（中间那对斜得少、收进少，就多补一点），
// 这样 4 列时第 2 张和第 3 张之间也有 10dp，不贴在一起。
// 4 列 15°、10dp、卡片 110dp：三对补齐量 [7.92, 9.58, 7.92]dp；
// 3 列：[8.12, 8.12]dp；2 列：6.25dp。
fun foldGapAfter(col: Int, columns: Int, cardWidth: Dp, tiltDeg: Float, targetGap: Dp): Dp {
    // 下一列是 (col+1) % columns：滚动行里一组的最后一张后面
    // 是下一组的第一张（第 0 列），那对缝也要按第 0 列的折角算。
    val k = foldAngleK(col, columns, tiltDeg) + foldAngleK((col + 1) % columns, columns, tiltDeg)
    return (targetGap.value - cardWidth.value * k).dp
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
fun Modifier.wallPoster(col: Int, columns: Int, index: Int, cameraDistance: Float, tiltDeg: Float = GALLERY_TILT_DEG): Modifier {
    val rotationY = foldAngle(col, columns, tiltDeg)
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
// （各列数的样式见 foldStyleAngle），不做纵向折（上下两排不再往反方向折，
// 看着干净、不乱）；不下沉；没有铰链销（缝里就是一条干净的缝）。
// 注意 clip 在 graphicsLayer 外面（先裁、后转）：转出来的海报被裁在自己
// 那个框里，朝前的边再怎么被透视放大也伸不到旁边那张上去——布局上的缝
// 就是视觉上的缝的下限，缝先保证了，才谈别的。不要把 clip 移回里面。
fun Modifier.foldPoster(col: Int, columns: Int, row: Int, cameraDistance: Float, tiltDeg: Float = FOLD_TILT_DEG): Modifier {
    val rotationY = foldStyleAngle(col, columns, tiltDeg)
    return this
        .clip(RoundedCornerShape(8.dp))
        .graphicsLayer {
            this.rotationY = rotationY
            this.cameraDistance = cameraDistance
        }
}

// 折叠单张海报的墙面姿态（单排行，分类行用）：只有横向折叠，没有纵向折；不下沉。
fun Modifier.foldPosterRow(col: Int, columns: Int, cameraDistance: Float, tiltDeg: Float = FOLD_TILT_DEG): Modifier {
    val rotationY = foldStyleAngle(col, columns, tiltDeg)
    // clip 在 graphicsLayer 外面：转出来的海报不出自己那个框，缝才保得住（见 foldPoster）。
    return this
        .clip(RoundedCornerShape(8.dp))
        .graphicsLayer {
            this.rotationY = rotationY
            this.cameraDistance = cameraDistance
        }
}

// 折叠单张海报的墙面姿态（列表页网格用）：只有横向三折叠，
// 不做纵向折（各行不再交替往反方向折，整页看着干净、不乱）；不下沉。
fun Modifier.foldGridPoster(index: Int, columns: Int, cameraDistance: Float, tiltDeg: Float = FOLD_TILT_DEG): Modifier {
    val col = index % columns
    val rotationY = foldStyleAngle(col, columns, tiltDeg)
    // clip 在 graphicsLayer 外面：转出来的海报不出自己那个框，缝才保得住（见 foldPoster）。
    return this
        .clip(RoundedCornerShape(8.dp))
        .graphicsLayer {
            this.rotationY = rotationY
            this.cameraDistance = cameraDistance
        }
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

/**
 * 轮播顶部的海报墙页：一页 2 排、每排 columns 张，海报下面都带影片信息
 * （VodCard Stacked：海报图 + 右上集数徽章 + 下方标题），与分类行一致。
 * 没有深色底框，直接排在页面底色上；海报之间不重叠。
 * 影廊：缺口 6dp，透视倾斜 + 交错下沉（奇数位下沉 36px、缩 0.94，
 * 更远）。折叠：每对海报之间都有 10dp 缝（逐对补齐，中间那对也不贴），
 * 缝里不放铰链销；横向三折叠（折角 ±15°），立体感比影廊更强；
 * 上下两排之间也留 12dp 竖向缝（不黏在一起）。
 * 1 列：折叠和影廊一样，一页一张正常宽的海报（平的，不切三条）；
 * 自动翻页靠轮播 4 秒一切（就是翻页），
 * 用户左右滑手动翻页；影廊是一页一张海报（轮播那种 cover-flow：中间一张、两边露出小海报，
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
    // 曲面接线：折角跟卡片组曲面走（关 = 现在的角度原样）。
    val tiltScale = wallTiltScale()
    val tiltDeg = (if (fold) FOLD_TILT_DEG else GALLERY_TILT_DEG) * tiltScale
    val wallFx = wallPosterEffects()
    val targetGap = if (fold) 10.dp else 6.dp
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cols = columns.coerceIn(1, 4)
        if (cols == 1) {
            if (fold) {
                // 折叠 1 列：一页一张正常宽的海报（平的，统一山谷形，
                // 单列就是平的，不切三条）；自动翻页靠轮播 4 秒一切
                // （就是翻页），用户左右滑手动翻页。海报内容、标题
                // 和集数看得清。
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
                            modifier = Modifier.fillMaxWidth(),
                            style = VodCardStyle.Stacked,
                            effects = wallFx,
                            onPosterImage = onPosterImage?.let { handler ->
                                { image: Image -> handler(video, image) }
                            },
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
                                .singleColumnPoster(singleColumnTilt(pageIndex) * tiltScale, cameraDistance),
                            style = VodCardStyle.Stacked,
                            effects = wallFx,
                            onPosterImage = onPosterImage?.let { handler ->
                                { image: Image -> handler(video, image) }
                            },
                        )
                    }
                }
            }
            return@BoxWithConstraints
        }
        // 折叠用 foldRowMetrics：卡片宽按 k 总和算、行间距按最挤的那对算，
        // 保证每对投影缺口都不小于 10dp（影廊还是 wallRowMetrics，缺口 6dp，
        // 用同一个折角算就行——影廊每张斜得一样多）。
        val (cardWidth, spacing) = if (fold) foldRowMetrics(maxWidth - 32.dp, cols, tiltDeg, targetGap)
        else wallRowMetrics(maxWidth - 32.dp, cols, tiltDeg, targetGap)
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
                tiltDeg = tiltDeg,
                effects = wallFx,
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
                    modifier = Modifier.padding(top = if (fold) 12.dp else 6.dp),
                    fold = fold,
                    tiltDeg = tiltDeg,
                    effects = wallFx,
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
    tiltDeg: Float = FOLD_TILT_DEG,
    effects: EffectsConfig? = null,
) {
    // 折叠不用统一的 spacedBy：每对海报的投影缺口要单独补齐
    // （中间那对斜得少、收进少，不补就贴上），所以每张海报后面
    // 各垫各的（foldGapAfter），Row 的间距设成 0。
    // 影廊还是统一的 spacedBy（每张斜得一样多）。
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (fold) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(spacing),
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
                        if (fold) it.foldPoster(i, columns, row, cameraDistance, tiltDeg)
                        else it.wallPoster(i, columns, index, cameraDistance, tiltDeg)
                    }
                    // 折叠：每张海报后面垫上它那对的补齐量（最后一张不用垫，
                    // 后面没有海报了）；影廊不用垫。
                    .let {
                        if (fold && i < videos.size - 1) it.padding(end = foldGapAfter(i, columns, cardWidth, tiltDeg, 10.dp))
                        else it
                    },
                style = VodCardStyle.Stacked,
                effects = effects,
                onPosterImage = onPosterImage?.let { handler ->
                    { image: Image -> handler(video, image) }
                },
            )
        }
    }
}
