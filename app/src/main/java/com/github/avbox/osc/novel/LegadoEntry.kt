package com.github.avbox.osc.novel

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.util.Log
import android.widget.Toast
import androidx.compose.ui.graphics.toArgb
import com.github.tvbox.osc.ui.theme.AppThemeState
import com.github.tvbox.osc.ui.theme.toPureBlack
import com.github.tvbox.osc.util.DiagLog
import io.legado.app.constant.PreferKey
import io.legado.app.help.DefaultData
import io.legado.app.help.DiagHook
import io.legado.app.help.config.ThemeConfig
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefString

/**
 * r600：开源阅读（legado）入口。
 *
 * 小说模块不再使用壳子自造的简化阅读界面，而是直接启动 legado 的 MainActivity（书架）。
 * legado 的全部功能（书架、书源、订阅、朗读、本地导入、缓存等）都是同一份源码编进本 APK，
 * 因此这里是应用内跳转，不是拉起别的 App。
 *
 * r601：融合——主题色 / 启动图 / 返回键。
 * r602：UI 统一——把壳子整套 M3 色板灌进 legado 自己的配色偏好，
 *       让阅读模块的标题栏、页面背景、底栏、状态栏与壳子同色。
 * r602 修复：跳过 WelcomeActivity 当跳板，配合清单里的专属 taskAffinity，
 *       反复进入只保留一张阅读任务卡片（原先会堆叠）。
 */
object LegadoEntry {

    private const val TAG = "LegadoEntry"

    fun start(context: Context) {
        val appContext = context.applicationContext ?: context
        syncPrefs(appContext)
        syncTheme(appContext)
        // 1.88：把 legado 的诊断日志桥接到壳子的 DiagLog（read: 前缀，进
        // 设置 → 日志的 FloatLog，可导出）。legado 模块不能直接调 DiagLog，
        // 所以只在这里给 DiagHook.impl 赋值；导入（ImportBookViewModel /
        // LocalBook）里调 DiagHook.log，impl 为空时就是空操作。
        DiagHook.impl = { msg, e ->
            if (e != null) DiagLog.log("read: $msg", e) else DiagLog.log("read: $msg")
        }
        // 1.85：补一次 legado 的首次导入。DefaultData.upVersion() 本来由
        // io.legado.app.App.onCreate() 调，负责把 assets/defaultData 里
        // 的默认 RSS 订阅源（使用说明 / 源仓库 / 导入 / Meow云）写进数据库；
        // 但在壳子里 legado 只是个库，它的 App 永远不启动，这一调从没跑过，
        // 所以阅读 → 订阅里一直没有源仓库。在这里进阅读前补调一次，
        // 首次进阅读就把 4 个默认订阅源导进去（之后版本号对上就是空操作）。
        runCatching { DefaultData.upVersion() }
            .onFailure { Log.w(TAG, "upVersion failed: ${it.message}") }

        // r602 修复：直接进书架，不再走 WelcomeActivity。
        //
        // 原来走 WelcomeActivity 是为了兼容它的「启动图」和「启动时打开上次阅读」，
        // 但启动图我们已经用 welcomeShowTime = 0 关掉了，留着的唯一作用就是当跳板——
        // 而这个跳板会带来麻烦：WelcomeActivity 的 affinity 跟着包名走，
        // 加 NEW_TASK 时它会挤进壳子所在的任务，随后 MainActivity（singleTask）再分出去，
        // 于是每进一次就多一个任务，最近任务里堆一摞书架卡片。
        //
        // 现在直接起 MainActivity，配合清单里给它配的专属 taskAffinity，
        // singleTask 会复用已有任务，全程只有一张阅读卡片。
        val intent = Intent(appContext, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                Toast.makeText(context, "阅读模块启动失败：${it.message}", Toast.LENGTH_LONG).show()
            }
    }

    /**
     * 同步阅读模块的偏好：
     *
     * 1. themeMode —— legado 的 0=跟随系统 1=浅色 2=深色 3=墨水屏。
     *    每次都按壳子当前的明暗写，这样阅读模块的明暗永远和壳子一致。
     * 2. welcomeShowTime —— legado 的启动图（自带 logo 和公众号文案，停 500ms）。
     *    在壳子里点「小说」却先闪一张别人的启动图，是最容易让人觉得「进了另一个 App」的地方，
     *    所以默认改成立刻进书架；这一项只在用户没动过时才改，留给他自己调回去的余地。
     */
    private fun syncPrefs(context: Context) {
        runCatching {
            val prefs = context.defaultSharedPreferences
            // themeMode 每次进入都按壳子的明暗写死，不用「没设过才写」的保护：
            // AndroidX Preference 在第一次打开设置页时就会把 defaultValue="0"（跟随系统）
            // 写进 SharedPreferences，之后 contains() 永远为 true，保护等于形同虚设。
            // 而且壳子本来就是主题的唯一主人——用户在壳子里选「跟随系统」时，
            // 这里算出来的明暗也正好等于系统明暗，行为是自洽的。
            context.putPrefString(
                PreferKey.themeMode,
                if (AppThemeState.isDark(isSystemDark(context))) "2" else "1"
            )
            if (!prefs.contains(PreferKey.welcomeShowTime)) {
                context.putPrefInt(PreferKey.welcomeShowTime, 0)
            }
        }.onFailure {
            Log.w(TAG, "syncPrefs failed: ${it.message}")
        }
    }

    /**
     * 把壳子的 M3 色板搬给 legado。
     *
     * 关键点是**不要直接写 ThemeStore**：legado 在 App 启动
     * （`ThemeConfig.applyDayNightInit`）、用户进「主题设置」、切换日夜、恢复备份时
     * 都会调一次 `ThemeConfig.applyTheme()`，用 PreferKey.cPrimary / cNPrimary 这些偏好
     * 把 ThemeStore 重新覆盖一遍。直接写 ThemeStore 只能赢一次，之后就被顶回去。
     * 所以这里改写 legado 自己的配色偏好，再让它按自己的机制落到 ThemeStore 上，
     * 这样无论它什么时候重算，算出来的都是壳子的颜色。
     *
     * 取色规则：
     *   标题栏背景  浅色 → primary（tone40，饱和，做色块标题栏正好）
     *              深色 → primaryContainer（同色相低明度；M3 深色的 primary 是高明度淡色，
     *                     直接当背景会变成一条发亮的横条）
     *   强调色      始终用 primary（legado 拿它画开关、选中态、进度条）
     *   页面背景    surface；开了纯黑主题时按壳子的 toPureBlack() 走，两边底色完全一致
     *   底栏        surfaceContainer（比背景略深一档，和壳子底栏一致）
     */
    private fun syncTheme(context: Context) {
        runCatching {
            val config = AppThemeState.config
            val light = AppThemeState.resolveScheme(context, config, false)
            val dark = AppThemeState.resolveScheme(context, config, true)
                .let { if (config.pureBlack) it.toPureBlack() else it }

            // 日/夜两组都写：这样即使用户在阅读模块里自己切深浅，取到的也是壳子的同色系配色
            context.putPrefInt(PreferKey.cPrimary, light.primary.toArgb())
            context.putPrefInt(PreferKey.cAccent, light.primary.toArgb())
            context.putPrefInt(PreferKey.cBackground, light.surface.toArgb())
            context.putPrefInt(PreferKey.cBBackground, light.surfaceContainer.toArgb())

            context.putPrefInt(PreferKey.cNPrimary, dark.primaryContainer.toArgb())
            context.putPrefInt(PreferKey.cNAccent, dark.primary.toArgb())
            context.putPrefInt(PreferKey.cNBackground, dark.surface.toArgb())
            context.putPrefInt(PreferKey.cNBBackground, dark.surfaceContainer.toArgb())

            // 交给 legado 自己的主题机制落盘（它会校验明暗合法性并写入 ThemeStore）
            ThemeConfig.applyTheme(context)

            // 状态栏：legado 默认用 primaryColorDark（深色时就是标题栏那抹靛蓝），
            // 和壳子的 edge-to-edge 观感对不上。改成跟页面背景同色，状态栏就"消失"了。
            val current = if (AppThemeState.isDark(isSystemDark(context))) dark else light
            ThemeStore.editTheme(context)
                .statusBarColor(current.surface.toArgb())
                .apply()
        }.onFailure {
            // 主题同步失败不能挡住看书，记一笔日志继续走
            Log.w(TAG, "syncTheme failed: ${it.message}")
        }
    }

    private fun isSystemDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}
