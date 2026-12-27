package com.chrisgrou.sanebook.feed

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private const val FIRST_TIMEOUT_MS = 30_000L
// When the feed said there are none, it is nearly always right.
private const val NONE_EXPECTED_TIMEOUT_MS = 10_000L
private const val MORE_TIMEOUT_MS = 8_000L
private const val NUDGE_EVERY_MS = 3_000L
private const val POLL_MS = 200L
private const val SETTLE_MS = 1_000L
private const val ORDER_ATTEMPTS = 6
private const val TOUCH_MS = 60L
private const val PROBE_MS = 2_500L
private const val ACTION_PAGE_TIMEOUT_MS = 25_000L
private const val ACTION_TIMEOUT_MS = 60_000L

/**
 * Loads one post's own page out of sight and holds the comments read from it. Exists from
 * the moment the post is opened until the user goes back to the feed. Main thread only.
 */
class CommentsController(context: Context, val post: FeedPost, initialSort: CommentSort = CommentSort.Top) {

    var rows by mutableStateOf<List<CommentRow>>(emptyList())
        private set
    var status by mutableStateOf(FeedStatus.Loading)
        private set
    var sort by mutableStateOf(initialSort)
        private set

    /** Top-level comments whose replies are on their way, and those where none came. */
    var loadingReplies by mutableStateOf<Set<String>>(emptySet())
        private set
    var failedReplies by mutableStateOf<Set<String>>(emptySet())
        private set

    /** What is being written under this post, and to whom; kept while the screen is. */
    var draft by mutableStateOf("")
    var replyTo by mutableStateOf<PostComment?>(null)
    var sending by mutableStateOf(false)
    var sendError by mutableStateOf<String?>(null)

    /** Actions on the page not yet over. */
    var pending by mutableStateOf(0)

    val listState = LazyListState()
    val webView = createPageReader(context, handleComments = ::receive, post = post, handleLogin = ::loginNeeded)

    private val comments = LinkedHashMap<String, PostComment>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private val acting = Mutex()

    // Few enough to open unasked. One at a time and only for comments that come on screen:
    // each is a request to Facebook, and a long discussion would fire dozens at once.
    private val repliesQueue = Channel<String>(Channel.UNLIMITED)
    private val autoLoaded = HashSet<String>()

    /** Changing the order makes the page start its list over; no point asking before that. */
    private var ordered = false

    init {
        load()
        scope.launch {
            for (id in repliesQueue) {
                while (!ordered) delay(POLL_MS)
                if (hiddenRepliesOf(id) > 0) fetchReplies(id)
            }
        }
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
        rows = arrange(ofPost(comments.values, post.id), sort)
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

    /** Called as a comment with only a few replies comes on screen. */
    fun autoLoadReplies(commentId: String) {
        if (autoLoaded.add(commentId)) repliesQueue.trySend(commentId)
    }

    fun loadReplies(commentId: String) {
        scope.launch { fetchReplies(commentId) }
    }

    private fun hiddenRepliesOf(commentId: String): Int =
        rows.find { it.comment.id == commentId }?.hiddenReplies ?: 0

    private suspend fun fetchReplies(commentId: String) {
        if (commentId in loadingReplies) return
        loadingReplies = loadingReplies + commentId
        failedReplies = failedReplies - commentId
        val before = hiddenRepliesOf(commentId)
        webView.callReader("replies('$commentId')")
        val arrived = withTimeoutOrNull(MORE_TIMEOUT_MS) {
            while (hiddenRepliesOf(commentId) >= before) delay(POLL_MS)
        } != null
        if (!arrived) failedReplies = failedReplies + commentId
        loadingReplies = loadingReplies - commentId
    }

    /** Runs one of feed_reader.js's actions, one at a time, and says how it ended. */
    suspend fun perform(call: String): String = acting.withLock {
        // The page first, and not while its comment order is being switched.
        withTimeoutOrNull(ACTION_PAGE_TIMEOUT_MS) {
            while (status == FeedStatus.Loading || !ordered && comments.isNotEmpty()) delay(POLL_MS)
        }
        if (status == FeedStatus.NeedsLogin) return@withLock "failed:login"
        val started = ask(call)
        if (started != "started") return@withLock "failed:$started"
        var state = "working"
        withTimeoutOrNull(ACTION_TIMEOUT_MS) {
            while (state == "working" || state.startsWith("tap:")) {
                delay(POLL_MS)
                state = ask("state()")
                if (state.startsWith("tap:")) touch(state)
            }
        }
        state
    }

    /** A finger's touch on the page, at "tap:<share of width>:<share of height>": for the
     *  controls that take no notice of a press made by script. */
    private suspend fun touch(at: String) {
        val (x, y) = at.removePrefix("tap:").split(":").map { it.toFloat() }
        val down = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { step ->
            val event = MotionEvent.obtain(
                down,
                SystemClock.uptimeMillis(),
                step,
                x * webView.width,
                y * webView.height,
                0,
            )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            webView.dispatchTouchEvent(event)
            event.recycle()
            delay(TOUCH_MS)
        }
    }

    fun diagnose(onResult: (String) -> Unit) {
        scope.launch {
            // Gives the page's reaction row a chance to show itself, to be written down.
            ask("probe()")
            delay(PROBE_MS)
            webView.callReader("diagnose()") {
                onResult("post: ${post.url}\nstatus: $status, sort: $sort, comments: ${comments.size} of ${post.comments}\n$it")
            }
        }
    }

    fun destroy() {
        scope.cancel()
        webView.discard()
    }

    /** Asks the page for the matching order. The switch sits in a menu, so it takes a few
     *  goes: one to open and pick, one to see that it took. Short discussions have none. */
    private suspend fun applySort() {
        ordered = false
        try {
            switchOrder()
        } finally {
            ordered = true
        }
    }

    private suspend fun switchOrder() {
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
        rows = arrange(ofPost(comments.values, post.id), sort)
        // Slow connection: they turned up after the wait had already given up.
        if (status == FeedStatus.Failed) status = FeedStatus.Idle
    }

    private fun loginNeeded() {
        job?.cancel()
        status = FeedStatus.NeedsLogin
    }
}
