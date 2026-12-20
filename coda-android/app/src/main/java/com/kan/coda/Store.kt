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
