package com.github.tvbox.osc.web

import com.github.tvbox.osc.bean.VodInfo
import com.github.tvbox.osc.data.AppGraph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 1.37 WebHome 移植：观看历史同步读。
 * Room 的 HistoryRepository 全是 suspend；fm 桥接的 app.history 在后台线程调，用 runBlocking 包一层同步读。
 * 续播直通（History.find 同步取单条 + 断点）B 方案砍掉，这里只给列表。
 */
fun historyListBlocking(): List<VodInfo>? {
    return try {
        runBlocking { AppGraph.historyRepository.observeVodRecords(FmCompat.cid()).first() }
    } catch (_: Throwable) {
        null
    }
}
