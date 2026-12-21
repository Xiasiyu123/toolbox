package com.kan.coda

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlin.concurrent.thread

/**
 * 歌单详情 / 已下载 / 本地歌单（iOS PlaylistDetail 风格）：
 * 封面头图、播放全部、随机播放、歌曲列表、长按菜单。
 */
class PlaylistActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private lateinit var listBox: LinearLayout
    private var songs: List<Song> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        Api.appContext = applicationContext
        val mode = intent.getStringExtra("mode") ?: "local"
        val title = intent.getStringExtra("title") ?: "歌单"
        val key = intent.getStringExtra("key") ?: ""

        val root = Ui.col(this).apply { background = Ui.gradientBg() }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isVerticalScrollBarEnabled = false }
        listBox = Ui.col(this).apply {
            setPadding(Ui.dp(this@PlaylistActivity, 20), Ui.dp(this@PlaylistActivity, 52),
                Ui.dp(this@PlaylistActivity, 20), Ui.dp(this@PlaylistActivity, 40)) }
        scroll.addView(listBox)
        root.addView(scroll)
        setContentView(root)
        connectController()

        // 头部
        val back = Ui.text(this, "‹ 返回", 17f, Ui.ACCENT).apply {
            setOnClickListener { finish() } }
        listBox.addView(back)
        listBox.addView(Ui.text(this, title, 30f, Ui.TEXT, true).apply {
            maxLines = 2
            setPadding(0, Ui.dp(this@PlaylistActivity, 10), 0, Ui.dp(this@PlaylistActivity, 4)) })
        val countView = Ui.text(this, "加载中…", 14f, Ui.SUB)
        listBox.addView(countView)

        val actions = Ui.row(this).apply {
            setPadding(0, Ui.dp(this@PlaylistActivity, 16), 0, Ui.dp(this@PlaylistActivity, 16)) }
        fun actionBtn(icon: String, label: String, filled: Boolean, onClick: () -> Unit): View {
            val b = Ui.row(this).apply {
                gravity = Gravity.CENTER
                background = if (filled) Ui.rounded(Ui.ACCENT, 12, this@PlaylistActivity)
                             else Ui.rounded(Ui.FILL, 12, this@PlaylistActivity)
                setPadding(Ui.dp(this@PlaylistActivity, 16), Ui.dp(this@PlaylistActivity, 11),
                    Ui.dp(this@PlaylistActivity, 16), Ui.dp(this@PlaylistActivity, 11))
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    .apply { rightMargin = Ui.dp(this@PlaylistActivity, 10) }
                setOnClickListener { onClick() }
            }
            b.addView(IconView(this, icon, if (filled) Color.WHITE else Ui.ACCENT).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@PlaylistActivity, 20), Ui.dp(this@PlaylistActivity, 20)) })
            b.addView(Ui.text(this, label, 16f, if (filled) Color.WHITE else Ui.ACCENT, true).apply {
                setPadding(Ui.dp(this@PlaylistActivity, 6), 0, 0, 0) })
            return b
        }
        actions.addView(actionBtn("play", "播放", true) { playAll(shuffle = false) })
        actions.addView(actionBtn("shuffle", "随机播放", false) { playAll(shuffle = true) })
        listBox.addView(actions)

        fun render(list: List<Song>) {
            songs = list
            countView.text = "${list.size} 首歌曲"
            // 清掉旧歌曲行（保留头部 4 个视图）
            while (listBox.childCount > 4) listBox.removeViewAt(4)
            if (list.isEmpty()) {
                listBox.addView(Ui.text(this, "暂无歌曲", 15f, Ui.SUB).apply {
                    gravity = Gravity.CENTER; setPadding(0, Ui.dp(this@PlaylistActivity, 40), 0, 0) })
                return
            }
            list.forEachIndexed { idx, song -> listBox.addView(songRow(song, idx)) }
        }

        when (mode) {
            "downloads" -> render(Library.downloads(this).map {
                Song(it.id, it.name, it.artist, it.album, it.cover, "local",
                    Library.downloadFile(this, it).absolutePath) })
            "local" -> render(Library.localPlaylists(this)
                .firstOrNull { it.first == title }?.second ?: emptyList())
            else -> thread {
                try {
                    val list = Api.playlistSongs(key)
                    main.post { render(list) }
                } catch (e: Exception) {
                    main.post { countView.text = "加载失败：${e.message}" }
                }
            }
        }
    }

    private fun songRow(song: Song, idx: Int): View {
        val row = Ui.row(this).apply {
            setPadding(Ui.dp(this@PlaylistActivity, 2), Ui.dp(this@PlaylistActivity, 7),
                Ui.dp(this@PlaylistActivity, 2), Ui.dp(this@PlaylistActivity, 7))
            setOnClickListener {
                Queue.songs = songs; Queue.status = "加载中…"
                startService(Intent(this@PlaylistActivity, PlaybackService::class.java))
                playViaService(idx)
            }
            setOnLongClickListener { songMenu(song); true }
        }
        val cover = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@PlaylistActivity, 50), Ui.dp(this@PlaylistActivity, 50))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.rounded(Color.parseColor("#E5E5EA"), 8, this@PlaylistActivity)
            clipToOutline = true
        }
        Ui.loadCover(cover, song.cover)
        val texts = Ui.col(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            .apply { leftMargin = Ui.dp(this@PlaylistActivity, 12) } }
        texts.addView(Ui.text(this, song.name, 16f, Ui.TEXT))
        texts.addView(Ui.text(this, song.artist +
            if (song.album.isNotEmpty()) " · ${song.album}" else "", 13f, Ui.SUB))
        val heart = IconView(this, "heart",
            if (Store.isFavorite(this, song)) Ui.ACCENT else Ui.SUB).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@PlaylistActivity, 36), Ui.dp(this@PlaylistActivity, 36))
            setPadding(Ui.dp(this@PlaylistActivity, 7), Ui.dp(this@PlaylistActivity, 7),
                Ui.dp(this@PlaylistActivity, 7), Ui.dp(this@PlaylistActivity, 7))
            setOnClickListener {
                val f = Store.toggleFavorite(this@PlaylistActivity, song)
                setColor(if (f) Ui.ACCENT else Ui.SUB)
            }
        }
        row.addView(cover); row.addView(texts); row.addView(heart)
        return row
    }

    private fun songMenu(song: Song) {
        val options = arrayOf("下载", "保存封面到相册", "加入本地歌单", "分享")
        android.app.AlertDialog.Builder(this).setTitle(song.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> { Toast.makeText(this, "开始下载…", Toast.LENGTH_SHORT).show()
                        Downloader.download(this, song) { _, msg ->
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } }
                    1 -> CoverSaver.save(this, song) { _, msg ->
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
                    2 -> { Library.addToLocalPlaylist(this, "我喜欢的歌单", song)
                        Toast.makeText(this, "已加入「我喜欢的歌单」", Toast.LENGTH_SHORT).show() }
                    3 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "${song.name} - ${song.artist}（Coda 分享）")
                    }, "分享歌曲"))
                }
            }.show()
    }

    private fun playAll(shuffle: Boolean) {
        if (songs.isEmpty()) return
        Queue.songs = if (shuffle) songs.shuffled() else songs
        Queue.status = "加载中…"
        startService(Intent(this, PlaybackService::class.java))
        playViaService(0)
    }

    private fun playViaService(idx: Int) {
        val c = controller
        if (c != null) {
            Queue.index = idx - 1
            c.sendCustomCommand(androidx.media3.session.SessionCommand(
                PlaybackService.CMD_NEXT, Bundle.EMPTY), Bundle.EMPTY)
        } else thread { Thread.sleep(600); main.post { playViaService(idx) } }
    }

    private fun connectController() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get() }, MoreExecutors.directExecutor())
    }

    override fun onDestroy() { controller?.release(); super.onDestroy() }
}
