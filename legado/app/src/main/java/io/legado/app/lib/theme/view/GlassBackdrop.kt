package io.legado.app.lib.theme.view

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.View

/**
 * 抓「玻璃背后那一块」内容，缩小、模糊，给底部导航栏当磨砂底图。
 *
 * 设计上有两个坑，都是踩过的：
 *
 * 1. **不要抓整页再截**。之前把整个 ViewPager 压成 ~180px 宽的缩略图，
 *    底栏那一条只剩十几行像素，其中任意一行偏亮，放大到 168px 高就会变成
 *    一条十几像素宽的白带（用户看到的「小白条」）。现在只抓被玻璃挡住的那一条，
 *    并按 900px 宽采样，纵向还有 60~70 行，放大倍率小，不会出现条带。
 * 2. **不要每帧重算**。滚动时会高频调用，这里加了 50ms 节流 + 脏标记，
 *    静止时直接用缓存。
 *
 * 为什么不用 RenderEffect：它要可模糊的硬件 RenderNode，而 ViewPager 是普通 View 树；
 * 且 minSdk 24，RenderEffect 需要 API 31+。
 */
internal class GlassBackdrop(private val source: View) {

    private var cache: Bitmap? = null
    private var cacheKey = 0
    private var dirty = true
    private var lastSnapshotAt = 0L

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

    fun invalidate() {
        dirty = true
    }

    fun paint(): Paint = paint

    /**
     * @param region 源视图坐标系里被玻璃挡住的矩形（像素）
     * @return 已经模糊好的位图，尺寸即该区域的等比缩小版
     */
    fun obtain(region: Rect): Bitmap? {
        val rw = region.width()
        val rh = region.height()
        if (rw <= 0 || rh <= 0) return null

        val key = (region.left shl 12) xor (region.top shl 4) xor (rw shl 16) xor rh
        val now = SystemClock.uptimeMillis()
        if (!dirty && cache != null && key == cacheKey) return cache
        if (now - lastSnapshotAt < 50) return cache

        cache = runCatching { snapshot(region) }
            .onFailure { android.util.Log.w("GlassBackdrop", "snapshot failed: ${it.message}") }
            .getOrNull()
        cacheKey = key
        dirty = false
        lastSnapshotAt = now
        return cache
    }

    private fun snapshot(r: Rect): Bitmap {
        // 目标宽度 900px：底栏一般 2300px 宽，缩 2.5 倍，纵向仍留 60+ 行
        val scale = (r.width() / 900f).coerceAtLeast(1.4f)
        val bw = (r.width() / scale).toInt().coerceAtLeast(1)
        val bh = (r.height() / scale).toInt().coerceAtLeast(1)

        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // 顺序很重要：必须先 translate 再 scale。
        // 反过来的话 translate 的量会被 scale 一起缩小，截取区域会整体偏移，
        // 抓到的是别的位置的内容（表现就是玻璃里出现一条不该有的亮带）。
        canvas.translate(-r.left.toFloat(), -r.top.toFloat())
        canvas.scale(1f / scale, 1f / scale)
        canvas.clipRect(r)
        source.draw(canvas)

        val pixels = IntArray(bw * bh)
        bmp.getPixels(pixels, 0, bw, 0, 0, bw, bh)
        // 缩略图上半径 3 的盒式模糊，两轮，等效屏幕上的大半径高斯
        boxBlur(pixels, bw, bh, 3)
        boxBlur(pixels, bw, bh, 3)
        bmp.setPixels(pixels, 0, bw, 0, 0, bw, bh)
        return bmp
    }

    private fun boxBlur(pixels: IntArray, w: Int, h: Int, radius: Int) {
        if (radius <= 0 || w <= 0 || h <= 0) return
        boxBlurHorizontal(pixels, w, h, radius)
        boxBlurVertical(pixels, w, h, radius)
    }

    private fun boxBlurHorizontal(p: IntArray, w: Int, h: Int, r: Int) {
        val div = r * 2 + 1
        val row = IntArray(w)
        for (y in 0 until h) {
            val base = y * w
            System.arraycopy(p, base, row, 0, w)
            var a = 0
            var rr = 0
            var g = 0
            var b = 0
            for (i in -r..r) {
                val c = row[i.coerceIn(0, w - 1)]
                a += c ushr 24
                rr += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (x in 0 until w) {
                p[base + x] = ((a / div) shl 24) or ((rr / div) shl 16) or
                        ((g / div) shl 8) or (b / div)
                val out = row[(x - r).coerceIn(0, w - 1)]
                val inn = row[(x + r + 1).coerceIn(0, w - 1)]
                a += (inn ushr 24) - (out ushr 24)
                rr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    private fun boxBlurVertical(p: IntArray, w: Int, h: Int, r: Int) {
        val div = r * 2 + 1
        val col = IntArray(h)
        for (x in 0 until w) {
            for (y in 0 until h) col[y] = p[y * w + x]
            var a = 0
            var rr = 0
            var g = 0
            var b = 0
            for (i in -r..r) {
                val c = col[i.coerceIn(0, h - 1)]
                a += c ushr 24
                rr += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (y in 0 until h) {
                p[y * w + x] = ((a / div) shl 24) or ((rr / div) shl 16) or
                        ((g / div) shl 8) or (b / div)
                val out = col[(y - r).coerceIn(0, h - 1)]
                val inn = col[(y + r + 1).coerceIn(0, h - 1)]
                a += (inn ushr 24) - (out ushr 24)
                rr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }
}
