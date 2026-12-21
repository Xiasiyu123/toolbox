package com.kan.coda

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Song(val id: String, val name: String, val artist: String, val album: String,
                val cover: String, val source: String, val extra: String = "") {
    fun toJson() = JSONObject().put("id", id).put("name", name).put("artist", artist)
        .put("album", album).put("cover", cover).put("source", source).put("extra", extra)
    companion object {
        fun fromJson(o: JSONObject) = Song(o.optString("id"), o.optString("name"),
            o.optString("artist"), o.optString("album"), o.optString("cover"), o.optString("source"), o.optString("extra"))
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
    @Volatile var preferred = "kuwo"   // 设置页音源
    @Volatile var quality = "320kmp3"  // 设置页音质

    private fun http(url: String, referer: String, post: String? = null,
                     extra: Map<String, String> = emptyMap()): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 9000; c.readTimeout = 9000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Referer", referer)
        c.setRequestProperty("Accept", "application/json,text/plain,*/*")
        if (post != null) {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        extra.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (post != null) c.outputStream.use { it.write(post.toByteArray()) }
        val code = c.responseCode
        val stream = if (code in 200..399) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.readText() ?: ""
        c.disconnect()
        if (code !in 200..399) throw Exception("接口 HTTP $code")
        return text
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun coverUrl(u: String): String {
        var s = u.trim()
        if (s.startsWith("//")) s = "https:" + s
        if (s.startsWith("http://")) s = "https://" + s.removePrefix("http://")
        return s
    }

    /** 校验播放链接真能播：Range 请求首字节，拦 403/404/HTML 错误页 */
    fun probeUrl(url: String): Boolean {
        if (!url.startsWith("http")) return false
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Referer", when {
                url.contains("kuwo") || url.contains("sycdn") -> "https://www.kuwo.cn/"
                url.contains("126.net") || url.contains("163.com") -> "https://music.163.com"
                url.contains("qq.com") || url.contains("gtimg") -> "https://y.qq.com/"
                else -> "https://www.kuwo.cn/" })
            c.setRequestProperty("Range", "bytes=0-1023")
            val code = c.responseCode
            val type = (c.contentType ?: "").lowercase()
            c.disconnect()
            (code == 200 || code == 206) && !type.contains("text/html") && !type.contains("application/json")
        } catch (e: Exception) { false }
    }

    // 酷我需要 kw_token cookie + csrf 头。首页已不下发 kw_token，
    // 改从搜索页/榜单页响应 Cookie 取（成熟写法），并保留全部 Cookie。
    @Volatile private var kwCookies = ""
    private fun kuwoToken(): String {
        if (kwToken.isNotEmpty()) return kwToken
        for (page in listOf("https://www.kuwo.cn/search/list?key=music",
                            "https://www.kuwo.cn/rankList", "https://www.kuwo.cn/")) {
            try {
                val c = URL(page).openConnection() as HttpURLConnection
                c.connectTimeout = 12000; c.readTimeout = 12000
                c.setRequestProperty("User-Agent", UA)
                c.instanceFollowRedirects = false
                c.connect()
                val cookies = c.headerFields["Set-Cookie"] ?: emptyList()
                kwCookies = cookies.joinToString("; ") { it.substringBefore(";") }
                for (ck in cookies) {
                    val m = Regex("kw_token=([^;]+)").find(ck)
                    if (m != null) { kwToken = m.groupValues[1]; break }
                }
                c.disconnect()
                if (kwToken.isNotEmpty()) break
            } catch (e: Exception) { }
        }
        return kwToken
    }

    private fun kuwo(url: String): JSONObject {
        val tok = kuwoToken()
        val text = http(url, "https://www.kuwo.cn/", extra = mapOf(
            "Cookie" to (kwCookies.ifEmpty { "kw_token=$tok" }), "csrf" to tok))
        val o = JSONObject(text)
        if (o.optBoolean("success", true) == false && text.contains("illegal")) {
            kwToken = ""
            val t2 = kuwoToken()
            return JSONObject(http(url, "https://www.kuwo.cn/", extra = mapOf(
                "Cookie" to (kwCookies.ifEmpty { "kw_token=$t2" }), "csrf" to t2)))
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
                o.optString("album"), coverUrl(o.optString("pic").ifEmpty {
                    o.optString("albumpic").ifEmpty { o.optString("pic120") } }), "kuwo"))
        }
        return out
    }

    var appContext: android.content.Context? = null

    /** 自定义源优先（设置页）：plugin=插件/自定义源优先，platform=原平台优先 */
    @Volatile var customFirst = false

    fun cookieOf(provider: String): String =
        appContext?.let { try { Accounts.cookie(it, provider) } catch (e: Exception) { "" } } ?: ""

    private fun cookieValue(cookie: String, name: String): String =
        Regex("(?:^|;\\s*)" + Regex.escape(name) + "=([^;]*)").find(cookie)?.groupValues?.get(1) ?: ""

    fun search(keyword: String): List<Song> {
        val pluginSongs = appContext?.let { try { Plugins.search(it, keyword) } catch (e: Exception) { emptyList() } } ?: emptyList()
        val customSongs = appContext?.let { try { CustomSources.search(it, keyword) } catch (e: Exception) { emptyList() } } ?: emptyList()
        // 已登录平台按登录态参与搜索；首选源排最前，其余平台结果合并
        val loggedIn = listOf("netease", "qq", "qishui", "spotify")
            .filter { cookieOf(it).isNotEmpty() }
        val base = mutableListOf<String>()
        base.add(if (preferred == "netease") "netease" else "kuwo")
        val aggregate = appContext?.let { Store.bool(it, "aggregate", true) } ?: true
        if (aggregate) {
            loggedIn.forEach { if (it !in base) base.add(it) }
            listOf("kuwo", "netease").forEach { if (it !in base) base.add(it) }
        }
        // 多源并行搜索，页面加载更快
        val pool = java.util.concurrent.Executors.newFixedThreadPool(base.size.coerceAtLeast(1))
        val futures = base.map { src -> pool.submit<List<Song>> {
            try { when (src) {
                "kuwo" -> searchKuwo(keyword)
                "netease" -> searchNetease(keyword)
                "qq" -> searchQQ(keyword)
                "qishui" -> searchQishui(keyword)
                "spotify" -> searchSpotify(keyword)
                else -> emptyList()
            } } catch (e: Exception) { emptyList() }
        } }
        val merged = mutableListOf<Song>()
        val seen = mutableSetOf<String>()
        futures.forEach { f ->
            try { f.get(12, java.util.concurrent.TimeUnit.SECONDS)
                .forEach { s -> if (seen.add(s.source + ":" + s.id)) merged.add(s) } }
            catch (e: Exception) { }
        }
        pool.shutdownNow()
        return if (customFirst) customSongs + pluginSongs + merged else merged + customSongs + pluginSongs
    }

    /**
     * 搜索自由切源：只搜指定源（灵感来自松果 SONG 的搜索切源，自己实现）。
     * source: kuwo/netease/qq/qishui/spotify/plugin（插件+自定义源）。
     * 未登录的源会抛错，由界面如实提示，不偷偷混入其他源结果。
     */
    fun searchSource(keyword: String, source: String): List<Song> = when (source) {
        "kuwo" -> searchKuwo(keyword)
        "netease" -> searchNetease(keyword)
        "qq" -> searchQQ(keyword)
        "qishui" -> searchQishui(keyword)
        "spotify" -> searchSpotify(keyword)
        "plugin" -> {
            val ctx = appContext ?: throw Exception("插件源未就绪")
            val custom = try { CustomSources.search(ctx, keyword) } catch (e: Exception) { emptyList() }
            val plugin = try { Plugins.search(ctx, keyword) } catch (e: Exception) { emptyList() }
            if (custom.isEmpty() && plugin.isEmpty())
                throw Exception("没有可用的插件/自定义源，或该源没搜到")
            custom + plugin
        }
        else -> search(keyword)
    }

    // ---------- QQ 音乐（登录 Cookie 走 vkey 取播放链接，成熟开源写法） ----------
    private fun qqMusicu(body: JSONObject): JSONObject {
        val cookie = cookieOf("qq")
        val text = http("https://u.y.qq.com/cgi-bin/musicu.fcg", "https://y.qq.com/",
            post = body.toString(), extra = mapOf(
                "Cookie" to cookie, "Content-Type" to "application/json"))
        return JSONObject(text)
    }

    private fun searchQQ(keyword: String): List<Song> {
        val body = JSONObject()
            .put("comm", JSONObject().put("ct", 24).put("cv", 0))
            .put("req_0", JSONObject()
                .put("module", "music.search.SearchCgiService")
                .put("method", "DoSearchForQQMusicDesktop")
                .put("param", JSONObject().put("query", keyword).put("page_num", 1)
                    .put("num_per_page", 30).put("search_type", 0)))
        val list = qqMusicu(body).optJSONObject("req_0")?.optJSONObject("data")
            ?.optJSONObject("body")?.optJSONObject("song")?.optJSONArray("list") ?: JSONArray()
        val out = mutableListOf<Song>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val mid = o.optString("mid").ifEmpty { o.optString("songmid") }
            if (mid.isEmpty()) continue
            val singers = o.optJSONArray("singer")
            val artist = if (singers != null && singers.length() > 0)
                (0 until singers.length()).joinToString("/") { singers.optJSONObject(it)?.optString("name") ?: "" } else ""
            val album = o.optJSONObject("album")
            val albumMid = album?.optString("mid") ?: ""
            val cover = if (albumMid.isNotEmpty())
                "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg" else ""
            // extra 存 media_mid，取 vkey 时拼文件名用
            val mediaMid = o.optJSONObject("file")?.optString("media_mid") ?: mid
            out.add(Song(mid, o.optString("name").ifEmpty { o.optString("title") }, artist,
                album?.optString("name") ?: "", cover, "qq", mediaMid))
        }
        return out
    }

    private fun playQQ(song: Song): String {
        val cookie = cookieOf("qq")
        val uin = cookieValue(cookie, "uin").ifEmpty { cookieValue(cookie, "wxuin") }
            .removePrefix("o").ifEmpty { "0" }
        val mediaMid = song.extra.ifEmpty { song.id }
        val prefixes = if (quality == "128kmp3") listOf("M500" to ".mp3", "C400" to ".m4a")
            else listOf("M800" to ".mp3", "M500" to ".mp3", "C400" to ".m4a")
        for ((prefix, ext) in prefixes) {
            try {
                val filename = "$prefix$mediaMid$ext"
                val body = JSONObject()
                    .put("comm", JSONObject().put("uin", uin).put("format", "json")
                        .put("ct", 24).put("cv", 0))
                    .put("req_0", JSONObject()
                        .put("module", "vkey.GetVkeyServer").put("method", "CgiGetVkey")
                        .put("param", JSONObject()
                            .put("guid", "10000").put("songmid", JSONArray().put(song.id))
                            .put("filename", JSONArray().put(filename))
                            .put("songtype", JSONArray().put(0))
                            .put("uin", uin).put("loginflag", 1).put("platform", "20")))
                val data = qqMusicu(body).optJSONObject("req_0")?.optJSONObject("data")
                val info = data?.optJSONArray("midurlinfo")?.optJSONObject(0)
                val purl = info?.optString("purl") ?: ""
                if (purl.isNotEmpty()) {
                    val sip = data?.optJSONArray("sip")?.optString(0) ?: "https://ws.stream.qqmusic.qq.com/"
                    return if (purl.startsWith("http")) purl else sip + purl
                }
            } catch (e: Exception) { }
        }
        throw Exception("QQ 音乐拿不到播放链接（可能需会员或登录失效）")
    }

    private fun lyricsQQ(song: Song): List<Pair<Long, String>> {
        val cookie = cookieOf("qq")
        val text = http(
            "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=${song.id}&format=json&nobase64=1&g_tk=5381",
            "https://y.qq.com/", extra = mapOf("Cookie" to cookie))
        val lrc = JSONObject(text).optString("lyric")
        return parseLrc(lrc)
    }

    // ---------- Spotify（sp_dc 换 token 搜索；完整播放需官方 SDK，预览/跨源兜底） ----------
    @Volatile private var spotifyToken = ""
    @Volatile private var spotifyTokenAt = 0L
    private fun spotifyAccessToken(): String {
        if (spotifyToken.isNotEmpty() && System.currentTimeMillis() - spotifyTokenAt < 20 * 60 * 1000)
            return spotifyToken
        val cookie = cookieOf("spotify")
        if (cookie.isEmpty()) throw Exception("Spotify 未登录")
        val text = http(
            "https://open.spotify.com/get_access_token?reason=transport&productType=web_player",
            "https://open.spotify.com/", extra = mapOf("Cookie" to cookie))
        spotifyToken = JSONObject(text).optString("accessToken")
        if (spotifyToken.isEmpty()) throw Exception("Spotify 登录失效")
        spotifyTokenAt = System.currentTimeMillis()
        return spotifyToken
    }

    private fun searchSpotify(keyword: String): List<Song> {
        val token = spotifyAccessToken()
        val text = http(
            "https://api.spotify.com/v1/search?type=track&limit=30&q=${enc(keyword)}",
            "https://open.spotify.com/",
            extra = mapOf("Authorization" to "Bearer $token"))
        val items = JSONObject(text).optJSONObject("tracks")?.optJSONArray("items") ?: JSONArray()
        val out = mutableListOf<Song>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val artists = o.optJSONArray("artists")
            val artist = if (artists != null && artists.length() > 0)
                (0 until artists.length()).joinToString("/") { artists.optJSONObject(it)?.optString("name") ?: "" } else ""
            val album = o.optJSONObject("album")
            val images = album?.optJSONArray("images")
            val cover = if (images != null && images.length() > 0)
                images.optJSONObject(0)?.optString("url") ?: "" else ""
            out.add(Song(o.optString("id"), o.optString("name"), artist,
                album?.optString("name") ?: "", cover, "spotify",
                o.optString("preview_url")))
        }
        return out
    }

    // ---------- 汽水音乐（PC 接口，带登录 Cookie；失败由跨源兜底） ----------
    private fun searchQishui(keyword: String): List<Song> {
        val cookie = cookieOf("qishui")
        val urls = listOf(
            "https://qishui.douyin.com/luna/pc/search/track?aid=386088&keyword=${enc(keyword)}&cursor=0&count=30",
            "https://api.qishui.com/luna/pc/search/track?aid=386088&keyword=${enc(keyword)}&cursor=0&count=30")
        var lastErr: Exception? = null
        for (url in urls) {
            try {
                val text = http(url, "https://qishui.douyin.com/",
                    extra = mapOf("Cookie" to cookie))
                val root = JSONObject(text)
                val tracks = findTrackArray(root)
                if (tracks != null && tracks.length() > 0) {
                    val out = mutableListOf<Song>()
                    for (i in 0 until tracks.length()) {
                        val o = tracks.optJSONObject(i) ?: continue
                        val track = o.optJSONObject("track") ?: o
                        val id = track.optString("id").ifEmpty { track.optString("track_id") }
                        if (id.isEmpty()) continue
                        val artists = track.optJSONArray("artists")
                        val artist = if (artists != null && artists.length() > 0)
                            (0 until artists.length()).joinToString("/") {
                                artists.optJSONObject(it)?.optString("name") ?: "" } else ""
                        val album = track.optJSONObject("album")
                        val cover = album?.optJSONObject("cover")?.optString("url") ?: ""
                        out.add(Song(id, track.optString("name"), artist,
                            album?.optString("name") ?: "", cover, "qishui"))
                    }
                    if (out.isNotEmpty()) return out
                }
            } catch (e: Exception) { lastErr = e }
        }
        throw lastErr ?: Exception("汽水搜索为空")
    }

    private fun findTrackArray(o: JSONObject): JSONArray? {
        for (key in listOf("tracks", "list", "items", "result", "data")) {
            val v = o.opt(key)
            if (v is JSONArray && v.length() > 0) return v
            if (v is JSONObject) findTrackArray(v)?.let { return it }
        }
        return null
    }

    /** 登录后拉资料：昵称/头像/会员状态（尽力，失败保留原值） */
    fun fetchProfile(account: PlatformAccount): PlatformAccount {
        val cookie = account.cookie
        try {
            when (account.provider) {
                "netease" -> {
                    val text = http("https://music.163.com/api/nuser/account/get",
                        "https://music.163.com", extra = mapOf("Cookie" to cookie))
                    val root = JSONObject(text)
                    val profile = root.optJSONObject("profile")
                    if (profile != null) {
                        account.userID = profile.optLong("userId").toString()
                        account.nickname = profile.optString("nickname").ifEmpty { account.nickname }
                        account.avatarURL = profile.optString("avatarUrl")
                        account.membership = when (profile.optInt("vipType")) {
                            11 -> "黑胶SVIP"; 10 -> "黑胶VIP"; else -> "非会员" }
                    }
                }
                "qq" -> {
                    val uin = cookieValue(cookie, "uin").removePrefix("o")
                        .ifEmpty { cookieValue(cookie, "wxuin") }
                    if (uin.isNotEmpty()) account.userID = uin
                    val text = http(
                        "https://c.y.qq.com/rsc/fcgi-bin/fcg_get_profile_homepage.fcg?format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&cid=205360838&ct=20&userid=${account.userID}&reqfrom=1",
                        "https://y.qq.com/", extra = mapOf("Cookie" to cookie))
                    val data = JSONObject(text).optJSONObject("data")
                    val creator = data?.optJSONObject("creator")
                    if (creator != null) {
                        account.nickname = creator.optString("nick").ifEmpty { account.nickname }
                        account.avatarURL = creator.optString("headpic")
                    }
                    val vip = data?.optJSONObject("mymusic") != null
                    if (account.membership == "会员状态未知")
                        account.membership = if (vip) "绿钻" else "非会员"
                }
                "spotify" -> {
                    val token = spotifyAccessToken()
                    val text = http("https://api.spotify.com/v1/me", "https://open.spotify.com/",
                        extra = mapOf("Authorization" to "Bearer $token"))
                    val me = JSONObject(text)
                    account.userID = me.optString("id").ifEmpty { account.userID }
                    account.nickname = me.optString("display_name").ifEmpty { account.nickname }
                    val images = me.optJSONArray("images")
                    if (images != null && images.length() > 0)
                        account.avatarURL = images.optJSONObject(0)?.optString("url") ?: ""
                    account.membership = when (me.optString("product")) {
                        "premium" -> "Premium"; "free" -> "非会员"; else -> "会员状态未知" }
                }
                "qishui" -> {
                    val uid = cookieValue(cookie, "uid_tt").ifEmpty { cookieValue(cookie, "sessionid") }
                    if (uid.isNotEmpty() && account.userID.isEmpty()) account.userID = uid.take(24)
                }
            }
        } catch (e: Exception) { }
        if (account.userID.isEmpty())
            account.userID = (account.provider + System.currentTimeMillis() % 100000000).toString()
        if (account.nickname.isEmpty()) account.nickname = Platforms.name(account.provider) + "账号"
        return account
    }

    private fun searchKuwo(keyword: String): List<Song> {
        val o = kuwo("https://www.kuwo.cn/api/www/search/searchMusicBykeyWord?key=${enc(keyword)}&pn=1&rn=30&httpsStatus=1")
        return parseKuwoList(o.optJSONObject("data")?.optJSONArray("list") ?: JSONArray())
    }

    private fun searchNetease(keyword: String): List<Song> {
        val text = http("https://music.163.com/api/cloudsearch/pc", "https://music.163.com",
            post = "s=${enc(keyword)}&type=1&offset=0&limit=30",
            extra = mapOf("Cookie" to cookieOf("netease")))
        val songs = JSONObject(text).optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        val out = mutableListOf<Song>()
        for (i in 0 until songs.length()) {
            val o = songs.optJSONObject(i) ?: continue
            val ars = o.optJSONArray("ar")
            val artist = if (ars != null && ars.length() > 0)
                (0 until ars.length()).joinToString("/") { ars.optJSONObject(it)?.optString("name") ?: "" } else ""
            val al = o.optJSONObject("al")
            out.add(Song(o.optLong("id").toString(), o.optString("name"), artist,
                al?.optString("name") ?: "",
                coverUrl(al?.optString("picUrl") ?: "").let { if (it.isEmpty()) it else it + "?param=300y300" },
                "netease"))
        }
        return out
    }

    /** 榜单：酷我 bangId / 网易云歌单 id 对照，首选源失败自动切另一源 */
    private val neteaseCharts = mapOf(93 to 19723756L, 16 to 3778678L, 17 to 3779629L, 158 to 2884035L)
    private val chartCache = java.util.concurrent.ConcurrentHashMap<Int, Pair<Long, List<Song>>>()
    fun chart(bangId: Int): List<Song> {
        chartCache[bangId]?.let { if (System.currentTimeMillis() - it.first < 10 * 60 * 1000) return it.second }
        val order = if (preferred == "netease") listOf("netease", "kuwo", "qq") else listOf("kuwo", "netease", "qq")
        var lastErr: Exception? = null
        for (src in order) {
            try {
                val list = when (src) { "kuwo" -> chartKuwo(bangId); "qq" -> chartQQ(bangId); else -> chartNetease(bangId) }
                if (list.isNotEmpty()) { chartCache[bangId] = System.currentTimeMillis() to list; return list }
            } catch (e: Exception) { lastErr = e }
        }
        throw lastErr ?: Exception("榜单为空")
    }

    /** QQ 音乐榜单（toplist，免登录可取） */
    private fun chartQQ(bangId: Int): List<Song> {
        val topId = when (bangId) { 93 -> 4; 16 -> 26; 17 -> 27; else -> 26 }
        val body = JSONObject()
            .put("comm", JSONObject().put("ct", 24).put("cv", 0))
            .put("req_0", JSONObject().put("module", "musicToplist.ToplistInfoServer")
                .put("method", "GetDetail")
                .put("param", JSONObject().put("topid", topId).put("offset", 0).put("num", 50)))
        val list = qqMusicu(body).optJSONObject("req_0")?.optJSONObject("data")
            ?.optJSONArray("songInfoList") ?: JSONArray()
        val out = mutableListOf<Song>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val mid = o.optString("mid"); if (mid.isEmpty()) continue
            val singers = o.optJSONArray("singer")
            val artist = if (singers != null && singers.length() > 0)
                (0 until singers.length()).joinToString("/") { singers.optJSONObject(it)?.optString("name") ?: "" } else ""
            val album = o.optJSONObject("album"); val albumMid = album?.optString("mid") ?: ""
            out.add(Song(mid, o.optString("name"), artist, album?.optString("name") ?: "",
                if (albumMid.isNotEmpty()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg" else "",
                "qq", o.optJSONObject("file")?.optString("media_mid") ?: mid))
        }
        if (out.isEmpty()) throw Exception("QQ 榜单为空")
        return out
    }

    /** 我的歌单（网易云/QQ 登录态） */
    fun myPlaylists(): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        try {
            val cookie = cookieOf("netease")
            if (cookie.isNotEmpty()) {
                val uid = cookieValue(cookie, "__csrf")
                val acc = JSONObject(http("https://music.163.com/api/nuser/account/get",
                    "https://music.163.com", extra = mapOf("Cookie" to cookie)))
                val userId = acc.optJSONObject("account")?.optLong("id") ?: 0L
                if (userId > 0) {
                    val text = http("https://music.163.com/api/user/playlist/?offset=0&limit=50&uid=$userId",
                        "https://music.163.com", extra = mapOf("Cookie" to cookie))
                    val arr = JSONObject(text).optJSONArray("playlist") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        out.add(("netease:" + o.optLong("id")) to ("网易云 · " + o.optString("name")))
                    }
                }
            }
        } catch (e: Exception) { }
        return out
    }

    fun playlistSongs(key: String): List<Song> {
        val id = key.substringAfter(":")
        if (key.startsWith("netease:")) {
            val text = http("https://music.163.com/api/playlist/detail?id=$id", "https://music.163.com",
                extra = mapOf("Cookie" to cookieOf("netease")))
            val tracks = JSONObject(text).optJSONObject("result")?.optJSONArray("tracks") ?: JSONArray()
            val out = mutableListOf<Song>()
            for (i in 0 until tracks.length()) {
                val o = tracks.optJSONObject(i) ?: continue
                val ars = o.optJSONArray("artists")
                val artist = if (ars != null && ars.length() > 0)
                    (0 until ars.length()).joinToString("/") { ars.optJSONObject(it)?.optString("name") ?: "" } else ""
                val al = o.optJSONObject("album")
                out.add(Song(o.optLong("id").toString(), o.optString("name"), artist,
                    al?.optString("name") ?: "",
                    coverUrl(al?.optString("picUrl") ?: "").let { if (it.isEmpty()) it else it + "?param=300y300" },
                    "netease"))
            }
            return out
        }
        return emptyList()
    }

    private fun chartKuwo(bangId: Int): List<Song> {
        val o = kuwo("https://www.kuwo.cn/api/www/bang/bang/musicList?bangId=$bangId&pn=1&rn=50&httpsStatus=1")
        val list = parseKuwoList(o.optJSONObject("data")?.optJSONArray("musicList") ?: JSONArray())
        if (list.isEmpty()) throw Exception("酷我榜单为空")
        return list
    }

    private fun chartNetease(bangId: Int): List<Song> {
        val pid = neteaseCharts[bangId] ?: 3778678L
        val text = http("https://music.163.com/api/playlist/detail?id=$pid", "https://music.163.com")
        val tracks = JSONObject(text).optJSONObject("result")?.optJSONArray("tracks") ?: JSONArray()
        val out = mutableListOf<Song>()
        for (i in 0 until minOf(tracks.length(), 50)) {
            val o = tracks.optJSONObject(i) ?: continue
            val ars = o.optJSONArray("artists")
            val artist = if (ars != null && ars.length() > 0)
                (0 until ars.length()).joinToString("/") { ars.optJSONObject(it)?.optString("name") ?: "" } else ""
            val al = o.optJSONObject("album")
            out.add(Song(o.optLong("id").toString(), o.optString("name"), artist,
                al?.optString("name") ?: "", al?.optString("picUrl") ?: "", "netease"))
        }
        if (out.isEmpty()) throw Exception("网易云榜单为空")
        return out
    }

    fun playUrl(song: Song): String {
        val reasons = mutableListOf<String>()
        // 自定义源（LX/MusicFree/JSON）：customFirst 时先试，否则原平台失败后再试
        fun tryCustom(): String? {
            val ctx = appContext ?: return null
            return try {
                val u = CustomSources.playUrl(ctx, song, quality)
                if (probeUrl(u)) u else { reasons.add("自定义源链接不可播"); null }
            } catch (e: Exception) { reasons.add("自定义源:${e.message}"); null }
        }
        if (customFirst || song.source.startsWith("custom:")) tryCustom()?.let { return it }
        if (song.source.startsWith("plugin:")) {
            val ctx = appContext
            if (ctx != null) try {
                val u = Plugins.playUrl(ctx, song)
                if (probeUrl(u)) return u else reasons.add("插件链接不可播")
            } catch (e: Exception) { reasons.add("插件:${e.message}") }
        }
        if (!song.source.startsWith("cross:"))
        try {
            val u = playUrlDirect(song)
            if (song.source == "podcast" || song.source == "local") return u
            if (probeUrl(u)) return u else reasons.add("${song.source}链接被拦")
        } catch (e: Exception) { reasons.add(e.message ?: song.source) }
        if (!customFirst && !song.source.startsWith("custom:")) tryCustom()?.let { return it }
        // 跨源兜底：去其他源搜同名同歌手，逐个校验
        val kw = song.name + " " + song.artist.substringBefore("/")
        for (src in listOf("kuwo", "netease", "qq")) {
            if (src == song.source.removePrefix("cross:")) continue
            val candidates = try {
                when (src) {
                    "kuwo" -> searchKuwo(kw)
                    "netease" -> searchNetease(kw)
                    else -> if (cookieOf("qq").isNotEmpty()) searchQQ(kw) else emptyList()
                }
            } catch (e: Exception) { emptyList() }
            for (c in candidates.take(3)) {
                try {
                    val u = playUrlDirect(c)
                    if (probeUrl(u)) return u
                } catch (e: Exception) { }
            }
        }
        throw Exception("播放失败（" + reasons.distinct().joinToString("；") + "），可能为付费/下架歌曲")
    }

    private fun playUrlDirect(song: Song): String {
        if (song.source == "podcast" || song.source == "local") {
            if (song.extra.isNotEmpty()) return song.extra
            throw Exception("没有可播放地址")
        }
        if (song.source == "qq") return playQQ(song)
        if (song.source == "spotify") {
            // Spotify 完整播放需官方 SDK/Premium；有预览链接先播预览，否则跨源兜底
            if (song.extra.startsWith("http")) return song.extra
            throw Exception("Spotify 无预览链接，跨源播放")
        }
        if (song.source == "qishui") throw Exception("汽水直链需 App 签名，跨源播放")
        if (song.source == "netease") {
            // 登录态走官方播放接口（会员歌按账号权益），失败再走外链
            val cookie = cookieOf("netease")
            if (cookie.isNotEmpty()) {
                try {
                    val br = if (quality == "128kmp3") 128000 else 320000
                    val text = http(
                        "https://music.163.com/api/song/enhance/player/url?ids=[${song.id}]&br=$br",
                        "https://music.163.com", extra = mapOf("Cookie" to cookie))
                    val url = JSONObject(text).optJSONArray("data")?.optJSONObject(0)?.optString("url") ?: ""
                    if (url.startsWith("http")) return url
                } catch (e: Exception) { }
            }
            val url = "https://music.163.com/song/media/outer/url?id=${song.id}.mp3"
            // 外链对付费/下架歌会跳 404 页，先验再播
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 10000
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Referer", "https://music.163.com")
            c.requestMethod = "GET"
            val type = c.contentType ?: ""
            val finalUrl = c.url.toString()
            c.disconnect()
            if (type.contains("audio") || finalUrl.contains("music.126.net")) return finalUrl
            throw Exception("网易云外链不可播")
        }
        for (br in listOf(quality, "320kmp3", "128kmp3").distinct()) {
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
        throw Exception("酷我拿不到播放链接")
    }

    /** 返回 (时间毫秒, 歌词行) 列表 */
    fun lyrics(song: Song): List<Pair<Long, String>> {
        try {
            if (song.source == "qq") {
                val parsed = lyricsQQ(song)
                if (parsed.isNotEmpty()) return parsed
            } else if (song.source == "netease") {
                val text = http("https://music.163.com/api/song/lyric?id=${song.id}&lv=1&kv=1&tv=-1",
                    "https://music.163.com", extra = mapOf("Cookie" to cookieOf("netease")))
                val lrc = JSONObject(text).optJSONObject("lrc")?.optString("lyric") ?: ""
                val parsed = parseLrc(lrc)
                if (parsed.isNotEmpty()) return parsed
            } else if (song.source == "kuwo") {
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
        // 本源无歌词：跨源搜同名取歌词
        try {
            val kw = song.name + " " + song.artist.substringBefore("/")
            for (c in (searchKuwo(kw) + searchNetease(kw)).take(4)) {
                if (c.source == song.source && c.id == song.id) continue
                val l = lyricsDirect(c)
                if (l.isNotEmpty()) return l
            }
        } catch (e: Exception) { }
        return emptyList()
    }

    private fun lyricsDirect(song: Song): List<Pair<Long, String>> {
        val copy = Song(song.id, song.name, song.artist, song.album, song.cover, song.source, song.extra)
        // 复用 lyrics 主逻辑但避免递归：临时标记
        return try {
            when (copy.source) {
                "qq" -> lyricsQQ(copy)
                "netease" -> {
                    val text = http("https://music.163.com/api/song/lyric?id=${copy.id}&lv=1&kv=1&tv=-1",
                        "https://music.163.com", extra = mapOf("Cookie" to cookieOf("netease")))
                    parseLrc(JSONObject(text).optJSONObject("lrc")?.optString("lyric") ?: "")
                }
                "kuwo" -> {
                    val text = http("https://www.kuwo.cn/newh5/singles/songinfoandlrc?musicId=${copy.id}&httpsStatus=1",
                        "https://www.kuwo.cn/")
                    val arr = JSONObject(text).optJSONObject("data")?.optJSONArray("lrclist") ?: JSONArray()
                    val out = mutableListOf<Pair<Long, String>>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val t = (o.optString("time").toDoubleOrNull() ?: continue) * 1000
                        out.add(t.toLong() to o.optString("lineLyric"))
                    }
                    out.sortedBy { it.first }
                }
                else -> emptyList()
            }
        } catch (e: Exception) { emptyList() }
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

    // ---------- 播客（iTunes 搜索 + RSS 单集） ----------
    fun searchPodcasts(keyword: String): List<Pair<String, String>> {
        val text = http("https://itunes.apple.com/search?media=podcast&limit=30&term=${enc(keyword)}",
            "https://podcasts.apple.com/")
        val arr = JSONObject(text).optJSONArray("results") ?: JSONArray()
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val feed = o.optString("feedUrl")
            if (feed.isEmpty()) continue
            out.add((o.optString("collectionName") + " · " + o.optString("artistName")) to
                (feed + "\n" + o.optString("artworkUrl600")))
        }
        return out
    }

    fun podcastEpisodes(feedUrl: String, cover: String, show: String): List<Song> {
        val xml = http(feedUrl, "https://podcasts.apple.com/")
        val out = mutableListOf<Song>()
        val items = Regex("<item[\\s>]").split(xml).drop(1)
        for (item in items.take(60)) {
            fun tag(name: String): String {
                val m = Regex("<$name[^>]*>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?</$name>")
                    .find(item) ?: return ""
                return m.groupValues[1].trim()
                    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&quot;", "\"").replace("&#39;", "'")
            }
            val enclosure = Regex("<enclosure[^>]*url=\"([^\"]+)\"").find(item)
                ?.groupValues?.get(1)?.replace("&amp;", "&") ?: ""
            if (enclosure.isEmpty()) continue
            val title = tag("title").ifEmpty { "未命名单集" }
            out.add(Song(enclosure.hashCode().toString(), title, show, tag("pubDate"),
                cover, "podcast", enclosure))
        }
        return out
    }
}
