package io.legado.app.lib.theme.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.core.view.ViewCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import io.legado.app.databinding.ViewNavigationBadgeBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.Selector
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.getSecondaryTextColor
import io.legado.app.ui.widget.text.BadgeView
import io.legado.app.utils.ColorUtils

/**
 * 底部导航栏。r602 起改成浮动的磨砂玻璃胶囊，和壳子（Compose 侧）的底栏同一套观感：
 * 大圆角、半透明、背后内容被模糊、一圈细高光描边、选中项一整格胶囊底、按下去有柔光。
 *
 * ## 布局约定（和 XML 强耦合，改一边必须改另一边）
 *
 * 这个 View 的 bounds 比「玻璃胶囊」大一圈：XML 里给了 6dp 的 padding，那圈空白是留给
 * 投影的（View 的绘制会被裁在自己的 bounds 内，阴影不预留空间就会被切掉）。
 * 玻璃胶囊 = 本 View 的 bounds 内缩掉 padding 之后的矩形，见 [glassRect]。
 *
 * ## 按压反馈为什么不用 RippleDrawable
 *
 * 壳子（`ui/navbar/FloatingNavBar.kt` + `InteractiveHighlight.kt`）的底栏**没有涟漪**——
 * 所有 tab 的 clickable 都是 `indication = null`。它真正画的是：
 *
 *  1. 整条铺一层 6% 白（`BlendMode.Plus`）；
 *  2. 以手指为圆心叠一层径向柔光，强度 `smoothstep(radius, radius*0.5, dist)`，
 *     `radius = minDimension * 1.2`，中心 12% 白 —— 半径一半以内是满强度，
 *     往外平滑衰减到 0，**没有任何可见的边缘**，所以不「生硬」；
 *  3. 手指所在那一格的图标放大到 1.2；
 *  4. 选中胶囊从一格弹到另一格（spring，dampingRatio = 1）。
 *
 * 而 Android 原生的 RippleDrawable 天生是一个**半径单调扩张的实心圆**，边缘是硬的，
 * 无论怎么调颜色/时长都出不来那个效果。所以这里全部自绘。
 *
 * ## 踩过的坑（别改回去）
 *
 *  - 不要给这个 View 设 elevation / outlineProvider。带 outline 的半透明 ViewGroup 会被
 *    拆进独立渲染图层，和 Material 自己画 item 的结果叠在一起，会横穿胶囊画出一条 1dp 亮线。
 *    阴影因此改成下面手绘的多层圆角矩形。
 *  - 不要设 itemBackground 为 RippleDrawable：观感不对，而且它带 mask 图层。
 */
class ThemeBottomNavigationVIew(context: Context, attrs: AttributeSet) :
    BottomNavigationView(context, attrs) {

    private val density = resources.displayMetrics.density
    private val cornerRadius = 30f * density
    private val itemInset = 4f * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val veilPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val clipPath = Path()
    private val dstRect = RectF()
    private val selectRect = RectF()
    private val regionRect = Rect()
    private val srcLoc = IntArray(2)
    private val myLoc = IntArray(2)

    /** 玻璃胶囊的矩形（本 View 的 bounds 内缩掉 padding） */
    private val glassRect = RectF()

    private var blurSource: View? = null
    private var backdrop: GlassBackdrop? = null

    /**
     * 选中项那一格胶囊底。壳子底栏的选中态不是小圆点，而是「整格」的胶囊：
     * 浅色主题铺 10% 黑、深色主题铺 10% 白（见 FloatingNavBar 里 onDrawSurface 的写法），
     * 这里照抄同一套数值，两边才对得上。
     */
    private val selectPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var accentColor = Color.GRAY
    private var textIsDark = true

    /** 按压柔光：整条提亮 + 手指处的径向渐变 */
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pressProgress = 0f
    private var pressX = 0f
    private var pressY = 0f
    private var pressAnimator: ValueAnimator? = null
    private var pressedItem: View? = null

    /** 1.89：底栏固定开关。开（默认）= 固定底栏，走纯色直角矩形、贴底通栏；
     * 关 = r602 的悬浮磨砂玻璃胶囊。墨水屏、或关了磨砂玻璃时也走纯色。 */
    private val plainMode: Boolean get() = AppConfig.fixedBottomNav || AppConfig.isEInkMode || !AppConfig.glassBottomNav

    init {
        val bgColor = context.bottomBackground
        textIsDark = ColorUtils.isColorLight(bgColor)
        val textColor = context.getSecondaryTextColor(textIsDark)
        accentColor = ThemeStore.accentColor(context)
        val colorStateList = Selector.colorBuild()
            .setDefaultColor(textColor)
            .setSelectedColor(accentColor)
            .create()
        itemIconTintList = colorStateList
        itemTextColor = colorStateList
        // 选中底：和壳子一样的 10% 黑 / 10% 白，不掺强调色，否则深色主题下会发花
        selectPaint.color = if (textIsDark) 0x1A000000 else 0x1AFFFFFF
        // 关掉 Material 的选中指示器，选中态由 dispatchDraw 自己画，形状才好控制
        // （它默认那个 64dp 的圆角块宽度是写死的，跟浮空胶囊对不齐）
        isItemActiveIndicatorEnabled = false
        // 关键：不要 Material 的涟漪。按压反馈全部由本类自绘，理由见类注释
        itemBackground = null

        if (plainMode) {
            // 1.89：固定底栏用直角矩形（圆角 0）；悬浮/纯色时仍是原来的大圆角胶囊。
            background = GradientDrawable().apply {
                cornerRadius = if (AppConfig.fixedBottomNav) 0f else this@ThemeBottomNavigationVIew.cornerRadius
                setColor(bgColor)
            }
            isItemHorizontalTranslationEnabled = false
        } else {
            setBackgroundColor(Color.TRANSPARENT)
            // 玻璃的染色层：半透明，让背后的模糊图透上来
            fillPaint.color = ColorUtils.withAlpha(bgColor, if (textIsDark) 0.58f else 0.56f)
            // 极轻的一层底色调。M3 的 surfaceContainer 只比 surface 深 7 个色阶，
            // 铺在纯白列表页上几乎看不见，胶囊会像一块平塑料；这里补 ~3% 把它推出来。
            veilPaint.color = if (textIsDark) 0x0DFFFFFF else 0x08000000
            // 不用 elevation 自带的阴影：带 outline 的半透明 ViewGroup 会被拆进独立图层，
            // 和 Material 的 item 绘制叠在一起会画出一条横贯胶囊的亮线。
            // 阴影改成手绘，见 drawShadow()
            elevation = 0f
        }

        ViewCompat.setOnApplyWindowInsetsListener(this, null)
    }

    /**
     * 1.89：底栏固定时清掉 XML 里的悬浮边距/内边距（左右 6dp、下 4dp、内边距 6dp），
     * 贴底通栏；悬浮时不动，XML 的值原样保留。切开关会重建界面，这里每次贴附
     * 都按当前开关值算一遍，两边都对得上。
     */
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!AppConfig.fixedBottomNav) return
        (layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            it.marginStart = 0
            it.marginEnd = 0
            it.bottomMargin = 0
            layoutParams = it
        }
        setPadding(0, 0, 0, 0)
    }

    /**
     * 指定「玻璃背后」的内容视图。传 null 表示不做模糊，只用半透明圆角。
     */
    fun setBlurSource(view: View?) {
        blurSource = view
        backdrop = view?.let { GlassBackdrop(it) }
        invalidate()
    }

    /** 背后内容变了（滚动 / 翻页 / 数据刷新）时调用，让下一帧重新抓一次底图 */
    fun invalidateBackdrop() {
        backdrop?.invalidate()
        invalidate()
    }

    private fun updateGlassRect() {
        glassRect.set(
            paddingLeft.toFloat(),
            paddingTop.toFloat(),
            (width - paddingRight).toFloat(),
            (height - paddingBottom).toFloat()
        )
    }

    /**
     * 保险：确保菜单容器落在 padding 区域内（也就是玻璃胶囊的矩形里）。
     * 偏移量按「目标位置 − 当前位置」算，本来就在位时为 0，不会重复叠加。
     *
     * 注意：子项的 left/top 是相对菜单容器的坐标，取用时必须再加 menu.left / menu.top。
     */
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val menu = getChildAt(0) ?: return
        val dx = paddingLeft - menu.left
        if (dx != 0) menu.offsetLeftAndRight(dx)
        val dy = paddingTop - menu.top
        if (dy != 0) menu.offsetTopAndBottom(dy)
    }

    // ---------------------------------------------------------------- 按压

    /**
     * 只观察，不消费：先按自己的需要记下坐标，再原样交给 super。
     * 这样点击、长按、选中逻辑全部不受影响。
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!plainMode) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressX = ev.x
                    pressY = ev.y
                    setPressedItem(itemAt(ev.x, ev.y))
                    animatePress(1f)
                }

                MotionEvent.ACTION_MOVE -> {
                    pressX = ev.x
                    pressY = ev.y
                    setPressedItem(itemAt(ev.x, ev.y))
                    if (pressProgress > 0f) invalidate()
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    setPressedItem(null)
                    animatePress(0f)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun animatePress(target: Float) {
        pressAnimator?.cancel()
        val from = pressProgress
        if (from == target) return
        val pressing = target > from
        pressAnimator = ValueAnimator.ofFloat(from, target).apply {
            // 按下快、回弹慢一点，手感才不发飘（壳子那边也是 spring，落下比弹回快）
            duration = if (pressing) 180L else 320L
            interpolator = DecelerateInterpolator(if (pressing) 2.2f else 1.5f)
            addUpdateListener {
                pressProgress = it.animatedValue as Float
                applyPressScale()
                invalidate()
            }
            start()
        }
    }

    /** 壳子按压时会把整条玻璃按主轴方向撑大 16dp，这里照做，幅度按宽度归一化 */
    private fun applyPressScale() {
        val w = width.toFloat()
        if (w <= 0f) return
        val scale = 1f + 16f * density / w * pressProgress
        scaleX = scale
        scaleY = scale
    }

    private fun itemAt(x: Float, y: Float): View? {
        val menu = getChildAt(0) as? ViewGroup ?: return null
        for (i in 0 until menu.childCount) {
            val child = menu.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            // child.left/top 是相对菜单容器的坐标，要加上容器自己的偏移才是本 View 的坐标
            val l = menu.left + child.left
            val t = menu.top + child.top
            if (x >= l && x <= l + child.width && y >= t && y <= t + child.height) {
                return child
            }
        }
        return null
    }

    /** 图标放大到 1.2（壳子用 LocalNavTabScale 做的同一件事） */
    private fun setPressedItem(item: View?) {
        if (item === pressedItem) return
        pressedItem?.let { animateIcon(it, 1f) }
        pressedItem = item
        item?.let { animateIcon(it, 1.2f) }
    }

    private fun animateIcon(item: View, target: Float) {
        // NavigationBarItemView 的第 0 个子 View 是图标容器，
        // 只缩放它，胶囊底和文字就不受影响
        val icon = (item as? ViewGroup)?.getChildAt(0) ?: return
        icon.animate()
            .scaleX(target).scaleY(target)
            .setDuration(if (target > 1f) 200L else 280L)
            .setInterpolator(DecelerateInterpolator(if (target > 1f) 2f else 1.5f))
            .start()
    }

    // ---------------------------------------------------------------- 绘制

    override fun dispatchDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }
        updateGlassRect()

        if (plainMode) {
            super.dispatchDraw(canvas)
            return
        }

        clipPath.reset()
        clipPath.addRoundRect(glassRect, cornerRadius, cornerRadius, Path.Direction.CW)

        // 1. 投影（必须留出 padding 才画得下）
        drawShadow(canvas)

        // 2. 背后的模糊内容
        drawBackdrop(canvas)

        // 3. 玻璃染色层
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(glassRect, fillPaint)
        // 4. 极轻底色，把胶囊从纯白页面上「抬」出来
        canvas.drawRect(glassRect, veilPaint)
        canvas.restore()

        // 5. 一圈细高光描边：上沿亮、下沿暗，玻璃的厚度感全靠它
        drawRim(canvas)

        // 6. 按压柔光（壳子是把 InteractiveHighlight 叠在玻璃表面之上的）
        drawPressGlow(canvas)

        // 7. 选中项那一格胶囊底，画在图标和文字下面
        canvas.save()
        canvas.clipPath(clipPath)
        drawSelectedHighlight(canvas)
        canvas.restore()

        // 8. 菜单项（图标 / 文字）——Material 自己画
        super.dispatchDraw(canvas)

    }


    /**
     * 手绘投影：多层逐渐扩张的圆角矩形叠出来。
     * 之所以不用 elevation：见类注释里的「1dp 亮线」。
     */
    private fun drawShadow(canvas: Canvas) {
        val room = minOf(paddingLeft, paddingTop, paddingBottom, paddingRight).toFloat()
        if (room <= 0f) return
        val dy = room * 0.35f
        val steps = 12
        shadowPaint.color = Color.argb(3, 0, 0, 0)
        for (i in 0 until steps) {
            val grow = room * i / steps
            canvas.drawRoundRect(
                glassRect.left - grow, glassRect.top - grow + dy,
                glassRect.right + grow, glassRect.bottom + grow + dy,
                cornerRadius + grow, cornerRadius + grow, shadowPaint
            )
        }
    }

    /** 1.89：一圈完整的描边。上沿最亮（玻璃厚度感），两侧和下沿留 25% 白，
     * 原来中间两档是全透明，深色主题下两侧看不见，像只描了一半。 */
    private fun drawRim(canvas: Canvas) {
        rimPaint.shader = LinearGradient(
            0f, glassRect.top, 0f, glassRect.bottom,
            intArrayOf(0x9EFFFFFF.toInt(), 0x40FFFFFF, 0x40FFFFFF, 0x40FFFFFF),
            floatArrayOf(0f, 0.26f, 0.74f, 1f),
            Shader.TileMode.CLAMP
        )
        val half = rimPaint.strokeWidth / 2f
        dstRect.set(
            glassRect.left + half, glassRect.top + half,
            glassRect.right - half, glassRect.bottom - half
        )
        canvas.drawRoundRect(dstRect, cornerRadius, cornerRadius, rimPaint)
    }

    /**
     * 对应壳子的 InteractiveHighlight：
     * 整条 6% 白 + 以手指为圆心的径向柔光（中心 12% 白）。
     * 关键是**没有硬边**：满强度一直保持到半径的一半，之后才开始过渡。
     */
    private fun drawPressGlow(canvas: Canvas) {
        val progress = pressProgress
        if (progress <= 0.004f) return

        canvas.save()
        canvas.clipPath(clipPath)

        glowPaint.shader = null
        glowPaint.color = Color.argb((0.06f * progress * 255).toInt().coerceIn(0, 255), 255, 255, 255)
        canvas.drawRect(glassRect, glowPaint)

        val radius = minOf(glassRect.width(), glassRect.height()) * 1.2f
        val core = (0.12f * progress * 255).toInt().coerceIn(0, 255)
        val edge = (core * 0.35f).toInt().coerceIn(0, 255)
        glowPaint.shader = RadialGradient(
            pressX, pressY, radius,
            intArrayOf(
                Color.argb(core, 255, 255, 255),
                Color.argb(core, 255, 255, 255),
                Color.argb(edge, 255, 255, 255),
                0
            ),
            floatArrayOf(0f, 0.5f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(glassRect, glowPaint)
        glowPaint.shader = null

        canvas.restore()
    }

    private fun drawSelectedHighlight(canvas: Canvas) {
        val menu = getChildAt(0) as? ViewGroup ?: return
        val selected = selectedChild(menu) ?: return
        // 每一帧都从菜单项自身的 bounds 现算，不缓存位置、不做动画过渡。
        //
        // 关键：child.left/top 是相对「菜单容器」的坐标，而菜单容器自己位于
        // (paddingLeft, paddingTop)。必须加上容器偏移才是本 View 的坐标——
        // 少了这一步，胶囊会整体偏左偏上一个 padding（之前「不同心」的真正原因）。
        val ox = menu.left
        val oy = menu.top
        selectRect.set(
            ox + selected.left + itemInset,
            oy + selected.top + itemInset,
            ox + selected.right - itemInset,
            oy + selected.bottom - itemInset
        )
        if (selectRect.isEmpty) return
        val r = selectRect.height() / 2f
        canvas.drawRoundRect(selectRect, r, r, selectPaint)
    }

    private fun selectedChild(menu: ViewGroup): View? {
        for (i in 0 until menu.childCount) {
            val child = menu.getChildAt(i)
            if (child.visibility == View.VISIBLE && child.isSelected) return child
        }
        return null
    }


    /** 把背后那块内容模糊后画进来 */
    private fun drawBackdrop(canvas: Canvas) {
        val source = blurSource ?: return
        val bd = backdrop ?: return
        if (!source.isShown || source.width <= 0 || source.height <= 0) return

        source.getLocationInWindow(srcLoc)
        getLocationInWindow(myLoc)
        val left = (glassRect.left + myLoc[0] - srcLoc[0]).toInt().coerceAtLeast(0)
        val top = (glassRect.top + myLoc[1] - srcLoc[1]).toInt().coerceAtLeast(0)
        regionRect.set(
            left, top,
            left + glassRect.width().toInt(), top + glassRect.height().toInt()
        )

        val bmp = bd.obtain(regionRect) ?: return
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawBitmap(bmp, null, glassRect, bd.paint())
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        pressAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    fun addBadgeView(index: Int): BadgeView {
        //获取底部菜单view
        val menuView = getChildAt(0) as ViewGroup
        //获取第index个itemView
        val itemView = menuView.getChildAt(index) as ViewGroup
        val badgeBinding = ViewNavigationBadgeBinding.inflate(LayoutInflater.from(context))
        itemView.addView(badgeBinding.root)
        return badgeBinding.viewBadge
    }

}

