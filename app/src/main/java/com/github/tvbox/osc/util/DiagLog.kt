package com.github.tvbox.osc.util

/**
 * 诊断日志：各模块关键点（加载、成功、失败原因）统一走这里。
 *
 * 为什么不用 LOG：release 下 R8 的 -assumenosideeffects 会把
 * LOG.* 和 android.util.Log.* 的调用整个删掉，日志进不了包。
 * DiagLog 走 FloatLog.appendDiag（不判断浮动日志开关，永远记），
 * 进悬浮日志面板（设置里点日志行查看/导出）和 avbox_floatlog.txt，
 * 手机上不用开浮动日志也能看。
 */
object DiagLog {
    @JvmStatic
    fun log(msg: String) {
        try {
            FloatLog.appendDiag("diag", null, msg)
        } catch (_: Throwable) {
        }
    }

    @JvmStatic
    fun log(msg: String, e: Throwable) {
        try {
            FloatLog.appendDiag("diag", null, msg + " | " + (e.message ?: e.toString()))
        } catch (_: Throwable) {
        }
    }
}
