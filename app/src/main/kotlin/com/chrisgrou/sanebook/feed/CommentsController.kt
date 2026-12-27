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
import org.json.JSONObject

private const val FIRST_TIMEOUT_MS = 30_000L
// When the feed said there are none, it is nearly always right.
private const val NONE_EXPECTED_TIMEOUT_MS = 10_000L
private const val MORE_TIMEOUT_MS = 8_000L
private const val NUDGE_EVERY_MS = 3_000L
private const val POLL_MS = 200L
private const val SETTLE_MS = 1_000L
private const val ORDER_ATTEMPTS = 6
private const val WANTED_ATTEMPTS = 5
private const val TOUCH_MS = 60L
private const val SENT_SHOWS_MS = 7_500L
private const val PROBE_MS = 2_500L
private const val ACTION_PAGE_TIMEOUT_MS = 25_000L
private const val ACTION_TIMEOUT_MS = 60_000L
private const val PHOTO_TIMEOUT_MS = 120_000L
private const val PHOTO_PIECE = 200_000
private const val TYPING_PAUSE_MS = 400L
// The names of the previous letters stay on the page until then.
private const val NAMES_CHANGE_MS = 1_200L
private const val NAMES_POLLS = 14
private const val LOOK_EVERY_MS = 600L
private const val BOX_TIMEOUT_MS = 20_000L

/**
 * Loads one post's own page out of sight and holds the comments read from it. Exists from
 * the moment the post is opened until the user goes back to the feed. Main thread only.
 */
class CommentsController(
    context: Context,
    initialPost: FeedPost,
    initialSort: CommentSort = CommentSort.Top,
    /** The comment the post was opened for: it comes first, under the post. */
    val wantedComment: String? = null,
    /** The one it answers, if it is a reply. */
    private val wantedThread: String? = null,
) {

    /** As the feed had it, then as its own page does. */
    var post by mutableStateOf(initialPost)
        private set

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

    /** Where the cursor goes when [draft] was changed by something other than typing. */
    var caret by mutableStateOf<Int?>(null)
        private set

    /** Names picked for the draft, a photo or GIF to go with it. */
    var mentions by mutableStateOf<List<Mention>>(emptyList())
        private set
    var attachment by mutableStateOf<Attachment?>(null)

    /** For the "@" being typed. */
    var suggestions by mutableStateOf<List<NameSuggestion>>(emptyList())
        private set
    private var lookedFor: String? = null
    private var lookJob: Job? = null

    /** Facebook's GIFs for what is searched; null while they aren't being chosen from. */
    var gifs by mutableStateOf<List<Gif>?>(null)
        private set
    var gifQuery by mutableStateOf("")
        private set
    private var gifJob: Job? = null

    /** What the post's page takes in a comment: "photo", "gif". Null until it said. */
    var offers by mutableStateOf<Set<String>?>(null)
        private set

    /** The page is in use for the above, so it must be drawn. */
    val looking: Boolean get() = gifs != null || suggesting
    private var suggesting by mutableStateOf(false)

    var replyTo by mutableStateOf<PostComment?>(null)
        private set

    /** The user's own comment being changed; [draft] is then its new text. */
    var editing by mutableStateOf<PostComment?>(null)
        private set
    private var draftBefore = ""
    private var mentionsBefore = emptyList<Mention>()
    var sending by mutableStateOf(false)
    var sendError by mutableStateOf<String?>(null)

    /** Actions on the page not yet over. */
    var pending by mutableStateOf(0)

    val listState = LazyListState()
    val webView = createPageReader(context, ::receivePost, ::receive, post = initialPost, handleLogin = ::loginNeeded)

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
    private var replaceOnNextBatch = false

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
        // What is there stays up until the page brings its comments again.
        replaceOnNextBatch = comments.isNotEmpty()
        ordered = false
        webView.loadUrl(url)
        scope.launch {
            withTimeoutOrNull(BOX_TIMEOUT_MS) {
                var said = ""
                while (!said.startsWith("box")) {
                    delay(LOOK_EVERY_MS * 2)
                    said = ask("offers()")
                }
                offers = said.split(' ').toSet()
            }
        }
        job = scope.launch {
            val timeout = if (post.comments == 0) NONE_EXPECTED_TIMEOUT_MS else FIRST_TIMEOUT_MS
            val arrived = withTimeoutOrNull(timeout) {
                // Some pages only fetch comments once they come into view.
                while (withTimeoutOrNull(NUDGE_EVERY_MS) { while (comments.isEmpty() || replaceOnNextBatch) delay(POLL_MS) } == null) {
                    webView.callReader("moreComments()")
                }
            } != null
            if (arrived) {
                status = FeedStatus.LoadingMore
                applySort()
                findWanted()
                status = FeedStatus.Idle
            } else {
                status = if (post.comments == 0) FeedStatus.NoMore else FeedStatus.Failed
            }
        }
    }

    /** Facebook puts it near the top of a page opened by its link, but not surely among
     *  the first to come, and a reply stays folded under what it answers. */
    private suspend fun findWanted() {
        val wanted = wantedComment ?: return
        repeat(WANTED_ATTEMPTS) {
            if (wanted in comments) return
            if (wantedThread != null && wantedThread != wanted && wantedThread in comments) {
                webView.callReader("replies('$wantedThread')")
                delay(NUDGE_EVERY_MS)
            } else if (!requestMore()) {
                return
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
        rows = arrange(ofPost(comments.values, post.id), sort, wantedComment)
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

    /** Called with the text before the cursor as it is written. */
    fun lookUpName(beforeCursor: String) {
        val query = if (editing == null && !sending) nameBeingTyped(beforeCursor) else null
        if (query == lookedFor) return
        lookedFor = query
        lookJob?.cancel()
        if (query == null) {
            suggestions = emptyList()
            if (suggesting) webView.callReader("endSuggesting()")
            suggesting = false
            return
        }
        // These are known here already, and are who one mostly means.
        val near = matching(people(), query)
        suggestions = near
        if (!enoughToAsk(query)) return
        lookJob = scope.launch {
            delay(TYPING_PAUSE_MS)
            suggesting = true
            if (!untilOk("suggest(${JSONObject.quote(query)})")) return@launch
            delay(NAMES_CHANGE_MS)
            repeat(NAMES_POLLS) {
                val offered = parseNames(ask("suggestions()"))
                suggestions = near + offered.filter { other -> near.none { it.name == other.name } }
                delay(LOOK_EVERY_MS)
            }
        }
    }

    /** Who is answered, then the thread they are in, the post's author and everyone else. */
    private fun people(): List<NameSuggestion> {
        val answered = replyTo
        val thread = answered?.let { it.parentId ?: it.id }
        fun PostBody.person(detail: String) =
            // Someone anonymous has no page, and can't be named.
            if (author == null || authorUrl == null) null else NameSuggestion(author, detail, authorPicture, near = true)
        return buildList {
            answered?.takeIf { !it.mine }?.let { add(it.body.person("Απαντάς σε αυτό το σχόλιο")) }
            val (here, elsewhere) = comments.values.filter { !it.mine }.partition { thread != null && (it.id == thread || it.parentId == thread) }
            here.forEach { add(it.body.person("Στην ίδια συζήτηση")) }
            add(post.body.person("Έγραψε το ποστ"))
            elsewhere.forEach { add(it.body.person("Στα σχόλια")) }
        }.filterNotNull().distinctBy { it.name to it.picture }
    }

    /** Puts a name in the place of the "@" and letters that end at [cursor]. */
    fun pickName(picked: NameSuggestion, cursor: Int) {
        val query = lookedFor ?: return
        val start = draft.lastIndexOf('@', (cursor - 1).coerceAtLeast(0))
        if (start < 0) return
        val after = draft.substring(cursor.coerceIn(start, draft.length))
        mentions = mentions + if (picked.near) {
            Mention(picked.name, picked.name, "", near = true, picture = picked.picture)
        } else {
            Mention(picked.name, query, picked.detail)
        }
        draft = draft.substring(0, start) + picked.name + " " + after.removePrefix(" ")
        caret = start + picked.name.length + 1
        lookUpName("")
    }

    fun typed(text: String) {
        draft = text
        caret = null
        if (text.isEmpty()) mentions = emptyList()
    }

    /** Opens Facebook's own GIFs, or searches in them once open. */
    fun searchGifs(query: String) {
        val first = gifs == null
        if (first) gifs = emptyList()
        gifQuery = query
        gifJob?.cancel()
        gifJob = scope.launch {
            if (!first) delay(TYPING_PAUSE_MS)
            untilOk("gifs(${JSONObject.quote(query)})")
            while (true) {
                delay(LOOK_EVERY_MS)
                parseGifs(ask("gifList()")).let { if (it.isNotEmpty()) gifs = it }
            }
        }
    }

    fun moreGifs() = webView.callReader("moreGifs()")

    fun closeGifs() {
        gifJob?.cancel()
        if (gifs != null) webView.callReader("closeGifs()")
        gifs = null
        gifQuery = ""
    }

    /** The page has a box to write in only some time after it opened. */
    private suspend fun untilOk(call: String): Boolean = withTimeoutOrNull(BOX_TIMEOUT_MS) {
        while (ask(call) != "ok") delay(LOOK_EVERY_MS)
    } != null

    /** Before the page is needed for sending. */
    private fun stopLooking() {
        lookJob?.cancel()
        gifJob?.cancel()
        lookedFor = null
        suggestions = emptyList()
        suggesting = false
        gifs = null
    }

    /** Once the comment is out. */
    fun clearWritten() {
        typed("")
        attachment = null
        answer(null)
    }

    private suspend fun handOver(photo: String) {
        photo.chunked(PHOTO_PIECE).forEachIndexed { index, piece -> ask("photoPart('$piece', ${index == 0})") }
    }

    /** Runs one of feed_reader.js's actions, one at a time, and says how it ended. [photo]
     *  is handed to the page first. */
    suspend fun perform(call: String, photo: String? = null): String = acting.withLock {
        stopLooking()
        // The page first, and not while its comment order is being switched.
        withTimeoutOrNull(ACTION_PAGE_TIMEOUT_MS) {
            while (status == FeedStatus.Loading || !ordered && comments.isNotEmpty()) delay(POLL_MS)
        }
        if (status == FeedStatus.NeedsLogin) return@withLock "failed:login"
        if (photo != null) handOver(photo)
        val started = ask(call)
        if (started != "started") return@withLock "failed:$started"
        var state = "working"
        withTimeoutOrNull(if (photo == null) ACTION_TIMEOUT_MS else PHOTO_TIMEOUT_MS) {
            while (state == "working" || state.startsWith("tap:")) {
                delay(POLL_MS)
                state = ask("state()")
                if (state.startsWith("tap:")) touch(state)
            }
        }
        state
    }

    /** The steps the page went through, lost once it loads again. */
    suspend fun record(): String = ask("record()")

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
        if (replaceOnNextBatch) {
            replaceOnNextBatch = false
            comments.clear()
            autoLoaded.clear()
            failedReplies = emptySet()
        }
        incoming.forEach { comments[it.id] = it }
        rows = arrange(ofPost(comments.values, post.id), sort, wantedComment)
        // Slow connection: they turned up after the wait had already given up.
        if (status == FeedStatus.Failed) status = FeedStatus.Idle
    }

    private fun receivePost(incoming: List<FeedPost>) {
        // Opened by its address alone: everything about it comes from here.
        if (post.body.author == null) {
            val found = incoming.firstOrNull() ?: return
            post = found.copy(url = found.url ?: post.url)
            rows = arrange(ofPost(comments.values, post.id), sort, wantedComment)
            return
        }
        val fresh = incoming.find { it.id == post.id } ?: return
        val hasBody = fresh.body.text.isNotBlank() || fresh.body.media.isNotEmpty()
        post = post.copy(
            body = if (hasBody) {
                fresh.body.copy(
                    authorPicture = fresh.body.authorPicture ?: post.body.authorPicture,
                    authorUrl = fresh.body.authorUrl ?: post.body.authorUrl,
                )
            } else {
                post.body
            },
            myReaction = if (fresh.reactionKnown) fresh.myReaction else post.myReaction,
            comments = fresh.comments ?: post.comments,
        )
    }

    fun answer(comment: PostComment?) {
        stopEditing()
        if (!hasDraft) typed("")
        replyTo = comment
        // As Facebook does in a thread, where it isn't clear otherwise who is meant.
        if (comment?.parentId == null || comment.mine || draft.isNotBlank()) return
        val body = comment.body
        if (body.author == null || body.authorUrl == null) return
        mentions = listOf(Mention(body.author, body.author, "", near = true, picture = body.authorPicture))
        draft = body.author + " "
    }

    /** Something was written besides the name an answer starts with. */
    val hasDraft: Boolean get() = draft.isNotBlank() && draft.trim() != mentions.singleOrNull()?.name

    fun startEditing(comment: PostComment) {
        stopEditing()
        replyTo = null
        draftBefore = draft
        mentionsBefore = mentions
        editing = comment
        draft = comment.body.text
        mentions = comment.body.tags().map { Mention(it, it, "") }
        caret = null
    }

    /** Back to whatever was being written before. */
    fun stopEditing() {
        if (editing == null) return
        editing = null
        sendError = null
        draft = draftBefore
        mentions = mentionsBefore
        mentionsBefore = emptyList()
        caret = null
        draftBefore = ""
    }

    /** Shows a changed comment at once; the page doesn't send it again. */
    fun showEdited(id: String, text: String, tags: List<IntRange>) {
        val old = comments[id] ?: return
        val links = tags.mapNotNull { range ->
            old.body.textLinks.firstOrNull { old.body.text.substring(it.start, it.end) == text.substring(range) }
                ?.copy(start = range.first, end = range.last + 1)
        }
        comments[id] = old.copy(body = old.body.copy(text = text, textLinks = links))
        rows = arrange(ofPost(comments.values, post.id), sort, wantedComment)
    }

    /**
     * Called once a comment was sent: counts it, and has the page loaded anew in case it
     * doesn't bring the comment by itself.
     */
    fun expectSent(text: String, before: Set<String>, reload: () -> Unit) {
        post = post.copy(comments = (post.comments ?: 0) + 1)
        val wanted = text.filterNot { it.isWhitespace() }
        scope.launch {
            delay(SENT_SHOWS_MS)
            val shown = comments.values.any {
                it.mine && if (wanted.isEmpty()) {
                    it.id !in before && it.body.media.isNotEmpty()
                } else {
                    it.body.text.filterNot { char -> char.isWhitespace() }.endsWith(wanted)
                }
            }
            if (!shown) reload()
        }
    }

    /** Takes a deleted comment away, with the replies that went with it. */
    fun showDeleted(id: String) {
        val before = comments.size
        var gone = setOf(id)
        while (gone.isNotEmpty()) {
            gone.forEach { comments.remove(it) }
            gone = comments.values.filter { it.parentId in gone }.mapTo(HashSet()) { it.id }
        }
        rows = arrange(ofPost(comments.values, post.id), sort, wantedComment)
        post = post.copy(comments = post.comments?.let { (it - (before - comments.size)).coerceAtLeast(0) })
    }

    /** Everything a reload brings anew. */
    fun ids(): Set<String> = comments.keys + post.id

    private fun loginNeeded() {
        job?.cancel()
        status = FeedStatus.NeedsLogin
    }
}
