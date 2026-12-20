package com.kan.coda

import android.app.Activity
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlin.concurrent.thread

/** 桌面歌词：悬浮窗显示当前歌词行（需悬浮窗权限），可拖动 */
class DesktopLyricsService : Service() {
    private var wm: WindowManager? = null
    private var view: TextView? = null
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())
    private var lyrics: List<Pair<Long, String>> = emptyList()
    private var shownId = ""
    private val ticker = object : Runnable {
        override fun run() { update(); main.postDelayed(this, 600) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val tv = TextView(this).apply {
            text = "Coda 桌面歌词"
            textSize = 17f
            setTextColor(Color.WHITE)
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
            background = Ui.rounded(Color.argb(120, 0, 0, 0), 18, this@DesktopLyricsService)
            setPadding(Ui.dp(this@DesktopLyricsService, 16), Ui.dp(this@DesktopLyricsService, 8),
                Ui.dp(this@DesktopLyricsService, 16), Ui.dp(this@DesktopLyricsService, 8))
            gravity = Gravity.CENTER
            maxLines = 2
        }
        view = tv
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = Ui.dp(this@DesktopLyricsService, 90)
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        tv.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - downX).toInt()
                    params.y = startY + (e.rawY - downY).toInt()
                    wm?.updateViewLayout(tv, params); true
                }
                else -> false
            }
        }
        wm?.addView(tv, params)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get() }, MoreExecutors.directExecutor())
        main.post(ticker)
    }

    private fun update() {
        val s = Queue.current
        if (s == null) { view?.text = "Coda 桌面歌词（暂无播放）"; return }
        if (s.source + s.id != shownId) {
            shownId = s.source + s.id
            lyrics = emptyList()
            view?.text = "${s.name} - ${s.artist}"
            thread {
                val lines = try { Api.lyrics(s) } catch (e: Exception) { emptyList() }
                main.post { if (shownId == s.source + s.id) lyrics = lines }
            }
            return
        }
        val pos = controller?.currentPosition ?: 0
        val line = lyrics.lastOrNull { it.first <= pos }?.second
        view?.text = line ?: "${s.name} - ${s.artist}"
    }

    override fun onDestroy() {
        main.removeCallbacks(ticker)
        view?.let { try { wm?.removeView(it) } catch (e: Exception) { } }
        controller?.release()
        super.onDestroy()
    }
}

/** 驾驶模式：大字大按钮、保持常亮，行车中一眼可操作 */
class DriverActivity : Activity() {
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var playBtn: TextView
    private val ticker = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 800) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this); Api.appContext = applicationContext
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = Ui.col(this).apply {
            setBackgroundColor(Color.BLACK)
            gravity = Gravity.CENTER
            setPadding(Ui.dp(this@DriverActivity, 32), Ui.dp(this@DriverActivity, 40),
                Ui.dp(this@DriverActivity, 32), Ui.dp(this@DriverActivity, 40))
        }
        root.addView(Ui.text(this, "驾驶模式", 16f, Color.GRAY, true).apply { gravity = Gravity.CENTER })
        title = Ui.text(this, "暂无播放", 34f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; maxLines = 2
            setPadding(0, Ui.dp(this@DriverActivity, 30), 0, 0) }
        artist = Ui.text(this, "", 22f, Color.LTGRAY).apply { gravity = Gravity.CENTER }
        root.addView(title); root.addView(artist)
        val row = Ui.row(this).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { topMargin = Ui.dp(this@DriverActivity, 50) }
        }
        fun big(label: String, onClick: () -> Unit) = Ui.text(this, label, 40f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = Ui.rounded(Color.argb(70, 255, 255, 255), 60, this@DriverActivity)
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@DriverActivity, 110), Ui.dp(this@DriverActivity, 110))
                .apply { leftMargin = Ui.dp(this@DriverActivity, 16); rightMargin = Ui.dp(this@DriverActivity, 16) }
            setOnClickListener { onClick() }
        }
        row.addView(big("⏮") { cmd(PlaybackService.CMD_PREV) })
        playBtn = big("▶") { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
        row.addView(playBtn)
        row.addView(big("⏭") { cmd(PlaybackService.CMD_NEXT) })
        root.addView(row)
        root.addView(Ui.text(this, "退出驾驶模式", 18f, Color.GRAY).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@DriverActivity, 50), 0, 0)
            setOnClickListener { finish() } })
        setContentView(root)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get(); refresh() }, MoreExecutors.directExecutor())
    }

    private fun cmd(c: String) =
        controller?.sendCustomCommand(androidx.media3.session.SessionCommand(c, Bundle.EMPTY), Bundle.EMPTY)

    private fun refresh() {
        val s = Queue.current
        title.text = s?.name ?: "暂无播放"
        artist.text = s?.artist ?: ""
        playBtn.text = if (controller?.isPlaying == true) "⏸" else "▶"
    }

    override fun onResume() { super.onResume(); main.post(ticker) }
    override fun onPause() { main.removeCallbacks(ticker); super.onPause() }
    override fun onDestroy() { controller?.release(); super.onDestroy() }
}

/** 听歌识曲：哼唱/歌词语音识别后搜索（系统语音识别，无需第三方 Key） */
class RecognizeActivity : Activity() {
    private var recognizer: SpeechRecognizer? = null
    private lateinit var status: TextView
    private lateinit var resultBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this); Api.appContext = applicationContext
        val root = Ui.col(this).apply {
            background = Ui.gradientBg()
            setPadding(Ui.dp(this@RecognizeActivity, 24), Ui.dp(this@RecognizeActivity, 60),
                Ui.dp(this@RecognizeActivity, 24), Ui.dp(this@RecognizeActivity, 30))
        }
        root.addView(Ui.text(this, "听歌识曲", 32f, Ui.TEXT, true))
        root.addView(Ui.text(this, "唱一句歌词或念出歌名，我来帮你找", 15f, Ui.SUB).apply {
            maxLines = 2; setPadding(0, Ui.dp(this@RecognizeActivity, 8), 0, 0) })
        status = Ui.text(this, "", 16f, Ui.ACCENT, true).apply {
            gravity = Gravity.CENTER; maxLines = 3
            setPadding(0, Ui.dp(this@RecognizeActivity, 30), 0, Ui.dp(this@RecognizeActivity, 20)) }
        root.addView(status)
        root.addView(Ui.text(this, "开始识别", 19f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = Ui.rounded(Ui.ACCENT, 28, this@RecognizeActivity)
            setPadding(0, Ui.dp(this@RecognizeActivity, 16), 0, Ui.dp(this@RecognizeActivity, 16))
            setOnClickListener { startRecognize() } })
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                .apply { topMargin = Ui.dp(this@RecognizeActivity, 20) } }
        resultBox = Ui.col(this)
        scroll.addView(resultBox)
        root.addView(scroll)
        setContentView(root)
    }

    private fun startRecognize() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 7)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "这台手机没有可用的语音识别服务，可直接在搜索里输入歌词"
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { status.text = "正在听…唱一句吧" }
                override fun onBeginningOfSpeech() { status.text = "听到了，识别中…" }
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { status.text = "识别中…" }
                override fun onError(e: Int) {
                    status.text = "没听清（错误 $e），再试一次或靠近手机唱"
                }
                override fun onResults(b: Bundle?) {
                    val texts = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = texts?.firstOrNull() ?: ""
                    if (text.isEmpty()) { status.text = "没识别出内容，再试一次"; return }
                    status.text = "识别到：「$text」，正在搜索…"
                    search(text)
                }
                override fun onPartialResults(b: Bundle?) {
                    val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!t.isNullOrEmpty()) status.text = "「$t」"
                }
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            })
        }
    }

    private fun search(keyword: String) {
        thread {
            val songs = try { Api.search(keyword) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                status.text = if (songs.isEmpty()) "没找到「$keyword」，换一句歌词试试"
                    else "找到 ${songs.size} 首，点一首播放"
                resultBox.removeAllViews()
                songs.take(30).forEachIndexed { i, s ->
                    resultBox.addView(Ui.col(this).apply {
                        background = Ui.glass(this@RecognizeActivity, 14)
                        setPadding(Ui.dp(this@RecognizeActivity, 16), Ui.dp(this@RecognizeActivity, 12),
                            Ui.dp(this@RecognizeActivity, 16), Ui.dp(this@RecognizeActivity, 12))
                        layoutParams = LinearLayout.LayoutParams(-1, -2)
                            .apply { bottomMargin = Ui.dp(this@RecognizeActivity, 10) }
                        addView(Ui.text(this@RecognizeActivity, s.name, 17f, Ui.TEXT, true))
                        addView(Ui.text(this@RecognizeActivity, s.artist, 14f, Ui.SUB))
                        setOnClickListener {
                            Queue.songs = songs; Queue.index = i
                            startService(Intent(this@RecognizeActivity, PlaybackService::class.java))
                            startActivity(Intent(this@RecognizeActivity, PlayerActivity::class.java))
                        }
                    })
                }
            }
        }
    }

    override fun onDestroy() { recognizer?.destroy(); super.onDestroy() }
}

/** 播客：搜索节目、单集列表、播放 */
class PodcastActivity : Activity() {
    private lateinit var box: LinearLayout
    private lateinit var input: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this); Api.appContext = applicationContext
        val root = Ui.col(this).apply {
            background = Ui.gradientBg()
            setPadding(Ui.dp(this@PodcastActivity, 20), Ui.dp(this@PodcastActivity, 54),
                Ui.dp(this@PodcastActivity, 20), Ui.dp(this@PodcastActivity, 20))
        }
        root.addView(Ui.text(this, "播客", 34f, Ui.TEXT, true))
        val row = Ui.row(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { topMargin = Ui.dp(this@PodcastActivity, 16) } }
        input = EditText(this).apply {
            hint = "搜索播客节目"; textSize = 16f; setTextColor(Ui.TEXT)
            background = Ui.glass(this@PodcastActivity, 14)
            setPadding(Ui.dp(this@PodcastActivity, 16), Ui.dp(this@PodcastActivity, 12),
                Ui.dp(this@PodcastActivity, 16), Ui.dp(this@PodcastActivity, 12))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        row.addView(input)
        row.addView(Ui.text(this, "搜索", 16f, Color.WHITE, true).apply {
            background = Ui.rounded(Ui.ACCENT, 14, this@PodcastActivity)
            setPadding(Ui.dp(this@PodcastActivity, 18), Ui.dp(this@PodcastActivity, 12),
                Ui.dp(this@PodcastActivity, 18), Ui.dp(this@PodcastActivity, 12))
            layoutParams = LinearLayout.LayoutParams(-2, -2)
                .apply { leftMargin = Ui.dp(this@PodcastActivity, 10) }
            setOnClickListener { doSearch() } })
        root.addView(row)
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                .apply { topMargin = Ui.dp(this@PodcastActivity, 16) } }
        box = Ui.col(this)
        scroll.addView(box)
        root.addView(scroll)
        setContentView(root)
        input.setText("故事FM"); doSearch()
    }

    private fun card(title: String, sub: String, onClick: () -> Unit): View =
        Ui.col(this).apply {
            background = Ui.glass(this@PodcastActivity, 14)
            setPadding(Ui.dp(this@PodcastActivity, 16), Ui.dp(this@PodcastActivity, 12),
                Ui.dp(this@PodcastActivity, 16), Ui.dp(this@PodcastActivity, 12))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { bottomMargin = Ui.dp(this@PodcastActivity, 10) }
            addView(Ui.text(this@PodcastActivity, title, 17f, Ui.TEXT, true).apply { maxLines = 2 })
            if (sub.isNotEmpty()) addView(Ui.text(this@PodcastActivity, sub, 13f, Ui.SUB)
                .apply { maxLines = 2 })
            setOnClickListener { onClick() }
        }

    private fun doSearch() {
        val kw = input.text.toString().trim().ifEmpty { return }
        box.removeAllViews()
        box.addView(Ui.text(this, "搜索中…", 15f, Ui.SUB))
        thread {
            val shows = try { Api.searchPodcasts(kw) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                box.removeAllViews()
                if (shows.isEmpty()) box.addView(Ui.text(this, "没找到节目，换个关键词", 15f, Ui.SUB))
                shows.forEach { (name, feedAndCover) ->
                    box.addView(card(name, "点开看单集") {
                        val parts = feedAndCover.split("\n")
                        showEpisodes(name, parts[0], parts.getOrElse(1) { "" })
                    })
                }
            }
        }
    }

    private fun showEpisodes(show: String, feed: String, cover: String) {
        box.removeAllViews()
        box.addView(Ui.text(this, "加载单集中…", 15f, Ui.SUB))
        thread {
            val eps = try { Api.podcastEpisodes(feed, cover, show.substringBefore(" ·")) }
                catch (e: Exception) { emptyList() }
            runOnUiThread {
                box.removeAllViews()
                box.addView(Ui.text(this, show, 20f, Ui.TEXT, true).apply {
                    maxLines = 2; setPadding(0, 0, 0, Ui.dp(this@PodcastActivity, 12)) })
                if (eps.isEmpty()) box.addView(Ui.text(this, "单集加载失败", 15f, Ui.SUB))
                eps.forEachIndexed { i, s ->
                    box.addView(card(s.name, s.album) {
                        Queue.songs = eps; Queue.index = i
                        startService(Intent(this@PodcastActivity, PlaybackService::class.java))
                        startActivity(Intent(this@PodcastActivity, PlayerActivity::class.java))
                    })
                }
            }
        }
    }
}

/** 本地音频：扫描手机音乐库 */
object LocalAudio {
    fun scan(c: android.content.Context): List<Song> {
        val out = mutableListOf<Song>()
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION)
        c.contentResolver.query(uri, projection,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
            "${MediaStore.Audio.Media.TITLE} ASC")?.use { cur ->
            while (cur.moveToNext() && out.size < 500) {
                val id = cur.getLong(0)
                val albumId = cur.getLong(4)
                out.add(Song(id.toString(), cur.getString(1) ?: "未知歌曲",
                    cur.getString(2) ?: "未知歌手", cur.getString(3) ?: "",
                    "content://media/external/audio/albumart/$albumId", "local",
                    android.content.ContentUris.withAppendedId(uri, id).toString()))
            }
        }
        return out
    }
}
