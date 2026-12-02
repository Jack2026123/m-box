package io.legado.app.help

/**
 * 诊断日志桥：legado 库模块不能直接引用壳子的 DiagLog（依赖方向是
 * app -> legado:app，反向引用编不过），所以这里只留一个可注入的回调；
 * 壳子在 LegadoEntry.start() 里把它接到 DiagLog 上（read: 前缀，进
 * 设置 → 日志的 FloatLog，可导出）。
 * 调用方直接调 DiagHook.log(msg) / log(msg, e)，impl 为空时就是空操作。
 */
object DiagHook {
    var impl: ((String, Throwable?) -> Unit)? = null

    @JvmStatic
    fun log(msg: String) {
        try {
            impl?.invoke(msg, null)
        } catch (_: Throwable) {
        }
    }

    @JvmStatic
    fun log(msg: String, e: Throwable) {
        try {
            impl?.invoke(msg, e)
        } catch (_: Throwable) {
        }
    }
}
