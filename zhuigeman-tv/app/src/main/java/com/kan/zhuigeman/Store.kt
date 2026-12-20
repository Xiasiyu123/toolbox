package com.kan.zhuigeman

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 本地收藏 / 观看进度 / 跳过片头片尾（SharedPreferences + JSON）。 */
object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("zhuigeman", Context.MODE_PRIVATE)

    fun favorites(c: Context): List<Item> {
        val arr = JSONArray(prefs(c).getString("favorites", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Item(o.optString("id"), o.optString("name"), o.optString("pic"),
                o.optString("remark"), o.optString("year"))
        }
    }
    fun isFavorite(c: Context, id: String) = favorites(c).any { it.id == id }
    fun toggleFavorite(c: Context, item: Item): Boolean {
        val list = favorites(c).toMutableList()
        val on = if (list.any { it.id == item.id }) { list.removeAll { it.id == item.id }; false }
                 else { list.add(0, item); true }
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name)
            .put("pic", it.pic).put("remark", it.remark).put("year", it.year)) }
        prefs(c).edit().putString("favorites", arr.toString()).apply()
        return on
    }

    /** 进度：animeId -> {name,pic,play,epIndex,epLabel,posMs,updated} */
    fun saveProgress(c: Context, id: String, name: String, pic: String, play: String,
                     epIndex: Int, epLabel: String, posMs: Long) {
        val all = JSONObject(prefs(c).getString("history", "{}"))
        all.put(id, JSONObject().put("name", name).put("pic", pic).put("play", play)
            .put("epIndex", epIndex).put("epLabel", epLabel).put("posMs", posMs)
            .put("updated", System.currentTimeMillis()))
        prefs(c).edit().putString("history", all.toString()).apply()
    }
    fun progress(c: Context, id: String): JSONObject? =
        JSONObject(prefs(c).getString("history", "{}")).optJSONObject(id)

    fun historyItems(c: Context): List<Item> {
        val all = JSONObject(prefs(c).getString("history", "{}"))
        val rows = mutableListOf<Pair<Long, Item>>()
        all.keys().forEach { id ->
            val o = all.optJSONObject(id) ?: return@forEach
            rows.add(o.optLong("updated") to Item(id, o.optString("name"), o.optString("pic"),
                "看到 ${o.optString("epLabel")}", ""))
        }
        return rows.sortedByDescending { it.first }.map { it.second }
    }

    /** 跳过设置：animeId -> [片头结束秒, 片尾秒] */
    fun skip(c: Context, id: String): Pair<Int, Int> {
        val o = JSONObject(prefs(c).getString("skip", "{}")).optJSONObject(id)
        return (o?.optInt("intro") ?: 0) to (o?.optInt("outro") ?: 0)
    }
    fun saveSkip(c: Context, id: String, intro: Int, outro: Int) {
        val all = JSONObject(prefs(c).getString("skip", "{}"))
        all.put(id, JSONObject().put("intro", intro).put("outro", outro))
        prefs(c).edit().putString("skip", all.toString()).apply()
    }
}
