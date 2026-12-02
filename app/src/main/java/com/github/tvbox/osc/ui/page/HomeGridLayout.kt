package com.github.tvbox.osc.ui.page

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.pullToRefresh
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.tvbox.osc.R
import com.github.tvbox.osc.bean.Movie
import com.github.tvbox.osc.bean.MovieSort
import com.github.tvbox.osc.ui.WindowSize
import com.github.tvbox.osc.ui.components.AVBoxBottomSheet
import com.github.tvbox.osc.ui.components.HomeBackdrop
import com.github.tvbox.osc.ui.components.ImagePalette
import com.github.tvbox.osc.ui.components.SkeletonBox
import com.github.tvbox.osc.ui.components.VodCard
import com.github.tvbox.osc.ui.components.VodCardStyle
import com.github.tvbox.osc.ui.components.posterElementId
import com.github.tvbox.osc.ui.components.posterElementIdByPosition
import com.github.tvbox.osc.ui.theme.EffectsState
import com.github.tvbox.osc.util.HomeSettings
import com.kyant.capsule.ContinuousCapsule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val HomeGridTabRowHeight = 52.dp

private val HomeTabIndicatorInset = 16.dp

private val HomeTabIndicatorHeight = 3.dp

private val HomeFilterChipSpacing = 8.dp

private val HomeFilterChipFitSlack = 2.dp

private val HomeFilterChipPadding = 14.dp

private val HomeFilterChipEqualWidthMaxWidth = 600.dp

private const val HomeGridSkeletonCount = 18

/** 右下角漏斗悬浮按钮（普通，照第二段视频；颜色跟随主题，不用粉色硬编码）。 */
private val HomeFilterFabSize = 56.dp

internal fun shouldPrefetchNextPage(
    lastVisibleIndex: Int,
    totalItemsCount: Int,
    columns: Int,
): Boolean = totalItemsCount > 0 && lastVisibleIndex >= totalItemsCount - 1 - columns

/** 列数切换图标：固定用左右交换（⇥），和「全部分类」的九宫格区分开（原来 3/4 列也用九宫格，两个一样分不清）。 */
private val HomeColumnSwitchIcon: ImageVector = Icons.Filled.SwapHoriz

@Composable
fun HomeGridLayout(
    vm: HomeViewModel,
    topPadding: Dp,
    contentPadding: PaddingValues,
    pullState: PullToRefreshState,
    layout: HomeSettings.HomeLayout,
    onShowCatsSheet: () -> Unit,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit,
) {
    // 简约 = 昏黄影视：筛选行列在分类上面；普通 = 第二段视频：漏斗悬浮按钮弹底部筛选框。
    val isSimple = layout == HomeSettings.HomeLayout.Simple
    val sorts by vm.sorts.collectAsStateWithLifecycle()
    val partitions by vm.partitions.collectAsStateWithLifecycle()
    val sourceKey by vm.currentSource.collectAsStateWithLifecycle()
    val sortLoadFailed by vm.sortLoadFailed.collectAsStateWithLifecycle()
    val titleMeasurer = rememberTextMeasurer()
    val titleLine = with(LocalDensity.current) {
        titleMeasurer.measure("M", style = MaterialTheme.typography.titleSmall).size.height.toDp()
    }

    var selectedSortId by remember { mutableStateOf("") }
    // 简约：筛选栏默认展开；用户手动收起后切分类不再自动展开。
    var filterBarVisible by remember { mutableStateOf(false) }
    var filterClosedByUser by remember { mutableStateOf(false) }
    var expandedFilter by remember { mutableStateOf<MovieSort.SortFilter?>(null) }
    // 普通：底部筛选框开关；切分类时框不关，内容跟着当前分类换。
    var filterSheetOpen by remember { mutableStateOf(false) }
    // 海报列数：null=自适应；点切换按钮 1→2→3→4→自适应，1 列即放大海报。
    var columnCount by remember { mutableStateOf<Int?>(null) }
    val gridStates = remember(sourceKey?.key) { mutableMapOf<String, LazyGridState>() }
    val seedScope = rememberCoroutineScope()

    LaunchedEffect(sorts) {
        val kept = selectedSortId.isNotEmpty() && sorts.any { it.id == selectedSortId }
        if (!kept) {
            selectedSortId = vm.activeSortId?.takeIf { id -> sorts.any { it.id == id } }
                ?: sorts.firstOrNull()?.id.orEmpty()
        }
    }

    LaunchedEffect(selectedSortId) {
        if (selectedSortId.isNotEmpty()) vm.ensureLoaded(selectedSortId)
    }

    val partition = partitions.firstOrNull { it.sort.id == selectedSortId }
    val sort = partition?.sort ?: sorts.firstOrNull { it.id == selectedSortId }
    // 空筛选组（没有任何取值）整组不显示。
    val visibleFilters = remember(sort) {
        sort?.filters?.filter { it.values?.isNotEmpty() == true }.orEmpty()
    }
    val hasFilter = visibleFilters.isNotEmpty()
    // 简约：切分类时同步筛选栏；普通走底部框，不用同步。
    LaunchedEffect(selectedSortId, hasFilter) {
        if (!isSimple) return@LaunchedEffect
        if (!hasFilter) {
            filterBarVisible = false
        } else if (!filterClosedByUser) {
            filterBarVisible = true
        }
    }

    fun pickFilterValue(filter: MovieSort.SortFilter, entryKey: String) {
        val current = sort ?: return
        val next = HashMap(current.filterSelect)
        val key = filter.key.orEmpty()
        if (next[key] == entryKey) {
            next.remove(key)
        } else {
            next[key] = entryKey
        }
        partition?.let { vm.applyFilter(it, next) }
    }

    fun cycleColumnCount() {
        columnCount = when (columnCount) {
            null -> 1
            1 -> 2
            2 -> 3
            3 -> 4
            else -> null
        }
    }

    val navStart = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    // 2.01：侧边栏在右边时，内容右边也要让出来。
    val navEnd = contentPadding.calculateEndPadding(LocalLayoutDirection.current)

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPadding),
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            if (isSimple) {
                HomeSortTabRow(
                    sorts = sorts,
                    selectedId = selectedSortId,
                    onSelect = { selectedSortId = it },
                    showFilter = hasFilter,
                    filterOn = filterBarVisible,
                    onFilterToggle = {
                        if (filterBarVisible) {
                            filterBarVisible = false
                            filterClosedByUser = true
                        } else if (hasFilter) {
                            filterBarVisible = true
                            filterClosedByUser = false
                        }
                    },
                    columnCount = columnCount,
                    onColumnToggle = { cycleColumnCount() },
                    onShowCatsSheet = onShowCatsSheet,
                    startInset = navStart,
                    endInset = navEnd,
                )
            } else {
                HomePillTabRow(
                    sorts = sorts,
                    selectedId = selectedSortId,
                    onSelect = { selectedSortId = it },
                    columnCount = columnCount,
                    onColumnToggle = { cycleColumnCount() },
                    onShowCatsSheet = onShowCatsSheet,
                    startInset = navStart,
                    endInset = navEnd,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            if (isSimple && filterBarVisible && hasFilter) {
                sort?.let { currentSort ->
                    HomeFilterBar(
                        sort = currentSort,
                        filters = visibleFilters,
                        onPick = { filter, entryKey -> pickFilterValue(filter, entryKey) },
                        onExpand = { expandedFilter = it },
                        startInset = navStart,
                        endInset = navEnd,
                    )
                }
            }
            Crossfade(
                targetState = selectedSortId,
                animationSpec = tween(220),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                label = "homeGridTab",
            ) { tabId ->
            val tabPartition = partitions.firstOrNull { it.sort.id == tabId }
            val tabGridState = gridStates.getOrPut(tabId) { LazyGridState() }
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // 布局跟主题包走：列数优先级 = 用户点按 > 包里定死（非 0）> WindowSize 按屏宽算；
            // 横竖屏按实际可用区域判（maxWidth > maxHeight），分屏也成立。
            val layout = EffectsState.config
            val packColumns = if (maxWidth > maxHeight) layout.gridColumnsLandscape else layout.gridColumnsPortrait
            val gridColumns = columnCount ?: packColumns.takeIf { it > 0 } ?: WindowSize.gridColumns(
                availableWidthDp = (maxWidth - 32.dp - navStart - navEnd).value.toInt(),
                minColumns = 3,
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(gridColumns),
                state = tabGridState,
                modifier = Modifier
                    .fillMaxSize()
                    .pullToRefresh(
                        isRefreshing = false,
                        state = pullState,
                        onRefresh = { vm.reload() },
                    ),
                contentPadding = PaddingValues(
                    start = layout.gridContentPaddingDp.dp + navStart,
                    end = layout.gridContentPaddingDp.dp + navEnd,
                    top = layout.gridContentPaddingDp.dp,
                    bottom = 56.dp + contentPadding.calculateBottomPadding(),
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(layout.gridItemSpacingDp.dp),
            ) {
                when (tabPartition?.state) {
                    null -> if (sorts.isEmpty()) {
                        item(key = "no_sort", span = { GridItemSpan(maxLineSpan) }) {
                            if (sortLoadFailed) {
                                HomeGridHint(
                                    text = stringResource(R.string.common_load_failed_network),
                                    onRetry = { vm.retrySort() },
                                )
                            } else {
                                HomeGridHint(text = stringResource(R.string.common_empty_content))
                            }
                        }
                    } else {
                        items(HomeGridSkeletonCount) { HomeGridSkeleton(titleLine) }
                    }

                    HomeViewModel.PartitionState.Idle, HomeViewModel.PartitionState.Loading -> items(HomeGridSkeletonCount) {
                        HomeGridSkeleton(titleLine)
                    }

                    HomeViewModel.PartitionState.Empty -> item(
                        key = "empty_$tabId",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        HomeGridHint(text = stringResource(R.string.common_empty_content))
                    }

                    HomeViewModel.PartitionState.Error -> item(
                        key = "error_$tabId",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        HomeGridHint(
                            text = stringResource(R.string.common_load_failed_network),
                            onRetry = { vm.retryPartition(tabPartition) },
                        )
                    }

                    HomeViewModel.PartitionState.Ready -> {
                        val videos = tabPartition.videos
                        itemsIndexed(
                            videos,
                            key = { index, video -> "${index}_${video.id}_${video.name}" },
                        ) { index, video ->
                            // 3.10：标题字长按出小编辑框，id 与首页行同款算法（内容 id，
                            // 无 id 时用位置兜底）；海报图长按仍是海报菜单，不动。
                            val posterId = video.id?.takeIf { it.isNotEmpty() }?.let { posterElementId(it) }
                                ?: posterElementIdByPosition(index)
                            VodCard(
                                video = video,
                                onClick = { onCardClick(video) },
                                onLongClick = { onCardLongClick(video) },
                                style = VodCardStyle.Stacked,
                                posterElementId = posterId,
                                onPosterImage = if (index == 0) {
                                    { image -> publishVerticalAmbientSeed(video.pic, image, seedScope) }
                                } else {
                                    null
                                },
                            )
                        }
                        item(key = "more_$tabId", span = { GridItemSpan(maxLineSpan) }) {
                            LaunchedEffect(videos.size) {
                                if (tabPartition.hasMore) vm.loadMorePartition(tabPartition)
                            }
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(
                    if (tabPartition.hasMore) R.string.common_loading_more else R.string.common_no_more,
                ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (tabPartition?.state == HomeViewModel.PartitionState.Ready) {
                LaunchedEffect(tabGridState, tabId, tabPartition.videos.size) {
                    snapshotFlow { tabGridState.layoutInfo }
                        .first { info ->
                            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@first false
                            shouldPrefetchNextPage(last, info.totalItemsCount, gridColumns)
                        }
                    vm.loadMorePartition(tabPartition)
                }
            }
            }
            }
        }
        HomePullRefreshIndicator(
            state = pullState,
            isRefreshing = false,
            topPadding = topPadding + HomeGridTabRowHeight,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        // 普通：右下角漏斗悬浮按钮，点开底部筛选框（颜色跟随主题；贴着底栏上方 16dp）。
        if (!isSimple && hasFilter) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp + navEnd, bottom = 16.dp + contentPadding.calculateBottomPadding())
                    .size(HomeFilterFabSize)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable { filterSheetOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_filter),
                    contentDescription = stringResource(R.string.common_filter),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }

    // 普通：底部筛选框（盒装药丸行）；切分类不关，内容跟着换。
    if (!isSimple && filterSheetOpen) {
        sort?.let { currentSort ->
            HomeFilterSheet(
                sort = currentSort,
                filters = visibleFilters,
                onPick = { filter, entryKey -> pickFilterValue(filter, entryKey) },
                onDismiss = { filterSheetOpen = false },
            )
        }
    }
    // 简约：「展开」弹层：该组筛选的全部取值，点一个即应用并关闭。
    if (isSimple) {
        expandedFilter?.let { filter ->
            HomeFilterGroupSheet(
                filter = filter,
                selectedKey = sort?.filterSelect?.get(filter.key.orEmpty()),
                onPick = { entryKey ->
                    pickFilterValue(filter, entryKey)
                    expandedFilter = null
                },
                onDismiss = { expandedFilter = null },
            )
        }
    }
}

@Composable
private fun HomeGridSkeleton(titleLine: Dp) {
    Column {
        SkeletonBox(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(EffectsState.config.posterAspectRatio)
                .clip(RoundedCornerShape(16.dp)),
            shape = RoundedCornerShape(16.dp),
        )
        Spacer(modifier = Modifier.height(6.dp + titleLine))
    }
}

@Composable
private fun HomeGridHint(text: String, onRetry: (() -> Unit)? = null) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (onRetry != null) {
            TextButton(onClick = onRetry) {
                Text(text = stringResource(R.string.common_retry))
            }
        }
    }
}

/** 简约（昏黄影视）：文字分类标签 + 下划线指示；右边漏斗/九宫格/列数三个按钮。 */
@Composable
private fun HomeSortTabRow(
    sorts: List<MovieSort.SortData>,
    selectedId: String,
    onSelect: (String) -> Unit,
    showFilter: Boolean,
    filterOn: Boolean,
    onFilterToggle: () -> Unit,
    columnCount: Int?,
    onColumnToggle: () -> Unit,
    onShowCatsSheet: () -> Unit,
    startInset: Dp,
    endInset: Dp,
) {
    if (sorts.isEmpty()) {
        Spacer(modifier = Modifier.fillMaxWidth().height(HomeGridTabRowHeight))
        return
    }
    val selectedIndex = sorts.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(HomeGridTabRowHeight)
            .padding(start = startInset, end = endInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SecondaryScrollableTabRow(
            selectedTabIndex = selectedIndex,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.primary,
            edgePadding = 16.dp,
            divider = {},
            indicator = {
                Box(
                    modifier = Modifier
                        .tabIndicatorOffset(selectedIndex)
                        .fillMaxWidth()
                        .padding(horizontal = HomeTabIndicatorInset)
                        .height(HomeTabIndicatorHeight)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            },
        ) {
            sorts.forEach { item ->
                Tab(
                    selected = item.id == selectedId,
                    onClick = { onSelect(item.id.orEmpty()) },
                    text = {
                        Text(
                            text = item.name ?: "",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    selectedContentColor = MaterialTheme.colorScheme.primary,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (showFilter) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onFilterToggle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_filter),
                    contentDescription = stringResource(R.string.common_filter),
                    tint = if (filterOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onShowCatsSheet),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.GridView,
                contentDescription = stringResource(R.string.home_all_categories),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onColumnToggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = HomeColumnSwitchIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
    }
}

/** 普通（第二段视频）：药丸分类标签；右边九宫格（全部分类）+ 列数切换两个按钮。 */
@Composable
private fun HomePillTabRow(
    sorts: List<MovieSort.SortData>,
    selectedId: String,
    onSelect: (String) -> Unit,
    columnCount: Int?,
    onColumnToggle: () -> Unit,
    onShowCatsSheet: () -> Unit,
    startInset: Dp,
    endInset: Dp,
) {
    if (sorts.isEmpty()) {
        Spacer(modifier = Modifier.fillMaxWidth().height(HomeGridTabRowHeight))
        return
    }
    val listState = rememberLazyListState()
    LaunchedEffect(selectedId, sorts) {
        val index = sorts.indexOfFirst { it.id == selectedId }
        if (index >= 0) listState.scrollToItem(index)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(HomeGridTabRowHeight)
            .padding(start = startInset, end = endInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(sorts, key = { it.id.orEmpty() }) { item ->
                val selected = item.id == selectedId
                Text(
                    text = item.name ?: "",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.Transparent
                            }
                        )
                        .border(
                            width = 1.dp,
                            color = if (selected) {
                                Color.Transparent
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = RoundedCornerShape(20.dp),
                        )
                        .clickable { onSelect(item.id.orEmpty()) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onShowCatsSheet),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.GridView,
                contentDescription = stringResource(R.string.home_all_categories),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onColumnToggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = HomeColumnSwitchIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
    }
}

/**
 * 简约（昏黄影视）：内联筛选栏，列在分类标签下面。
 * 每组筛选占一行，横向滑；一行放不下才在末尾显示「展开」，点开是该组全部取值的弹层。
 * 最多显示 4 行，多了在栏内上下滚动，并提示「共 N 项 · 上滑查看更多筛选条件」。
 */
private val HomeFilterBarMaxRows = 4
private val HomeFilterBarMaxHeight = 160.dp

@Composable
private fun HomeFilterBar(
    sort: MovieSort.SortData,
    filters: List<MovieSort.SortFilter>,
    onPick: (MovieSort.SortFilter, String) -> Unit,
    onExpand: (MovieSort.SortFilter) -> Unit,
    // 2.01：筛选栏左右都让侧边栏（之前只在竖屏有边距，横屏侧边栏一来就压到它上面了）。
    startInset: Dp = 0.dp,
    endInset: Dp = 0.dp,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = startInset, end = endInset),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = HomeFilterBarMaxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            filters.forEach { filter ->
                HomeFilterRow(
                    filter = filter,
                    selectedKey = sort.filterSelect[filter.key.orEmpty()],
                    onPick = { entryKey -> onPick(filter, entryKey) },
                    onExpand = { onExpand(filter) },
                )
            }
        }
        if (filters.size > HomeFilterBarMaxRows) {
            Text(
                text = stringResource(R.string.home_filter_more_hint, filters.size),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                textAlign = TextAlign.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 16.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun HomeFilterRow(
    filter: MovieSort.SortFilter,
    selectedKey: String?,
    onPick: (String) -> Unit,
    onExpand: () -> Unit,
) {
    val entries = filter.values.orEmpty().entries.toList()
    if (entries.isEmpty()) return
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val neededWidth = entries.fold(0.dp) { acc, entry ->
        acc + with(density) { measurer.measure(entry.value, style).size.width.toDp() } +
            HomeFilterChipPadding * 2 + HomeFilterChipSpacing
    }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // 先把 maxWidth 取到局部变量再进 Row：Row 的 content 换了接收器，
        // 直接写 maxWidth 会报 implicit receiver 错。
        val maxW = maxWidth
        // 放得下就不显示「展开」；放不下才显示，点开是该组全部取值。
        val fits = neededWidth - HomeFilterChipSpacing + HomeFilterChipFitSlack <= maxW
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (maxW <= HomeFilterChipEqualWidthMaxWidth && fits) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(HomeFilterChipSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    entries.forEach { entry ->
                        HomeFilterChip(
                            text = entry.value,
                            selected = selectedKey == entry.key,
                            onClick = { onPick(entry.key) },
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(HomeFilterChipSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(entries, key = { it.key }) { entry ->
                        HomeFilterChip(
                            text = entry.value,
                            selected = selectedKey == entry.key,
                            onClick = { onPick(entry.key) },
                        )
                    }
                }
            }
            if (!fits) {
                Text(
                    text = stringResource(R.string.detail_expand),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(ContinuousCapsule)
                        .clickable(onClick = onExpand)
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                )
            }
        }
    }
}

/** 简约：「展开」弹层：该组筛选的全部取值，点一个即应用并关闭。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeFilterGroupSheet(
    filter: MovieSort.SortFilter,
    selectedKey: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val entries = filter.values.orEmpty().entries.toList()
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = filter.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.common_filter),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        // 2.00：筛选弹层的拖动条都去掉（主人定）。
        showDragHandle = false,
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(HomeFilterChipSpacing),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            entries.forEach { entry ->
                HomeFilterChip(
                    text = entry.value,
                    selected = selectedKey == entry.key,
                    onClick = { onPick(entry.key) },
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun HomeFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        modifier = modifier
            .clip(ContinuousCapsule)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceBright
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = HomeFilterChipPadding, vertical = 7.dp),
    )
}

/**
 * 普通（第二段视频）：底部筛选框。
 * 每组筛选占一行盒装药丸，横向滑；点一个即应用，框不关；
 * 切分类时框不关，内容跟着当前分类换。
 */
private val HomeFilterSheetMaxHeight = 520.dp
private val HomeFilterSheetRowHeight = 40.dp

@Composable
private fun HomeFilterSheet(
    sort: MovieSort.SortData,
    filters: List<MovieSort.SortFilter>,
    onPick: (MovieSort.SortFilter, String) -> Unit,
    onDismiss: () -> Unit,
) {
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        // 内容自己带纵向滚动（跟全部分类弹层一样），不用框自带的滚动，避免双层滚动。
        isScrollable = false,
        // 2.00：普通筛选弹层顶上那根拖动条去掉（主人定）。
        showDragHandle = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = HomeFilterSheetMaxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            filters.forEach { filter ->
                val entries = filter.values.orEmpty().entries.toList()
                if (entries.isEmpty()) return@forEach
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(HomeFilterSheetRowHeight),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(entries, key = { it.key }) { entry ->
                        HomeFilterBoxedPill(
                            text = entry.value,
                            selected = sort.filterSelect[filter.key.orEmpty()] == entry.key,
                            onClick = { onPick(filter, entry.key) },
                        )
                    }
                }
            }
        }
    }
}

/** 普通底部筛选框里的盒装药丸：圆角矩形描边，选中是实心。 */
@Composable
internal fun HomeFilterBoxedPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.Transparent
                }
            )
            .border(
                width = 1.dp,
                color = if (selected) {
                    Color.Transparent
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            // 2.00：横边距 12dp→14dp，跟轮播那排胶囊一样大（主人拿热播剧集框的尺寸定的）。
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/**
 * 氛围背景 seed for the portrait grid layout: the horizontal layout
 * publishes its hero seed from HeroSpotlight; the grid has no hero, so
 * the current list's first poster feeds the same ImagePalette pipeline.
 */
private fun publishVerticalAmbientSeed(pic: String?, image: coil3.Image, scope: CoroutineScope) {
    val cached = HomeBackdrop.seedOf(pic)
    if (cached != null) {
        com.github.tvbox.osc.ui.theme.AmbientState.seedArgb = cached
        return
    }
    scope.launch {
        val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
        HomeBackdrop.put(pic, seed)
        if (seed != null) {
            com.github.tvbox.osc.ui.theme.AmbientState.seedArgb = seed
        }
    }
}
