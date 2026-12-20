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
        if (cached.isNotEmpty()) showSongs(cached, "", header = homeHeader(chart)) else showLoading()
        thread {
            try {
                val songs = Api.chart(chart.second)
                Store.cacheSongs(this, "chart" + chart.second, songs)
                val playlists = try { Api.myPlaylists() } catch (e: Exception) { emptyList() }
                main.post { if (tab == "home") showSongs(songs, "加载失败，检查网络后重试",
                    header = homeHeader(chart, playlists)) }
            } catch (e: Exception) {
                main.post { if (tab == "home" && cached.isEmpty())
                    showSongs(emptyList(), "加载失败：${e.message}", header = homeHeader(chart)) }
            }
        }
    }

    private fun homeHeader(chart: Pair<String, Int>,
                           playlists: List<Pair<String, String>> = emptyList()): View {
        val box = Ui.col(this).apply { layoutParams = RecyclerView.LayoutParams(-1, -2) }
        // 每日推荐大卡（iOS FeaturedCard 风格）
        val card = Ui.row(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#FA2D48"), Color.parseColor("#FC5C7D"),
                    Color.parseColor("#8E2DE2")))
            (background as android.graphics.drawable.GradientDrawable).cornerRadius =
                Ui.dp(this@MainActivity, 20).toFloat()
            setPadding(Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 20),
                Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 20))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { bottomMargin = Ui.dp(this@MainActivity, 14) }
            setOnClickListener { loadChart(chart) }
        }
        val ct = Ui.col(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        ct.addView(Ui.text(this, "每日推荐", 22f, Color.WHITE, true))
        ct.addView(Ui.text(this, "${chart.first} · 为你精选", 14f, Color.argb(220, 255, 255, 255)))
        card.addView(ct)
        card.addView(IconView(this, "play", Color.WHITE).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 40), Ui.dp(this@MainActivity, 40)) })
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

        // 听歌统计（简版报告，真实数据）
        val favArtist = Store.history(this).groupingBy { it.artist }.eachCount()
            .maxByOrNull { it.value }?.key ?: "—"
        listBox.addView(sectionTitle("听歌报告"))
        val report = groupCard()
        report.addView(groupedRow("wave", "累计播放", "${Library.totalPlays(this)} 次", inGroup = true) { })
        report.addView(separator())
        report.addView(groupedRow("person", "最常听的歌手", favArtist, inGroup = true) {
            if (favArtist != "—") doSearch(favArtist) })
        listBox.addView(report)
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

    private fun doSearch(kw: String) {
        tab = "search"
        Library.addSearchHistory(this, kw)
        titleView.text = "搜索"; subtitleView.text = "「$kw」"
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

    /** 长按歌曲菜单：收藏/下载/加入歌单/搜歌手/分享（真实功能） */
    fun songMenu(song: Song) {
        val options = arrayOf(
            if (Store.isFavorite(this, song)) "取消收藏" else "收藏",
            "下载", "加入本地歌单", "歌手页「${song.artist}」",
            "专辑页「${song.album}」", "分享")
        android.app.AlertDialog.Builder(this).setTitle(song.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> { Store.toggleFavorite(this, song)
                        Toast.makeText(this, "已更新收藏", Toast.LENGTH_SHORT).show() }
                    1 -> { Toast.makeText(this, "开始下载…", Toast.LENGTH_SHORT).show()
                        Downloader.download(this, song) { _, msg ->
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } }
                    2 -> {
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
                    3 -> showArtist(song.artist)
                    4 -> if (song.album.isNotEmpty()) showAlbum(song.album, song.artist)
                         else Toast.makeText(this, "这首歌没有专辑信息", Toast.LENGTH_SHORT).show()
                    5 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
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
