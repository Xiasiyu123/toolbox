package com.kan.zhuigeman

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class Channel(val id: String, val name: String)
data class Item(val id: String, val name: String, val pic: String, val remark: String, val year: String, val updated: String = "")
data class Part(val play: String, val playZh: String, val episodes: List<String>)
data class Detail(val id: String, val name: String, val pic: String, val remark: String,
                  val year: String, val content: String, val parts: List<Part>)

/** 追个漫自带源接口，逐项移植自 kanime/AnimeRepublic/AnimeAPI.swift（已实机验证）。 */
object Api {
    private const val BASE = "https://bkbfdm.cenmo.fun"
    private const val APPID = "4150439554430627"
    private const val REQ_KEY = "ziISjqkXPsGUMRNGyWigxDGtJbfTdcGv"
    private const val REQ_IV = "WonrnVkxeIxDcFbv"
    private const val MD5_KEY = "UY9kxQEtk8Dn08Kr"
    private const val MD5_IV = "J5jQnzGVRfCe4CUk"
    private const val PLAY_API = "http://jxbfdm.cenmo.fun/?md5="
    private const val PLAY_KEY = "EV330AVbUcpZz5csLp6k8g4XYAqlbWG"
    private const val UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
    private val RSA_N = BigInteger("bdb1e04c2ec2e43729b1cec63c366d0f967da905e884e6f9743bf2b760319059cc3454ac4c5aefb30ff98e405010da311651c936e0ff9bcb22b4d593f1e08612db4eab0223aa14df2cbd3c692790787c0eb63d61e33b7839a1a9933279552d8c478c016c06ec77dfa2996181be1778b67c641294af31d166f05bb4a2458b52cb36f3a1aca6c5cf4394f4bbec321332fb71f7bda9f1364e5b008d988055ac958828f89ee543d224c4418b873a2abe39f3f56f822ce77aefc91140c8dee0bdfb7133d38c6a2a31a9d588cb570640e6c1ac5eac2566d85be351933ce97b8cf91498b29cff8bace433dfabb99834b1e8b4ab63052ea093d1f63f166f012bcab2791d", 16)
    private val RSA_D = BigInteger("11b2607c7af84f961ddbaab0afb95c1f5228d2f5ec2549ef07baf7ffc7879831e86d116129966a3a48493dce1e2a1450f40619417768213ea8343aa09cb6178bf6cdb602731550f12919566370ff775e0b7950ecaae847650901eaeb908a33bf9c852134d4c886be644aeedfcdbe1ed2d773f68fcc70575ac51da912626e8700a8e68844ff3d4ea3e3c2d8e1a25d1b95a019b819672405d3e2d57c8aff99c83667049173750340e72f3aa548c052caa156cf792541c2972bd285a038cb2f49216b552acb3e58bf9603fed19e0bb8c366b2e67d2ac93973855da1d95d7879c9f90bada851933e625c43f43ea815a6ee0b1ad55142d9df6c590b90d332c630c279", 16)

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun aes(data: ByteArray, key: ByteArray, iv: ByteArray, encrypt: Boolean): ByteArray {
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return c.doFinal(data)
    }
    private fun aesEncB64(plain: String, key: String, iv: String): String =
        Base64.encodeToString(aes(plain.toByteArray(), key.toByteArray(), iv.toByteArray(), true), Base64.NO_WRAP)
    private fun aesDecB64(b64: String, key: String, iv: String): String =
        String(aes(Base64.decode(b64, Base64.DEFAULT), key.toByteArray(), iv.toByteArray(), false))

    private fun parseResponse(text: String): JSONObject {
        val t = text.trim()
        if (t.startsWith("{")) return JSONObject(t)
        val parts = t.split(".")
        require(parts.size == 2) { "接口返回无效密文" }
        val cipher = BigInteger(1, Base64.decode(parts[0], Base64.DEFAULT))
        var raw = cipher.modPow(RSA_D, RSA_N).toByteArray()
        if (raw.size < 256) raw = ByteArray(256 - raw.size) + raw
        if (raw.size > 256) raw = raw.copyOfRange(raw.size - 256, raw.size)
        var i = 2
        while (i + 17 <= raw.size && raw[i].toInt() != 0) i++
        require(i + 17 <= raw.size) { "会话密钥无效" }
        val key = raw.copyOfRange(i + 1, i + 17)
        val iv = key.reversedArray()
        return JSONObject(String(aes(Base64.decode(parts[1], Base64.DEFAULT), key, iv, false)))
    }

    private fun trustAll(conn: HttpURLConnection) {
        if (conn is HttpsURLConnection) {
            val tm = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
                override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
                override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
            })
            val ctx = SSLContext.getInstance("TLS"); ctx.init(null, tm, SecureRandom())
            conn.sslSocketFactory = ctx.socketFactory
            conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        }
    }

    private fun get(url: String, headers: Map<String, String>, timeoutMs: Int = 30000): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        trustAll(conn)
        conn.connectTimeout = minOf(18000, timeoutMs); conn.readTimeout = timeoutMs
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        val code = conn.responseCode
        val body = (if (code >= 400) conn.errorStream else conn.inputStream)
            ?.bufferedReader()?.readText() ?: ""
        if (code >= 400) throw Exception("接口返回 HTTP $code")
        if (body.isBlank()) throw Exception("接口返回为空")
        return body
    }

    private fun api(path: String, params: Map<String, String> = emptyMap(), timeoutMs: Int = 30000): JSONObject {
        val query = params.filterValues { it.isNotEmpty() }
            .map { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }.joinToString("&")
        val ts = System.currentTimeMillis().toString()
        val plain = Base64.encodeToString("0.1.0-$ts-3-1.0.0-win32".toByteArray(), Base64.NO_WRAP)
        val auth = aesEncB64(plain, REQ_KEY, REQ_IV)
        val text = get(BASE + path + if (query.isEmpty()) "" else "?$query", mapOf(
            "Accept" to "application/json", "Content-Type" to "application/json",
            "x-version" to "2024-09-24", "appid" to APPID, "system" to "3",
            "requrl" to BASE, "ts" to ts, "authentication" to auth, "User-Agent" to UA), timeoutMs)
        return parseResponse(text)
    }

    private fun items(arr: JSONArray?): List<Item> {
        if (arr == null) return emptyList()
        val out = mutableListOf<Item>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val id = r.optString("id"); if (id.isEmpty()) continue
            val upd = listOf("update_time","updatetime","updated_at","time","date","week","update")
                .firstNotNullOfOrNull { k -> r.optString(k).takeIf { it.isNotEmpty() } } ?: ""
            out.add(Item(id, r.optString("name"), r.optString("pic"),
                r.optString("continu"), r.optString("year"), upd))
        }
        return out
    }

    fun channels(): List<Channel> {
        val obj = api("/pc/channel", mapOf("top-level" to "true"))
        val rows = obj.optJSONArray("data") ?: obj.optJSONArray("list") ?: JSONArray()
        val out = mutableListOf<Channel>()
        for (i in 0 until rows.length()) {
            val r = rows.optJSONObject(i) ?: continue
            if (r.optString("id").isNotEmpty() && r.optString("name").isNotEmpty())
                out.add(Channel(r.optString("id"), r.optString("name")))
        }
        return out
    }

    fun videos(channel: String, page: Int, sort: String = "default"): List<Item> {
        val obj = api("/pc/video/list", mapOf("channel" to channel, "page" to "$page",
            "limit" to "30", "sort" to sort))
        return items(obj.optJSONObject("data")?.optJSONArray("items"))
    }

    fun latest(page: Int): List<Item> {
        val obj = api("/pc/video/list", mapOf("page" to "$page", "limit" to "30", "sort" to "time"))
        return items(obj.optJSONObject("data")?.optJSONArray("items"))
    }

    fun search(key: String): List<Item> {
        val obj = api("/pc/video/search", mapOf("key" to key, "page" to "1", "limit" to "30"), timeoutMs = 12000)
        val data = obj.optJSONObject("data")
        return items(data?.optJSONArray("items") ?: data?.optJSONArray("list"))
    }

    fun detail(id: String): Detail {
        val data = api("/pc/video/detail", mapOf("id" to id)).optJSONObject("data")
            ?: throw Exception("没有找到这部动漫")
        val parts = mutableListOf<Part>()
        val rows = data.optJSONArray("parts") ?: JSONArray()
        for (i in 0 until rows.length()) {
            val p = rows.optJSONObject(i) ?: continue
            val play = p.optString("play").trim()
            val epsArr = p.optJSONArray("part") ?: JSONArray()
            val eps = (0 until epsArr.length()).map { epsArr.optString(it) }.filter { it.isNotEmpty() }
            if (play.isEmpty() || eps.isEmpty()) continue
            val zh = p.optString("play_zh").trim()
            parts.add(Part(play, zh.ifEmpty { play }, eps))
        }
        val content = data.optString("content")
            .replace(Regex("<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ").replace("&amp;", "&").trim()
        return Detail(id, data.optString("name"), data.optString("pic"),
            data.optString("continu").ifEmpty { data.optString("title") },
            data.optString("year"), content, parts)
    }

    private fun episodeToken(vid: String, play: String, ep: String): String {
        val rows = api("/pc/video/play", mapOf("id" to vid, "play" to play, "part" to ep))
            .optJSONArray("data") ?: JSONArray()
        for (i in 0 until rows.length()) {
            val u = rows.optJSONObject(i)?.optString("url") ?: ""
            if (u.isNotEmpty()) return u
        }
        throw Exception("获取播放令牌失败")
    }

    private fun nonce(n: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        return (1..n).map { chars[SecureRandom().nextInt(chars.length)] }.joinToString("")
    }

    private fun clientHeader(ap: String, au: String, key: String,
                             binds: List<String> = emptyList(), expire: Int? = null): String {
        val n = nonce(20)
        val seed = mutableListOf("/", ap, au)
        var expireAt: Long? = null
        if (expire != null) { expireAt = System.currentTimeMillis() / 1000 + expire; seed.add("$expireAt") }
        seed.addAll(binds); seed.add(n); seed.add(key)
        val digest = md5(seed.joinToString("|"))
        return if (expireAt != null) "v1:$expireAt:$n:$digest" else "v1:$n:$digest"
    }

    private fun encryptMd5(md5String: String): String {
        val prefix = "%04d".format(SecureRandom().nextInt(10000))
        val scram = md5String.lowercase().reversed()
        val guard = md5("$prefix:$scram:$MD5_KEY:$MD5_IV").take(2)
        return aesEncB64("$prefix-${scram.take(16)}$guard${scram.drop(16)}", MD5_KEY, MD5_IV)
    }

    private fun qualityRank(desc: String): Int {
        val t = desc.trim().lowercase()
        for ((k, v) in listOf("2160" to 2160, "4k" to 2160, "2k" to 1440, "1440" to 1440,
            "1080" to 1080, "720" to 720, "540" to 540, "480" to 480, "360" to 360))
            if (t.contains(k)) return v
        return 0
    }

    /** 单集播放地址候选（非 H265 优先、画质高到低），供播放失败换线。 */
    fun playUrls(vid: String, play: String, ep: String): List<String> {
        val token = episodeToken(vid, play, ep)
        val src = if (token.startsWith("new-")) token.drop(4) else token
        val ap = encryptMd5(src)
        val expireAt = System.currentTimeMillis() / 1000 + 600
        val rnd = nonce(16)
        val au2 = "sign=$expireAt-$rnd-0-${md5("/-$expireAt-$rnd-0-$PLAY_KEY")}"
        val ha = clientHeader(ap, au2, "T8qW2mN6rY4pLc9V", expire = 600)
        val hp = clientHeader(ap, au2, "C6rX9mQ2tV7pLs4N", binds = listOf(ha))
        val hc = clientHeader(ap, au2, "522828731F1A016B", binds = listOf(ha, hp))
        val text = get(PLAY_API + ap + "&" + au2, mapOf(
            "Accept" to "*/*", "User-Agent" to UA,
            "X-Goepp-Client-Auth" to ha, "X-Goepp-Client-Proof" to hp,
            "X-Goepp-Client-Probe" to "522828731F1A016B", "X-Goepp-Client-Check" to hc))
        val rows = JSONObject(text).optJSONObject("data")?.optJSONArray("playAddr") ?: JSONArray()
        data class Q(val rank: Int, val h265: Boolean, val url: String)
        val list = mutableListOf<Q>()
        for (i in 0 until rows.length()) {
            val r = rows.optJSONObject(i) ?: continue
            try {
                val addr = aesDecB64(r.optString("addr"), MD5_IV, MD5_KEY)
                val dom = aesDecB64(r.optString("m3u8FileDomain"), MD5_IV, MD5_KEY)
                var full = (dom + addr)
                    .replace("play.ddmm.hzhcbkj.cn", "m3bkbfdm.hzhcbkj.cn")
                    .replace("new.ddmm.hzhcbkj.cn", "m3bkbfdm.hzhcbkj.cn")
                if (!full.startsWith("http")) continue
                list.add(Q(qualityRank(r.optString("desc")),
                    r.optString("vcodec").uppercase() == "H265", full))
            } catch (e: Exception) { /* 跳过坏行 */ }
        }
        if (list.isEmpty()) throw Exception("没有拿到播放地址")
        return list.sortedWith(compareBy<Q> { it.h265 }.thenByDescending { it.rank })
            .map { it.url }.distinct()
    }
}
