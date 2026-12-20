package com.kan.coda

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.net.URL
import kotlin.concurrent.thread

/**
 * iOS 玻璃质感：彩色渐变背景 + 半透明毛玻璃卡片（高光描边）。
 * API 31+ 对玻璃层加 RenderEffect 模糊，低版本半透明降级。
 */
object Ui {
    var dark = false
    val TEXT get() = if (dark) Color.WHITE else Color.parseColor("#1C1C1E")
    val SUB get() = if (dark) Color.argb(200, 235, 235, 245) else Color.parseColor("#6E6E73")
    val ACCENT = Color.parseColor("#E8446B")
    // 兼容旧引用
    val BG get() = if (dark) Color.parseColor("#14141F") else Color.parseColor("#F2F2F7")
    val CARD get() = glassColor()

    fun init(c: Context) { dark = Store.dark(c) }

    private fun glassColor() =
        if (dark) Color.argb(70, 255, 255, 255) else Color.argb(150, 255, 255, 255)

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    /** 彩色渐变背景（玻璃需要有色彩透出） */
    fun gradientBg(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if (dark) intArrayOf(
            Color.parseColor("#1B1035"), Color.parseColor("#3B1454"),
            Color.parseColor("#0E2A4A"), Color.parseColor("#101018"))
        else intArrayOf(
            Color.parseColor("#FFE3EC"), Color.parseColor("#E3ECFF"),
            Color.parseColor("#DFF7EE"), Color.parseColor("#FFF3E0")))

    /** 毛玻璃卡片：半透明填充 + 顶部高光描边 */
    fun glass(c: Context, radiusDp: Int = 18): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(c, radiusDp).toFloat()
        setColor(glassColor())
        setStroke(dp(c, 1).coerceAtLeast(1),
            if (dark) Color.argb(90, 255, 255, 255) else Color.argb(200, 255, 255, 255))
    }

    /** API31+ 给玻璃容器加模糊（低版本保持半透明） */
    fun blur(v: View) {
        if (Build.VERSION.SDK_INT >= 31) {
            v.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                24f, 24f, android.graphics.Shader.TileMode.CLAMP))
        }
    }

    fun rounded(color: Int, radiusDp: Int, c: Context) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(c, radiusDp).toFloat()
    }

    fun text(c: Context, s: String, size: Float, color: Int = TEXT, bold: Boolean = false) =
        TextView(c).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }

    fun row(c: Context) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    }
    fun col(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    private val cache = LruCache<String, Bitmap>(60)
    private val main = Handler(Looper.getMainLooper())

    fun loadCover(iv: ImageView, rawUrl: String) {
        val url = Api.coverUrl(rawUrl)
        iv.setImageDrawable(null)
        if (url.isEmpty()) return
        cache.get(url)?.let { iv.setImageBitmap(it); return }
        iv.tag = url
        thread {
            try {
                // 磁盘缓存 + 带请求头（封面 CDN 防盗链）+ 降采样，滑动不卡
                val dir = java.io.File(iv.context.cacheDir, "covers").apply { mkdirs() }
                val file = java.io.File(dir, url.hashCode().toString() + ".img")
                val bytes = if (file.exists() && file.length() > 1000) file.readBytes() else {
                    val c = URL(url).openConnection() as java.net.HttpURLConnection
                    c.connectTimeout = 8000; c.readTimeout = 8000
                    c.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
                    c.setRequestProperty("Referer", when {
                        url.contains("126.net") -> "https://music.163.com"
                        url.contains("gtimg") || url.contains("qq.com") -> "https://y.qq.com/"
                        else -> "https://www.kuwo.cn/" })
                    val b = c.inputStream.use { it.readBytes() }
                    c.disconnect()
                    try { file.writeBytes(b) } catch (e: Exception) { }
                    b
                }
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                var sample = 1
                while (opts.outWidth / sample > 600 || opts.outHeight / sample > 600) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@thread
                cache.put(url, bmp)
                main.post { if (iv.tag == url) iv.setImageBitmap(bmp) }
            } catch (e: Exception) { }
        }
    }

    fun fmt(ms: Long): String {
        if (ms < 0) return "0:00"
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}
