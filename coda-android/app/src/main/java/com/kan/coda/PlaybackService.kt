package com.kan.coda

import android.content.Intent
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** 播放队列（进程内共享，界面与服务共用） */
object Queue {
    @Volatile var songs: List<Song> = emptyList()
    @Volatile var index: Int = -1
    val current: Song? get() = songs.getOrNull(index)
}

/**
 * 后台播放：Media3 MediaSessionService（官方成熟写法），
 * 通知栏/锁屏控制由系统媒体通知提供，上一首/下一首用自定义按钮。
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var equalizer: Equalizer? = null
    private val fadeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private lateinit var player: ExoPlayer

    companion object {
        const val CMD_NEXT = "com.kan.coda.NEXT"
        const val CMD_PREV = "com.kan.coda.PREV"
    }

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        applyEq()
        startAutoMixMonitor()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) playAt(Queue.index + 1)
            }
        })
        session = MediaSession.Builder(this, player)
            .setCallback(object : MediaSession.Callback {
                override fun onCustomCommand(session: MediaSession,
                        controller: MediaSession.ControllerInfo,
                        customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                    when (customCommand.customAction) {
                        CMD_NEXT -> playAt(Queue.index + 1)
                        CMD_PREV -> playAt(Queue.index - 1)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            .setCustomLayout(listOf(
                CommandButton.Builder(CommandButton.ICON_PREVIOUS)
                    .setDisplayName("上一首")
                    .setSessionCommand(SessionCommand(CMD_PREV, Bundle.EMPTY)).build(),
                CommandButton.Builder(CommandButton.ICON_NEXT)
                    .setDisplayName("下一首")
                    .setSessionCommand(SessionCommand(CMD_NEXT, Bundle.EMPTY)).build()))
            .build()
    }

    fun playAt(i: Int) {
        val song = Queue.songs.getOrNull(i) ?: return
        Queue.index = i
        Store.addHistory(this, song)
        Thread {
            try {
                val cached = java.io.File(java.io.File(cacheDir, "music"),
                    "${song.source}-${song.id}.mp3")
                val url = if (cached.exists() && cached.length() > 100_000)
                    Uri.fromFile(cached).toString() else Api.playUrl(song)
                runOnMain {
                    val item = MediaItem.Builder()
                        .setUri(url)
                        .setMediaId(song.source + ":" + song.id)
                        .setMediaMetadata(MediaMetadata.Builder()
                            .setTitle(song.name).setArtist(song.artist)
                            .setAlbumTitle(song.album)
                            .setArtworkUri(if (song.cover.isNotEmpty()) Uri.parse(song.cover) else null)
                            .build())
                        .build()
                    player.setMediaItem(item)
                    player.prepare()
                    if (Store.bool(this, "automix")) {
                        player.volume = 0f
                        player.play()
                        fadeVolume(0f, 1f, Store.int(this, "automixSec", 3) * 1000L)
                    } else {
                        player.volume = 1f
                        player.play()
                    }
                    precacheNext(i)
                }
            } catch (e: Exception) {
                // 拿不到链接自动下一首，避免卡死
                runOnMain { playAt(i + 1) }
            }
        }.start()
    }

    /** AutoMix：接近曲尾淡出，下一首淡入（设置页开关/时长） */
    private fun fadeVolume(from: Float, to: Float, durationMs: Long) {
        val steps = 20
        for (step in 1..steps) {
            fadeHandler.postDelayed({
                player.volume = from + (to - from) * step / steps
            }, durationMs * step / steps)
        }
    }

    private fun startAutoMixMonitor() {
        fadeHandler.post(object : Runnable {
            override fun run() {
                try {
                    if (Store.bool(this@PlaybackService, "automix") && player.isPlaying &&
                        player.duration > 0) {
                        val remain = player.duration - player.currentPosition
                        val fadeMs = Store.int(this@PlaybackService, "automixSec", 3) * 1000L
                        if (remain in 1..fadeMs && player.volume > 0.05f)
                            player.volume = (remain.toFloat() / fadeMs).coerceIn(0f, 1f)
                    }
                } catch (e: Exception) { }
                fadeHandler.postDelayed(this, 500)
            }
        })
    }

    /** 专业音效：系统均衡器预设 + K 歌人声减弱（中频压低） */
    private fun applyEq() {
        try {
            equalizer?.release()
            if (!Store.bool(this, "eq", true)) return
            val eq = Equalizer(0, player.audioSessionId)
            eq.enabled = true
            val preset = Store.str(this, "eqPreset", "流行")
            val karaoke = Store.bool(this, "karaoke")
            val bands = eq.numberOfBands.toInt()
            for (b in 0 until bands) {
                val freq = eq.getCenterFreq(b.toShort()) / 1000 // Hz
                var level = when (preset) {
                    "低音增强" -> if (freq < 250) 600 else 0
                    "摇滚" -> if (freq < 250 || freq > 6000) 400 else -200
                    "古典" -> if (freq > 6000) 300 else 0
                    "人声" -> if (freq in 500..4000) 500 else -200
                    "平直" -> 0
                    else -> if (freq < 250 || freq > 6000) 300 else 100 // 流行
                }
                if (karaoke && freq in 300..3400) level -= 900
                val range = eq.bandLevelRange
                eq.setBandLevel(b.toShort(),
                    level.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
            }
            equalizer = eq
        } catch (e: Exception) { }
    }

    /** 预缓存下一首到 cache/music（设置页开关） */
    private fun precacheNext(i: Int) {
        if (!Store.bool(this, "precache", true)) return
        val next = Queue.songs.getOrNull(i + 1) ?: return
        Thread {
            try {
                val dir = java.io.File(cacheDir, "music"); dir.mkdirs()
                val out = java.io.File(dir, "${next.source}-${next.id}.mp3")
                if (out.exists() && out.length() > 100_000) return@Thread
                val url = Api.playUrl(next)
                java.net.URL(url).openStream().use { input ->
                    out.outputStream().use { input.copyTo(it) } }
            } catch (e: Exception) { }
        }.start()
    }

    private fun runOnMain(r: () -> Unit) =
        android.os.Handler(mainLooper).post(r)

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        equalizer?.release()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
