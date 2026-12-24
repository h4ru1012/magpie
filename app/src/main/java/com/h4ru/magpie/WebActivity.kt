package com.h4ru.magpie

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** A plain browser window for X's own pages: login and the sensitive-content setting. */
class WebActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var finishing = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onStart() { super.onStart(); Phone.get(this).shown() }
    override fun onStop() { Phone.get(this).gone(); super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val start = intent.getStringExtra(EXTRA_URL) ?: return finish()
        val cookieUrl = intent.getStringExtra(EXTRA_COOKIE_URL)
        val cookieName = intent.getStringExtra(EXTRA_COOKIE)
        val login = cookieUrl != null && cookieName != null

        val host = TextView(this).apply {
            textSize = 13f
            val p = (12 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.scheme != "https"

            // Without this Android ends the whole app, and the downloads with it.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Toast.makeText(this@WebActivity, "웹뷰가 멈췄습니다. 다시 열어 주세요", Toast.LENGTH_SHORT).show()
                finish()
                return true
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = check(url)
            override fun onPageFinished(view: WebView, url: String) = check(url)

            private fun check(url: String) {
                host.text = url.toUri().host.orEmpty() + when {
                    login -> "  ·  아이디·비밀번호로 로그인 (Google 버튼은 안 됨)"
                    intent.getBooleanExtra(EXTRA_ANY, false) -> "  ·  로그인한 뒤 ← 뒤로 나가세요 (Google 버튼은 안 됨)"
                    else -> ""
                }
                if (login && !finishing && Session.has(cookieUrl!!, cookieName!!)) {
                    finishing = true
                    Session.save()
                    Toast.makeText(this@WebActivity, "로그인됐습니다", Toast.LENGTH_SHORT).show()
                    setResult(Activity.RESULT_OK)
                    finish()
                }
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(host)
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this) { if (web.canGoBack()) web.goBack() else finish() }
        web.loadUrl(start)
    }

    override fun onPause() {
        Session.save()
        super.onPause()
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_COOKIE_URL = "cookieUrl"
        private const val EXTRA_COOKIE = "cookie"
        private const val EXTRA_ANY = "any"

        private fun login(context: Context, page: String, cookieUrl: String, cookie: String) =
            Intent(context, WebActivity::class.java)
                .putExtra(EXTRA_URL, page).putExtra(EXTRA_COOKIE_URL, cookieUrl).putExtra(EXTRA_COOKIE, cookie)

        fun login(context: Context) = login(context, Session.LOGIN, Session.HOME, "auth_token")
        fun login(context: Context, site: Site) = login(context, site.login, "https://www.${site.domain}", site.cookie)
        fun any(context: Context, host: String) = Intent(context, WebActivity::class.java).putExtra(EXTRA_URL, "https://$host/").putExtra(EXTRA_ANY, true)
        fun sensitive(context: Context) = Intent(context, WebActivity::class.java).putExtra(EXTRA_URL, Session.SENSITIVE)
    }
}
