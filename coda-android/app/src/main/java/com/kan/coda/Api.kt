package com.kan.coda

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Song(val id: String, val name: String, val artist: String, val album: String,
                val cover: String, val source: String) {
    fun toJson() = JSONObject().put("id", id).put("name", name).put("artist", artist)
        .put("album", album).put("cover", cover).put("source", source)
    companion object {
        fun fromJson(o: JSONObject) = Song(o.optString("id"), o.optString("name"),
            o.optString("artist"), o.optString("album"), o.optString("cover"), o.optString("source"))
    }
}

/**
 * 音乐接口：酷我为主（搜索/榜单/播放/歌词，无加密，成熟公开写法），
 * 网易云为辅（搜索/外链播放/歌词）。Coda 原版平台由插件提供，
 * 安卓版内置这两个源，界面与功能仿 Coda。
 */
object Api {
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
    @Volatile private var kwToken = ""

    private fun http(url: String, referer: String, post: String? = null,
                     extra: Map<String, String> = emptyMap()): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 12000; c.readTimeout = 12000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Referer", referer)
        extra.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (post != null) {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(post.toByteArray()) }
        }
        val text = c.inputStream.bufferedReader().readText()
        c.disconnect()
        return text
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // 酷我需要 kw_token cookie + csrf 头（公开成熟写法）
    private fun kuwoToken(): String {
        if (kwToken.isNotEmpty()) return kwToken
        val c = URL("https://www.kuwo.cn/").openConnection() as HttpURLConnection
        c.connectTimeout = 12000; c.readTimeout = 12000
        c.setRequestProperty("User-Agent", UA)
        c.instanceFollowRedirects = false
        c.connect()
        val cookies = c.headerFields["Set-Cookie"] ?: emptyList()
        for (ck in cookies) {
            val m = Regex("kw_token=([^;]+)").find(ck)
            if (m != null) { kwToken = m.groupValues[1]; break }
        }
        c.disconnect()
        return kwToken
    }

    private fun kuwo(url: String): JSONObject {
        val tok = kuwoToken()
        val text = http(url, "https://www.kuwo.cn/", extra = mapOf(
            "Cookie" to "kw_token=$tok", "csrf" to tok))
        val o = JSONObject(text)
        if (o.optBoolean("success", true) == false && text.contains("illegal")) {
            kwToken = ""
            val t2 = kuwoToken()
            return JSONObject(http(url, "https://www.kuwo.cn/", extra = mapOf(
                "Cookie" to "kw_token=$t2", "csrf" to t2)))
        }
        return o
    }

    private fun parseKuwoList(arr: JSONArray): List<Song> {
        val out = mutableListOf<Song>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rid = o.optString("rid").ifEmpty { o.optString("musicrid").removePrefix("MUSIC_") }
            if (rid.isEmpty()) continue
            out.add(Song(rid, o.optString("name"), o.optString("artist"),
                o.optString("album"), o.optString("pic").ifEmpty { o.optString("albumpic") }, "kuwo"))
        }
        return out
    }

    fun search(keyword: String): List<Song> {
        try {
            val o = kuwo("https://www.kuwo.cn/api/www/search/searchMusicBykeyWord?key=${enc(keyword)}&pn=1&rn=30&httpsStatus=1")
            val list = parseKuwoList(o.optJSONObject("data")?.optJSONArray("list") ?: JSONArray())
            if (list.isNotEmpty()) return list
        } catch (e: Exception) { }
        return searchNetease(keyword)
    }

    private fun searchNetease(keyword: String): List<Song> {
        val text = http("https://music.163.com/api/cloudsearch/pc", "https://music.163.com",
            post = "s=${enc(keyword)}&type=1&offset=0&limit=30")
        val songs = JSONObject(text).optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        val out = mutableListOf<Song>()
        for (i in 0 until songs.length()) {
            val o = songs.optJSONObject(i) ?: continue
            val ars = o.optJSONArray("ar")
            val artist = if (ars != null && ars.length() > 0)
                (0 until ars.length()).joinToString("/") { ars.optJSONObject(it)?.optString("name") ?: "" } else ""
            val al = o.optJSONObject("al")
            out.add(Song(o.optLong("id").toString(), o.optString("name"), artist,
                al?.optString("name") ?: "", al?.optString("picUrl") ?: "", "netease"))
        }
        return out
    }

    /** 榜单：93 飙升榜 / 16 热歌榜 / 17 新歌榜 / 158 抖音热歌榜 */
    fun chart(bangId: Int): List<Song> {
        val o = kuwo("https://www.kuwo.cn/api/www/bang/bang/musicList?bangId=$bangId&pn=1&rn=50&httpsStatus=1")
        return parseKuwoList(o.optJSONObject("data")?.optJSONArray("musicList") ?: JSONArray())
    }

    fun playUrl(song: Song): String {
        if (song.source == "netease")
            return "https://music.163.com/song/media/outer/url?id=${song.id}.mp3"
        for (br in listOf("320kmp3", "128kmp3")) {
            try {
                val o = kuwo("https://www.kuwo.cn/api/v1/www/music/playUrl?mid=${song.id}&type=convert_url&httpsStatus=1")
                val url = o.optJSONObject("data")?.optString("url") ?: ""
                if (url.startsWith("http")) return url
            } catch (e: Exception) { }
            try {
                val text = http("https://www.kuwo.cn/url?format=mp3&rid=${song.id}&response=url&type=convert_url3&br=$br&from=web&httpsStatus=1",
                    "https://www.kuwo.cn/play_detail/${song.id}")
                val url = JSONObject(text).optString("url")
                if (url.startsWith("http")) return url
            } catch (e: Exception) { }
        }
        throw Exception("拿不到播放链接，可能为付费歌曲")
    }

    /** 返回 (时间毫秒, 歌词行) 列表 */
    fun lyrics(song: Song): List<Pair<Long, String>> {
        try {
            if (song.source == "netease") {
                val text = http("https://music.163.com/api/song/lyric?id=${song.id}&lv=1&kv=1&tv=-1",
                    "https://music.163.com")
                val lrc = JSONObject(text).optJSONObject("lrc")?.optString("lyric") ?: ""
                val parsed = parseLrc(lrc)
                if (parsed.isNotEmpty()) return parsed
            } else {
                val text = http("https://www.kuwo.cn/newh5/singles/songinfoandlrc?musicId=${song.id}&httpsStatus=1",
                    "https://www.kuwo.cn/")
                val arr = JSONObject(text).optJSONObject("data")?.optJSONArray("lrclist") ?: JSONArray()
                val out = mutableListOf<Pair<Long, String>>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val t = (o.optString("time").toDoubleOrNull() ?: continue) * 1000
                    out.add(t.toLong() to o.optString("lineLyric"))
                }
                if (out.isNotEmpty()) return out.sortedBy { it.first }
            }
        } catch (e: Exception) { }
        return emptyList()
    }

    private fun parseLrc(lrc: String): List<Pair<Long, String>> {
        val out = mutableListOf<Pair<Long, String>>()
        val re = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?]""")
        for (line in lrc.lines()) {
            val m = re.find(line) ?: continue
            val text = line.replace(re, "").trim()
            if (text.isEmpty()) continue
            val ms = m.groupValues[1].toLong() * 60000 + m.groupValues[2].toLong() * 1000 +
                (m.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0)
            out.add(ms to text)
        }
        return out.sortedBy { it.first }
    }
}
