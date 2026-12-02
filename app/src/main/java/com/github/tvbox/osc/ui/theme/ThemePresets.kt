package com.github.tvbox.osc.ui.theme

import com.github.tvbox.osc.util.HomeSettings
import com.materialkolor.PaletteStyle

/**
 * 一键主题预设：选中后把颜色 + 立体 + 胶囊 + 玻璃等参数一次性写死套用。
 */
data class ThemePreset(
    val id: String,
    val name: String,
    val subtitle: String,
    // —— 颜色 ——
    val mode: Int,                 // ThemeMode
    val seedArgb: Int,
    val style: PaletteStyle,
    val pureBlack: Boolean,
    // —— 立体 / 效果 ——
    val reliefProfile: Int,
    val elevation: Float,          // 0..200
    val curvature: Int,            // 0..200（2.14：100% 卷成球，200% 正圆）
    val lightBrightness: Int,      // 0..200
    val cornerScale: Float,
    val highTransparency: Int,     // 0..100
    val posterTransparency: Int,
    val ambientLevel: Int,
    val frostedLevel: Int,
    val wallpaperLevel: Int,
    val detailVeilLevel: Int,
    // —— 液态玻璃 ——
    val glassBlurDp: Float,
    val glassDistortionDp: Float,
    val glassTranslucency: Float,
    // —— 布局 ——
    val gridColumnsPortrait: Int,   // 0 = 跟 WindowSize
    val gridColumnsLandscape: Int,  // 0 = 跟 WindowSize
    val itemSpacingDp: Float,       // 海报行间距 dp
    val contentPaddingDp: Float,    // 页面横向边距 + 顶部边距 dp
    val posterAspectRatio: Float,   // 海报宽高比（宽 / 高），2:3 = 0.667
    // —— 首页布局 ——
    /** 首页布局（沉浸/普通/简约/轮播）；null = 包里没写，应用时不动用户当前布局。 */
    val homeLayout: HomeSettings.HomeLayout? = null,
    // —— 液态玻璃开关（2026-12-02 用户拍板：主题也管开关，取代 1.93“点主题也不替用户打开”）——
    /** 底部导航液态玻璃；null = 不动。 */
    val glassNavbarEnabled: Boolean? = null,
    /** 应用控件液态玻璃；null = 不动。 */
    val glassControlsEnabled: Boolean? = null,
    /** 边缘色散；null = 不动（老包行为：强制开）。 */
    val glassDispersion: Boolean? = null,
    // —— 开关（2026-12-02 用户拍板：主题也管开关，取代 3.09“开关位不动”）——
    /** 浮雕总开关；null = 不动。 */
    val reliefEnabled: Boolean? = null,
    /** 曲面总开关；null = 不动。 */
    val curvatureEnabled: Boolean? = null,
    /** 曲率方向（开=往外折）；null = 不动。 */
    val curvatureOutward: Boolean? = null,
    // —— 字体 / 动画 ——
    /** 控制面字体缩放（0.9 小 / 1.0 标准 / 1.15 大）；null = 不动。应用时同时写 EffectsState 字体档位。 */
    val fontScale: Float? = null,
    /** 动画速度（0 关 / 1 慢 / 2 标准 / 3 快）；null = 不动。 */
    val animSpeed: Int? = null,
    // —— 卡片组水光 ——
    /** 卡片组水光 0..400；null = 不动。 */
    val cardWaterGloss: Int? = null,
)

object ThemePresets {

    /**
     * 一键套用：颜色 + 立体 + 胶囊 + 玻璃全部写死。
     */
    fun apply(preset: ThemePreset, saveBefore: Boolean = true) {
        if (saveBefore) saveSnapshot()
        // 颜色
        AppThemeState.setSource(ThemeSource.CUSTOM)
        AppThemeState.setMode(preset.mode)
        AppThemeState.setSeed(preset.seedArgb)
        AppThemeState.setStyle(preset.style)
        AppThemeState.setPureBlack(preset.pureBlack)
        AppThemeState.setTextColor(0)

        // 立体 / 效果（2.10 跟主题：用户指出悬浮开关已是扁平的
        // 守门——开关关时渲染门控为 0，主题写什么值都不会显示，
        // 所以主题恢复写立体值是安全的；开关开时换主题即按
        // 新主题的立体值来，滑杆显示跟随。2.04 起全归 0 的
        // 36 套预设立体值已从 2.02 恢复原值。2.12：空间曲率同
        // 样跟主题（各主题曲率 = 立体值/2），曲率开关关时不显示。）
        // 3.09 更正：这 5 项写的是原主题那份（EffectsState + 旧 KV），是总开关
        // 关时的兜底来源，切主题/包时原值跟着变。
        EffectsState.setReliefProfile(preset.reliefProfile)
        EffectsState.setCardElevationDp(preset.elevation)
        EffectsState.setCurvature(preset.curvature)
        EffectsState.setLightBrightness(preset.lightBrightness)
        EffectsState.setCornerScale(preset.cornerScale)
        // 2026-12-02 用户拍板：主题包也管这 5 项。3.09 那条“不许写随心所欲那份”作废——
        // 总开关开着时渲染读 control_ 那份，只写原主题那份换包也看不见；所以这里同时写
        // control_ 那份。代价：切主题/包会覆盖用户在百变控件里手动调的这 5 项值。快照升到 v4，
        // 同时存这 5 项 control_ 值，还原时一并写回。
        // 2026-12-02 晚用户再拍板：主题也管开关（reliefEnabled/curvatureEnabled/curvatureOutward），
        // 3.09 那条“开关位不动”作废——包里写了开关就按包的来，没写不动。开关位不进快照 v4，
        // 切回默认主题时在 onSelectDefault 里复位到内置默认（关/关/往里折）。
        ControlThemeStore.setReliefProfile(preset.reliefProfile)
        ControlThemeStore.setReliefMagnitude(preset.elevation)
        ControlThemeStore.setCurvature(preset.curvature)
        ControlThemeStore.setLightBrightness(preset.lightBrightness)
        ControlThemeStore.setCornerScale(preset.cornerScale)
        // 开关：包里写了才动（EffectsState + control_ 双份都写，跟 5 项同款）。
        preset.reliefEnabled?.let {
            EffectsState.setReliefEnabled(it)
            ControlThemeStore.setReliefEnabled(it)
        }
        preset.curvatureEnabled?.let {
            EffectsState.setCurvatureEnabled(it)
            ControlThemeStore.setCurvatureEnabled(it)
        }
        preset.curvatureOutward?.let {
            EffectsState.setCurvatureOutward(it)
            ControlThemeStore.setCurvatureOutward(it)
        }
        // 2026-12-03：主题也要写组值。首页海报走 resolveElementEffects() 按组读卡片组值，
        // 列表页（PartitionListActivity）不传 posterElementId、读全局值；只写全局不写组，
        // 两处用的曲面/浮雕/光感/圆角就各是一套，同一主题下海报圆角对不上。
        // 组值只迁一次（loadGroups 的 migrateGroup*），包不写组就永远是旧迁移值。
        // 卡片组写全套 5 项 + 3 开关；胶囊组写浮雕/曲面/光感 + 3 开关，圆角倍率不写——
        // 胶囊组圆角由包的 capsuleCornerScale 在 applyPack 里写（setGroupCornerScale），
        // 这里再写会跟它打架。
        ControlThemeStore.setGroupReliefProfile(ControlGroup.CARD, preset.reliefProfile)
        ControlThemeStore.setGroupReliefMagnitude(ControlGroup.CARD, preset.elevation)
        ControlThemeStore.setGroupCurvature(ControlGroup.CARD, preset.curvature)
        ControlThemeStore.setGroupLightBrightness(ControlGroup.CARD, preset.lightBrightness)
        ControlThemeStore.setGroupCornerScale(ControlGroup.CARD, preset.cornerScale)
        ControlThemeStore.setGroupReliefProfile(ControlGroup.CAPSULE, preset.reliefProfile)
        ControlThemeStore.setGroupReliefMagnitude(ControlGroup.CAPSULE, preset.elevation)
        ControlThemeStore.setGroupCurvature(ControlGroup.CAPSULE, preset.curvature)
        ControlThemeStore.setGroupLightBrightness(ControlGroup.CAPSULE, preset.lightBrightness)
        // 开关：包里写了才动（跟全局同款条件）。
        preset.reliefEnabled?.let {
            ControlThemeStore.setGroupReliefEnabled(ControlGroup.CARD, it)
            ControlThemeStore.setGroupReliefEnabled(ControlGroup.CAPSULE, it)
        }
        preset.curvatureEnabled?.let {
            ControlThemeStore.setGroupCurvatureEnabled(ControlGroup.CARD, it)
            ControlThemeStore.setGroupCurvatureEnabled(ControlGroup.CAPSULE, it)
        }
        preset.curvatureOutward?.let {
            ControlThemeStore.setGroupCurvatureOutward(ControlGroup.CARD, it)
            ControlThemeStore.setGroupCurvatureOutward(ControlGroup.CAPSULE, it)
        }
        // 卡片组水光：包里写了才动。
        preset.cardWaterGloss?.let {
            ControlThemeStore.setGroupWaterGloss(ControlGroup.CARD, it)
        }
        EffectsState.setHighTransparencyLevel(preset.highTransparency)
        EffectsState.setPosterTransparencyLevel(preset.posterTransparency)
        EffectsState.setAmbientLevel(preset.ambientLevel)
        EffectsState.setFrostedLevel(preset.frostedLevel)
        EffectsState.setWallpaperLevel(preset.wallpaperLevel)
        EffectsState.setDetailVeilLevel(preset.detailVeilLevel)

        // 液态玻璃：数值类参数一直跟主题走。2026-12-02 用户拍板：开关也跟主题走，
        // 1.93 那条“点主题也不替用户打开”作废——包里写了开关就按包的来；没写不动
        // （老包行为不变：底部导航/应用控件不动，边缘色散强制开）。
        LiquidGlassState.setBlurDp(preset.glassBlurDp)
        LiquidGlassState.setDistortionDp(preset.glassDistortionDp)
        LiquidGlassState.setTranslucency(preset.glassTranslucency)
        preset.glassNavbarEnabled?.let { LiquidGlassState.setNavbarEnabled(it) }
        preset.glassControlsEnabled?.let { LiquidGlassState.setControlsEnabled(it) }
        LiquidGlassState.setDispersion(preset.glassDispersion ?: true)

        // 布局：写原主题那份（EffectsState）。百变控件不管布局这 5 项，
        // 换包即变，总开关开着也不挡（见 EffectsState.config 的注释）。
        EffectsState.setGridColumnsPortrait(preset.gridColumnsPortrait)
        EffectsState.setGridColumnsLandscape(preset.gridColumnsLandscape)
        EffectsState.setGridItemSpacingDp(preset.itemSpacingDp)
        EffectsState.setGridContentPaddingDp(preset.contentPaddingDp)
        EffectsState.setPosterAspectRatio(preset.posterAspectRatio)

        // 首页布局：包里写了才换（沉浸/普通/简约/轮播），没写不动用户当前布局。
        // HomeSettings.setLayout 写 KV + 推 StateFlow，首页立即重组，无需重启。
        preset.homeLayout?.let { HomeSettings.setLayout(it) }

        // 字体档位 + 动画速度：包里写了才动。字体档位是 EffectsState 的 fontStep（小/标准/大，
        // 决定全局字体缩放），控制面字体是 ControlThemeStore 的 fontScale（胶囊/卡片字号）；
        // 两个都写，整套字体跟着主题走。档位按 scale 就近换算：<=0.95 小，>=1.1 大，其余标准。
        preset.fontScale?.let { scale ->
            ControlThemeStore.setFontScale(scale)
            EffectsState.setFontStep(
                when {
                    scale <= 0.95f -> EffectsState.FONT_SMALL
                    scale >= 1.1f -> EffectsState.FONT_LARGE
                    else -> EffectsState.FONT_STANDARD
                },
            )
        }
        preset.animSpeed?.let { EffectsState.setAnimSpeed(it) }

        // 记住上次选中的预设 id（可选，便于 UI 高亮）
        com.github.tvbox.osc.util.KV.put("theme_preset_id", preset.id)
    }

    /** 当前选中的预设 id（点主题时写，手动拖杆时改成 custom）。 */
    fun currentId(): String = com.github.tvbox.osc.util.KV.get("theme_preset_id", "")

    // 1.93：七种风格预设（百变Emby）已拿掉。

    // 上一套快照（1.91）：点主题前把当前全量参数存成一串，格子末尾的
    // “返回上一套”可整套还原（含玻璃开关与文字色，滑杆还原补不回来的两处）。
    // 只在点主题时更新，手动拖杆不碰它；KV 持久化，重启后还在。
    private const val SNAPSHOT_KEY = "theme_snapshot_v1"

    // 2.12：快照升到 v2，末尾追加空间曲率；v1 快照（26 段）仍可还原，
    // 曲率不动（保持当前值）。
    // 布局字段加入后升到 v3，末尾追加 5 段布局值；v1/v2 旧快照仍可还原，
    // 布局不动（保持当前值）。
    // 2026-12-02 升到 v4，末尾追加 5 段 control_ 值（浮雕 profile / 浮雕滑杆 /
    // 曲面 / 光感 / 圆角）；v1/v2/v3 旧快照仍可还原，control_ 保持当前值。

    fun hasSnapshot(): Boolean =
        com.github.tvbox.osc.util.KV.contains(SNAPSHOT_KEY)

    fun saveSnapshot() {
        val theme = AppThemeState.config
        val fx = EffectsState.config
        val glass = LiquidGlassState.config
        val raw = listOf(
            "v4",
            theme.source.toString(),
            theme.mode.toString(),
            theme.seedArgb.toString(),
            theme.style.name,
            theme.pureBlack.toString(),
            theme.textColorArgb.toString(),
            fx.reliefProfile.toString(),
            fx.cardElevationDp.toString(),
            fx.lightBrightness.toString(),
            fx.cornerScale.toString(),
            fx.highTransparencyLevel.toString(),
            fx.posterTransparencyLevel.toString(),
            fx.ambientLevel.toString(),
            fx.frostedLevel.toString(),
            fx.wallpaperLevel.toString(),
            fx.detailVeilLevel.toString(),
            "0", // 3.17：水浮已删，槽位留空占位（格式仍 27 段）。
            "0",
            "0",
            glass.navbarEnabled.toString(),
            glass.controlsEnabled.toString(),
            glass.blurDp.toString(),
            glass.distortionDp.toString(),
            glass.translucency.toString(),
            glass.dispersion.toString(),
            fx.curvature.toString(),
            // v3：布局 5 段（列数竖屏 / 列数横屏 / 行间距 / 边距 / 海报比例）。
            fx.gridColumnsPortrait.toString(),
            fx.gridColumnsLandscape.toString(),
            fx.gridItemSpacingDp.toString(),
            fx.gridContentPaddingDp.toString(),
            fx.posterAspectRatio.toString(),
            // v4：control_ 5 项（浮雕 profile / 浮雕滑杆 / 曲面 / 光感 / 圆角），
            // 直接读 ControlThemeStore.config（不走 fx.config，避免总开关关时读到原主题那份）。
            ControlThemeStore.config.reliefProfile.toString(),
            ControlThemeStore.config.reliefMagnitude.toString(),
            ControlThemeStore.config.curvature.toString(),
            ControlThemeStore.config.lightBrightness.toString(),
            ControlThemeStore.config.cornerScale.toString(),
        ).joinToString("|")
        com.github.tvbox.osc.util.KV.put(SNAPSHOT_KEY, raw)
    }

    // 还原上一套：返回可供页面刷新滑杆的预设对象；无快照或损坏返回 null。
    // 还原本身不更新快照，可反复点回同一套。
    fun restoreSnapshot(): ThemePreset? {
        val raw: String = com.github.tvbox.osc.util.KV.get(SNAPSHOT_KEY, "")
        if (raw.isEmpty()) return null
        val p = raw.split("|")
        // v4 = 37 段（末尾 5 段 control_）；v3 = 32 段（末尾 5 段布局）；v2 = 27 段（末尾曲率）；v1 = 26 段（无曲率，曲率保持当前值）。
        if ((p.size != 26 && p.size != 27 && p.size != 32 && p.size != 37) || (p[0] != "v1" && p[0] != "v2" && p[0] != "v3" && p[0] != "v4")) return null
        val snapshotCurvature = if (p.size == 27 || p.size == 32 || p.size == 37) p[26].toInt() else EffectsState.config.curvature
        // v3/v4 才有布局段；旧快照布局保持当前值。
        val fx = EffectsState.config
        val snapshotColumnsPortrait = if (p.size == 32 || p.size == 37) p[27].toInt() else fx.gridColumnsPortrait
        val snapshotColumnsLandscape = if (p.size == 32 || p.size == 37) p[28].toInt() else fx.gridColumnsLandscape
        val snapshotItemSpacing = if (p.size == 32 || p.size == 37) p[29].toFloat() else fx.gridItemSpacingDp
        val snapshotContentPadding = if (p.size == 32 || p.size == 37) p[30].toFloat() else fx.gridContentPaddingDp
        val snapshotAspectRatio = if (p.size == 32 || p.size == 37) p[31].toFloat() else fx.posterAspectRatio
        // v4 才有 control_ 5 项段；旧快照 control_ 保持当前值。
        val ct = ControlThemeStore.config
        val snapshotControlReliefProfile = if (p.size == 37) p[32].toInt() else ct.reliefProfile
        val snapshotControlReliefMagnitude = if (p.size == 37) p[33].toFloat() else ct.reliefMagnitude
        val snapshotControlCurvature = if (p.size == 37) p[34].toInt() else ct.curvature
        val snapshotControlLightBrightness = if (p.size == 37) p[35].toInt() else ct.lightBrightness
        val snapshotControlCornerScale = if (p.size == 37) p[36].toFloat() else ct.cornerScale
        return try {
            AppThemeState.setSource(p[1].toInt())
            AppThemeState.setMode(p[2].toInt())
            AppThemeState.setSeed(p[3].toInt())
            AppThemeState.setStyle(PaletteStyle.valueOf(p[4]))
            AppThemeState.setPureBlack(p[5].toBoolean())
            AppThemeState.setTextColor(p[6].toInt())
            // 2026-12-02：3.09 那条“不写随心所欲那份”作废——主题包也写 control_ 那份后，
            // v4 快照还原时一并写回 control_；旧快照没有 control_ 段，保持当前值。
            EffectsState.setReliefProfile(p[7].toInt())
            EffectsState.setCardElevationDp(p[8].toFloat())
            if (p.size == 27 || p.size == 32 || p.size == 37) EffectsState.setCurvature(snapshotCurvature)
            EffectsState.setLightBrightness(p[9].toInt())
            EffectsState.setCornerScale(p[10].toFloat())
            EffectsState.setHighTransparencyLevel(p[11].toInt())
            EffectsState.setPosterTransparencyLevel(p[12].toInt())
            EffectsState.setAmbientLevel(p[13].toInt())
            EffectsState.setFrostedLevel(p[14].toInt())
            EffectsState.setWallpaperLevel(p[15].toInt())
            EffectsState.setDetailVeilLevel(p[16].toInt())
            if (p.size == 37) {
                ControlThemeStore.setReliefProfile(snapshotControlReliefProfile)
                ControlThemeStore.setReliefMagnitude(snapshotControlReliefMagnitude)
                ControlThemeStore.setCurvature(snapshotControlCurvature)
                ControlThemeStore.setLightBrightness(snapshotControlLightBrightness)
                ControlThemeStore.setCornerScale(snapshotControlCornerScale)
            }
            if (p.size == 32 || p.size == 37) {
                EffectsState.setGridColumnsPortrait(snapshotColumnsPortrait)
                EffectsState.setGridColumnsLandscape(snapshotColumnsLandscape)
                EffectsState.setGridItemSpacingDp(snapshotItemSpacing)
                EffectsState.setGridContentPaddingDp(snapshotContentPadding)
                EffectsState.setPosterAspectRatio(snapshotAspectRatio)
            }
            LiquidGlassState.setNavbarEnabled(p[20].toBoolean())
            LiquidGlassState.setControlsEnabled(p[21].toBoolean())
            LiquidGlassState.setBlurDp(p[22].toFloat())
            LiquidGlassState.setDistortionDp(p[23].toFloat())
            LiquidGlassState.setTranslucency(p[24].toFloat())
            LiquidGlassState.setDispersion(p[25].toBoolean())
            ThemePreset(
                id = "snapshot",
                name = "上一套",
                subtitle = "",
                mode = p[2].toInt(),
                seedArgb = p[3].toInt(),
                style = PaletteStyle.valueOf(p[4]),
                pureBlack = p[5].toBoolean(),
                reliefProfile = p[7].toInt(),
                elevation = p[8].toFloat(),
                curvature = snapshotCurvature,
                lightBrightness = p[9].toInt(),
                cornerScale = p[10].toFloat(),
                highTransparency = p[11].toInt(),
                posterTransparency = p[12].toInt(),
                ambientLevel = p[13].toInt(),
                frostedLevel = p[14].toInt(),
                wallpaperLevel = p[15].toInt(),
                detailVeilLevel = p[16].toInt(),
                glassBlurDp = p[22].toFloat(),
                glassDistortionDp = p[23].toFloat(),
                glassTranslucency = p[24].toFloat(),
                gridColumnsPortrait = snapshotColumnsPortrait,
                gridColumnsLandscape = snapshotColumnsLandscape,
                itemSpacingDp = snapshotItemSpacing,
                contentPaddingDp = snapshotContentPadding,
                posterAspectRatio = snapshotAspectRatio,
            )
        } catch (e: Exception) {
            null
        }
    }

    const val CUSTOM_ID = "custom"


    fun markCustom() {
        com.github.tvbox.osc.util.KV.put("theme_preset_id", CUSTOM_ID)
    }

    /** 下拉档位：显示名 to 实际数值 */
    val ELEVATION_LEVELS: List<Pair<String, Float>> = listOf(
        "关闭" to 0f,
        "轻微" to 40f,
        "适中" to 90f,
        "明显" to 130f,
        "强烈" to 170f,
        "极致" to 200f,
    )

    val LIGHT_LEVELS: List<Pair<String, Float>> = listOf(
        "偏暗" to 80f,
        "标准" to 120f,
        "明亮" to 140f,
        "高亮" to 170f,
        "刺眼" to 200f,
    )

    val CAPSULE_LEVELS: List<Pair<String, Float>> = listOf(
        "关闭" to 0f,
        "淡" to 30f,
        "标准" to 60f,
        "明显" to 80f,
        "饱和" to 100f,
    )

    val TRANSPARENCY_LEVELS: List<Pair<String, Float>> = listOf(
        "不透明" to 0f,
        "微透" to 20f,
        "半透" to 50f,
        "很透" to 75f,
        "全透" to 100f,
    )
}
