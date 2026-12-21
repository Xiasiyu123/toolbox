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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.MoreExecutors
import kotlin.concurrent.thread

/**
 * iOS 风格主界面：大标题、分组背景、悬浮液态玻璃胶囊底栏 + 迷你播放器，
 * 无安卓顶栏/水波纹。推荐 / 探索 / 音乐库三标签与 iOS 版一致。
 */
class MainActivity : Activity() {
    private lateinit var listBox: LinearLayout
    private lateinit var recycler: RecyclerView
    private lateinit var scrollView: ScrollView
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var bottomBar: LinearLayout
    private lateinit var bottomCover: ImageView
    private lateinit var bottomTitle: TextView
    private lateinit var bottomArtist: TextView
    private lateinit var playIcon: IconView
    private lateinit var tabBar: LinearLayout
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())
    private var tab = "home"
    private val charts = listOf("飙升榜" to 93, "热歌榜" to 16, "新歌榜" to 17, "抖音热歌" to 158)
    // 搜索自由切源：all=聚合，其余只搜该源
    private var searchSource = "all"
    private var lastKeyword = ""
    companion object { private var autoPlayedThisProcess = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        Api.appContext = applicationContext
        Api.preferred = Store.source(this)
        Api.quality = Store.quality(this)
        Api.customFirst = Store.bool(this, "customFirst")
        if (android.os.Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)

        val root = FrameLayout(this).apply { background = Ui.gradientBg() }
        val content = Ui.col(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) }

        // 大标题（iOS Large Title）
        val head = Ui.col(this).apply {
            setPadding(Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 52),
                Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 4)) }
        titleView = Ui.text(this, "推荐", 34f, Ui.TEXT, true)
        subtitleView = Ui.text(this, "", 14f, Ui.SUB)
        head.addView(titleView); head.addView(subtitleView)
        // iOS 搜索框：灰色填充圆角 + 放大镜
        val searchRow = Ui.row(this).apply {
            background = Ui.rounded(Ui.FILL, 12, this@MainActivity)
            setPadding(Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 2),
                Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 2))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { topMargin = Ui.dp(this@MainActivity, 12) }
        }
        searchRow.addView(IconView(this, "search", Ui.SUB).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 20)) })
        val input = EditText(this).apply {
            hint = "歌曲、歌手、歌单"; textSize = 16f; setTextColor(Ui.TEXT)
            setHintTextColor(Ui.SUB); background = null; maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                .apply { leftMargin = Ui.dp(this@MainActivity, 6) }
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        searchRow.addView(input)
        head.addView(searchRow)
        content.addView(head)

        val container = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        scrollView = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1); isVerticalScrollBarEnabled = false }
        listBox = Ui.col(this).apply {
            setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 170)) }
        scrollView.addView(listBox)
        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            setHasFixedSize(true); setItemViewCacheSize(14)
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 170))
            clipToPadding = false; visibility = View.GONE
        }
        container.addView(scrollView); container.addView(recycler)
        content.addView(container)
        root.addView(content)

        // 悬浮层：迷你播放器 + 液态玻璃胶囊底栏
        val floating = Ui.col(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
            setPadding(Ui.dp(this@MainActivity, 16), 0, Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 22))
        }
        bottomBar = Ui.row(this).apply {
            background = Ui.liquidGlass(this@MainActivity, 24)
            elevation = Ui.dp(this@MainActivity, 10).toFloat()
            setPadding(Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 8))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { bottomMargin = Ui.dp(this@MainActivity, 10) }
            visibility = View.GONE
        }
        bottomCover = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 46), Ui.dp(this@MainActivity, 46))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.rounded(Color.parseColor("#E5E5EA"), 8, this@MainActivity)
            clipToOutline = true
        }
        val bt = Ui.col(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            .apply { leftMargin = Ui.dp(this@MainActivity, 12) } }
        bottomTitle = Ui.text(this, "", 15f, Ui.TEXT, true)
        bottomArtist = Ui.text(this, "", 13f, Ui.SUB)
        bt.addView(bottomTitle); bt.addView(bottomArtist)
        playIcon = IconView(this, "play", Ui.TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 34), Ui.dp(this@MainActivity, 34))
            setPadding(Ui.dp(this@MainActivity, 5), Ui.dp(this@MainActivity, 5),
                Ui.dp(this@MainActivity, 5), Ui.dp(this@MainActivity, 5))
        }
        val nextIcon = IconView(this, "next", Ui.TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 34), Ui.dp(this@MainActivity, 34))
            setPadding(Ui.dp(this@MainActivity, 5), Ui.dp(this@MainActivity, 5),
                Ui.dp(this@MainActivity, 5), Ui.dp(this@MainActivity, 5))
            setOnClickListener { playViaService(Queue.index + 1) }
        }
        bottomBar.addView(bottomCover); bottomBar.addView(bt)
        bottomBar.addView(playIcon); bottomBar.addView(nextIcon)
        floating.addView(bottomBar)

        tabBar = Ui.row(this).apply {
            background = Ui.liquidGlass(this@MainActivity, 32)
            elevation = Ui.dp(this@MainActivity, 12).toFloat()
            setPadding(Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 8))
        }
        listOf("home" to ("house" to "推荐"), "explore" to ("compass" to "探索"),
               "library" to ("music" to "音乐库")).forEach { (key, pair) ->
            val cell = Ui.col(this).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                tag = key
                setPadding(0, Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 4))
                setOnClickListener { switchTab(key) }
            }
            cell.addView(IconView(this, pair.first, Ui.SUB).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 26), Ui.dp(this@MainActivity, 26))
                tag = "icon" })
            cell.addView(Ui.text(this, pair.second, 11f, Ui.SUB, true).apply {
                gravity = Gravity.CENTER; tag = "label" })
            tabBar.addView(cell)
        }
        floating.addView(tabBar)
        root.addView(floating)
        setContentView(root)

        input.setOnEditorActionListener { _, _, _ ->
            val kw = input.text.toString().trim()
            if (kw.isNotEmpty()) doSearch(kw); true
        }
        playIcon.setOnClickListener {
            controller?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        bottomBar.setOnClickListener {
            if (Queue.current != null) startActivity(Intent(this, PlayerActivity::class.java))
        }
        switchTab("home")
        connectController()
        if (Store.bool(this, "autoUpdate", true)) Updater.check(this, silent = true)
        // 打开应用自动播放（设置开关，默认关）：冷启动续播上次歌曲
        if (!autoPlayedThisProcess && Store.bool(this, "autoPlayOnLaunch") &&
            Queue.current == null) {
            val history = Store.history(this)
            if (history.isNotEmpty()) {
                autoPlayedThisProcess = true
                Queue.songs = history; Queue.status = "加载中…"
                startService(Intent(this, PlaybackService::class.java))
                playViaService(0)
                Toast.makeText(this, "自动播放：${history[0].name}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun switchTab(key: String) {
        tab = key
        for (i in 0 until tabBar.childCount) {
            val cell = tabBar.getChildAt(i) as LinearLayout
            val active = cell.tag == key
            cell.background = if (active) Ui.rounded(
                Color.argb(if (Ui.dark) 70 else 36, 250, 45, 72), 24, this) else null
            (cell.findViewWithTag<View>("icon") as IconView)
                .setColor(if (active) Ui.ACCENT else Ui.SUB)
            (cell.findViewWithTag<View>("label") as TextView)
                .setTextColor(if (active) Ui.ACCENT else Ui.SUB)
        }
        when (key) {
            "home" -> { titleView.text = "推荐"; showHome() }
            "explore" -> { titleView.text = "探索"; showExplore() }
            "library" -> { titleView.text = "音乐库"; subtitleView.text = ""; showLibrary() }
        }
    }

    // ---------- 推荐：每日推荐 + 榜单 + 我的歌单架 ----------
    private fun showHome() {
        val day = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
        val chart = charts[day % charts.size]
        subtitleView.text = "每日推荐 · ${chart.first}"
        val cached = Store.cachedSongs(this, "chart" + chart.second)
        if (cached.isNotEmpty()) showSongs(cached, "",
            header = homeHeader(chart, dailySong = cached.firstOrNull())) else showLoading()
        thread {
            try {
                val songs = Api.chart(chart.second)
                Store.cacheSongs(this, "chart" + chart.second, songs)
                val playlists = try { Api.myPlaylists() } catch (e: Exception) { emptyList() }
                main.post { if (tab == "home") showSongs(songs, "加载失败，检查网络后重试",
                    header = homeHeader(chart, playlists, songs.firstOrNull())) }
            } catch (e: Exception) {
                main.post { if (tab == "home" && cached.isEmpty())
                    showSongs(emptyList(), "加载失败：${e.message}", header = homeHeader(chart)) }
            }
        }
    }

    private fun homeHeader(chart: Pair<String, Int>,
                           playlists: List<Pair<String, String>> = emptyList(),
                           dailySong: Song? = null): View {
        val box = Ui.col(this).apply { layoutParams = RecyclerView.LayoutParams(-1, -2) }
        // 每日推荐相纸歌片（灵感来自松果 SONG 相纸样式，自己实现）：
        // 3:4 白边相纸 + 封面 + 手写感题字，双击收藏今日歌曲，单击进榜单
        val card = Ui.row(this).apply {
            background = Ui.liquidGlass(this@MainActivity, 20)
            elevation = Ui.dp(this@MainActivity, 6).toFloat()
            setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 16),
                Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 16))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { bottomMargin = Ui.dp(this@MainActivity, 14) }
        }
        val paper = Ui.col(this).apply {
            background = Ui.rounded(Color.WHITE, 6, this@MainActivity)
            elevation = Ui.dp(this@MainActivity, 8).toFloat()
            setPadding(Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 6))
            layoutParams = LinearLayout.LayoutParams(
                Ui.dp(this@MainActivity, 132), Ui.dp(this@MainActivity, 176)) // 3:4
        }
        val photo = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.rounded(Color.parseColor("#E5E5EA"), 4, this@MainActivity)
            clipToOutline = true
        }
        if (dailySong != null) Ui.loadCover(photo, dailySong.cover)
        paper.addView(photo)
        val caption = Ui.text(this,
            dailySong?.let { "${it.name} · ${it.artist}" } ?: "今日精选",
            12f, Color.parseColor("#3A3A3C"), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@MainActivity, 6), 0, Ui.dp(this@MainActivity, 2)) }
        paper.addView(caption)
        card.addView(paper)
        val ct = Ui.col(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            .apply { leftMargin = Ui.dp(this@MainActivity, 16) } }
        ct.addView(Ui.text(this, "每日推荐", 22f, Ui.TEXT, true))
        ct.addView(Ui.text(this, "${chart.first} · 为你精选", 14f, Ui.SUB).apply {
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0) })
        val favTip = Ui.text(this,
            if (dailySong != null && Store.isFavorite(this, dailySong))
                "♥ 已收藏今日歌曲" else "双击相纸收藏今日歌曲", 13f, Ui.ACCENT).apply {
            setPadding(0, Ui.dp(this@MainActivity, 10), 0, 0) }
        ct.addView(favTip)
        card.addView(ct)
        card.addView(IconView(this, "play", Ui.ACCENT).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 40), Ui.dp(this@MainActivity, 40)) })
        val gesture = android.view.GestureDetector(this,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                    loadChart(chart); return true
                }
                override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                    val s = dailySong
                    if (s == null) {
                        Toast.makeText(this@MainActivity, "今日歌曲还没加载出来",
                            Toast.LENGTH_SHORT).show()
                    } else {
                        val fav = Store.toggleFavorite(this@MainActivity, s)
                        favTip.text = if (fav) "♥ 已收藏今日歌曲" else "双击相纸收藏今日歌曲"
                        Toast.makeText(this@MainActivity,
                            if (fav) "已收藏《${s.name}》" else "已取消收藏《${s.name}》",
                            Toast.LENGTH_SHORT).show()
                    }
                    return true
                }
            })
        card.setOnTouchListener { _, e -> gesture.onTouchEvent(e); true }
        box.addView(card)
        if (playlists.isNotEmpty()) {
            box.addView(sectionTitle("我的歌单"))
            playlists.take(6).forEach { (key, name) ->
                box.addView(groupedRow("music", name, "") { openPlaylist(key, name) })
            }
        }
        box.addView(sectionTitle(chart.first))
        return box
    }

    // ---------- 探索：榜单网格 + 热门/历史搜索 ----------
    private fun showExplore() {
        subtitleView.text = "榜单与发现"
        recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
        listBox.removeAllViews()
        val grid = Ui.col(this)
        charts.chunked(2).forEach { pair ->
            val row = Ui.row(this)
            pair.forEach { chart ->
                val card = Ui.col(this).apply {
                    background = Ui.glass(this@MainActivity, 18)
                    setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 18),
                        Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 18))
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                        rightMargin = Ui.dp(this@MainActivity, 6)
                        bottomMargin = Ui.dp(this@MainActivity, 12) }
                    setOnClickListener { loadChart(chart) }
                }
                card.addView(IconView(this, "wave", Ui.ACCENT).apply {
                    layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 28), Ui.dp(this@MainActivity, 28)) })
                card.addView(Ui.text(this, chart.first, 17f, Ui.TEXT, true).apply {
                    setPadding(0, Ui.dp(this@MainActivity, 8), 0, 0) })
                row.addView(card)
            }
            grid.addView(row)
        }
        listBox.addView(grid)
        val history = Library.searchHistory(this)
        if (history.isNotEmpty()) {
            listBox.addView(sectionTitle("最近搜索"))
            history.forEach { kw -> listBox.addView(groupedRow("clock", kw, "") { doSearch(kw) }) }
            listBox.addView(groupedRow("list", "清除搜索历史", "") {
                Library.clearSearchHistory(this); showExplore() })
        }
        listBox.addView(sectionTitle("热门搜索"))
        listOf("周杰伦", "林俊杰", "邓紫棋", "陈奕迅", "薛之谦", "毛不易").forEach { kw ->
            listBox.addView(groupedRow("search", kw, "") { doSearch(kw) })
        }
    }

    // ---------- 音乐库（iOS 分组列表） ----------
    private fun showLibrary() {
        recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
        listBox.removeAllViews()
        val group = groupCard()
        group.addView(groupedRow("heart", "喜欢的歌曲", "${Store.favorites(this).size} 首", inGroup = true) {
            titleView.text = "喜欢的歌曲"; subtitleView.text = ""
            showSongs(Store.favorites(this), "还没有收藏，点歌曲右侧爱心收藏") })
        group.addView(separator())
        group.addView(groupedRow("clock", "最近播放", "${Store.history(this).size} 首", inGroup = true) {
            titleView.text = "最近播放"; subtitleView.text = ""
            showSongs(Store.history(this), "还没有播放记录") })
        group.addView(separator())
        group.addView(groupedRow("download", "已下载", "${Library.downloads(this).size} 首", inGroup = true) {
            startActivity(Intent(this, PlaylistActivity::class.java)
                .putExtra("mode", "downloads").putExtra("title", "已下载")) })
        group.addView(separator())
        group.addView(groupedRow("list", "本地歌单", "${Library.localPlaylists(this).size} 个", inGroup = true) {
            showLocalPlaylists() })
        listBox.addView(group)

        val group2 = groupCard()
        group2.addView(groupedRow("music", "播客", "", inGroup = true) {
            startActivity(Intent(this, PodcastActivity::class.java)) })
        group2.addView(separator())
        group2.addView(groupedRow("disk", "本地音频", "", inGroup = true) { showLocalAudio() })
        group2.addView(separator())
        group2.addView(groupedRow("wave", "听歌识曲", "", inGroup = true) {
            startActivity(Intent(this, RecognizeActivity::class.java)) })
        group2.addView(separator())
        group2.addView(groupedRow("car", "驾驶模式", "", inGroup = true) {
            startActivity(Intent(this, DriverActivity::class.java)) })
        group2.addView(separator())
        group2.addView(groupedRow("wave", "自定义源", "${CustomSources.list(this).count { it.enabled }} 个启用", inGroup = true) {
            startActivity(Intent(this, SettingsActivity::class.java)) })
        group2.addView(separator())
        group2.addView(groupedRow("puzzle", "插件", "${Plugins.list(this).size} 个", inGroup = true) {
            titleView.text = "插件"; subtitleView.text = ""; showPlugins() })
        group2.addView(separator())
        group2.addView(groupedRow("gear", "设置", "", inGroup = true) {
            startActivity(Intent(this, SettingsActivity::class.java)) })
        listBox.addView(group2)

        // 时光藏馆（灵感来自松果 SONG，自己实现）：近 5 周封面日历墙 + 聆听分钟
        val favArtist = Store.history(this).groupingBy { it.artist }.eachCount()
            .maxByOrNull { it.value }?.key ?: "—"
        listBox.addView(sectionTitle("时光藏馆"))
        listBox.addView(timeGallery())
        val report = groupCard()
        report.addView(groupedRow("clock", "累计聆听",
            "${Library.listenMinutesTotal(this)} 分钟", inGroup = true) { })
        report.addView(separator())
        report.addView(groupedRow("wave", "累计播放", "${Library.totalPlays(this)} 次", inGroup = true) { })
        report.addView(separator())
        report.addView(groupedRow("person", "最常听的歌手", favArtist, inGroup = true) {
            if (favArtist != "—") doSearch(favArtist) })
        listBox.addView(report)
    }

    /** 近 5 周封面日历墙：每天一格，有记录显示当天最近一首封面，没有显示日期 */
    private fun timeGallery(): View {
        val log = Library.playLog(this)
        val box = Ui.col(this).apply {
            background = Ui.glass(this@MainActivity, 14)
            setPadding(Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 12),
                Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 12))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { bottomMargin = Ui.dp(this@MainActivity, 18) }
        }
        if (log.isEmpty()) {
            box.addView(Ui.text(this,
                "还没有带日期的听歌记录。播放几首歌后，这里会长出近 5 周的封面日历墙。",
                14f, Ui.SUB).apply { maxLines = 3 })
            return box
        }
        val fmt = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
        val byDay = log.groupBy { fmt.format(java.util.Date(it.first)) }
        val cal = java.util.Calendar.getInstance()
        // 对齐到本周周日，往前 5 周共 35 格
        cal.add(java.util.Calendar.DAY_OF_YEAR,
            java.util.Calendar.SUNDAY - cal.get(java.util.Calendar.DAY_OF_WEEK))
        val days = (34 downTo 0).map {
            (cal.clone() as java.util.Calendar).apply {
                add(java.util.Calendar.DAY_OF_YEAR, -it) }
        }
        val todayKey = fmt.format(java.util.Date())
        days.chunked(7).forEach { week ->
            val row = Ui.row(this)
            week.forEach { day ->
                val key = fmt.format(day.time)
                val song = byDay[key]?.firstOrNull()?.second
                val cell = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@MainActivity, 44), 1f)
                        .apply { rightMargin = Ui.dp(this@MainActivity, 4)
                            bottomMargin = Ui.dp(this@MainActivity, 4) }
                    background = Ui.rounded(Ui.FILL, 8, this@MainActivity)
                    clipToOutline = true
                }
                if (song != null) {
                    val iv = ImageView(this).apply {
                        layoutParams = FrameLayout.LayoutParams(-1, -1)
                        scaleType = ImageView.ScaleType.CENTER_CROP }
                    Ui.loadCover(iv, song.cover)
                    cell.addView(iv)
                    cell.setOnClickListener {
                        Toast.makeText(this,
                            "${day.get(java.util.Calendar.MONTH) + 1}月${day.get(java.util.Calendar.DAY_OF_MONTH)}日 · ${song.name} - ${song.artist} · 当天聆听 ${Library.listenMinutesOfDay(this, key)} 分钟",
                            Toast.LENGTH_LONG).show()
                    }
                }
                cell.addView(Ui.text(this,
                    day.get(java.util.Calendar.DAY_OF_MONTH).toString(), 11f,
                    if (song != null) Color.WHITE else Ui.SUB, key == todayKey).apply {
                    layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END)
                    setPadding(Ui.dp(this@MainActivity, 3), 0, Ui.dp(this@MainActivity, 4), 0)
                    if (song != null) setShadowLayer(4f, 0f, 1f, Color.BLACK)
                })
                row.addView(cell)
            }
            box.addView(row)
        }
        val minutes35 = days.sumOf { Library.listenMinutesOfDay(this, fmt.format(it.time)) }
        box.addView(Ui.text(this, "近 5 周聆听 $minutes35 分钟 · 点封面看当天听了什么",
            13f, Ui.SUB).apply { setPadding(0, Ui.dp(this@MainActivity, 6), 0, 0) })
        return box
    }

    private fun showLocalAudio() {
        val perm = if (android.os.Build.VERSION.SDK_INT >= 33)
            android.Manifest.permission.READ_MEDIA_AUDIO
            else android.Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(perm), 9)
            Toast.makeText(this, "允许读取本地音频后再点一次", Toast.LENGTH_SHORT).show()
            return
        }
        titleView.text = "本地音频"; subtitleView.text = ""
        showLoading()
        thread {
            val songs = try { LocalAudio.scan(this) } catch (e: Exception) { emptyList() }
            main.post { showSongs(songs, "手机里没扫到本地音频") }
        }
    }

    /** 歌手页：聚合该歌手歌曲 */
    private fun showArtist(artist: String) {
        titleView.text = artist; subtitleView.text = "歌手"
        showLoading()
        thread {
            val songs = try { Api.search(artist).filter {
                it.artist.contains(artist.substringBefore("/")) } }
                catch (e: Exception) { emptyList() }
            main.post { showSongs(songs, "没找到该歌手的歌曲") }
        }
    }

    /** 专辑页：聚合该专辑歌曲 */
    private fun showAlbum(album: String, artist: String) {
        titleView.text = album; subtitleView.text = "专辑 · $artist"
        showLoading()
        thread {
            val songs = try { Api.search("$album $artist").filter {
                it.album.contains(album) || album.contains(it.album) && it.album.isNotEmpty() } }
                catch (e: Exception) { emptyList() }
            main.post { showSongs(songs, "没找到该专辑的歌曲") }
        }
    }

    private fun showLocalPlaylists() {
        titleView.text = "本地歌单"; subtitleView.text = ""
        recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
        listBox.removeAllViews()
        val playlists = Library.localPlaylists(this)
        if (playlists.isEmpty())
            listBox.addView(Ui.text(this, "还没有本地歌单，长按歌曲可加入歌单", 14f, Ui.SUB)
                .apply { setPadding(Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 12), 0, 0) })
        playlists.forEach { (name, songs) ->
            listBox.addView(groupedRow("music", name, "${songs.size} 首") {
                startActivity(Intent(this, PlaylistActivity::class.java)
                    .putExtra("mode", "local").putExtra("title", name)) })
        }
        listBox.addView(groupedRow("plus", "新建歌单", "") {
            val input = EditText(this).apply { hint = "歌单名称" }
            android.app.AlertDialog.Builder(this).setTitle("新建歌单").setView(input)
                .setPositiveButton("创建") { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isNotEmpty()) {
                        val list = Library.localPlaylists(this)
                            .map { it.first to it.second.toList() }.toMutableList()
                        if (list.none { it.first == name }) list.add(name to emptyList())
                        Library.saveLocalPlaylists(this, list); showLocalPlaylists()
                    }
                }.setNegativeButton("取消", null).show()
        })
    }

    private fun openPlaylist(key: String, name: String) {
        startActivity(Intent(this, PlaylistActivity::class.java)
            .putExtra("mode", "remote").putExtra("key", key).putExtra("title", name))
    }

    // ---------- 插件页 ----------
    private fun showPlugins() {
        recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
        listBox.removeAllViews()
        val plugins = Plugins.list(this)
        if (plugins.isEmpty())
            listBox.addView(Ui.text(this, "还没有插件。导入 iOS 版同款 .codaplugin 即可扩展音源。", 14f, Ui.SUB)
                .apply { maxLines = 3; setPadding(Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 14)) })
        plugins.forEach { pl ->
            val on = Plugins.isEnabled(this, pl.id)
            listBox.addView(groupedRow("puzzle", "${pl.name} ${pl.version}",
                if (on) "已启用" else "已停用") {
                Plugins.setEnabled(this, pl.id, !on); showPlugins() })
            listBox.addView(groupedRow("list", "删除 ${pl.name}", "") {
                Plugins.delete(this, pl); showPlugins() })
        }
        listBox.addView(groupedRow("download", "从文件导入插件", ".codaplugin") {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }
            startActivityForResult(i, 42)
        })
        listBox.addView(groupedRow("cloud", "从网址安装插件", "") {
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

    // ---------- iOS 分组列表组件 ----------
    private fun groupCard() = Ui.col(this).apply {
        background = Ui.glass(this@MainActivity, 14)
        layoutParams = LinearLayout.LayoutParams(-1, -2)
            .apply { bottomMargin = Ui.dp(this@MainActivity, 18) }
    }
    private fun separator() = View(this).apply {
        setBackgroundColor(Ui.SEP)
        layoutParams = LinearLayout.LayoutParams(-1, 1)
            .apply { leftMargin = Ui.dp(this@MainActivity, 52) }
    }
    private fun groupedRow(icon: String, label: String, value: String,
                           inGroup: Boolean = false, onClick: () -> Unit): View {
        val row = Ui.row(this).apply {
            if (!inGroup) {
                background = Ui.glass(this@MainActivity, 14)
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { bottomMargin = Ui.dp(this@MainActivity, 10) }
            }
            setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 13),
                Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 13))
            setOnClickListener { onClick() }
        }
        row.addView(IconView(this, icon, Ui.ACCENT).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 24), Ui.dp(this@MainActivity, 24)) })
        row.addView(Ui.text(this, label, 16f, Ui.TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                .apply { leftMargin = Ui.dp(this@MainActivity, 12) } })
        if (value.isNotEmpty()) row.addView(Ui.text(this, value, 15f, Ui.SUB))
        row.addView(IconView(this, "chevron", Ui.SUB).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 18), Ui.dp(this@MainActivity, 18))
                .apply { leftMargin = Ui.dp(this@MainActivity, 4) } })
        return row
    }
    private fun sectionTitle(t: String) = Ui.text(this, t, 20f, Ui.TEXT, true).apply {
        setPadding(Ui.dp(this@MainActivity, 4), Ui.dp(this@MainActivity, 14), 0, Ui.dp(this@MainActivity, 10)) }

    private fun loadChart(chart: Pair<String, Int>) {
        titleView.text = chart.first; subtitleView.text = "榜单"
        val cached = Store.cachedSongs(this, "chart" + chart.second)
        if (cached.isNotEmpty()) showSongs(cached, "", header = chartChips(chart)) else showLoading()
        thread {
            try {
                val songs = Api.chart(chart.second)
                Store.cacheSongs(this, "chart" + chart.second, songs)
                main.post { showSongs(songs, "榜单加载失败，检查网络后重试", header = chartChips(chart)) }
            } catch (e: Exception) {
                main.post { if (cached.isEmpty())
                    showSongs(emptyList(), "榜单加载失败：${e.message}", header = chartChips(chart)) }
            }
        }
    }

    private fun chartChips(current: Pair<String, Int>): View {
        val chips = Ui.row(this).apply {
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 12))
            layoutParams = RecyclerView.LayoutParams(-1, -2) }
        charts.forEach { chart ->
            val active = chart == current
            chips.addView(Ui.text(this, chart.first, 14f,
                if (active) Color.WHITE else Ui.TEXT, true).apply {
                background = if (active) Ui.rounded(Ui.ACCENT, 16, this@MainActivity)
                             else Ui.rounded(Ui.FILL, 16, this@MainActivity)
                setPadding(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7),
                    Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7))
                layoutParams = LinearLayout.LayoutParams(-2, -2)
                    .apply { rightMargin = Ui.dp(this@MainActivity, 8) }
                setOnClickListener { loadChart(chart) }
            })
        }
        return chips
    }

    /** 搜索源筛选 chips：全部/酷我/网易云/QQ/汽水/Spotify/插件，切换只搜该源 */
    private fun searchChips(): View {
        val sources = listOf("all" to "全部", "kuwo" to "酷我", "netease" to "网易云",
            "qq" to "QQ", "qishui" to "汽水", "spotify" to "Spotify", "plugin" to "插件")
        val row = Ui.row(this).apply {
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 12)) }
        sources.forEach { (key, label) ->
            val active = key == searchSource
            row.addView(Ui.text(this, label, 14f,
                if (active) Color.WHITE else Ui.TEXT, true).apply {
                background = if (active) Ui.rounded(Ui.ACCENT, 16, this@MainActivity)
                             else Ui.rounded(Ui.FILL, 16, this@MainActivity)
                setPadding(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7),
                    Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7))
                layoutParams = LinearLayout.LayoutParams(-2, -2)
                    .apply { rightMargin = Ui.dp(this@MainActivity, 8) }
                setOnClickListener {
                    if (searchSource != key && lastKeyword.isNotEmpty())
                        doSearch(lastKeyword, key)
                }
            })
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = RecyclerView.LayoutParams(-1, -2)
            addView(row)
        }
    }

    private fun doSearch(kw: String, source: String = "all") {
        tab = "search"
        searchSource = source
        lastKeyword = kw
        Library.addSearchHistory(this, kw)
        val sourceName = mapOf("kuwo" to "酷我", "netease" to "网易云", "qq" to "QQ",
            "qishui" to "汽水", "spotify" to "Spotify", "plugin" to "插件")[source]
        titleView.text = "搜索"
        subtitleView.text = if (sourceName == null) "「$kw」" else "「$kw」· 只搜$sourceName"
        showLoading()
        thread {
            try {
                val songs = if (source == "all") Api.search(kw)
                            else Api.searchSource(kw, source)
                main.post { if (tab == "search" && lastKeyword == kw)
                    showSongs(songs,
                        if (sourceName == null) "没搜到，换个关键词试试"
                        else "$sourceName 没搜到，换个源或关键词试试",
                        header = searchChips()) }
            } catch (e: Exception) {
                main.post { if (tab == "search" && lastKeyword == kw)
                    showSongs(emptyList(), "搜索失败：${e.message}", header = searchChips()) }
            }
        }
    }

    private fun showLoading() {
        recycler.visibility = View.GONE; scrollView.visibility = View.VISIBLE
        listBox.removeAllViews()
        listBox.addView(Ui.text(this, "加载中…", 15f, Ui.SUB).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(this@MainActivity, 40), 0, 0) })
    }

    /** 长按歌曲菜单：收藏/下载/加入歌单/搜歌手/分享（真实功能） */
    fun songMenu(song: Song) {
        val options = arrayOf(
            if (Store.isFavorite(this, song)) "取消收藏" else "收藏",
            "下载", "保存封面到相册", "加入本地歌单", "歌手页「${song.artist}」",
            "专辑页「${song.album}」", "分享")
        android.app.AlertDialog.Builder(this).setTitle(song.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> { Store.toggleFavorite(this, song)
                        Toast.makeText(this, "已更新收藏", Toast.LENGTH_SHORT).show() }
                    1 -> { Toast.makeText(this, "开始下载…", Toast.LENGTH_SHORT).show()
                        Downloader.download(this, song) { _, msg ->
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } }
                    2 -> CoverSaver.save(this, song) { _, msg ->
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
                    3 -> {
                        val names = Library.localPlaylists(this).map { it.first }
                        if (names.isEmpty()) {
                            Library.addToLocalPlaylist(this, "我喜欢的歌单", song)
                            Toast.makeText(this, "已加入「我喜欢的歌单」", Toast.LENGTH_SHORT).show()
                        } else android.app.AlertDialog.Builder(this).setTitle("加入歌单")
                            .setItems(names.toTypedArray()) { _, i ->
                                Library.addToLocalPlaylist(this, names[i], song)
                                Toast.makeText(this, "已加入「${names[i]}」", Toast.LENGTH_SHORT).show()
                            }.show()
                    }
                    4 -> showArtist(song.artist)
                    5 -> if (song.album.isNotEmpty()) showAlbum(song.album, song.artist)
                         else Toast.makeText(this, "这首歌没有专辑信息", Toast.LENGTH_SHORT).show()
                    6 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "${song.name} - ${song.artist}（Coda 分享）")
                    }, "分享歌曲"))
                }
            }.show()
    }

    private inner class SongAdapter(
        private val songs: List<Song>, private val header: View?
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        inner class Holder(val row: LinearLayout, val cover: ImageView,
                           val name: TextView, val sub: TextView, val heart: IconView)
            : RecyclerView.ViewHolder(row)
        inner class HeaderHolder(v: View) : RecyclerView.ViewHolder(v)
        override fun getItemViewType(pos: Int) = if (header != null && pos == 0) 1 else 0
        override fun getItemCount() = songs.size + if (header != null) 1 else 0
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            if (type == 1) return HeaderHolder(header!!)
            val row = Ui.row(this@MainActivity).apply {
                setPadding(Ui.dp(this@MainActivity, 4), Ui.dp(this@MainActivity, 7),
                    Ui.dp(this@MainActivity, 4), Ui.dp(this@MainActivity, 7))
                layoutParams = RecyclerView.LayoutParams(-1, -2)
            }
            val cover = ImageView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 50), Ui.dp(this@MainActivity, 50))
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.rounded(Color.parseColor("#E5E5EA"), 8, this@MainActivity)
                clipToOutline = true
            }
            val texts = Ui.col(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    .apply { leftMargin = Ui.dp(this@MainActivity, 12) } }
            val name = Ui.text(this@MainActivity, "", 16f, Ui.TEXT)
            val sub = Ui.text(this@MainActivity, "", 13f, Ui.SUB)
            texts.addView(name); texts.addView(sub)
            val heart = IconView(this@MainActivity, "heart", Ui.SUB).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 36), Ui.dp(this@MainActivity, 36))
                setPadding(Ui.dp(this@MainActivity, 7), Ui.dp(this@MainActivity, 7),
                    Ui.dp(this@MainActivity, 7), Ui.dp(this@MainActivity, 7))
            }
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
            holder.heart.setColor(if (Store.isFavorite(this@MainActivity, song)) Ui.ACCENT else Ui.SUB)
            holder.heart.setOnClickListener {
                val f = Store.toggleFavorite(this@MainActivity, song)
                holder.heart.setColor(if (f) Ui.ACCENT else Ui.SUB)
            }
            holder.row.setOnClickListener {
                Queue.songs = songs
                Queue.status = "加载中…"
                startService(Intent(this@MainActivity, PlaybackService::class.java))
                playViaService(idx)
                refreshBottom()
            }
            holder.row.setOnLongClickListener { songMenu(song); true }
        }
    }

    private fun showSongs(songs: List<Song>, emptyTip: String, header: View? = null) {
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

    fun playViaService(idx: Int) {
        val c = controller
        if (c != null) {
            Queue.index = idx - 1
            c.sendCustomCommand(androidx.media3.session.SessionCommand(
                PlaybackService.CMD_NEXT, Bundle.EMPTY), Bundle.EMPTY)
        } else {
            Queue.index = idx
            thread { Thread.sleep(600); main.post { playViaService(idx) } }
        }
        refreshBottom()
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
        bottomBar.visibility = if (Store.bool(this, "bottomBar", true)) View.VISIBLE else View.GONE
        bottomTitle.text = song.name
        bottomArtist.text = Queue.status.ifEmpty { song.artist }
        Ui.loadCover(bottomCover, song.cover)
        // 播放/暂停图标切换（重建图标视图内容）
        val playing = controller?.isPlaying == true
        val idx = bottomBar.indexOfChild(playIcon)
        val fresh = IconView(this, if (playing) "pause" else "play", Ui.TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 34), Ui.dp(this@MainActivity, 34))
            setPadding(Ui.dp(this@MainActivity, 5), Ui.dp(this@MainActivity, 5),
                Ui.dp(this@MainActivity, 5), Ui.dp(this@MainActivity, 5))
            setOnClickListener { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
        }
        bottomBar.removeViewAt(idx); bottomBar.addView(fresh, idx); playIcon = fresh
    }

    private val ticker = object : Runnable {
        override fun run() { refreshBottom(); main.postDelayed(this, 1000) }
    }
    override fun onResume() { super.onResume(); refreshBottom(); main.post(ticker) }
    override fun onPause() { main.removeCallbacks(ticker); super.onPause() }
    override fun onDestroy() { controller?.release(); super.onDestroy() }
}
