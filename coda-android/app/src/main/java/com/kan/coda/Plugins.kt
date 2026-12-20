package com.kan.coda

import android.content.Context
import app.cash.quickjs.QuickJs
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class PluginInfo(val id: String, val name: String, val version: String,
                      val author: String, val description: String, val dir: File,
                      val sources: List<String>)

/**
 * Coda 插件系统安卓实现：兼容 iOS 版 .codaplugin 格式
 * （zip 包内 plugin.json 清单 + index.js 入口，activate(coda) 注册音源）。
 * JS 用 QuickJS 执行，宿主提供 coda.net.fetch / coda.storage / coda.crypto，
 * 能力支持 search@1、playback.audio@1、lyrics@1，其余能力注册了也不调用。
 */
object Plugins {
    private fun root(c: Context) = File(c.filesDir, "plugins").apply { mkdirs() }
    private fun prefs(c: Context) = c.getSharedPreferences("coda_plugins", Context.MODE_PRIVATE)

    fun list(c: Context): List<PluginInfo> {
        val out = mutableListOf<PluginInfo>()
        root(c).listFiles()?.forEach { dir ->
            val mf = File(dir, "plugin.json")
            if (!mf.exists()) return@forEach
            try {
                val o = JSONObject(mf.readText())
                fun loc(v: Any?): String = when (v) {
                    is JSONObject -> v.optString("zh-Hans").ifEmpty { v.optString("en") }
                    else -> v?.toString() ?: ""
                }
                val srcs = mutableListOf<String>()
                val arr = o.optJSONArray("sources") ?: JSONArray()
                for (i in 0 until arr.length()) srcs.add(loc(arr.optJSONObject(i)?.opt("name")))
                out.add(PluginInfo(o.optString("id", dir.name), loc(o.opt("name")),
                    o.optString("version"), o.optString("author"),
                    loc(o.opt("description")), dir, srcs))
            } catch (e: Exception) { }
        }
        return out.sortedBy { it.name }
    }

    fun isEnabled(c: Context, id: String) = prefs(c).getBoolean("on_$id", true)
    fun setEnabled(c: Context, id: String, on: Boolean) =
        prefs(c).edit().putBoolean("on_$id", on).apply()
    fun delete(c: Context, p: PluginInfo) { p.dir.deleteRecursively() }

    /** 安装 .codaplugin（zip 字节），返回插件名 */
    fun install(c: Context, bytes: ByteArray): String {
        var manifest: JSONObject? = null
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                if (!e.isDirectory) {
                    val name = e.name.substringAfterLast('/')
                    // 只收清单与入口脚本，防路径穿越
                    if (name == "plugin.json" || name.endsWith(".js") || name.endsWith(".json"))
                        files[name] = zip.readBytes()
                }
                e = zip.nextEntry
            }
        }
        val mfBytes = files["plugin.json"] ?: throw Exception("包里没有 plugin.json，不是 Coda 插件")
        manifest = JSONObject(String(mfBytes, Charsets.UTF_8))
        val id = manifest.optString("id").ifEmpty { throw Exception("plugin.json 缺 id") }
            .replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val dir = File(root(c), id).apply { deleteRecursively(); mkdirs() }
        files.forEach { (name, data) -> File(dir, name).writeBytes(data) }
        setEnabled(c, id, true)
        return list(c).firstOrNull { it.id == id }?.name ?: id
    }

    fun installFromUrl(c: Context, url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", "Coda-Android")
        val bytes = conn.inputStream.use { it.readBytes() }
        conn.disconnect()
        return install(c, bytes)
    }

    // ---------- JS 宿主 ----------
    interface Host {
        fun fetch(url: String, method: String, headersJson: String, body: String): String
        fun storageGet(key: String): String
        fun storageSet(key: String, value: String)
        fun md5(text: String): String
        fun sha256(text: String): String
        fun log(msg: String)
    }

    private class HostImpl(private val c: Context, private val pluginId: String) : Host {
        override fun fetch(url: String, method: String, headersJson: String, body: String): String {
            return try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                conn.requestMethod = method.ifEmpty { "GET" }
                conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
                try {
                    val h = JSONObject(headersJson)
                    h.keys().forEach { k -> conn.setRequestProperty(k, h.optString(k)) }
                } catch (e: Exception) { }
                if (body.isNotEmpty()) {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..399) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                val headers = JSONObject()
                conn.headerFields.forEach { (k, v) -> if (k != null) headers.put(k, v.joinToString(", ")) }
                conn.disconnect()
                JSONObject().put("status", code).put("body", text).put("headers", headers).toString()
            } catch (e: Exception) {
                JSONObject().put("status", 0).put("body", "").put("error", e.message ?: "network").toString()
            }
        }
        private fun sp() = c.getSharedPreferences("plugin_$pluginId", Context.MODE_PRIVATE)
        override fun storageGet(key: String): String = sp().getString(key, "") ?: ""
        override fun storageSet(key: String, value: String) { sp().edit().putString(key, value).apply() }
        override fun md5(text: String) = digest("MD5", text)
        override fun sha256(text: String) = digest("SHA-256", text)
        override fun log(msg: String) { android.util.Log.i("CodaPlugin", "$pluginId: $msg") }
        private fun digest(algo: String, text: String): String =
            MessageDigest.getInstance(algo).digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }

    private val SHIM = """
        var module = { exports: {} }; var exports = module.exports;
        var console = { log: function(m){ __host.log(String(m)); },
                        warn: function(m){ __host.log(String(m)); },
                        error: function(m){ __host.log(String(m)); } };
        var __caps = {};
        var coda = {
          sources: {
            register: function(def){ __caps[def.id] = def.capabilities || {}; return {}; },
            error: function(code, message){ var e = new Error(message || code); e.code = code; return e; }
          },
          net: { fetch: function(url, init){
            init = init || {};
            var u = String(url);
            if (init.query) { var qs = Object.keys(init.query).map(function(k){
              return encodeURIComponent(k) + '=' + encodeURIComponent(init.query[k]); }).join('&');
              u += (u.indexOf('?') >= 0 ? '&' : '?') + qs; }
            var body = init.body == null ? '' :
              (typeof init.body === 'string' ? init.body : JSON.stringify(init.body));
            var r = JSON.parse(__host.fetch(u, init.method || 'GET',
              JSON.stringify(init.headers || {}), body));
            return Promise.resolve({
              status: r.status, ok: r.status >= 200 && r.status < 300,
              headers: r.headers || {},
              text: function(){ return Promise.resolve(r.body); },
              json: function(){ return Promise.resolve(JSON.parse(r.body)); }
            });
          }},
          storage: {
            get: function(k, fb){ var v = __host.storageGet(k);
              if (!v) return fb; try { return JSON.parse(v); } catch(e){ return v; } },
            set: function(k, v){ __host.storageSet(k, JSON.stringify(v)); },
            remove: function(k){ __host.storageSet(k, ''); },
            keys: function(){ return []; }
          },
          crypto: { md5: function(t){ return __host.md5(String(t)); },
                    sha256: function(t){ return __host.sha256(String(t)); } },
          i18n: { text: function(k){ return k; } },
          log: function(m){ __host.log(String(m)); }
        };
        var __result = null, __error = null, __done = false;
        function __call(fn){ __done = false; __result = null; __error = null;
          Promise.resolve().then(fn).then(function(r){
            __result = JSON.stringify(r === undefined ? null : r); __done = true;
          }).catch(function(e){ __error = String(e && e.message || e); __done = true; }); }
    """.trimIndent()

    /** 在插件上下文里执行一段调用，返回结果 JSON 字符串 */
    private fun run(c: Context, p: PluginInfo, callJs: String): String {
        val main = try {
            JSONObject(File(p.dir, "plugin.json").readText()).optString("main", "index.js")
        } catch (e: Exception) { "index.js" }
        val code = File(p.dir, main.substringAfterLast('/')).readText(Charsets.UTF_8)
        val engine = QuickJs.create()
        try {
            engine.set("__host", Host::class.java, HostImpl(c, p.id))
            engine.evaluate(SHIM)
            engine.evaluate(code)
            engine.evaluate("if (module.exports.activate) module.exports.activate(coda);")
            engine.evaluate(callJs)
            val deadline = System.currentTimeMillis() + 20000
            while (System.currentTimeMillis() < deadline) {
                try { engine.javaClass.getMethod("executePendingJobs").invoke(engine) }
                catch (e: Exception) { }
                val done = engine.evaluate("__done") as? Boolean ?: false
                if (done) break
                Thread.sleep(30)
            }
            val err = engine.evaluate("__error") as? String
            if (!err.isNullOrEmpty()) throw Exception(err)
            return engine.evaluate("__result") as? String ?: "null"
        } finally { engine.close() }
    }

    private fun enabledPlugins(c: Context) = list(c).filter { isEnabled(c, it.id) }

    /** 插件搜索：汇总所有启用插件 search@1 结果 */
    fun search(c: Context, keyword: String): List<Song> {
        val out = mutableListOf<Song>()
        for (p in enabledPlugins(c)) {
            try {
                val kw = JSONObject.quote(keyword)
                val json = run(c, p, """__call(async function(){
                    var songs = [];
                    for (var sid in __caps) {
                      var cap = __caps[sid]['search@1'];
                      if (!cap || !cap.searchSongs) continue;
                      var r = await cap.searchSongs($kw, 30, 0);
                      var items = (r && r.items) || r || [];
                      items.forEach(function(s){ s.__source = sid; songs.push(s); });
                    }
                    return songs;
                });""")
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val artists = o.optJSONArray("artists")
                    val artist = when {
                        artists != null -> (0 until artists.length()).joinToString("/") {
                            val a = artists.opt(it)
                            if (a is JSONObject) a.optString("name") else a?.toString() ?: ""
                        }
                        else -> o.optString("artist")
                    }
                    out.add(Song(o.optString("id"), o.optString("title").ifEmpty { o.optString("name") },
                        artist, o.optString("album"),
                        o.optString("cover").ifEmpty { o.optString("artwork") },
                        "plugin:${p.id}:${o.optString("__source")}",
                        o.optJSONObject("data")?.toString() ?: ""))
                }
            } catch (e: Exception) { }
        }
        return out
    }

    /** 插件取播放链接 */
    fun playUrl(c: Context, song: Song): String {
        val parts = song.source.split(":")
        if (parts.size < 3) throw Exception("插件音源标记不对")
        val p = list(c).firstOrNull { it.id == parts[1] } ?: throw Exception("插件已删除")
        val songJson = JSONObject().put("id", song.id).put("title", song.name)
            .put("artists", JSONArray().put(song.artist))
            .put("data", if (song.extra.isNotEmpty()) JSONObject(song.extra) else JSONObject())
        val json = run(c, p, """__call(async function(){
            var cap = (__caps[${JSONObject.quote(parts[2])}] || {})['playback.audio@1'];
            if (!cap || !cap.getAudioSource) throw new Error('插件没有播放能力');
            return await cap.getAudioSource($songJson, '320k');
        });""")
        val o = JSONObject(json)
        val url = o.optString("url")
        if (!url.startsWith("http")) throw Exception("插件没返回播放链接")
        return url
    }
}
