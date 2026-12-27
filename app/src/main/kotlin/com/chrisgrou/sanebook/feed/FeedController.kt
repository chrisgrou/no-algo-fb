package com.chrisgrou.sanebook.feed

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    Following("$FACEBOOK_ORIGIN/?filter=all&sk=h_chr", true),

    /** The home page, in Facebook's order and with its suggestions. */
    Home("$FACEBOOK_ORIGIN/", false),
}

enum class FeedStatus { Loading, LoadingMore, Idle, NoMore, NeedsLogin, Failed }

/**
 * Loads one of Facebook's feed pages in a WebView nobody looks at and holds the posts
 * read from it. Lives as long as the Activity, so leaving the screen and coming back keeps
 * the list and the place in it. Main thread only.
 */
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
    private var started = false
    private var replaceOnNextBatch = false
    private var job: Job? = null

    val webView = createPageReader(context, handlePosts = ::receive, handleLogin = ::loginNeeded)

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
            webView.callReader("more()")
            val arrived = waitFor(MORE_POSTS_TIMEOUT_MS) { posts.size > before }
            if (arrived) delay(BATCH_SETTLE_MS)
            if (status == FeedStatus.LoadingMore) status = if (arrived) FeedStatus.Idle else FeedStatus.NoMore
        }
    }

    fun diagnose(onResult: (String) -> Unit) = webView.callReader("diagnose()") {
        onResult("page: $page\nstatus: $status, posts: ${posts.size}\n$it")
    }

    fun destroy() {
        scope.cancel()
        webView.discard()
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
