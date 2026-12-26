package com.kan.zhuigeman

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.net.URL
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val pool = Executors.newFixedThreadPool(4)
    private val imgCache = object : LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap>) = size > 60
    }
    private lateinit var topBar: LinearLayout
    private lateinit var grid: GridView
    private lateinit var status: TextView
    private lateinit var detailPanel: LinearLayout
    private var channels: List<Channel> = emptyList()
    private var currentItems: List<Item> = emptyList()
    private var mode = "latest" // latest | channel | search | fav | history
    private var channelId = ""
    private var page = 1
    private var detail: Detail? = null
    private var posterAdapter: PosterAdapter? = null
    private var selectedPos = 0
    private var topBarFocusedOnce = false
    private var partIndex = 0
    private var lastItem: Item? = null
    // 首字母搜索：本地索引（预取最新/各分类）+ 接口并行，防抖+缓存+过期结果丢弃
    private val apiPool = Executors.newCachedThreadPool()
    private val indexItems = LinkedHashMap<String, Item>()
    private val searchCache = HashMap<String, List<Item>>()
    private val handler = Handler(Looper.getMainLooper())
    private var searchPanel: LinearLayout? = null
    private var queryLabel: TextView? = null
    private var query = ""
    private var searchSeq = 0
    private var searchResults: List<Item> = emptyList()
    private var searchSelectedPos = 0
    private var todayChannelId = ""

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#14141c"))
            setPadding(dp(28), dp(18), dp(28), dp(18))
        }
        val title = TextView(this).apply {
            text = "追个漫"; textSize = 30f; setTextColor(Color.WHITE)
        }
        root.addView(title)
        topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val scroll = HorizontalScrollView(this).apply { isFocusable = false; descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS; addView(topBar) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, dp(52)))
        status = TextView(this).apply { setTextColor(Color.parseColor("#aaaaaa")); textSize = 15f }
        root.addView(status)
        searchPanel = buildSearchPanel(); root.addView(searchPanel)
        grid = GridView(this).apply {
            id = View.generateViewId()
            numColumns = 6; horizontalSpacing = dp(14); verticalSpacing = dp(14)
            setPadding(0, dp(10), 0, dp(10)); clipToPadding = false
            // TV 焦点模型：GridView 自己拿焦点管选中，格子绝不能 focusable，
            // 否则焦点进格子后 OK 点击被格子吞掉、列表也不跟随滚动（实机点不动根源）
            isFocusable = true; isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            
            setDrawSelectorOnTop(true)
            selector = GradientDrawable().apply {
                setColor(Color.parseColor("#33ff5a3c"))
                setStroke(dp(4), Color.parseColor("#ff5a3c")); cornerRadius = dp(10).toFloat()
            }
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        detailPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setBackgroundColor(Color.parseColor("#1d1d28")); setPadding(dp(24), dp(18), dp(24), dp(18))
        }
        root.addView(detailPanel, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        Updater.checkOnLaunch(this)

        grid.setOnItemClickListener { _, _, pos, _ -> currentItems.getOrNull(pos)?.let { openDetail(it) } }
        grid.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedPos = pos
                // 焦点接近底部就预加载下一页（遥控器翻页不靠触摸滚动事件）
                if (pos >= currentItems.size - 12 && mode == "channel") loadMore()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        grid.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView?, s: Int) {}
            override fun onScroll(v: AbsListView?, first: Int, count: Int, total: Int) {
                if (total > 0 && first + count >= total - 6 && mode == "channel") loadMore()
            }
        })
        buildTopBar()
        loadLatest()
        pool.execute {
            try { channels = Api.channels(); runOnUiThread { buildTopBar() }
                // 预取建首字母索引：最新 3 页 + 每分类第 1 页并行，搜时本地秒出
                (2..3).forEach { pg -> apiPool.execute { try { feedIndex(Api.latest(pg)) } catch (e: Exception) {} } }
                channels.forEach { ch -> apiPool.execute { try { feedIndex(Api.videos(ch.id, 1, "time")) } catch (e: Exception) {} } }
            }
            catch (e: Exception) { /* 分类拉不到不影响最新 */ }
        }
    }

    private fun btn(text: String, onClick: () -> Unit) = Button(this).apply {
        id = View.generateViewId(); nextFocusDownId = grid.id
        this.text = text; textSize = 16f; setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#2a2a3a")); cornerRadius = dp(20).toFloat()
        }
        setOnFocusChangeListener { v, has ->
            (v.background as GradientDrawable).setColor(
                Color.parseColor(if (has) "#ff5a3c" else "#2a2a3a"))
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, dp(44)).apply { rightMargin = dp(10) }
    }

    private fun buildTopBar() {
        topBar.removeAllViews()
        topBar.addView(btn("今日国漫") { loadLatest() })
        channels.forEach { ch -> topBar.addView(btn(ch.name) { loadChannel(ch) }) }
        topBar.addView(btn("搜索") { showSearch() })
        topBar.addView(btn("收藏") { showLocal("fav") })
        topBar.addView(btn("历史") { showLocal("history") })
        topBar.getChildAt(0)?.let { grid.nextFocusUpId = it.id }
        if (!topBarFocusedOnce) { topBarFocusedOnce = true; topBar.getChildAt(0)?.requestFocus() }
    }

    private fun feedIndex(items: List<Item>) {
        synchronized(indexItems) {
            items.forEach { indexItems[it.id] = it }
            while (indexItems.size > 2000) indexItems.remove(indexItems.keys.first())
        }
    }
    private fun showGrid(items: List<Item>, msg: String) {
        feedIndex(items)
        detailPanel.visibility = View.GONE; grid.visibility = View.VISIBLE
        currentItems = items; status.text = msg; selectedPos = 0
        val ad = posterAdapter
        if (ad == null) { posterAdapter = PosterAdapter(items.toMutableList()); grid.adapter = posterAdapter }
        else ad.setItems(items)
        if (items.isNotEmpty()) grid.setSelection(0)
    }

    private fun loadLatest() {
        mode = "latest"; page = 1; status.text = "加载今日国漫更新…"
        hideSearch()
        pool.execute {
            try {
                if (channels.isEmpty()) channels = Api.channels()
                val guoman = channels.firstOrNull { it.name.contains("国漫") || it.name.contains("国产") }
                todayChannelId = guoman?.id ?: ""
                val week = arrayOf("周日","周一","周二","周三","周四","周五","周六")[Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1]
                val today = SimpleDateFormat("MM-dd", Locale.CHINA).format(Date())
                // 今日国漫只显示今日更新的国漫：只取国漫分类、只留今日更新，
                // 非今日/剧场版/电影全过滤；今日不足只显示有的，不拿旧内容或全站最新凑数
                // 国漫分类按更新时间拉前 2 页，今日更新的都在前面
                val gm = if (guoman == null) emptyList() else try {
                    Api.videos(guoman.id, 1, "time") + Api.videos(guoman.id, 2, "time")
                } catch (e: Exception) { emptyList() }
                feedIndex(gm)
                val full = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
                val items = if (guoman == null) emptyList() else gm.filter {
                    (it.updated.contains(today) || it.updated.contains(full) ||
                        it.updated.contains(week) || it.updated.contains("今天")) &&
                    !it.name.contains("剧场版") && !it.remark.contains("剧场版") &&
                    !it.name.contains("电影版")
                }.distinctBy { it.id }
                runOnUiThread { buildTopBar(); showGrid(items,
                    if (items.isEmpty()) "今日（$week）暂无国漫更新"
                    else "今日国漫更新 · $week · ${items.size} 部") }
            } catch (e: Exception) { runOnUiThread { status.text = "加载失败：${e.message}（检查网络后重试）" } }
        }
    }
    private fun loadChannel(ch: Channel) {
        hideSearch(); mode = "channel"; channelId = ch.id; page = 1; status.text = "加载中…"
        pool.execute {
            try { val items = Api.videos(ch.id, 1); runOnUiThread { showGrid(items, ch.name) } }
            catch (e: Exception) { runOnUiThread { status.text = "加载失败：${e.message}" } }
        }
    }
    private var loadingMore = false
    private fun loadMore() {
        if (loadingMore) return; loadingMore = true
        val next = page + 1
        pool.execute {
            try {
                val items = when { mode == "latest" && todayChannelId.isNotEmpty() -> Api.videos(todayChannelId, next, "time"); mode == "latest" -> Api.latest(next); else -> Api.videos(channelId, next) }
                runOnUiThread {
                    loadingMore = false
                    if (items.isNotEmpty()) {
                        page = next; currentItems = currentItems + items
                        posterAdapter?.addItems(items)
                    }
                }
            } catch (e: Exception) { loadingMore = false }
        }
    }
    private fun showLocal(which: String) {
        hideSearch(); mode = which
        val items = if (which == "fav") Store.favorites(this) else Store.historyItems(this)
        showGrid(items, if (items.isEmpty()) "暂无${if (which == "fav") "收藏" else "观看历史"}"
                        else if (which == "fav") "我的收藏" else "观看历史")
    }
    private fun buildSearchPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setBackgroundColor(Color.parseColor("#1d1d28")); setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        queryLabel = TextView(this).apply { setTextColor(Color.WHITE); textSize = 22f }
        panel.addView(queryLabel)
        val keys = ("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789").map { it.toString() } + listOf("退格", "清空")
        val kb = GridView(this).apply {
            numColumns = 10; horizontalSpacing = dp(8); verticalSpacing = dp(8)
            isFocusable = true; isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setDrawSelectorOnTop(true)
            selector = GradientDrawable().apply {
                setColor(Color.parseColor("#33ff5a3c"))
                setStroke(dp(4), Color.parseColor("#ff5a3c")); cornerRadius = dp(8).toFloat()
            }
            adapter = object : BaseAdapter() {
                override fun getCount() = keys.size
                override fun getItem(p: Int) = keys[p]
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                    val tv = (cv as? TextView) ?: TextView(this@MainActivity).apply {
                        gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 20f
                        setPadding(0, dp(10), 0, dp(10)); isFocusable = false; isClickable = false
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#2a2a3a")); cornerRadius = dp(8).toFloat() }
                    }
                    tv.text = keys[p]; return tv
                }
            }
            setOnItemClickListener { _, _, pos, _ ->
                when (keys[pos]) {
                    "退格" -> if (query.isNotEmpty()) query = query.dropLast(1)
                    "清空" -> query = ""
                    else -> if (query.length < 12) query += keys[pos].lowercase()
                }
                onQueryChanged()
            }
        }
        panel.addView(kb, LinearLayout.LayoutParams(-1, dp(210)))
        panel.tag = kb
        return panel
    }

    private fun hideSearch() { searchPanel?.visibility = View.GONE }
    private fun showSearch() {
        mode = "search"
        detailPanel.visibility = View.GONE; grid.visibility = View.VISIBLE
        searchPanel?.visibility = View.VISIBLE
        // 保留上次已输入字母与结果，再进搜索不清空
        if (query.isEmpty()) {
            queryLabel?.text = "首字母搜索：输入剧名首字母，如 dpcq = 斗破苍穹"
        } else {
            queryLabel?.text = "首字母：${query.uppercase()}"
            if (searchResults.isNotEmpty()) showGrid(searchResults,
                "首字母「${query.uppercase()}」· ${searchResults.size} 部")
            searchPanel?.visibility = View.VISIBLE
        }
        status.text = "字母键盘选字 · 下键到结果 · 返回键关闭搜索"
        (searchPanel?.tag as? GridView)?.post { (searchPanel?.tag as GridView).requestFocus() }
    }
    // 从详情返回拼音搜索页：恢复字母、结果列表与选中位置，焦点回结果
    private fun backToSearch() {
        detailPanel.visibility = View.GONE; grid.visibility = View.VISIBLE
        searchPanel?.visibility = View.VISIBLE
        queryLabel?.text = if (query.isEmpty()) "首字母搜索：输入剧名首字母，如 dpcq = 斗破苍穹"
            else "首字母：${query.uppercase()}"
        if (searchResults.isNotEmpty()) {
            currentItems = searchResults
            posterAdapter?.setItems(searchResults)
            status.text = "首字母「${query.uppercase()}」· ${searchResults.size} 部"
        }
        grid.post { grid.requestFocus()
            if (searchResults.isNotEmpty())
                grid.setSelection(searchSelectedPos.coerceIn(0, searchResults.size - 1)) }
    }

    private val debounce = Runnable { runSearch() }
    private fun onQueryChanged() {
        queryLabel?.text = if (query.isEmpty()) "首字母搜索：输入剧名首字母，如 dpcq = 斗破苍穹"
            else "首字母：${query.uppercase()}"
        handler.removeCallbacks(debounce)
        if (query.isEmpty()) { searchSeq++; return }
        // 本地索引即时出结果，接口结果随后合并
        val local = localMatch(query); searchResults = local
        showGrid(local, "首字母「${query.uppercase()}」本地结果…")
        searchPanel?.visibility = View.VISIBLE
        handler.postDelayed(debounce, 350)
    }
    private fun localMatch(q: String): List<Item> {
        val snapshot = synchronized(indexItems) { indexItems.values.toList() }
        return snapshot.map { it to Pinyin.score(it.name, q) }
            .filter { it.second > 0 }.sortedByDescending { it.second }
            .map { it.first }.take(30)
    }
    private fun runSearch() {
        val q = query; if (q.isEmpty()) return
        searchCache[q]?.let { searchResults = it; showGrid(it, "首字母「${q.uppercase()}」· ${it.size} 部"); searchPanel?.visibility = View.VISIBLE; return }
        val seq = ++searchSeq
        apiPool.execute {
            // 本地首字母匹配与接口搜索并行，合并去重（本地优先）
            val local = localMatch(q)
            val remote = try { Api.search(q) } catch (e: Exception) { emptyList() }
            // 接口模糊结果过滤：只留首字母精确对上的，精确排序在前
            val merged = (local + remote.filter { Pinyin.score(it.name, q) > 0 })
                .distinctBy { it.id }
                .sortedByDescending { Pinyin.score(it.name, q) }.take(30)
            feedIndex(remote); searchCache[q] = merged
            runOnUiThread {
                if (seq != searchSeq || q != query || mode != "search") return@runOnUiThread
                searchResults = merged
                showGrid(merged, if (merged.isEmpty()) "没找到首字母「${q.uppercase()}」开头的剧，少输几位试试"
                    else "首字母「${q.uppercase()}」· ${merged.size} 部")
                searchPanel?.visibility = View.VISIBLE
            }
        }
    }

    private fun openDetail(item: Item) {
        if (mode == "search") { searchResults = currentItems; searchSelectedPos = selectedPos }
        status.text = "加载详情…"
        pool.execute {
            try {
                val d = Api.detail(item.id)
                runOnUiThread { detail = d; lastItem = item
                val prog = Store.progress(this, d.id)
                partIndex = if (prog != null) d.parts.indexOfFirst { it.play == prog.optString("play") }.coerceAtLeast(0) else 0
                renderDetail(item) }
            } catch (e: Exception) { runOnUiThread { status.text = "详情加载失败：${e.message}" } }
        }
    }

    private fun renderDetail(item: Item) {
        val d = detail ?: return
        hideSearch() // 详情页不叠拼音面板，返回时再恢复
        grid.visibility = View.GONE; detailPanel.visibility = View.VISIBLE
        detailPanel.removeAllViews()
        val head = TextView(this).apply {
            text = "${d.name}  ${d.remark}  ${d.year}"; textSize = 26f; setTextColor(Color.WHITE)
        }
        detailPanel.addView(head)
        if (d.content.isNotEmpty()) detailPanel.addView(TextView(this).apply {
            text = d.content; textSize = 15f; setTextColor(Color.parseColor("#bbbbbb")); maxLines = 3
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val favBtn = btn(if (Store.isFavorite(this, d.id)) "★ 已收藏" else "☆ 收藏") {}
        favBtn.setOnClickListener {
            val on = Store.toggleFavorite(this, Item(d.id, d.name, d.pic, d.remark, d.year))
            favBtn.text = if (on) "★ 已收藏" else "☆ 收藏"
        }
        row.addView(favBtn)
        val prog = Store.progress(this, d.id)
        if (prog != null) row.addView(btn("继续看 ${prog.optString("epLabel")} · ${Store.fmtMs(prog.optLong("posMs"))}" +
            if (prog.optLong("durMs") > 0) "/${Store.fmtMs(prog.optLong("durMs"))}" else "") {
            val pi = d.parts.indexOfFirst { it.play == prog.optString("play") }.coerceAtLeast(0)
            playEpisode(pi, prog.optInt("epIndex"), prog.optLong("posMs"))
        })
        // 跳过片头片尾设置
        var (intro, outro) = Store.skip(this, d.id)
        val skipLabel = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 16f
            text = "跳片头 ${intro}秒 · 跳片尾 ${outro}秒"
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(16); gravity = Gravity.CENTER_VERTICAL }
        }
        fun adjust(isIntro: Boolean, delta: Int) {
            if (isIntro) intro = (intro + delta).coerceIn(0, 600) else outro = (outro + delta).coerceIn(0, 600)
            Store.saveSkip(this, d.id, intro, outro)
            skipLabel.text = "跳片头 ${intro}秒 · 跳片尾 ${outro}秒"
        }
        row.addView(btn("片头-10") { adjust(true, -10) })
        row.addView(btn("片头+10") { adjust(true, 10) })
        row.addView(btn("片尾-10") { adjust(false, -10) })
        row.addView(btn("片尾+10") { adjust(false, 10) })
        row.addView(skipLabel)
        detailPanel.addView(row, LinearLayout.LayoutParams(-1, dp(56)))
        // 线路
        if (d.parts.size > 1) {
            val lineRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            d.parts.forEachIndexed { i, p ->
                lineRow.addView(btn((if (i == partIndex) "● " else "") + p.playZh) {
                    partIndex = i; renderDetail(item)
                })
            }
            detailPanel.addView(HorizontalScrollView(this).apply { addView(lineRow) },
                LinearLayout.LayoutParams(-1, dp(52)))
        }
        // 选集
        val part = d.parts.getOrNull(partIndex)
        if (part == null) {
            detailPanel.addView(TextView(this).apply { text = "暂无播放线路"; setTextColor(Color.WHITE) })
        } else {
            val epGrid = GridView(this).apply {
                numColumns = 8; horizontalSpacing = dp(10); verticalSpacing = dp(10)
                isFocusable = true; isFocusableInTouchMode = true
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                ; setDrawSelectorOnTop(true)
                selector = GradientDrawable().apply {
                    setColor(Color.parseColor("#33ff5a3c"))
                    setStroke(dp(4), Color.parseColor("#ff5a3c")); cornerRadius = dp(8).toFloat()
                }
                adapter = object : BaseAdapter() {
                    override fun getCount() = part.episodes.size
                    override fun getItem(p: Int) = part.episodes[p]
                    override fun getItemId(p: Int) = p.toLong()
                    override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                        val tv = (cv as? TextView) ?: TextView(this@MainActivity).apply {
                            gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 16f
                            setPadding(0, dp(14), 0, dp(14))
                            isFocusable = false; isClickable = false
                            background = GradientDrawable().apply {
                                setColor(Color.parseColor("#2a2a3a")); cornerRadius = dp(8).toFloat()
                            }
                        }
                        val ep = Store.epProgress(this@MainActivity, d.id, part.play, p)
                        val pos = ep?.optLong("posMs") ?: 0; val dur = ep?.optLong("durMs") ?: 0
                        tv.text = when {
                            dur > 0 && pos > dur * 95 / 100 -> part.episodes[p] + " ✓"
                            pos > 5000 -> part.episodes[p] + " ▶" + Store.fmtMs(pos)
                            else -> part.episodes[p]
                        }
                        return tv
                    }
                }
                setOnItemClickListener { _, _, pos, _ ->
                    playEpisode(partIndex, pos, Store.epResumeMs(this@MainActivity, d.id, part.play, pos)) }
            }
            detailPanel.addView(epGrid, LinearLayout.LayoutParams(-1, 0, 1f))
            epGrid.post { epGrid.requestFocus()
                if (part.episodes.isNotEmpty()) {
                    val prog2 = Store.progress(this, d.id)
                    val sel = if (prog2 != null && prog2.optString("play") == part.play)
                        prog2.optInt("epIndex").coerceIn(0, part.episodes.size - 1) else 0
                    epGrid.setSelection(sel)
                } }
        }
        status.text = "返回键回列表"
    }

    private fun playEpisode(partIdx: Int, epIdx: Int, resumeMs: Long) {
        val d = detail ?: return
        val part = d.parts.getOrNull(partIdx) ?: return
        val (intro, outro) = Store.skip(this, d.id)
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("id", d.id); putExtra("name", d.name); putExtra("pic", d.pic)
            putExtra("play", part.play)
            putExtra("episodes", part.episodes.toTypedArray())
            putExtra("epIndex", epIdx); putExtra("resumeMs", resumeMs)
            putExtra("introSec", intro); putExtra("outroSec", outro)
        })
    }

    override fun onResume() {
        super.onResume()
        // 从播放页返回：刷新继续看/选集进度标记与历史列表
        val item = lastItem
        if (detailPanel.visibility == View.VISIBLE && item != null && detail != null) renderDetail(item)
        else if (mode == "history") showLocal("history")
    }

    override fun onBackPressed() {
        if (searchPanel?.visibility == View.VISIBLE && detailPanel.visibility != View.VISIBLE) {
            hideSearch(); loadLatest()
        } else if (detailPanel.visibility == View.VISIBLE) {
            if (mode == "search") backToSearch()
            else {
                detailPanel.visibility = View.GONE; grid.visibility = View.VISIBLE
                status.text = ""; grid.post { grid.requestFocus(); grid.setSelection(selectedPos) }
            }
        } else super.onBackPressed()
    }

    inner class PosterAdapter(private val items: MutableList<Item>) : BaseAdapter() {
        fun setItems(newItems: List<Item>) { items.clear(); items.addAll(newItems); notifyDataSetChanged() }
        fun addItems(newItems: List<Item>) { items.addAll(newItems); notifyDataSetChanged() }
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val item = items[p]
            val box = (cv as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                isFocusable = false; isClickable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                setPadding(dp(6), dp(6), dp(6), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT); cornerRadius = dp(10).toFloat()
                }
                addView(ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(-1, dp(190))
                })
                addView(TextView(this@MainActivity).apply {
                    setTextColor(Color.WHITE); textSize = 16f; maxLines = 1
                })
                addView(TextView(this@MainActivity).apply {
                    setTextColor(Color.parseColor("#999999")); textSize = 13f; maxLines = 1
                })
            }
            val img = box.getChildAt(0) as ImageView
            (box.getChildAt(1) as TextView).text = item.name
            (box.getChildAt(2) as TextView).text =
                listOf(item.remark, item.year).filter { it.isNotEmpty() }.joinToString(" · ")
            img.setImageBitmap(null); img.tag = item.pic
            val cached = imgCache[item.pic]
            if (cached != null) img.setImageBitmap(cached)
            else if (item.pic.startsWith("http")) pool.execute {
                try {
                    // 低配电视（3GB 运存）海报降采样到约 300px 宽，防爆内存
                    val bytes = URL(item.pic).openStream().readBytes()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= 300) sample *= 2
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample })
                    if (bmp != null) { imgCache[item.pic] = bmp
                        runOnUiThread { if (img.tag == item.pic) img.setImageBitmap(bmp) } }
                } catch (e: Exception) { /* 海报失败留空 */ }
            }
            return box
        }
    }
}
