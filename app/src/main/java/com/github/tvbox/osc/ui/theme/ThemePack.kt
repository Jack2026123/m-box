package com.github.tvbox.osc.ui.theme

import android.content.Context
import android.graphics.Color as AndroidColor
import com.github.tvbox.osc.api.LocalSource
import com.github.tvbox.osc.util.HomeSettings
import com.github.tvbox.osc.util.KV
import com.materialkolor.PaletteStyle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

// 2.99 主题包一键导入（接 2026-11-13 晚被叫停的 2.98 原计划，设计已定）：
// 包 = 文件夹或 zip，里面 theme.json（全套 ThemePreset 参数）+ wallpaper.jpg。
// 导入后包存在 filesDir/theme_packs/<id>/（theme.json + wallpaper.jpg）+ KV 记 id 列表；
// 包是额外选项；App 内仍保留默认主题。

data class ThemePack(
    val id: String,
    val name: String,
    val subtitle: String,
    val preset: ThemePreset,
    val wallpaperFile: File?,
    /** 3.20 胶囊风格："water" = 水滴 / "light" = 轻透；null = 包里没写，应用时不动原值。 */
    val capsuleStyle: String? = null,
    /** 3.20 胶囊组底色 ARGB；null = 包里没写，应用时不动原值。 */
    val capsuleBaseColorArgb: Int? = null,
    /** 胶囊组字色 ARGB；null = 包里没写，应用时不动原值（默认白字）。 */
    val capsuleFontColorArgb: Int? = null,
    /**
     * 胶囊描边颜色 ARGB；null = 包里没写，应用时不动原值（走默认 res 描边 #9B9FD0 24%）。
     * 胶囊底只画 0.15 透明度，底色几乎看不出差别，描边才是胶囊层与背景的分界线；
     * 包里写了描边色就用它（0.8 透明度画出），每套包的胶囊边缘颜色跟着主题走，层级才分明。
     */
    val capsuleBorderColorArgb: Int? = null,
    /** 胶囊配饰（全局单键）：0=不画 / 1=雪花 / 3=枫叶 / 7=烟花 / 8=气球；null = 不动。只水滴风格画得出。1.14 起星星/云朵/闪电/金鱼/可爱熊已删。 */
    val capsuleDecoration: Int? = null,
    /** 胶囊组水光 0..400；null = 不动。跟 capsuleStyle 配套：water 150-400、light 50-100、raised 100-150、flat 0-50。 */
    val capsuleWaterGloss: Int? = null,
    /** 胶囊组圆角倍率；null = 不动。 */
    val capsuleCornerScale: Float? = null,
    /** 胶囊组选中颜色 ARGB；null = 不动（0 = 跟主题）。 */
    val capsuleSelectedColorArgb: Int? = null,
    /** 胶囊组自定义强调色 ARGB；null = 不动（0 = 未设置）。 */
    val capsuleCustomColorArgb: Int? = null,
    /** 胶囊装饰动态开关；null = 不动。没配饰时开关不起作用。 */
    val capsuleDecorationAnimated: Boolean? = null,
)

object ThemePackStore {
    const val KEY_LIST = "theme_pack_list"
    const val KEY_FOLDER = "theme_pack_folder"
    const val KEY_ENABLED = "theme_pack_enabled"
    const val KEY_CURRENT = "theme_pack_current_id"

    fun isEnabled(): Boolean = KV.get(KEY_ENABLED, true)
    fun setEnabled(enabled: Boolean) {
        KV.put(KEY_ENABLED, enabled)
    }

    fun lastFolder(): String = KV.get(KEY_FOLDER, "")

    fun currentId(): String = KV.get(KEY_CURRENT, "")
    fun clearCurrent() {
        KV.delete(KEY_CURRENT)
    }

    fun packsDir(context: Context): File = File(context.filesDir, "theme_packs")

    private fun packDir(context: Context, id: String): File = File(packsDir(context), id)

    /** 已导入的包（按 KV 列表顺序；theme.json 缺失或损坏的包跳过）。 */
    fun list(context: Context): List<ThemePack> {
        installBuiltins(context)
        val ids = readIdList()
        val out = ArrayList<ThemePack>()
        for (id in ids) {
            val dir = packDir(context, id)
            val themeJson = File(dir, "theme.json")
            if (!themeJson.isFile) continue
            val preset = parseThemeJsonFile(themeJson) ?: continue
            val (capsuleStyle, capsuleBaseColor, capsuleFontColor, capsuleBorderColor, capsuleDecoration, capsuleWaterGloss, capsuleCornerScale, capsuleSelectedColor, capsuleCustomColor, capsuleDecorationAnimated) = parseCapsuleOptionsFile(themeJson)
            val wallpaper = File(dir, "wallpaper.jpg").takeIf { it.isFile }
            out.add(ThemePack(preset.id, preset.name, preset.subtitle, preset, wallpaper, capsuleStyle, capsuleBaseColor, capsuleFontColor, capsuleBorderColor, capsuleDecoration, capsuleWaterGloss, capsuleCornerScale, capsuleSelectedColor, capsuleCustomColor, capsuleDecorationAnimated))
        }
        return out
    }

    private const val KEY_BUILTINS_INSTALLED = "theme_pack_builtins_v1"

    /**
     * 1.92：应用自带 10 套主题包（assets/theme_packs/，主人发来的那 10 套，原样打进应用）。
     * 首次进主题包列表时装一次：已导入过的 id 跳过（不覆盖主人已有的包），删了的包不再重装。
     */
    fun installBuiltins(context: Context) {
        if (KV.get(KEY_BUILTINS_INSTALLED, false)) return
        KV.put(KEY_BUILTINS_INSTALLED, true)
        val names = try {
            context.assets.list("theme_packs").orEmpty()
        } catch (e: Exception) {
            return
        }
        for (name in names) {
            try {
                val jsonText = context.assets.open("theme_packs/$name/theme.json")
                    .bufferedReader().use { it.readText() }
                val preset = parseThemeJson(JSONObject(jsonText)) ?: continue
                if (readIdList().contains(preset.id)) continue
                val dir = packDir(context, preset.id)
                dir.mkdirs()
                java.io.File(dir, "theme.json").writeText(jsonText)
                try {
                    context.assets.open("theme_packs/$name/wallpaper.jpg").use { input ->
                        java.io.File(dir, "wallpaper.jpg").outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                } catch (e: Exception) {
                    // 没壁纸的包也能用
                }
                addId(preset.id)
            } catch (e: Exception) {
                // 坏包跳过
            }
        }
    }

    private fun readIdList(): List<String> {
        val raw = KV.get(KEY_LIST, "")
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun writeIdList(ids: List<String>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        KV.put(KEY_LIST, arr.toString())
    }

    private fun addId(id: String) {
        val ids = readIdList().toMutableList()
        if (!ids.contains(id)) {
            ids.add(id)
            writeIdList(ids)
        }
    }

    fun removePack(context: Context, id: String) {
        val dir = packDir(context, id)
        try {
            dir.deleteRecursively()
        } catch (e: Exception) {
        }
        writeIdList(readIdList().filter { it != id })
        if (currentId() == id) clearCurrent()
    }

    /** 解析 theme.json（文件）成 ThemePreset；seedArgb 是 "#FF…" 串，mode 是 ThemeMode int，style 是 PaletteStyle 名串。 */
    fun parseThemeJsonFile(file: File): ThemePreset? {
        return try {
            val json = JSONObject(file.readText())
            parseThemeJson(json)
        } catch (e: Exception) {
            null
        }
    }

    fun parseThemeJson(json: JSONObject): ThemePreset? {
        return try {
            val id = json.optString("id").trim()
            if (id.isEmpty()) return null
            val style = try {
                PaletteStyle.valueOf(json.optString("style", "TonalSpot"))
            } catch (e: Exception) {
                PaletteStyle.TonalSpot
            }
            ThemePreset(
                id = id,
                name = json.optString("name", id),
                subtitle = json.optString("subtitle", ""),
                mode = json.optInt("mode", ThemeMode.FOLLOW_SYSTEM),
                seedArgb = AndroidColor.parseColor(json.optString("seedArgb", "#FF6750A4")),
                style = style,
                pureBlack = json.optBoolean("pureBlack", false),
                reliefProfile = json.optInt("reliefProfile", 0),
                elevation = json.optDouble("elevation", 0.0).toFloat(),
                curvature = json.optInt("curvature", 0),
                lightBrightness = json.optInt("lightBrightness", 120),
                cornerScale = json.optDouble("cornerScale", 1.0).toFloat(),
                highTransparency = json.optInt("highTransparency", 0),
                posterTransparency = json.optInt("posterTransparency", 0),
                ambientLevel = json.optInt("ambientLevel", 0),
                frostedLevel = json.optInt("frostedLevel", 0),
                wallpaperLevel = json.optInt("wallpaperLevel", 40),
                detailVeilLevel = json.optInt("detailVeilLevel", 40),
                glassBlurDp = json.optDouble("glassBlurDp", 0.0).toFloat(),
                glassDistortionDp = json.optDouble("glassDistortionDp", 0.0).toFloat(),
                glassTranslucency = json.optDouble("glassTranslucency", 0.0).toFloat(),
                // 布局：缺失 = 现行值（列数 0 跟 WindowSize、间距/边距 16、海报 2:3），老包照常能用。
                gridColumnsPortrait = json.optInt("gridColumnsPortrait", 0),
                gridColumnsLandscape = json.optInt("gridColumnsLandscape", 0),
                itemSpacingDp = json.optDouble("itemSpacingDp", 16.0).toFloat(),
                contentPaddingDp = json.optDouble("contentPaddingDp", 16.0).toFloat(),
                posterAspectRatio = parseAspectRatio(json.optString("posterAspectRatio", "2:3")),
                // 首页布局：只认 4 个值；缺失/空串/未知值 = null，应用时不动用户当前布局。
                homeLayout = parseHomeLayout(json.optString("homeLayout", "")),
                // 液态玻璃开关 / 开关 / 字体 / 动画 / 卡片水光：缺失 = null，应用时不动原值。
                glassNavbarEnabled = parseOptBoolean(json, "glassNavbarEnabled"),
                glassControlsEnabled = parseOptBoolean(json, "glassControlsEnabled"),
                glassDispersion = parseOptBoolean(json, "glassDispersion"),
                reliefEnabled = parseOptBoolean(json, "reliefEnabled"),
                curvatureEnabled = parseOptBoolean(json, "curvatureEnabled"),
                curvatureOutward = parseOptBoolean(json, "curvatureOutward"),
                fontScale = if (json.has("fontScale")) json.optDouble("fontScale", 1.0).toFloat() else null,
                animSpeed = parseAnimSpeed(json.optInt("animSpeed", -1)),
                cardWaterGloss = if (json.has("cardWaterGloss")) {
                    json.optInt("cardWaterGloss", -1).let { if (it in 0..400) it else null }
                } else {
                    null
                },
            )
        } catch (e: Exception) {
            null
        }
    }

    /** 海报比例 "W:H"（如 "2:3"）→ 宽/高 float；写错或缺失落回 2:3。 */
    private fun parseAspectRatio(raw: String): Float {
        return try {
            val parts = raw.trim().split(":")
            if (parts.size != 2) return 2f / 3f
            val ratio = parts[0].toFloat() / parts[1].toFloat()
            if (ratio.isNaN() || ratio <= 0f) 2f / 3f else ratio
        } catch (e: Exception) {
            2f / 3f
        }
    }

    /** 首页布局 "horizontal"|"vertical"|"simple"|"carousel"|"gallery"|"fold" → HomeLayout；缺失/空串/未知值返回 null（应用时不动）。 */
    private fun parseHomeLayout(raw: String): HomeSettings.HomeLayout? {
        return when (raw.trim().lowercase()) {
            "horizontal" -> HomeSettings.HomeLayout.Horizontal
            "vertical" -> HomeSettings.HomeLayout.Vertical
            "simple" -> HomeSettings.HomeLayout.Simple
            "carousel" -> HomeSettings.HomeLayout.Carousel
            "gallery" -> HomeSettings.HomeLayout.Gallery
            "fold" -> HomeSettings.HomeLayout.Fold
            else -> null
        }
    }

    /** 可选布尔字段：缺失 = null（应用时不动）；写了 true/false 就按包的来。 */
    private fun parseOptBoolean(json: JSONObject, key: String): Boolean? =
        if (json.has(key)) json.optBoolean(key, false) else null

    /** 动画速度 0 关 / 1 慢 / 2 标准 / 3 快；缺失或越界 = null（应用时不动）。 */
    private fun parseAnimSpeed(raw: Int): Int? = if (raw in 0..3) raw else null

    /**
     * 3.20 theme.json 里的胶囊字段（可选，ThemePreset 不装它们——那是主题色结构，胶囊风格是控制主题的）。
     * capsuleStyle 只认 "water"/"light"/"raised"/"deep_button"/"flat_button"，其他值当没写；
     * capsuleBaseColor / capsuleFontColor / capsuleBorderColor 是 "#…" hex，解析失败当没写；
     * capsuleDecoration 只认 0/1/3/7/8（1.14 白名单，其余归一到不画）；胶囊水光 0..400、
     * 胶囊圆角倍率 float、选中色/强调色 "#…" hex、装饰动态 bool。任一缺失 = null，应用时不动原值。
     */
    /** 胶囊包选项：风格 / 底色 / 字色 / 描边色 / 配饰 / 胶囊水光 / 胶囊圆角倍率 / 选中色 / 强调色 / 装饰动态（任一为 null = 包里没写，应用时不动原值）。 */
    data class CapsuleOptions(
        val style: String?,
        val baseColor: Int?,
        val fontColor: Int?,
        val borderColor: Int?,
        val decoration: Int?,
        val capsuleWaterGloss: Int?,
        val capsuleCornerScale: Float?,
        val selectedColor: Int?,
        val customColor: Int?,
        val decorationAnimated: Boolean?,
    )

    fun parseCapsuleOptions(json: JSONObject): CapsuleOptions {
        val rawStyle = json.optString("capsuleStyle", "").trim().lowercase()
        val style = if (rawStyle == ControlTheme.CAPSULE_STYLE_WATER || rawStyle == ControlTheme.CAPSULE_STYLE_LIGHT || rawStyle == ControlTheme.CAPSULE_STYLE_RAISED || rawStyle == ControlTheme.CAPSULE_STYLE_DEEP_BUTTON || rawStyle == ControlTheme.CAPSULE_STYLE_FLAT_BUTTON) rawStyle else null
        val baseColor: Int? = try {
            val raw = json.optString("capsuleBaseColor", "").trim()
            if (raw.isEmpty()) null else AndroidColor.parseColor(raw)
        } catch (e: Exception) {
            null
        }
        val fontColor: Int? = try {
            val raw = json.optString("capsuleFontColor", "").trim()
            if (raw.isEmpty()) null else AndroidColor.parseColor(raw)
        } catch (e: Exception) {
            null
        }
        val borderColor: Int? = try {
            val raw = json.optString("capsuleBorderColor", "").trim()
            if (raw.isEmpty()) null else AndroidColor.parseColor(raw)
        } catch (e: Exception) {
            null
        }
        // 配饰只认 1.14 白名单（0 不画 / 1 雪花 / 3 枫叶 / 7 烟花 / 8 气球）；星星/云朵/闪电/
        // 金鱼/可爱熊已删，写了也当没写（normalizeDecoration 会归一到不画，这里直接 null）。
        val decoration: Int? = if (!json.has("capsuleDecoration")) null else {
            val d = json.optInt("capsuleDecoration", -1)
            if (d == 0 || d == 1 || d == 3 || d == 7 || d == 8) d else null
        }
        val capsuleWaterGloss: Int? = if (!json.has("capsuleWaterGloss")) null else {
            val v = json.optInt("capsuleWaterGloss", -1)
            if (v in 0..400) v else null
        }
        val capsuleCornerScale: Float? = if (!json.has("capsuleCornerScale")) null else {
            json.optDouble("capsuleCornerScale", -1.0).toFloat().let { if (it in 0f..2f) it else null }
        }
        val selectedColor: Int? = try {
            val raw = json.optString("capsuleSelectedColor", "").trim()
            if (raw.isEmpty()) null else AndroidColor.parseColor(raw)
        } catch (e: Exception) {
            null
        }
        val customColor: Int? = try {
            val raw = json.optString("capsuleCustomColor", "").trim()
            if (raw.isEmpty()) null else AndroidColor.parseColor(raw)
        } catch (e: Exception) {
            null
        }
        val decorationAnimated: Boolean? = if (json.has("capsuleDecorationAnimated")) json.optBoolean("capsuleDecorationAnimated", true) else null
        return CapsuleOptions(style, baseColor, fontColor, borderColor, decoration, capsuleWaterGloss, capsuleCornerScale, selectedColor, customColor, decorationAnimated)
    }

    fun parseCapsuleOptionsFile(file: File): CapsuleOptions {
        return try {
            parseCapsuleOptions(JSONObject(file.readText()))
        } catch (e: Exception) {
            CapsuleOptions(null, null, null, null, null, null, null, null, null, null)
        }
    }

    /**
     * 扫一个文件夹，认两种形式：子文件夹（含 theme.json）与 zip（含 theme.json）。
     * 每个包的 theme.json + wallpaper.jpg 拷到 filesDir/theme_packs/<id>/，id 记进 KV 列表。
     * 返回新导入的包（已导入过的 id 重新导入会覆盖文件，不重复记）。
     */
    fun scanFolder(folder: File, context: Context): List<ThemePack> {
        val imported = ArrayList<ThemePack>()
        if (!folder.isDirectory) return imported
        KV.put(KEY_FOLDER, folder.absolutePath)
        val files = try {
            folder.listFiles().orEmpty()
        } catch (e: Exception) {
            emptyArray()
        }
        for (sub in files) {
            if (sub.isDirectory) {
                val themeJson = File(sub, "theme.json")
                if (themeJson.isFile) {
                    importFromFiles(themeJson, File(sub, "wallpaper.jpg"), context)?.let { imported.add(it) }
                }
            } else if (sub.isFile && sub.name.endsWith(".zip", ignoreCase = true)) {
                imported.addAll(importFromZip(sub, context))
            }
        }
        return imported
    }

    private fun importFromFiles(themeJson: File, wallpaper: File, context: Context): ThemePack? {
        val preset = parseThemeJsonFile(themeJson) ?: return null
        val (capsuleStyle, capsuleBaseColor, capsuleFontColor, capsuleBorderColor, capsuleDecoration, capsuleWaterGloss, capsuleCornerScale, capsuleSelectedColor, capsuleCustomColor, capsuleDecorationAnimated) = parseCapsuleOptionsFile(themeJson)
        val dir = packDir(context, preset.id)
        return try {
            dir.mkdirs()
            themeJson.copyTo(File(dir, "theme.json"), overwrite = true)
            if (wallpaper.isFile) {
                wallpaper.copyTo(File(dir, "wallpaper.jpg"), overwrite = true)
            }
            addId(preset.id)
            ThemePack(
                preset.id,
                preset.name,
                preset.subtitle,
                preset,
                File(dir, "wallpaper.jpg").takeIf { it.isFile },
                capsuleStyle,
                capsuleBaseColor,
                capsuleFontColor,
                capsuleBorderColor,
                capsuleDecoration,
                capsuleWaterGloss,
                capsuleCornerScale,
                capsuleSelectedColor,
                capsuleCustomColor,
                capsuleDecorationAnimated,
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun importFromZip(zipFile: File, context: Context): List<ThemePack> {
        val imported = ArrayList<ThemePack>()
        try {
            ZipFile(zipFile).use { zip ->
                val entries = zip.entries().toList()
                // 单包 zip：theme.json 在根目录；多包 zip（如 6 套合包）：每套在各自子文件夹里
                val roots = entries.filter { it.name == "theme.json" }
                val nested = entries.filter { it.name.endsWith("/theme.json") }
                if (roots.isNotEmpty()) {
                    val themeJson = readZipEntryToTemp(zip, "theme.json") ?: return imported
                    val wallpaper = readZipEntryToTemp(zip, "wallpaper.jpg")
                    importFromFiles(themeJson, wallpaper ?: File(""), context)?.let { imported.add(it) }
                    themeJson.delete()
                    wallpaper?.delete()
                } else {
                    for (entry in nested) {
                        val packDirName = entry.name.substringBefore("/")
                        val themeJson = readZipEntryToTemp(zip, entry.name) ?: continue
                        val wallpaper = readZipEntryToTemp(zip, "$packDirName/wallpaper.jpg")
                        importFromFiles(themeJson, wallpaper ?: File(""), context)?.let { imported.add(it) }
                        themeJson.delete()
                        wallpaper?.delete()
                    }
                }
            }
        } catch (e: Exception) {
        }
        return imported
    }

    private fun readZipEntryToTemp(zip: ZipFile, entryName: String): File? {
        val entry = zip.getEntry(entryName) ?: return null
        return try {
            val temp = File.createTempFile("themepack_", ".tmp")
            zip.getInputStream(entry).use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            if (temp.length() == 0L) {
                temp.delete()
                null
            } else {
                temp
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 应用一个包：按包参数写主题 KV（走 ThemePresets.apply 同款写法）+ 包壁纸经 WallpaperStore 设为壁纸。IO 线程调用。 */
    fun applyPack(pack: ThemePack): Boolean {
        ThemePresets.apply(pack.preset)
        // 3.20 包里带胶囊字段才写胶囊组（走 ControlThemeStore 现有 setter，不直接写 KV）；
        // 老包字段是 null，原值不动。胶囊字色同款：包里写了才换，没写保持白字。
        pack.capsuleStyle?.let { style ->
            ControlThemeStore.setGroupCapsuleStyle(ControlGroup.CAPSULE, style)
        }
        pack.capsuleBaseColorArgb?.let { argb ->
            ControlThemeStore.setGroupBaseColorArgb(ControlGroup.CAPSULE, argb)
        }
        pack.capsuleFontColorArgb?.let { argb ->
            ControlThemeStore.setGroupFontColorArgb(ControlGroup.CAPSULE, argb)
        }
        // 胶囊描边同款：包里写了才换，没写保持默认 res 描边。描边是胶囊层与背景的分界线，
        // 底只画 0.15 透明度，描边色一换整排胶囊的边缘颜色就跟着主题走。
        pack.capsuleBorderColorArgb?.let { argb ->
            ControlThemeStore.setGroupBorderColorArgb(ControlGroup.CAPSULE, argb)
        }
        // 胶囊配饰同款：包里写了才换（全局单键；只水滴风格画得出）。没写不动。
        pack.capsuleDecoration?.let { ControlThemeStore.setCapsuleDecoration(it) }
        // 胶囊水光 / 胶囊圆角倍率 / 选中色 / 强调色 / 装饰动态：包里写了才换，没写不动。
        pack.capsuleWaterGloss?.let { ControlThemeStore.setGroupWaterGloss(ControlGroup.CAPSULE, it) }
        pack.capsuleCornerScale?.let { ControlThemeStore.setGroupCornerScale(ControlGroup.CAPSULE, it) }
        pack.capsuleSelectedColorArgb?.let { ControlThemeStore.setGroupSelectedContentColorArgb(ControlGroup.CAPSULE, it) }
        pack.capsuleCustomColorArgb?.let { ControlThemeStore.setGroupCustomColorArgb(ControlGroup.CAPSULE, it) }
        pack.capsuleDecorationAnimated?.let { ControlThemeStore.setCapsuleDecorationAnimated(it) }
        // r485：包里带壁纸图时也别动视频壁纸——用户特意设的视频，换主题包不该悄悄清掉
        // （applyLocal 会删视频文件，删了找不回来）。有视频在位时跳过包壁纸，只套主题参数；
        // 没视频时照旧套用包壁纸。图片壁纸不受影响（包图顶掉旧图是原来的意思）。
        val wallpaper = pack.wallpaperFile
        if (wallpaper != null && wallpaper.isFile && !WallpaperStore.video) {
            try {
                wallpaper.inputStream().use { WallpaperStore.applyLocal(it) }
            } catch (e: Exception) {
            }
        }
        KV.put(KEY_CURRENT, pack.id)
        return true
    }

    /** 文件夹浏览器起步目录：上次选的文件夹 / 首个扫描目录 / Download。 */
    fun defaultStartDir(): String {
        val last = lastFolder()
        if (last.isNotEmpty() && File(last).isDirectory) return last
        return try {
            val cfg = LocalSource.loadSettings()
            val enabled = LocalSource.stringList(cfg, "scan_enabled_dirs")
            if (enabled.isNotEmpty()) return enabled.first()
            val dirs = LocalSource.stringList(cfg, "scan_dirs")
            if (dirs.isNotEmpty()) dirs.first() else "/storage/emulated/0/Download"
        } catch (e: Exception) {
            "/storage/emulated/0/Download"
        }
    }
}
