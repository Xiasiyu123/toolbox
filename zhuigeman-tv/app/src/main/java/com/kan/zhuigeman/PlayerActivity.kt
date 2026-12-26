package com.kan.zhuigeman

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.PowerManager
import android.view.WindowManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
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
    private lateinit var infoBar: TextView
    private lateinit var skipPanel: LinearLayout
    private lateinit var skipLabel: TextView
    private val pool = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var urls: List<String> = emptyList()
    private var urlIndex = 0
    private var epIndex = 0
    private var episodes: Array<String> = emptyArray()
    private var animeId = ""; private var name = ""; private var pic = ""; private var play = ""
    private var introSec = 0; private var outroSec = 0
    private var startMs = 0L
    private var pendingSeekMs = 0L   // 本集待定位位置（续播/跳片头取大者）
    private var seekApplied = false
    private var outroFired = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var userPaused = false  // 用户主动暂停才允许息屏
    private var finished = false    // 播完无下一集才允许息屏
    private lateinit var controlBar: LinearLayout
    private lateinit var playBtn: Button
    private lateinit var seekBar: ProgressBar
    private lateinit var timeLabel: TextView
    private val hideBar = Runnable { controlBar.visibility = View.GONE }

    // 播放全程不息屏（含取地址/缓冲/切集的 IDLE、ENDED 间隙，旧版在这些状态释放致雷鸟屏保介入）：
    // 只要不是用户主动暂停、没播完，就保持 FLAG_KEEP_SCREEN_ON + decorView.keepScreenOn + WakeLock；
    // tick 每秒重申，防固件清标志。暂停/播完/退出释放。
    private fun updateKeepScreenOn() {
        val active = !userPaused && !finished
        if (active) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.decorView.keepScreenOn = true
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                @Suppress("DEPRECATION")
                wakeLock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE,
                    "zhuigeman:player").apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld != true) wakeLock?.acquire(4 * 60 * 60 * 1000L)
            try { (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .userActivity(System.currentTimeMillis(), false) } catch (e: Exception) {}
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.decorView.keepScreenOn = false
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        animeId = intent.getStringExtra("id") ?: ""
        name = intent.getStringExtra("name") ?: ""
        pic = intent.getStringExtra("pic") ?: ""
        play = intent.getStringExtra("play") ?: ""
        episodes = intent.getStringArrayExtra("episodes") ?: emptyArray()
        epIndex = intent.getIntExtra("epIndex", 0)
        val (i, o) = Store.skip(this, animeId); introSec = i; outroSec = o
        startMs = intent.getLongExtra("resumeMs", 0)
        if (startMs <= 0) startMs = Store.epResumeMs(this, animeId, play, epIndex)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val playerView = PlayerView(this).apply {
            // 控制器按钮不抢遥控器焦点，左右/OK 由 Activity 统一处理
            isFocusable = false; descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            // 不用 Media3 自带控件：其按钮不可聚焦、遥控选不到下一集；改自有控件栏
            useController = false
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        root.addView(playerView)
        // 左上角信息条：剧名集数 + 片头/片尾当前设置（播放页常显，设置面板打开时同步刷新）
        infoBar = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 16f
            setBackgroundColor(Color.parseColor("#88000000")); setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
                .apply { leftMargin = dp(20); topMargin = dp(16) }
        }
        root.addView(infoBar)
        tip = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 18f
            setBackgroundColor(Color.parseColor("#88000000")); setPadding(28, 14, 28, 14)
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)
        }
        root.addView(tip)
        skipPanel = buildSkipPanel()
        root.addView(skipPanel)
        controlBar = buildControlBar()
        root.addView(controlBar)
        setContentView(root)

        val exo = ExoPlayer.Builder(this).build()
        player = exo; playerView.player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) =
                updateKeepScreenOn()
            override fun onPlayerError(error: PlaybackException) {
                if (urlIndex + 1 < urls.size) {
                    urlIndex++; showTip("换线路重试…"); startUrl(urls[urlIndex], exo.currentPosition)
                } else showTip("播放失败：${error.errorCodeName}，返回换一集或线路")
            }
            override fun onPlaybackStateChanged(state: Int) {
                updateKeepScreenOn()
                if (state == Player.STATE_READY && !seekApplied) {
                    seekApplied = true
                    val dur = exo.duration
                    // 续播位置已接近片尾（看完了）则从片头结束点重播
                    val nearEnd = dur > 0 && (dur - pendingSeekMs < 30000 ||
                        pendingSeekMs > dur * 95 / 100)
                    val target = if (nearEnd) introSec * 1000L else pendingSeekMs
                    if (target > 0 && exo.currentPosition < target - 1000) exo.seekTo(target)
                    if (pendingSeekMs > introSec * 1000L && !nearEnd)
                        flashTip("已续播到 ${Store.fmtMs(pendingSeekMs)}")
                    else if (introSec > 0) flashTip("已跳过片头（${introSec}秒）")
                }
                if (state == Player.STATE_ENDED) nextEpisode()
            }
        })
        updateKeepScreenOn()
        loadEpisode(epIndex, startMs)
        handler.post(tick)
    }

    private fun refreshInfo() {
        val ep = episodes.getOrNull(epIndex) ?: ""
        infoBar.text = "$name $ep　片头${introSec}s · 片尾${outroSec}s"
        if (::skipLabel.isInitialized)
            skipLabel.text = "跳过片头：播到 ${introSec}秒处开始　·　跳过片尾：最后 ${outroSec}秒自动下一集（按剧记忆）"
    }

    private fun panelBtn(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text; textSize = 16f; setTextColor(Color.WHITE)
        isFocusable = true
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#3a3a4a")); cornerRadius = dp(10).toFloat()
        }
        setOnFocusChangeListener { v, has ->
            (v.background as GradientDrawable).setColor(
                Color.parseColor(if (has) "#ff5a3c" else "#3a3a4a"))
            v.scaleX = if (has) 1.12f else 1f; v.scaleY = if (has) 1.12f else 1f
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, dp(48)).apply { rightMargin = dp(10) }
    }


    private fun ctrlBtn(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text; textSize = 20f; setTextColor(Color.WHITE)
        isFocusable = true; isFocusableInTouchMode = false
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#3a3a4a")); cornerRadius = dp(12).toFloat()
        }
        setOnFocusChangeListener { v, has ->
            (v.background as GradientDrawable).setColor(
                Color.parseColor(if (has) "#ff5a3c" else "#3a3a4a"))
            v.scaleX = if (has) 1.15f else 1f; v.scaleY = if (has) 1.15f else 1f
            if (has) pokeBar()
        }
        setOnClickListener { onClick(); pokeBar() }
        layoutParams = LinearLayout.LayoutParams(-2, dp(56)).apply { rightMargin = dp(12) }
    }

    private fun buildControlBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setBackgroundColor(Color.parseColor("#991d1d28"))
            setPadding(dp(28), dp(16), dp(28), dp(16))
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL
        }
        row.addView(ctrlBtn("⏮") { prevEpisode() })
        row.addView(ctrlBtn("⏪10") {
            player?.let { it.seekTo((it.currentPosition - 10000).coerceAtLeast(0)); saveProgress() } })
        playBtn = ctrlBtn("⏸") { togglePlay() }
        row.addView(playBtn)
        row.addView(ctrlBtn("10⏩") {
            player?.let { it.seekTo(it.currentPosition + 10000); saveProgress() } })
        row.addView(ctrlBtn("⏭") { nextEpisode() })
        row.addView(ctrlBtn("跳过") { hideControlBar(); toggleSkipPanel(true) })
        bar.addView(row)
        // 片头片尾快捷行整合进控件栏（上下键换行，详细设置点「跳过」或菜单键）
        val skipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) } }
        fun saveSkip() { Store.saveSkip(this, animeId, introSec, outroSec); refreshInfo(); flashTip("片头${introSec}s · 片尾${outroSec}s") }
        skipRow.addView(ctrlBtn("片头-10") { introSec = (introSec - 10).coerceIn(0, 600); saveSkip() })
        skipRow.addView(ctrlBtn("片头+10") { introSec = (introSec + 10).coerceIn(0, 600); saveSkip() })
        skipRow.addView(ctrlBtn("片尾-10") { outroSec = (outroSec - 10).coerceIn(0, 600); saveSkip() })
        skipRow.addView(ctrlBtn("片尾+10") { outroSec = (outroSec + 10).coerceIn(0, 600); saveSkip() })
        bar.addView(skipRow)
        seekBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; isFocusable = false
            layoutParams = LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(12) }
        }
        bar.addView(seekBar)
        timeLabel = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        }
        bar.addView(timeLabel)
        return bar
    }

    private fun pokeBar() {
        handler.removeCallbacks(hideBar); handler.postDelayed(hideBar, 5000)
    }
    private fun showControlBar() {
        controlBar.visibility = View.VISIBLE; refreshBar(); playBtn.requestFocus(); pokeBar()
    }
    private fun hideControlBar() {
        handler.removeCallbacks(hideBar); controlBar.visibility = View.GONE
    }
    private fun refreshBar() {
        val exo = player ?: return
        playBtn.text = if (exo.isPlaying) "⏸" else "▶"
        val dur = exo.duration
        seekBar.progress = if (dur > 0) (exo.currentPosition * 1000 / dur).toInt() else 0
        timeLabel.text = "${Store.fmtMs(exo.currentPosition)} / ${Store.fmtMs(if (dur > 0) dur else 0)}" +
            "　左右选 · 上下换行 · OK 执行 · 返回隐藏"
    }
    private fun togglePlay() {
        val exo = player ?: return
        if (exo.isPlaying) { exo.pause(); userPaused = true; saveProgress(commit = true) }
        else { exo.play(); userPaused = false }
        updateKeepScreenOn(); refreshBar()
    }
    private fun prevEpisode() {
        saveProgress(commit = true)
        if (epIndex > 0) loadEpisode(epIndex - 1, 0) else showTip("已是第一集")
    }

    private fun buildSkipPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setBackgroundColor(Color.parseColor("#e61d1d28"))
            setPadding(dp(28), dp(20), dp(28), dp(20))
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = dp(48) }
        }
        skipLabel = TextView(this).apply { setTextColor(Color.WHITE); textSize = 17f }
        panel.addView(skipLabel)
        fun save() { Store.saveSkip(this, animeId, introSec, outroSec); refreshInfo() }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(panelBtn("片头设为当前") {
            introSec = ((player?.currentPosition ?: 0) / 1000).toInt().coerceIn(0, 600); save()
            flashTip("片头结束点已设为 ${introSec}秒")
        })
        row1.addView(panelBtn("片头-10") { introSec = (introSec - 10).coerceIn(0, 600); save() })
        row1.addView(panelBtn("片头+10") { introSec = (introSec + 10).coerceIn(0, 600); save() })
        row1.addView(panelBtn("片头清零") { introSec = 0; save() })
        panel.addView(row1)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(panelBtn("片尾设为剩余") {
            val exo = player
            if (exo != null && exo.duration > 0) {
                outroSec = ((exo.duration - exo.currentPosition) / 1000).toInt().coerceIn(0, 600)
                save(); flashTip("片尾已设为最后 ${outroSec}秒")
            }
        })
        row2.addView(panelBtn("片尾-10") { outroSec = (outroSec - 10).coerceIn(0, 600); save() })
        row2.addView(panelBtn("片尾+10") { outroSec = (outroSec + 10).coerceIn(0, 600); save() })
        row2.addView(panelBtn("片尾清零") { outroSec = 0; save() })
        row2.addView(panelBtn("关闭") { toggleSkipPanel(false) })
        panel.addView(row2)
        return panel
    }

    private fun toggleSkipPanel(show: Boolean) {
        skipPanel.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            refreshInfo()
            (skipPanel.getChildAt(1) as LinearLayout).getChildAt(0).requestFocus()
        }
    }

    private fun showTip(s: String) { tip.text = s; tip.visibility = View.VISIBLE }
    private fun hideTip() { tip.visibility = View.GONE }
    private fun flashTip(s: String) {
        showTip(s); handler.postDelayed({ hideTip() }, 2500)
    }

    private fun loadEpisode(index: Int, resumeMs: Long) {
        if (index !in episodes.indices) { showTip("没有下一集了"); return }
        epIndex = index; urlIndex = 0; seekApplied = false; outroFired = false
        finished = false; userPaused = false; updateKeepScreenOn()
        // 续播位置：传入优先，否则查本集已存进度；与跳片头取大者
        val saved = if (resumeMs > 0) resumeMs else Store.epResumeMs(this, animeId, play, index)
        pendingSeekMs = maxOf(saved, introSec * 1000L)
        refreshInfo()
        showTip("加载 ${episodes[index]} …")
        pool.execute {
            try {
                urls = Api.playUrls(animeId, play, episodes[index])
                runOnUiThread { startUrl(urls[0], pendingSeekMs); hideTip() }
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
        saveProgress(commit = true)
        if (epIndex + 1 < episodes.size) loadEpisode(epIndex + 1, 0)
        else { finished = true; updateKeepScreenOn(); showTip("已是最后一集") }
    }

    private fun saveProgress(commit: Boolean = false) {
        val exo = player ?: return
        if (epIndex in episodes.indices && exo.currentPosition > 0)
            Store.saveProgress(this, animeId, name, pic, play, epIndex,
                episodes[epIndex], exo.currentPosition,
                if (exo.duration > 0) exo.duration else 0, commit)
    }

    private var tickCount = 0
    private val tick = object : Runnable {
        override fun run() {
            tickCount++
            val exo = player
            if (exo != null && exo.isPlaying) {
                if (tickCount % 3 == 0) saveProgress()
                val dur = exo.duration
                if (!outroFired && outroSec > 0 && dur > 0 &&
                    exo.currentPosition >= dur - outroSec * 1000L) {
                    outroFired = true
                    flashTip("跳过片尾，下一集")
                    handler.postDelayed({ nextEpisode() }, 800)
                }
            }
            updateKeepScreenOn() // 每秒重申防息屏，挡电视屏保
            if (::controlBar.isInitialized && controlBar.visibility == View.VISIBLE) refreshBar()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val exo = player ?: return super.onKeyDown(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            toggleSkipPanel(skipPanel.visibility != View.VISIBLE); return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && skipPanel.visibility == View.VISIBLE) {
            toggleSkipPanel(false); return true
        }
        // 设置面板打开时方向键/OK 交给按钮焦点，不拦截
        if (skipPanel.visibility == View.VISIBLE) return super.onKeyDown(keyCode, event)
        // 控件栏可见：左右移焦点、OK 执行按钮、上下/返回隐藏；媒体键仍直达
        if (controlBar.visibility == View.VISIBLE) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    pokeBar(); return super.onKeyDown(keyCode, event) }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    pokeBar(); return super.onKeyDown(keyCode, event) }
                KeyEvent.KEYCODE_BACK -> { hideControlBar(); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> { nextEpisode(); pokeBar(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { prevEpisode(); pokeBar(); return true }
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN ->
                { showControlBar(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND ->
                { exo.seekTo((exo.currentPosition - 10000).coerceAtLeast(0)); saveProgress(); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ->
                { exo.seekTo(exo.currentPosition + 10000); saveProgress(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE ->
                { togglePlay(); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { nextEpisode(); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { prevEpisode(); return true }
            KeyEvent.KEYCODE_BACK -> { saveProgress(commit = true) } // 交给系统退出
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        super.onPause(); saveProgress(commit = true); player?.pause()
        userPaused = true; updateKeepScreenOn()
    }
    override fun onResume() { super.onResume(); updateKeepScreenOn() }
    override fun onDestroy() {
        handler.removeCallbacks(tick); saveProgress(commit = true)
        finished = true; player?.release(); player = null; updateKeepScreenOn(); wakeLock = null
        super.onDestroy()
    }
}
