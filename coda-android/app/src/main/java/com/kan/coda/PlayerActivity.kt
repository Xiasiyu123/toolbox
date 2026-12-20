package com.kan.coda

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlin.concurrent.thread

/**
 * iOS 播放页：大封面阴影、歌名歌手、歌词舞台、细进度条两端时间、
 * 玻璃功能栏（喜欢/下载/队列/定时/分享），SF 风格图标。
 */
class PlayerActivity : Activity() {
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())
    private lateinit var cover: ImageView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var lyricBox: LinearLayout
    private lateinit var lyricScroll: ScrollView
    private lateinit var seek: SeekBar
    private lateinit var elapsedLabel: TextView
    private lateinit var remainLabel: TextView
    private lateinit var playHolder: FrameLayout
    private lateinit var heart: IconView
    private var lyrics: List<Pair<Long, String>> = emptyList()
    private var lyricViews: List<TextView> = emptyList()
    private var currentLine = -1
    private var shownSongId = ""
    private var seeking = false
    private var sleepAt = 0L

    private val ticker = object : Runnable {
        override fun run() { updateProgress(); main.postDelayed(this, 500) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        Api.appContext = applicationContext
        val root = Ui.col(this).apply { background = Ui.gradientBg()
            setPadding(Ui.dp(this@PlayerActivity, 28), Ui.dp(this@PlayerActivity, 48),
                Ui.dp(this@PlayerActivity, 28), Ui.dp(this@PlayerActivity, 30)) }
        root.addView(Ui.text(this, "⌄", 30f, Ui.SUB, true).apply {
            gravity = Gravity.CENTER; setOnClickListener { finish() } })

        cover = ImageView(this).apply {
            val size = (resources.displayMetrics.widthPixels * 0.78).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                gravity = Gravity.CENTER_HORIZONTAL; topMargin = Ui.dp(this@PlayerActivity, 14) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.rounded(Color.parseColor("#E5E5EA"), 14, this@PlayerActivity)
            clipToOutline = true
            elevation = Ui.dp(this@PlayerActivity, 18).toFloat()
        }
        root.addView(cover)

        val titleRow = Ui.row(this).apply { layoutParams = LinearLayout.LayoutParams(-1, -2)
            .apply { topMargin = Ui.dp(this@PlayerActivity, 22) } }
        val tt = Ui.col(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        title = Ui.text(this, "", 22f, Ui.TEXT, true)
        artist = Ui.text(this, "", 17f, Ui.SUB)
        tt.addView(title); tt.addView(artist)
        heart = IconView(this, "heart", Ui.SUB).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@PlayerActivity, 40), Ui.dp(this@PlayerActivity, 40))
            setPadding(Ui.dp(this@PlayerActivity, 8), Ui.dp(this@PlayerActivity, 8),
                Ui.dp(this@PlayerActivity, 8), Ui.dp(this@PlayerActivity, 8))
            background = Ui.rounded(Ui.FILL, 20, this@PlayerActivity)
            setOnClickListener {
                val s = Queue.current ?: return@setOnClickListener
                val fav = Store.toggleFavorite(this@PlayerActivity, s)
                setColor(if (fav) Ui.ACCENT else Ui.SUB)
            }
        }
        titleRow.addView(tt); titleRow.addView(heart)
        root.addView(titleRow)

        // 歌词舞台
        lyricScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                .apply { topMargin = Ui.dp(this@PlayerActivity, 14) }
            isVerticalScrollBarEnabled = false
        }
        lyricBox = Ui.col(this)
        lyricScroll.addView(lyricBox)
        root.addView(lyricScroll)

        // 进度：细条 + 两端时间（iOS 样式）
        seek = SeekBar(this).apply {
            max = 1000
            progressDrawable = android.graphics.drawable.LayerDrawable(arrayOf(
                Ui.rounded(Ui.FILL, 3, this@PlayerActivity),
                android.graphics.drawable.ClipDrawable(
                    Ui.rounded(Ui.SUB, 3, this@PlayerActivity), Gravity.START,
                    android.graphics.drawable.ClipDrawable.HORIZONTAL)))
            thumb = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Ui.SUB); setSize(Ui.dp(this@PlayerActivity, 10), Ui.dp(this@PlayerActivity, 10)) }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) controller?.let {
                        if (it.duration > 0) it.seekTo(it.duration * p / 1000) } }
                override fun onStartTrackingTouch(sb: SeekBar?) { seeking = true }
                override fun onStopTrackingTouch(sb: SeekBar?) { seeking = false }
            })
        }
        root.addView(seek)
        val times = Ui.row(this)
        elapsedLabel = Ui.text(this, "0:00", 12f, Ui.SUB)
        remainLabel = Ui.text(this, "-0:00", 12f, Ui.SUB).apply { gravity = Gravity.END }
        times.addView(elapsedLabel.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        times.addView(remainLabel)
        root.addView(times)

        // 主控制
        val controls = Ui.row(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@PlayerActivity, 14), 0, Ui.dp(this@PlayerActivity, 8)) }
        fun ctrl(icon: String, size: Int, onClick: () -> Unit) = IconView(this, icon, Ui.TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@PlayerActivity, size), Ui.dp(this@PlayerActivity, size))
                .apply { leftMargin = Ui.dp(this@PlayerActivity, 22); rightMargin = Ui.dp(this@PlayerActivity, 22) }
            setPadding(Ui.dp(this@PlayerActivity, 8), Ui.dp(this@PlayerActivity, 8),
                Ui.dp(this@PlayerActivity, 8), Ui.dp(this@PlayerActivity, 8))
            setOnClickListener { onClick() }
        }
        controls.addView(ctrl("prev", 52) { sendCmd(PlaybackService.CMD_PREV) })
        playHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@PlayerActivity, 72), Ui.dp(this@PlayerActivity, 72))
                .apply { leftMargin = Ui.dp(this@PlayerActivity, 14); rightMargin = Ui.dp(this@PlayerActivity, 14) }
        }
        controls.addView(playHolder)
        controls.addView(ctrl("next", 52) { sendCmd(PlaybackService.CMD_NEXT) })
        root.addView(controls)

        // 玻璃功能栏：下载 / 队列 / 定时 / 分享
        val bar = Ui.row(this).apply {
            background = Ui.liquidGlass(this@PlayerActivity, 26)
            elevation = Ui.dp(this@PlayerActivity, 8).toFloat()
            gravity = Gravity.CENTER
            setPadding(Ui.dp(this@PlayerActivity, 18), Ui.dp(this@PlayerActivity, 10),
                Ui.dp(this@PlayerActivity, 18), Ui.dp(this@PlayerActivity, 10))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { topMargin = Ui.dp(this@PlayerActivity, 10) }
        }
        fun action(icon: String, label: String, onClick: () -> Unit): View {
            val cell = Ui.col(this).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                setOnClickListener { onClick() } }
            cell.addView(IconView(this, icon, Ui.SUB).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@PlayerActivity, 24), Ui.dp(this@PlayerActivity, 24)) })
            cell.addView(Ui.text(this, label, 11f, Ui.SUB).apply { gravity = Gravity.CENTER })
            return cell
        }
        bar.addView(action("download", "下载") {
            val s = Queue.current ?: return@action
            Toast.makeText(this, "开始下载…", Toast.LENGTH_SHORT).show()
            Downloader.download(this, s) { _, msg ->
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        })
        bar.addView(action("list", "队列") { showQueue() })
        bar.addView(action("moon", "定时") { showSleepTimer() })
        bar.addView(action("share", "分享") {
            val s = Queue.current ?: return@action
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "${s.name} - ${s.artist}（Coda 分享）")
            }, "分享歌曲"))
        })
        root.addView(bar)
        setContentView(root)
        connectController()
        refreshSong()
    }

    private fun showQueue() {
        if (Queue.songs.isEmpty()) return
        val names = Queue.songs.mapIndexed { i, s ->
            (if (i == Queue.index) "▶ " else "") + s.name + " - " + s.artist }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("播放队列（${Queue.songs.size} 首）")
            .setItems(names) { _, i ->
                Queue.index = i - 1; sendCmd(PlaybackService.CMD_NEXT)
            }.show()
    }

    private fun showSleepTimer() {
        val options = arrayOf("关闭", "10 分钟", "20 分钟", "30 分钟", "60 分钟")
        android.app.AlertDialog.Builder(this).setTitle("睡眠定时")
            .setItems(options) { _, i ->
                val mins = listOf(0, 10, 20, 30, 60)[i]
                sleepAt = if (mins == 0) 0 else System.currentTimeMillis() + mins * 60_000L
                Toast.makeText(this, if (mins == 0) "已关闭定时" else "$mins 分钟后暂停",
                    Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun sendCmd(cmd: String) {
        controller?.sendCustomCommand(SessionCommand(cmd, Bundle.EMPTY), Bundle.EMPTY)
    }

    private fun connectController() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            controller = future.get()
            controller?.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) = refreshPlayIcon()
                override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) {
                    refreshSong(); refreshPlayIcon() }
            })
            refreshPlayIcon()
        }, MoreExecutors.directExecutor())
    }

    private fun refreshPlayIcon() {
        val playing = controller?.isPlaying == true
        playHolder.removeAllViews()
        playHolder.addView(IconView(this, if (playing) "pause" else "play", Ui.TEXT).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            setPadding(Ui.dp(this@PlayerActivity, 14), Ui.dp(this@PlayerActivity, 14),
                Ui.dp(this@PlayerActivity, 14), Ui.dp(this@PlayerActivity, 14))
            setOnClickListener { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
        })
    }

    private fun refreshSong() {
        val s = Queue.current ?: return
        if (s.source + s.id == shownSongId) return
        shownSongId = s.source + s.id
        title.text = s.name
        artist.text = s.artist + if (s.album.isNotEmpty()) " · ${s.album}" else ""
        Ui.loadCover(cover, s.cover)
        heart.setColor(if (Store.isFavorite(this, s)) Ui.ACCENT else Ui.SUB)
        lyricBox.removeAllViews(); lyricViews = emptyList(); currentLine = -1
        if (!Store.lyricsOn(this)) {
            lyricBox.addView(Ui.text(this, "歌词已关闭（设置中开启）", 15f, Ui.SUB))
            return
        }
        lyricBox.addView(Ui.text(this, "歌词加载中…", 15f, Ui.SUB))
        thread {
            val lines = try { Api.lyrics(s) } catch (e: Exception) { emptyList() }
            main.post {
                if (shownSongId != s.source + s.id) return@post
                lyrics = lines
                lyricBox.removeAllViews()
                if (lines.isEmpty()) {
                    lyricBox.addView(Ui.text(this, "暂无歌词", 15f, Ui.SUB))
                    lyricViews = emptyList()
                } else {
                    val size = Store.int(this, "lyricSize", 17).toFloat()
                    lyricViews = lines.map { (_, text) ->
                        Ui.text(this, text, size, Ui.SUB, true).apply {
                            maxLines = 3
                            setPadding(0, Ui.dp(this@PlayerActivity, 7), 0, Ui.dp(this@PlayerActivity, 7))
                            lyricBox.addView(this)
                        }
                    }
                }
            }
        }
    }

    private fun fmt(ms: Long): String {
        val sec = (ms / 1000).coerceAtLeast(0)
        return "${sec / 60}:${String.format("%02d", sec % 60)}"
    }

    private fun updateProgress() {
        if (sleepAt > 0 && System.currentTimeMillis() >= sleepAt) {
            sleepAt = 0; controller?.pause()
            Toast.makeText(this, "睡眠定时到，已暂停", Toast.LENGTH_SHORT).show()
        }
        refreshSong()
        val c = controller ?: return
        val dur = c.duration.coerceAtLeast(0)
        val pos = c.currentPosition.coerceAtLeast(0)
        if (!seeking && dur > 0) seek.progress = (pos * 1000 / dur).toInt()
        elapsedLabel.text = fmt(pos)
        remainLabel.text = "-" + fmt((dur - pos).coerceAtLeast(0))
        if (lyrics.isNotEmpty()) {
            var idx = lyrics.indexOfLast { it.first <= pos }
            if (idx < 0) idx = 0
            if (idx != currentLine && lyricViews.isNotEmpty()) {
                val size = Store.int(this, "lyricSize", 17).toFloat()
                lyricViews.getOrNull(currentLine)?.apply { setTextColor(Ui.SUB); textSize = size }
                currentLine = idx
                lyricViews.getOrNull(idx)?.let { v ->
                    v.setTextColor(Ui.TEXT); v.textSize = if (Store.bool(this, "lyricsStage", true)) size + 4f else size
                    lyricScroll.post {
                        lyricScroll.smoothScrollTo(0,
                            (v.top - lyricScroll.height / 3).coerceAtLeast(0)) }
                }
            }
        }
    }

    override fun onResume() { super.onResume(); main.post(ticker); refreshSong(); refreshPlayIcon() }
    override fun onPause() { main.removeCallbacks(ticker); super.onPause() }
    override fun onDestroy() { controller?.release(); super.onDestroy() }
}
