package com.kan.coda

import android.content.Context
import org.json.JSONArray

object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("coda", Context.MODE_PRIVATE)

    private fun load(c: Context, key: String): MutableList<Song> {
        val arr = JSONArray(prefs(c).getString(key, "[]"))
        return MutableList(arr.length()) { Song.fromJson(arr.getJSONObject(it)) }
    }
    private fun save(c: Context, key: String, list: List<Song>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        prefs(c).edit().putString(key, arr.toString()).apply()
    }

    fun favorites(c: Context) = load(c, "favorites")
    fun isFavorite(c: Context, s: Song) = favorites(c).any { it.id == s.id && it.source == s.source }
    fun toggleFavorite(c: Context, s: Song): Boolean {
        val list = favorites(c)
        val idx = list.indexOfFirst { it.id == s.id && it.source == s.source }
        if (idx >= 0) list.removeAt(idx) else list.add(0, s)
        save(c, "favorites", list)
        return idx < 0
    }

    // 设置：音源/音质/歌词/深色
    fun source(c: Context) = prefs(c).getString("source", "kuwo") ?: "kuwo"
    fun setSource(c: Context, v: String) = prefs(c).edit().putString("source", v).apply()
    fun quality(c: Context) = prefs(c).getString("quality", "320kmp3") ?: "320kmp3"
    fun setQuality(c: Context, v: String) = prefs(c).edit().putString("quality", v).apply()
    fun lyricsOn(c: Context) = prefs(c).getBoolean("lyrics", true)
    fun setLyricsOn(c: Context, v: Boolean) = prefs(c).edit().putBoolean("lyrics", v).apply()
    fun dark(c: Context) = prefs(c).getBoolean("dark", false)
    fun setDark(c: Context, v: Boolean) = prefs(c).edit().putBoolean("dark", v).apply()

    // 通用设置（设置页各开关/选项，仿 iOS 分区）
    fun bool(c: Context, key: String, def: Boolean = false) = prefs(c).getBoolean("set.$key", def)
    fun setBool(c: Context, key: String, v: Boolean) = prefs(c).edit().putBoolean("set.$key", v).apply()
    fun str(c: Context, key: String, def: String = "") = prefs(c).getString("set.$key", def) ?: def
    fun setStr(c: Context, key: String, v: String) = prefs(c).edit().putString("set.$key", v).apply()
    fun int(c: Context, key: String, def: Int = 0) = prefs(c).getInt("set.$key", def)
    fun setInt(c: Context, key: String, v: Int) = prefs(c).edit().putInt("set.$key", v).apply()

    fun cachedSongs(c: Context, key: String) = try { load(c, "cache.$key") } catch (e: Exception) { emptyList() }
    fun cacheSongs(c: Context, key: String, list: List<Song>) = save(c, "cache.$key", list.take(60))

    fun history(c: Context) = load(c, "history")
    fun addHistory(c: Context, s: Song) {
        val list = history(c)
        list.removeAll { it.id == s.id && it.source == s.source }
        list.add(0, s)
        save(c, "history", list.take(100))
    }
}

/** 本地歌单 / 下载 / 搜索历史 / 听歌统计（真实落盘） */
object Library {
    private fun prefs(c: Context) = c.getSharedPreferences("coda", Context.MODE_PRIVATE)

    fun localPlaylists(c: Context): MutableList<Pair<String, MutableList<Song>>> {
        val arr = JSONArray(prefs(c).getString("localPlaylists", "[]"))
        val out = mutableListOf<Pair<String, MutableList<Song>>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val songs = o.optJSONArray("songs") ?: JSONArray()
            out.add(o.optString("name") to MutableList(songs.length()) { Song.fromJson(songs.getJSONObject(it)) })
        }
        return out
    }
    fun saveLocalPlaylists(c: Context, list: List<Pair<String, List<Song>>>) {
        val arr = JSONArray()
        list.forEach { (name, songs) ->
            val sa = JSONArray(); songs.forEach { sa.put(it.toJson()) }
            arr.put(org.json.JSONObject().put("name", name).put("songs", sa))
        }
        prefs(c).edit().putString("localPlaylists", arr.toString()).apply()
    }
    fun addToLocalPlaylist(c: Context, name: String, s: Song) {
        val list = localPlaylists(c).map { it.first to it.second.toMutableList() }.toMutableList()
        val target = list.firstOrNull { it.first == name }
            ?: (name to mutableListOf<Song>()).also { list.add(it) }
        if (target.second.none { it.id == s.id && it.source == s.source }) target.second.add(s)
        saveLocalPlaylists(c, list)
    }

    fun downloads(c: Context): MutableList<Song> {
        val arr = JSONArray(prefs(c).getString("downloads", "[]"))
        return MutableList(arr.length()) { Song.fromJson(arr.getJSONObject(it)) }
    }
    fun addDownload(c: Context, s: Song) {
        val list = downloads(c)
        list.removeAll { it.id == s.id && it.source == s.source }; list.add(0, s)
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        prefs(c).edit().putString("downloads", arr.toString()).apply()
    }
    fun downloadFile(c: Context, s: Song) =
        java.io.File(java.io.File(c.getExternalFilesDir(null), "downloads").apply { mkdirs() },
            (s.source + "_" + s.id).replace(Regex("[^A-Za-z0-9_-]"), "_") + ".mp3")

    fun searchHistory(c: Context): List<String> =
        (prefs(c).getString("searchHistory", "") ?: "").split("\n").filter { it.isNotEmpty() }
    fun addSearchHistory(c: Context, kw: String) {
        val list = (listOf(kw) + searchHistory(c)).distinct().take(12)
        prefs(c).edit().putString("searchHistory", list.joinToString("\n")).apply()
    }
    fun clearSearchHistory(c: Context) = prefs(c).edit().remove("searchHistory").apply()

    fun bumpPlayCount(c: Context, s: Song) {
        val key = "playCount." + s.source + ":" + s.id
        prefs(c).edit().putInt(key, prefs(c).getInt(key, 0) + 1)
            .putInt("playCountTotal", prefs(c).getInt("playCountTotal", 0) + 1).apply()
        addPlayLog(c, s)
    }
    fun totalPlays(c: Context) = prefs(c).getInt("playCountTotal", 0)

    // ---------- 时光藏馆：带日期的播放日志 + 真实聆听秒数 ----------
    // 旧历史没有日期，藏馆只统计新版起的真实记录，缺数据如实空状态，不编造。
    fun addPlayLog(c: Context, s: Song) {
        try {
            val arr = JSONArray(prefs(c).getString("playLog", "[]"))
            val out = JSONArray()
            out.put(org.json.JSONObject().put("t", System.currentTimeMillis()).put("song", s.toJson()))
            for (i in 0 until minOf(arr.length(), 499)) out.put(arr.get(i))
            prefs(c).edit().putString("playLog", out.toString()).apply()
        } catch (e: Exception) { }
    }
    /** 返回 (时间戳, 歌曲) 列表，新到旧 */
    fun playLog(c: Context): List<Pair<Long, Song>> = try {
        val arr = JSONArray(prefs(c).getString("playLog", "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val song = o.optJSONObject("song") ?: return@mapNotNull null
            o.optLong("t") to Song.fromJson(song)
        }
    } catch (e: Exception) { emptyList() }

    /** 累加真实聆听秒数（播放服务每 10 秒落盘一次） */
    fun addListenSeconds(c: Context, sec: Int) {
        val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
            .format(java.util.Date())
        prefs(c).edit()
            .putLong("listenSecTotal", prefs(c).getLong("listenSecTotal", 0) + sec)
            .putLong("listenSec.$day", prefs(c).getLong("listenSec.$day", 0) + sec)
            .apply()
    }
    fun listenMinutesTotal(c: Context) = (prefs(c).getLong("listenSecTotal", 0) / 60).toInt()
    fun listenMinutesOfDay(c: Context, day: String) =
        (prefs(c).getLong("listenSec.$day", 0) / 60).toInt()
}

object Downloader {
    /** 下载歌曲到本地（真实文件），回调主线程 */
    fun download(c: Context, s: Song, done: (Boolean, String) -> Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        kotlin.concurrent.thread {
            try {
                val url = Api.playUrl(s)
                if (url.isEmpty()) throw Exception("拿不到播放链接")
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 10000; conn.readTimeout = 30000
                conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
                conn.setRequestProperty("Referer", "https://www.kuwo.cn/")
                val file = Library.downloadFile(c, s)
                conn.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
                conn.disconnect()
                if (file.length() < 100_000) { file.delete(); throw Exception("文件太小，可能被拦截") }
                Library.addDownload(c, s)
                main.post { done(true, "已下载《${s.name}》") }
            } catch (e: Exception) {
                main.post { done(false, "下载失败：${e.message}") }
            }
        }
    }
}
