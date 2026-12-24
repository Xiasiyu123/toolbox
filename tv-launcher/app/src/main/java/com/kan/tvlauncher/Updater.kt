package com.kan.tvlauncher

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
        "https://gh-proxy.com/https://github.com/Xiasiyu123/toolbox/releases/download/latest/kan-tv-launcher.apk",
        "https://ghfast.top/https://github.com/Xiasiyu123/toolbox/releases/download/latest/kan-tv-launcher.apk",
        "https://github.com/Xiasiyu123/toolbox/releases/download/latest/kan-tv-launcher.apk"
    )
    private val pool = Executors.newSingleThreadExecutor()

    fun checkOnLaunch(act: Activity) = check(act, manual = false)

    /** 设置里手动检查：不看每天一次与不再提醒，没更新也给一句反馈。 */
    fun checkManual(act: Activity) {
        Toast.makeText(act, "正在检查更新…", Toast.LENGTH_SHORT).show()
        check(act, manual = true)
    }

    private fun check(act: Activity, manual: Boolean) {
        if (!manual) {
            // 每天首次打开查一次，没更新不弹
            val prefs0 = act.getSharedPreferences("updater", Activity.MODE_PRIVATE)
            val today0 = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(java.util.Date())
            if (prefs0.getString("lastCheckDay", "") == today0) return
            prefs0.edit().putString("lastCheckDay", today0).apply()
        }
        pool.execute {
            try {
                val json = fetchNotes()
                val tv = json?.optJSONObject("tv-launcher")
                if (tv == null) {
                    if (manual) act.runOnUiThread {
                        Toast.makeText(act, "检查更新失败，请确认电视联网后重试", Toast.LENGTH_LONG).show()
                    }
                    return@execute
                }
                val remoteCode = tv.optInt("versionCode", 0)
                val localCode = localVersionCode(act)
                if (remoteCode <= localCode) {
                    if (manual) act.runOnUiThread {
                        Toast.makeText(act, "已经是最新版本", Toast.LENGTH_SHORT).show()
                    }
                    return@execute
                }
                // 不再提醒此版本（下个新版 versionCode 不同会再弹；手动检查不受此限）
                val prefs = act.getSharedPreferences("updater", Activity.MODE_PRIVATE)
                if (!manual && prefs.getInt("dismissedCode", 0) == remoteCode) return@execute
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
                    setRequestProperty("User-Agent", "tv-launcher")
                }
                if (conn.responseCode == 200) {
                    val text = conn.inputStream.bufferedReader().readText()
                    val json = JSONObject(text)
                    // CDN 可能给旧缓存：没有 versionCode 的当旧版跳过，继续试下一通道
                    if (json.optJSONObject("tv-launcher")?.has("versionCode") == true) return json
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
        // 多通道并行竞速：镜像+直连同时下，先完成且校验通过者胜，进度显示最快通道
        Thread {
            val winner = java.util.concurrent.atomic.AtomicReference<File?>(null)
            val errors = java.util.Collections.synchronizedList(mutableListOf<String>())
            val conns = java.util.Collections.synchronizedList(mutableListOf<HttpURLConnection>())
            val stats = urls.map { longArrayOf(0L, -1L, System.currentTimeMillis()) }
            val threads = urls.mapIndexed { i, u ->
                Thread {
                    try {
                        val file = File(act.cacheDir, "tv-launcher-update-$i.apk")
                        val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10000; readTimeout = 30000
                            instanceFollowRedirects = true
                            setRequestProperty("User-Agent", "tv-launcher")
                        }
                        conns.add(conn)
                        if (conn.responseCode != 200) {
                            errors.add("HTTP ${conn.responseCode}"); return@Thread
                        }
                        stats[i][1] = conn.contentLengthLong
                        var lastUi = 0L
                        conn.inputStream.use { input ->
                            file.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024); var n = 0
                                while (winner.get() == null &&
                                    input.read(buf).also { n = it } > 0) {
                                    out.write(buf, 0, n); stats[i][0] = stats[i][0] + n
                                    val now = System.currentTimeMillis()
                                    if (now - lastUi > 200) {
                                        lastUi = now
                                        val best = stats.maxByOrNull { it[0] } ?: stats[i]
                                        val done = best[0]; val total = best[1]
                                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                        val speed = done / 1024.0 /
                                            maxOf(1L, now - best[2]) * 1000
                                        act.runOnUiThread {
                                            progress.progress = pct
                                            progress.setMessage(
                                                if (total > 0) "$pct% · %.1f/%.1f MB · %.0f KB/s"
                                                    .format(done / 1048576.0, total / 1048576.0, speed)
                                                else "%.1f MB · %.0f KB/s"
                                                    .format(done / 1048576.0, speed))
                                        }
                                    }
                                }
                            }
                        }
                        conn.disconnect()
                        if (winner.get() != null) { file.delete(); return@Thread }
                        val total = stats[i][1]
                        val okSize = file.length() > 200 * 1024 &&
                            (total <= 0 || file.length() == total)
                        val magic = ByteArray(2)
                        val okMagic = try {
                            file.inputStream().use { it.read(magic) == 2 &&
                                magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte() }
                        } catch (e: Exception) { false }
                        val info = if (okSize && okMagic)
                            act.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                        else null
                        if (info != null && info.packageName == act.packageName) {
                            if (winner.compareAndSet(null, file)) {
                                conns.forEach { try { it.disconnect() } catch (e: Exception) {} }
                            } else file.delete()
                        } else { errors.add("校验失败"); file.delete() }
                    } catch (e: Exception) {
                        if (winner.get() == null) errors.add(e.message ?: "网络错误")
                    }
                }.apply { start() }
            }
            threads.forEach { it.join() }
            act.runOnUiThread {
                progress.dismiss()
                val file = winner.get()
                if (file == null) {
                    Toast.makeText(act,
                        "下载失败：${errors.firstOrNull() ?: "网络错误"}，可到工具箱主页手动下载",
                        Toast.LENGTH_LONG).show()
                } else {
                    val uri = FileProvider.getUriForFile(
                        act, act.packageName + ".fileprovider", file)
                    act.startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }
            }
        }.start()
    }
}
