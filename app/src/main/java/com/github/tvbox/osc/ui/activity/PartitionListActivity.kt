@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.github.tvbox.osc.ui.activity

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.github.tvbox.osc.ui.theme.enableTransparentEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.util.lerp
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.tvbox.osc.R
import com.github.tvbox.osc.base.BaseActivity
import com.github.tvbox.osc.ui.components.SheetHostScaffold
import com.github.tvbox.osc.ui.components.WallpaperBackdrop
import com.github.tvbox.osc.bean.Movie
import com.github.tvbox.osc.bean.MovieSort
import com.github.tvbox.osc.ui.components.FilterSheet
import com.github.tvbox.osc.ui.components.FilterSheetLegacy
import com.github.tvbox.osc.util.HomeSettings
import com.github.tvbox.osc.ui.components.capsuleGroupBorderColor
import com.github.tvbox.osc.ui.components.LoadState
import com.github.tvbox.osc.ui.components.LoadStateBox
import com.github.tvbox.osc.ui.components.AppTopBarScaffold
import com.github.tvbox.osc.ui.components.wallpaperAwarePageBackground
import com.github.tvbox.osc.ui.components.VodCard
import com.github.tvbox.osc.ui.components.VodCardMenu
import com.github.tvbox.osc.ui.components.VodCardStyle
import com.github.tvbox.osc.ui.components.glassTopBarSurface
import com.github.tvbox.osc.ui.components.rememberVodCardMenuState
import com.github.tvbox.osc.ui.WindowSize
import com.github.tvbox.osc.ui.page.PartitionListVM
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.tvbox.osc.ui.page.FOLD_TILT_DEG
import com.github.tvbox.osc.ui.page.GALLERY_TILT_DEG
import com.github.tvbox.osc.ui.page.dispatchVodCardClick
import com.github.tvbox.osc.ui.page.foldCameraDistance
import com.github.tvbox.osc.ui.page.foldGridPoster
import com.github.tvbox.osc.ui.page.openVodCardOrDetail
import com.github.tvbox.osc.ui.page.shouldPrefetchNextPage
import com.github.tvbox.osc.ui.page.wallCameraDistance
import com.github.tvbox.osc.ui.page.BOOK_SPINE_GAP
import com.github.tvbox.osc.ui.page.SINGLE_COLUMN_WIDTH_FRACTION
import com.github.tvbox.osc.ui.page.bookLeftPage
import com.github.tvbox.osc.ui.page.bookRightPage
import com.github.tvbox.osc.ui.page.singleColumnPoster
import com.github.tvbox.osc.ui.page.singleColumnTilt
import com.github.tvbox.osc.ui.page.wallPoster
import com.github.tvbox.osc.ui.page.wallRowMetrics
import com.github.tvbox.osc.ui.theme.AVBoxTheme
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlin.math.absoluteValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.tvbox.osc.ui.page.jumpToSearch

class PartitionListActivity : BaseActivity() {

    companion object {
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SORT = "sort_json"
        private const val EXTRA_VIDEOS = "videos_json"
        const val MODE_PARTITION = "partition"
        const val MODE_SEARCH = "search"
        const val MODE_FOLDER = "folder"

        fun startForPartition(context: Context, sort: MovieSort.SortData) {
            context.startActivity(Intent(context, PartitionListActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_PARTITION)
                putExtra(EXTRA_TITLE, sort.name ?: "")
                putExtra(EXTRA_SORT, Gson().toJson(sort))
            })
        }

        fun startForFolder(context: Context, folderId: String, folderName: String) {
            val sort = MovieSort.SortData(folderId, folderName)
            context.startActivity(Intent(context, PartitionListActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_FOLDER)
                putExtra(EXTRA_TITLE, folderName)
                putExtra(EXTRA_SORT, Gson().toJson(sort))
            })
        }

        fun startForSearch(context: Context, videos: List<Movie.Video>, title: String) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                val videosJson = Gson().toJson(videos)
                withContext(Dispatchers.Main) {
                    context.startActivity(Intent(context, PartitionListActivity::class.java).apply {
                        putExtra(EXTRA_MODE, MODE_SEARCH)
                        putExtra(EXTRA_TITLE, title)
                        putExtra(EXTRA_VIDEOS, videosJson)
                    })
                }
            }
        }
    }

    override fun shouldRefreshAutoSize(): Boolean = true

    override fun hideSysBar() {
    }

    override fun init() {
        enableTransparentEdgeToEdge()
        findViewById<ComposeView>(R.id.compose_view).setContent {
            AVBoxTheme {
                SheetHostScaffold {
                    WallpaperBackdrop()
                    PartitionListScreen(
                        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_PARTITION,
                        title = intent.getStringExtra(EXTRA_TITLE) ?: "",
                        sortJson = intent.getStringExtra(EXTRA_SORT),
                        videosJson = intent.getStringExtra(EXTRA_VIDEOS),
                    )
                }
            }
        }
    }
}

@Composable
private fun PartitionListScreen(mode: String, title: String, sortJson: String?, videosJson: String?) {
    val context = LocalContext.current
    val vm: PartitionListVM = viewModel()
    var filterOpen by remember { mutableStateOf(false) }
    val ui by vm.ui.collectAsState()
    val vodMenu = rememberVodCardMenuState()

    LaunchedEffect(sortJson) {
        if (mode != PartitionListActivity.MODE_SEARCH && sortJson != null) {
            vm.initIfNeed(Gson().fromJson(sortJson, MovieSort.SortData::class.java))
        }
    }
    LaunchedEffect(vm) {
        vm.actionMessages.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }
    val searchVideos by produceState<List<Movie.Video>>(emptyList(), videosJson) {
        val json = videosJson ?: return@produceState
        value = withContext(Dispatchers.IO) {
            val type = object : TypeToken<List<Movie.Video>>() {}.type
            Gson().fromJson<List<Movie.Video>>(json, type)
        }
    }

    AppTopBarScaffold(
        containerColor = wallpaperAwarePageBackground(MaterialTheme.colorScheme.surfaceContainer),
        titleContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            BarActionBox(R.drawable.ic_arrow_left, stringResource(R.string.common_back)) {
                (context as? Activity)?.finish()
            }
        },
    ) { topPad, bottomPad ->
        when {
            mode == PartitionListActivity.MODE_SEARCH -> VideoGrid(
                videos = searchVideos,
                onCardClick = { video -> context.openVodCardOrDetail(video) },
                onCardLongClick = { video -> vodMenu.show(video) },
                onLoadMore = {},
                topPadding = topPad - 20.dp,
            )

            ui.state == PartitionListVM.State.Loading -> LoadStateBox(
                state = LoadState.Loading,
                emptyText = "",
                errorText = "",
                retryText = "",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topPad),
                loadingContent = { ContainedLoadingIndicator(Modifier.size(64.dp)) },
            )

            ui.state == PartitionListVM.State.Empty -> LoadStateBox(
                state = LoadState.Empty,
                emptyText = stringResource(R.string.common_empty_content),
                errorText = "",
                retryText = "",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topPad),
            )

            else -> VideoGrid(
                videos = ui.videos,
                onCardClick = { video -> context.dispatchVodCardClick(video, onAction = { vm.runAction(it) }) },
                onCardLongClick = { video -> vodMenu.show(video) },
                onLoadMore = { vm.loadMore() },
                enableLoadMore = true,
                topPadding = topPad - 20.dp,
            )
        }
        // 1.97：筛选钮底边和普通首页漏斗钮对齐——首页底栏 82dp（MainScreen
        // ShortNavigationBar），分类页没有底栏，所以这里直接垫 82dp，按钮底边
        // 离屏底 16+82dp，和普通那个一样高（之前只垫 16dp，贴着屏底太往下了）。
        if (mode == PartitionListActivity.MODE_PARTITION) {
            val selectedCount = vm.sort?.filterSelectCount() ?: 0
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp + 72.dp + bottomPad)
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable { filterOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_filter),
                    contentDescription = stringResource(R.string.common_filter),
                    tint = if (selectedCount > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }

    val menuContext = LocalContext.current
    VodCardMenu(vodMenu) { menuContext.jumpToSearch(it) }

    if (filterOpen) {
        vm.sort?.let { sort ->
            // 2.00：分类筛选就改轮播和普通（新弹层，普通那样）；沉浸和简约走旧弹层，不变。
            // 影廊与轮播同款（新弹层）。
            val layout = HomeSettings.current()
            if (layout == HomeSettings.HomeLayout.Vertical || layout == HomeSettings.HomeLayout.Carousel ||
                layout == HomeSettings.HomeLayout.Gallery || layout == HomeSettings.HomeLayout.Fold) {
                FilterSheet(
                    sort = sort,
                    onDismiss = { filterOpen = false },
                    onApply = { selection ->
                        vm.applyFilter(selection)
                    },
                )
            } else {
                FilterSheetLegacy(
                    sort = sort,
                    onDismiss = { filterOpen = false },
                    onApply = { selection ->
                        vm.applyFilter(selection)
                    },
                )
            }
        }
    }
}

@Composable
private fun BarActionBox(
    iconRes: Int,
    contentDescription: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .glassTopBarSurface(CircleShape, MaterialTheme.colorScheme.surfaceBright)
            // 3.25：返回/筛选钮加描边——与底栏同一道胶囊描边颜色卡（1dp，圆形），
            // 只加描边，不动点击、大小、玻璃效果。
            .border(1.dp, capsuleGroupBorderColor(), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun VideoGrid(
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit,
    onLoadMore: () -> Unit = {},
    enableLoadMore: Boolean = false,
    topPadding: Dp = 0.dp,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    // 影廊/折叠模式：列表页也做海报墙（列数跟首页海报墙走 1/2/3/4，
    // 折叠的折数就是列数；其他模式还是原来的普通网格）。
    val layout = HomeSettings.current()
    val isGallery = layout == HomeSettings.HomeLayout.Gallery
    val isFold = layout == HomeSettings.HomeLayout.Fold
    val isWall = isGallery || isFold
    val wallColumns by HomeSettings.wallColumnsFlow.collectAsStateWithLifecycle()
    val gridColumns = if (isWall) wallColumns else WindowSize.gridColumns(
        availableWidthDp = (maxWidth - 32.dp).value.toInt(),
        minColumns = 3,
    )
    val cameraDistance = if (isFold) foldCameraDistance() else wallCameraDistance()
    val tiltDeg = if (isFold) FOLD_TILT_DEG else GALLERY_TILT_DEG
    val targetGap = if (isFold) 4.dp else 6.dp
    val hSpacing = if (isWall) {
        wallRowMetrics(maxWidth - 32.dp, gridColumns, tiltDeg, targetGap).second
    } else {
        12.dp
    }
    val gridState = rememberLazyGridState()
    if (isGallery && gridColumns == 1) {
        // 影廊 1 列：一次只显示一张大海报，左右自动翻（4 秒翻一张，
        // 和轮播/书一样），也能手动左右滑着翻；不要上下滚动的竖向列表
        // （一屏两三张大海报、上下滑着看）。折叠 1 列的书不动。
        GallerySingleColumnPager(
            videos = videos,
            onCardClick = onCardClick,
            onCardLongClick = onCardLongClick,
            onLoadMore = onLoadMore,
            enableLoadMore = enableLoadMore,
            topPadding = topPadding,
            cameraDistance = cameraDistance,
        )
        return@BoxWithConstraints
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(gridColumns),
        state = gridState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topPadding + 28.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(hSpacing),
        verticalArrangement = Arrangement.spacedBy(if (isWall) 12.dp else 16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (isFold && gridColumns == 1) {
            // 书（折叠 1 列）：竖向一本一本排开，每本左右两页各一张海报，
            // 中间书脊（两页之间的缝 + 折面）；书页微折 ±12°，书脊朝前、
            // 书页向后微曲，海报内容、标题和集数看得清。
            // 这里是滚动列表、没有自动翻页（自动翻页在轮播顶部）。
            val pairs = videos.chunked(2)
            itemsIndexed(
                pairs,
                key = { i, pair -> "${i}_${pair.firstOrNull()?.id}_${pair.firstOrNull()?.name}" },
            ) { _, pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(BOOK_SPINE_GAP),
                ) {
                    pair.forEachIndexed { i, video ->
                        VodCard(
                            video = video,
                            onClick = { onCardClick(video) },
                            onLongClick = { onCardLongClick(video) },
                            style = VodCardStyle.Stacked,
                            modifier = Modifier.weight(1f).let {
                                if (i == 0) it.bookLeftPage(cameraDistance)
                                else it.bookRightPage(cameraDistance)
                            },
                        )
                    }
                    // 只有一张（最后一本单张）：右页留空，像书的空白页。
                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        } else {
            itemsIndexed(videos, key = { i, video -> "${i}_${video.id}_${video.name}" }) { index, video ->
                if (isWall && gridColumns == 1) {
                    // 影廊 1 列：一排一张大海报，像轮播中间那张主海报——
                    // 大、突出、有主角感；这里是竖向滚动的列表，一张张
                    // 大海报上下排开、自己滑着看，不自动切、没有圆点、
                    // 没有两边的小海报。宽度收一半居中，别满宽，不然一张
                    // 竖向占大半屏、一屏只能看一张；轻微倾斜 ±14° 交替，保留 3D 感。
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        VodCard(
                            video = video,
                            onClick = { onCardClick(video) },
                            onLongClick = { onCardLongClick(video) },
                            style = VodCardStyle.Stacked,
                            modifier = Modifier.fillMaxWidth(SINGLE_COLUMN_WIDTH_FRACTION)
                                .singleColumnPoster(singleColumnTilt(index), cameraDistance),
                        )
                    }
                } else {
                    VodCard(
                        video = video,
                        onClick = { onCardClick(video) },
                        onLongClick = { onCardLongClick(video) },
                        style = VodCardStyle.Stacked,
                        modifier = when {
                            isFold -> Modifier.foldGridPoster(index, gridColumns, cameraDistance)
                            isGallery -> Modifier.wallPoster(index % gridColumns, gridColumns, index, cameraDistance)
                            else -> Modifier
                        },
                    )
                }
            }
        }
        if (enableLoadMore) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                LaunchedEffect(videos.size) { onLoadMore() }
            }
        }
    }
    if (enableLoadMore) {
        LaunchedEffect(gridState, videos.size) {
            snapshotFlow { gridState.layoutInfo }
                .first { info ->
                    val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@first false
                    shouldPrefetchNextPage(last, info.totalItemsCount, gridColumns)
                }
            onLoadMore()
        }
    }
    }
}

/**
 * 影廊 1 列列表页：一次只显示一张大海报，左右自动翻（4 秒翻一张，
 * 和轮播/书一样），也能手动左右滑着翻；不要上下滚动的竖向列表。
 * 标题和集数在海报下面，显示清楚。翻到快末尾时预加载下一页
 * （和网格同一套阈值）；到最后一张时，有更多就加载更多、没有更多
 * 就停在最后一张（搜索模式没有更多，自动回到第一张继续翻）。
 */
@Composable
private fun GallerySingleColumnPager(
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit,
    onLoadMore: () -> Unit,
    enableLoadMore: Boolean,
    topPadding: Dp,
    cameraDistance: Float,
) {
    val count = videos.size
    val pagerState = rememberPagerState(pageCount = { videos.size })
    // 自动翻：4 秒翻一张（和轮播/书一样）；用户正在滑的时候不抢。
    LaunchedEffect(pagerState, count) {
        while (true) {
            delay(4000)
            if (count > 1 && !pagerState.isScrollInProgress) {
                val next = pagerState.currentPage + 1
                if (next < count) {
                    pagerState.animateScrollToPage(next)
                } else if (enableLoadMore) {
                    // 到最后一张：有更多就加载（VM 的 loadMore 有
                    // busy/hasMore 守卫，反复调是 no-op），等新数据
                    // 到了再接着翻。
                    onLoadMore()
                } else {
                    // 搜索模式没有更多：回到第一张继续翻。
                    pagerState.animateScrollToPage(0)
                }
            }
        }
    }
    // 翻到快末尾时预加载下一页（和网格同一套阈值）。
    LaunchedEffect(pagerState, count) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            if (enableLoadMore && shouldPrefetchNextPage(page, videos.size, 1)) {
                onLoadMore()
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPadding + 28.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HorizontalPager(
            state = pagerState,
            // 轮播那种 cover-flow：内容边距 72dp，中间一张、两边露出小海报。
            contentPadding = PaddingValues(horizontal = 72.dp),
            pageSpacing = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { page ->
            val video = videos.getOrNull(page) ?: return@HorizontalPager
            // cover-flow：离中心越远越小、越淡（和轮播 CarouselHero 同款）。
            val pageOffset =
                ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
            val coverScale = lerp(1f, 0.82f, pageOffset.coerceIn(0f, 1f))
            val coverAlpha = lerp(1f, 0.65f, pageOffset.coerceIn(0f, 1f))
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = coverScale
                        scaleY = coverScale
                        alpha = coverAlpha
                    },
                contentAlignment = Alignment.Center,
            ) {
                VodCard(
                    video = video,
                    onClick = { onCardClick(video) },
                    onLongClick = { onCardLongClick(video) },
                    style = VodCardStyle.Stacked,
                    modifier = Modifier.fillMaxWidth()
                        .singleColumnPoster(singleColumnTilt(page), cameraDistance),
                )
            }
        }
        // 页码指示：页数少时圆点（和轮播同款），页数多时显示“第 n / 共 m 张”。
        if (count > 1) {
            if (count <= 12) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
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
                    }
                }
            } else {
                Text(
                    text = "${pagerState.currentPage + 1} / $count",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
                )
            }
        }
    }
}
