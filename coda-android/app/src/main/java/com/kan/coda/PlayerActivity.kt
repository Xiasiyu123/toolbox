package com.kan.coda

import android.app.Activity
import android.content.ComponentName
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.*
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlin.concurrent.thread

/** 播放页：大封面 + 滚动歌词 + 进度（仿 Coda） */
class PlayerActivity : Activity() {
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())
    private lateinit var cover: ImageView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var lyricBox: LinearLayout
    private lateinit var lyricScroll: ScrollView
    private lateinit var seek: SeekBar
    private lateinit var timeLabel: TextView
    private lateinit var playBtn: TextView
    private lateinit var heart: TextView
    private var lyrics: List<Pair<Long, String>> = emptyList()
    private var lyricViews: List<TextView> = emptyList()
    private var currentLine = -1
    private var shownSongId = ""
    private var seeking = false

    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            main.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        val root = Ui.col(this).apply { background = Ui.gradientBg()
            setPadding(Ui.dp(this@PlayerActivity, 24), Ui.dp(this@PlayerActivity, 14),
                Ui.dp(this@PlayerActivity, 24), Ui.dp(this@PlayerActivity, 20)) }
        val back = Ui.text(this, "⌄", 28f, Ui.SUB, true).apply { setOnClickListener { finish() } }
        root.addView(back)
        cover = ImageView(this).apply {
            val size = (resources.displayMetrics.widthPixels * 0.72).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                gravity = Gravity.CENTER_HORIZONTAL; topMargin = Ui.dp(this@PlayerActivity, 10) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.rounded(Color.parseColor("#E5E5EA"), 20, this@PlayerActivity)
            clipToOutline = true
        }
        root.addView(cover)
        val titleRow = Ui.row(this).apply { layoutParams = LinearLayout.LayoutParams(-1, -2)
            .apply { topMargin = Ui.dp(this@PlayerActivity, 18) } }
        val tt = Ui.col(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        title = Ui.text(this, "", 21f, Ui.TEXT, true)
        artist = Ui.text(this, "", 15f, Ui.SUB)
        tt.addView(title); tt.addView(artist)
        heart = Ui.text(this, "♡", 26f, Ui.SUB).apply {
            setPadding(Ui.dp(this@PlayerActivity, 12), 0, 0, 0)
            setOnClickListener {
                val s = Queue.current ?: return@setOnClickListener
                val fav = Store.toggleFavorite(this@PlayerActivity, s)
                text = if (fav) "♥" else "♡"
                setTextColor(if (fav) Ui.ACCENT else Ui.SUB)
            }
        }
        titleRow.addView(tt); titleRow.addView(heart)
        root.addView(titleRow)

        lyricScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                .apply { topMargin = Ui.dp(this@PlayerActivity, 14) }
            isVerticalScrollBarEnabled = false
        }
        lyricBox = Ui.col(this)
        lyricScroll.addView(lyricBox)
        root.addView(lyricScroll)

        seek = SeekBar(this).apply { max = 1000 }
        root.addView(seek)
        timeLabel = Ui.text(this, "0:00 / 0:00", 13f, Ui.SUB).apply { gravity = Gravity.CENTER; maxLines = 2 }
        root.addView(timeLabel)

        val controls = Ui.row(this).apply { gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@PlayerActivity, 8) } }
        val prev = Ui.text(this, "⏮", 34f, Ui.TEXT).apply {
            setPadding(Ui.dp(this@PlayerActivity, 26), 0, Ui.dp(this@PlayerActivity, 26), 0)
            setOnClickListener { sendCmd(PlaybackService.CMD_PREV) }
        }
        playBtn = Ui.text(this, "▶", 44f, Ui.ACCENT, true).apply {
            setPadding(Ui.dp(this@PlayerActivity, 20), 0, Ui.dp(this@PlayerActivity, 20), 0)
            setOnClickListener { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
        }
        val next = Ui.text(this, "⏭", 34f, Ui.TEXT).apply {
            setPadding(Ui.dp(this@PlayerActivity, 26), 0, Ui.dp(this@PlayerActivity, 26), 0)
            setOnClickListener { sendCmd(PlaybackService.CMD_NEXT) }
        }
        controls.addView(prev); controls.addView(playBtn); controls.addView(next)
        root.addView(controls)
        setContentView(root)

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(sb: SeekBar?) { seeking = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                seeking = false
                val c = controller ?: return
                if (c.duration > 0) c.seekTo(c.duration * (sb?.progress ?: 0) / 1000)
            }
        })

        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            controller = future.get()
            controller?.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { refreshSong() }
                override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) { refreshSong() }
            })
            refreshSong()
        }, MoreExecutors.directExecutor())
        refreshSong()
        main.post(ticker)
    }

    private fun sendCmd(cmd: String) =
        controller?.sendCustomCommand(SessionCommand(cmd, Bundle.EMPTY), Bundle.EMPTY)

    private fun refreshSong() {
        val song = Queue.current ?: return
        title.text = song.name
        artist.text = song.artist + if (song.album.isNotEmpty()) " · ${song.album}" else ""
        Ui.loadCover(cover, song.cover)
        val fav = Store.isFavorite(this, song)
        heart.text = if (fav) "♥" else "♡"
        heart.setTextColor(if (fav) Ui.ACCENT else Ui.SUB)
        playBtn.text = if (controller?.isPlaying == true) "⏸" else "▶"
        val key = song.source + ":" + song.id
        if (key != shownSongId) {
            shownSongId = key
            lyrics = emptyList(); currentLine = -1
            lyricBox.removeAllViews()
            lyricBox.addView(Ui.text(this, "歌词加载中…", 15f, Ui.SUB).apply { gravity = Gravity.CENTER })
            if (!Store.lyricsOn(this)) {
                lyricBox.removeAllViews()
                lyricBox.addView(Ui.text(this, "歌词已关闭（设置里可打开）", 15f, Ui.SUB).apply { gravity = Gravity.CENTER })
                lyricViews = emptyList()
                return
            }
            thread {
                val l = Api.lyrics(song)
                main.post {
                    if (shownSongId != key) return@post
                    lyrics = l
                    lyricBox.removeAllViews()
                    if (l.isEmpty()) {
                        lyricBox.addView(Ui.text(this, "暂无歌词", 15f, Ui.SUB).apply { gravity = Gravity.CENTER })
                        lyricViews = emptyList()
                    } else {
                        lyricViews = l.map { (_, line) ->
                            Ui.text(this, line, Store.int(this, "lyricSize", 16).toFloat(), Ui.SUB).apply {
                                gravity = Gravity.CENTER; maxLines = 2
                                setPadding(0, Ui.dp(this@PlayerActivity, 7), 0, Ui.dp(this@PlayerActivity, 7))
                            }.also { lyricBox.addView(it) }
                        }
                    }
                }
            }
        }
    }

    private fun updateProgress() {
        val c = controller ?: return
        val pos = c.currentPosition.coerceAtLeast(0)
        val dur = c.duration.coerceAtLeast(0)
        if (!seeking && dur > 0) seek.progress = (pos * 1000 / dur).toInt()
        timeLabel.text = "${Ui.fmt(pos)} / ${Ui.fmt(dur)}" +
            if (Queue.status.isNotEmpty()) "\n" + Queue.status else ""
        playBtn.text = if (c.isPlaying) "⏸" else "▶"
        if (lyrics.isNotEmpty()) {
            var idx = lyrics.indexOfLast { it.first <= pos }
            if (idx != currentLine && idx >= 0) {
                lyricViews.getOrNull(currentLine)?.apply { setTextColor(Ui.SUB); textSize = Store.int(this@PlayerActivity, "lyricSize", 16).toFloat() }
                currentLine = idx
                lyricViews.getOrNull(idx)?.let { v ->
                    v.setTextColor(Ui.TEXT); v.textSize = Store.int(this@PlayerActivity, "lyricSize", 16) + 2f
                    v.setTypeface(v.typeface, android.graphics.Typeface.BOLD)
                    lyricScroll.smoothScrollTo(0, (v.top - lyricScroll.height / 3).coerceAtLeast(0))
                }
            }
        }
        // 切歌后刷新标题/歌词
        val song = Queue.current
        if (song != null && shownSongId != song.source + ":" + song.id) refreshSong()
    }

    override fun onDestroy() {
        main.removeCallbacks(ticker)
        controller?.release()
        super.onDestroy()
    }
}
