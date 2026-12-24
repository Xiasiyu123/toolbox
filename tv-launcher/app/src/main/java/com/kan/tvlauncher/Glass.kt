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
