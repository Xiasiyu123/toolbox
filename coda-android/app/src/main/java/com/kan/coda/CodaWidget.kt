package com.kan.coda

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.RemoteViews
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import java.io.File
import kotlin.concurrent.thread

/**
 * 桌面小组件 4x2 播放卡（灵感来自松果 SONG 的桌面组件，自己实现）：
 * 封面/歌名/播放暂停/下一首，点击进 App；播放状态由 PlaybackService 同步。
 * 状态落盘 prefs，进程被杀后小组件仍显示上次歌曲。
 */
object CodaWidgetState {
    private fun prefs(c: Context) = c.getSharedPreferences("coda", Context.MODE_PRIVATE)

    fun save(c: Context, song: Song?, playing: Boolean) {
        prefs(c).edit()
            .putString("widget.title", song?.name ?: "Coda")
            .putString("widget.artist", song?.artist ?: "点按打开，播放后在这里控制")
            .putString("widget.cover", song?.cover ?: "")
            .putBoolean("widget.playing", playing)
            .apply()
        updateAll(c)
    }

    fun updateAll(c: Context) {
        val mgr = AppWidgetManager.getInstance(c)
        val ids = mgr.getAppWidgetIds(ComponentName(c, CodaWidgetProvider::class.java))
        if (ids.isEmpty()) return
        val p = prefs(c)
        val coverUrl = Api.coverUrl(p.getString("widget.cover", "") ?: "")
        thread {
            var bmp: android.graphics.Bitmap? = null
            if (coverUrl.isNotEmpty()) try {
                val file = File(File(c.cacheDir, "covers").apply { mkdirs() },
                    coverUrl.hashCode().toString() + ".img")
                val bytes = if (file.exists() && file.length() > 1000) file.readBytes() else {
                    val conn = java.net.URL(coverUrl).openConnection()
                        as java.net.HttpURLConnection
                    conn.connectTimeout = 8000; conn.readTimeout = 8000
                    conn.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
                    val b = conn.inputStream.use { it.readBytes() }
                    conn.disconnect()
                    try { file.writeBytes(b) } catch (e: Exception) { }
                    b
                }
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                var sample = 1
                while (opts.outWidth / sample > 300 || opts.outHeight / sample > 300) sample *= 2
                bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample })
            } catch (e: Exception) { }
            val views = RemoteViews(c.packageName, R.layout.widget_coda)
            views.setTextViewText(R.id.widget_title, p.getString("widget.title", "Coda"))
            views.setTextViewText(R.id.widget_artist,
                p.getString("widget.artist", "点按打开，播放后在这里控制"))
            views.setTextViewText(R.id.widget_play,
                if (p.getBoolean("widget.playing", false)) "⏸" else "▶")
            if (bmp != null) views.setImageViewBitmap(R.id.widget_cover, bmp)
            val open = PendingIntent.getActivity(c, 0,
                Intent(c, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_root, open)
            views.setOnClickPendingIntent(R.id.widget_cover, open)
            fun action(code: Int, act: String) = PendingIntent.getBroadcast(c, code,
                Intent(c, CodaWidgetProvider::class.java).setAction(act),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_play,
                action(1, CodaWidgetProvider.ACTION_TOGGLE))
            views.setOnClickPendingIntent(R.id.widget_next,
                action(2, CodaWidgetProvider.ACTION_NEXT))
            ids.forEach { mgr.updateAppWidget(it, views) }
        }
    }
}

class CodaWidgetProvider : AppWidgetProvider() {
    companion object {
        const val ACTION_TOGGLE = "com.kan.coda.WIDGET_TOGGLE"
        const val ACTION_NEXT = "com.kan.coda.WIDGET_NEXT"
    }

    override fun onUpdate(c: Context, mgr: AppWidgetManager, ids: IntArray) {
        CodaWidgetState.updateAll(c)
    }

    override fun onReceive(c: Context, intent: Intent) {
        super.onReceive(c, intent)
        if (intent.action != ACTION_TOGGLE && intent.action != ACTION_NEXT) return
        val pending = goAsync()
        // 冷启动：队列为空时用最近播放续播
        if (Queue.songs.isEmpty()) {
            val history = Store.history(c)
            if (history.isNotEmpty()) { Queue.songs = history; Queue.index = -1 }
        }
        if (Queue.songs.isEmpty()) {
            c.startActivity(Intent(c, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            pending.finish(); return
        }
        Api.appContext = c.applicationContext
        val token = SessionToken(c, ComponentName(c, PlaybackService::class.java))
        val future = MediaController.Builder(c, token).buildAsync()
        future.addListener({
            try {
                val controller = future.get()
                when (intent.action) {
                    ACTION_NEXT -> controller.sendCustomCommand(
                        SessionCommand(PlaybackService.CMD_NEXT, Bundle.EMPTY), Bundle.EMPTY)
                    else -> if (controller.isPlaying) controller.pause()
                        else if (Queue.current == null) controller.sendCustomCommand(
                            SessionCommand(PlaybackService.CMD_NEXT, Bundle.EMPTY), Bundle.EMPTY)
                        else controller.play()
                }
                // 状态同步由 PlaybackService 的监听器落盘刷新；这里稍等再兜底刷新
                thread { Thread.sleep(800); CodaWidgetState.updateAll(c) }
            } catch (e: Exception) { }
            pending.finish()
        }, MoreExecutors.directExecutor())
    }
}
