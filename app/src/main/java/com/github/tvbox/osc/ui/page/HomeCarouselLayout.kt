package com.github.tvbox.osc.ui.page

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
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
import com.github.tvbox.osc.ui.theme.ControlThemeStore
import com.github.tvbox.osc.ui.theme.EffectsState
import com.github.tvbox.osc.util.HomeSettings
import com.github.tvbox.osc.util.LOG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.floor
import kotlin.math.sin

/**
 * 1.93 轮播（封面流）：顶部一排竖版海报，中间一张大，两边露出小半张
 * （离中心越远越小、越淡），自动 4 秒切一张，可左右滑，圆点居中，
 * 当前页是拉长的彩色胶囊；下面按分类分多区，每区一行前 6 部，
 * 点「全部」进该分类的完整列表。
 * 影廊模式（posterWall = true）：分类行做海报墙（透视倾斜、零重叠、
 * 海报下面带影片信息），其余不动；顶部轮播固定 1 列 cover-flow
 * （一页一张海报、左右自动翻），不跟列数走。
 * 折叠模式（posterWall = true + foldWall = true）：分类行做折叠海报墙
 * （横向三折叠，折角 ±15°，折数 = 列数）；顶部轮播是大小海报轮播
 * （见 FoldHeroCarousel：中间一张大海报、四个角四张小海报，
 * 谁转到中间谁放大，4 秒自动转一圈循环，也能手动左右滑）。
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

    // 顶上轮播：折叠是大小海报轮播（见 FoldHeroCarousel）；影廊/轮播是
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
                    .clip(RoundedCornerShape(16.dp))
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
                    onImage = { image ->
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

// 折叠顶上：大小海报轮播（影廊的翻书轮播不动，沉浸/普通/简约/轮播不动）。
// 5 个位置：左上、左下、中间、右上、右下；中间永远是 1 张大海报，
// 四个角是小海报；海报在这 5 个位置之间转，谁转到中间谁就是大海报，
// 离开中间的变回小海报。海报数不固定：8 张就轮着进这 5 个位置
// （一次显示 5 张，剩下 3 张在外面等着）；5 张以下有几张排几张，
// 不够 5 张不硬凑：4 张是中间大 + 3 张小排周围，3 张是中间大 + 两边小，
// 2 张是中间大 + 旁边 1 张小，1 张就中间 1 张大海报。
// 一直循环着转：转完一圈再从头转；4 秒自动转一组，也能手动左右滑切页；
// 圆点保留（点数 = 海报数）。平着的，不斜、不翻书、不露两边小海报，
// 干净利落；主海报下面有标题（CarouselHero 同款渐变 + 标题），
// 小海报不带标题；点哪张进哪张的详情。

// 5 个位置的轮换顺序（左上 → 左下 → 中间 → 右上 → 右下）：
// 海报按这个顺序依次进位置，每转一页窗口滑 1 格，中间永远是大海报。
private fun foldHeroSlotOrder(count: Int): List<Int> = when {
    count >= 5 -> listOf(0, 1, 2, 3, 4)
    count == 4 -> listOf(0, 1, 2, 3)
    count == 3 -> listOf(0, 1, 2)
    count == 2 -> listOf(0, 1)
    else -> listOf(0)
}

// 第 page 页时，中间（大海报）位置上是第几张海报：
// 位置按 slotOrder 的顺序轮换，中间位置的下标是 slotOrder 里的第 2 个
// （5 张时）——直接用 page 对海报数取模，一页一张往前轮。
private fun foldHeroCenterIndex(page: Int, count: Int): Int =
    if (count <= 0) 0 else page.mod(count)

// 折叠顶上大小海报轮播。
@Composable
private fun FoldHeroCarousel(
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onBackdropSeed: (Int?) -> Unit,
) {
    val count = videos.size
    if (count == 0) return
    val pageCount = count
    val pagerState = rememberPagerState(pageCount = { pageCount })
    val scope = rememberCoroutineScope()

    // 轮播跟海报变色：当前页定下来就取中间那张大海报的 seed。
    var settledPage by remember { mutableStateOf(0) }
    var pendingPic by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { settledPage = it }
    }
    val settledPic = videos.getOrNull(foldHeroCenterIndex(settledPage, count))?.pic
    LaunchedEffect(settledPage) {
        if (settledPic.isNullOrEmpty()) return@LaunchedEffect
        if (HomeBackdrop.has(settledPic)) {
            onBackdropSeed(HomeBackdrop.seedOf(settledPic))
        } else {
            pendingPic = settledPic
        }
    }

    // 自动轮播：4 秒转一组，一直循环（转完一圈回第一组）；用户正在滑的时候不抢。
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

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            FoldHeroPage(
                videos = videos,
                centerIndex = foldHeroCenterIndex(page, count),
                onCardClick = onCardClick,
                onPosterImage = onPosterImage,
            )
        }
        // 圆点：居中，当前页是拉长的彩色胶囊；点数 = 海报数。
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

// 大小海报轮播的一页：5 个位置（左上、左下、中间、右上、右下），
// 中间大、四角小；海报数不够 5 张时按张数排（见 foldHeroSlotOrder）。
// 布局：左、右两列小海报，中间一列大海报；小海报两张叠一列
// （上下各一张），大海报一列占满高度。
// 尺寸从海报比例算：两列小海报 + 中间大海报，缝 8dp；
// 5 张：中间大海报宽约 (W + gap * aspect - gap * 2) / 2；
// 3 张：左右各 1 列小海报（左列 1 张、右列 1 张，竖向居中）；
// 2 张：中间大 + 右边 1 张小；1 张：中间 1 张大。
// 360dp 宽的手机上，中间大海报约 159dp 宽（约 238dp 高），
// 小海报约 77dp 宽（约 115dp 高）。
@Composable
private fun FoldHeroPage(
    videos: List<Movie.Video>,
    centerIndex: Int,
    onCardClick: (Movie.Video) -> Unit,
    onPosterImage: (Movie.Video, Image) -> Unit,
) {
    val count = videos.size
    val slots = foldHeroSlotOrder(count)
    // 这一页显示的海报：从 centerIndex 往前数，窗口里的 5 个（或更少）
    // 位置按 slotOrder 排；窗口每次滑 1 格，海报依次进出。
    val aspect = EffectsState.config.posterAspectRatio
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        val gap = 8.dp
        val width = maxWidth
        // 位置 → 海报：中间位置（slots 里的第 centerSlot 个）放 centerIndex
        // 那张；其他位置按顺序放它前后那几张（往前、往后轮着进）。
        // 中间位置在 slot 顺序里的下标：5 张 [左上， 左下， 中间， 右上， 右下]
        // 是第 2 个；4 张 [左上， 左下， 中间， 右上] 是第 2 个；
        // 3 张 [左， 中间， 右] 是第 1 个；2 张 [中间， 右] 是第 0 个；
        // 1 张是第 0 个。
        val centerSlot = when (slots.size) {
            5, 4 -> 2
            3 -> 1
            else -> 0
        }
        val placed = mutableMapOf<Int, Movie.Video>()
        slots.forEachIndexed { slotPos, slot ->
            val offset = slotPos - centerSlot
            val videoIndex = (centerIndex + offset).mod(count)
            placed[slot] = videos[videoIndex]
        }
        // 5 张：左列 [左上， 左下]，中列 [中间]，右列 [右上， 右下]；
        // 4 张：左列 [左上， 左下]，中列 [中间]，右列 [右上]；
        // 3 张：左列 [左]，中列 [中间]，右列 [右]；
        // 2 张：中列 [中间]，右列 [右]；1 张：中列 [中间]。
        val sideCols = when (slots.size) {
            5 -> 2
            4 -> 2
            3 -> 2
            2 -> 1
            else -> 0
        }
        val centerW = when (sideCols) {
            // 注意：Dp 只能写在乘号左边（gap * 2），写 2 * gap 编译不过
            // （Int 没有 times(Dp) 这个重载）。
            2 -> (width + gap * aspect - gap * 2) / 2
            1 -> (width - gap + gap * aspect / 2) / 1.5f
            else -> width * 0.6f
        }
        val centerH = centerW / aspect
        val smallW = (centerH / 2 - gap / 2) * aspect
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (sideCols == 0) Arrangement.Center else Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左列小海报（5 张：左上 + 左下；4 张：左上 + 左下；
            // 3 张：左 1 张竖向居中；2 张：没有左列）。
            if (sideCols == 2) {
                val leftSlots = when (slots.size) {
                    5 -> listOf(0, 1)
                    4 -> listOf(0, 1)
                    3 -> listOf(0)
                    else -> emptyList()
                }
                FoldHeroSideColumn(
                    slots = leftSlots,
                    placed = placed,
                    smallW = smallW,
                    centerH = centerH,
                    gap = gap,
                    onCardClick = onCardClick,
                    onPosterImage = onPosterImage,
                )
            }
            // 中间大海报（永远是 centerIndex 那张）。
            val centerVideo = placed[slots[centerSlot]]
            if (centerVideo != null) {
                FoldHeroMainPoster(
                    video = centerVideo,
                    width = centerW,
                    height = centerH,
                    onCardClick = onCardClick,
                    onPosterImage = onPosterImage,
                )
            }
            // 右列小海报（5 张：右上 + 右下；4 张：右上 1 张；
            // 3 张：右 1 张竖向居中；2 张：右 1 张竖向居中）。
            if (sideCols >= 1) {
                val rightSlots = when (slots.size) {
                    5 -> listOf(3, 4)
                    4 -> listOf(3)
                    3 -> listOf(2)
                    2 -> listOf(1)
                    else -> emptyList()
                }
                FoldHeroSideColumn(
                    slots = rightSlots,
                    placed = placed,
                    smallW = smallW,
                    centerH = centerH,
                    gap = gap,
                    onCardClick = onCardClick,
                    onPosterImage = onPosterImage,
                )
            }
        }
    }
}

// 大小海报轮播的一列小海报：1 张竖向居中，2 张上下叠（缝 8dp）。
@Composable
private fun FoldHeroSideColumn(
    slots: List<Int>,
    placed: Map<Int, Movie.Video>,
    smallW: Dp,
    centerH: Dp,
    gap: Dp,
    onCardClick: (Movie.Video) -> Unit,
    onPosterImage: (Movie.Video, Image) -> Unit,
) {
    Column(
        modifier = Modifier.width(smallW).height(centerH),
        verticalArrangement = if (slots.size > 1) Arrangement.spacedBy(gap) else Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        slots.forEach { slot ->
            val video = placed[slot] ?: return@forEach
            FoldHeroSmallPoster(
                video = video,
                width = smallW,
                onCardClick = onCardClick,
                onPosterImage = onPosterImage,
            )
        }
    }
}

// 大小海报轮播的小海报：平的（不斜、不翻书），点进详情。
@Composable
private fun FoldHeroSmallPoster(
    video: Movie.Video,
    width: Dp,
    onCardClick: (Movie.Video) -> Unit,
    onPosterImage: (Movie.Video, Image) -> Unit,
) {
    val aspect = EffectsState.config.posterAspectRatio
    VodPoster(
        video.name, video.pic,
        year = video.year, sourceKey = video.sourceKey,
        tmdbCacheOnly = true, altName = video.en,
        size = PosterSize.LARGE, warp = true,
        onImage = { image -> onPosterImage(video, image) },
        modifier = Modifier
            .width(width)
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCardClick(video) },
    )
}

// 大小海报轮播的中间大海报：平的（不斜、不翻书），下面有标题
// （CarouselHero 同款：海报底部渐变 + 标题字），点进详情。
@Composable
private fun FoldHeroMainPoster(
    video: Movie.Video,
    width: Dp,
    height: Dp,
    onCardClick: (Movie.Video) -> Unit,
    onPosterImage: (Movie.Video, Image) -> Unit,
) {
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCardClick(video) },
    ) {
        VodPoster(
            video.name, video.pic,
            year = video.year, sourceKey = video.sourceKey,
            tmdbCacheOnly = true, altName = video.en,
            size = PosterSize.LARGE, warp = true,
            onImage = { image -> onPosterImage(video, image) },
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                    ),
                ),
        )
        Text(
            text = video.name ?: "",
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            maxLines = 2,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}
