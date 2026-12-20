package com.kan.coda

import android.app.Activity
import android.app.AlertDialog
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
    const val CURRENT_VERSION = "2.0.0"
    private val main = Handler(Looper.getMainLooper())

    private val notesUrls = listOf(
        "https://gh-proxy.com/https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json",
        "https://cdn.jsdelivr.net/gh/Xiasiyu123/toolbox@main/update-notes.json",
        "https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json"
    )
    private val apkUrls = listOf(
        "https://gh-proxy.com/https://github.com/Xiasiyu123/toolbox/releases/download/latest/Coda-Android.apk",
        "https://github.com/Xiasiyu123/toolbox/releases/download/latest/Coda-Android.apk"
    )

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "Coda-Android/$CURRENT_VERSION")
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
                    val entry = JSONObject(fetch(url)).optJSONObject("coda-android") ?: continue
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
                    newer(version, CURRENT_VERSION) -> AlertDialog.Builder(activity)
                        .setTitle("发现新版 Coda $version")
                        .setMessage((if (date.isNotEmpty()) "$date\n\n" else "") + notes)
                        .setPositiveButton("下载更新") { _, _ -> downloadAndInstall(activity) }
                        .setNegativeButton("稍后再说", null)
                        .show()
                    else -> if (!silent)
                        Toast.makeText(activity, "已是最新版 $CURRENT_VERSION", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun downloadAndInstall(activity: Activity) {
        Toast.makeText(activity, "正在下载更新…", Toast.LENGTH_LONG).show()
        thread {
            var file: File? = null
            var err = ""
            for (url in apkUrls) {
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 60000
                    c.setRequestProperty("User-Agent", "Coda-Android/$CURRENT_VERSION")
                    val out = File(activity.cacheDir, "Coda-Android.apk")
                    c.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
                    c.disconnect()
                    if (out.length() > 100_000) { file = out; break }
                } catch (e: Exception) { err = e.message ?: "" }
            }
            main.post {
                if (activity.isFinishing) return@post
                val apk = file
                if (apk == null) {
                    Toast.makeText(activity, "下载失败：$err", Toast.LENGTH_LONG).show()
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
