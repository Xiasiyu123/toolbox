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

    fun history(c: Context) = load(c, "history")
    fun addHistory(c: Context, s: Song) {
        val list = history(c)
        list.removeAll { it.id == s.id && it.source == s.source }
        list.add(0, s)
        save(c, "history", list.take(100))
    }
}
