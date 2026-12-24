package com.kan.tvlauncher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

data class AppEntry(val pkg: String, val label: String, val icon: Bitmap?)

enum class Page { HOME, SUB, UPLOAD }

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var wallpaper: WallpaperView
    private lateinit var homePage: LinearLayout
    private lateinit var subPage: LinearLayout
    private lateinit var subTitle: TextView
    private lateinit var subColumn: LinearLayout
    private lateinit var uploadPage: LinearLayout
    private lateinit var uploadAddress: TextView
    private lateinit var uploadStatus: TextView
    private lateinit var uploadBar: ProgressBar
    private lateinit var gridColumn: LinearLayout
    private lateinit var gridScroll: ScrollView
    private lateinit var dockRow: LinearLayout
    private lateinit var clockText: TextView
    private lateinit var dateText: TextView
    private lateinit var netText: TextView

    private var page: Page = Page.HOME
    private var subKind: String = "" // settings/wallpaper/builtin/hidden/files
    private var currentDir: File? = null
    private var apps: List<AppEntry> = emptyList()
    private var appsSignature: String = ""
    private var uploadServer: UploadServer? = null
    private var uploadStartAt: Long = 0

    private val ioPool = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateHeader()
            handler.postDelayed(this, 5000)
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            loadAppsAsync(force = true)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences("launcher", MODE_PRIVATE)
        GlassStyle.alphaFactor = prefs.getFloat("glassAlpha", 0.75f)
        GlassStyle.fxEnabled = prefs.getBoolean("fx", true)

        val root = FrameLayout(this)
        wallpaper = WallpaperView(this)
        wallpaper.setDim(prefs.getInt("dim", 30))
        wallpaper.onVideoError = { msg -> runOnUiThread { toast(msg) } }
        root.addView(wallpaper, FrameLayout.LayoutParams(-1, -1))

        homePage = buildHomePage()
        root.addView(homePage, FrameLayout.LayoutParams(-1, -1))
        subPage = buildSubPage()
        subPage.visibility = View.GONE
        root.addView(subPage, FrameLayout.LayoutParams(-1, -1))
        uploadPage = buildUploadPage()
        uploadPage.visibility = View.GONE
        root.addView(uploadPage, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        applySavedWallpaper()
        loadAppsAsync(force = true)
        handler.post(clockTick)
        Updater.checkOnLaunch(this)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(packageReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(packageReceiver, filter)
        }
    }

    override fun onResume() {
        super.onResume()
        immersive()
        wallpaper.onResume()
        loadAppsAsync(force = false)
        if (page == Page.UPLOAD) startUploadServer()
    }

    override fun onPause() {
        super.onPause()
        wallpaper.onPause()
        stopUploadServer()
    }

    override fun onDestroy() {
        handler.removeCallbacks(clockTick)
        stopUploadServer()
        wallpaper.release()
        try { unregisterReceiver(packageReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (page != Page.SUB || subKind != "settings") showSettings()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (page) {
            Page.UPLOAD -> { stopUploadServer(); showWallpaperMenu() }
            Page.SUB -> {
                if (subKind == "files" && currentDir != null) {
                    val parent = currentDir?.parentFile
                    val roots = storageRoots()
                    if (parent == null || roots.any { it.absolutePath == currentDir?.absolutePath }) {
                        showFiles(null)
                    } else {
                        showFiles(parent)
                    }
                } else if (subKind == "wallpaper" || subKind == "builtin" || subKind == "hidden") {
                    showSettings()
                } else {
                    showHome()
                }
            }
            Page.HOME -> { /* 桌面主页按返回不退出 */ }
        }
    }

    // ---------- 页面骨架 ----------

    private fun textView(text: String, sizeSp: Float, bold: Boolean = false, color: Int = Color.WHITE): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(6f, 0f, 2f, Color.argb(160, 0, 0, 0))
        }
    }

    private fun buildHomePage(): LinearLayout {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(52), dp(34), dp(52), dp(6))
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        clockText = textView("--:--", 58f, bold = true)
        dateText = textView("", 19f, color = Color.rgb(220, 240, 255))
        left.addView(clockText)
        left.addView(dateText)
        header.addView(left)
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val pill = GlassCardView(this, 999f).apply {
            isFocusable = false
            isClickable = false
        }
        netText = textView("网络检测中…", 17f)
        netText.setPadding(dp(26), dp(14), dp(26), dp(14))
        pill.addView(netText)
        header.addView(pill)
        page.addView(header)

        gridScroll = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        gridColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(42), dp(14), dp(42), dp(18))
            clipChildren = false
            clipToPadding = false
        }
        val loading = textView("正在读取已安装应用…", 20f)
        loading.setPadding(dp(10), dp(30), 0, 0)
        gridColumn.addView(loading)
        gridScroll.addView(gridColumn, ViewGroup.LayoutParams(-1, -2))
        page.addView(gridScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val dockWrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(30))
        }
        val dock = GlassCardView(this, 38f).apply {
            isFocusable = false
            isClickable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipChildren = false
            clipToPadding = false
        }
        dockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            clipChildren = false
            clipToPadding = false
        }
        dock.addView(dockRow)
        dockWrap.addView(dock, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        page.addView(dockWrap)
        return page
    }

    private fun buildSubPage(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(120), dp(48), dp(120), dp(40))
        }
        subTitle = textView("", 36f, bold = true)
        page.addView(subTitle)
        val scroll = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        subColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(22), 0, dp(30))
            clipChildren = false
            clipToPadding = false
        }
        scroll.addView(subColumn, ViewGroup.LayoutParams(-1, -2))
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val hint = textView("遥控器上下选择 · OK 确认 · 返回键回上一页", 15f, color = Color.rgb(200, 225, 245))
        page.addView(hint)
        return page
    }

    private fun buildUploadPage(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(120), dp(56), dp(120), dp(40))
        }
        page.addView(textView("手机上传动态壁纸", 38f, bold = true))
        val tip = textView(
            "手机和电视连同一个 WiFi，用手机浏览器打开下面这个地址，选视频或图片上传即可。\n推荐 1080p H.264 MP4，4K 视频可能卡；上限 500MB。",
            18f, color = Color.rgb(220, 240, 255)
        ).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(10)) }
        page.addView(tip)

        val addrCard = GlassCardView(this, 32f).apply { isFocusable = false; isClickable = false }
        uploadAddress = textView("正在启动上传服务…", 44f, bold = true).apply {
            setPadding(dp(48), dp(28), dp(48), dp(28))
        }
        addrCard.addView(uploadAddress)
        page.addView(addrCard)

        uploadBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.INVISIBLE
        }
        page.addView(uploadBar, LinearLayout.LayoutParams(dp(720), dp(18)).apply {
            topMargin = dp(34)
        })
        uploadStatus = textView("等待手机上传…（离开这个页面上传服务会自动关闭）", 19f,
            color = Color.rgb(220, 240, 255)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(26))
        }
        page.addView(uploadStatus)

        val backRow = makeRow("返回", "") { stopUploadServer(); showWallpaperMenu() }
        page.addView(backRow, LinearLayout.LayoutParams(dp(420), dp(76)))
        return page
    }

    private fun showHome() {
        page = Page.HOME
        subPage.visibility = View.GONE
        uploadPage.visibility = View.GONE
        homePage.visibility = View.VISIBLE
        focusFirstCard()
    }

    private fun showSub(kind: String, title: String) {
        page = Page.SUB
        subKind = kind
        homePage.visibility = View.GONE
        uploadPage.visibility = View.GONE
        subPage.visibility = View.VISIBLE
        subTitle.text = title
        subColumn.removeAllViews()
    }

    private fun focusFirstInSub() {
        subColumn.post {
            for (i in 0 until subColumn.childCount) {
                val v = subColumn.getChildAt(i)
                if (v.isFocusable) { v.requestFocus(); break }
            }
        }
    }

    private fun focusFirstCard() {
        gridColumn.post {
            val first = findFirstFocusable(gridColumn) ?: findFirstFocusable(dockRow)
            first?.requestFocus()
        }
    }

    private fun findFirstFocusable(parent: ViewGroup): View? {
        for (i in 0 until parent.childCount) {
            val v = parent.getChildAt(i)
            if (v.isFocusable) return v
            if (v is ViewGroup) findFirstFocusable(v)?.let { return it }
        }
        return null
    }

    // ---------- 头部 ----------

    private fun updateHeader() {
        if (!::clockText.isInitialized) return
        val now = Calendar.getInstance()
        clockText.text = SimpleDateFormat("HH:mm", Locale.CHINA).format(now.time)
        val week = arrayOf("星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六")
        val greeting = when (now.get(Calendar.HOUR_OF_DAY)) {
            in 5..8 -> "早上好"
            in 9..11 -> "上午好"
            in 12..13 -> "中午好"
            in 14..17 -> "下午好"
            in 18..22 -> "晚上好"
            else -> "夜深了"
        }
        dateText.text = SimpleDateFormat("M月d日", Locale.CHINA).format(now.time) +
            "  " + week[now.get(Calendar.DAY_OF_WEEK) - 1] + "  ·  " + greeting
        netText.text = networkInfo()
    }

    private fun networkInfo(): String {
        val ip = localIp()
        var type = "未联网"
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            type = when {
                caps == null -> "未联网"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线网络"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络"
                else -> "已联网"
            }
        } catch (_: Exception) {}
        return if (ip != null) "$type · $ip" else type
    }

    private fun localIp(): String? {
        try {
            @Suppress("DEPRECATION")
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val ipInt = wifi?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                return "${ipInt and 0xff}.${ipInt shr 8 and 0xff}.${ipInt shr 16 and 0xff}.${ipInt shr 24 and 0xff}"
            }
        } catch (_: Exception) {}
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    val host = addr.hostAddress ?: continue
                    if (!addr.isLoopbackAddress && host.contains('.')) return host
                }
            }
        } catch (_: Exception) {}
        return null
    }

    // ---------- 应用列表 ----------

    private fun loadAppsAsync(force: Boolean) {
        ioPool.execute {
            val loaded = queryApps()
            val sig = loaded.joinToString(",") { it.pkg }
            runOnUiThread {
                if (!force && sig == appsSignature && apps.isNotEmpty()) return@runOnUiThread
                apps = loaded
                appsSignature = sig
                rebuildHome()
            }
        }
    }

    private fun queryApps(): List<AppEntry> {
        val pm = packageManager
        val map = LinkedHashMap<String, AppEntry>()
        val categories = listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
        for (cat in categories) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(cat)
            val list = try { pm.queryIntentActivities(intent, 0) } catch (_: Exception) { emptyList() }
            for (ri in list) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == packageName || map.containsKey(pkg)) continue
                val label = try { ri.loadLabel(pm).toString() } catch (_: Exception) { pkg }
                val icon = try { drawableToBitmap(ri.loadIcon(pm)) } catch (_: Exception) { null }
                map[pkg] = AppEntry(pkg, label, icon)
            }
        }
        return map.values.sortedBy { it.label.lowercase(Locale.CHINA) }
    }

    private fun drawableToBitmap(d: android.graphics.drawable.Drawable): Bitmap {
        val size = dp(96)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        d.setBounds(0, 0, size, size)
        d.draw(canvas)
        return bmp
    }

    private fun pinnedList(): MutableList<String> =
        (prefs.getString("pinned", "") ?: "").split(",").filter { it.isNotEmpty() }.toMutableList()

    private fun hiddenSet(): MutableSet<String> =
        (prefs.getString("hidden", "") ?: "").split(",").filter { it.isNotEmpty() }.toMutableSet()

    private fun savePinned(list: List<String>) =
        prefs.edit().putString("pinned", list.joinToString(",")).apply()

    private fun saveHidden(set: Set<String>) =
        prefs.edit().putString("hidden", set.joinToString(",")).apply()

    private fun rebuildHome() {
        val hidden = hiddenSet()
        val visible = apps.filter { it.pkg !in hidden }
        gridColumn.removeAllViews()
        if (visible.isEmpty()) {
            val empty = textView("没找到可打开的应用（或都被隐藏了，可在设置里恢复）", 20f)
            empty.setPadding(dp(10), dp(30), 0, 0)
            gridColumn.addView(empty)
        }
        for (rowApps in visible.chunked(6)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            for (app in rowApps) {
                val card = makeAppCard(app, iconDp = 74, labelSp = 18f)
                row.addView(card, LinearLayout.LayoutParams(0, dp(158), 1f).apply {
                    setMargins(dp(9), dp(9), dp(9), dp(9))
                })
            }
            repeat(6 - rowApps.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(158), 1f).apply {
                    setMargins(dp(9), dp(9), dp(9), dp(9))
                })
            }
            gridColumn.addView(row)
        }

        // Dock：置顶应用（没有置顶时先放前 5 个）+ 功能入口
        dockRow.removeAllViews()
        val pinned = pinnedList().mapNotNull { pkg -> visible.firstOrNull { it.pkg == pkg } }
        val dockApps = (if (pinned.isNotEmpty()) pinned else visible.take(5)).take(6)
        for (app in dockApps) {
            val item = makeAppCard(app, iconDp = 52, labelSp = 14f, dock = true)
            dockRow.addView(item, LinearLayout.LayoutParams(dp(96), dp(96)).apply {
                setMargins(dp(5), 0, dp(5), 0)
            })
        }
        dockRow.addView(makeDockFunction("换壁纸") { showWallpaperMenu() },
            LinearLayout.LayoutParams(dp(104), dp(96)).apply { setMargins(dp(5), 0, dp(5), 0) })
        dockRow.addView(makeDockFunction("设置") { showSettings() },
            LinearLayout.LayoutParams(dp(104), dp(96)).apply { setMargins(dp(5), 0, dp(5), 0) })
        dockRow.addView(makeDockFunction("系统设置") { openSystemSettings() },
            LinearLayout.LayoutParams(dp(104), dp(96)).apply { setMargins(dp(5), 0, dp(5), 0) })

        if (page == Page.HOME && currentFocus == null) focusFirstCard()
    }

    private fun makeAppCard(app: AppEntry, iconDp: Int, labelSp: Float, dock: Boolean = false): GlassCardView {
        val card = GlassCardView(this, if (dock) 26f else 28f)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(8))
        }
        val icon = ImageView(this).apply {
            if (app.icon != null) setImageBitmap(app.icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        col.addView(icon, LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)))
        val label = textView(app.label, labelSp).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(6), 0, 0)
        }
        col.addView(label, LinearLayout.LayoutParams(-1, -2))
        card.addView(col, FrameLayout.LayoutParams(-1, -1))

        card.setOnFocusChangeListener { v, hasFocus ->
            (v as GlassCardView).setGlassFocused(hasFocus)
            if (dock) {
                applyDockMagnify()
            } else {
                animateCardScale(v, if (hasFocus) 1.12f else 1.0f)
                icon.animate().translationY(if (hasFocus) -dpF(6f) else 0f).setDuration(220).start()
            }
            if (hasFocus) {
                if (GlassStyle.fxEnabled) v.playSoundEffect(SoundEffectConstants.CLICK)
                parallaxTo(v)
                if (!dock) ensureVisible(v)
            }
        }
        card.setOnClickListener { v ->
            pressThen(v) { launchApp(app) }
        }
        card.setOnLongClickListener {
            showAppMenu(app)
            true
        }
        return card
    }

    private fun makeDockFunction(label: String, action: () -> Unit): GlassCardView {
        val card = GlassCardView(this, 26f)
        val tv = textView(label, 18f, bold = true).apply { gravity = Gravity.CENTER }
        card.addView(tv, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        card.setOnFocusChangeListener { v, hasFocus ->
            (v as GlassCardView).setGlassFocused(hasFocus)
            applyDockMagnify()
            if (hasFocus) {
                if (GlassStyle.fxEnabled) v.playSoundEffect(SoundEffectConstants.CLICK)
                parallaxTo(v)
            }
        }
        card.setOnClickListener { v -> pressThen(v, action) }
        return card
    }

    /** Dock 放大镜：获焦项最大，相邻按距离递减并横向让位。 */
    private fun applyDockMagnify() {
        val focused = currentFocus ?: return
        var focusIndex = -1
        for (i in 0 until dockRow.childCount) {
            if (dockRow.getChildAt(i) == focused) { focusIndex = i; break }
        }
        for (i in 0 until dockRow.childCount) {
            val child = dockRow.getChildAt(i)
            val target: Float
            val shift: Float
            if (focusIndex < 0) {
                target = 1.0f; shift = 0f
            } else {
                val dist = kotlin.math.abs(i - focusIndex)
                target = when (dist) { 0 -> 1.28f; 1 -> 1.13f; 2 -> 1.05f; else -> 1.0f }
                shift = when {
                    i < focusIndex -> -dpF(7f) / dist
                    i > focusIndex -> dpF(7f) / dist
                    else -> 0f
                }
            }
            if (GlassStyle.fxEnabled) {
                child.animate().scaleX(target).scaleY(target).translationX(shift)
                    .setDuration(240).setInterpolator(OvershootInterpolator(1.6f)).start()
                child.translationY = if (i == focusIndex) -dpF(8f) else 0f
            } else {
                child.scaleX = 1f; child.scaleY = 1f; child.translationX = 0f; child.translationY = 0f
            }
            child.z = if (i == focusIndex) 10f else 0f
        }
    }

    private fun animateCardScale(v: View, target: Float) {
        if (!GlassStyle.fxEnabled) {
            v.scaleX = 1f; v.scaleY = 1f
            return
        }
        v.z = if (target > 1f) 10f else 0f
        v.animate().scaleX(target).scaleY(target)
            .setDuration(300).setInterpolator(OvershootInterpolator(2.2f)).start()
    }

    /** 按 OK：先压缩回弹，再执行。 */
    private fun pressThen(v: View, action: () -> Unit) {
        if (!GlassStyle.fxEnabled) { action(); return }
        val base = v.scaleX
        v.animate().scaleX(base * 0.92f).scaleY(base * 0.92f).setDuration(90)
            .withEndAction {
                v.animate().scaleX(base).scaleY(base).setDuration(180)
                    .setInterpolator(OvershootInterpolator(2.5f)).start()
                handler.postDelayed(action, 110)
            }.start()
    }

    private fun parallaxTo(v: View) {
        if (!GlassStyle.fxEnabled) return
        v.post {
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            val cx = loc[0] + v.width / 2f
            val cy = loc[1] + v.height / 2f
            val w = resources.displayMetrics.widthPixels.toFloat()
            val h = resources.displayMetrics.heightPixels.toFloat()
            wallpaper.setParallax(
                -(cx - w / 2f) / w * dpF(34f),
                -(cy - h / 2f) / h * dpF(20f)
            )
        }
    }

    private fun ensureVisible(v: View) {
        v.post {
            val rect = Rect(-dp(30), -dp(30), v.width + dp(30), v.height + dp(30))
            v.requestRectangleOnScreen(rect, false)
        }
    }

    private fun launchApp(app: AppEntry) {
        val pm = packageManager
        var intent = pm.getLaunchIntentForPackage(app.pkg)
        if (intent == null) {
            val leanback = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setPackage(app.pkg)
            val ri = pm.queryIntentActivities(leanback, 0).firstOrNull()
            if (ri != null) {
                intent = Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                    .setClassName(app.pkg, ri.activityInfo.name)
            }
        }
        if (intent == null) {
            toast("「${app.label}」没有可打开的入口")
            return
        }
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (e: Exception) {
            toast("打开「${app.label}」失败：${e.message ?: "未知错误"}")
        }
    }

    private fun showAppMenu(app: AppEntry) {
        val pinned = pinnedList()
        val isPinned = app.pkg in pinned
        val items = arrayOf(
            if (isPinned) "取消置顶（从底部 Dock 移走）" else "置顶到底部 Dock",
            "隐藏这个应用",
            "应用信息"
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        if (isPinned) pinned.remove(app.pkg) else pinned.add(app.pkg)
                        savePinned(pinned)
                        rebuildHome()
                        toast(if (isPinned) "已取消置顶" else "已置顶到底部 Dock")
                    }
                    1 -> {
                        val hidden = hiddenSet(); hidden.add(app.pkg); saveHidden(hidden)
                        rebuildHome()
                        toast("已隐藏，可在 设置 → 隐藏应用管理 里恢复")
                    }
                    2 -> {
                        try {
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + app.pkg))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) { toast("打不开应用信息") }
                    }
                }
            }
            .show()
        dialog.window?.setBackgroundDrawable(GlassDrawable(28f, resources.displayMetrics.density))
    }

    private fun openSystemSettings() {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { toast("打不开系统设置") }
    }

    // ---------- 子页面行 ----------

    private fun makeRow(title: String, value: String, action: () -> Unit): GlassCardView {
        val row = GlassCardView(this, 24f)
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(34), 0, dp(34), 0)
        }
        inner.addView(textView(title, 21f), LinearLayout.LayoutParams(0, -2, 1f))
        if (value.isNotEmpty()) {
            inner.addView(textView(value, 19f, color = Color.rgb(180, 225, 250)))
        }
        row.addView(inner, FrameLayout.LayoutParams(-1, -1))
        row.setOnFocusChangeListener { v, hasFocus ->
            (v as GlassCardView).setGlassFocused(hasFocus)
            animateCardScale(v, if (hasFocus) 1.03f else 1.0f)
            if (hasFocus) {
                if (GlassStyle.fxEnabled) v.playSoundEffect(SoundEffectConstants.CLICK)
                ensureVisible(v)
            }
        }
        row.setOnClickListener { v -> pressThen(v, action) }
        return row
    }

    private fun addRow(title: String, value: String = "", action: () -> Unit) {
        val row = makeRow(title, value, action)
        subColumn.addView(row, LinearLayout.LayoutParams(-1, dp(78)).apply {
            setMargins(0, dp(7), 0, dp(7))
        })
    }

    private fun addNote(text: String) {
        val tv = textView(text, 16f, color = Color.rgb(195, 222, 242)).apply {
            setPadding(dp(8), dp(14), dp(8), dp(6))
        }
        subColumn.addView(tv)
    }

    // ---------- 设置 ----------

    private fun showSettings() {
        showSub("settings", "设置")
        addRow("换壁纸", currentWallpaperDesc()) { showWallpaperMenu() }

        val dimOptions = listOf(0, 15, 30, 45, 60)
        addRow("壁纸压暗", "${prefs.getInt("dim", 30)}%") {
            val cur = prefs.getInt("dim", 30)
            val next = dimOptions[(dimOptions.indexOf(cur) + 1).mod(dimOptions.size)]
            prefs.edit().putInt("dim", next).apply()
            wallpaper.setDim(next)
            showSettings()
        }

        val glassOptions = listOf(0.45f to "淡", 0.6f to "较淡", 0.75f to "适中", 0.9f to "较浓", 1.0f to "浓")
        val curGlass = glassOptions.minByOrNull { kotlin.math.abs(it.first - GlassStyle.alphaFactor) }
        addRow("玻璃不透明度", curGlass?.second ?: "适中") {
            val idx = glassOptions.indexOfFirst { it.first == curGlass?.first }
            val next = glassOptions[(idx + 1).mod(glassOptions.size)]
            GlassStyle.alphaFactor = next.first
            prefs.edit().putFloat("glassAlpha", next.first).apply()
            refreshGlass(window.decorView)
            showSettings()
        }

        addRow("焦点动效", if (GlassStyle.fxEnabled) "开" else "关") {
            GlassStyle.fxEnabled = !GlassStyle.fxEnabled
            prefs.edit().putBoolean("fx", GlassStyle.fxEnabled).apply()
            showSettings()
        }

        val hiddenCount = hiddenSet().size
        addRow("隐藏应用管理", if (hiddenCount > 0) "已隐藏 $hiddenCount 个" else "无") { showHidden() }
        addRow("设为默认桌面") { requestDefaultHome() }
        addRow("检查更新") { Updater.checkManual(this) }
        addRow("关于", "版本 ${versionName()}") { showAbout() }
        addNote("小提示：长按 OK 可以置顶/隐藏应用；菜单键打开设置；主页按返回键不会退出。")
        focusFirstInSub()
    }

    private fun refreshGlass(v: View) {
        v.invalidate()
        if (v is ViewGroup) for (i in 0 until v.childCount) refreshGlass(v.getChildAt(i))
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (_: Exception) { "?" }

    private fun showAbout() {
        val pi = try { packageManager.getPackageInfo(packageName, 0) } catch (_: Exception) { null }
        val code = if (pi == null) "?" else if (Build.VERSION.SDK_INT >= 28) {
            pi.longVersionCode.toString()
        } else {
            @Suppress("DEPRECATION") pi.versionCode.toString()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("液态桌面")
            .setMessage("版本 ${pi?.versionName ?: "?"}（$code）\n\n液态玻璃电视桌面：手机上传动态壁纸、遥控器焦点动效、底部 Dock 放大镜。\n仅供自己使用，请勿传播。")
            .setPositiveButton("好", null)
            .show()
        dialog.window?.setBackgroundDrawable(GlassDrawable(28f, resources.displayMetrics.density))
    }

    private fun requestDefaultHome() {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val rm = getSystemService(android.app.role.RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
                    if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME)) {
                        toast("液态桌面已经是默认桌面了，按主页键就会回来")
                        return
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(
                        rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 42
                    )
                    return
                }
            } catch (_: Exception) {}
        }
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            toast("在系统设置里把「液态桌面」选为默认桌面")
        } catch (_: Exception) {
            toast("这台电视不让第三方设默认桌面（雷鸟系统常见）。可到系统设置 → 应用 → 默认应用 里找找；实在不行就从多屏互动/应用列表打开液态桌面使用")
        }
    }

    private fun showHidden() {
        showSub("hidden", "隐藏应用管理")
        val hidden = hiddenSet()
        val hiddenApps = apps.filter { it.pkg in hidden }
        if (hiddenApps.isEmpty()) {
            addNote("没有隐藏的应用。在主页长按 OK 可以隐藏应用。")
        }
        for (app in hiddenApps) {
            addRow(app.label, "点 OK 恢复显示") {
                val set = hiddenSet(); set.remove(app.pkg); saveHidden(set)
                rebuildHome()
                showHidden()
                toast("「${app.label}」已恢复显示")
            }
        }
        focusFirstInSub()
    }

    // ---------- 壁纸 ----------

    private fun currentWallpaperDesc(): String {
        return when (prefs.getString("wpType", WP_BUILTIN)) {
            WP_VIDEO -> "视频壁纸"
            WP_IMAGE -> "图片壁纸"
            else -> {
                val idx = prefs.getString("wpValue", "0")?.toIntOrNull() ?: 0
                "内置 · " + BUILTIN_THEMES[idx.coerceIn(0, BUILTIN_THEMES.size - 1)].name
            }
        }
    }

    private fun applySavedWallpaper() {
        val type = prefs.getString("wpType", WP_BUILTIN) ?: WP_BUILTIN
        val value = prefs.getString("wpValue", "0") ?: "0"
        if ((type == WP_VIDEO || type == WP_IMAGE) && !File(value).exists()) {
            prefs.edit().putString("wpType", WP_BUILTIN).putString("wpValue", "0").apply()
            wallpaper.apply(WP_BUILTIN, "0")
        } else {
            wallpaper.apply(type, value)
        }
    }

    private fun setWallpaper(type: String, value: String) {
        prefs.edit().putString("wpType", type).putString("wpValue", value).apply()
        wallpaper.apply(type, value)
    }

    private fun showWallpaperMenu() {
        showSub("wallpaper", "换壁纸")
        addRow("手机上传", "推荐") { showUpload() }
        addRow("本地 / U盘选择") { ensureStoragePermission(); showFiles(null) }
        addRow("内置动态主题", currentWallpaperDesc()) { showBuiltin() }
        addNote("推荐 1080p H.264 MP4 视频做动态壁纸，流畅又清晰；4K 视频这台电视可能卡。mkv 等格式支持有限，放不了会自动切回内置壁纸。")
        focusFirstInSub()
    }

    private fun showBuiltin() {
        showSub("builtin", "内置动态主题")
        val curType = prefs.getString("wpType", WP_BUILTIN)
        val curIdx = prefs.getString("wpValue", "0")?.toIntOrNull() ?: 0
        BUILTIN_THEMES.forEachIndexed { i, theme ->
            val row = GlassCardView(this, 24f)
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(30), 0, dp(34), 0)
            }
            val swatch = View(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(theme.top, theme.blobs[0], theme.bottom)
                ).apply { cornerRadius = dpF(16f) }
            }
            inner.addView(swatch, LinearLayout.LayoutParams(dp(110), dp(52)))
            val name = textView(theme.name, 21f).apply { setPadding(dp(26), 0, 0, 0) }
            inner.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            if (curType == WP_BUILTIN && curIdx == i) {
                inner.addView(textView("使用中", 18f, color = Color.rgb(140, 240, 200)))
            }
            row.addView(inner, FrameLayout.LayoutParams(-1, -1))
            row.setOnFocusChangeListener { v, hasFocus ->
                (v as GlassCardView).setGlassFocused(hasFocus)
                animateCardScale(v, if (hasFocus) 1.03f else 1.0f)
                if (hasFocus && GlassStyle.fxEnabled) v.playSoundEffect(SoundEffectConstants.CLICK)
            }
            row.setOnClickListener { v ->
                pressThen(v) {
                    setWallpaper(WP_BUILTIN, i.toString())
                    toast("已换上「${theme.name}」")
                    showHome()
                }
            }
            subColumn.addView(row, LinearLayout.LayoutParams(-1, dp(84)).apply {
                setMargins(0, dp(7), 0, dp(7))
            })
        }
        focusFirstInSub()
    }

    // ---------- 手机上传 ----------

    private fun showUpload() {
        page = Page.UPLOAD
        homePage.visibility = View.GONE
        subPage.visibility = View.GONE
        uploadPage.visibility = View.VISIBLE
        uploadBar.progress = 0
        uploadBar.visibility = View.INVISIBLE
        uploadStatus.text = "等待手机上传…（离开这个页面上传服务会自动关闭）"
        startUploadServer()
        uploadPage.post {
            findFirstFocusable(uploadPage)?.requestFocus()
        }
    }

    private fun startUploadServer() {
        if (uploadServer != null) return
        val ip = localIp()
        uploadAddress.text = if (ip != null) "http://$ip:${UploadServer.PORT}"
            else "电视还没联网，请先连 WiFi"
        if (ip == null) {
            uploadStatus.text = "没检测到网络地址：请确认电视已连 WiFi 或网线，再重新进入这个页面。"
            return
        }
        val server = UploadServer(
            saveDir = File(filesDir, "wallpapers"),
            onProgress = { written, total ->
                if (written < 512 * 1024) uploadStartAt = System.currentTimeMillis()
                runOnUiThread {
                    uploadBar.visibility = View.VISIBLE
                    val pct = if (total > 0) (written * 100 / total).toInt() else 0
                    uploadBar.progress = pct
                    val elapsed = maxOf(1L, System.currentTimeMillis() - uploadStartAt)
                    val speed = written / 1024.0 / elapsed * 1000
                    uploadStatus.text = if (total > 0) {
                        "正在接收 $pct% · %.1f/%.1f MB · %.0f KB/s"
                            .format(written / 1048576.0, total / 1048576.0, speed)
                    } else {
                        "正在接收 %.1f MB · %.0f KB/s".format(written / 1048576.0, speed)
                    }
                }
            },
            onComplete = { file, isVideo, original ->
                runOnUiThread {
                    uploadBar.progress = 100
                    setWallpaper(if (isVideo) WP_VIDEO else WP_IMAGE, file.absolutePath)
                    uploadStatus.text = "上传成功！已换上新壁纸（$original）。按返回回桌面看看效果。"
                    toast("壁纸上传成功，已自动换上")
                }
            },
            onError = { msg ->
                runOnUiThread {
                    uploadStatus.text = "上传失败：$msg"
                    toast("上传失败：$msg")
                }
            }
        )
        uploadStartAt = System.currentTimeMillis()
        if (server.start()) {
            uploadServer = server
        } else {
            uploadAddress.text = "上传服务启动失败"
        }
    }

    private fun stopUploadServer() {
        uploadServer?.stop()
        uploadServer = null
    }

    // ---------- 本地文件 ----------

    private fun ensureStoragePermission() {
        val perms = if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val missing = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 7)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7 && page == Page.SUB && subKind == "files") {
            showFiles(currentDir)
        }
    }

    private fun storageRoots(): List<File> {
        val roots = mutableListOf<File>()
        val internal = File("/storage/emulated/0")
        if (internal.exists()) roots.add(internal)
        File("/storage").listFiles()?.forEach { f ->
            if (f.isDirectory && f.name != "emulated" && f.name != "self") roots.add(f)
        }
        return roots
    }

    private fun isMediaFile(f: File): Boolean {
        val ext = f.extension.lowercase(Locale.US)
        return ext in UploadServer.VIDEO_EXT || ext in UploadServer.IMAGE_EXT
    }

    private fun showFiles(dir: File?) {
        currentDir = dir
        showSub("files", if (dir == null) "本地 / U盘选择" else dir.name.ifEmpty { dir.absolutePath })
        if (dir == null) {
            val roots = storageRoots()
            if (roots.isEmpty()) addNote("没找到存储设备。插上 U盘后重新进入这个页面试试。")
            for (root in roots) {
                val label = if (root.absolutePath == "/storage/emulated/0") "电视内部存储" else "U盘 / 移动存储（${root.name}）"
                addRow(label, root.absolutePath) { showFiles(root) }
            }
            addNote("选视频或图片文件就会设为壁纸。推荐 1080p MP4；如果列表是空的，可能是电视没给读取权限，去系统设置里给「液态桌面」开存储权限。")
        } else {
            val children = try { dir.listFiles()?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }
            val dirs = children.filter { it.isDirectory && !it.name.startsWith(".") }
                .sortedBy { it.name.lowercase(Locale.CHINA) }
            val files = children.filter { it.isFile && isMediaFile(it) }
                .sortedBy { it.name.lowercase(Locale.CHINA) }
            if (dirs.isEmpty() && files.isEmpty()) {
                addNote("这个文件夹里没有视频或图片（或没有读取权限）。")
            }
            for (d in dirs) {
                addRow("▸ ${d.name}", "文件夹") { showFiles(d) }
            }
            for (f in files) {
                val isVideo = f.extension.lowercase(Locale.US) in UploadServer.VIDEO_EXT
                val sizeMb = f.length() / 1048576.0
                addRow(f.name, "%s · %.1f MB".format(if (isVideo) "视频" else "图片", sizeMb)) {
                    setWallpaper(if (isVideo) WP_VIDEO else WP_IMAGE, f.absolutePath)
                    toast("已设为壁纸：${f.name}")
                    showHome()
                }
            }
        }
        focusFirstInSub()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}
