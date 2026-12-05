package com.github.tvbox.osc.ui.music

import androidx.compose.ui.graphics.Color
import java.util.Calendar
import kotlin.math.abs

// 舞台应景（3.5x）：氛围跟歌走、跟节日走。
// - 跟歌走：按专辑封面主色（MusicCover 取到的 seed）定氛围——暖色封面 → 舞台偏暖、
//   冷色封面 → 舞台偏冷；亮封面 → 舞台提亮、暗封面 → 舞台压暗。没封面时中性，不改变舞台原色。
// - 跟节日走：只认两个最大的节日窗口（春节 1/21–2/20、圣诞 12/20–12/26），
//   窗口内给舞台加一点节日氛围色 + 轻装饰（春节红灯笼 / 圣诞飘雪），窗口外什么都不做。
// 两者都只是“染色”，不改舞台结构、不加新入口，舞台两款：星空舞台 + 极光舞台（2026-12-05：其余五款已删，极光舞台新增）。

/** 一首歌的氛围：由封面主色推导，0..1。 */
data class SongMood(
    /** 暖色程度：1 = 暖（红/橙/黄封面），0 = 冷（蓝/绿/紫封面），0.5 = 中性 */
    val warmth: Float,
    /** 封面明度：1 = 亮封面，0 = 暗封面 */
    val brightness: Float,
    /** 封面主色，null = 没取到封面色 */
    val accent: Color?,
)

/** 封面 seed（ARGB Int）→ 氛围。seed 为 null 时中性。 */
fun moodFromSeed(seed: Int?): SongMood {
    if (seed == null) return SongMood(0.5f, 0.5f, null)
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(seed, hsv)
    val hue = hsv[0]
    // 暖中心取 25°（橙）：离暖中心越近越暖；角距离 0..180 → warmth 1..0
    val distToWarm = minOf(abs(hue - 25f), 360f - abs(hue - 25f))
    val warmth = (1f - distToWarm / 180f).coerceIn(0f, 1f)
    return SongMood(warmth, hsv[2].coerceIn(0f, 1f), Color(seed))
}

/** 节日氛围：主色 + 副色 + 轻装饰开关。 */
data class FestivalMood(
    val name: String, // "春节" / "圣诞"
    val accent: Color,
    val secondary: Color,
    val snow: Boolean = false, // 圣诞：飘雪
    val lantern: Boolean = false, // 春节：红灯笼
)

/**
 * 当前日期落在哪个节日窗口里（公历近似）：
 * 春节每年在 1/21–2/20 之间，窗口取整段；圣诞 12/20–12/26。窗口外返回 null。
 */
fun festivalMood(nowMs: Long = System.currentTimeMillis()): FestivalMood? {
    val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
    val month = cal.get(Calendar.MONTH) + 1
    val day = cal.get(Calendar.DAY_OF_MONTH)
    return when {
        (month == 1 && day >= 21) || (month == 2 && day <= 20) ->
            FestivalMood("春节", Color(0xFFFF3131), Color(0xFFFFD98A), lantern = true)
        month == 12 && day in 20..26 ->
            FestivalMood("圣诞", Color(0xFF2E7D32), Color(0xFFFF3131), snow = true)
        else -> null
    }
}

/** 颜色向黑靠拢（factor 1 = 原色，0 = 纯黑），做纵深渐变用。 */
fun darkenStageColor(color: Color, factor: Float): Color {
    val f = factor.coerceIn(0f, 1f)
    return Color(color.red * f, color.green * f, color.blue * f, color.alpha)
}

/** 两色线性混合（t 0 = a，1 = b）。 */
fun mixStageColor(a: Color, b: Color, t: Float): Color {
    val k = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * k,
        green = a.green + (b.green - a.green) * k,
        blue = a.blue + (b.blue - a.blue) * k,
        alpha = a.alpha + (b.alpha - a.alpha) * k,
    )
}
