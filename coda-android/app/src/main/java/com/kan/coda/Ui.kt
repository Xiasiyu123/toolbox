package com.kan.coda

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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

object Ui {
    val BG = Color.parseColor("#F7F7F9")
    val CARD = Color.WHITE
    val TEXT = Color.parseColor("#1C1C1E")
    val SUB = Color.parseColor("#8E8E93")
    val ACCENT = Color.parseColor("#E8446B")

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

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

    fun loadCover(iv: ImageView, url: String) {
        iv.setImageDrawable(null)
        if (url.isEmpty()) return
        cache.get(url)?.let { iv.setImageBitmap(it); return }
        iv.tag = url
        thread {
            try {
                val bmp = URL(url).openStream().use { BitmapFactory.decodeStream(it) } ?: return@thread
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
