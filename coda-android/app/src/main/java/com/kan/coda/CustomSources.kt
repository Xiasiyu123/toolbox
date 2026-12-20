package com.kan.coda

import android.content.Context
import android.util.Base64
import app.cash.quickjs.QuickJs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class CustomSourceInfo(val id: String, val name: String, val author: String,
    val version: String, val description: String, val type: String,
    val enabled: Boolean, val latencyMs: Long, val platforms: String, val file: File)

/**
 * 自定义音源（对齐 iOS 自定义源管理）：用户自行导入，Coda 不内置任何脚本。
 * 支持 LX Music/洛雪自定义源 JS（lx.on('request') musicUrl）、
 * MusicFree 插件 JS（module.exports search/getMediaSource）、
 * JSON 接口源（searchUrl/playUrl 模板）、.codaplugin（转插件系统）。
 * JS 用 QuickJS 执行，宿主提供 lx.request / lx.utils.crypto / buffer。
 */
object CustomSources {
    private fun root(c: Context) = File(c.filesDir, "custom_sources").apply { mkdirs() }
    private fun prefs(c: Context) = c.getSharedPreferences("coda_custom_sources", Context.MODE_PRIVATE)

    fun list(c: Context): List<CustomSourceInfo> {
        val arr = try { JSONArray(prefs(c).getString("list", "[]")) } catch (e: Exception) { JSONArray() }
        val out = mutableListOf<CustomSourceInfo>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val f = File(root(c), o.optString("file"))
            if (!f.exists()) continue
            out.add(CustomSourceInfo(o.optString("id"), o.optString("name"), o.optString("author"),
                o.optString("version"), o.optString("description"), o.optString("type"),
                o.optBoolean("enabled", true), o.optLong("latency", -1),
                o.optString("platforms"), f))
        }
        // 启用在前，按延迟升序（与 iOS 一致，顺序自动维护）
        return out.sortedWith(compareBy({ !it.enabled },
            { if (it.latencyMs < 0) Long.MAX_VALUE else it.latencyMs }, { it.name }))
    }

    private fun save(c: Context, list: List<CustomSourceInfo>) {
        val arr = JSONArray()
        list.forEach { s -> arr.put(JSONObject().put("id", s.id).put("name", s.name)
            .put("author", s.author).put("version", s.version).put("description", s.description)
            .put("type", s.type).put("enabled", s.enabled).put("latency", s.latencyMs)
            .put("platforms", s.platforms).put("file", s.file.name)) }
        prefs(c).edit().putString("list", arr.toString()).apply()
    }

    fun setEnabled(c: Context, id: String, on: Boolean) =
        save(c, list(c).map { if (it.id == id) it.copy(enabled = on) else it })

    fun delete(c: Context, id: String) {
        list(c).firstOrNull { it.id == id }?.file?.delete()
        save(c, list(c).filter { it.id != id })
    }

    fun rename(c: Context, id: String, name: String) =
        save(c, list(c).map { if (it.id == id) it.copy(name = name) else it })

    /** 导入：自动识别格式，返回源名称 */
    fun importBytes(c: Context, bytes: ByteArray, fileName: String): String {
        // .codaplugin zip
        if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte())
            return "插件 " + Plugins.install(c, bytes)
        val text = String(bytes, Charsets.UTF_8).trim()
        if (text.isEmpty()) throw Exception("文件为空")
        return importText(c, text, fileName)
    }

    fun importText(c: Context, text: String, fileName: String = ""): String {
        val t = text.trim()
        val type = when {
            t.startsWith("{") && t.contains("searchUrl") -> "json"
            t.contains("getMediaSource") || t.contains("module.exports") &&
                (t.contains("platform") || t.contains("search")) &&
                !t.contains("lx.") -> "musicfree"
            t.contains("lx") -> "lx"
            else -> throw Exception("无法识别的音源格式（支持 LX/洛雪 JS、MusicFree 插件、JSON 接口、.codaplugin）")
        }
        fun header(key: String): String =
            Regex("@$key\\s+([^\\n\\r*]+)").find(t)?.groupValues?.get(1)?.trim() ?: ""
        var name = header("name")
        var author = header("author"); var version = header("version")
        var desc = header("description")
        if (type == "json") {
            val o = JSONObject(t)
            name = o.optString("name", "JSON 音源"); author = o.optString("author")
            version = o.optString("version"); desc = o.optString("description")
        }
        if (name.isEmpty()) name = fileName.substringBeforeLast('.').ifEmpty { "自定义音源" }
        val id = "cs" + MessageDigest.getInstance("MD5").digest(t.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(12)
        val ext = if (type == "json") "json" else "js"
        val file = File(root(c), "$id.$ext"); file.writeText(t)
        // 试运行取支持平台（LX inited / MusicFree platform），失败也保留并标注
        var platforms = ""
        var latency = -1L
        if (type != "json") {
            val start = System.currentTimeMillis()
            try {
                val info = probe(c, file, type)
                platforms = info
                latency = System.currentTimeMillis() - start
            } catch (e: Exception) { platforms = "加载失败：${e.message}" }
        }
        val info = CustomSourceInfo(id, name, author, version, desc, type, true, latency, platforms, file)
        save(c, list(c).filter { it.id != id } + info)
        return name + if (platforms.startsWith("加载失败")) "（$platforms）" else ""
    }

    fun importFromUrl(c: Context, url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 Coda-Android")
        val bytes = conn.inputStream.use { it.readBytes() }
        conn.disconnect()
        return importBytes(c, bytes, url.substringAfterLast('/').substringBefore('?'))
    }

    /** 测速并按延迟排序：逐个试运行初始化计时 */
    fun measureLatencies(c: Context): List<CustomSourceInfo> {
        val updated = list(c).map { s ->
            if (!s.enabled || s.type == "json") s else {
                val start = System.currentTimeMillis()
                try { probe(c, s.file, s.type); s.copy(latencyMs = System.currentTimeMillis() - start) }
                catch (e: Exception) { s.copy(latencyMs = -1, platforms = "加载失败：${e.message}") }
            }
        }
        save(c, updated)
        return list(c)
    }

    private fun probe(c: Context, file: File, type: String): String {
        val json = runJs(c, file, "__call(function(){ return {lx: __lxSources, mf: __mfPlatform}; });")
        val o = JSONObject(json)
        val mf = o.optString("mf")
        if (mf.isNotEmpty()) return mf
        val lx = o.optJSONObject("lx") ?: return ""
        return lx.keys().asSequence().joinToString(" / ") { k ->
            when (k) { "kw" -> "酷我"; "wy" -> "网易云"; "tx" -> "QQ"; "kg" -> "酷狗"
                "mg" -> "咪咕"; "qs" -> "汽水"; else -> k }
        }
    }

    // ---------- JS 宿主 ----------
    interface Host {
        fun fetch(url: String, method: String, headersJson: String, body: String): String
        fun md5(text: String): String
        fun aes(dataB64: String, keyB64: String, ivB64: String, mode: String): String
        fun rsa(dataB64: String, publicKey: String): String
        fun log(msg: String)
    }

    private class HostImpl : Host {
        override fun fetch(url: String, method: String, headersJson: String, body: String): String {
            return try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                conn.requestMethod = method.ifEmpty { "GET" }.uppercase()
                conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 Chrome/69.0.3497.100 Safari/537.36")
                try { val h = JSONObject(headersJson)
                    h.keys().forEach { k -> conn.setRequestProperty(k, h.optString(k)) }
                } catch (e: Exception) { }
                if (body.isNotEmpty()) {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..399) conn.inputStream else conn.errorStream
                val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
                val headers = JSONObject()
                conn.headerFields.forEach { (k, v) -> if (k != null) headers.put(k, v.joinToString(", ")) }
                conn.disconnect()
                JSONObject().put("statusCode", code).put("status", code)
                    .put("headers", headers)
                    .put("body", String(bytes, Charsets.UTF_8))
                    .put("bodyBase64", Base64.encodeToString(bytes, Base64.NO_WRAP)).toString()
            } catch (e: Exception) {
                JSONObject().put("statusCode", 0).put("error", e.message ?: "network").toString()
            }
        }
        override fun md5(text: String) = MessageDigest.getInstance("MD5")
            .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        override fun aes(dataB64: String, keyB64: String, ivB64: String, mode: String): String {
            val data = Base64.decode(dataB64, Base64.DEFAULT)
            val key = Base64.decode(keyB64, Base64.DEFAULT)
            val m = mode.lowercase()
            val transformation = when {
                m.contains("ecb") -> "AES/ECB/PKCS5Padding"
                else -> "AES/CBC/PKCS5Padding"
            }
            val cipher = Cipher.getInstance(transformation)
            val keySpec = SecretKeySpec(key, "AES")
            if (transformation.contains("CBC")) {
                val iv = if (ivB64.isEmpty()) ByteArray(16) else Base64.decode(ivB64, Base64.DEFAULT)
                cipher.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(iv.copyOf(16)))
            } else cipher.init(Cipher.ENCRYPT_MODE, keySpec)
            return Base64.encodeToString(cipher.doFinal(data), Base64.NO_WRAP)
        }
        override fun rsa(dataB64: String, publicKey: String): String {
            val pem = publicKey.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "").replace("\\s".toRegex(), "")
            val key = KeyFactory.getInstance("RSA")
                .generatePublic(X509EncodedKeySpec(Base64.decode(pem, Base64.DEFAULT)))
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return Base64.encodeToString(
                cipher.doFinal(Base64.decode(dataB64, Base64.DEFAULT)), Base64.NO_WRAP)
        }
        override fun log(msg: String) { android.util.Log.i("CodaCustomSource", msg) }
    }

    private val SHIM = """
        var module = { exports: {} }; var exports = module.exports;
        var console = { log: function(m){ __host.log(String(m)); },
          warn: function(m){ __host.log(String(m)); }, error: function(m){ __host.log(String(m)); } };
        var __timers = [];
        function setTimeout(fn, ms){ __timers.push(fn); return __timers.length; }
        function setInterval(fn, ms){ return 0; }
        function clearTimeout(id){} function clearInterval(id){}
        function __fireTimers(){ var t = __timers; __timers = []; t.forEach(function(f){ try{f();}catch(e){} }); }
        var __B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
        function __b64enc(bytes){ var out=''; for(var i=0;i<bytes.length;i+=3){
          var n=(bytes[i]<<16)|((bytes[i+1]||0)<<8)|(bytes[i+2]||0);
          out+=__B64[(n>>18)&63]+__B64[(n>>12)&63];
          out+= i+1<bytes.length ? __B64[(n>>6)&63] : '=';
          out+= i+2<bytes.length ? __B64[n&63] : '='; } return out; }
        function __b64dec(text){ var clean=String(text).replace(/[^A-Za-z0-9+/_-]/g,'')
            .replace(/-/g,'+').replace(/_/g,'/'); var bytes=[],buf=0,bits=0;
          for(var i=0;i<clean.length;i++){ buf=(buf<<6)|__B64.indexOf(clean[i]); bits+=6;
            if(bits>=8){ bits-=8; bytes.push((buf>>bits)&255); } } return new Uint8Array(bytes); }
        function __utf8(text){ var bytes=[]; var s=unescape(encodeURIComponent(String(text)));
          for(var i=0;i<s.length;i++) bytes.push(s.charCodeAt(i)); return bytes; }
        function __toBytes(d){ if(typeof d==='string') return __utf8(d);
          if(Array.isArray(d)||ArrayBuffer.isView(d)) return Array.from(d);
          if(d instanceof ArrayBuffer) return Array.from(new Uint8Array(d)); return __utf8(String(d)); }
        function __fromBytes(bytes){ var s=''; bytes.forEach(function(b){ s+=String.fromCharCode(b); });
          try { return decodeURIComponent(escape(s)); } catch(e){ return s; } }
        var __buffer = {
          from: function(input, encoding){
            if(typeof input==='string'){
              if(encoding==='base64') return __b64dec(input);
              if(encoding==='hex'){ var a=[]; for(var i=0;i<input.length;i+=2)
                a.push(parseInt(input.substr(i,2),16)); return new Uint8Array(a); }
              if(encoding==='binary'||encoding==='latin1'){ var b=[];
                for(var j=0;j<input.length;j++) b.push(input.charCodeAt(j)&255);
                return new Uint8Array(b); }
              return new Uint8Array(__utf8(input));
            }
            if(Array.isArray(input)||ArrayBuffer.isView(input)) return new Uint8Array(input);
            if(input instanceof ArrayBuffer) return new Uint8Array(input);
            return new Uint8Array(0);
          },
          bufToString: function(buf, format){ var bytes=__toBytes(buf);
            if(format==='hex') return bytes.map(function(b){
              return ('0'+b.toString(16)).slice(-2); }).join('');
            if(format==='base64') return __b64enc(bytes);
            if(format==='binary'||format==='latin1')
              return bytes.map(function(b){ return String.fromCharCode(b); }).join('');
            return __fromBytes(bytes); }
        };
        var __crypto = {
          md5: function(t){ return __host.md5(String(t)); },
          randomBytes: function(size){ var b=new Uint8Array(size);
            for(var i=0;i<size;i++) b[i]=Math.floor(Math.random()*256); return b; },
          aesEncrypt: function(buffer, mode, key, iv){
            var r = __host.aes(__b64enc(__toBytes(buffer)), __b64enc(__toBytes(key)),
              iv==null?'':__b64enc(__toBytes(iv)), String(mode));
            return __b64dec(r); },
          rsaEncrypt: function(buffer, publicKey){
            return __b64dec(__host.rsa(__b64enc(__toBytes(buffer)), String(publicKey))); }
        };
        function __http(url, options){
          options = options || {};
          var method = (options.method || 'get').toUpperCase();
          var body = '';
          if(options.body != null) body = typeof options.body==='string' ?
            options.body : JSON.stringify(options.body);
          else if(options.form){ body = Object.keys(options.form).map(function(k){
              return encodeURIComponent(k)+'='+encodeURIComponent(options.form[k]); }).join('&');
            options.headers = options.headers || {};
            if(!options.headers['Content-Type'])
              options.headers['Content-Type']='application/x-www-form-urlencoded'; }
          else if(options.data != null) body = typeof options.data==='string' ?
            options.data : JSON.stringify(options.data);
          var r = JSON.parse(__host.fetch(String(url), method,
            JSON.stringify(options.headers || {}), body));
          if(r.error) throw new Error(r.error);
          var respBody = r.body;
          try { respBody = JSON.parse(r.body); } catch(e) {}
          if(options.binary) respBody = __b64dec(r.bodyBase64 || '');
          return { statusCode: r.statusCode, status: r.statusCode,
                   headers: r.headers || {}, body: respBody, data: respBody };
        }
        var __lxHandler = null, __lxSources = {}, __mfPlatform = '';
        var lx = {
          EVENT_NAMES: { request: 'request', inited: 'inited', updateAlert: 'updateAlert' },
          request: function(url, options, callback){
            if(typeof options==='function'){ callback=options; options={}; }
            try { var resp = __http(url, options); callback(null, resp, resp.body); }
            catch(e){ callback(e, null, null); }
            return function(){};
          },
          on: function(eventName, handler){
            if(eventName==='request') __lxHandler = handler;
            return Promise.resolve(); },
          send: function(eventName, data){
            if(eventName==='inited' && data && data.sources) __lxSources = data.sources;
            return Promise.resolve(); },
          utils: { crypto: __crypto, buffer: __buffer },
          currentScriptInfo: { name: '', description: '', version: '', author: '',
            homepage: '', rawScript: '' },
          version: '2.0.0', env: 'mobile'
        };
        function require(name){
          if(name==='axios'){
            var ax = function(cfg){ return Promise.resolve(__http(cfg.url, cfg)); };
            ax.get = function(url, cfg){ cfg=cfg||{}; cfg.method='get';
              return Promise.resolve(__http(url, cfg)); };
            ax.post = function(url, data, cfg){ cfg=cfg||{}; cfg.method='post'; cfg.data=data;
              return Promise.resolve(__http(url, cfg)); };
            ax.create = function(){ return ax; };
            ax.defaults = { headers: {} };
            return ax;
          }
          if(name==='crypto-js'){
            var wrap = function(s){ return { toString: function(){ return s; } }; };
            return { MD5: function(t){ return wrap(__host.md5(String(t))); },
              enc: { Utf8: {}, Hex: {}, Base64: {} },
              AES: { encrypt: function(){ throw new Error('crypto-js AES 未支持'); } } };
          }
          if(name==='he') return { decode: function(s){ return String(s)
            .replace(/&amp;/g,'&').replace(/&lt;/g,'<').replace(/&gt;/g,'>')
            .replace(/&quot;/g,'"').replace(/&#39;/g,"'"); } };
          if(name==='dayjs') return function(){ return { format: function(){ return ''; } }; };
          throw new Error('不支持的模块: ' + name);
        }
        var env = { getUserVariables: function(){ return {}; },
                    os: 'android', appVersion: '2.0.0' };
        var __result = null, __error = null, __done = false;
        function __call(fn){ __done=false; __result=null; __error=null;
          Promise.resolve().then(fn).then(function(r){
            __result = JSON.stringify(r===undefined?null:r); __done=true;
          }).catch(function(e){ __error=String(e&&e.message||e); __done=true; }); }
    """.trimIndent()

    private fun runJs(c: Context, file: File, callJs: String): String {
        val code = file.readText(Charsets.UTF_8)
        val engine = QuickJs.create()
        try {
            engine.set("__host", Host::class.java, HostImpl())
            engine.evaluate(SHIM)
            engine.evaluate(code)
            engine.evaluate("__mfPlatform = (module.exports && module.exports.platform) || '';")
            engine.evaluate("__fireTimers();")
            engine.evaluate(callJs)
            val deadline = System.currentTimeMillis() + 25000
            while (System.currentTimeMillis() < deadline) {
                try { engine.javaClass.getMethod("executePendingJobs").invoke(engine) }
                catch (e: Exception) { }
                try { engine.evaluate("__fireTimers();") } catch (e: Exception) { }
                val done = engine.evaluate("__done") as? Boolean ?: false
                if (done) break
                Thread.sleep(30)
            }
            val err = engine.evaluate("__error") as? String
            if (!err.isNullOrEmpty()) throw Exception(err)
            return engine.evaluate("__result") as? String ?: "null"
        } finally { engine.close() }
    }

    private fun enabled(c: Context) = list(c).filter { it.enabled }

    /** 自定义源搜索：MusicFree / JSON 源参与（LX 源只提供播放链接） */
    fun search(c: Context, keyword: String): List<Song> {
        val out = mutableListOf<Song>()
        for (s in enabled(c)) {
            try {
                when (s.type) {
                    "musicfree" -> out.addAll(searchMusicFree(c, s, keyword))
                    "json" -> out.addAll(searchJson(s, keyword))
                }
            } catch (e: Exception) { }
        }
        return out
    }

    private fun searchMusicFree(c: Context, s: CustomSourceInfo, keyword: String): List<Song> {
        val kw = JSONObject.quote(keyword)
        val json = runJs(c, s.file, """__call(async function(){
            if(!module.exports.search) return [];
            var r = await module.exports.search($kw, 1, 'music');
            return (r && r.data) || r || [];
        });""")
        val arr = JSONArray(json)
        val out = mutableListOf<Song>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Song(o.optString("id"), o.optString("title").ifEmpty { o.optString("name") },
                o.optString("artist"), o.optString("album"),
                o.optString("artwork").ifEmpty { o.optString("cover") },
                "custom:${s.id}", o.toString()))
        }
        return out
    }

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 12000; conn.readTimeout = 12000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 Coda-Android")
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        conn.disconnect()
        return text
    }

    private fun searchJson(s: CustomSourceInfo, keyword: String): List<Song> {
        val cfg = JSONObject(s.file.readText())
        val url = cfg.optString("searchUrl")
            .replace("{keyword}", URLEncoder.encode(keyword, "UTF-8"))
        if (url.isEmpty()) return emptyList()
        val root = httpGet(url).trim()
        val arr = if (root.startsWith("[")) JSONArray(root)
            else JSONObject(root).let { it.optJSONArray("data") ?: it.optJSONArray("list") ?: JSONArray() }
        val out = mutableListOf<Song>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Song(o.optString("id"), o.optString("name").ifEmpty { o.optString("title") },
                o.optString("artist"), o.optString("album"), o.optString("cover"),
                "custom:${s.id}", o.toString()))
        }
        return out
    }

    private fun platformKey(source: String) = when (source) {
        "kuwo" -> "kw"; "netease" -> "wy"; "qq" -> "tx"; "qishui" -> "qs"
        else -> source
    }

    /**
     * 自定义源取播放链接：LX 源按平台给任意平台歌曲取链；
     * MusicFree/JSON 源给自家搜索结果取链。逐个启用源尝试。
     */
    fun playUrl(c: Context, song: Song, quality: String): String {
        val reasons = mutableListOf<String>()
        val q = when { quality.contains("128") -> "128k"; else -> "320k" }
        for (s in enabled(c)) {
            try {
                val url = when {
                    s.type == "lx" && !song.source.startsWith("custom:") &&
                        !song.source.startsWith("plugin:") -> playLx(c, s, song, q)
                    s.type == "musicfree" && song.source == "custom:${s.id}" ->
                        playMusicFree(c, s, song, q)
                    s.type == "json" && song.source == "custom:${s.id}" -> playJson(s, song)
                    else -> continue
                }
                if (url.startsWith("http")) return url
                reasons.add("${s.name}:无链接")
            } catch (e: Exception) { reasons.add("${s.name}:${e.message}") }
        }
        throw Exception(reasons.joinToString("；").ifEmpty { "没有可用的自定义源" })
    }

    private fun playLx(c: Context, s: CustomSourceInfo, song: Song, quality: String): String {
        val info = JSONObject()
            .put("name", song.name).put("singer", song.artist)
            .put("albumName", song.album).put("img", song.cover)
            .put("songmid", song.id).put("hash", song.id).put("id", song.id)
            .put("source", platformKey(song.source))
            .put("interval", "").put("types", JSONArray()
                .put(JSONObject().put("type", "128k"))
                .put(JSONObject().put("type", "320k"))
                .put(JSONObject().put("type", "flac")))
        val call = """__call(async function(){
            if(!__lxHandler) throw new Error('脚本未注册 request 处理器');
            var r = await __lxHandler({ source: ${JSONObject.quote(platformKey(song.source))},
              action: 'musicUrl',
              info: { type: ${JSONObject.quote(quality)}, musicInfo: $info } });
            if(typeof r === 'string') return r;
            if(r && typeof r === 'object')
              return r.url || r.playUrl || r.music_url ||
                (r.data && (r.data.url || r.data.playUrl)) || '';
            return '';
        });"""
        val json = runJs(c, s.file, call)
        return try { JSONArray("[$json]").optString(0) } catch (e: Exception) { "" }
    }

    private fun playMusicFree(c: Context, s: CustomSourceInfo, song: Song, quality: String): String {
        val item = if (song.extra.isNotEmpty()) song.extra else song.toJson().toString()
        val json = runJs(c, s.file, """__call(async function(){
            if(!module.exports.getMediaSource) throw new Error('插件没有 getMediaSource');
            var r = await module.exports.getMediaSource($item, ${JSONObject.quote(quality)});
            if(typeof r === 'string') return r;
            return (r && (r.url || r.playUrl)) || '';
        });""")
        return try { JSONArray("[$json]").optString(0) } catch (e: Exception) { "" }
    }

    private fun playJson(s: CustomSourceInfo, song: Song): String {
        val cfg = JSONObject(s.file.readText())
        val direct = try { JSONObject(song.extra).optString("url") } catch (e: Exception) { "" }
        if (direct.startsWith("http")) return direct
        val url = cfg.optString("playUrl")
            .replace("{id}", URLEncoder.encode(song.id, "UTF-8"))
        if (url.isEmpty()) throw Exception("JSON 源没有 playUrl")
        val text = httpGet(url).trim()
        if (text.startsWith("http")) return text
        val o = JSONObject(text)
        return o.optString("url").ifEmpty { o.optJSONObject("data")?.optString("url") ?: "" }
    }
}
