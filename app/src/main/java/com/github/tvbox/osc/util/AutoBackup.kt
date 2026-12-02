package com.github.tvbox.osc.util

import kotlinx.coroutines.runBlocking

/**
 * 自动备份：每天一次。App 启动时检查上次备份时间，超过 24 小时（或从未备过）
 * 就在后台自动备一份，内容与手动备份一致（接口、记录、收藏、设置、网页源）。
 * 旧备份由 DataBackup.cleanOld() 自动清理，最多留 7 份。
 * 不用 WorkManager（本地离线仓库里没有它），只在启动时判一次。
 */
object AutoBackup {
    private const val KEY_ENABLED = "AUTO_BACKUP_ENABLED"
    private const val INTERVAL_MS = 24L * 60 * 60 * 1000

    fun isEnabled(): Boolean = KV.get(KEY_ENABLED, true)

    fun setEnabled(enabled: Boolean) {
        KV.put(KEY_ENABLED, enabled)
    }

    fun maybeBackup() {
        if (!isEnabled()) {
            DiagLog.log("backup: auto backup skipped, disabled")
            return
        }
        val last = try {
            DataBackup.listBackups().firstOrNull()?.lastModified() ?: 0L
        } catch (e: Throwable) {
            0L
        }
        if (System.currentTimeMillis() - last < INTERVAL_MS) {
            DiagLog.log("backup: auto backup skipped, too soon")
            return
        }
        try {
            runBlocking { DataBackup.create() }
            LOG.i("AutoBackup: auto backup ok")
        } catch (e: Throwable) {
            LOG.e("AutoBackup", "auto backup failed", e)
        }
    }
}
