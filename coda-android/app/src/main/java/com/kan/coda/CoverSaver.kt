package com.kan.coda

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 保存高清封面到相册 Pictures/Coda（灵感来自松果 SONG 的保存封面，自己实现）。
 * 尽量取大图：网易云 param 放大、QQ 封面尺寸段放大，其余用原图地址。
 */
object CoverSaver {
    fun hiResUrl(raw: String): String {
        var u = Api.coverUrl(raw)
        u = u.replace("param=300y300", "param=1000y1000")
        u = u.replace(Regex("T002R\\d+x\\d+"), "T002R800x800")
        return u
    }

    fun save(c: Context, song: Song, done: (Boolean, String) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        if (song.cover.isEmpty()) { done(false, "这首歌没有封面"); return }
        thread {
            try {
                val url = hiResUrl(song.cover)
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000; conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
                conn.setRequestProperty("Referer", when {
                    url.contains("126.net") -> "https://music.163.com"
                    url.contains("gtimg") || url.contains("qq.com") -> "https://y.qq.com/"
                    else -> "https://www.kuwo.cn/" })
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: throw Exception("封面图片解析失败")
                val name = "Coda-" + (song.name + "-" + song.artist)
                    .replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60) + ".jpg"
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH,
                            Environment.DIRECTORY_PICTURES + "/Coda")
                    }
                    val uri = c.contentResolver.insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw Exception("相册写入失败")
                    c.contentResolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out)
                    } ?: throw Exception("相册写入失败")
                } else {
                    @Suppress("DEPRECATION")
                    val dir = File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_PICTURES), "Coda").apply { mkdirs() }
                    val file = File(dir, name)
                    file.outputStream().use { out ->
                        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out) }
                    android.media.MediaScannerConnection.scanFile(
                        c, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
                }
                main.post { done(true, "封面已保存到相册 Pictures/Coda") }
            } catch (e: Exception) {
                main.post { done(false, "保存封面失败：${e.message}") }
            }
        }
    }
}
