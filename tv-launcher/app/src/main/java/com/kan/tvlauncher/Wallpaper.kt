package com.kan.tvlauncher

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** 内置动态壁纸主题（Canvas 动画，零体积）。 */
data class BuiltinTheme(val name: String, val top: Int, val bottom: Int, val blobs: IntArray)

val BUILTIN_THEMES = listOf(
    BuiltinTheme("深海极光", Color.rgb(8, 24, 48), Color.rgb(6, 60, 66),
        intArrayOf(Color.rgb(40, 220, 190), Color.rgb(70, 140, 255), Color.rgb(150, 90, 255))),
    BuiltinTheme("落日熔金", Color.rgb(42, 16, 54), Color.rgb(120, 42, 40),
        intArrayOf(Color.rgb(255, 150, 70), Color.rgb(255, 90, 120), Color.rgb(255, 210, 110))),
    BuiltinTheme("青柠流光", Color.rgb(10, 38, 30), Color.rgb(16, 70, 60),
        intArrayOf(Color.rgb(150, 255, 140), Color.rgb(60, 230, 200), Color.rgb(240, 255, 150))),
    BuiltinTheme("星夜紫雾", Color.rgb(16, 12, 44), Color.rgb(52, 24, 84),
        intArrayOf(Color.rgb(170, 120, 255), Color.rgb(90, 160, 255), Color.rgb(255, 130, 200)))
)

const val WP_BUILTIN = "builtin"
const val WP_VIDEO = "video"
const val WP_IMAGE = "image"

/**
 * 壁纸层：内置 Canvas 动画 / 图片 Ken Burns / 视频静音循环（铺满裁切）。
 * 外层 inner 放大 1.07 倍供焦点视差平移；dim 压暗保证文字可读。
 */
class WallpaperView(context: Context) : FrameLayout(context) {

    var onVideoError: ((String) -> Unit)? = null

    private val inner = FrameLayout(context)
    private val builtinView = BuiltinView(context)
    private val imageView = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val surfaceView = SurfaceView(context)
    private val dimView = View(context)

    private var player: MediaPlayer? = null
    private var playerPath: String? = null
    private var surfaceReady = false
    private var currentType: String = WP_BUILTIN
    private var currentValue: String = "0"
    private var resumed = false
    private var kenBurns: android.animation.ObjectAnimator? = null

    init {
        inner.scaleX = 1.07f
        inner.scaleY = 1.07f
        addView(inner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        inner.addView(builtinView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        inner.addView(imageView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        inner.addView(surfaceView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        addView(dimView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        imageView.visibility = GONE
        surfaceView.visibility = GONE
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surfaceReady = true
                if (currentType == WP_VIDEO && resumed) startVideo()
            }
            override fun surfaceChanged(holder: SurfaceHolder, f: Int, w: Int, h: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                surfaceReady = false
                releasePlayer()
            }
        })
    }

    fun setDim(percent: Int) {
        val a = (percent.coerceIn(0, 80) * 255 / 100)
        dimView.setBackgroundColor(Color.argb(a, 4, 10, 20))
    }

    /** 焦点视差：背景轻微反向平移。 */
    fun setParallax(dx: Float, dy: Float) {
        inner.animate().translationX(dx).translationY(dy).setDuration(420).start()
    }

    fun apply(type: String, value: String) {
        currentType = type
        currentValue = value
        stopKenBurns()
        when (type) {
            WP_VIDEO -> {
                builtinView.stopAnim(); builtinView.visibility = GONE
                imageView.visibility = GONE
                surfaceView.visibility = VISIBLE
                // 换了另一段视频必须释放旧播放器，否则复用旧数据源新壁纸不生效
                if (player != null && playerPath != value) releasePlayer()
                if (resumed && surfaceReady) startVideo()
            }
            WP_IMAGE -> {
                releasePlayer()
                builtinView.stopAnim(); builtinView.visibility = GONE
                surfaceView.visibility = GONE
                if (loadImage(value)) {
                    imageView.visibility = VISIBLE
                    if (resumed) startKenBurns()
                } else {
                    fallbackBuiltin("图片壁纸打不开，已切回内置壁纸")
                }
            }
            else -> {
                releasePlayer()
                imageView.visibility = GONE
                surfaceView.visibility = GONE
                builtinView.visibility = VISIBLE
                builtinView.themeIndex = value.toIntOrNull()?.coerceIn(0, BUILTIN_THEMES.size - 1) ?: 0
                if (resumed) builtinView.startAnim()
            }
        }
    }

    fun onResume() {
        resumed = true
        when (currentType) {
            WP_VIDEO -> if (surfaceReady) startVideo()
            WP_IMAGE -> startKenBurns()
            else -> builtinView.startAnim()
        }
    }

    fun onPause() {
        resumed = false
        builtinView.stopAnim()
        stopKenBurns()
        try { player?.pause() } catch (_: Exception) {}
    }

    fun release() {
        onPause()
        releasePlayer()
    }

    private fun fallbackBuiltin(msg: String) {
        currentType = WP_BUILTIN
        currentValue = "0"
        releasePlayer()
        imageView.visibility = GONE
        surfaceView.visibility = GONE
        builtinView.visibility = VISIBLE
        builtinView.themeIndex = 0
        if (resumed) builtinView.startAnim()
        onVideoError?.invoke(msg)
    }

    private fun startVideo() {
        val file = File(currentValue)
        if (!file.exists()) {
            fallbackBuiltin("视频壁纸文件不见了，已切回内置壁纸")
            return
        }
        try {
            if (player == null) {
                playerPath = file.absolutePath
                player = MediaPlayer().apply {
                    setSurface(surfaceView.holder.surface)
                    setDataSource(file.absolutePath)
                    isLooping = true
                    setVolume(0f, 0f)
                    setOnPreparedListener { mp ->
                        fitSurface(mp.videoWidth, mp.videoHeight)
                        if (resumed) mp.start()
                    }
                    setOnErrorListener { _, what, extra ->
                        fallbackBuiltin("这段视频放不了（错误 $what/$extra），已切回内置壁纸。推荐 1080p H.264 MP4")
                        true
                    }
                    prepareAsync()
                }
            } else {
                player?.setSurface(surfaceView.holder.surface)
                player?.start()
            }
        } catch (e: Exception) {
            fallbackBuiltin("这段视频放不了（${e.message ?: "格式不支持"}），已切回内置壁纸。推荐 1080p H.264 MP4")
        }
    }

    /** centerCrop：Surface 按视频比例放大到铺满，超出部分裁掉。 */
    private fun fitSurface(vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0 || width == 0 || height == 0) return
        val scale = maxOf(width.toFloat() / vw, height.toFloat() / vh)
        val lp = surfaceView.layoutParams as LayoutParams
        lp.width = (vw * scale).toInt()
        lp.height = (vh * scale).toInt()
        lp.gravity = Gravity.CENTER
        surfaceView.layoutParams = lp
    }

    private fun releasePlayer() {
        try { player?.release() } catch (_: Exception) {}
        player = null
        playerPath = null
    }

    private fun loadImage(path: String): Boolean {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0) return false
            var sample = 1
            while (bounds.outWidth / sample > 1920 || bounds.outHeight / sample > 1920) sample *= 2
            val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return false
            imageView.setImageBitmap(bmp)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun startKenBurns() {
        stopKenBurns()
        imageView.scaleX = 1.02f; imageView.scaleY = 1.02f
        val anim = android.animation.ObjectAnimator.ofFloat(imageView, "scaleX", 1.02f, 1.14f)
        // scaleY 与平移用同一动画的 update 同步，避免多动画抢属性
        anim.duration = 36000
        anim.repeatCount = android.animation.ValueAnimator.INFINITE
        anim.repeatMode = android.animation.ValueAnimator.REVERSE
        anim.interpolator = android.view.animation.LinearInterpolator()
        anim.addUpdateListener {
            val s = it.animatedValue as Float
            imageView.scaleY = s
            val t = (s - 1.02f) / 0.12f
            imageView.translationX = -28f * t
            imageView.translationY = -14f * t
        }
        kenBurns = anim
        anim.start()
    }

    private fun stopKenBurns() {
        kenBurns?.cancel()
        kenBurns = null
    }
}

/** 内置壁纸：渐变底 + 缓慢漂移的光晕 + 极光波带，约 30fps。 */
class BuiltinView(context: Context) : View(context) {
    var themeIndex: Int = 0
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var startAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            handler.postDelayed(this, 33)
        }
    }

    fun startAnim() {
        if (running) return
        running = true
        if (startAt == 0L) startAt = System.currentTimeMillis()
        handler.post(tick)
    }

    fun stopAnim() {
        running = false
        handler.removeCallbacks(tick)
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val theme = BUILTIN_THEMES[themeIndex.coerceIn(0, BUILTIN_THEMES.size - 1)]
        val t = (System.currentTimeMillis() - startAt) / 1000.0

        paint.shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            theme.top, theme.bottom, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null

        // 漂移光晕
        for (i in theme.blobs.indices) {
            val phase = i * 2.1
            val cx = width * (0.5 + 0.34 * sin(t * 0.11 + phase)).toFloat()
            val cy = height * (0.5 + 0.30 * sin(t * 0.09 + phase * 1.7)).toFloat()
            val radius = width * (0.34f + 0.05f * sin(t * 0.13 + phase).toFloat())
            val color = theme.blobs[i]
            paint.shader = RadialGradient(
                cx, cy, radius,
                Color.argb(150, Color.red(color), Color.green(color), Color.blue(color)),
                Color.argb(0, Color.red(color), Color.green(color), Color.blue(color)),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, paint)
            paint.shader = null
        }

        // 极光波带（两条正弦带，半透明叠加）
        for (band in 0..1) {
            val color = theme.blobs[band % theme.blobs.size]
            paint.color = Color.argb(if (band == 0) 52 else 36,
                Color.red(color), Color.green(color), Color.blue(color))
            val path = Path()
            val baseY = height * (0.30f + band * 0.16f)
            path.moveTo(0f, height.toFloat())
            var x = 0f
            while (x <= width) {
                val y = baseY + (sin(x / width * PI * 2.2 + t * 0.35 + band * 1.9) * height * 0.07).toFloat()
                path.lineTo(x, y)
                x += width / 48f
            }
            path.lineTo(width.toFloat(), height.toFloat())
            path.close()
            canvas.drawPath(path, paint)
        }
    }
}

/** 从图标提取主色：降采样网格取样，跳过透明/近白/近黑/低饱和像素后加权平均。 */
fun extractDominantColor(bmp: android.graphics.Bitmap?): Int {
    if (bmp == null) return Color.rgb(40, 90, 160)
    var rSum = 0.0; var gSum = 0.0; var bSum = 0.0; var wSum = 0.0
    val stepX = maxOf(1, bmp.width / 16)
    val stepY = maxOf(1, bmp.height / 16)
    var y = stepY / 2
    while (y < bmp.height) {
        var x = stepX / 2
        while (x < bmp.width) {
            val c = bmp.getPixel(x, y)
            if (Color.alpha(c) > 160) {
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
                val sat = if (mx == 0) 0f else (mx - mn).toFloat() / mx
                if (mx in 36..248 && sat > 0.18f) {
                    val w = 0.4 + sat
                    rSum += r * w; gSum += g * w; bSum += b * w; wSum += w
                }
            }
            x += stepX
        }
        y += stepY
    }
    if (wSum == 0.0) return Color.rgb(40, 90, 160)
    return Color.rgb((rSum / wSum).toInt(), (gSum / wSum).toInt(), (bSum / wSum).toInt())
}

fun blendColor(a: Int, b: Int, t: Float): Int = Color.rgb(
    (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
    (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
    (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
)

/**
 * 神奇 App 壁纸：背景渐变配色随选中应用主色平滑过渡，
 * 右侧大尺寸柔和图标水印缓慢漂浮。只在可见时低频刷新。
 */
class MagicWallpaperView(context: Context) : View(context) {

    private var fromColor: Int = Color.rgb(30, 70, 130)
    private var toColor: Int = Color.rgb(30, 70, 130)
    private var icon: android.graphics.Bitmap? = null
    private var prevIcon: android.graphics.Bitmap? = null
    private var progress: Float = 1f
    private var animator: android.animation.ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    private var floating = false
    private var startAt = System.currentTimeMillis()

    private val floatTick = object : Runnable {
        override fun run() {
            if (!floating) return
            invalidate()
            handler.postDelayed(this, 50)
        }
    }

    fun startFloat() {
        if (floating) return
        floating = true
        handler.post(floatTick)
    }

    fun stopFloat() {
        floating = false
        handler.removeCallbacks(floatTick)
    }

    fun setApp(color: Int, bmp: android.graphics.Bitmap?) {
        if (color == toColor && bmp === icon) return
        fromColor = blendColor(fromColor, toColor, progress)
        toColor = color
        prevIcon = icon
        icon = bmp
        animator?.cancel()
        progress = 0f
        animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        invalidate()
    }

    private fun darken(c: Int, f: Float): Int = Color.rgb(
        (Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt()
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val cur = blendColor(fromColor, toColor, progress)
        paint.shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(darken(cur, 0.42f), darken(cur, 0.20f), Color.rgb(8, 12, 24)),
            floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null

        // 右侧主色光晕
        val t = (System.currentTimeMillis() - startAt) / 1000.0
        val gx = width * 0.76f
        val gy = height * (0.44f + 0.018f * sin(t * 0.5).toFloat())
        val gr = width * 0.34f
        paint.shader = RadialGradient(
            gx, gy, gr,
            Color.argb(120, Color.red(cur), Color.green(cur), Color.blue(cur)),
            Color.argb(0, Color.red(cur), Color.green(cur), Color.blue(cur)),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(gx, gy, gr, paint)
        paint.shader = null

        // 大图标水印（新旧交叉淡入）
        val size = height * 0.52f
        val left = gx - size / 2f
        val top = gy - size / 2f
        val dst = android.graphics.RectF(left, top, left + size, top + size)
        prevIcon?.let {
            paint.alpha = (80 * (1f - progress)).toInt()
            canvas.drawBitmap(it, null, dst, paint)
        }
        icon?.let {
            paint.alpha = (46 + 58 * progress).toInt()
            canvas.drawBitmap(it, null, dst, paint)
        }
        paint.alpha = 255
    }

    override fun onDetachedFromWindow() {
        stopFloat()
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}
