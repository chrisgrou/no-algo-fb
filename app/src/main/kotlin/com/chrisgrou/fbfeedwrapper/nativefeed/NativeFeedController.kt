package com.chrisgrou.fbfeedwrapper.nativefeed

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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONTokener

private const val ORIGIN = "https://www.facebook.com"

// Facebook's own "Feeds" view: only what the account follows, newest first, no
// suggestions. Exists only on the desktop site, hence the desktop user agent.
private const val CHRONOLOGICAL_URL = "$ORIGIN/?filter=all&sk=h_chr"
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

private const val FIRST_POSTS_TIMEOUT_MS = 30_000L
private const val MORE_POSTS_TIMEOUT_MS = 10_000L
private const val POLL_MS = 250L
// Posts of one batch arrive as several messages; wait for the rest before asking again.
private const val BATCH_SETTLE_MS = 1_200L

private const val PREFS_NAME = "native_feed"
private const val KEY_NEWEST_SEEN = "newest_seen_seconds"
private const val KEY_ONLY_ALLOWED = "only_allowed"

enum class FeedStatus { Loading, LoadingMore, Idle, NoMore, NeedsLogin, Failed }

/**
 * Runs the native feed's own WebView and holds the posts read from it (native_feed.js).
 * Entirely separate from the classic feed's WebView: only the login cookies are shared.
 * Lives as long as the Activity, so leaving the screen and coming back keeps the list and
 * the place in it. Main thread only.
 */
@SuppressLint("SetJavaScriptEnabled")
class NativeFeedController(context: Context) {

    var posts by mutableStateOf<List<FeedPost>>(emptyList())
        private set
    var status by mutableStateOf(FeedStatus.Loading)
        private set

    /** Newest post seen on the previous visit: where "you've seen these" is drawn. */
    var seenUntilSeconds by mutableStateOf(0L)
        private set

    val listState = LazyListState()

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val script = context.assets.open("native_feed.js").bufferedReader().use { it.readText() }
    private val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** Whether the user's allow-list applies here, or everything they follow shows. */
    var onlyAllowed by mutableStateOf(prefs.getBoolean(KEY_ONLY_ALLOWED, false))
        private set

    private var started = false
    private var replaceOnNextBatch = false
    private var job: Job? = null

    val webView: WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setUserAgentString(DESKTOP_USER_AGENT)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        addJavascriptInterface(
            NativeFeedBridge(handlePosts = ::receive, handleLogin = ::loginNeeded),
            "NativeFeed",
        )
        webViewClient = object : WebViewClient() {
            // Best effort on a WebView too old for document-start scripts.
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!documentStart) view.evaluateJavascript(script, null)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme != "https"
        }
    }

    init {
        if (documentStart) WebViewCompat.addDocumentStartJavaScript(webView, script, setOf(ORIGIN))
    }

    /** Called when the screen appears; loads only the first time, or after a login. */
    fun onShown() {
        webView.onResume()
        if (!started || status == FeedStatus.NeedsLogin) refresh()
    }

    fun onHidden() = webView.onPause()

    /** Reloads from the top. The current posts stay up until the new ones arrive. */
    fun refresh() {
        started = true
        replaceOnNextBatch = true
        seenUntilSeconds = prefs.getLong(KEY_NEWEST_SEEN, 0L)
        status = FeedStatus.Loading
        job?.cancel()
        webView.loadUrl(CHRONOLOGICAL_URL)
        job = scope.launch {
            val arrived = waitFor(FIRST_POSTS_TIMEOUT_MS) { !replaceOnNextBatch }
            if (arrived) delay(BATCH_SETTLE_MS)
            if (status == FeedStatus.Loading) status = if (arrived) FeedStatus.Idle else FeedStatus.Failed
        }
    }

    fun loadMore() {
        if (status != FeedStatus.Idle && status != FeedStatus.NoMore) return
        status = FeedStatus.LoadingMore
        job = scope.launch {
            val before = posts.size
            webView.evaluateJavascript("window.__ffwFeed && window.__ffwFeed.more()", null)
            val arrived = waitFor(MORE_POSTS_TIMEOUT_MS) { posts.size > before }
            if (arrived) delay(BATCH_SETTLE_MS)
            if (status == FeedStatus.LoadingMore) status = if (arrived) FeedStatus.Idle else FeedStatus.NoMore
        }
    }

    fun showOnlyAllowed(enabled: Boolean) {
        onlyAllowed = enabled
        prefs.edit().putBoolean(KEY_ONLY_ALLOWED, enabled).apply()
    }

    fun diagnose(onResult: (String) -> Unit) {
        webView.evaluateJavascript("window.__ffwFeed ? window.__ffwFeed.diagnose() : 'script missing'") { raw ->
            val text = runCatching { JSONTokener(raw).nextValue() as String }.getOrDefault("no answer")
            onResult("status: $status, posts: ${posts.size}, documentStart: $documentStart\n$text")
        }
    }

    fun destroy() {
        scope.cancel()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    private suspend fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        var waited = 0L
        while (!condition()) {
            if (waited >= timeoutMs) return false
            delay(POLL_MS)
            waited += POLL_MS
        }
        return true
    }

    private fun receive(json: String) {
        val incoming = parsePosts(json)
        if (incoming.isEmpty()) return
        val replacing = replaceOnNextBatch
        val merged = LinkedHashMap<String, FeedPost>()
        if (!replacing) posts.forEach { merged[it.id] = it }
        incoming.forEach { merged[it.id] = it }
        posts = merged.values.sortedByDescending { it.timeSeconds }
        replaceOnNextBatch = false
        // Slow connection: posts turned up after the wait had already given up.
        if (status == FeedStatus.Failed || status == FeedStatus.NoMore) status = FeedStatus.Idle
        if (replacing) listState.requestScrollToTop()

        val newest = posts.first().timeSeconds
        if (newest > prefs.getLong(KEY_NEWEST_SEEN, 0L)) {
            prefs.edit().putLong(KEY_NEWEST_SEEN, newest).apply()
        }
    }

    private fun LazyListState.requestScrollToTop() {
        scope.launch { scrollToItem(0) }
    }

    private fun loginNeeded() {
        job?.cancel()
        status = FeedStatus.NeedsLogin
    }
}

/** Called on a WebView background thread, so everything is passed on to the main one.
 *  The constructor's names must stay different from the methods': see MediaBridge. */
class NativeFeedBridge(
    private val handlePosts: (String) -> Unit,
    private val handleLogin: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onPosts(json: String) {
        mainHandler.post { handlePosts(json) }
    }

    @JavascriptInterface
    fun onLoginNeeded() {
        mainHandler.post { handleLogin() }
    }
}
