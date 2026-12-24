package com.kan.tvlauncher

import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * 局域网壁纸上传服务：只在「手机上传」页打开期间运行，离开页面即关闭。
 * 手写 HTTP（ServerSocket），不引第三方库。上传流式落盘，上限 500MB。
 */
class UploadServer(
    private val saveDir: File,
    private val onProgress: (written: Long, total: Long) -> Unit,
    private val onComplete: (file: File, isVideo: Boolean, originalName: String) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        const val PORT = 8765
        const val MAX_BYTES = 500L * 1024 * 1024
        val VIDEO_EXT = setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp")
        val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    }

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    fun start(): Boolean {
        return try {
            val ss = ServerSocket(PORT)
            ss.reuseAddress = true
            serverSocket = ss
            running = true
            Thread {
                while (running) {
                    try {
                        val client = ss.accept()
                        Thread { handle(client) }.start()
                    } catch (_: Exception) {
                        if (running) { /* 单个连接失败不影响服务 */ }
                    }
                }
            }.start()
            true
        } catch (e: Exception) {
            onError("上传服务启动失败：${e.message ?: "端口被占用"}")
            false
        }
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 120_000
            val input = client.getInputStream()
            // 读请求头（逐字节到 \r\n\r\n，避免 BufferedReader 预读吞掉 body）
            val headerBytes = readHeaders(input) ?: return
            val headerText = String(headerBytes, StandardCharsets.UTF_8)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val path = parts[1].substringBefore('?')
            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx > 0) headers[lines[i].substring(0, idx).trim().lowercase()] =
                    lines[i].substring(idx + 1).trim()
            }
            val out = client.getOutputStream()
            when {
                method == "GET" && (path == "/" || path == "/index.html") ->
                    respond(out, 200, "text/html; charset=utf-8", UPLOAD_PAGE.toByteArray(StandardCharsets.UTF_8))
                method == "POST" && path == "/upload" ->
                    handleUpload(input, headers, out)
                else ->
                    respond(out, 404, "text/plain; charset=utf-8", "没找到这个页面".toByteArray(StandardCharsets.UTF_8))
            }
        } catch (e: Exception) {
            // 连接异常静默处理，电视端在上传失败时已通过 onError 提示
        } finally {
            try { client.close() } catch (_: Exception) {}
        }
    }

    private fun readHeaders(input: java.io.InputStream): ByteArray? {
        val buf = java.io.ByteArrayOutputStream()
        var matched = 0
        val end = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (buf.size() < 64 * 1024) {
            val c = input.read()
            if (c < 0) return if (buf.size() == 0) null else buf.toByteArray()
            buf.write(c)
            matched = if (c.toByte() == end[matched]) matched + 1 else if (c == '\r'.code) 1 else 0
            if (matched == 4) return buf.toByteArray()
        }
        return buf.toByteArray()
    }

    private fun handleUpload(
        input: java.io.InputStream,
        headers: Map<String, String>,
        out: java.io.OutputStream
    ) {
        val contentType = headers["content-type"] ?: ""
        val boundary = contentType.substringAfter("boundary=", "").trim().trim('"')
        val total = headers["content-length"]?.toLongOrNull() ?: -1L
        if (boundary.isEmpty()) {
            respondText(out, 400, "上传格式不正确，请刷新手机页面重试")
            onError("手机上传格式不正确")
            return
        }
        if (total > MAX_BYTES + 1024 * 1024) {
            respondText(out, 413, "文件太大，超过 500MB 上限，请换一段小一点的视频（推荐 1080p MP4）")
            onError("上传的文件超过 500MB 上限，已拒绝")
            return
        }
        saveDir.mkdirs()
        val tmp = File(saveDir, "upload_tmp_${System.currentTimeMillis()}")
        try {
            val original = MultipartParser.parse(input, boundary, tmp, MAX_BYTES) { written ->
                onProgress(written, total)
            }
            val ext = original.substringAfterLast('.', "").lowercase()
            val isVideo = ext in VIDEO_EXT
            val isImage = ext in IMAGE_EXT
            if (!isVideo && !isImage) {
                tmp.delete()
                val msg = "不支持 .$ext 格式，请上传 MP4 视频或 JPG/PNG 图片"
                respondText(out, 400, msg)
                onError(msg)
                return
            }
            // 只保留最新一份上传壁纸，省电视空间
            saveDir.listFiles()?.forEach {
                if (it.name.startsWith("upload_") && it != tmp) it.delete()
            }
            val dest = File(saveDir, "upload_${System.currentTimeMillis()}.$ext")
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            respondText(out, 200, "上传成功！电视已经换上新壁纸，可以关掉这个页面了。")
            onComplete(dest, isVideo, original)
        } catch (e: Exception) {
            tmp.delete()
            val msg = e.message ?: "上传失败，请重试"
            try { respondText(out, 400, msg) } catch (_: Exception) {}
            onError(msg)
        }
    }

    private fun respondText(out: java.io.OutputStream, code: Int, text: String) {
        respond(out, code, "text/plain; charset=utf-8", text.toByteArray(StandardCharsets.UTF_8))
    }

    private fun respond(out: java.io.OutputStream, code: Int, type: String, body: ByteArray) {
        val status = when (code) {
            200 -> "OK"; 400 -> "Bad Request"; 404 -> "Not Found"; 413 -> "Payload Too Large"
            else -> "OK"
        }
        val head = "HTTP/1.1 $code $status\r\nContent-Type: $type\r\n" +
            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(StandardCharsets.UTF_8))
        out.write(body)
        out.flush()
    }
}

private const val UPLOAD_PAGE = """<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>给电视换壁纸</title>
<style>
body{font-family:-apple-system,'PingFang SC','Microsoft YaHei',sans-serif;margin:0;padding:28px 20px;
background:linear-gradient(160deg,#0a1e38,#0a3d42);color:#eef7ff;min-height:100vh;box-sizing:border-box}
h1{font-size:26px;margin:8px 0 6px}
p{color:#b9d6ea;line-height:1.6;font-size:15px}
.card{background:rgba(255,255,255,.12);border:1px solid rgba(255,255,255,.35);border-radius:22px;
padding:22px;margin-top:18px;backdrop-filter:blur(8px)}
input[type=file]{width:100%;font-size:16px;color:#eef7ff;margin:10px 0 18px}
button{width:100%;padding:16px;font-size:18px;border:none;border-radius:16px;
background:linear-gradient(135deg,#37c8e8,#2e7fe8);color:#fff;font-weight:600}
button:disabled{opacity:.5}
#barWrap{display:none;background:rgba(255,255,255,.18);border-radius:12px;height:22px;margin-top:18px;overflow:hidden}
#bar{height:100%;width:0;background:linear-gradient(90deg,#37e8c8,#37c8e8);transition:width .2s}
#msg{margin-top:16px;font-size:16px;line-height:1.6;white-space:pre-wrap}
.tip{font-size:13px;color:#8fb8d4}
</style></head><body>
<h1>给电视换动态壁纸</h1>
<p>选一段视频或一张图片，点上传，电视会自动换上。</p>
<div class="card">
<input type="file" id="f" accept="video/*,image/*">
<button id="btn" onclick="up()">上传到电视</button>
<div id="barWrap"><div id="bar"></div></div>
<div id="msg"></div>
</div>
<p class="tip">推荐 1080p H.264 的 MP4 视频，流畅又清晰；4K 视频电视可能卡。文件上限 500MB。手机和电视要在同一个 WiFi 下。</p>
<script>
function up(){
  var f=document.getElementById('f').files[0];
  var msg=document.getElementById('msg');
  if(!f){msg.textContent='请先选一个视频或图片';return;}
  if(f.size>500*1024*1024){msg.textContent='文件超过 500MB 上限，请换一段小一点的';return;}
  var btn=document.getElementById('btn');btn.disabled=true;
  document.getElementById('barWrap').style.display='block';
  var bar=document.getElementById('bar');
  var fd=new FormData();fd.append('file',f);
  var xhr=new XMLHttpRequest();
  xhr.open('POST','/upload');
  var t0=Date.now();
  xhr.upload.onprogress=function(e){
    if(e.lengthComputable){
      var pct=Math.round(e.loaded*100/e.total);
      bar.style.width=pct+'%';
      var speed=e.loaded/1024/Math.max(1,(Date.now()-t0)/1000);
      msg.textContent='上传中 '+pct+'% · '+(e.loaded/1048576).toFixed(1)+'/'+(e.total/1048576).toFixed(1)+' MB · '+speed.toFixed(0)+' KB/s';
    }
  };
  xhr.onload=function(){
    btn.disabled=false;
    msg.textContent=xhr.responseText||(xhr.status===200?'上传成功！':'上传失败，请重试');
    if(xhr.status===200)bar.style.width='100%';
  };
  xhr.onerror=function(){btn.disabled=false;msg.textContent='上传失败：连接断开，请确认手机和电视在同一个 WiFi，再重试。';};
  xhr.send(fd);
}
</script></body></html>"""
