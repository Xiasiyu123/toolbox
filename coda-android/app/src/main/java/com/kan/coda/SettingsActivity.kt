package com.kan.coda

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.File
import kotlin.concurrent.thread

/**
 * 设置页：按 iOS Coda 截图样式——顶部拼图图标+完成、大标题、
 * 账号管理彩色渐变卡、白色圆角分组卡、红色图标行。
 */
class SettingsActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var box: LinearLayout
    private var page: () -> Unit = { showMain() }
    private val RED = Color.parseColor("#F04438")
    private val PAGE_BG = Color.parseColor("#F2F2F7")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        Api.appContext = applicationContext
        val root = Ui.col(this).apply { setBackgroundColor(if (Ui.dark) Color.parseColor("#1C1C1E") else PAGE_BG) }
        // 顶部：拼图图标 + 完成
        val bar = Ui.row(this).apply {
            setPadding(Ui.dp(this@SettingsActivity, 20), Ui.dp(this@SettingsActivity, 14),
                Ui.dp(this@SettingsActivity, 20), Ui.dp(this@SettingsActivity, 6))
        }
        bar.addView(IconView(this, "puzzle", RED).apply {
            background = Ui.liquidGlass(this@SettingsActivity, 24)
            setPadding(Ui.dp(this@SettingsActivity, 11), Ui.dp(this@SettingsActivity, 11),
                Ui.dp(this@SettingsActivity, 11), Ui.dp(this@SettingsActivity, 11))
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@SettingsActivity, 48), Ui.dp(this@SettingsActivity, 48))
            setOnClickListener { showPlugins() }
        })
        bar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        bar.addView(Ui.text(this, "完成", 17f, RED, true).apply {
            background = Ui.liquidGlass(this@SettingsActivity, 24)
            setPadding(Ui.dp(this@SettingsActivity, 22), Ui.dp(this@SettingsActivity, 10),
                Ui.dp(this@SettingsActivity, 22), Ui.dp(this@SettingsActivity, 10))
            setOnClickListener { finish() }
        })
        root.addView(bar)
        root.addView(Ui.text(this, "设置", 36f, Ui.TEXT, true).apply {
            setPadding(Ui.dp(this@SettingsActivity, 20), Ui.dp(this@SettingsActivity, 6), 0, Ui.dp(this@SettingsActivity, 4)) })
        val scroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        box = Ui.col(this).apply {
            setPadding(Ui.dp(this@SettingsActivity, 20), 0, Ui.dp(this@SettingsActivity, 20), Ui.dp(this@SettingsActivity, 30)) }
        scroll.addView(box)
        root.addView(scroll)
        setContentView(root)
        showMain()
    }

    override fun onResume() { super.onResume(); if (::box.isInitialized) page() }

    // ---------- 基础控件 ----------
    private fun section(t: String) = Ui.text(this, t, 17f, Ui.SUB, true).apply {
        setPadding(Ui.dp(this@SettingsActivity, 4), Ui.dp(this@SettingsActivity, 22), 0, Ui.dp(this@SettingsActivity, 10)) }

    private fun card(): LinearLayout = Ui.col(this).apply {
        background = Ui.rounded(if (Ui.dark) Color.parseColor("#2C2C2E") else Color.WHITE, 24, this@SettingsActivity)
        setPadding(Ui.dp(this@SettingsActivity, 18), Ui.dp(this@SettingsActivity, 6),
            Ui.dp(this@SettingsActivity, 18), Ui.dp(this@SettingsActivity, 6))
    }

    private fun row(icon: String, label: String, value: String = "", red: Boolean = false,
                    last: Boolean = false, onClick: () -> Unit): View {
        val wrap = Ui.col(this)
        val r = Ui.row(this).apply {
            setPadding(0, Ui.dp(this@SettingsActivity, 14), 0, Ui.dp(this@SettingsActivity, 14))
            setOnClickListener { onClick() }
        }
        val iconName = when (icon) {
            "👤" -> "person"; "⬆" -> "share"; "⬇" -> "download"; "🖌", "🎨" -> "paint"
            "🎤", "🔤" -> "music"; "〰" -> "wave"; "🎚", "🎧" -> "slider"; "🎵" -> "music"
            "🚗" -> "car"; "📡" -> "wave"; "🧩" -> "puzzle"; "💾" -> "disk"; "☁" -> "cloud"
            "🍃" -> "leaf"; "🔄" -> "repeat"; "⏱" -> "clock"; "⏩" -> "next"; "♥" -> "heart"
            "🕘" -> "clock"; "🎲" -> "shuffle"; "✕" -> "plus"; "🌐" -> "compass"; "🗑" -> "disk"
            "‹" -> "chevron"; else -> "gear" }
        r.addView(IconView(this, iconName, RED).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@SettingsActivity, 28), Ui.dp(this@SettingsActivity, 28))
                .apply { leftMargin = Ui.dp(this@SettingsActivity, 4) } })
        r.addView(Ui.text(this, label, 17f, if (red) RED else Ui.TEXT).apply {
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                .apply { leftMargin = Ui.dp(this@SettingsActivity, 10) } })
        if (value.isNotEmpty()) r.addView(Ui.text(this, value, 15f, Ui.SUB))
        r.addView(Ui.text(this, " ›", 17f, Ui.SUB))
        wrap.addView(r)
        if (!last) wrap.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#E5E5EA"))
            layoutParams = LinearLayout.LayoutParams(-1, 1)
                .apply { leftMargin = Ui.dp(this@SettingsActivity, 46) } })
        return wrap
    }

    private fun toggleRow(icon: String, label: String, key: String, def: Boolean,
                          last: Boolean = false, onChange: ((Boolean) -> Unit)? = null): View {
        val on = Store.bool(this, key, def)
        return row(icon, label, if (on) "已开启" else "已关闭", last = last) {
            Store.setBool(this, key, !on); onChange?.invoke(!on); page()
        }
    }

    private fun choose(title: String, options: List<String>, current: String, onPick: (String) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setItems(options.map { if (it == current) "✓ $it" else it }.toTypedArray()) { _, i ->
                onPick(options[i]); page() }
            .show()
    }

    // ---------- 主设置页 ----------
    private fun showMain(): Unit {
        page = { showMain() }
        box.removeAllViews()
        // 账号管理
        box.addView(section("账号管理"))
        val accounts = Accounts.list(this)
        if (accounts.isEmpty()) {
            box.addView(Ui.text(this, "还没有登录账号，点下面「登录账号」添加网易云/汽水/QQ/Spotify。",
                14f, Ui.SUB).apply { maxLines = 2
                setPadding(Ui.dp(this@SettingsActivity, 4), 0, 0, Ui.dp(this@SettingsActivity, 10)) })
        }
        accounts.forEach { box.addView(accountCard(it)) }
        val accountCardBox = card()
        accountCardBox.addView(row("👤", "登录账号", red = true) { choosePlatform() })
        accountCardBox.addView(row("⬆", "导出登录数据到剪贴板", red = true) { exportLogin() })
        accountCardBox.addView(row("⬇", "从剪贴板导入登录数据", red = true, last = true) { importLogin() })
        box.addView(accountCardBox)

        // 外观、歌词与交互
        box.addView(section("外观、歌词与交互"))
        val look = card()
        look.addView(row("🖌", "通用、底栏与显示") { showDisplay() })
        look.addView(row("🎤", "歌词舞台、字体与分享",
            if (Store.bool(this, "lyricsStage", true)) "Folia 已开" else "已关闭", last = true) { showLyrics() })
        box.addView(look)

        // 播放、音效与歌单
        box.addView(section("播放、音效与歌单"))
        val play = card()
        play.addView(row("〰", "歌曲过渡（无间隙 / AutoMix）",
            if (Store.bool(this, "automix")) "已开启" else "已关闭") { showAutoMix() })
        play.addView(row("🎚", "专业音效、AI 分轨与 K 歌",
            if (Store.bool(this, "eq", true)) "已开启" else "已关闭") { showEq() })
        val merged = (Store.favorites(this) + Store.history(this))
            .distinctBy { it.source + ":" + it.id }.size
        play.addView(row("🎵", "本地歌单、融合与聚合漫游", "融合 $merged 首", last = true) { showPlaylists() })
        box.addView(play)

        // 车载、耳机与锁屏
        box.addView(section("车载、耳机与锁屏"))
        val car = card()
        car.addView(row("🚗", "蓝牙分级、CarPlay 与锁屏",
            Store.str(this, "carMode", "仅车载蓝牙")) { showCar() })
        car.addView(row("🚗", "驾驶模式", "大字大按钮") {
            startActivity(Intent(this, DriverActivity::class.java)) })
        car.addView(row("🎤", "桌面歌词",
            if (Store.bool(this, "desktopLyrics")) "已开启" else "已关闭", last = true) {
            toggleDesktopLyrics() })
        box.addView(car)

        // 音源、存储与系统
        box.addView(section("音源、存储与系统"))
        val sys = card()
        sys.addView(row("📡", "自定义源管理",
            "${CustomSources.list(this).count { it.enabled }} 个启用") { showCustomSources() })
        sys.addView(row("📡", "自定义源与原平台优先",
            if (Store.bool(this, "customFirst")) "自定义源优先" else "原平台优先") { showSourcePriority() })
        sys.addView(row("🧩", "插件", "${Plugins.list(this).size}") { showPlugins() })
        sys.addView(row("💾", "存储、下载与预缓存") { showStorage() })
        sys.addView(row("☁", "iCloud 同步", "已关闭") {
            toast("安卓版无 iCloud，账号可用剪贴板导入导出同步") })
        sys.addView(row("🍃", "性能省电与纯净原版",
            Store.str(this, "perfMode", "增强版")) {
            choose("性能省电与纯净原版", listOf("增强版", "纯净原版", "省电模式"),
                Store.str(this, "perfMode", "增强版")) { Store.setStr(this, "perfMode", it) } })
        sys.addView(row("🔄", "检查更新", "当前 ${Updater.currentVersion(this)}", last = true) {
            Updater.check(this, silent = false) })
        box.addView(sys)
        box.addView(Ui.text(this, "Coda 安卓版 ${Updater.currentVersion(this)} · 设置样式与功能对齐 iOS 版",
            13f, Ui.SUB).apply { gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@SettingsActivity, 18), 0, 0) })
    }

    private fun accountCard(a: PlatformAccount): View {
        val def = Platforms.def(a.provider)
        val r = Ui.row(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                def?.colors ?: intArrayOf(0xFF888888.toInt(), 0xFF555555.toInt())).apply {
                cornerRadius = Ui.dp(this@SettingsActivity, 24).toFloat() }
            setPadding(Ui.dp(this@SettingsActivity, 16), Ui.dp(this@SettingsActivity, 14),
                Ui.dp(this@SettingsActivity, 16), Ui.dp(this@SettingsActivity, 14))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { bottomMargin = Ui.dp(this@SettingsActivity, 12) }
            setOnClickListener { accountMenu(a) }
        }
        val avatar = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@SettingsActivity, 56), Ui.dp(this@SettingsActivity, 56))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.rounded(Color.argb(90, 255, 255, 255), 28, this@SettingsActivity)
            clipToOutline = true
        }
        if (a.avatarURL.isNotEmpty()) Ui.loadCover(avatar, a.avatarURL)
        r.addView(avatar)
        val texts = Ui.col(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                .apply { leftMargin = Ui.dp(this@SettingsActivity, 14) } }
        texts.addView(Ui.text(this, Platforms.name(a.provider), 18f, Color.WHITE, true))
        texts.addView(Ui.text(this, "● ${a.nickname} · ${a.membership}",
            14f, Color.argb(235, 255, 255, 255)))
        r.addView(texts)
        r.addView(Ui.text(this, if (a.enabled) "✓" else "○", 18f, RED, true).apply {
            gravity = Gravity.CENTER
            background = Ui.rounded(Color.WHITE, 16, this@SettingsActivity)
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@SettingsActivity, 32), Ui.dp(this@SettingsActivity, 32))
        })
        return r
    }

    private fun accountMenu(a: PlatformAccount) {
        val items = arrayOf(
            if (a.enabled) "停用此账号" else "启用此账号",
            "刷新会员状态", "重新登录", "删除账号")
        AlertDialog.Builder(this).setTitle("${Platforms.name(a.provider)} · ${a.nickname}")
            .setItems(items) { _, i ->
                when (i) {
                    0 -> { a.enabled = !a.enabled; Accounts.upsert(this, a); showMain() }
                    1 -> { toast("正在刷新…"); thread {
                        Api.fetchProfile(a); Accounts.upsert(this, a)
                        main.post { showMain(); toast("${a.nickname} · ${a.membership}") } } }
                    2 -> startActivity(Intent(this, LoginActivity::class.java)
                        .putExtra("provider", a.provider))
                    3 -> { Accounts.remove(this, a); showMain(); toast("已删除账号") }
                }
            }.show()
    }

    private fun choosePlatform() {
        AlertDialog.Builder(this).setTitle("登录账号")
            .setItems(Platforms.all.map { it.name }.toTypedArray()) { _, i ->
                startActivity(Intent(this, LoginActivity::class.java)
                    .putExtra("provider", Platforms.all[i].id)) }
            .show()
    }

    private fun exportLogin() {
        try {
            val data = Accounts.exportLoginData(this)
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("coda-login", data))
            toast("登录数据已复制到剪贴板")
        } catch (e: Exception) { toast(e.message ?: "导出失败") }
    }

    private fun importLogin() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
        try {
            val n = Accounts.importLoginData(this, text)
            showMain(); toast("已导入 $n 个账号")
        } catch (e: Exception) { toast(e.message ?: "导入失败") }
    }

    // ---------- 子页面 ----------
    private fun subPage(title: String, build: (LinearLayout) -> Unit): Unit {
        page = { subPage(title, build) }
        box.removeAllViews()
        box.addView(row("‹", "返回设置", last = true) { showMain() })
        box.addView(section(title))
        build(box)
    }

    private fun showDisplay(): Unit = subPage("通用、底栏与显示") { b ->
        val c = card()
        c.addView(toggleRow("🌙", "深色模式", "darkMode", Store.dark(this)) {
            Store.setDark(this, it); recreate() })
        c.addView(row("🎨", "主题强调色", Store.str(this, "accent", "玫红")) {
            choose("主题强调色", listOf("玫红", "橙红", "紫色", "蓝色"), Store.str(this, "accent", "玫红")) {
                Store.setStr(this, "accent", it); Ui.init(this) } })
        c.addView(toggleRow("▬", "显示底部播放条", "bottomBar", true))
        c.addView(toggleRow("▶", "打开应用自动播放", "autoPlayOnLaunch", false))
        c.addView(toggleRow("🏠", "启动时检查更新", "autoUpdate", true, last = true))
        b.addView(c)
    }

    private fun showLyrics(): Unit = subPage("歌词舞台、字体与分享") { b ->
        val c = card()
        c.addView(toggleRow("🎤", "歌词舞台（Folia）", "lyricsStage", true))
        c.addView(row("🎤", "全屏沉浸自动隐藏", "${Store.int(this, "immersiveHideSec", 4)} 秒") {
            choose("全屏沉浸自动隐藏", listOf("2", "4", "6", "10"),
                Store.int(this, "immersiveHideSec", 4).toString()) {
                Store.setInt(this, "immersiveHideSec", it.toInt()) } })
        c.addView(toggleRow("📝", "显示歌词", "lyricsShow", Store.lyricsOn(this)) {
            Store.setLyricsOn(this, it) })
        c.addView(toggleRow("🎤", "逐字歌词高亮", "wordLyrics", true))
        c.addView(row("🔤", "歌词字体大小", "${Store.int(this, "lyricSize", 16)}") {
            choose("歌词字体大小", listOf("14", "16", "18", "20", "22"),
                Store.int(this, "lyricSize", 16).toString()) {
                Store.setInt(this, "lyricSize", it.toInt()) } })
        c.addView(row("⬆", "分享当前歌曲", Queue.current?.name ?: "暂无播放", last = true) {
            val s = Queue.current
            if (s == null) toast("暂无播放")
            else startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "${s.name} - ${s.artist}（Coda 分享）")
            }, "分享歌曲")) })
        b.addView(c)
        b.addView(Ui.text(this, "逐字高亮按每行时长均分近似（音源无逐字时间轴）；翻译歌词取决于音源返回。",
            13f, Ui.SUB).apply { maxLines = 2
            setPadding(Ui.dp(this@SettingsActivity, 4), Ui.dp(this@SettingsActivity, 12), 0, 0) })
    }

    private fun showAutoMix(): Unit = subPage("歌曲过渡（无间隙 / AutoMix）") { b ->
        val c = card()
        c.addView(toggleRow("〰", "AutoMix 淡入淡出", "automix", false))
        c.addView(row("⏱", "过渡时长", "${Store.int(this, "automixSec", 3)} 秒", last = true) {
            choose("过渡时长", listOf("1", "2", "3", "5", "8"),
                Store.int(this, "automixSec", 3).toString()) {
                Store.setInt(this, "automixSec", it.toInt()) } })
        b.addView(c)
        b.addView(Ui.text(this, "开启后切歌/下一首自动淡出淡入；真无间隙需音源支持，安卓版以淡入淡出实现。",
            13f, Ui.SUB).apply { maxLines = 3
            setPadding(Ui.dp(this@SettingsActivity, 4), Ui.dp(this@SettingsActivity, 12), 0, 0) })
    }

    private fun showEq(): Unit = subPage("专业音效、AI 分轨与 K 歌") { b ->
        val c = card()
        c.addView(toggleRow("🎚", "均衡器音效", "eq", true))
        c.addView(row("🎧", "音效预设", Store.str(this, "eqPreset", "流行")) {
            choose("音效预设", listOf("流行", "摇滚", "古典", "低音增强", "人声", "平直"),
                Store.str(this, "eqPreset", "流行")) { Store.setStr(this, "eqPreset", it); Queue.eqDirty = true } })
        c.addView(toggleRow("🎤", "K 歌模式（人声减弱）", "karaoke", false) { Queue.eqDirty = true })
        c.addView(toggleRow("🔊", "低音增强", "bass", false) { Queue.eqDirty = true })
        c.addView(toggleRow("🌀", "环绕音效", "virtualizer", false) { Queue.eqDirty = true })
        c.addView(toggleRow("📢", "响度增强", "loudness", false) { Queue.eqDirty = true })
        c.addView(row("⏩", "播放速度", "${Store.int(this, "speedPct", 100)}%", last = true) {
            choose("播放速度", listOf("75", "90", "100", "110", "125", "150"),
                Store.int(this, "speedPct", 100).toString()) {
                Store.setInt(this, "speedPct", it.toInt()); Queue.eqDirty = true } })
        b.addView(c)
        b.addView(Ui.text(this, "AI 分轨需云端模型，安卓版暂以均衡器+人声减弱代替，如实标注。",
            13f, Ui.SUB).apply { maxLines = 2
            setPadding(Ui.dp(this@SettingsActivity, 4), Ui.dp(this@SettingsActivity, 12), 0, 0) })
    }

    private fun showPlaylists(): Unit = subPage("本地歌单、融合与聚合漫游") { b ->
        val fav = Store.favorites(this); val his = Store.history(this)
        val merged = (fav + his).distinctBy { it.source + ":" + it.id }
        val c = card()
        c.addView(row("♥", "喜欢的歌曲", "${fav.size} 首") { toast("在音乐库查看") })
        c.addView(row("🕘", "最近播放", "${his.size} 首") { toast("在音乐库查看") })
        c.addView(toggleRow("🔀", "聚合漫游（多平台混合）", "aggregate", true))
        c.addView(row("🎲", "融合歌单随机播放", "融合 ${merged.size} 首", last = true) {
            if (merged.isEmpty()) toast("还没有歌曲，先播放几首")
            else {
                Queue.songs = merged.shuffled(); Queue.index = 0
                startService(Intent(this, PlaybackService::class.java))
                toast("开始融合漫游")
            } })
        b.addView(c)
    }

    private fun showCar(): Unit = subPage("蓝牙分级、CarPlay 与锁屏") { b ->
        val c = card()
        c.addView(row("🚗", "车载模式", Store.str(this, "carMode", "仅车载蓝牙")) {
            choose("车载模式", listOf("仅车载蓝牙", "全部蓝牙", "关闭"),
                Store.str(this, "carMode", "仅车载蓝牙")) { Store.setStr(this, "carMode", it) } })
        c.addView(toggleRow("▶", "连接车载蓝牙自动播放", "carAutoPlay", false))
        c.addView(row("🔒", "锁屏控制", "系统媒体通知") { toast("锁屏/通知栏控制由系统媒体通知提供，播放时自动显示") })
        c.addView(toggleRow("🎧", "耳机拔出自动暂停", "noisyPause", true, last = true))
        b.addView(c)
        b.addView(Ui.text(this, "安卓无 CarPlay，车载走蓝牙/通知栏媒体控制；锁屏控制由系统媒体通知提供。",
            13f, Ui.SUB).apply { maxLines = 2
            setPadding(Ui.dp(this@SettingsActivity, 4), Ui.dp(this@SettingsActivity, 12), 0, 0) })
    }

    private fun showSourcePriority(): Unit = subPage("自定义源与原平台优先") { b ->
        val c = card()
        c.addView(row("📡", "搜索/播放优先", if (Store.bool(this, "customFirst")) "自定义源优先" else "原平台优先") {
            choose("自定义源与原平台优先", listOf("原平台优先", "自定义源优先"),
                if (Store.bool(this, "customFirst")) "自定义源优先" else "原平台优先") {
                Store.setBool(this, "customFirst", it == "自定义源优先")
                Api.customFirst = it == "自定义源优先" } })
        c.addView(row("🎧", "首选音源", if (Store.source(this) == "netease") "网易云" else "酷我") {
            choose("首选音源", listOf("酷我", "网易云"),
                if (Store.source(this) == "netease") "网易云" else "酷我") {
                val v = if (it == "网易云") "netease" else "kuwo"
                Store.setSource(this, v); Api.preferred = v } })
        c.addView(row("🎵", "音质", if (Store.quality(this) == "128kmp3") "标准 128k" else "高品质 320k",
            last = true) {
            choose("音质", listOf("高品质 320k", "标准 128k"),
                if (Store.quality(this) == "128kmp3") "标准 128k" else "高品质 320k") {
                val v = if (it.contains("128")) "128kmp3" else "320kmp3"
                Store.setQuality(this, v); Api.quality = v } })
        b.addView(c)
        b.addView(Ui.text(this, "已登录平台（网易云/QQ/汽水/Spotify）自动参与聚合搜索，播放按各平台登录态取链接，失败跨源兜底。",
            13f, Ui.SUB).apply { maxLines = 3
            setPadding(Ui.dp(this@SettingsActivity, 4), Ui.dp(this@SettingsActivity, 12), 0, 0) })
    }


    private fun toggleDesktopLyrics() {
        if (Store.bool(this, "desktopLyrics")) {
            Store.setBool(this, "desktopLyrics", false)
            stopService(Intent(this, DesktopLyricsService::class.java))
            toast("桌面歌词已关闭"); page()
        } else if (!android.provider.Settings.canDrawOverlays(this)) {
            toast("请先允许 Coda 显示在其他应用上层")
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName")))
        } else {
            Store.setBool(this, "desktopLyrics", true)
            startService(Intent(this, DesktopLyricsService::class.java))
            toast("桌面歌词已开启，可拖动位置"); page()
        }
    }

    /** 自定义源管理（对齐 iOS）：本地导入/在线导入/启停/测速排序/删除/重命名 */
    private fun showCustomSources(): Unit = subPage("自定义源管理") { b ->
        val sources = CustomSources.list(this)
        if (sources.isEmpty())
            b.addView(Ui.text(this,
                "还没有自定义源。支持 LX/洛雪自定义源 JS、MusicFree 插件、JSON 接口源、.codaplugin，导入后参与搜索与播放。",
                14f, Ui.SUB).apply { maxLines = 3
                setPadding(Ui.dp(this@SettingsActivity, 4), 0, 0, Ui.dp(this@SettingsActivity, 12)) })
        val c = card()
        sources.forEach { src ->
            val typeName = when (src.type) { "lx" -> "LX 音源"; "musicfree" -> "MusicFree"
                "json" -> "JSON 接口"; else -> src.type }
            val detail = listOf(typeName, src.platforms,
                if (src.latencyMs >= 0) "${src.latencyMs}ms" else "",
                if (src.enabled) "已启用" else "已停用").filter { it.isNotEmpty() }
                .joinToString(" · ")
            c.addView(row("📡", src.name, detail) {
                val options = arrayOf(if (src.enabled) "停用" else "启用", "重命名", "删除")
                AlertDialog.Builder(this).setTitle(src.name).setItems(options) { _, i ->
                    when (i) {
                        0 -> { CustomSources.setEnabled(this, src.id, !src.enabled); showCustomSources() }
                        1 -> {
                            val input = EditText(this).apply { setText(src.name) }
                            AlertDialog.Builder(this).setTitle("重命名").setView(input)
                                .setPositiveButton("保存") { _, _ ->
                                    CustomSources.rename(this, src.id, input.text.toString().trim())
                                    showCustomSources() }
                                .setNegativeButton("取消", null).show()
                        }
                        2 -> { CustomSources.delete(this, src.id); showCustomSources() }
                    }
                }.show()
            })
        }
        if (sources.any { it.enabled })
            c.addView(row("⏱", "检测延迟并按速度优先排序") {
                toast("测速中…")
                thread {
                    CustomSources.measureLatencies(this)
                    main.post { toast("已按延迟排序"); showCustomSources() }
                } })
        c.addView(row("⬇", "本地导入", "JS / JSON / codaplugin") {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }
            startActivityForResult(i, 43) })
        c.addView(row("🌐", "在线导入", "粘贴音源链接") {
            val input = EditText(this).apply { hint = "https://…/xxx.js" }
            AlertDialog.Builder(this).setTitle("在线导入自定义源").setView(input)
                .setPositiveButton("导入") { _, _ ->
                    val url = input.text.toString().trim()
                    if (url.isNotEmpty()) thread {
                        val msg = try { "已导入 " + CustomSources.importFromUrl(this, url) }
                            catch (e: Exception) { "导入失败：${e.message}" }
                        main.post { toast(msg); showCustomSources() }
                    } }
                .setNegativeButton("取消", null).show() })
        c.addView(row("⬆", "粘贴脚本导入", last = true) {
            val input = EditText(this).apply {
                hint = "粘贴 LX/MusicFree 脚本或 JSON 配置"; minLines = 4 }
            AlertDialog.Builder(this).setTitle("粘贴导入自定义源").setView(input)
                .setPositiveButton("导入") { _, _ ->
                    val text = input.text.toString().trim()
                    if (text.isNotEmpty()) thread {
                        val msg = try { "已导入 " + CustomSources.importText(this, text) }
                            catch (e: Exception) { "导入失败：${e.message}" }
                        main.post { toast(msg); showCustomSources() }
                    } }
                .setNegativeButton("取消", null).show() })
        b.addView(c)
        b.addView(Ui.text(this,
            "LX 音源为歌曲提供播放链接（酷我/网易云/QQ/酷狗/咪咕/汽水），MusicFree/JSON 源参与搜索。脚本由你自行导入，Coda 不内置。",
            13f, Ui.SUB).apply { maxLines = 3
            setPadding(Ui.dp(this@SettingsActivity, 4), Ui.dp(this@SettingsActivity, 12), 0, 0) })
    }

    private fun showPlugins(): Unit = subPage("插件") { b ->
        val plugins = Plugins.list(this)
        if (plugins.isEmpty())
            b.addView(Ui.text(this, "还没有插件。导入 iOS 版同款 .codaplugin 即可，插件参与搜索与播放。",
                14f, Ui.SUB).apply { maxLines = 3
                setPadding(Ui.dp(this@SettingsActivity, 4), 0, 0, Ui.dp(this@SettingsActivity, 12)) })
        val c = card()
        plugins.forEach { pl ->
            val on = Plugins.isEnabled(this, pl.id)
            c.addView(row("🧩", "${pl.name} ${pl.version}", if (on) "已启用" else "已停用") {
                Plugins.setEnabled(this, pl.id, !on); showPlugins() })
            c.addView(row("✕", "删除 ${pl.name}", red = true) { Plugins.delete(this, pl); showPlugins() })
        }
        c.addView(row("⬇", "从文件导入插件", ".codaplugin") {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }
            startActivityForResult(i, 42) })
        c.addView(row("🌐", "从网址安装插件", last = true) {
            val input = EditText(this).apply { hint = "https://…/xxx.codaplugin" }
            AlertDialog.Builder(this).setTitle("从网址安装插件").setView(input)
                .setPositiveButton("安装") { _, _ ->
                    val url = input.text.toString().trim()
                    if (url.isNotEmpty()) thread {
                        val msg = try { "已安装 " + Plugins.installFromUrl(this, url) }
                            catch (e: Exception) { "安装失败：${e.message}" }
                        main.post { toast(msg); showPlugins() }
                    } }
                .setNegativeButton("取消", null).show() })
        b.addView(c)
    }

    private fun showStorage(): Unit = subPage("存储、下载与预缓存") { b ->
        val cache = File(cacheDir, "music")
        val sizeMb = dirSize(cache) / 1024.0 / 1024.0
        val c = card()
        c.addView(toggleRow("⬇", "预缓存下一首", "precache", true))
        c.addView(row("💾", "下载缓存占用", "%.1f MB".format(sizeMb)) { showStorage() })
        c.addView(row("🗑", "清除下载缓存", red = true) {
            cache.deleteRecursively(); toast("已清除缓存"); showStorage() })
        c.addView(row("⬇", "下载当前歌曲", Queue.current?.name ?: "暂无播放", last = true) {
            val song = Queue.current
            if (song == null) toast("先播放一首歌")
            else thread {
                val msg = try {
                    val url = Api.playUrl(song)
                    cache.mkdirs()
                    val out = File(cache, "${song.source}-${song.id}.mp3")
                    java.net.URL(url).openStream().use { input ->
                        out.outputStream().use { input.copyTo(it) } }
                    "已下载 ${song.name}（%.1f MB）".format(out.length() / 1024.0 / 1024.0)
                } catch (e: Exception) { "下载失败：${e.message}" }
                main.post { toast(msg); showStorage() }
            } })
        b.addView(c)
    }

    private fun dirSize(f: File): Long =
        if (!f.exists()) 0 else if (f.isFile) f.length()
        else f.listFiles()?.sumOf { dirSize(it) } ?: 0

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 43 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            thread {
                val msg = try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw Exception("读不到文件")
                    "已导入 " + CustomSources.importBytes(this, bytes, uri.lastPathSegment ?: "")
                } catch (e: Exception) { "导入失败：${e.message}" }
                main.post { toast(msg); showCustomSources() }
            }
            return
        }
        if (requestCode == 42 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            thread {
                val msg = try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw Exception("读不到文件")
                    "已安装 " + Plugins.install(this, bytes)
                } catch (e: Exception) { "导入失败：${e.message}" }
                main.post { toast(msg); showPlugins() }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
