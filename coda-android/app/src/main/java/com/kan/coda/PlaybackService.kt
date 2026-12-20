package com.kan.coda

import android.content.Intent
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
                val url = Api.playUrl(song)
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
                    player.play()
                }
            } catch (e: Exception) {
                // 拿不到链接自动下一首，避免卡死
                runOnMain { playAt(i + 1) }
            }
        }.start()
    }

    private fun runOnMain(r: () -> Unit) =
        android.os.Handler(mainLooper).post(r)

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
