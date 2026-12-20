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
import android.view.ViewGroup
import android.widget.*
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var listBox: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var bottomBar: LinearLayout
    private lateinit var bottomCover: ImageView
    private lateinit var bottomTitle: TextView
    private lateinit var bottomArtist: TextView
    private lateinit var playBtn: TextView
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())
    private var tab = "home"
    private val charts = listOf("飙升榜" to 93, "热歌榜" to 16, "新歌榜" to 17, "抖音热歌" to 158)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)

        val root = Ui.col(this).apply { setBackgroundColor(Ui.BG) }
        // 顶部标题 + 搜索
        val head = Ui.col(this).apply { setPadding(Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 16),
            Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 8)) }
        head.addView(Ui.text(this, "Coda", 30f, Ui.TEXT, true))
        val searchRow = Ui.row(this).apply {
            background = Ui.rounded(Ui.CARD, 14, this@MainActivity)
            setPadding(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 4),
                Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 4))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@MainActivity, 12) }
        }
        val input = EditText(this).apply {
            hint = "搜索歌曲、歌手"; textSize = 15f; setTextColor(Ui.TEXT)
            setHintTextColor(Ui.SUB); background = null; maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        val searchBtn = Ui.text(this, "搜索", 15f, Ui.ACCENT, true).apply {
            setPadding(Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 8))
        }
        searchRow.addView(input); searchRow.addView(searchBtn)
        head.addView(searchRow)
        root.addView(head)

        titleView = Ui.text(this, "飙升榜", 19f, Ui.TEXT, true).apply {
            setPadding(Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 10), 0, Ui.dp(this@MainActivity, 6))
        }
        root.addView(titleView)

        val scroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        listBox = Ui.col(this).apply { setPadding(Ui.dp(this@MainActivity, 16), 0, Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 16)) }
        scroll.addView(listBox)
        root.addView(scroll)

        // 底部播放条（仿 Coda）
        bottomBar = Ui.row(this).apply {
            background = Ui.rounded(Ui.CARD, 18, this@MainActivity)
            setPadding(Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 10),
                Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 6),
                    Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 8)) }
            visibility = View.GONE
        }
        bottomCover = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 48), Ui.dp(this@MainActivity, 48))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.rounded(Color.parseColor("#E5E5EA"), 10, this@MainActivity)
            clipToOutline = true
        }
        val bt = Ui.col(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            .apply { leftMargin = Ui.dp(this@MainActivity, 12) } }
        bottomTitle = Ui.text(this, "", 15f, Ui.TEXT, true)
        bottomArtist = Ui.text(this, "", 13f, Ui.SUB)
        bt.addView(bottomTitle); bt.addView(bottomArtist)
        playBtn = Ui.text(this, "▶", 24f, Ui.ACCENT, true).apply {
            setPadding(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 6),
                Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 6))
        }
        bottomBar.addView(bottomCover); bottomBar.addView(bt); bottomBar.addView(playBtn)
        root.addView(bottomBar)

        // 底部页签
        val tabs = Ui.row(this).apply { setBackgroundColor(Ui.CARD)
            setPadding(0, Ui.dp(this@MainActivity, 6), 0, Ui.dp(this@MainActivity, 10)) }
        listOf("home" to "首页", "fav" to "收藏", "history" to "历史").forEach { (key, label) ->
            val tv = Ui.text(this, label, 15f, Ui.SUB, true).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                tag = key
                setOnClickListener { switchTab(key, tabs) }
            }
            tabs.addView(tv)
        }
        root.addView(tabs)
        setContentView(root)

        searchBtn.setOnClickListener {
            val kw = input.text.toString().trim()
            if (kw.isNotEmpty()) doSearch(kw)
        }
        input.setOnEditorActionListener { _, _, _ ->
            val kw = input.text.toString().trim()
            if (kw.isNotEmpty()) doSearch(kw); true
        }
        playBtn.setOnClickListener {
            controller?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        bottomBar.setOnClickListener {
            if (Queue.current != null) startActivity(Intent(this, PlayerActivity::class.java))
        }
        switchTab("home", tabs)
        connectController()
    }

    private fun switchTab(key: String, tabs: LinearLayout) {
        tab = key
        for (i in 0 until tabs.childCount) {
            val tv = tabs.getChildAt(i) as TextView
            tv.setTextColor(if (tv.tag == key) Ui.ACCENT else Ui.SUB)
        }
        when (key) {
            "home" -> loadChart(charts[0])
            "fav" -> { titleView.text = "我的收藏"; showSongs(Store.favorites(this), "还没有收藏，点歌曲右侧 ♥ 收藏") }
            "history" -> { titleView.text = "最近播放"; showSongs(Store.history(this), "还没有播放记录") }
        }
    }

    private fun loadChart(chart: Pair<String, Int>) {
        titleView.text = chart.first
        showLoading()
        thread {
            try {
                val songs = Api.chart(chart.second)
                main.post { if (tab == "home") showSongs(songs, "榜单加载失败，检查网络后重试", chartChips = true) }
            } catch (e: Exception) {
                main.post { if (tab == "home") showSongs(emptyList(), "榜单加载失败：${e.message}", chartChips = true) }
            }
        }
    }

    private fun doSearch(kw: String) {
        tab = "search"
        titleView.text = "搜索「$kw」"
        showLoading()
        thread {
            try {
                val songs = Api.search(kw)
                main.post { showSongs(songs, "没搜到，换个关键词试试") }
            } catch (e: Exception) {
                main.post { showSongs(emptyList(), "搜索失败：${e.message}") }
            }
        }
    }

    private fun showLoading() {
        listBox.removeAllViews()
        listBox.addView(Ui.text(this, "加载中…", 15f, Ui.SUB).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(this@MainActivity, 40), 0, 0) })
    }

    private fun showSongs(songs: List<Song>, emptyTip: String, chartChips: Boolean = false) {
        listBox.removeAllViews()
        if (chartChips) {
            val chips = Ui.row(this).apply { setPadding(0, Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 10)) }
            charts.forEach { chart ->
                chips.addView(Ui.text(this, chart.first, 14f,
                    if (titleView.text == chart.first) Color.WHITE else Ui.TEXT, true).apply {
                    background = Ui.rounded(if (titleView.text == chart.first) Ui.ACCENT else Ui.CARD, 16, this@MainActivity)
                    setPadding(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7),
                        Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7))
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Ui.dp(this@MainActivity, 8) }
                    setOnClickListener { loadChart(chart) }
                })
            }
            listBox.addView(chips)
        }
        if (songs.isEmpty()) {
            listBox.addView(Ui.text(this, emptyTip, 15f, Ui.SUB).apply {
                gravity = Gravity.CENTER; setPadding(0, Ui.dp(this@MainActivity, 40), 0, 0) })
            return
        }
        songs.forEachIndexed { idx, song -> listBox.addView(songRow(song) {
            Queue.songs = songs
            startService(Intent(this, PlaybackService::class.java))
            // 通过控制器自定义命令切歌不可靠，直接绑定服务逻辑：发广播式调用
            playViaService(idx)
        }) }
    }

    private fun playViaService(idx: Int) {
        // 服务与界面同进程，队列已共享；用 MediaController 自定义命令触发
        val c = controller
        if (c != null) {
            Queue.index = idx - 1
            c.sendCustomCommand(androidx.media3.session.SessionCommand(PlaybackService.CMD_NEXT, Bundle.EMPTY), Bundle.EMPTY)
        } else {
            Queue.index = idx
            thread { Thread.sleep(600); main.post { playViaService(idx) } }
        }
        refreshBottom()
    }

    private fun songRow(song: Song, onClick: () -> Unit): View {
        val row = Ui.row(this).apply {
            background = Ui.rounded(Ui.CARD, 14, this@MainActivity)
            setPadding(Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 8))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@MainActivity, 8) }
            setOnClickListener { onClick() }
        }
        val cover = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 52), Ui.dp(this@MainActivity, 52))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.rounded(Color.parseColor("#E5E5EA"), 10, this@MainActivity)
            clipToOutline = true
        }
        Ui.loadCover(cover, song.cover)
        val texts = Ui.col(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            .apply { leftMargin = Ui.dp(this@MainActivity, 12) } }
        texts.addView(Ui.text(this, song.name, 16f, Ui.TEXT, true))
        texts.addView(Ui.text(this, song.artist + if (song.album.isNotEmpty()) " · ${song.album}" else "", 13f, Ui.SUB))
        val heart = Ui.text(this, if (Store.isFavorite(this, song)) "♥" else "♡", 22f,
            if (Store.isFavorite(this, song)) Ui.ACCENT else Ui.SUB).apply {
            setPadding(Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 6),
                Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 6))
            setOnClickListener {
                val fav = Store.toggleFavorite(this@MainActivity, song)
                text = if (fav) "♥" else "♡"
                setTextColor(if (fav) Ui.ACCENT else Ui.SUB)
            }
        }
        row.addView(cover); row.addView(texts); row.addView(heart)
        return row
    }

    private fun connectController() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            controller = future.get()
            controller?.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) = refreshBottom()
                override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) = refreshBottom()
            })
            refreshBottom()
        }, MoreExecutors.directExecutor())
    }

    private fun refreshBottom() {
        val song = Queue.current ?: run { bottomBar.visibility = View.GONE; return }
        bottomBar.visibility = View.VISIBLE
        bottomTitle.text = song.name
        bottomArtist.text = song.artist
        Ui.loadCover(bottomCover, song.cover)
        playBtn.text = if (controller?.isPlaying == true) "⏸" else "▶"
    }

    override fun onResume() { super.onResume(); refreshBottom() }
    override fun onDestroy() { controller?.release(); super.onDestroy() }
}
