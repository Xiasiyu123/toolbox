package com.kan.tvlauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout

/** 液态玻璃全局参数：不透明度可在设置里调（0.35~1.0 倍率）。 */
object GlassStyle {
    @Volatile var alphaFactor: Float = 0.75f
    @Volatile var fxEnabled: Boolean = true
}

/**
 * 仿真液态玻璃（为 3GB 电视设计，不做实时模糊）：
 * 半透明渐变填充 + 顶部镜面高光带 + 1dp 亮边 + 内侧微光 +
 * 底部柔和阴影 + 青/品红边缘色散描边。获焦时整体提亮并加外发光。
 */
class GlassDrawable(
    private val radiusDp: Float = 28f,
    private val density: Float
) : Drawable() {

    var focused: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidateSelf()
            }
        }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clipPath = Path()

    private fun a(base: Int): Int =
        (base * GlassStyle.alphaFactor).toInt().coerceIn(0, 255)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val r = radiusDp * density
        val inset = 3f * density // 给阴影/发光留边
        rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset - 2f * density)

        // 底部柔和阴影（多层偏移圆角矩形模拟）
        for (i in 3 downTo 1) {
            shadowPaint.color = Color.argb(if (focused) 26 else 20, 0, 0, 0)
            val o = i * 2.2f * density
            canvas.drawRoundRect(
                rect.left, rect.top + o, rect.right, rect.bottom + o, r, r, shadowPaint
            )
        }

        // 获焦外发光
        if (focused) {
            for (i in 3 downTo 1) {
                strokePaint.color = Color.argb(38 - i * 9, 140, 220, 255)
                strokePaint.strokeWidth = i * 3f * density
                val o = i * 1.6f * density
                canvas.drawRoundRect(
                    rect.left - o, rect.top - o, rect.right + o, rect.bottom + o,
                    r + o, r + o, strokePaint
                )
            }
        }

        // 半透明渐变填充（上亮下透，像玻璃折射）
        val topA = a(if (focused) 118 else 82)
        val midA = a(if (focused) 74 else 50)
        val botA = a(if (focused) 92 else 62)
        fillPaint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(
                Color.argb(topA, 235, 248, 255),
                Color.argb(midA, 190, 225, 245),
                Color.argb(botA, 160, 210, 240)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, r, r, fillPaint)
        fillPaint.shader = null

        // 顶部镜面高光带（裁剪在圆角内，弧形下沿）
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        highlightPaint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.top + rect.height() * 0.52f,
            intArrayOf(
                Color.argb(a(if (focused) 150 else 110), 255, 255, 255),
                Color.argb(0, 255, 255, 255)
            ),
            null, Shader.TileMode.CLAMP
        )
        val arc = Path().apply {
            moveTo(rect.left, rect.top)
            lineTo(rect.right, rect.top)
            lineTo(rect.right, rect.top + rect.height() * 0.30f)
            quadTo(
                rect.centerX(), rect.top + rect.height() * 0.52f,
                rect.left, rect.top + rect.height() * 0.30f
            )
            close()
        }
        canvas.drawPath(arc, highlightPaint)
        highlightPaint.shader = null
        // 内侧底部微光（玻璃下沿反光）
        highlightPaint.shader = LinearGradient(
            rect.left, rect.bottom - rect.height() * 0.22f, rect.left, rect.bottom,
            intArrayOf(Color.argb(0, 255, 255, 255), Color.argb(a(46), 220, 245, 255)),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect.left, rect.bottom - rect.height() * 0.22f, rect.right, rect.bottom, highlightPaint)
        highlightPaint.shader = null
        canvas.restore()

        // 边缘色散：青色偏左上、品红偏右下，淡淡一圈
        strokePaint.strokeWidth = 1.1f * density
        strokePaint.color = Color.argb(a(70), 90, 230, 255)
        canvas.drawRoundRect(rect.left - density, rect.top - density, rect.right - density, rect.bottom - density, r, r, strokePaint)
        strokePaint.color = Color.argb(a(56), 255, 110, 210)
        canvas.drawRoundRect(rect.left + density, rect.top + density, rect.right + density, rect.bottom + density, r, r, strokePaint)

        // 1dp 亮边框
        strokePaint.strokeWidth = (if (focused) 1.8f else 1.1f) * density
        strokePaint.color = Color.argb(a(if (focused) 235 else 165), 255, 255, 255)
        canvas.drawRoundRect(rect, r, r, strokePaint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * 玻璃卡片容器：玻璃背景 + 获焦时一道高光从左扫到右。
 * 焦点由卡片自己持有，子 View 不抢焦点（追个漫 TV 的教训）。
 */
open class GlassCardView(context: Context, radiusDp: Float = 28f) : FrameLayout(context) {

    val glass: GlassDrawable = GlassDrawable(radiusDp, resources.displayMetrics.density)

    private var shineProgress: Float = -1f
    private var shineAnimator: ValueAnimator? = null
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val radiusPx = radiusDp * resources.displayMetrics.density

    init {
        background = glass
        isFocusable = true
        isClickable = true
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        clipChildren = false
        clipToPadding = false
    }

    fun setGlassFocused(f: Boolean) {
        glass.focused = f
        if (f && GlassStyle.fxEnabled) startShine()
    }

    private fun startShine() {
        shineAnimator?.cancel()
        shineAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                shineProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val p = shineProgress
        if (p < 0f || p >= 1f || width == 0) return
        val inset = 3f * resources.displayMetrics.density
        val rect = RectF(inset, inset, width - inset, height - inset)
        clipPath.reset()
        clipPath.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        val bandW = width * 0.45f
        val cx = -bandW + (width + bandW * 2) * p
        shinePaint.shader = LinearGradient(
            cx - bandW, 0f, cx + bandW, height.toFloat(),
            intArrayOf(
                Color.argb(0, 255, 255, 255),
                Color.argb(96, 255, 255, 255),
                Color.argb(0, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, shinePaint)
        shinePaint.shader = null
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        shineAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}

/** 底栏图标形状：0 长方形 / 1 圆角正方形 / 2 圆形。 */
const val SHAPE_RECT = 0
const val SHAPE_SQUARE = 1
const val SHAPE_CIRCLE = 2

/** 按形状裁剪的应用图标磁贴：主色渐变底 + 图标居中，获焦亮边。 */
class ShapeIconView(
    context: Context,
    private val bitmap: android.graphics.Bitmap?,
    private val shape: Int,
    private val tint: Int
) : android.view.View(context) {

    var glow: Boolean = false
        set(value) { if (field != value) { field = value; invalidate() } }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val d = resources.displayMetrics.density
        val inset = 2f * d
        rect.set(inset, inset, width - inset, height - inset)
        clip.reset()
        when (shape) {
            SHAPE_CIRCLE -> clip.addOval(rect, Path.Direction.CW)
            SHAPE_RECT -> clip.addRoundRect(rect, 18f * d, 18f * d, Path.Direction.CW)
            else -> clip.addRoundRect(rect, 24f * d, 24f * d, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clip)
        val dark = Color.rgb(
            (Color.red(tint) * 0.45f).toInt(),
            (Color.green(tint) * 0.45f).toInt(),
            (Color.blue(tint) * 0.45f).toInt()
        )
        paint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(tint, dark), null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, paint)
        paint.shader = null
        // 顶部玻璃高光
        paint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.top + rect.height() * 0.55f,
            intArrayOf(Color.argb(110, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, paint)
        paint.shader = null
        if (bitmap != null) {
            val padX = rect.width() * if (shape == SHAPE_RECT) 0.30f else 0.16f
            val padY = rect.height() * 0.14f
            val dst = RectF(rect.left + padX, rect.top + padY, rect.right - padX, rect.bottom - padY)
            canvas.drawBitmap(bitmap, null, dst, paint)
        }
        canvas.restore()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (if (glow) 2.4f else 1.1f) * d
        paint.color = Color.argb(if (glow) 245 else 150, 255, 255, 255)
        canvas.drawPath(clip, paint)
        paint.style = Paint.Style.FILL
    }
}

/**
 * Halo 风玻璃底栏底板：上沿在焦点图标上方隆起「驼峰」并跟随移动，
 * 停留约 3 秒收起（由 MainActivity 计时调 setHumpAmount）。
 */
class DockPlateView(context: Context) : FrameLayout(context) {

    var humpCenterX: Float = -1f
        set(value) { field = value; invalidate() }
    var bumpWidthPx: Float = 160f

    private var humpAmount: Float = 0f
    private var humpAnimator: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    init { setWillNotDraw(false) }

    fun setHumpAmount(target: Float, animate: Boolean = true) {
        if (!GlassStyle.fxEnabled) {
            humpAnimator?.cancel(); humpAmount = 0f; invalidate(); return
        }
        if (!animate) {
            humpAnimator?.cancel(); humpAmount = target; invalidate(); return
        }
        humpAnimator?.cancel()
        humpAnimator = ValueAnimator.ofFloat(humpAmount, target).apply {
            duration = 320
            interpolator = DecelerateInterpolator()
            addUpdateListener { humpAmount = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val d = resources.displayMetrics.density
        val left = 3f * d
        val right = width - 3f * d
        val bottom = height - 5f * d
        val baseTop = 24f * d
        val r = 34f * d
        val cx = if (humpCenterX < 0f) width / 2f else humpCenterX.coerceIn(left + r, right - r)
        val half = bumpWidthPx / 2f
        val rise = 19f * d * humpAmount

        path.reset()
        path.moveTo(left + r, baseTop)
        if (rise > 0.5f) {
            path.lineTo(maxOf(left + r, cx - half), baseTop)
            path.cubicTo(
                cx - half * 0.55f, baseTop - rise,
                cx + half * 0.55f, baseTop - rise,
                minOf(right - r, cx + half), baseTop
            )
        }
        path.lineTo(right - r, baseTop)
        path.arcTo(RectF(right - 2 * r, baseTop, right, baseTop + 2 * r), -90f, 90f)
        path.lineTo(right, bottom - r)
        path.arcTo(RectF(right - 2 * r, bottom - 2 * r, right, bottom), 0f, 90f)
        path.lineTo(left + r, bottom)
        path.arcTo(RectF(left, bottom - 2 * r, left + 2 * r, bottom), 90f, 90f)
        path.lineTo(left, baseTop + r)
        path.arcTo(RectF(left, baseTop, left + 2 * r, baseTop + 2 * r), 180f, 90f)
        path.close()

        // 底部阴影
        paint.color = Color.argb(70, 0, 0, 0)
        canvas.save(); canvas.translate(0f, 5f * d); canvas.drawPath(path, paint); canvas.restore()

        val a = GlassStyle.alphaFactor
        paint.shader = LinearGradient(
            0f, baseTop - rise, 0f, bottom,
            intArrayOf(
                Color.argb((118 * a).toInt(), 235, 248, 255),
                Color.argb((58 * a).toInt(), 190, 225, 245),
                Color.argb((86 * a).toInt(), 160, 210, 240)
            ),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawPath(path, paint)
        paint.shader = null

        // 顶部镜面高光带
        canvas.save()
        canvas.clipPath(path)
        paint.shader = LinearGradient(
            0f, baseTop - rise, 0f, baseTop + (bottom - baseTop) * 0.5f,
            intArrayOf(Color.argb((130 * a).toInt(), 255, 255, 255), Color.argb(0, 255, 255, 255)),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(left, baseTop - rise, right, bottom, paint)
        paint.shader = null
        canvas.restore()

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * d
        paint.color = Color.argb((190 * a).toInt().coerceAtMost(255), 255, 255, 255)
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
    }

    override fun onDetachedFromWindow() {
        humpAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}
