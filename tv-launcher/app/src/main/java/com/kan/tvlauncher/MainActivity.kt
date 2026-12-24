package com.kan.tvlauncher

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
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
import android.os.StatFs
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.ArrayAdapter
import android.widget.FrameLayout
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

enum class Page { HOME, SUB, UPLOAD, SETTINGS }

/**
 * 液态桌面 1.1.0：主页按 HaloTV 5.0 界面改版（玻璃底栏驼峰+名称气泡+
 * 神奇 App 配色壁纸+第二排预览+控制中心+翻页时钟屏保），
 * 设置页为 Aerial 风左右分栏。布局借鉴公开截图，代码全部自写。
 */
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var wallpaper: WallpaperView
    private lateinit var magic: MagicWallpaperView
    private lateinit var homePage: FrameLayout
    private lateinit var headerClock: TextView
    private lateinit var headerDate: TextView
    private lateinit var headerStatus: TextView
    private lateinit var bubbleWrap: FrameLayout
    private lateinit var bubble: GlassCardView
    private lateinit var bubbleText: TextView
    private lateinit var previewRow: LinearLayout
    private lateinit var dockPlate: DockPlateView
    private lateinit var dockRow: LinearLayout
    private lateinit var allAppsPanel: FrameLayout
    private lateinit var allAppsGrid: LinearLayout
    private lateinit var controlPanel: FrameLayout
    private lateinit var controlColumn: LinearLayout
    private lateinit var settingsPage: FrameLayout
    private lateinit var settingsCats: LinearLayout
    private lateinit var settingsRows: LinearLayout
    private lateinit var settingsRowsScroll: ScrollView
    private lateinit var subPage: LinearLayout
    private lateinit var subTitle: TextView
    private lateinit var subColumn: LinearLayout
    private lateinit var uploadPage: LinearLayout
    private lateinit var uploadAddress: TextView
    private lateinit var uploadStatus: TextView
    private lateinit var uploadBar: ProgressBar
    private lateinit var saverPage: FrameLayout
    private lateinit var saverHour: TextView
    private lateinit var saverMinute: TextView
    private lateinit var saverDate: TextView

    private var page: Page = Page.HOME
    private var subKind: String = ""
    private var returnToSettings: Boolean = false
    private var settingsCat: Int = 0
    private var allAppsOpen = false
    private var controlOpen = false
    private var saverOn = false
    private var saverFlip = true
    private var currentDir: File? = null
    private var apps: List<AppEntry> = emptyList()
    private var appsSignature: String = ""
    private var dockApps: List<AppEntry> = emptyList()
    private var lastDockIndex: Int = 0
    private var uploadServer: UploadServer? = null
    private var uploadStartAt: Long = 0
    private var resumedFlag = false
    private var lastInteractionAt: Long = System.currentTimeMillis()
    private var lastSaverMinute: String = ""
    private val colorCache = HashMap<String, Int>()

    private val ioPool = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    private val clockTick = object : Runnable {
        override fun run() {
            updateHeader()
            if (saverOn && saverFlip) updateSaverClock()
            handler.postDelayed(this, 1000)
        }
    }
    private val bubbleHide = Runnable { bubble.animate().alpha(0f).setDuration(300).start() }
    private val humpRetract = Runnable { dockPlate.setHumpAmount(0f) }
    private val idleCheck = object : Runnable {
        override fun run() {
            maybeStartSaver()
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
        magic = MagicWallpaperView(this)
        root.addView(magic, FrameLayout.LayoutParams(-1, -1))

        homePage = buildHomePage()
        root.addView(homePage, FrameLayout.LayoutParams(-1, -1))
        allAppsPanel = buildAllAppsPanel()
        allAppsPanel.visibility = View.GONE
        root.addView(allAppsPanel, FrameLayout.LayoutParams(-1, -1))
        controlPanel = buildControlPanel()
        controlPanel.visibility = View.GONE
        root.addView(controlPanel, FrameLayout.LayoutParams(-1, -1))
        settingsPage = buildSettingsPage()
        settingsPage.visibility = View.GONE
        root.addView(settingsPage, FrameLayout.LayoutParams(-1, -1))
        subPage = buildSubPage()
        subPage.visibility = View.GONE
        root.addView(subPage, FrameLayout.LayoutParams(-1, -1))
        uploadPage = buildUploadPage()
        uploadPage.visibility = View.GONE
        root.addView(uploadPage, FrameLayout.LayoutParams(-1, -1))
        saverPage = buildSaverPage()
        saverPage.visibility = View.GONE
        root.addView(saverPage, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        applyWallpaperMode()
        loadAppsAsync(force = true)
        handler.post(clockTick)
        handler.post(idleCheck)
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
        resumedFlag = true
        lastInteractionAt = System.currentTimeMillis()
        immersive()
        if (wpMode() == "magic") magic.startFloat() else wallpaper.onResume()
        loadAppsAsync(force = false)
        if (page == Page.UPLOAD) startUploadServer()
    }

    override fun onPause() {
        super.onPause()
        resumedFlag = false
        wallpaper.onPause()
        magic.stopFloat()
        stopUploadServer()
    }

    override fun onDestroy() {
        handler.removeCallbacks(clockTick)
        handler.removeCallbacks(idleCheck)
        handler.removeCallbacks(bubbleHide)
        handler.removeCallbacks(humpRetract)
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
        if (event.action == KeyEvent.ACTION_DOWN) {
            lastInteractionAt = System.currentTimeMillis()
            if (saverOn) {
                if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                    event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                    event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
                ) return super.dispatchKeyEvent(event)
                exitSaver()
                return true
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_MENU -> {
                    if (page == Page.HOME && !allAppsOpen) {
                        if (controlOpen) closeControl() else openControl()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (page == Page.HOME && !allAppsOpen && !controlOpen && isDockFocused()) {
                        openAllApps()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (page == Page.HOME && !allAppsOpen && !controlOpen && isDockFocused()) {
                        openControl()
                        return true
                    }
                }
            }
            if (page == Page.HOME && !allAppsOpen && !controlOpen) wakeDockFx()
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isDockFocused(): Boolean {
        val f = currentFocus ?: return false
        var v: View? = f
        while (v != null) {
            if (v === dockRow) return true
            v = v.parent as? View
        }
        return false
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            saverOn -> exitSaver()
            controlOpen -> closeControl()
            allAppsOpen -> closeAllApps()
            page == Page.UPLOAD -> { stopUploadServer(); showWallpaperMenu() }
            page == Page.SETTINGS -> showHome()
            page == Page.SUB -> {
                if (subKind == "files" && currentDir != null) {
                    val parent = currentDir?.parentFile
                    val roots = storageRoots()
                    if (parent == null || roots.any { it.absolutePath == currentDir?.absolutePath }) {
                        showFiles(null)
                    } else {
                        showFiles(parent)
                    }
                } else if (returnToSettings) {
                    showSettings(settingsCat)
                } else {
                    showHome()
                }
            }
            else -> { /* 桌面主页按返回不退出 */ }
        }
    }

    private fun textView(text: String, sizeSp: Float, bold: Boolean = false, color: Int = Color.WHITE): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(6f, 0f, 2f, Color.argb(160, 0, 0, 0))
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    // ---------- 主页（Halo 风） ----------

    private fun buildHomePage(): FrameLayout {
        val page = FrameLayout(this)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(56), dp(36), dp(56), 0)
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headerClock = textView("--:--", if (prefs.getBoolean("clockBig", false)) 76f else 58f, bold = true)
        headerDate = textView("", 19f, color = Color.rgb(220, 240, 255))
        left.addView(headerClock)
        left.addView(headerDate)
        header.addView(left)
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        headerStatus = textView("", 16f, color = Color.rgb(220, 240, 255)).apply {
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
        }
        header.addView(headerStatus)
        page.addView(header, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(40), 0, dp(40), dp(26))
        }
        // 名称气泡（选中项上方，停留 5 秒隐藏）
        bubbleWrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        bubble = GlassCardView(this, 999f).apply {
            isFocusable = false
            isClickable = false
            alpha = 0f
        }
        bubbleText = textView("", 19f, bold = true).apply {
            setPadding(dp(30), dp(11), dp(30), dp(11))
        }
        bubble.addView(bubbleText)
        bubbleWrap.addView(bubble, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
        bottom.addView(bubbleWrap, LinearLayout.LayoutParams(-1, dp(58)))

        // 第二排预览（半透明，不可聚焦；上键展开全部应用）
        previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            alpha = 0.55f
            clipChildren = false
            clipToPadding = false
        }
        bottom.addView(previewRow, LinearLayout.LayoutParams(-2, -2))

        // 玻璃底栏（驼峰底板）
        dockPlate = DockPlateView(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        dockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(30), dp(22), dp(16))
            clipChildren = false
            clipToPadding = false
        }
        dockPlate.addView(dockRow, FrameLayout.LayoutParams(-2, -2))
        bottom.addView(dockPlate, LinearLayout.LayoutParams(-2, -2))

        val hint = textView("上键 全部应用 · 下键 控制中心 · 长按 OK 置顶/隐藏", 14f,
            color = Color.argb(190, 220, 240, 255)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        }
        bottom.addView(hint)
        page.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return page
    }

    private fun buildAllAppsPanel(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(120, 4, 10, 20))
        }
        val panel = GlassCardView(this, 36f).apply {
            isFocusable = false
            isClickable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipChildren = false
            clipToPadding = false
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(44), dp(30), dp(44), dp(26))
            clipChildren = false
            clipToPadding = false
        }
        col.addView(textView("全部应用", 32f, bold = true))
        val scroll = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        allAppsGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, dp(20))
            clipChildren = false
            clipToPadding = false
        }
        scroll.addView(allAppsGrid, ViewGroup.LayoutParams(-1, -2))
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(textView("OK 打开 · 长按 OK 置顶/隐藏 · 返回键收起", 15f,
            color = Color.rgb(200, 225, 245)))
        panel.addView(col, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(panel, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(64), dp(56), dp(64), dp(40))
        })
        return overlay
    }

    private fun buildControlPanel(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(90, 4, 10, 20))
        }
        val panel = GlassCardView(this, 36f).apply {
            isFocusable = false
            isClickable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipChildren = false
            clipToPadding = false
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(36), dp(30), dp(36), dp(26))
            clipChildren = false
            clipToPadding = false
        }
        col.addView(textView("控制中心", 30f, bold = true))
        controlColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, 0)
            clipChildren = false
            clipToPadding = false
        }
        col.addView(controlColumn)
        panel.addView(col, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(panel, FrameLayout.LayoutParams(dp(520), -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            setMargins(0, dp(40), dp(48), dp(40))
        })
        return overlay
    }

    private fun showHome() {
        page = Page.HOME
        subPage.visibility = View.GONE
        uploadPage.visibility = View.GONE
        settingsPage.visibility = View.GONE
        homePage.visibility = View.VISIBLE
        lastInteractionAt = System.currentTimeMillis()
        focusDock(lastDockIndex)
    }

    private fun focusDock(index: Int) {
        dockRow.post {
            val count = dockRow.childCount
            if (count == 0) return@post
            val i = index.coerceIn(0, count - 1)
            dockRow.getChildAt(i).requestFocus()
        }
    }

    private fun updateHeader() {
        if (!::headerClock.isInitialized) return
        val now = Calendar.getInstance()
        headerClock.text = SimpleDateFormat("HH:mm", Locale.CHINA).format(now.time)
        val week = arrayOf("星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六")
        val greeting = when (now.get(Calendar.HOUR_OF_DAY)) {
            in 5..8 -> "早上好"
            in 9..11 -> "上午好"
            in 12..13 -> "中午好"
            in 14..17 -> "下午好"
            in 18..22 -> "晚上好"
            else -> "夜深了"
        }
        headerDate.text = SimpleDateFormat("M月d日", Locale.CHINA).format(now.time) +
            "  " + week[now.get(Calendar.DAY_OF_WEEK) - 1] + "  ·  " + greeting
        headerStatus.text = networkInfo() + "\n" + memStorageInfo()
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

    private fun memStorageInfo(): String {
        var mem = ""
        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            mem = "可用运存 %.1fGB".format(mi.availMem / 1073741824.0)
        } catch (_: Exception) {}
        var storage = ""
        try {
            val stat = StatFs(filesDir.absolutePath)
            storage = "可用存储 %.0fGB".format(stat.availableBytes / 1073741824.0)
        } catch (_: Exception) {}
        return listOf(mem, storage).filter { it.isNotEmpty() }.joinToString(" · ")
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

    // ---------- 应用列表与底栏 ----------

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

    private fun appColor(app: AppEntry): Int =
        colorCache.getOrPut(app.pkg) { extractDominantColor(app.icon) }

    private fun pinnedList(): MutableList<String> =
        (prefs.getString("pinned", "") ?: "").split(",").filter { it.isNotEmpty() }.toMutableList()

    private fun hiddenSet(): MutableSet<String> =
        (prefs.getString("hidden", "") ?: "").split(",").filter { it.isNotEmpty() }.toMutableSet()

    private fun savePinned(list: List<String>) =
        prefs.edit().putString("pinned", list.joinToString(",")).apply()

    private fun saveHidden(set: Set<String>) =
        prefs.edit().putString("hidden", set.joinToString(",")).apply()

    private fun dockCount(): Int = prefs.getInt("dockCount", 5).coerceIn(4, 8)
    private fun iconShape(): Int = prefs.getInt("iconShape", SHAPE_RECT).coerceIn(0, 2)

    private fun rebuildHome() {
        val hidden = hiddenSet()
        val visible = apps.filter { it.pkg !in hidden }
        val count = dockCount()
        val pinned = pinnedList().mapNotNull { pkg -> visible.firstOrNull { it.pkg == pkg } }
        val rest = visible.filter { it !in pinned }
        dockApps = (pinned + rest).take(count)
        val previewApps = visible.filter { it !in dockApps }.take(count)

        // 底栏尺寸：底栏长度固定，图标随数量调整
        val screenW = resources.displayMetrics.widthPixels
        val plateW = (screenW * 0.88f).toInt()
        val itemW = ((plateW - dp(44)) / count) - dp(10)
        val itemH = when (iconShape()) {
            SHAPE_RECT -> (itemW * 0.60f).toInt()
            else -> minOf(itemW, dp(150))
        }
        dockPlate.bumpWidthPx = itemW * 1.45f

        dockRow.removeAllViews()
        if (dockApps.isEmpty()) {
            val item = makeDockFunction("设置", itemW, itemH) { showSettings(0) }
            dockRow.addView(item, LinearLayout.LayoutParams(itemW, itemH).apply {
                setMargins(dp(5), 0, dp(5), 0)
            })
        }
        dockApps.forEachIndexed { index, app ->
            val item = makeDockItem(app, index)
            dockRow.addView(item, LinearLayout.LayoutParams(itemW, itemH).apply {
                setMargins(dp(5), 0, dp(5), 0)
            })
        }

        // 第二排预览
        previewRow.removeAllViews()
        if (prefs.getBoolean("previewRow", true) && previewApps.isNotEmpty()) {
            previewRow.visibility = View.VISIBLE
            val pw = (itemW * 0.82f).toInt()
            val ph = (itemH * 0.82f).toInt()
            for (app in previewApps) {
                val tile = ShapeIconView(this, app.icon, iconShape(), appColor(app)).apply {
                    isFocusable = false
                    isClickable = false
                }
                previewRow.addView(tile, LinearLayout.LayoutParams(pw, ph).apply {
                    setMargins(dp(5), dp(2), dp(5), dp(8))
                })
            }
        } else {
            previewRow.visibility = View.GONE
        }

        rebuildAllAppsGrid(visible)
        if (page == Page.HOME && !allAppsOpen && !controlOpen && currentFocus == null) {
            focusDock(lastDockIndex)
        }
        // 神奇 App：初始配色跟随底栏首项/当前焦点
        if (wpMode() == "magic") {
            val cur = dockApps.getOrNull(lastDockIndex) ?: dockApps.firstOrNull()
            if (cur != null) magic.setApp(appColor(cur), cur.icon)
        }
    }

    private fun rebuildAllAppsGrid(visible: List<AppEntry>) {
        allAppsGrid.removeAllViews()
        if (visible.isEmpty()) {
            allAppsGrid.addView(textView("没找到可打开的应用（或都被隐藏了，可在设置里恢复）", 20f))
            return
        }
        for (rowApps in visible.chunked(6)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            for (app in rowApps) {
                row.addView(makeGridCard(app), LinearLayout.LayoutParams(0, dp(158), 1f).apply {
                    setMargins(dp(9), dp(9), dp(9), dp(9))
                })
            }
            repeat(6 - rowApps.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(158), 1f).apply {
                    setMargins(dp(9), dp(9), dp(9), dp(9))
                })
            }
            allAppsGrid.addView(row)
        }
    }

    private fun makeDockItem(app: AppEntry, index: Int): FrameLayout {
        val item = FrameLayout(this).apply {
            isFocusable = true
            isClickable = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            clipChildren = false
            clipToPadding = false
        }
        val tile = ShapeIconView(this, app.icon, iconShape(), appColor(app))
        item.addView(tile, FrameLayout.LayoutParams(-1, -1))
        item.setOnFocusChangeListener { v, hasFocus ->
            tile.glow = hasFocus
            if (hasFocus) {
                lastDockIndex = index
                animateScale(v, 1.2f)
                if (GlassStyle.fxEnabled) v.playSoundEffect(SoundEffectConstants.CLICK)
                showBubble(app.label, v)
                updateHump(v)
                if (wpMode() == "magic") magic.setApp(appColor(app), app.icon)
                parallaxTo(v)
            } else {
                animateScale(v, 1.0f)
            }
        }
        item.setOnClickListener { v -> pressThen(v) { launchApp(app) } }
        item.setOnLongClickListener { showAppMenu(app); true }
        return item
    }

    private fun makeDockFunction(label: String, w: Int, h: Int, action: () -> Unit): FrameLayout {
        val item = FrameLayout(this).apply {
            isFocusable = true
            isClickable = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        val card = GlassCardView(this, 24f).apply { isFocusable = false; isClickable = false }
        card.addView(textView(label, 20f, bold = true).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        item.addView(card, FrameLayout.LayoutParams(w, h))
        item.setOnFocusChangeListener { v, hasFocus ->
            card.setGlassFocused(hasFocus)
            animateScale(v, if (hasFocus) 1.2f else 1.0f)
            if (hasFocus) { showBubble(label, v); updateHump(v) }
        }
        item.setOnClickListener { v -> pressThen(v, action) }
        return item
    }

    private fun makeGridCard(app: AppEntry): GlassCardView {
        val card = GlassCardView(this, 28f)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(8))
        }
        val tile = ShapeIconView(this, app.icon, SHAPE_SQUARE, appColor(app))
        col.addView(tile, LinearLayout.LayoutParams(dp(78), dp(78)))
        col.addView(textView(app.label, 18f).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(7), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        card.addView(col, FrameLayout.LayoutParams(-1, -1))
        card.setOnFocusChangeListener { v, hasFocus ->
            (v as GlassCardView).setGlassFocused(hasFocus)
            tile.glow = hasFocus
            animateScale(v, if (hasFocus) 1.12f else 1.0f)
            if (hasFocus) {
                if (GlassStyle.fxEnabled) v.playSoundEffect(SoundEffectConstants.CLICK)
                if (wpMode() == "magic") magic.setApp(appColor(app), app.icon)
                ensureVisible(v)
            }
        }
        card.setOnClickListener { v -> pressThen(v) { launchApp(app) } }
        card.setOnLongClickListener { showAppMenu(app); true }
        return card
    }

    /** 名称气泡：定位到选中项上方居中，停留 5 秒隐藏。 */
    private fun showBubble(label: String, anchor: View) {
        if (!prefs.getBoolean("nameBubble", true)) {
            bubble.alpha = 0f
            return
        }
        bubbleText.text = label
        bubble.post {
            val loc = IntArray(2); anchor.getLocationOnScreen(loc)
            val wrapLoc = IntArray(2); bubbleWrap.getLocationOnScreen(wrapLoc)
            val centerX = loc[0] - wrapLoc[0] + anchor.width / 2f
            val x = (centerX - bubble.width / 2f)
                .coerceIn(0f, maxOf(0f, (bubbleWrap.width - bubble.width).toFloat()))
            bubble.animate().translationX(x).alpha(1f).setDuration(240).start()
        }
        handler.removeCallbacks(bubbleHide)
        handler.postDelayed(bubbleHide, 5000)
    }

    /** 驼峰跟随焦点，停留 3 秒收起。 */
    private fun updateHump(anchor: View) {
        anchor.post {
            dockPlate.humpCenterX = dockRow.left + anchor.left + anchor.width / 2f
            dockPlate.setHumpAmount(1f)
        }
        handler.removeCallbacks(humpRetract)
        handler.postDelayed(humpRetract, 3000)
    }

    /** 有按键时恢复气泡与驼峰。 */
    private fun wakeDockFx() {
        val f = currentFocus ?: return
        if (!isDockFocused()) return
        val app = dockApps.getOrNull(lastDockIndex)
        if (app != null) showBubble(app.label, f)
        updateHump(f)
    }

    private fun animateScale(v: View, target: Float) {
        if (!GlassStyle.fxEnabled) {
            v.scaleX = 1f; v.scaleY = 1f
            return
        }
        v.z = if (target > 1f) 10f else 0f
        v.animate().scaleX(target).scaleY(target)
            .setDuration(300).setInterpolator(OvershootInterpolator(2.0f)).start()
    }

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
        if (!GlassStyle.fxEnabled || wpMode() == "magic") return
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
            if (isPinned) "取消置顶（从底栏移走）" else "置顶到底栏",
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
                        toast(if (isPinned) "已取消置顶" else "已置顶到底栏")
                        if (!allAppsOpen) focusDock(lastDockIndex)
                    }
                    1 -> {
                        val hidden = hiddenSet(); hidden.add(app.pkg); saveHidden(hidden)
                        rebuildHome()
                        toast("已隐藏，可在 设置 → 应用 → 隐藏应用管理 里恢复")
                        if (allAppsOpen) focusFirstInGrid() else focusDock(lastDockIndex)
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

    // ---------- 全部应用 / 控制中心 ----------

    private fun openAllApps() {
        allAppsOpen = true
        allAppsPanel.visibility = View.VISIBLE
        allAppsPanel.alpha = 0f
        allAppsPanel.animate().alpha(1f).setDuration(220).start()
        focusFirstInGrid()
    }

    private fun focusFirstInGrid() {
        allAppsGrid.post { findFirstFocusable(allAppsGrid)?.requestFocus() }
    }

    private fun closeAllApps() {
        allAppsOpen = false
        allAppsPanel.visibility = View.GONE
        focusDock(lastDockIndex)
    }

    private fun openControl() {
        controlOpen = true
        rebuildControl()
        controlPanel.visibility = View.VISIBLE
        controlPanel.alpha = 0f
        controlPanel.animate().alpha(1f).setDuration(220).start()
        controlColumn.post { findFirstFocusable(controlColumn)?.requestFocus() }
    }

    private fun closeControl() {
        controlOpen = false
        controlPanel.visibility = View.GONE
        if (page == Page.HOME) focusDock(lastDockIndex)
    }

    private fun rebuildControl() {
        controlColumn.removeAllViews()
        fun row(title: String, value: String = "", action: () -> Unit) {
            val r = makeRow(title, value) { closeControl(); action() }
            controlColumn.addView(r, LinearLayout.LayoutParams(-1, dp(72)).apply {
                setMargins(0, dp(6), 0, dp(6))
            })
        }
        row("壁纸与屏保", currentWallpaperDesc()) { showSettings(1) }
        row("液态桌面设置") { showSettings(0) }
        row("系统设置") { openSystemSettings() }
        row("网络", networkInfo()) { toast(networkInfo()) }
        row("运存 / 存储", memStorageInfo()) { toast(memStorageInfo()) }
        row("设为默认桌面") { requestDefaultHome() }
        row("检查更新", "版本 ${versionName()}") { Updater.checkManual(this) }
    }

    private fun findFirstFocusable(parent: ViewGroup): View? {
        for (i in 0 until parent.childCount) {
            val v = parent.getChildAt(i)
            if (v.isFocusable) return v
            if (v is ViewGroup) findFirstFocusable(v)?.let { return it }
        }
        return null
    }

    // ---------- 设置页（Aerial 风左右分栏） ----------

    private data class SetRow(
        val title: String,
        val desc: String,
        val value: String,
        val options: List<String>? = null,
        val current: Int = -1,
        val onPick: ((Int) -> Unit)? = null,
        val action: (() -> Unit)? = null
    )

    private val settingsCatNames = listOf("桌面", "壁纸与屏保", "外观", "应用", "系统")

    private fun buildSettingsPage(): FrameLayout {
        val page = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 6, 12, 24))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(64), dp(40), dp(64), dp(32))
        }
        root.addView(textView("设置", 38f, bold = true))
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(24), 0, 0)
        }
        settingsCats = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        body.addView(settingsCats, LinearLayout.LayoutParams(dp(300), -1))
        settingsRowsScroll = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        settingsRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(36), 0, dp(10), dp(30))
            clipChildren = false
            clipToPadding = false
        }
        settingsRowsScroll.addView(settingsRows, ViewGroup.LayoutParams(-1, -2))
        body.addView(settingsRowsScroll, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(textView("左栏选分类 · 右键进设置行 · OK 打开选项 · 返回键回桌面", 15f,
            color = Color.rgb(200, 225, 245)))
        page.addView(root, FrameLayout.LayoutParams(-1, -1))
        return page
    }

    private fun showSettings(cat: Int, focusRow: Int = -1) {
        page = Page.SETTINGS
        settingsCat = cat.coerceIn(0, settingsCatNames.size - 1)
        homePage.visibility = View.GONE
        subPage.visibility = View.GONE
        uploadPage.visibility = View.GONE
        allAppsPanel.visibility = View.GONE; allAppsOpen = false
        controlPanel.visibility = View.GONE; controlOpen = false
        settingsPage.visibility = View.VISIBLE
        rebuildSettingsCats()
        rebuildSettingsRows(focusRow)
        if (focusRow < 0) {
            settingsCats.post {
                if (settingsCat < settingsCats.childCount) {
                    settingsCats.getChildAt(settingsCat).requestFocus()
                }
            }
        }
    }

    private fun rebuildSettingsCats() {
        settingsCats.removeAllViews()
        settingsCatNames.forEachIndexed { i, name ->
            val row = makeSettingView(name, "", "", isCat = true)
            row.setOnFocusChangeListener { v, hasFocus ->
                applySettingFocus(v, hasFocus, isCat = true)
                if (hasFocus && settingsCat != i) {
                    settingsCat = i
                    rebuildSettingsRows(-1)
                }
            }
            row.setOnClickListener {
                settingsCat = i
                rebuildSettingsRows(0)
            }
            settingsCats.addView(row, LinearLayout.LayoutParams(-1, dp(68)).apply {
                setMargins(0, dp(5), dp(16), dp(5))
            })
        }
    }

    private fun rebuildSettingsRows(focusRow: Int) {
        settingsRows.removeAllViews()
        val rows = settingsRowsFor(settingsCat)
        rows.forEachIndexed { i, r ->
            val view = makeSettingView(r.title, r.desc, r.value, isCat = false)
            view.setOnFocusChangeListener { v, hasFocus ->
                applySettingFocus(v, hasFocus, isCat = false)
                if (hasFocus) ensureVisible(v)
            }
            view.setOnClickListener {
                when {
                    r.options != null && r.onPick != null ->
                        showOptionDialog(r.title, r.options, r.current) { picked ->
                            r.onPick.invoke(picked)
                            rebuildSettingsRows(i)
                        }
                    r.action != null -> r.action.invoke()
                }
            }
            settingsRows.addView(view, LinearLayout.LayoutParams(-1, dp(88)).apply {
                setMargins(0, dp(5), 0, dp(5))
            })
        }
        if (focusRow >= 0 && focusRow < settingsRows.childCount) {
            settingsRows.post { settingsRows.getChildAt(focusRow).requestFocus() }
        }
    }

    /** Aerial 风设置行：白色圆角焦点条，获焦文字变深。 */
    private fun makeSettingView(title: String, desc: String, value: String, isCat: Boolean): FrameLayout {
        val row = FrameLayout(this).apply {
            isFocusable = true
            isClickable = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            tag = arrayOf<TextView?>(null, null, null)
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), 0, dp(28), 0)
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = textView(title, if (isCat) 22f else 21f, bold = isCat)
        texts.addView(titleTv)
        var descTv: TextView? = null
        if (desc.isNotEmpty()) {
            descTv = textView(desc, 15f, color = Color.rgb(195, 222, 242))
            texts.addView(descTv)
        }
        inner.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        var valueTv: TextView? = null
        if (value.isNotEmpty()) {
            valueTv = textView(value, 19f, color = Color.rgb(180, 225, 250))
            inner.addView(valueTv)
        }
        @Suppress("UNCHECKED_CAST")
        val tagArr = row.tag as Array<TextView?>
        tagArr[0] = titleTv; tagArr[1] = descTv; tagArr[2] = valueTv
        row.addView(inner, FrameLayout.LayoutParams(-1, -1))
        applySettingFocus(row, false, isCat)
        return row
    }

    private fun applySettingFocus(v: View, focused: Boolean, isCat: Boolean) {
        val radius = dpF(if (isCat) 20f else 22f)
        v.background = GradientDrawable().apply {
            cornerRadius = radius
            if (focused) {
                setColor(Color.WHITE)
            } else {
                setColor(Color.argb(if (isCat) 36 else 30, 220, 240, 255))
                setStroke(dp(1), Color.argb(70, 255, 255, 255))
            }
        }
        @Suppress("UNCHECKED_CAST")
        val tagArr = v.tag as? Array<TextView?> ?: return
        tagArr[0]?.setTextColor(if (focused) Color.rgb(16, 24, 38) else Color.WHITE)
        tagArr[0]?.setShadowLayer(if (focused) 0f else 6f, 0f, 2f, Color.argb(160, 0, 0, 0))
        tagArr[1]?.setTextColor(if (focused) Color.rgb(90, 105, 125) else Color.rgb(195, 222, 242))
        tagArr[1]?.setShadowLayer(if (focused) 0f else 6f, 0f, 2f, Color.argb(160, 0, 0, 0))
        tagArr[2]?.setTextColor(if (focused) Color.rgb(30, 110, 200) else Color.rgb(180, 225, 250))
        tagArr[2]?.setShadowLayer(if (focused) 0f else 6f, 0f, 2f, Color.argb(160, 0, 0, 0))
        if (focused && GlassStyle.fxEnabled) v.playSoundEffect(SoundEffectConstants.CLICK)
    }

    /** 白底选项弹卡：勾选当前值，返回回原行。 */
    private fun showOptionDialog(title: String, options: List<String>, current: Int, onPick: (Int) -> Unit) {
        val labels = options.mapIndexed { i, s -> if (i == current) "✓  $s" else "     $s" }
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = super.getView(position, convertView, parent) as TextView
                tv.setTextColor(Color.rgb(16, 24, 38))
                tv.textSize = 21f
                tv.setPadding(dp(36), dp(20), dp(36), dp(20))
                return tv
            }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setAdapter(adapter) { _, which -> onPick(which) }
            .show()
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            cornerRadius = dpF(28f)
            setColor(Color.WHITE)
        })
        dialog.listView?.post {
            if (current in labels.indices) dialog.listView?.setSelection(current)
        }
    }

    private fun boolRow(title: String, desc: String, key: String, def: Boolean,
                        after: (() -> Unit)? = null): SetRow {
        val cur = prefs.getBoolean(key, def)
        return SetRow(title, desc, if (cur) "开" else "关",
            options = listOf("开", "关"), current = if (cur) 0 else 1,
            onPick = { picked ->
                prefs.edit().putBoolean(key, picked == 0).apply()
                after?.invoke()
            })
    }

    private fun settingsRowsFor(cat: Int): List<SetRow> {
        return when (cat) {
            0 -> listOf( // 桌面
                SetRow("底栏应用数量", "每排放几个应用，底栏长度不变", "${dockCount()} 个",
                    options = (4..8).map { "$it 个" }, current = dockCount() - 4,
                    onPick = { picked ->
                        prefs.edit().putInt("dockCount", picked + 4).apply()
                        rebuildHome()
                    }),
                SetRow("底栏图标形状", "长方形 / 圆角正方形 / 圆形",
                    listOf("长方形", "圆角正方形", "圆形")[iconShape()],
                    options = listOf("长方形", "圆角正方形", "圆形"), current = iconShape(),
                    onPick = { picked ->
                        prefs.edit().putInt("iconShape", picked).apply()
                        rebuildHome()
                    }),
                boolRow("第二排预览", "底栏上方半透明预览下一排应用", "previewRow", true) { rebuildHome() },
                boolRow("时钟大字", "主页左上时钟放大一档", "clockBig", false) {
                    headerClock.textSize = if (prefs.getBoolean("clockBig", false)) 76f else 58f
                },
                SetRow("全部应用", "展开全部应用面板", "", action = {
                    settingsPage.visibility = View.GONE
                    page = Page.HOME
                    homePage.visibility = View.VISIBLE
                    openAllApps()
                })
            )
            1 -> listOf( // 壁纸与屏保
                SetRow("壁纸模式", "神奇 App 随选中应用变色；我的壁纸用上传/本地文件",
                    when (wpMode()) { "magic" -> "神奇 App"; "mine" -> "我的动态壁纸"; else -> "内置主题" },
                    options = listOf("神奇 App", "我的动态壁纸", "内置主题"),
                    current = when (wpMode()) { "magic" -> 0; "mine" -> 1; else -> 2 },
                    onPick = { picked ->
                        val mode = listOf("magic", "mine", "builtin")[picked]
                        prefs.edit().putString("wpMode", mode).apply()
                        applyWallpaperMode()
                        if (mode == "mine" && mineFile() == null) {
                            toast("还没有上传过壁纸，先去手机上传或本地选择")
                        }
                    }),
                SetRow("手机上传壁纸", "手机浏览器打开电视地址传视频/图片", "", action = {
                    returnToSettings = true; showUpload()
                }),
                SetRow("本地 / U盘选择", "从电视存储或 U盘选视频/图片", "", action = {
                    returnToSettings = true; ensureStoragePermission(); showFiles(null)
                }),
                SetRow("内置动态主题", "4 个 Canvas 动态主题", currentBuiltinName(), action = {
                    returnToSettings = true; showBuiltin()
                }),
                SetRow("屏保类型", "闲置后显示什么",
                    if (prefs.getString("saverType", "flip") == "flip") "翻页时钟" else "壁纸续播",
                    options = listOf("翻页时钟", "壁纸续播"),
                    current = if (prefs.getString("saverType", "flip") == "flip") 0 else 1,
                    onPick = { picked ->
                        prefs.edit().putString("saverType", if (picked == 0) "flip" else "wallpaper").apply()
                    }),
                SetRow("屏保等待", "闲置多久进入屏保",
                    saverWaitDesc(),
                    options = listOf("关", "1 分钟", "3 分钟", "5 分钟", "10 分钟"),
                    current = listOf(0, 1, 3, 5, 10).indexOf(prefs.getInt("saverWait", 5)).coerceAtLeast(0),
                    onPick = { picked ->
                        prefs.edit().putInt("saverWait", listOf(0, 1, 3, 5, 10)[picked]).apply()
                        lastInteractionAt = System.currentTimeMillis()
                    }),
                SetRow("壁纸压暗", "压暗壁纸让文字更清楚", "${prefs.getInt("dim", 30)}%",
                    options = listOf("0%", "15%", "30%", "45%", "60%"),
                    current = listOf(0, 15, 30, 45, 60).indexOf(prefs.getInt("dim", 30)).coerceAtLeast(0),
                    onPick = { picked ->
                        val v = listOf(0, 15, 30, 45, 60)[picked]
                        prefs.edit().putInt("dim", v).apply()
                        wallpaper.setDim(v)
                    })
            )
            2 -> listOf( // 外观
                SetRow("玻璃不透明度", "底栏与卡片玻璃浓淡",
                    glassDesc(),
                    options = listOf("淡", "较淡", "适中", "较浓", "浓"),
                    current = glassIndex(),
                    onPick = { picked ->
                        val v = listOf(0.45f, 0.6f, 0.75f, 0.9f, 1.0f)[picked]
                        GlassStyle.alphaFactor = v
                        prefs.edit().putFloat("glassAlpha", v).apply()
                        refreshGlass(window.decorView)
                    }),
                boolRow("焦点动效", "放大回弹、高光扫过、驼峰与气泡动画", "fx", true) {
                    GlassStyle.fxEnabled = prefs.getBoolean("fx", true)
                    if (!GlassStyle.fxEnabled) dockPlate.setHumpAmount(0f, animate = false)
                },
                boolRow("名称气泡", "选中应用时上方显示名称，停留 5 秒隐藏", "nameBubble", true) {
                    if (!prefs.getBoolean("nameBubble", true)) bubble.alpha = 0f
                }
            )
            3 -> listOf( // 应用
                SetRow("隐藏应用管理", "恢复被隐藏的应用",
                    if (hiddenSet().isNotEmpty()) "已隐藏 ${hiddenSet().size} 个" else "无",
                    action = { returnToSettings = true; showHidden() }),
                SetRow("置顶说明", "在底栏或全部应用里长按 OK 置顶/隐藏", "", action = {
                    toast("长按 OK：置顶到底栏 / 隐藏 / 应用信息")
                })
            )
            else -> listOf( // 系统
                SetRow("设为默认桌面", "按主页键回到液态桌面", "", action = { requestDefaultHome() }),
                SetRow("系统设置", "打开电视系统设置", "", action = { openSystemSettings() }),
                SetRow("网络与地址", networkInfo(), "", action = { toast(networkInfo()) }),
                SetRow("检查更新", "每天首次打开自动检查", "版本 ${versionName()}",
                    action = { Updater.checkManual(this) }),
                SetRow("关于", "液态桌面", "版本 ${versionName()}", action = { showAbout() })
            )
        }
    }

    private fun glassIndex(): Int {
        val opts = listOf(0.45f, 0.6f, 0.75f, 0.9f, 1.0f)
        return opts.indices.minByOrNull { kotlin.math.abs(opts[it] - GlassStyle.alphaFactor) } ?: 2
    }

    private fun glassDesc(): String = listOf("淡", "较淡", "适中", "较浓", "浓")[glassIndex()]

    private fun saverWaitDesc(): String {
        val w = prefs.getInt("saverWait", 5)
        return if (w == 0) "关" else "$w 分钟"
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
            .setMessage("版本 ${pi?.versionName ?: "?"}（$code）\n\nHalo 风主页 + Aerial 风设置：神奇 App 配色壁纸、玻璃底栏驼峰、手机上传动态壁纸。\n仅供自己使用，请勿传播。")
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

    // ---------- 子页面（壁纸菜单/内置/隐藏/文件） ----------

    private fun buildSubPage(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(120), dp(48), dp(120), dp(40))
            setBackgroundColor(Color.argb(120, 6, 12, 24))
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
        page.addView(textView("遥控器上下选择 · OK 确认 · 返回键回上一页", 15f,
            color = Color.rgb(200, 225, 245)))
        return page
    }

    private fun showSub(kind: String, title: String) {
        page = Page.SUB
        subKind = kind
        homePage.visibility = View.GONE
        uploadPage.visibility = View.GONE
        settingsPage.visibility = View.GONE
        subPage.visibility = View.VISIBLE
        subTitle.text = title
        subColumn.removeAllViews()
    }

    private fun focusFirstInSub() {
        subColumn.post { findFirstFocusable(subColumn)?.requestFocus() }
    }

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
            animateScale(v, if (hasFocus) 1.03f else 1.0f)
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

    // ---------- 壁纸三模式 ----------

    /** magic 神奇App / mine 我的动态壁纸 / builtin 内置主题。老用户已上传壁纸默认保留 mine。 */
    private fun wpMode(): String {
        prefs.getString("wpMode", null)?.let { return it }
        val oldType = prefs.getString("wpType", WP_BUILTIN)
        return if (oldType == WP_VIDEO || oldType == WP_IMAGE) "mine" else "magic"
    }

    private fun mineType(): String =
        prefs.getString("mineType", null) ?: prefs.getString("wpType", WP_BUILTIN) ?: WP_BUILTIN

    private fun mineValue(): String =
        prefs.getString("mineValue", null) ?: prefs.getString("wpValue", "") ?: ""

    private fun mineFile(): File? {
        val t = mineType()
        if (t != WP_VIDEO && t != WP_IMAGE) return null
        val f = File(mineValue())
        return if (f.exists()) f else null
    }

    private fun builtinIndex(): Int {
        prefs.getInt("builtinIdx", -1).takeIf { it >= 0 }?.let {
            return it.coerceIn(0, BUILTIN_THEMES.size - 1)
        }
        val old = if (prefs.getString("wpType", WP_BUILTIN) == WP_BUILTIN) {
            prefs.getString("wpValue", "0")?.toIntOrNull() ?: 0
        } else 0
        return old.coerceIn(0, BUILTIN_THEMES.size - 1)
    }

    private fun currentBuiltinName(): String = BUILTIN_THEMES[builtinIndex()].name

    private fun currentWallpaperDesc(): String = when (wpMode()) {
        "magic" -> "神奇 App"
        "mine" -> if (mineType() == WP_VIDEO) "我的视频壁纸" else "我的图片壁纸"
        else -> "内置 · " + currentBuiltinName()
    }

    private fun applyWallpaperMode() {
        when (wpMode()) {
            "magic" -> {
                wallpaper.onPause()
                wallpaper.visibility = View.GONE
                magic.visibility = View.VISIBLE
                if (resumedFlag) magic.startFloat()
                val cur = dockApps.getOrNull(lastDockIndex) ?: dockApps.firstOrNull()
                if (cur != null) magic.setApp(appColor(cur), cur.icon)
            }
            "mine" -> {
                magic.stopFloat()
                magic.visibility = View.GONE
                wallpaper.visibility = View.VISIBLE
                val f = mineFile()
                if (f != null) {
                    wallpaper.apply(mineType(), f.absolutePath)
                } else {
                    wallpaper.apply(WP_BUILTIN, builtinIndex().toString())
                }
                if (resumedFlag) wallpaper.onResume()
            }
            else -> {
                magic.stopFloat()
                magic.visibility = View.GONE
                wallpaper.visibility = View.VISIBLE
                wallpaper.apply(WP_BUILTIN, builtinIndex().toString())
                if (resumedFlag) wallpaper.onResume()
            }
        }
    }

    /** 上传/本地选定壁纸：存为「我的壁纸」并切到该模式（不丢旧数据，模式可切回）。 */
    private fun setMineWallpaper(type: String, value: String) {
        prefs.edit()
            .putString("mineType", type)
            .putString("mineValue", value)
            .putString("wpMode", "mine")
            .apply()
        applyWallpaperMode()
    }

    private fun showWallpaperMenu() {
        showSub("wallpaper", "壁纸与屏保")
        addRow("壁纸模式", currentWallpaperDesc()) {
            returnToSettings = true
            showSettings(1)
        }
        addRow("手机上传", "推荐") { showUpload() }
        addRow("本地 / U盘选择") { ensureStoragePermission(); showFiles(null) }
        addRow("内置动态主题", currentBuiltinName()) { showBuiltin() }
        addNote("推荐 1080p H.264 MP4 视频做动态壁纸，流畅又清晰；4K 视频这台电视可能卡。mkv 等格式支持有限，放不了会自动切回内置壁纸。")
        focusFirstInSub()
    }

    private fun showBuiltin() {
        showSub("builtin", "内置动态主题")
        val curIdx = builtinIndex()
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
            if (wpMode() == "builtin" && curIdx == i) {
                inner.addView(textView("使用中", 18f, color = Color.rgb(140, 240, 200)))
            }
            row.addView(inner, FrameLayout.LayoutParams(-1, -1))
            row.setOnFocusChangeListener { v, hasFocus ->
                (v as GlassCardView).setGlassFocused(hasFocus)
                animateScale(v, if (hasFocus) 1.03f else 1.0f)
                if (hasFocus && GlassStyle.fxEnabled) v.playSoundEffect(SoundEffectConstants.CLICK)
            }
            row.setOnClickListener { v ->
                pressThen(v) {
                    prefs.edit().putInt("builtinIdx", i).putString("wpMode", "builtin").apply()
                    applyWallpaperMode()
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

    private fun buildUploadPage(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(120), dp(56), dp(120), dp(40))
            setBackgroundColor(Color.argb(120, 6, 12, 24))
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

    private fun showUpload() {
        page = Page.UPLOAD
        homePage.visibility = View.GONE
        subPage.visibility = View.GONE
        settingsPage.visibility = View.GONE
        uploadPage.visibility = View.VISIBLE
        uploadBar.progress = 0
        uploadBar.visibility = View.INVISIBLE
        uploadStatus.text = "等待手机上传…（离开这个页面上传服务会自动关闭）"
        startUploadServer()
        uploadPage.post { findFirstFocusable(uploadPage)?.requestFocus() }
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
                    setMineWallpaper(if (isVideo) WP_VIDEO else WP_IMAGE, file.absolutePath)
                    uploadStatus.text = "上传成功！已切到「我的动态壁纸」（$original）。按返回回桌面看看效果。"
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
            addNote("选视频或图片文件就会设为「我的动态壁纸」。推荐 1080p MP4；如果列表是空的，可能是电视没给读取权限，去系统设置里给「液态桌面」开存储权限。")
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
                    setMineWallpaper(if (isVideo) WP_VIDEO else WP_IMAGE, f.absolutePath)
                    toast("已设为壁纸：${f.name}")
                    showHome()
                }
            }
        }
        focusFirstInSub()
    }

    // ---------- 屏保 ----------

    private fun buildSaverPage(): FrameLayout {
        val page = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val cards = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun flipCard(): TextView {
            return textView("00", 150f, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(44), dp(26), dp(44), dp(26))
                background = GradientDrawable().apply {
                    cornerRadius = dpF(28f)
                    setColor(Color.rgb(24, 28, 36))
                    setStroke(dp(1), Color.argb(70, 255, 255, 255))
                }
            }
        }
        saverHour = flipCard()
        saverMinute = flipCard()
        cards.addView(saverHour, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(12), 0, dp(12), 0) })
        cards.addView(saverMinute, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(12), 0, dp(12), 0) })
        center.addView(cards)
        saverDate = textView("", 24f, color = Color.rgb(180, 200, 220)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(30), 0, 0)
        }
        center.addView(saverDate)
        page.addView(center, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        return page
    }

    private fun maybeStartSaver() {
        if (saverOn || !resumedFlag) return
        val waitMin = prefs.getInt("saverWait", 5)
        if (waitMin <= 0) return
        if (page != Page.HOME || allAppsOpen || controlOpen) return
        if (System.currentTimeMillis() - lastInteractionAt < waitMin * 60_000L) return
        saverOn = true
        saverFlip = prefs.getString("saverType", "flip") == "flip"
        if (saverFlip) {
            lastSaverMinute = ""
            updateSaverClock()
            saverPage.visibility = View.VISIBLE
        } else {
            // 壁纸续播：只藏桌面 UI，壁纸/神奇背景继续
            homePage.visibility = View.GONE
        }
    }

    private fun exitSaver() {
        saverOn = false
        saverPage.visibility = View.GONE
        homePage.visibility = View.VISIBLE
        lastInteractionAt = System.currentTimeMillis()
        // 壁纸在屏保期间未暂停，退出后自然续播；神奇模式同理
        focusDock(lastDockIndex)
    }

    private fun updateSaverClock() {
        val now = Calendar.getInstance()
        val hh = SimpleDateFormat("HH", Locale.CHINA).format(now.time)
        val mm = SimpleDateFormat("mm", Locale.CHINA).format(now.time)
        if (saverHour.text.toString() != hh) flipAnimate(saverHour, hh)
        if (mm != lastSaverMinute) {
            lastSaverMinute = mm
            flipAnimate(saverMinute, mm)
        }
        val week = arrayOf("星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六")
        saverDate.text = SimpleDateFormat("M月d日", Locale.CHINA).format(now.time) +
            "  " + week[now.get(Calendar.DAY_OF_WEEK) - 1]
    }

    /** 翻页动画简化版：卡片纵向压扁再展开，中途换数字。 */
    private fun flipAnimate(card: TextView, value: String) {
        if (!GlassStyle.fxEnabled) {
            card.text = value
            return
        }
        card.animate().scaleY(0.08f).setDuration(160)
            .withEndAction {
                card.text = value
                card.animate().scaleY(1f).setDuration(220)
                    .setInterpolator(OvershootInterpolator(1.4f)).start()
            }.start()
    }
}
