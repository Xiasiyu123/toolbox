package com.kan.zhuigeman

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var tip: TextView
    private val pool = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var urls: List<String> = emptyList()
    private var urlIndex = 0
    private var epIndex = 0
    private var episodes: Array<String> = emptyArray()
    private var animeId = ""; private var name = ""; private var pic = ""; private var play = ""
    private var introSec = 0; private var outroSec = 0
    private var startMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        animeId = intent.getStringExtra("id") ?: ""
        name = intent.getStringExtra("name") ?: ""
        pic = intent.getStringExtra("pic") ?: ""
        play = intent.getStringExtra("play") ?: ""
        episodes = intent.getStringArrayExtra("episodes") ?: emptyArray()
        epIndex = intent.getIntExtra("epIndex", 0)
        introSec = intent.getIntExtra("introSec", 0)
        outroSec = intent.getIntExtra("outroSec", 0)
        startMs = intent.getLongExtra("resumeMs", 0)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val playerView = PlayerView(this).apply {
            // 控制器按钮不抢遥控器焦点，左右/OK 由 Activity 统一处理
            isFocusable = false; descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            useController = true; controllerShowTimeoutMs = 4000
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        root.addView(playerView)
        tip = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 18f
            setBackgroundColor(Color.parseColor("#88000000")); setPadding(28, 14, 28, 14)
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)
        }
        root.addView(tip)
        setContentView(root)

        val exo = ExoPlayer.Builder(this).build()
        player = exo; playerView.player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (urlIndex + 1 < urls.size) {
                    urlIndex++; showTip("换线路重试…"); startUrl(urls[urlIndex], exo.currentPosition)
                } else showTip("播放失败：${error.errorCodeName}，返回换一集或线路")
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) nextEpisode()
            }
        })
        loadEpisode(epIndex, startMs)
        handler.post(tick)
    }

    private fun showTip(s: String) { tip.text = s; tip.visibility = View.VISIBLE }
    private fun hideTip() { tip.visibility = View.GONE }

    private fun loadEpisode(index: Int, resumeMs: Long) {
        if (index !in episodes.indices) { showTip("没有下一集了"); return }
        epIndex = index; urlIndex = 0
        showTip("加载 ${episodes[index]} …")
        pool.execute {
            try {
                urls = Api.playUrls(animeId, play, episodes[index])
                runOnUiThread {
                    val seek = maxOf(resumeMs, introSec * 1000L)
                    startUrl(urls[0], seek); hideTip()
                    showTip("$name ${episodes[index]}"); handler.postDelayed({ hideTip() }, 2500)
                }
            } catch (e: Exception) {
                runOnUiThread { showTip("取播放地址失败：${e.message}") }
            }
        }
    }

    private fun startUrl(url: String, seekMs: Long) {
        val exo = player ?: return
        exo.setMediaItem(MediaItem.fromUri(Uri.parse(url)))
        exo.prepare()
        if (seekMs > 0) exo.seekTo(seekMs)
        exo.playWhenReady = true
    }

    private fun nextEpisode() {
        saveProgress()
        if (epIndex + 1 < episodes.size) loadEpisode(epIndex + 1, 0)
        else showTip("已是最后一集")
    }

    private fun saveProgress() {
        val exo = player ?: return
        if (epIndex in episodes.indices)
            Store.saveProgress(this, animeId, name, pic, play, epIndex,
                episodes[epIndex], exo.currentPosition)
    }

    private val tick = object : Runnable {
        override fun run() {
            val exo = player
            if (exo != null && exo.isPlaying) {
                saveProgress()
                val dur = exo.duration
                if (outroSec > 0 && dur > 0 && exo.currentPosition >= dur - outroSec * 1000L)
                    nextEpisode()
            }
            handler.postDelayed(this, 5000)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val exo = player ?: return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND ->
                { exo.seekTo((exo.currentPosition - 10000).coerceAtLeast(0)); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ->
                { exo.seekTo(exo.currentPosition + 10000); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE ->
                { if (exo.isPlaying) exo.pause() else exo.play(); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { nextEpisode(); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS ->
                { if (epIndex > 0) loadEpisode(epIndex - 1, 0); return true }
            KeyEvent.KEYCODE_MENU -> { nextEpisode(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() { super.onPause(); saveProgress(); player?.pause() }
    override fun onDestroy() {
        handler.removeCallbacks(tick); saveProgress(); player?.release(); player = null
        super.onDestroy()
    }
}
