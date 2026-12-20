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

    /**
     * 进度：history 为每部剧最后观看汇总，epProgress 为每集独立进度
     * （animeId -> "play|epIndex" -> {posMs,durMs,updated}），重进任意一集都能续播。
     * commit=true 用于退出/切集时同步落盘，防进程被杀丢进度。
     */
    fun saveProgress(c: Context, id: String, name: String, pic: String, play: String,
                     epIndex: Int, epLabel: String, posMs: Long, durMs: Long = 0,
                     commit: Boolean = false) {
        val all = JSONObject(prefs(c).getString("history", "{}"))
        all.put(id, JSONObject().put("name", name).put("pic", pic).put("play", play)
            .put("epIndex", epIndex).put("epLabel", epLabel).put("posMs", posMs)
            .put("durMs", durMs).put("updated", System.currentTimeMillis()))
        val eps = JSONObject(prefs(c).getString("epProgress", "{}"))
        val mine = eps.optJSONObject(id) ?: JSONObject()
        mine.put("$play|$epIndex", JSONObject().put("posMs", posMs).put("durMs", durMs)
            .put("epLabel", epLabel).put("updated", System.currentTimeMillis()))
        eps.put(id, mine)
        val e = prefs(c).edit().putString("history", all.toString())
            .putString("epProgress", eps.toString())
        if (commit) e.commit() else e.apply()
    }
    fun progress(c: Context, id: String): JSONObject? =
        JSONObject(prefs(c).getString("history", "{}")).optJSONObject(id)

    /** 某集已存进度（毫秒），无则 0；接近片尾（剩 <30 秒或 >95%）视为看完返回 0 从头播。 */
    fun epResumeMs(c: Context, id: String, play: String, epIndex: Int): Long {
        val o = JSONObject(prefs(c).getString("epProgress", "{}"))
            .optJSONObject(id)?.optJSONObject("$play|$epIndex") ?: return 0
        val pos = o.optLong("posMs"); val dur = o.optLong("durMs")
        if (pos < 5000) return 0
        if (dur > 0 && (dur - pos < 30000 || pos > dur * 95 / 100)) return 0
        return pos
    }
    /** 某集进度对象（详情页标记用），无则 null。 */
    fun epProgress(c: Context, id: String, play: String, epIndex: Int): JSONObject? =
        JSONObject(prefs(c).getString("epProgress", "{}"))
            .optJSONObject(id)?.optJSONObject("$play|$epIndex")

    fun fmtMs(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
               else "%d:%02d".format(s / 60, s % 60)
    }

    fun historyItems(c: Context): List<Item> {
        val all = JSONObject(prefs(c).getString("history", "{}"))
        val rows = mutableListOf<Pair<Long, Item>>()
        all.keys().forEach { id ->
            val o = all.optJSONObject(id) ?: return@forEach
            val pos = o.optLong("posMs"); val dur = o.optLong("durMs")
            val at = if (pos > 0) " · ${fmtMs(pos)}" + if (dur > 0) "/${fmtMs(dur)}" else "" else ""
            rows.add(o.optLong("updated") to Item(id, o.optString("name"), o.optString("pic"),
                "看到 ${o.optString("epLabel")}$at", ""))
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
