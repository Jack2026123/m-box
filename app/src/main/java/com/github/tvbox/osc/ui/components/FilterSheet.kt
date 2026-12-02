package com.github.tvbox.osc.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.tvbox.osc.bean.MovieSort
import com.github.tvbox.osc.ui.page.HomeFilterBoxedPill

/**
 * 2.00：分类页筛选弹层改成普通那样——没标题、不可拉伸（固定最高 520dp，
 * 内容自己滚动）、每组一行横滑盒装药丸（跟普通底部筛选框同款，
 * 药丸横边距 14dp，跟轮播那排胶囊一样大）；点药丸立即应用，
 * 点已选中的取消该组。原来 M3 FilterChip + FlowRow 那套
 *（含控件主题长按编辑）随之拿掉。
 */
@Composable
fun FilterSheet(
    sort: MovieSort.SortData,
    onDismiss: () -> Unit,
    onApply: (Map<String, String>) -> Unit,
) {
    var selection by remember(sort.id) { mutableStateOf(sort.filterSelect.toMap()) }
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        // 内容自己带纵向滚动（跟普通筛选框一样），不用框自带的滚动，避免双层滚动。
        isScrollable = false,
        // 2.00：筛选弹层顶上那根拖动条去掉（主人定）。
        showDragHandle = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            sort.filters.forEach { filter ->
                val entries = filter.values.orEmpty().entries.toList()
                if (entries.isEmpty()) return@forEach
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(entries, key = { it.key }) { entry ->
                        HomeFilterBoxedPill(
                            text = entry.value,
                            selected = selection[filter.key.orEmpty()] == entry.key,
                            onClick = {
                                val next = if (selection[filter.key.orEmpty()] == entry.key) {
                                    selection - filter.key.orEmpty()
                                } else {
                                    selection + (filter.key.orEmpty() to entry.key)
                                }
                                selection = next
                                onApply(next)
                            },
                        )
                    }
                }
            }
        }
    }
}
