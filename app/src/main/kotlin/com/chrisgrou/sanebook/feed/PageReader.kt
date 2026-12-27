package com.chrisgrou.sanebook.feed

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import org.json.JSONTokener

const val FACEBOOK_ORIGIN = "https://www.facebook.com"

const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

/** A WebView for a page nobody looks at, with feed_reader.js reporting what it loads:
 *  its comments if [handleComments] is given, otherwise its posts. The callbacks run on
 *  the main thread. */
@SuppressLint("SetJavaScriptEnabled")
fun createPageReader(
    context: Context,
    handlePosts: (List<FeedPost>) -> Unit = {},
    handleComments: ((List<PostComment>) -> Unit)? = null,
    /** The post whose comments are wanted: its page holds other posts' too. */
    post: FeedPost? = null,
    /** Given for the page of notifications. */
    handleNotifications: ((List<FacebookNotification>) -> Unit)? = null,
    /** Told how many notifications are new, by the pages of posts. */
    handleUnread: (Int) -> Unit = {},
    /** Given for a page of search results, along with [handlePosts]. */
    handleFound: ((List<FoundSource>) -> Unit)? = null,
    handleLogin: () -> Unit,
): WebView {
    val reads = when {
        handleFound != null -> "search"
        handleNotifications != null -> "notifications"
        handleComments != null -> "comments"
        else -> "posts"
    }
    val wanted = post?.let { JSONObject().put("id", it.id).putOpt("target", it.target).putOpt("url", it.url).toString() } ?: "null"
    val script = "window.__ffwReads = '$reads';\nwindow.__ffwPost = $wanted;\n" +
        context.assets.open("feed_reader.js").bufferedReader().use { it.readText() }
    val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    return WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        // Nobody sees this page, and the picture addresses come with the data regardless.
        settings.blockNetworkImage = true
        settings.setUserAgentString(DESKTOP_USER_AGENT)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        addJavascriptInterface(PageReaderBridge(handlePosts, handleComments ?: {}, handleNotifications ?: {}, handleUnread, handleFound ?: {}, handleLogin), "FeedReader")
        webViewClient = object : WebViewClient() {
            // Best effort on a WebView too old for document-start scripts.
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!documentStart) view.evaluateJavascript(script, null)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme != "https"
        }
        if (documentStart) WebViewCompat.addDocumentStartJavaScript(this, script, setOf(FACEBOOK_ORIGIN))
    }
}

/** Runs one of feed_reader.js's functions, e.g. "more()". */
fun WebView.callReader(call: String, onResult: (String) -> Unit = {}) {
    evaluateJavascript("window.__ffwFeed ? window.__ffwFeed.$call : 'script missing'") { raw ->
        onResult(runCatching { JSONTokener(raw).nextValue().toString() }.getOrDefault("no answer"))
    }
}

fun WebView.discard() {
    (parent as? ViewGroup)?.removeView(this)
    destroy()
}

/**
 * Holds a reader's WebView at full size behind the content that covers it: Facebook only
 * loads more in a page that is laid out and, as far as it can tell, on screen. Between
 * loads it isn't drawn at all, so it takes nothing from scrolling. Not paused or hidden
 * instead: Facebook notices that, and refreshes the feed when it ends.
 */
@Composable
fun HiddenPage(webView: WebView, loading: Boolean) {
    key(webView) {
        AndroidView(
            factory = { context ->
                FrameLayout(context).apply {
                    (webView.parent as? ViewGroup)?.removeView(webView)
                    addView(webView)
                }
            },
            onRelease = { it.removeAllViews() },
            modifier = Modifier.fillMaxSize().clipToBounds().graphicsLayer { alpha = if (loading) 1f else 0f },
        )
    }
}

/** Called on a WebView background thread: parsed there, to keep it out of the scrolling's
 *  way, and passed on to the main one. The constructor's names must stay different from
 *  the methods'. With equal names Kotlin calls the method from inside itself instead of
 *  the callback. */
private class PageReaderBridge(
    private val handlePosts: (List<FeedPost>) -> Unit,
    private val handleComments: (List<PostComment>) -> Unit,
    private val handleNotifications: (List<FacebookNotification>) -> Unit,
    private val handleUnread: (Int) -> Unit,
    private val handleFound: (List<FoundSource>) -> Unit,
    private val handleLogin: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onPosts(json: String) {
        val posts = parsePosts(json)
        mainHandler.post { handlePosts(posts) }
    }

    @JavascriptInterface
    fun onComments(json: String) {
        val comments = parseComments(json)
        mainHandler.post { handleComments(comments) }
    }

    @JavascriptInterface
    fun onNotifications(json: String) {
        val notifications = parseNotifications(json)
        mainHandler.post { handleNotifications(notifications) }
    }

    @JavascriptInterface
    fun onFound(json: String) {
        val found = parseFound(json)
        mainHandler.post { handleFound(found) }
    }

    @JavascriptInterface
    fun onUnread(count: Int) {
        mainHandler.post { handleUnread(count) }
    }

    @JavascriptInterface
    fun onLoginNeeded() {
        mainHandler.post { handleLogin() }
    }
}
