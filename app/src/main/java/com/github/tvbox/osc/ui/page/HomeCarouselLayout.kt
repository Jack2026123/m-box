package com.github.tvbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.Image
import com.github.tvbox.osc.bean.Movie
import com.github.tvbox.osc.ui.activity.PartitionListActivity
import com.github.tvbox.osc.ui.components.HomeBackdrop
import com.github.tvbox.osc.ui.components.ImagePalette
import com.github.tvbox.osc.ui.theme.ControlThemeStore
import com.github.tvbox.osc.util.LOG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 1.93 轮播（封面流）：顶部一排竖版海报，中间一张大，两边露出小半张
 * （离中心越远越小、越淡），自动 4 秒切一张，可左右滑，圆点居中，
 * 当前页是拉长的彩色胶囊；下面按分类分多区，每区一行前 6 部，
 * 点「全部」进该分类的完整列表。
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

    // 海报墙：一页 2 排共 6 张，取 12 个凑满两面墙。
    val carouselVideos = rec.videos.take(12)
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
                    CarouselHero(
                        videos = carouselVideos,
                        onCardClick = onCardClick,
                        onBackdropSeed = onBackdropSeed,
                    )
                }
            }
            // 1.93：轮播下面加分类胶囊行（跟沉浸一样，点分类进该分类，点展开进全部分类弹层）。
            item(key = "carousel_cats") {
                HomeCategoryChips(
                    sorts = sorts,
                    onOpenSort = { sort -> PartitionListActivity.startForPartition(context, sort) },
                    modifier = Modifier.padding(start = navStart, end = navEnd),
                    onExpandClick = onShowCatsSheet,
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
                    // 海报墙：每分类行与轮播顶部共用同一套倾斜重叠排布。
                    posterWall = true,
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
    // 海报墙轮播：一页一面墙（2 排共 6 张），4 秒切一面墙，可左右滑。
    val walls = remember(videos) { videos.chunked(6) }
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

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 20.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            PosterWallPage(
                videos = walls.getOrNull(page).orEmpty(),
                onCardClick = onCardClick,
                onPosterImage = onPosterImage,
            )
        }
        // 圆点：居中，当前页是拉长的彩色胶囊。
        if (pageCount > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 4.dp),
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
