package com.kan.coda

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.concurrent.thread

/**
 * 平台账号登录：WebView 打开平台登录页，用户自己扫码/输密码，
 * 点「完成登录」抓 Cookie 保存（仿 iOS 账号管理登录流程）。
 */
class LoginActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var web: WebView
    private var provider = "netease"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        provider = intent.getStringExtra("provider") ?: "netease"
        val def = Platforms.def(provider) ?: Platforms.all[0]

        val root = Ui.col(this).apply { background = Ui.gradientBg() }
        val bar = Ui.row(this).apply {
            setPadding(Ui.dp(this@LoginActivity, 16), Ui.dp(this@LoginActivity, 14),
                Ui.dp(this@LoginActivity, 16), Ui.dp(this@LoginActivity, 10))
        }
        bar.addView(Ui.text(this, "‹ 返回", 16f, Ui.ACCENT, true).apply {
            setOnClickListener { finish() } })
        bar.addView(Ui.text(this, "登录${def.name}", 17f, Ui.TEXT, true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        bar.addView(Ui.text(this, "完成登录", 16f, Color.WHITE, true).apply {
            background = Ui.rounded(Ui.ACCENT, 18, this@LoginActivity)
            setPadding(Ui.dp(this@LoginActivity, 16), Ui.dp(this@LoginActivity, 8),
                Ui.dp(this@LoginActivity, 16), Ui.dp(this@LoginActivity, 8))
            setOnClickListener { finishLogin() }
        })
        root.addView(bar)
        root.addView(Ui.text(this, "在网页里完成登录（扫码或账号密码），然后点右上角「完成登录」保存账号。",
            13f, Ui.SUB).apply {
            maxLines = 2
            setPadding(Ui.dp(this@LoginActivity, 16), 0, Ui.dp(this@LoginActivity, 16), Ui.dp(this@LoginActivity, 8)) })

        web = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        root.addView(web)
        setContentView(root)
        web.loadUrl(def.loginUrl)
    }

    private fun collectCookies(): String {
        val def = Platforms.def(provider) ?: return ""
        val cm = CookieManager.getInstance()
        cm.flush()
        val map = linkedMapOf<String, String>()
        def.cookieDomains.forEach { domain ->
            cm.getCookie(domain)?.split(";")?.forEach { part ->
                val kv = part.trim().split("=", limit = 2)
                if (kv.size == 2 && kv[0].isNotEmpty()) map[kv[0]] = kv[1]
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun finishLogin() {
        val cookie = collectCookies()
        if (cookie.isEmpty()) {
            Toast.makeText(this, "还没拿到登录信息，请先在网页里登录", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "正在保存账号…", Toast.LENGTH_SHORT).show()
        thread {
            val account = PlatformAccount(provider, "", "", cookie)
            Api.appContext = applicationContext
            Api.fetchProfile(account)
            Accounts.upsert(this, account)
            main.post {
                Toast.makeText(this, "已登录 ${account.nickname}", Toast.LENGTH_LONG).show()
                setResult(RESULT_OK)
                finish()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
