package com.kan.zhuigeman

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** App 内更新：多通道镜像查 update-notes.json，有新版弹窗带说明，下载 APK 调起安装 */
object Updater {
    private val NOTES_URLS = listOf(
        "https://gh-proxy.com/https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json",
        "https://cdn.jsdelivr.net/gh/Xiasiyu123/toolbox@main/update-notes.json",
        "https://cdn.statically.io/gh/Xiasiyu123/toolbox/main/update-notes.json",
        "https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json"
    )
    private val APK_URLS = listOf(
        "https://gh-proxy.com/https://github.com/Xiasiyu123/toolbox/releases/download/latest/zhuigeman-tv.apk",
        "https://ghfast.top/https://github.com/Xiasiyu123/toolbox/releases/download/latest/zhuigeman-tv.apk",
        "https://github.com/Xiasiyu123/toolbox/releases/download/latest/zhuigeman-tv.apk"
    )
    private val pool = Executors.newSingleThreadExecutor()

    fun checkOnLaunch(act: Activity) {
        // 每天首次打开查一次，没更新不弹
        val prefs0 = act.getSharedPreferences("updater", Activity.MODE_PRIVATE)
        val today0 = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
            .format(java.util.Date())
        if (prefs0.getString("lastCheckDay", "") == today0) return
        prefs0.edit().putString("lastCheckDay", today0).apply()
        pool.execute {
            try {
                val json = fetchNotes() ?: return@execute
                val tv = json.optJSONObject("zhuigeman-tv") ?: return@execute
                val remoteCode = tv.optInt("versionCode", 0)
                val localCode = localVersionCode(act)
                if (remoteCode <= localCode) return@execute
                // 不再提醒此版本（下个新版 versionCode 不同会再弹）
                val prefs = act.getSharedPreferences("updater", Activity.MODE_PRIVATE)
                if (prefs.getInt("dismissedCode", 0) == remoteCode) return@execute
                val notes = tv.optString("notes", "")
                val apkUrl = tv.optJSONObject("downloads")?.optString("apk", "") ?: ""
                act.runOnUiThread {
                    if (act.isFinishing) return@runOnUiThread
                    AlertDialog.Builder(act)
                        .setTitle("有新版本")
                        .setMessage(if (notes.isNotEmpty()) "更新内容：$notes" else notes)
                        .setPositiveButton("立即更新") { _, _ -> downloadAndInstall(act, apkUrl) }
                        .setNegativeButton("以后再说", null)
                        .setNeutralButton("不再提醒") { _, _ ->
                            prefs.edit().putInt("dismissedCode", remoteCode).apply()
                        }
                        .show()
                }
            } catch (_: Exception) { /* 查不到更新不打扰使用 */ }
        }
    }

    private fun localVersionCode(act: Activity): Int = try {
        val pi = act.packageManager.getPackageInfo(act.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt()
        else @Suppress("DEPRECATION") pi.versionCode
    } catch (_: Exception) { 0 }

    private fun fetchNotes(): JSONObject? {
        for (u in NOTES_URLS) {
            try {
                val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 8000
                    setRequestProperty("User-Agent", "zhuigeman-tv")
                }
                if (conn.responseCode == 200) {
                    val text = conn.inputStream.bufferedReader().readText()
                    val json = JSONObject(text)
                    // CDN 可能给旧缓存：没有 versionCode 的当旧版跳过，继续试下一通道
                    if (json.optJSONObject("zhuigeman-tv")?.has("versionCode") == true) return json
                }
            } catch (_: Exception) { }
        }
        return null
    }

    private fun downloadAndInstall(act: Activity, preferredUrl: String) {
        if (Build.VERSION.SDK_INT >= 26 &&
            !act.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(act, "请先允许本应用安装未知应用，然后重新点更新",
                Toast.LENGTH_LONG).show()
            try {
                act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + act.packageName)))
            } catch (_: Exception) { }
            return
        }
        val urls = (listOf(preferredUrl) + APK_URLS).filter { it.isNotBlank() }.distinct()
        @Suppress("DEPRECATION")
        val progress = ProgressDialog(act).apply {
            setTitle("下载更新"); setMessage("连接中…")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL); max = 100
            setCancelable(false); show()
        }
        pool.execute {
            var lastErr = ""
            for (u in urls) {
                try {
                    val file = File(act.cacheDir, "zhuigeman-tv-update.apk")
                    val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10000; readTimeout = 30000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "zhuigeman-tv")
                    }
                    if (conn.responseCode != 200) { lastErr = "HTTP ${conn.responseCode}"; continue }
                    val total = conn.contentLengthLong
                    val t0 = System.currentTimeMillis()
                    var lastUi = 0L
                    conn.inputStream.use { input ->
                        file.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024); var done = 0L; var n: Int
                            while (input.read(buf).also { n = it } > 0) {
                                out.write(buf, 0, n); done += n
                                val now = System.currentTimeMillis()
                                if (now - lastUi > 200) {
                                    lastUi = now
                                    val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                    val mb = done / 1048576.0
                                    val totalMb = total / 1048576.0
                                    val speed = done / 1024.0 / maxOf(1L, now - t0) * 1000
                                    act.runOnUiThread {
                                        progress.progress = pct
                                        progress.setMessage(
                                            if (total > 0) "$pct% · %.1f/%.1f MB · %.0f KB/s".format(mb, totalMb, speed)
                                            else "%.1f MB · %.0f KB/s".format(mb, speed))
                                    }
                                }
                            }
                        }
                    }
                    if (file.length() < 1024 * 1024) { lastErr = "文件不完整"; continue }
                    act.runOnUiThread {
                        progress.dismiss()
                        val uri = FileProvider.getUriForFile(
                            act, act.packageName + ".fileprovider", file)
                        act.startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }
                    return@execute
                } catch (e: Exception) { lastErr = e.message ?: "网络错误" }
            }
            act.runOnUiThread {
                progress.dismiss()
                Toast.makeText(act, "下载失败：$lastErr，可到工具箱主页手动下载",
                    Toast.LENGTH_LONG).show()
            }
        }
    }
}
