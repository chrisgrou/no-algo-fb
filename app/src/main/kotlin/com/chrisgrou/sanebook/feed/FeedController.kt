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

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

private const val FIRST_POSTS_TIMEOUT_MS = 30_000L
private const val MORE_POSTS_TIMEOUT_MS = 10_000L
private const val POLL_MS = 250L
// Posts of one batch arrive as several messages; wait for the rest before asking again.
private const val BATCH_SETTLE_MS = 1_200L

private const val PREFS_NAME = "feed"
private const val KEY_NEWEST_SEEN = "newest_seen_seconds"

enum class FeedPage(val url: String, val chronological: Boolean) {
    /** Facebook's own "Feeds" view: only what the account follows, newest first, no
     *  suggestions. Exists only on the desktop site, hence the desktop user agent. */
    Following("$ORIGIN/?filter=all&sk=h_chr", true),

    /** The home page, in Facebook's order and with its suggestions. */
    Home("$ORIGIN/", false),
}

enum class FeedStatus { Loading, LoadingMore, Idle, NoMore, NeedsLogin, Failed }

/**
 * Loads one of Facebook's feed pages in a WebView nobody looks at and holds the posts
 * read from it (feed_reader.js). Lives as long as the Activity, so leaving the screen and coming back keeps the list and
 * the place in it. Main thread only.
 */
@SuppressLint("SetJavaScriptEnabled")
class FeedController(context: Context, private val page: FeedPage) {

    var posts by mutableStateOf<List<FeedPost>>(emptyList())
        private set
    var status by mutableStateOf(FeedStatus.Loading)
        private set

    /** Newest post seen on the previous visit: where "you've seen these" is drawn. */
    var seenUntilSeconds by mutableStateOf(0L)
        private set

    // One per way of showing this page, so switching between them keeps both places.
    val filteredListState = LazyListState()
    val fullListState = LazyListState()

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val script = context.assets.open("feed_reader.js").bufferedReader().use { it.readText() }
    private val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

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
        // Nobody sees this page, and the picture addresses come with the data regardless.
        settings.blockNetworkImage = true
        settings.setUserAgentString(DESKTOP_USER_AGENT)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        addJavascriptInterface(
            FeedReaderBridge(handlePosts = ::receive, handleLogin = ::loginNeeded),
            "FeedReader",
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
        if (page.chronological) seenUntilSeconds = prefs.getLong(KEY_NEWEST_SEEN, 0L)
        status = FeedStatus.Loading
        job?.cancel()
        webView.loadUrl(page.url)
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

    fun diagnose(onResult: (String) -> Unit) {
        webView.evaluateJavascript("window.__ffwFeed ? window.__ffwFeed.diagnose() : 'script missing'") { raw ->
            val text = runCatching { JSONTokener(raw).nextValue() as String }.getOrDefault("no answer")
            onResult("page: $page\nstatus: $status, posts: ${posts.size}, documentStart: $documentStart\n$text")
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

    private fun receive(incoming: List<FeedPost>) {
        if (incoming.isEmpty()) return
        val replacing = replaceOnNextBatch
        val merged = LinkedHashMap<String, FeedPost>()
        if (!replacing) posts.forEach { merged[it.id] = it }
        incoming.forEach { merged[it.id] = it }
        posts = if (page.chronological) merged.values.sortedByDescending { it.timeSeconds } else merged.values.toList()
        replaceOnNextBatch = false
        // Slow connection: posts turned up after the wait had already given up.
        if (status == FeedStatus.Failed || status == FeedStatus.NoMore) status = FeedStatus.Idle
        if (replacing) {
            scope.launch { filteredListState.scrollToItem(0) }
            scope.launch { fullListState.scrollToItem(0) }
        }

        if (!page.chronological) return
        val newest = posts.first().timeSeconds
        if (newest > prefs.getLong(KEY_NEWEST_SEEN, 0L)) {
            prefs.edit().putLong(KEY_NEWEST_SEEN, newest).apply()
        }
    }

    private fun loginNeeded() {
        job?.cancel()
        status = FeedStatus.NeedsLogin
    }
}

/** Called on a WebView background thread, so everything is passed on to the main one.
 *  The constructor's names must stay different from the methods'. With equal names
 *  Kotlin calls the method from inside itself instead of the callback. */
class FeedReaderBridge(
    private val handlePosts: (List<FeedPost>) -> Unit,
    private val handleLogin: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onPosts(json: String) {
        // Parsed here, on the WebView's own thread, to keep it out of the scrolling's way.
        val posts = parsePosts(json)
        mainHandler.post { handlePosts(posts) }
    }

    @JavascriptInterface
    fun onLoginNeeded() {
        mainHandler.post { handleLogin() }
    }
}
