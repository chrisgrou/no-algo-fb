package com.chrisgrou.sanebook.feed

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Immutable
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
import org.json.JSONArray

private const val FIRST_TIMEOUT_MS = 20_000L
private const val MORE_TIMEOUT_MS = 8_000L
private const val STEP_MS = 250L
// One page of results comes as several messages.
private const val SETTLE_MS = 1_000L

enum class SearchKind(val label: String, val path: String) {
    Top("Όλα", "top"),
    Posts("Ποστ", "posts"),
    Groups("Ομάδες", "groups"),
    Pages("Σελίδες", "pages"),
    People("Άτομα", "people"),
}

/** A group, page or person Facebook found, with its own line about it. */
@Immutable
data class FoundSource(val source: PostSource, val detail: String?)

fun parseFound(json: String): List<FoundSource> {
    val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        runCatching {
            val item = array.getJSONObject(index)
            FoundSource(
                PostSource(item.getString("name"), item.text("picture"), item.getString("url"), item.optBoolean("group")),
                item.text("detail"),
            )
        }.getOrNull()
    }
}

/** What is typed in the search screen and what Facebook's own search page answered, read
 *  out of sight. Lives until the screen is left for good. Main thread only. */
class SearchController(private val context: Context) {

    var typed by mutableStateOf("")

    /** What the results are for; null while nothing was asked of Facebook. */
    var asked by mutableStateOf<String?>(null)
        private set
    var kind by mutableStateOf(SearchKind.Top)
        private set
    var found by mutableStateOf<List<FoundSource>>(emptyList())
        private set
    var posts by mutableStateOf<List<FeedPost>>(emptyList())
        private set
    var status by mutableStateOf(FeedStatus.Idle)
        private set

    /** Made with the first search: looking through what is here already needs none. */
    var webView by mutableStateOf<WebView?>(null)
        private set

    val listState = LazyListState()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    fun search(words: String, kind: SearchKind = this.kind) {
        val wanted = words.trim()
        if (wanted.isEmpty()) return
        asked = wanted
        this.kind = kind
        load()
    }

    /** Back to looking through what is here. */
    fun forget() {
        job?.cancel()
        asked = null
        found = emptyList()
        posts = emptyList()
        status = FeedStatus.Idle
        webView?.stopLoading()
    }

    fun load() {
        val words = asked ?: return
        val page = webView ?: createPageReader(
            context,
            handlePosts = { incoming -> if (asked != null) receivePosts(incoming) },
            handleFound = { if (asked != null) found = it },
            handleLogin = {
                job?.cancel()
                status = FeedStatus.NeedsLogin
            },
        ).also { webView = it }
        job?.cancel()
        found = emptyList()
        posts = emptyList()
        status = FeedStatus.Loading
        page.loadUrl("$FACEBOOK_ORIGIN/search/${kind.path}?q=${Uri.encode(words)}")
        job = scope.launch {
            listState.scrollToItem(0)
            val arrived = waitFor(FIRST_TIMEOUT_MS) { count() > 0 }
            if (arrived) delay(SETTLE_MS)
            if (status == FeedStatus.Loading) status = if (arrived) FeedStatus.Idle else FeedStatus.Failed
        }
    }

    fun loadMore() {
        if (status != FeedStatus.Idle && status != FeedStatus.NoMore) return
        status = FeedStatus.LoadingMore
        val before = count()
        webView?.callReader("more()")
        job = scope.launch {
            val arrived = waitFor(MORE_TIMEOUT_MS) { count() > before }
            if (arrived) delay(SETTLE_MS)
            if (status == FeedStatus.LoadingMore) status = if (arrived) FeedStatus.Idle else FeedStatus.NoMore
        }
    }

    fun diagnose(onResult: (String) -> Unit) {
        val page = webView ?: return onResult("nothing searched")
        page.callReader("diagnose()") { onResult("search: $kind, status: $status, found: ${found.size}, posts: ${posts.size}\n$it") }
    }

    fun destroy() {
        scope.cancel()
        webView?.discard()
    }

    private fun count() = found.size + posts.size

    private fun receivePosts(incoming: List<FeedPost>) {
        val merged = LinkedHashMap<String, FeedPost>()
        posts.forEach { merged[it.id] = it }
        incoming.forEach { merged[it.id] = it }
        posts = merged.values.toList()
    }

    private suspend fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        var waited = 0L
        while (!condition()) {
            if (waited >= timeoutMs) return false
            delay(STEP_MS)
            waited += STEP_MS
        }
        return true
    }
}
