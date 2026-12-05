package com.github.tvbox.osc.ui.page

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.Image
import com.github.tvbox.osc.bean.Movie
import com.github.tvbox.osc.ui.activity.PartitionListActivity
import com.github.tvbox.osc.ui.components.HomeBackdrop
import com.github.tvbox.osc.ui.components.ImagePalette
import com.github.tvbox.osc.ui.components.PosterSize
import com.github.tvbox.osc.ui.components.VodPoster
import com.github.tvbox.osc.ui.components.appCardShape
import com.github.tvbox.osc.ui.components.fxCardShadow
import com.github.tvbox.osc.ui.theme.ControlThemeStore
import com.github.tvbox.osc.ui.theme.EffectsState
import com.github.tvbox.osc.util.HomeSettings
import com.github.tvbox.osc.util.LOG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 1.93 轮播（封面流）：顶部一排竖版海报，中间一张大，两边露出小半张
 * （离中心越远越小、越淡），自动 4 秒切一张，可左右滑，圆点居中，
 * 当前页是拉长的彩色胶囊；下面按分类分多区，每区一行前 6 部，
 * 点「全部」进该分类的完整列表。
 * 影廊模式（posterWall = true）：分类行做海报墙（透视倾斜、零重叠、
 * 海报下面带影片信息），其余不动；顶部轮播固定 1 列 cover-flow
 * （一页一张海报、左右自动翻），不跟列数走。
 * 折叠模式（posterWall = true + foldWall = true）：分类行做折叠海报墙
 * （横向三折叠，折角 ±15°，1/2/3/4 列统一山谷形）；顶部轮播是
 * 大风车轮播（见 FoldHeroCarousel：中间一张大海报、四个角四张小海报，
 * 谁转到中间谁放大，4 秒自动转一组、一直循环；切换时海报绕着中间
 * 像风车叶片一样转圈，不用左右滑；点小海报或点圆点就转到那张）。
 */
@Composable
fun HomeCarouselLayout(
    vm: HomeViewModel,
    topPadding: Dp,
    contentPadding: PaddingValues,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit,
    onShowCatsSheet: () -> Unit = {},
    // 1.99 轮播跟海报变色（沉浸同款）：当前页海报取 seed，上交 HomePage.backdropSeed。
    onBackdropSeed: (Int?) -> Unit = {},
    // 影廊模式：顶部与分类行都做海报墙；轮播模式保持原样。
    posterWall: Boolean = false,
    // 折叠模式：须与 posterWall = true 一起用。
    foldWall: Boolean = false,
) {
    val context = LocalContext.current
    val rec by vm.rec.collectAsStateWithLifecycle()
    val sorts by vm.sorts.collectAsStateWithLifecycle()
    val partitions by vm.partitions.collectAsStateWithLifecycle()
    val currentSource by vm.currentSource.collectAsStateWithLifecycle()

    LaunchedEffect(sorts) {
        sorts.forEach { vm.ensureLoaded(it.id.orEmpty()) }
    }

    val sectionOrder = ControlThemeStore.getHomeSectionOrder()
    val orderedPartitions = remember(partitions, sectionOrder) {
        val ids = partitions.map { it.sort.id.orEmpty() }
        val orderedIds = ControlThemeStore.orderedHomeSectionIds(ids)
        val byId = partitions.associateBy { it.sort.id.orEmpty() }
        orderedIds.mapNotNull { byId[it] }
    }

    // 顶上轮播：折叠是大风车轮播（见 FoldHeroCarousel）；影廊/轮播是
    // 固定 1 列 cover-flow，一页一张海报，4 秒自动翻，不跟列数走；
    // 列数只控制下面的分类行和列表页。
    // 固定取 8 张（和轮播模式一样），凑 8 页。
    val wallColumns by HomeSettings.wallColumnsFlow.collectAsStateWithLifecycle()
    val carouselVideos = rec.videos.take(8)
    // 2.01：左右都让侧边栏（之前分类胶囊、分区标题都只认左边，侧边栏换到右边就压上去了）。
    val navStart = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val navEnd = contentPadding.calculateEndPadding(LocalLayoutDirection.current)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPadding),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 56.dp + contentPadding.calculateBottomPadding()),
        ) {
            if (carouselVideos.isNotEmpty()) {
                item(key = "carousel") {
                    if (foldWall) {
                        FoldHeroCarousel(
                            videos = carouselVideos,
                            onCardClick = onCardClick,
                            onBackdropSeed = onBackdropSeed,
                        )
                    } else if (posterWall) {
                        CarouselWallHero(
                            videos = carouselVideos,
                            onCardClick = onCardClick,
                            onBackdropSeed = onBackdropSeed,
                        )
                    } else {
                        CarouselHero(
                            videos = carouselVideos,
                            onCardClick = onCardClick,
                            onBackdropSeed = onBackdropSeed,
                        )
                    }
                }
            }
            // 1.93：轮播下面加分类胶囊行（跟沉浸一样，点分类进该分类，点展开进全部分类弹层）。
            item(key = "carousel_cats") {
                HomeCategoryChips(
                    sorts = sorts,
                    onOpenSort = { sort -> PartitionListActivity.startForPartition(context, sort) },
                    modifier = Modifier.padding(start = navStart, end = navEnd),
                    onExpandClick = onShowCatsSheet,
                    // 海报墙模式：轮播墙下面到“全部分类”的空收紧（24dp → 8dp）。
                    tightTop = posterWall,
                )
            }
            item(key = "carousel_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp + navStart, end = 16.dp + navEnd, top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = currentSource?.name?.takeIf { it.isNotEmpty() } ?: "",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (sorts.isEmpty()) {
                item(key = "carousel_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp + navStart, end = 16.dp + navEnd, top = 16.dp, bottom = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无分类",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(orderedPartitions, key = { it.sort.id.orEmpty() }) { p ->
                PartitionSection(
                    title = p.sort.name ?: "",
                    state = p.state,
                    videos = p.videos.take(6),
                    onLoadMore = {},
                    onCardClick = onCardClick,
                    onCardLongClick = onCardLongClick,
                    onOpenAll = { PartitionListActivity.startForPartition(context, p.sort) },
                    onRetry = { vm.retryPartition(p) },
                    modifier = Modifier.padding(start = navStart, end = navEnd),
                    // 影廊模式：每分类行与轮播顶部共用同一套海报墙排布；
                    // 折叠模式：每分类行与轮播顶部共用同一套折叠海报墙排布。
                    posterWall = posterWall,
                    foldWall = foldWall,
                    wallColumns = wallColumns,
                )
            }
            item(key = "carousel_bottom") {
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun CarouselHero(
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onBackdropSeed: (Int?) -> Unit,
) {
    val count = videos.size
    val pagerState = rememberPagerState(pageCount = { count })
    val scope = rememberCoroutineScope()

    // 1.99 轮播跟海报变色（HeroSpotlight 同款）：当前页定下来就取 seed，
    // 有缓存直接推，没缓存等海报图加载好再推；邻页预加载只缓存，不抢。
    var settledPage by remember { mutableStateOf(0) }
    var pendingPic by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { settledPage = it }
    }
    val settledPic = if (count > 0) videos.getOrNull(settledPage % count)?.pic else null
    LaunchedEffect(settledPage) {
        if (settledPic.isNullOrEmpty()) return@LaunchedEffect
        if (HomeBackdrop.has(settledPic)) {
            onBackdropSeed(HomeBackdrop.seedOf(settledPic))
        } else {
            pendingPic = settledPic
        }
    }

    // 自动轮播：4 秒切一张；用户正在滑的时候不抢。
    LaunchedEffect(pagerState, count) {
        while (true) {
            delay(4000)
            if (count > 1 && !pagerState.isScrollInProgress) {
                pagerState.animateScrollToPage((pagerState.currentPage + 1) % count)
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 72.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val video = videos[page % count]
            // 3.16 占位图也要受控：图片没到手时球画不出来，立体不能跟着
            // 跳——否则占位图既没球又没立体。onImage 里上报到手。
            var posterLoaded by remember(video.pic) { mutableStateOf(false) }
            // 封面流：离中心越远越小、越淡，中间一张大，两边露出小半张。
            val pageOffset =
                ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
            val scale = lerp(1f, 0.82f, pageOffset.coerceIn(0f, 1f))
            val alpha = lerp(1f, 0.65f, pageOffset.coerceIn(0f, 1f))
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    }
                    .fillMaxWidth()
                    .aspectRatio(EffectsState.config.posterAspectRatio)
                    // 立体悬浮画在海报表面上，和分类行/列表页同款：
                    // 曲面成球时跳过（球自带网格高光，和 PressableCard 的
                    // skipRelief 同款逻辑）——只在图片到手时跳，没到手时
                    // 球画不出来，立体得留着，否则占位图不受控。
                    // 圆角跟全局走，默认 16dp，和原来一样。
                    .then(
                        if (wallPosterEffects().warpDegree > 0f && posterLoaded) Modifier
                        else Modifier.fxCardShadow(appCardShape(16.dp), effects = wallPosterEffects())
                    )
                    .clip(appCardShape(16.dp))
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
                    warp = true,
                    effects = wallPosterEffects(),
                    onImage = { image ->
                        posterLoaded = true
                        val pic = video.pic
                        if (!HomeBackdrop.has(pic)) {
                            scope.launch {
                                val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                                HomeBackdrop.put(pic, seed)
                                LOG.i("carousel-backdrop seed=${seed ?: -1} pic=${pic.orEmpty().takeLast(24)}")
                                if (pic == pendingPic) onBackdropSeed(seed)
                            }
                        }
                    },
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.55f),
                                ),
                            ),
                        ),
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = video.name ?: "",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (video.year > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = video.year.toString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.8f),
                        )
                    }
                }
            }
        }
        // 圆点：居中，当前页是拉长的彩色胶囊。
        if (count > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(count) { i ->
                    Box(
                        modifier = Modifier
                            .size(
                                width = if (i == pagerState.currentPage) 22.dp else 8.dp,
                                height = 8.dp,
                            )
                            .clip(CircleShape)
                            .background(
                                if (i == pagerState.currentPage) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                            ),
                    )
                    if (i < count - 1) Spacer(modifier = Modifier.width(6.dp))
                }
            }
        }
    }
}

@Composable
private fun CarouselWallHero(
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onBackdropSeed: (Int?) -> Unit,
) {
    // 顶上轮播固定 1 列 cover-flow（影廊专用，折叠走 FoldHeroCarousel）：
    // 一页一张海报，4 秒切一张，可左右滑，不跟列数走；列数只控制分类行和列表页。
    // 影廊 1 列：普通单张海报 cover-flow。竖向收紧：内容边距 96dp
    // （比轮播的 72dp 更大，海报更小、占地更少），圆点上下留白收小。
    // 翻页像翻书：一页一页翻过去（页面翻足 180° 再落回平的），
    // 8 页翻完回第一页循环；翻过 90° 后露素色书页背，不露镜像海报。
    val wallSize = 1
    val walls = remember(videos, wallSize) { videos.chunked(wallSize) }
    val pageCount = walls.size.coerceAtLeast(1)
    val pagerState = rememberPagerState(pageCount = { pageCount })
    val scope = rememberCoroutineScope()

    // 1.99 轮播跟海报变色（HeroSpotlight 同款）：当前页定下来就取 seed，
    // 有缓存直接推，没缓存等海报图加载好再推；取墙面第一张海报的 seed。
    var settledPage by remember { mutableStateOf(0) }
    var pendingPic by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { settledPage = it }
    }
    val settledPic = walls.getOrNull(settledPage)?.firstOrNull()?.pic
    LaunchedEffect(settledPage) {
        if (settledPic.isNullOrEmpty()) return@LaunchedEffect
        if (HomeBackdrop.has(settledPic)) {
            onBackdropSeed(HomeBackdrop.seedOf(settledPic))
        } else {
            pendingPic = settledPic
        }
    }

    // 自动轮播：4 秒切一面墙；用户正在滑的时候不抢。
    LaunchedEffect(pagerState, pageCount) {
        while (true) {
            delay(4000)
            if (pageCount > 1 && !pagerState.isScrollInProgress) {
                pagerState.animateScrollToPage((pagerState.currentPage + 1) % pageCount)
            }
        }
    }

    val onPosterImage: (Movie.Video, Image) -> Unit = { video, image ->
        val pic = video.pic
        if (!HomeBackdrop.has(pic)) {
            scope.launch {
                val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                HomeBackdrop.put(pic, seed)
                LOG.i("carousel-backdrop seed=${seed ?: -1} pic=${pic.orEmpty().takeLast(24)}")
                if (pic == pendingPic) onBackdropSeed(seed)
            }
        }
    }

    // cover-flow（中间一张、两边露出小海报）：离中心越远越小、越淡
    // （和轮播 CarouselHero 同款缩放/淡出）；内容边距 96dp，比轮播的
    // 72dp 更大，海报更小、竖向占地更少。
    // 翻书：翻页像翻书一样一页一页翻过去——页面绕中心翻足 180° 再落回
    // 平的（8 页翻完回第一页循环）；翻过 90° 后露素色书页背，不露镜像海报。
    val flipCameraDistance = 6f * LocalDensity.current.density
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 96.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            // 带符号的页偏移：0 = 居中，+1 = 左侧小海报，-1 = 右侧小海报。
            // frac 让正向/反向翻页的页面都朝同一个方向翻（像同一本书的书页）；
            // sin 让页面在两端（居中/侧边）都是平的，翻到中间翻足 180°。
            val off = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
            val pageOffset = off.absoluteValue
            val coverScale = lerp(1f, 0.82f, pageOffset.coerceIn(0f, 1f))
            val coverAlpha = lerp(1f, 0.65f, pageOffset.coerceIn(0f, 1f))
            val flipRotation = if (pageOffset > 1f) 0f else {
                val frac = off - floor(off)
                -180f * sin(PI.toFloat() * frac)
            }
            Box(
                modifier = Modifier.graphicsLayer {
                    scaleX = coverScale
                    scaleY = coverScale
                    alpha = coverAlpha
                    rotationY = flipRotation
                    cameraDistance = flipCameraDistance
                },
            ) {
                PosterWallPage(
                    videos = walls.getOrNull(page).orEmpty(),
                    onCardClick = onCardClick,
                    onPosterImage = onPosterImage,
                    columns = 1,
                    fold = false,
                    pageIndex = page,
                )
                // 书页背面：翻过 90° 后盖住镜像海报，露出一张素色书页背。
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .alpha(if (flipRotation.absoluteValue > 90f) 1f else 0f),
                )
            }
        }
        // 圆点：居中，当前页是拉长的彩色胶囊。
        if (pageCount > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(pageCount) { i ->
                    Box(
                        modifier = Modifier
                            .size(
                                width = if (i == pagerState.currentPage) 22.dp else 8.dp,
                                height = 8.dp,
                            )
                            .clip(CircleShape)
                            .background(
                                if (i == pagerState.currentPage) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                            ),
                    )
                    if (i < pageCount - 1) Spacer(modifier = Modifier.width(6.dp))
                }
            }
        }
    }
}

// 折叠顶上：大风车轮播（影廊的翻书轮播不动，沉浸/普通/简约/轮播不动）。
// 5 个位置：左上、左下、中间、右上、右下；中间永远是 1 张大海报，
// 四个角是小海报；海报在这 5 个位置之间转，谁转到中间谁就是大海报，
// 离开中间的变回小海报。海报数不固定：8 张就轮着进这 5 个位置
// （一次显示 5 张，剩下 3 张在外面等着）；5 张以下有几张排几张，
// 不够 5 张不硬凑：4 张是中间大 + 3 张小排周围，3 张是中间大 + 两边小，
// 2 张是中间大 + 旁边 1 张小，1 张就中间 1 张大海报。
// 一直循环着转：转完一圈再从头转；4 秒自动转一组；切换时海报绕着中间
// 像风车叶片一样沿圆形轨迹转过去，不用左右滑；圆点保留（点数 = 海报数，
// 点一下转到那张）。平着的，不斜、不翻书、不露两边小海报，
// 干净利落；主海报下面有标题（CarouselHero 同款渐变 + 标题），
// 小海报不带标题；点中间大海报进详情，点小海报转到那张。

// 5 个位置的轮换顺序（左上 → 左下 → 中间 → 右上 → 右下）：
// 海报按这个顺序依次进位置，每转一页窗口滑 1 格，中间永远是大海报。
private fun foldHeroSlotOrder(count: Int): List<Int> = when {
    count >= 5 -> listOf(0, 1, 2, 3, 4)
    count == 4 -> listOf(0, 1, 2, 3)
    count == 3 -> listOf(0, 1, 2)
    count == 2 -> listOf(0, 1)
    else -> listOf(0)
}

// 大风车轮播本体：5 个位置（左上、左下、中间、右上、右下）固定，
// 中间永远是大海报；切换时 5 张海报绕着中间转，像风车叶片一样
// 沿圆形轨迹转过去（不是左右平移、不是中间一张单独翻转）；
// 自动 4 秒转一组、一直循环；点小海报或点圆点就转到那张。
// 布局：左列 [左上， 左下]，中列 [中间]，右列 [右上， 右下]；
// 海报少时：4 张是 [左上， 左下， 中间， 右上]，3 张是
// [左， 中间， 右]，2 张是 [中间， 右]，1 张只有中间。
// 转一格：每张海报移到下一个位置（右下 → 右上 → 中间 → 左下 →
// 左上 → 出去，新海报从右下进来），中间那张放大、其余小。
@Composable
private fun FoldHeroCarousel(
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onBackdropSeed: (Int?) -> Unit,
) {
    val count = videos.size
    if (count == 0) return
    val scope = rememberCoroutineScope()
    var centerIndex by remember { mutableStateOf(0) }
    val progress = remember { Animatable(0f) }
    val mutex = remember { Mutex() }
    // 手动转完后重新计时（自动 4 秒不抢手动）。
    var autoTick by remember { mutableStateOf(0) }

    // 转一格（调用方须持有 mutex）：海报沿弧线转到下一个位置，
    // 转完中心换成下一张、进度归零；中途取消就回到转之前的样子。
    suspend fun stepOnce() {
        try {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
            centerIndex = (centerIndex + 1) % count
        } finally {
            withContext(NonCancellable) { progress.snapTo(0f) }
        }
    }

    // 海报数变了（换源）：中心越界就回 0，进度归零。
    LaunchedEffect(count) {
        if (centerIndex >= count) centerIndex = 0
        progress.snapTo(0f)
    }

    // 自动转：4 秒一组、一直循环。
    LaunchedEffect(count, autoTick) {
        while (true) {
            delay(4000)
            if (count > 1 && mutex.tryLock()) {
                try { stepOnce() } finally { mutex.unlock() }
            }
        }
    }

    // 点小海报 / 点圆点：转到那张（一步一步转过去，像风车一直转到目标）。
    fun jumpTo(target: Int) {
        if (count <= 1 || target == centerIndex) return
        scope.launch {
            mutex.withLock {
                var guard = 0
                while (centerIndex != target && guard <= count) {
                    stepOnce()
                    guard++
                }
            }
            autoTick++
        }
    }

    // 轮播跟海报变色：定住的中间海报取 seed。
    var pendingPic by remember { mutableStateOf<String?>(null) }
    val settledPic = videos.getOrNull(centerIndex.mod(count))?.pic
    LaunchedEffect(centerIndex) {
        if (settledPic.isNullOrEmpty()) return@LaunchedEffect
        if (HomeBackdrop.has(settledPic)) {
            onBackdropSeed(HomeBackdrop.seedOf(settledPic))
        } else {
            pendingPic = settledPic
        }
    }

    val onPosterImage: (Movie.Video, Image) -> Unit = { video, image ->
        val pic = video.pic
        if (!HomeBackdrop.has(pic)) {
            scope.launch {
                val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                HomeBackdrop.put(pic, seed)
                LOG.i("carousel-backdrop seed=${seed ?: -1} pic=${pic.orEmpty().takeLast(24)}")
                if (pic == pendingPic) onBackdropSeed(seed)
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        FoldHeroWindmill(
            videos = videos,
            centerIndex = centerIndex,
            progress = progress.value,
            onPosterClick = { video, isCenter ->
                if (isCenter) onCardClick(video)
                else {
                    val target = videos.indexOf(video)
                    if (target >= 0) jumpTo(target)
                }
            },
            onPosterImage = onPosterImage,
        )
        // 圆点：居中，当前是拉长的彩色胶囊；点数 = 海报数；点一下转到那张。
        if (count > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(count) { i ->
                    val selected = i == centerIndex.mod(count)
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .clickable { jumpTo(i) }
                            .size(
                                width = if (selected) 22.dp else 8.dp,
                                height = 8.dp,
                            )
                            .clip(CircleShape)
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                            ),
                    )
                    if (i < count - 1) Spacer(modifier = Modifier.width(6.dp))
                }
            }
        }
    }
}

// 风车轮播里一张海报的位置（px）。
private data class HeroRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f
}

// 风车轮播里一张海报当前这一帧的样子。
private data class WindmillItem(
    val video: Movie.Video,
    val centerX: Float, val centerY: Float,
    val width: Float, val height: Float,
    val alpha: Float,
    val rotation: Float,
    val largeness: Float,
    val isCenter: Boolean,
)

// 风车弧线：从 (sx, sy) 到 (ex, ey)，中途向外鼓（绕着圆心 hub 转），
// t = 0 在起点、t = 1 在终点；鼓的幅度是距离的 0.35 倍，中间最大。
private fun arcPoint(
    sx: Float, sy: Float, ex: Float, ey: Float, t: Float,
    hubX: Float, hubY: Float,
): Pair<Float, Float> {
    if (t <= 0f) return Pair(sx, sy)
    if (t >= 1f) return Pair(ex, ey)
    val dx = ex - sx
    val dy = ey - sy
    val dist = sqrt(dx * dx + dy * dy)
    if (dist < 1f) return Pair(lerp(sx, ex, t), lerp(sy, ey, t))
    val midX = (sx + ex) / 2f - hubX
    val midY = (sy + ey) / 2f - hubY
    var px = -dy / dist
    var py = dx / dist
    if (px * midX + py * midY < 0f) {
        px = -px
        py = -py
    }
    val bow = 0.35f * dist * sin(t * PI.toFloat())
    return Pair(lerp(sx, ex, t) + px * bow, lerp(sy, ey, t) + py * bow)
}

// 从圆心指向 (cx, cy) 的单位方向（新海报进来 / 旧海报出去的方向）。
private fun outwardDir(cx: Float, cy: Float, hubX: Float, hubY: Float): Pair<Float, Float> {
    val dx = cx - hubX
    val dy = cy - hubY
    val len = sqrt(dx * dx + dy * dy)
    if (len < 1f) return Pair(0f, 1f)
    return Pair(dx / len, dy / len)
}

// 大风车轮播本体：5 个位置固定（左列 2 张、中间 1 张大、右列 2 张），
// 海报按位置摆；转一格时（progress 0→1），每张海报沿弧线移到下一个
// 位置（弧线向外鼓、绕着中间转，像风车叶片），中间那张由大变小、
// 进来中间那张由小变大；新海报从右下外面滑进来、旧海报从左上外面滑出去。
// 位置尺寸：两列小海报 + 中间大海报，横缝 8dp、上下叠着的两张小海报
// 之间留 12dp 竖缝；360dp 宽的手机上，中间大海报约 160dp 宽（约 240dp 高），
// 小海报约 76dp 宽（约 114dp 高）。
@Composable
private fun FoldHeroWindmill(
    videos: List<Movie.Video>,
    centerIndex: Int,
    progress: Float,
    onPosterClick: (Movie.Video, Boolean) -> Unit,
    onPosterImage: ((Movie.Video, Image) -> Unit)? = null,
) {
    val count = videos.size
    val slots = foldHeroSlotOrder(count)
    val centerSlotPos = when (slots.size) { 5, 4 -> 2; 3 -> 1; else -> 0 }
    val aspect = EffectsState.config.posterAspectRatio
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        val widthDp = maxWidth
        val hGap = 8.dp
        val vGap = 12.dp
        val sideCols = when (slots.size) { 5, 4, 3 -> 2; 2 -> 1; else -> 0 }
        val centerW = when (sideCols) {
            2 -> (widthDp + vGap * aspect - hGap * 2) / 2
            1 -> (widthDp - hGap + vGap * aspect / 2) / 1.5f
            else -> widthDp * 0.6f
        }
        val centerH = centerW / aspect
        val smallW = (centerH / 2 - vGap / 2) * aspect
        val smallH = smallW / aspect
        // 5 个位置的矩形（px），按 slotPos 排。
        val widthPx = with(density) { widthDp.toPx() }
        val hGapPx = with(density) { hGap.toPx() }
        val vGapPx = with(density) { vGap.toPx() }
        val centerWPx = with(density) { centerW.toPx() }
        val centerHPx = with(density) { centerH.toPx() }
        val smallWPx = with(density) { smallW.toPx() }
        val smallHPx = with(density) { smallH.toPx() }
        val leftX = 0f
        val centerX = when (sideCols) {
            2 -> smallWPx + hGapPx
            1 -> 0f
            else -> (widthPx - centerWPx) / 2f
        }
        val rightX = widthPx - smallWPx
        val midY = (centerHPx - smallHPx) / 2f
        val rects: List<HeroRect> = when (slots.size) {
            5 -> listOf(
                HeroRect(leftX, 0f, smallWPx, smallHPx),
                HeroRect(leftX, smallHPx + vGapPx, smallWPx, smallHPx),
                HeroRect(centerX, 0f, centerWPx, centerHPx),
                HeroRect(rightX, 0f, smallWPx, smallHPx),
                HeroRect(rightX, smallHPx + vGapPx, smallWPx, smallHPx),
            )
            4 -> listOf(
                HeroRect(leftX, 0f, smallWPx, smallHPx),
                HeroRect(leftX, smallHPx + vGapPx, smallWPx, smallHPx),
                HeroRect(centerX, 0f, centerWPx, centerHPx),
                HeroRect(rightX, midY, smallWPx, smallHPx),
            )
            3 -> listOf(
                HeroRect(leftX, midY, smallWPx, smallHPx),
                HeroRect(centerX, 0f, centerWPx, centerHPx),
                HeroRect(rightX, midY, smallWPx, smallHPx),
            )
            2 -> listOf(
                HeroRect(centerX, 0f, centerWPx, centerHPx),
                HeroRect(rightX, midY, smallWPx, smallHPx),
            )
            else -> listOf(HeroRect(centerX, 0f, centerWPx, centerHPx))
        }
        // 转一格前后的位置表：slotPos -> 海报下标。
        val placedNow = HashMap<Int, Int>()
        val placedNext = HashMap<Int, Int>()
        slots.forEachIndexed { slotPos, _ ->
            placedNow[slotPos] = (centerIndex + slotPos - centerSlotPos).mod(count)
            placedNext[slotPos] = (centerIndex + 1 + slotPos - centerSlotPos).mod(count)
        }
        val t = progress.coerceIn(0f, 1f)
        val hubX = widthPx / 2f
        val hubY = centerHPx / 2f
        val enterPx = with(density) { 56.dp.toPx() }
        val items = ArrayList<WindmillItem>()
        val allVideos = LinkedHashSet<Int>()
        placedNow.values.forEach { allVideos.add(it) }
        placedNext.values.forEach { allVideos.add(it) }
        for (vid in allVideos) {
            val oldSlot = placedNow.entries.firstOrNull { it.value == vid }?.key
            val newSlot = placedNext.entries.firstOrNull { it.value == vid }?.key
            val video = videos[vid]
            val startRect: HeroRect
            val endRect: HeroRect
            var startAlpha = 1f
            var endAlpha = 1f
            var startScale = 1f
            var endScale = 1f
            var startLarge = 0f
            var endLarge = 0f
            when {
                oldSlot != null && newSlot != null -> {
                    startRect = rects[oldSlot]
                    endRect = rects[newSlot]
                    startLarge = if (oldSlot == centerSlotPos) 1f else 0f
                    endLarge = if (newSlot == centerSlotPos) 1f else 0f
                }
                oldSlot == null -> {
                    // 新进来：从右下外面滑进来（从透明、小一点长出来）。
                    endRect = rects[newSlot!!]
                    val dir = outwardDir(endRect.centerX, endRect.centerY, hubX, hubY)
                    startRect = HeroRect(
                        endRect.left + dir.first * enterPx,
                        endRect.top + dir.second * enterPx,
                        endRect.width, endRect.height,
                    )
                    startAlpha = 0f
                    startScale = 0.85f
                    endLarge = if (newSlot == centerSlotPos) 1f else 0f
                }
                else -> {
                    // 旧出去：从左上外面滑出去（变透明、缩一点）。
                    startRect = rects[oldSlot!!]
                    val dir = outwardDir(startRect.centerX, startRect.centerY, hubX, hubY)
                    endRect = HeroRect(
                        startRect.left + dir.first * enterPx,
                        startRect.top + dir.second * enterPx,
                        startRect.width, startRect.height,
                    )
                    endAlpha = 0f
                    endScale = 0.85f
                    startLarge = if (oldSlot == centerSlotPos) 1f else 0f
                }
            }
            val (cx, cy) = arcPoint(
                startRect.centerX, startRect.centerY,
                endRect.centerX, endRect.centerY, t, hubX, hubY,
            )
            val w = lerp(startRect.width, endRect.width, t) * lerp(startScale, endScale, t)
            val h = lerp(startRect.height, endRect.height, t) * lerp(startScale, endScale, t)
            val largeness = lerp(startLarge, endLarge, t)
            items.add(
                WindmillItem(
                    video = video,
                    centerX = cx, centerY = cy,
                    width = w, height = h,
                    alpha = lerp(startAlpha, endAlpha, t),
                    rotation = -14f * sin(t * PI.toFloat()),
                    largeness = largeness,
                    isCenter = newSlot == centerSlotPos,
                ),
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(centerH)) {
            // 先画小的、后画大的（中间大海报在最上面）。
            items.sortedBy { it.largeness }.forEach { item ->
                FoldHeroWindmillPoster(
                    video = item.video,
                    centerX = item.centerX, centerY = item.centerY,
                    width = item.width, height = item.height,
                    alpha = item.alpha, rotation = item.rotation,
                    largeness = item.largeness,
                    onClick = { onPosterClick(item.video, item.isCenter && t == 0f) },
                    onPosterImage = onPosterImage,
                )
            }
        }
    }
}

// 风车轮播里的一张海报：按给定的中心点和尺寸摆，带一点自转
// （转的时候斜一下、停稳时是平的）；中间大海报带标题，
// 小海报不带标题（标题跟着 largeness 淡入淡出）。
@Composable
private fun FoldHeroWindmillPoster(
    video: Movie.Video,
    centerX: Float, centerY: Float,
    width: Float, height: Float,
    alpha: Float,
    rotation: Float,
    largeness: Float,
    onClick: () -> Unit,
    onPosterImage: ((Movie.Video, Image) -> Unit)?,
) {
    val density = LocalDensity.current
    // 3.16 占位图也要受控：图片没到手时球画不出来，立体不能跟着跳。
    var posterLoaded by remember(video.pic) { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .offset {
                IntOffset(
                    (centerX - width / 2f).roundToInt(),
                    (centerY - height / 2f).roundToInt(),
                )
            }
            .size(
                width = with(density) { width.toDp() },
                height = with(density) { height.toDp() },
            )
            .graphicsLayer {
                this.rotationZ = rotation
                this.alpha = alpha
            }
            // 立体悬浮画在海报表面上，和分类行/列表页同款：
            // 曲面成球时跳过（球自带网格高光，和 PressableCard 的
            // skipRelief 同款逻辑）——只在图片到手时跳，没到手时
            // 球画不出来，立体得留着，否则占位图不受控。
            // 圆角跟全局走，默认 8dp，和原来一样。
            .then(
                if (wallPosterEffects().warpDegree > 0f && posterLoaded) Modifier
                else Modifier.fxCardShadow(appCardShape(8.dp), effects = wallPosterEffects())
            )
            .clip(appCardShape(8.dp))
            .clickable { onClick() },
    ) {
        VodPoster(
            video.name, video.pic,
            year = video.year, sourceKey = video.sourceKey,
            tmdbCacheOnly = true, altName = video.en,
            size = PosterSize.LARGE, warp = true,
            effects = wallPosterEffects(),
            onImage = { image: Image ->
                posterLoaded = true
                onPosterImage?.invoke(video, image)
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (largeness > 0.02f) {
            // 中间大海报的标题：白字 + 很淡的字影，不垫黑渐变——
            // 底部黑影去掉后标题直接落在海报上，字影只保亮底上的可读性。
            Text(
                text = video.name ?: "",
                style = MaterialTheme.typography.titleMedium.copy(
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.45f),
                        offset = Offset(0f, 1f),
                        blurRadius = 4f,
                    ),
                ),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                    .alpha(largeness),
            )
        }
    }
}
