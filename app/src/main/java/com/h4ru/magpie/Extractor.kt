package com.h4ru.magpie

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

typealias ExtractException = DownloadException

/**
 * Opens the tweet in a WebView kept behind the app's own screen and reads the JSON
 * that x.com's page loads for itself. No request is forged, so nothing here depends
 * on query ids or tokens.
 */
class Extractor(private val app: Context) {
    private val mutex = Mutex()
    private var host: ViewGroup? = null
    private var current: WebView? = null

    /** Pages load more reliably inside a window, so borrow the app's screen while there is one. */
    fun attach(root: ViewGroup) {
        host = root
        current?.let(::place)
    }

    fun detach(root: ViewGroup) {
        if (host !== root) return
        host = null
        current?.let(root::removeView)
    }

    private fun place(web: WebView) {
        (web.parent as? ViewGroup)?.removeView(web)
        host?.addView(web, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    suspend fun extract(tweetId: String, height: Int?): ParseResult.Found = mutex.withLock {
        if (!works) throw ExtractException("Android System WebView를 업데이트해 주세요")

        coroutineScope { run(tweetId, height, this) }
    }

    private suspend fun run(tweetId: String, height: Int?, scope: CoroutineScope): ParseResult.Found {
        val done = CompletableDeferred<ParseResult>()
        val web = open(done) { body ->
            scope.launch {
                when (val r = withContext(Dispatchers.Default) { TweetParser.parse(body, tweetId, height) }) {
                    is ParseResult.Found -> done.complete(r)
                    ParseResult.NotHere -> Unit
                    // The page asks twice (tweet, then thread). Give the other answer a chance.
                    else -> { delay(GRACE_MS); done.complete(r) }
                }
            }
        }
        try {
            web.loadUrl("${Session.HOME}/i/status/$tweetId")
            return when (val r = withTimeout(TIMEOUT_MS) { done.await() }) {
                is ParseResult.Found -> r
                is ParseResult.Blocked -> throw ExtractException(explain(r.reason))
                else -> throw ExtractException("이 트윗에는 사진이나 영상이 없습니다")
            }
        } catch (_: TimeoutCancellationException) {
            throw ExtractException(
                if (Session.loggedIn()) "X에서 응답이 없습니다. 잠시 뒤 다시 시도해 주세요"
                else "X에서 응답이 없습니다. 로그인한 뒤 다시 시도해 주세요",
            )
        } finally {
            current = null
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
    }

    private fun explain(reason: String?): String = when {
        reason == null -> "X가 이 트윗을 보여 주지 않습니다"
        reason.contains("Nsfw", true) || reason.contains("age", true) || reason.contains("연령") || reason.contains("민감") ->
            if (Session.loggedIn()) "민감한 콘텐츠 표시가 꺼져 있습니다. 설정에서 켜 주세요"
            else "로그인해야 받을 수 있는 글입니다"
        reason.contains("Protected", true) -> "비공개 계정의 트윗입니다"
        reason.contains("Deleted", true) -> "삭제된 트윗입니다"
        else -> "X가 이 트윗을 보여 주지 않습니다 ($reason)"
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    private fun open(done: CompletableDeferred<ParseResult>, onBody: (String) -> Unit): WebView {
        val web = WebView(app)
        web.isFocusable = false
        web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.settings.blockNetworkImage = true
        web.webViewClient = object : WebViewClient() {
            // The page would otherwise play the video and spend the same data twice.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.url.host == "video.twimg.com") {
                    WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                } else null

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                done.completeExceptionally(ExtractException("웹뷰가 멈췄습니다. 다시 시도해 주세요"))
                return true
            }
        }
        WebViewCompat.addWebMessageListener(web, "magpie", ORIGINS) { _, message, _, _, _ ->
            message.data?.let(onBody)
        }
        WebViewCompat.addDocumentStartJavaScript(web, HOOK, ORIGINS)
        current = web
        place(web)
        return web
    }

    companion object {
        /** False with an old System WebView. */
        val works get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

        const val TIMEOUT_MS = 60_000L
        const val GRACE_MS = 3_000L
        val ORIGINS = setOf("https://x.com")

        val HOOK = """
            (function () {
              if (window !== window.top || !window.magpie) return;
              var port = window.magpie;
              var want = function (u) { return /\/graphql\/[^\/]+\/Tweet(Detail|ResultByRestId)/.test(u); };
              var realFetch = window.fetch;
              window.fetch = function (input) {
                var p = realFetch.apply(this, arguments);
                try {
                  var url = input && input.url ? input.url : String(input);
                  if (want(url)) p.then(function (r) { return r.clone().text(); })
                                  .then(function (t) { port.postMessage(t); }).catch(function () {});
                } catch (e) {}
                return p;
              };
              var realOpen = XMLHttpRequest.prototype.open;
              XMLHttpRequest.prototype.open = function (method, url) {
                if (want(String(url))) this.addEventListener('load', function () {
                  try {
                    port.postMessage(this.responseType === 'json' ? JSON.stringify(this.response) : this.responseText);
                  } catch (e) {}
                });
                return realOpen.apply(this, arguments);
              };
            })();
        """.trimIndent()
    }
}
