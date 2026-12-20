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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : Activity() {
    private lateinit var listBox: LinearLayout
    private lateinit var recycler: RecyclerView
    private lateinit var scrollView: ScrollView
    private var currentSongs: List<Song> = emptyList()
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
        Ui.init(this)
        Api.appContext = applicationContext
        Api.preferred = Store.source(this)
        Api.quality = Store.quality(this)
        Api.customFirst = Store.bool(this, "customFirst")
        if (android.os.Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)

        val root = Ui.col(this).apply { background = Ui.gradientBg() }
        // 顶部标题 + 搜索
        val head = Ui.col(this).apply { setPadding(Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 16),
            Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 8)) }
        head.addView(Ui.text(this, "Coda", 30f, Ui.TEXT, true))
        val searchRow = Ui.row(this).apply {
            background = Ui.glass(this@MainActivity, 16)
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

        // 歌曲列表用 RecyclerView 复用行，上下滑动流畅；音乐库/插件用 ScrollView
        val container = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        scrollView = ScrollView(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) }
        listBox = Ui.col(this).apply { setPadding(Ui.dp(this@MainActivity, 16), 0, Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 16)) }
        scrollView.addView(listBox)
        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            setHasFixedSize(true)
            setItemViewCacheSize(12)
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            setPadding(Ui.dp(this@MainActivity, 16), 0, Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 16))
            clipToPadding = false
            visibility = View.GONE
        }
        container.addView(scrollView); container.addView(recycler)
        root.addView(container)

        // 底部播放条（仿 Coda）
        bottomBar = Ui.row(this).apply {
            background = Ui.glass(this@MainActivity, 20)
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
        val tabs = Ui.row(this).apply { background = Ui.glass(this@MainActivity, 0)
            setPadding(0, Ui.dp(this@MainActivity, 6), 0, Ui.dp(this@MainActivity, 10)) }
        listOf("home" to "推荐", "explore" to "探索", "library" to "音乐库").forEach { (key, label) ->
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
        if (Store.bool(this, "autoUpdate", true)) Updater.check(this, silent = true)
    }

    private fun switchTab(key: String, tabs: LinearLayout) {
        tab = key
        for (i in 0 until tabs.childCount) {
            val tv = tabs.getChildAt(i) as TextView
            tv.setTextColor(if (tv.tag == key) Ui.ACCENT else Ui.SUB)
        }
        when (key) {
            "home" -> loadChart(charts[0])
            "explore" -> loadChart(charts[1])
            "library" -> { titleView.text = "音乐库"; showLibrary() }
        }
    }


    // ---------- 音乐库（仿 iOS：收藏/历史/插件/设置入口） ----------
    private fun showLibrary() {
        recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
        listBox.removeAllViews()
        listBox.addView(settingRow("♥ 喜欢的歌曲", "${Store.favorites(this).size} 首") {
            titleView.text = "喜欢的歌曲"; showSongs(Store.favorites(this), "还没有收藏，点歌曲右侧 ♥ 收藏") })
        listBox.addView(settingRow("最近播放", "${Store.history(this).size} 首") {
            titleView.text = "最近播放"; showSongs(Store.history(this), "还没有播放记录") })
        listBox.addView(settingRow("插件", "${Plugins.list(this).size} 个 ›") {
            titleView.text = "插件"; showPlugins() })
        listBox.addView(settingRow("设置", "›") {
            startActivity(Intent(this, SettingsActivity::class.java)) })
    }

    // ---------- 插件页（兼容 iOS .codaplugin） ----------
    private fun showPlugins() {
        recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
        listBox.removeAllViews()
        val plugins = Plugins.list(this)
        if (plugins.isEmpty())
            listBox.addView(Ui.text(this, "还没有插件。Coda 不内置平台，音乐平台由插件提供，导入 iOS 版同款 .codaplugin 即可。", 14f, Ui.SUB)
                .apply { maxLines = 4; setPadding(Ui.dp(this@MainActivity,6), Ui.dp(this@MainActivity,10), Ui.dp(this@MainActivity,6), Ui.dp(this@MainActivity,14)) })
        plugins.forEach { pl ->
            val on = Plugins.isEnabled(this, pl.id)
            listBox.addView(settingRow("${pl.name} ${pl.version}",
                (if (pl.sources.isNotEmpty()) pl.sources.joinToString("/") + " · " else "") + if (on) "已启用" else "已停用") {
                Plugins.setEnabled(this, pl.id, !on); showPlugins() })
            listBox.addView(settingRow("删除 ${pl.name}", "✕") { Plugins.delete(this, pl); showPlugins() })
        }
        listBox.addView(settingRow("从文件导入插件", ".codaplugin ›") {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }
            startActivityForResult(i, 42)
        })
        listBox.addView(settingRow("从网址安装插件", "›") {
            val input = EditText(this).apply { hint = "https://…/xxx.codaplugin" }
            android.app.AlertDialog.Builder(this).setTitle("从网址安装插件").setView(input)
                .setPositiveButton("安装") { _, _ ->
                    val url = input.text.toString().trim()
                    if (url.isNotEmpty()) thread {
                        val msg = try { "已安装 " + Plugins.installFromUrl(this, url) }
                            catch (e: Exception) { "安装失败：${e.message}" }
                        main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); showPlugins() }
                    }
                }.setNegativeButton("取消", null).show()
        })
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            thread {
                val msg = try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw Exception("读不到文件")
                    "已安装 " + Plugins.install(this, bytes)
                } catch (e: Exception) { "导入失败：${e.message}" }
                main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); showPlugins() }
            }
        }
    }

    // ---------- 设置页 ----------
    private fun settingRow(label: String, value: String, onClick: () -> Unit): View {
        val row = Ui.row(this).apply {
            background = Ui.glass(this@MainActivity, 16)
            setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 14),
                Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 14))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@MainActivity, 10) }
            setOnClickListener { onClick() }
        }
        row.addView(Ui.text(this, label, 16f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        row.addView(Ui.text(this, value, 15f, Ui.ACCENT, true))
        return row
    }

    private fun sectionTitle(t: String) = Ui.text(this, t, 15f, Ui.SUB, true).apply {
        setPadding(Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 16), 0, Ui.dp(this@MainActivity, 8)) }

    private fun showSettings() {
        recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
        listBox.removeAllViews()
        listBox.addView(sectionTitle("外观主题"))
        listBox.addView(settingRow("音源", if (Store.source(this) == "netease") "网易云" else "酷我") {
            val next = if (Store.source(this) == "netease") "kuwo" else "netease"
            Store.setSource(this, next); Api.preferred = next; showSettings()
        })
        listBox.addView(settingRow("音质", if (Store.quality(this) == "128kmp3") "标准 128k" else "高品质 320k") {
            val next = if (Store.quality(this) == "128kmp3") "320kmp3" else "128kmp3"
            Store.setQuality(this, next); Api.quality = next; showSettings()
        })
        listBox.addView(sectionTitle("播放、音效与歌单"))
        listBox.addView(settingRow("歌词", if (Store.lyricsOn(this)) "开" else "关") {
            Store.setLyricsOn(this, !Store.lyricsOn(this)); showSettings()
        })
        listBox.addView(settingRow("插件管理", "${Plugins.list(this).size} 个 ›") {
            titleView.text = "插件"; showPlugins() })
        listBox.addView(sectionTitle("外观、歌词与交互"))
        listBox.addView(settingRow("深色模式", if (Store.dark(this)) "开" else "关") {
            Store.setDark(this, !Store.dark(this)); recreate()
        })
        listBox.addView(sectionTitle("音源、存储与系统"))
        listBox.addView(settingRow("检查更新", "›") { checkUpdate() })
        listBox.addView(Ui.text(this, "Coda 安卓版 1.2.0 · 页面/设置/插件对齐 iOS 版\n内置酷我/网易云双源兜底，可导入 iOS .codaplugin 插件", 13f, Ui.SUB).apply {
            maxLines = 3; setPadding(Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 14), 0, 0) })
    }

    private fun checkUpdate() {
        Toast.makeText(this, "正在检查更新…", Toast.LENGTH_SHORT).show()
        thread {
            val msg = try {
                val url = java.net.URL("https://gh-proxy.com/https://github.com/Xiasiyu123/toolbox/releases/download/latest/Coda-Android.apk")
                val c = url.openConnection() as java.net.HttpURLConnection
                c.requestMethod = "HEAD"; c.connectTimeout = 10000; c.readTimeout = 10000
                val ok = c.responseCode in 200..399
                c.disconnect()
                if (ok) "工具箱主页有最新版 Coda-Android.apk，可下载覆盖安装" else "暂时查不到更新，稍后再试"
            } catch (e: Exception) { "检查更新失败：${e.message}" }
            main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        }
    }

    private fun loadChart(chart: Pair<String, Int>) {
        titleView.text = chart.first
        // 缓存秒开：先显示上次榜单，后台刷新
        val cached = Store.cachedSongs(this, "chart" + chart.second)
        if (cached.isNotEmpty()) showSongs(cached, "", chartChips = true) else showLoading()
        thread {
            try {
                val songs = Api.chart(chart.second)
                Store.cacheSongs(this, "chart" + chart.second, songs)
                main.post { showSongs(songs, "榜单加载失败，检查网络后重试", chartChips = true) }
            } catch (e: Exception) {
                main.post { if (cached.isEmpty()) showSongs(emptyList(), "榜单加载失败：${e.message}", chartChips = true) }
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
        recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
        listBox.removeAllViews()
        listBox.addView(Ui.text(this, "加载中…", 15f, Ui.SUB).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(this@MainActivity, 40), 0, 0) })
    }

    private inner class SongAdapter(
        private val songs: List<Song>, private val header: View?
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        inner class Holder(val row: LinearLayout, val cover: ImageView,
                           val name: TextView, val sub: TextView, val heart: TextView)
            : RecyclerView.ViewHolder(row)
        inner class HeaderHolder(v: View) : RecyclerView.ViewHolder(v)
        override fun getItemViewType(pos: Int) = if (header != null && pos == 0) 1 else 0
        override fun getItemCount() = songs.size + if (header != null) 1 else 0
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            if (type == 1) return HeaderHolder(header!!)
            val row = Ui.row(this@MainActivity).apply {
                background = Ui.glass(this@MainActivity, 16)
                setPadding(Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 8),
                    Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 8))
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                    bottomMargin = Ui.dp(this@MainActivity, 8) }
            }
            val cover = ImageView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 52), Ui.dp(this@MainActivity, 52))
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.rounded(Color.parseColor("#E5E5EA"), 10, this@MainActivity)
                clipToOutline = true
            }
            val texts = Ui.col(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    .apply { leftMargin = Ui.dp(this@MainActivity, 12) } }
            val name = Ui.text(this@MainActivity, "", 16f, Ui.TEXT, true)
            val sub = Ui.text(this@MainActivity, "", 13f, Ui.SUB)
            texts.addView(name); texts.addView(sub)
            val heart = Ui.text(this@MainActivity, "♡", 22f, Ui.SUB).apply {
                setPadding(Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 6),
                    Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 6)) }
            row.addView(cover); row.addView(texts); row.addView(heart)
            return Holder(row, cover, name, sub, heart)
        }
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, pos: Int) {
            if (holder !is Holder) return
            val idx = pos - if (header != null) 1 else 0
            val song = songs[idx]
            holder.name.text = song.name
            holder.sub.text = song.artist + if (song.album.isNotEmpty()) " · ${song.album}" else ""
            Ui.loadCover(holder.cover, song.cover)
            val fav = Store.isFavorite(this@MainActivity, song)
            holder.heart.text = if (fav) "♥" else "♡"
            holder.heart.setTextColor(if (fav) Ui.ACCENT else Ui.SUB)
            holder.heart.setOnClickListener {
                val f = Store.toggleFavorite(this@MainActivity, song)
                holder.heart.text = if (f) "♥" else "♡"
                holder.heart.setTextColor(if (f) Ui.ACCENT else Ui.SUB)
            }
            holder.row.setOnClickListener {
                Queue.songs = songs
                Queue.status = "加载中…"
                startService(Intent(this@MainActivity, PlaybackService::class.java))
                playViaService(idx)
                refreshBottom()
            }
        }
    }

    private fun showSongs(songs: List<Song>, emptyTip: String, chartChips: Boolean = false) {
        currentSongs = songs
        var header: View? = null
        if (chartChips) {
            val chips = Ui.row(this).apply {
                setPadding(0, Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 10))
                layoutParams = RecyclerView.LayoutParams(-1, -2) }
            charts.forEach { chart ->
                chips.addView(Ui.text(this, chart.first, 14f,
                    if (titleView.text == chart.first) Color.WHITE else Ui.TEXT, true).apply {
                    background = if (titleView.text == chart.first) Ui.rounded(Ui.ACCENT, 16, this@MainActivity) else Ui.glass(this@MainActivity, 16)
                    setPadding(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7),
                        Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7))
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Ui.dp(this@MainActivity, 8) }
                    setOnClickListener { loadChart(chart) }
                })
            }
            header = chips
        }
        if (songs.isEmpty()) {
            recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
            listBox.removeAllViews()
            header?.let { listBox.addView(it) }
            listBox.addView(Ui.text(this, emptyTip, 15f, Ui.SUB).apply {
                gravity = Gravity.CENTER; setPadding(0, Ui.dp(this@MainActivity, 40), 0, 0) })
            return
        }
        scrollView.visibility = View.GONE; recycler.visibility = View.VISIBLE
        recycler.adapter = SongAdapter(songs, header)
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
            background = Ui.glass(this@MainActivity, 16)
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
        bottomArtist.text = Queue.status.ifEmpty { song.artist }
        if (!Store.bool(this, "bottomBar", true)) bottomBar.visibility = View.GONE
        Ui.loadCover(bottomCover, song.cover)
        playBtn.text = if (controller?.isPlaying == true) "⏸" else "▶"
    }

    private val ticker = object : Runnable {
        override fun run() { refreshBottom(); main.postDelayed(this, 1000) }
    }
    override fun onResume() { super.onResume(); refreshBottom(); main.post(ticker) }
    override fun onPause() { main.removeCallbacks(ticker); super.onPause() }
    override fun onDestroy() { controller?.release(); super.onDestroy() }
}
