package com.kan.coda

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 平台账号（仿 iOS Coda 账号管理）：网易云 / 汽水 / QQ / Spotify。
 * 登录走 WebView 抓 Cookie 保存；导出/导入与 iOS 完全同格式
 * {format:"coda-login", version:1, accounts:[{id,provider,userID,nickname,
 *  credentials:{cookie}, membership:{membership,checkedAt}, avatarURL}]}
 * iOS 导出的登录数据可直接粘贴导入安卓，反之亦然。
 */
data class PlatformAccount(
    val provider: String,
    var userID: String,
    var nickname: String,
    var cookie: String,
    var membership: String = "会员状态未知",
    var avatarURL: String = "",
    var enabled: Boolean = true
) {
    val id get() = "$provider:$userID"
}

object Platforms {
    data class Def(val id: String, val name: String, val loginUrl: String,
                   val cookieDomains: List<String>, val colors: IntArray, val mark: String)
    val all = listOf(
        Def("netease", "网易云音乐", "https://music.163.com/#/login",
            listOf("https://music.163.com", "https://interface.music.163.com"),
            intArrayOf(0xFFFF6B5E.toInt(), 0xFFE8322A.toInt(), 0xFFFF7A59.toInt()), "网"),
        Def("qishui", "汽水音乐", "https://qishui.douyin.com/",
            listOf("https://qishui.douyin.com", "https://www.douyin.com", "https://api.qishui.com"),
            intArrayOf(0xFF0E9F6E.toInt(), 0xFF067647.toInt(), 0xFF12B76A.toInt()), "汽"),
        Def("qq", "QQ 音乐", "https://y.qq.com/n/ryqq/profile",
            listOf("https://y.qq.com", "https://u.y.qq.com", "https://c.y.qq.com"),
            intArrayOf(0xFF8ED94F.toInt(), 0xFF1DB954.toInt(), 0xFF31C27C.toInt()), "Q"),
        Def("spotify", "Spotify", "https://accounts.spotify.com/login",
            listOf("https://accounts.spotify.com", "https://open.spotify.com"),
            intArrayOf(0xFF3ED97E.toInt(), 0xFF1DB954.toInt(), 0xFF169C46.toInt()), "S")
    )
    fun def(id: String) = all.firstOrNull { it.id == id }
    fun name(id: String) = def(id)?.name ?: id
}

object Accounts {
    private fun prefs(c: Context) = c.getSharedPreferences("coda", Context.MODE_PRIVATE)

    fun list(c: Context): MutableList<PlatformAccount> {
        val out = mutableListOf<PlatformAccount>()
        try {
            val arr = JSONArray(prefs(c).getString("accounts", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(PlatformAccount(
                    o.optString("provider"), o.optString("userID"), o.optString("nickname"),
                    o.optString("cookie"), o.optString("membership", "会员状态未知"),
                    o.optString("avatarURL"), o.optBoolean("enabled", true)))
            }
        } catch (e: Exception) { }
        return out
    }

    fun save(c: Context, list: List<PlatformAccount>) {
        val arr = JSONArray()
        list.forEach { a ->
            arr.put(JSONObject().put("provider", a.provider).put("userID", a.userID)
                .put("nickname", a.nickname).put("cookie", a.cookie)
                .put("membership", a.membership).put("avatarURL", a.avatarURL)
                .put("enabled", a.enabled))
        }
        prefs(c).edit().putString("accounts", arr.toString()).apply()
    }

    fun upsert(c: Context, account: PlatformAccount) {
        val list = list(c)
        val idx = list.indexOfFirst { it.id == account.id }
        if (idx >= 0) list[idx] = account else list.add(account)
        save(c, list)
    }

    fun remove(c: Context, account: PlatformAccount) =
        save(c, list(c).filter { it.id != account.id })

    /** 某平台当前启用的账号（聚合搜索/播放按登录态走） */
    fun active(c: Context, provider: String): PlatformAccount? =
        list(c).lastOrNull { it.provider == provider && it.enabled && it.cookie.isNotEmpty() }

    fun cookie(c: Context, provider: String): String = active(c, provider)?.cookie ?: ""

    private fun isoNow(): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date())
    }

    /** 导出为 iOS 同格式 coda-login v1 */
    fun exportLoginData(c: Context): String {
        val accounts = list(c)
        if (accounts.isEmpty()) throw Exception("没有可导出的登录数据，请先登录账号。")
        val arr = JSONArray()
        accounts.forEach { a ->
            val o = JSONObject()
                .put("id", a.id).put("provider", a.provider).put("userID", a.userID)
                .put("nickname", a.nickname)
                .put("credentials", JSONObject().put("cookie", a.cookie))
                .put("membership", JSONObject().put("membership", a.membership).put("checkedAt", isoNow()))
            if (a.avatarURL.isNotEmpty()) o.put("avatarURL", a.avatarURL)
            arr.put(o)
        }
        return JSONObject().put("format", "coda-login").put("version", 1)
            .put("accounts", arr).toString(2)
    }

    /**
     * 导入 iOS/安卓同格式登录数据。credentials 里 cookie 可能是
     * cookie 字段，也可能是各平台插件的分散字段，全部拼回 Cookie 串。
     * 返回导入账号数。
     */
    fun importLoginData(c: Context, text: String): Int {
        val root = try { JSONObject(text.trim()) } catch (e: Exception) {
            throw Exception("剪贴板中没有有效的 Coda 登录数据，或数据版本不受支持。") }
        if (root.optString("format") != "coda-login" || root.optInt("version") != 1)
            throw Exception("剪贴板中没有有效的 Coda 登录数据，或数据版本不受支持。")
        val arr = root.optJSONArray("accounts")
            ?: throw Exception("剪贴板中没有有效的 Coda 登录数据，或数据版本不受支持。")
        if (arr.length() == 0 || arr.length() > 100)
            throw Exception("剪贴板中没有有效的 Coda 登录数据，或数据版本不受支持。")
        val imported = mutableListOf<PlatformAccount>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val provider = o.optString("provider")
            val userID = o.optString("userID")
            if (provider.isEmpty() || userID.isEmpty() || userID == "0") continue
            val cred = o.optJSONObject("credentials") ?: JSONObject()
            var cookie = cred.optString("cookie")
            if (cookie.isEmpty()) {
                // 分散字段（token/uin/qm_keyst/MUSIC_U/sp_dc 等）拼成 Cookie
                val parts = mutableListOf<String>()
                val keys = cred.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = cred.optString(k)
                    if (v.isNotEmpty()) parts.add("$k=$v")
                }
                cookie = parts.joinToString("; ")
            }
            val membership = o.optJSONObject("membership")?.optString("membership")
                ?.ifEmpty { "会员状态未知" } ?: "会员状态未知"
            imported.add(PlatformAccount(provider, userID,
                o.optString("nickname").ifEmpty { Platforms.name(provider) + "账号" },
                cookie, membership, o.optString("avatarURL"), true))
        }
        if (imported.isEmpty())
            throw Exception("剪贴板中没有有效的 Coda 登录数据，或数据版本不受支持。")
        val list = list(c).filter { old -> imported.none { it.id == old.id } } + imported
        save(c, list)
        return imported.size
    }
}
