package com.kan.coda

import android.app.Activity
import android.content.Context
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * App 内更新推送：查 toolbox update-notes.json（多通道镜像防国内连不上），
 * 有新版弹窗带更新说明，点下载 APK 并调起安装。
 */
object Updater {
    /** 版本号唯一来源：包内 PackageInfo，禁止硬编码（曾因硬编码 2.2.0 与包内 2.2.1 不一致） */
    fun currentVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
    } catch (e: Exception) { "0" }
    private val main = Handler(Looper.getMainLooper())

    private val notesUrls = listOf(
        "https://gh-proxy.com/https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json",
        "https://cdn.jsdelivr.net/gh/Xiasiyu123/toolbox@main/update-notes.json",
        "https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json"
    )
    private val apkUrls = listOf(
        "https://gh-proxy.com/https://github.com/Xiasiyu123/toolbox/releases/download/latest/Coda-Android.apk",
        "https://ghfast.top/https://github.com/Xiasiyu123/toolbox/releases/download/latest/Coda-Android.apk",
        "https://github.com/Xiasiyu123/toolbox/releases/download/latest/Coda-Android.apk"
    )

    private fun fetch(activity: Activity, url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "Coda-Android/${currentVersion(activity)}")
        val text = c.inputStream.bufferedReader().readText()
        c.disconnect()
        return text
    }

    private fun newer(remote: String, local: String): Boolean {
        val r = remote.split(".").map { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
        val l = local.split(".").map { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** silent=true 启动自动检查（每天最多一次），无新版不打扰 */
    fun check(activity: Activity, silent: Boolean) {
        if (silent) {
            val last = Store.str(activity, "updateCheckDay")
            val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
            if (last == today) return
            Store.setStr(activity, "updateCheckDay", today)
        } else {
            Toast.makeText(activity, "正在检查更新…", Toast.LENGTH_SHORT).show()
        }
        thread {
            var version = ""; var notes = ""; var date = ""
            for (url in notesUrls) {
                try {
                    val entry = JSONObject(fetch(activity, url)).optJSONObject("coda-android") ?: continue
                    version = entry.optString("version")
                    notes = entry.optString("notes")
                    date = entry.optString("date")
                    if (version.isNotEmpty()) break
                } catch (e: Exception) { }
            }
            main.post {
                if (activity.isFinishing) return@post
                when {
                    version.isEmpty() -> if (!silent)
                        Toast.makeText(activity, "检查更新失败，请确认网络后重试", Toast.LENGTH_LONG).show()
                    newer(version, currentVersion(activity)) &&
                        !(silent && Store.str(activity, "updateDismissedVersion") == version) ->
                        AlertDialog.Builder(activity)
                        .setTitle("发现新版 Coda $version")
                        .setMessage((if (date.isNotEmpty()) "$date\n\n" else "") +
                            if (notes.isNotEmpty()) "更新内容：$notes" else notes)
                        .setPositiveButton("立即更新") { _, _ -> downloadAndInstall(activity) }
                        .setNegativeButton("以后再说", null)
                        .setNeutralButton("不再提醒") { _, _ ->
                            Store.setStr(activity, "updateDismissedVersion", version)
                        }
                        .show()
                    else -> if (!silent)
                        Toast.makeText(activity, "已是最新版 ${currentVersion(activity)}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** 多通道并行竞速下载：镜像+直连同时下，先完成且校验通过者胜，其余取消；进度显示最快通道 */
    private fun downloadAndInstall(activity: Activity) {
        @Suppress("DEPRECATION")
        val progress = ProgressDialog(activity).apply {
            setTitle("下载更新（多通道竞速）"); setMessage("连接中…")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100; setCancelable(false); show()
        }
        thread {
            val winner = java.util.concurrent.atomic.AtomicReference<File?>(null)
            val errors = java.util.Collections.synchronizedList(mutableListOf<String>())
            val conns = java.util.Collections.synchronizedList(mutableListOf<HttpURLConnection>())
            // 各通道进度：done/total/起始时间
            val stats = apkUrls.map { longArrayOf(0L, -1L, System.currentTimeMillis()) }
            val threads = apkUrls.mapIndexed { i, url ->
                thread {
                    try {
                        val c = URL(url).openConnection() as HttpURLConnection
                        conns.add(c)
                        c.connectTimeout = 10000; c.readTimeout = 30000
                        c.instanceFollowRedirects = true
                        c.setRequestProperty("User-Agent", "Coda-Android/${currentVersion(activity)}")
                        if (c.responseCode != 200) { errors.add("HTTP ${c.responseCode}"); return@thread }
                        stats[i][1] = c.contentLengthLong
                        val out = File(activity.cacheDir, "Coda-Android-$i.apk")
                        var lastUi = 0L
                        c.inputStream.use { input ->
                            out.outputStream().use { o ->
                                val buf = ByteArray(64 * 1024); var n = 0
                                while (winner.get() == null &&
                                    input.read(buf).also { n = it } > 0) {
                                    o.write(buf, 0, n); stats[i][0] = stats[i][0] + n
                                    val now = System.currentTimeMillis()
                                    if (now - lastUi > 200) {
                                        lastUi = now
                                        // 最快通道：已下载量最大者，速度按其平均速率
                                        val best = stats.maxByOrNull { it[0] } ?: stats[i]
                                        val done = best[0]; val total = best[1]
                                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                        val speed = done / 1024.0 /
                                            maxOf(1L, now - best[2]) * 1000
                                        main.post {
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
                        c.disconnect()
                        if (winner.get() != null) { out.delete(); return@thread }
                        // 校验完整性：大小、与 Content-Length 一致、ZIP 头、包名可解析
                        val total = stats[i][1]
                        val okSize = out.length() > 100_000 &&
                            (total <= 0 || out.length() == total)
                        val magic = ByteArray(2)
                        val okMagic = try {
                            out.inputStream().use { it.read(magic) == 2 &&
                                magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte() }
                        } catch (e: Exception) { false }
                        val info = if (okSize && okMagic)
                            activity.packageManager.getPackageArchiveInfo(out.absolutePath, 0)
                        else null
                        if (info != null && info.packageName == activity.packageName) {
                            if (winner.compareAndSet(null, out)) {
                                conns.forEach { try { it.disconnect() } catch (e: Exception) {} }
                            } else out.delete()
                        } else { errors.add("校验失败"); out.delete() }
                    } catch (e: Exception) {
                        if (winner.get() == null) errors.add(e.message ?: "网络错误")
                    }
                }
            }
            threads.forEach { it.join() }
            main.post {
                progress.dismiss()
                if (activity.isFinishing) return@post
                val apk = winner.get()
                if (apk == null) {
                    Toast.makeText(activity,
                        "下载失败：${errors.firstOrNull() ?: "网络错误"}", Toast.LENGTH_LONG).show()
                    return@post
                }
                try {
                    val uri: Uri = FileProvider.getUriForFile(
                        activity, activity.packageName + ".fileprovider", apk)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(activity, "调起安装失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
