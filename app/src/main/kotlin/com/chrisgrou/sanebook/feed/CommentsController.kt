package com.chrisgrou.sanebook.feed

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val FIRST_TIMEOUT_MS = 30_000L
// When the feed said there are none, it is nearly always right.
private const val NONE_EXPECTED_TIMEOUT_MS = 10_000L
private const val MORE_TIMEOUT_MS = 8_000L
private const val NUDGE_EVERY_MS = 3_000L
private const val POLL_MS = 200L
private const val SETTLE_MS = 1_000L
private const val ORDER_ATTEMPTS = 6

/**
 * Loads one post's own page out of sight and holds the comments read from it. Exists from
 * the moment the post is opened until the user goes back to the feed. Main thread only.
 */
class CommentsController(context: Context, val post: FeedPost) {

    var rows by mutableStateOf<List<CommentRow>>(emptyList())
        private set
    var status by mutableStateOf(FeedStatus.Loading)
        private set
    var sort by mutableStateOf(CommentSort.Top)
        private set

    /** Top-level comments whose replies are on their way, and those where none came. */
    var loadingReplies by mutableStateOf<Set<String>>(emptySet())
        private set
    var failedReplies by mutableStateOf<Set<String>>(emptySet())
        private set

    val listState = LazyListState()
    val webView = createPageReader(context, handleComments = ::receive, handleLogin = ::loginNeeded)

    private val comments = LinkedHashMap<String, PostComment>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    init {
        load()
    }

    fun load() {
        job?.cancel()
        val url = post.url
        if (url == null) {
            status = FeedStatus.Failed
            return
        }
        status = FeedStatus.Loading
        webView.loadUrl(url)
        job = scope.launch {
            val timeout = if (post.comments == 0) NONE_EXPECTED_TIMEOUT_MS else FIRST_TIMEOUT_MS
            val arrived = withTimeoutOrNull(timeout) {
                // Some pages only fetch comments once they come into view.
                while (withTimeoutOrNull(NUDGE_EVERY_MS) { while (comments.isEmpty()) delay(POLL_MS) } == null) {
                    webView.callReader("moreComments()")
                }
            } != null
            if (arrived) {
                status = FeedStatus.LoadingMore
                applySort()
                status = FeedStatus.Idle
            } else {
                status = if (post.comments == 0) FeedStatus.NoMore else FeedStatus.Failed
            }
        }
    }

    fun loadMore() {
        if (status != FeedStatus.Idle && status != FeedStatus.NoMore) return
        status = FeedStatus.LoadingMore
        job = scope.launch { status = if (requestMore()) FeedStatus.Idle else FeedStatus.NoMore }
    }

    fun changeSort(newSort: CommentSort) {
        if (sort == newSort) return
        sort = newSort
        rows = arrange(comments.values, sort)
        scope.launch { if (listState.firstVisibleItemIndex > 1) listState.scrollToItem(1) }
        // Still on its first load: that applies the new sort itself when it gets there.
        if (comments.isEmpty()) return
        job?.cancel()
        status = FeedStatus.LoadingMore
        job = scope.launch {
            applySort()
            status = FeedStatus.Idle
        }
    }

    fun loadReplies(commentId: String) {
        if (commentId in loadingReplies) return
        loadingReplies = loadingReplies + commentId
        failedReplies = failedReplies - commentId
        scope.launch {
            val before = comments.size
            webView.callReader("replies('$commentId')")
            if (waitForMoreThan(before)) delay(SETTLE_MS) else failedReplies = failedReplies + commentId
            loadingReplies = loadingReplies - commentId
        }
    }

    fun diagnose(onResult: (String) -> Unit) = webView.callReader("diagnose()") {
        onResult("post: ${post.url}\nstatus: $status, sort: $sort, comments: ${comments.size} of ${post.comments}\n$it")
    }

    fun destroy() {
        scope.cancel()
        webView.discard()
    }

    /** Asks the page for the matching order. The switch sits in a menu, so it takes a few
     *  goes: one to open and pick, one to see that it took. Short discussions have none. */
    private suspend fun applySort() {
        repeat(ORDER_ATTEMPTS) {
            if (ask("order('${sort.readerName}')") == "done") {
                delay(SETTLE_MS)
                return
            }
            delay(SETTLE_MS)
        }
    }

    private suspend fun requestMore(): Boolean {
        val before = comments.size
        webView.callReader("moreComments()")
        val arrived = waitForMoreThan(before)
        if (arrived) delay(SETTLE_MS)
        return arrived
    }

    private suspend fun waitForMoreThan(count: Int): Boolean = withTimeoutOrNull(MORE_TIMEOUT_MS) {
        while (comments.size <= count) delay(POLL_MS)
    } != null

    private suspend fun ask(call: String): String = suspendCancellableCoroutine { continuation ->
        webView.callReader(call) { if (continuation.isActive) continuation.resume(it) }
    }

    private fun receive(incoming: List<PostComment>) {
        if (incoming.isEmpty()) return
        incoming.forEach { comments[it.id] = it }
        rows = arrange(comments.values, sort)
        // Slow connection: they turned up after the wait had already given up.
        if (status == FeedStatus.Failed) status = FeedStatus.Idle
    }

    private fun loginNeeded() {
        job?.cancel()
        status = FeedStatus.NeedsLogin
    }
}
