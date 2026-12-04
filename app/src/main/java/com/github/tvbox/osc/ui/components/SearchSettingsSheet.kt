package com.github.tvbox.osc.ui.components

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.tvbox.osc.R
import com.github.tvbox.osc.api.ApiConfig
import com.github.tvbox.osc.bean.SourceBean
import com.github.tvbox.osc.net.SearchSettings
import com.github.tvbox.osc.ui.activity.SearchActivity
import com.github.tvbox.osc.util.HomeSettings

private val SourceCardShapeLeft = RoundedCornerShape(
    topStart = 28.dp,
    bottomStart = 28.dp,
    topEnd = 4.dp,
    bottomEnd = 4.dp,
)

private val SourceCardShapeRight = RoundedCornerShape(
    topStart = 4.dp,
    bottomStart = 4.dp,
    topEnd = 28.dp,
    bottomEnd = 28.dp,
)

@Composable
fun SearchSettingsSheet(onDismiss: () -> Unit, onSelectionChanged: () -> Unit) {
    val sources = remember { ApiConfig.get().getSourceBeanList().filter(SourceBean::isSearchable) }
    val allKeys = remember(sources) { sources.map { it.key.orEmpty() }.toSet() }
    val homeLayout by HomeSettings.layoutFlow.collectAsStateWithLifecycle()
    var exactMatch by remember { mutableStateOf(SearchSettings.isExactMatchEnabled()) }
    var quickOnly by remember { mutableStateOf(SearchSettings.isQuickOnlyEnabled()) }
    var keywordT2s by remember { mutableStateOf(SearchSettings.isKeywordT2sEnabled()) }
    var query by remember { mutableStateOf("") }
    val visibleSources = remember(query, sources) {
        val keyword = query.trim()
        if (keyword.isEmpty()) {
            sources
        } else {
            sources.filter { bean ->
                bean.name.orEmpty().contains(keyword, ignoreCase = true) ||
                    bean.key.orEmpty().contains(keyword, ignoreCase = true) ||
                    bean.api.orEmpty().contains(keyword, ignoreCase = true)
            }
        }
    }
    var selected by remember {
        val selection = SearchSettings.currentSelection()
        mutableStateOf(
            when {
                selection == null -> allKeys
                selection.isEmpty() -> emptySet()
                else -> selection.filter { it in allKeys }.toSet().ifEmpty { allKeys }
            },
        )
    }

    fun applySelection(next: Set<String>) {
        selected = next
        SearchSettings.putSourcesForSearch(next)
        onSelectionChanged()
    }

    val sheetContext = LocalContext.current

    fun jumpToSearchPage() {
        onDismiss()
        sheetContext.startActivity(Intent(sheetContext, SearchActivity::class.java))
    }

    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.search_settings),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        headerContent = {
            Text(
                text = stringResource(R.string.search_home_poster),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
            // 1.92：六种布局，一行六个胶囊（只做轮播，分区、榜单已拿掉；影廊是海报墙布局，折叠是折叠海报墙布局）。
            // 一排六个胶囊，每个要显示完整两个字（沉浸/普通/简约/轮播/影廊/折叠）：
            // 字号 12sp、左右内边距 6dp、间距 6dp，不然默认 14sp + 14dp 内边距
            // 会把第二个字挤掉、只剩一个字。
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
            ) {
                SearchToggleCapsule(
                    text = stringResource(R.string.search_layout_horizontal),
                    checked = homeLayout == HomeSettings.HomeLayout.Horizontal,
                    onToggle = { HomeSettings.setLayout(HomeSettings.HomeLayout.Horizontal) },
                    modifier = Modifier.weight(1f),
                    fontSize = 12.sp,
                    horizontalPadding = 6.dp,
                )
                SearchToggleCapsule(
                    text = stringResource(R.string.search_layout_vertical),
                    checked = homeLayout == HomeSettings.HomeLayout.Vertical,
                    onToggle = { HomeSettings.setLayout(HomeSettings.HomeLayout.Vertical) },
                    modifier = Modifier.weight(1f),
                    fontSize = 12.sp,
                    horizontalPadding = 6.dp,
                )
                SearchToggleCapsule(
                    text = stringResource(R.string.search_layout_simple),
                    checked = homeLayout == HomeSettings.HomeLayout.Simple,
                    onToggle = { HomeSettings.setLayout(HomeSettings.HomeLayout.Simple) },
                    modifier = Modifier.weight(1f),
                    fontSize = 12.sp,
                    horizontalPadding = 6.dp,
                )
                SearchToggleCapsule(
                    text = stringResource(R.string.search_layout_carousel),
                    checked = homeLayout == HomeSettings.HomeLayout.Carousel,
                    onToggle = { HomeSettings.setLayout(HomeSettings.HomeLayout.Carousel) },
                    modifier = Modifier.weight(1f),
                    fontSize = 12.sp,
                    horizontalPadding = 6.dp,
                )
                SearchToggleCapsule(
                    text = stringResource(R.string.search_layout_gallery),
                    checked = homeLayout == HomeSettings.HomeLayout.Gallery,
                    onToggle = { HomeSettings.setLayout(HomeSettings.HomeLayout.Gallery) },
                    modifier = Modifier.weight(1f),
                    fontSize = 12.sp,
                    horizontalPadding = 6.dp,
                )
                SearchToggleCapsule(
                    text = stringResource(R.string.search_layout_fold),
                    checked = homeLayout == HomeSettings.HomeLayout.Fold,
                    onToggle = { HomeSettings.setLayout(HomeSettings.HomeLayout.Fold) },
                    modifier = Modifier.weight(1f),
                    fontSize = 12.sp,
                    horizontalPadding = 6.dp,
                )
            }
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            SettingsGroup(title = null) {
                SettingsCard(
                    position = SettingsCardPosition.SINGLE,
                    // 1.93：卡片底色跟弹层底色一样（surfaceContainer），不然卡片白底
                    // 会从胶囊缝里透出来，两个白胶囊看着像连成了一长条。
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    // 1.92：精搜/快搜/繁简三开关改成一排三个胶囊，各自点按开关（选中=开）。
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SearchToggleCapsule(
                            text = "精准搜",
                            checked = exactMatch,
                            onToggle = {
                                exactMatch = !exactMatch
                                SearchSettings.setExactMatchEnabled(exactMatch)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        SearchToggleCapsule(
                            text = "快速搜",
                            checked = quickOnly,
                            onToggle = {
                                quickOnly = !quickOnly
                                SearchSettings.setQuickOnlyEnabled(quickOnly)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        SearchToggleCapsule(
                            text = "繁简搜",
                            checked = keywordT2s,
                            onToggle = {
                                keywordT2s = !keywordT2s
                                SearchSettings.setKeywordT2sEnabled(keywordT2s)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.search_sites),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (selected.isEmpty()) {
                            stringResource(R.string.search_sites_none_hint)
                        } else {
                            stringResource(R.string.search_sites_selected_hint, selected.size, allKeys.size)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = {
                    applySelection(allKeys)
                }) { Text(stringResource(R.string.common_select_all)) }
                TextButton(onClick = {
                    applySelection(allKeys - selected)
                }) { Text(stringResource(R.string.common_invert_selection)) }
                TextButton(onClick = {
                    val homeKey = ApiConfig.get().getHomeSourceBean().key.orEmpty()
                    applySelection(if (homeKey in allKeys) setOf(homeKey) else emptySet())
                    jumpToSearchPage()
                }) { Text(stringResource(R.string.search_current_source)) }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { jumpToSearchPage() }),
                placeholder = {
                    Text(
                        text = stringResource(R.string.search_sites_filter_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                textStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            if (sources.isEmpty()) {
                Text(
                    text = stringResource(R.string.search_sites_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else if (visibleSources.isEmpty()) {
                Text(
                    text = stringResource(R.string.search_sites_no_match),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    visibleSources.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            val left = pair[0]
                            val leftKey = left.key.orEmpty()
                            SourceCard(
                                name = left.name?.takeIf { it.isNotEmpty() } ?: leftKey,
                                selected = leftKey in selected,
                                dotOnLeft = true,
                                shape = SourceCardShapeLeft,
                                onClick = {
                                    applySelection(setOf(leftKey))
                                    jumpToSearchPage()
                                },
                                modifier = Modifier.weight(1f),
                            )
                            val right = pair.getOrNull(1)
                            if (right != null) {
                                val rightKey = right.key.orEmpty()
                                SourceCard(
                                    name = right.name?.takeIf { it.isNotEmpty() } ?: rightKey,
                                    selected = rightKey in selected,
                                    dotOnLeft = false,
                                    shape = SourceCardShapeRight,
                                    onClick = {
                                        applySelection(setOf(rightKey))
                                        jumpToSearchPage()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceCard(
    name: String,
    selected: Boolean,
    dotOnLeft: Boolean,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceBright,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp),
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(if (dotOnLeft) Alignment.CenterStart else Alignment.CenterEnd)
                        .padding(horizontal = 12.dp)
                        .size(14.dp)
                        .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                    )
                }
            }
        }
    }
}

/** 1.92：搜索开关胶囊（精准搜/快速搜/繁简搜）——各自点按开关，选中=开（主色底），未选=关（描边）。
 * fontSize/horizontalPadding：布局行六个胶囊一排时传小一点（12sp/6dp），
 * 不然两个字的名字放不下、会被截成一个字；不传时保持默认（titleSmall/14dp）。 */
@Composable
private fun SearchToggleCapsule(
    text: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TextUnit.Unspecified,
    horizontalPadding: Dp = 14.dp,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (checked) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surface,
            )
            .border(
                width = 1.dp,
                color = if (checked) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(20.dp),
            )
            .clickable { onToggle() }
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = if (fontSize == TextUnit.Unspecified) MaterialTheme.typography.titleSmall
            else MaterialTheme.typography.titleSmall.copy(fontSize = fontSize),
            color = if (checked) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}
