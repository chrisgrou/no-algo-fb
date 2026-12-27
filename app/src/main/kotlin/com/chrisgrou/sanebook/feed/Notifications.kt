package com.chrisgrou.sanebook.feed

import android.content.Context
import android.net.Uri
import android.util.Base64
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

const val NOTIFICATIONS_URL = "$FACEBOOK_ORIGIN/notifications"
private const val LOAD_TIMEOUT_MS = 20_000L
private const val OLDER_TIMEOUT_MS = 8_000L
private const val STEP_MS = 250L

@Immutable
data class FacebookNotification(
    val id: String,
    val text: String,
    val url: String,
    val picture: String?,
    /** 0 when Facebook didn't say. */
    val timeSeconds: Long,
    val unread: Boolean,
)

fun parseNotifications(json: String): List<FacebookNotification> {
    val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        runCatching {
            val item = array.getJSONObject(index)
            item.optInt("order") to FacebookNotification(
                id = item.getString("id"),
                text = item.getString("text"),
                url = item.getString("url"),
                picture = item.text("picture"),
                timeSeconds = item.optLong("time", 0L),
                unread = item.optBoolean("unread"),
            )
        }.getOrNull()
    }.sortedWith(compareByDescending<Pair<Int, FacebookNotification>> { it.second.timeSeconds }.thenBy { it.first })
        .map { it.second }
}

/** Reads the page of notifications out of sight, anew each time the list is opened. */
class NotificationsController(context: Context) {

    var items by mutableStateOf<List<FacebookNotification>>(emptyList())
        private set
    var status by mutableStateOf(FeedStatus.Loading)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    val webView = createPageReader(
        context,
        handleNotifications = {
            items = it
            if (it.isNotEmpty() && status != FeedStatus.LoadingMore) status = FeedStatus.Idle
        },
        handleLogin = {
            job?.cancel()
            status = FeedStatus.NeedsLogin
        },
    )

    fun load() {
        job?.cancel()
        webView.onResume()
        status = FeedStatus.Loading
        webView.loadUrl(NOTIFICATIONS_URL)
        job = scope.launch {
            var waited = 0L
            while (status == FeedStatus.Loading && waited < LOAD_TIMEOUT_MS) {
                delay(STEP_MS)
                waited += STEP_MS
            }
            if (status == FeedStatus.Loading) status = FeedStatus.Failed
        }
    }

    /** Ends with NoMore when nothing older came. */
    fun loadOlder() {
        if (status != FeedStatus.Idle) return
        status = FeedStatus.LoadingMore
        val before = items.size
        webView.callReader("olderNotifications()")
        job = scope.launch {
            var waited = 0L
            while (items.size <= before && waited < OLDER_TIMEOUT_MS) {
                delay(STEP_MS)
                waited += STEP_MS
            }
            if (status == FeedStatus.LoadingMore) {
                status = if (items.size > before) FeedStatus.Idle else FeedStatus.NoMore
            }
        }
    }

    fun rest() = webView.onPause()

    fun wake() = webView.onResume()

    fun diagnose(onResult: (String) -> Unit) = webView.callReader("diagnose()") {
        onResult("notifications: ${items.size}, status: $status\n$it")
    }

    fun destroy() {
        scope.cancel()
        webView.discard()
    }
}

/** A post known only by its address, and the comment in it that was meant. */
data class PostAddress(
    val post: FeedPost,
    val commentId: String?,
    /** The top-level comment, when [commentId] is a reply under it. */
    val threadId: String?,
)

/** Null for what isn't a post, a photo or a reel: profiles and the rest open as pages. */
fun postAt(url: String): PostAddress? {
    val uri = Uri.parse(url)
    val path = uri.pathSegments
    // A mention in a group's comment comes as "/groups/<group>/?post_id=<post>".
    val inGroup = uri.getQueryParameter("post_id")?.takeIf { path.size == 2 && path[0] == "groups" }
    val at = path.indexOfLast { it == "posts" || it == "permalink" }
    val key = when {
        inGroup != null -> inGroup
        at >= 0 && at < path.lastIndex -> path.last()
        // A photo has comments of its own, apart from its post's.
        path.lastOrNull() == "photo" || path.lastOrNull() == "photo.php" -> uri.getQueryParameter("fbid")
        path.size == 2 && path[0] == "reel" -> path[1].takeIf { id -> id.all(Char::isDigit) }
        path.lastOrNull() == "permalink.php" || path.lastOrNull() == "story.php" -> uri.getQueryParameter("story_fbid")
        else -> null
    } ?: return null
    val post = FeedPost(
        id = key,
        body = PostBody(null, null, null, "", emptyList(), null),
        group = null,
        groupPicture = null,
        groupUrl = null,
        timeSeconds = 0L,
        url = if (inGroup != null) groupPostUrl(uri, path[1], inGroup) else url,
        target = key.takeIf { it.startsWith("pfbid") },
        myReaction = null,
        comments = null,
        shared = null,
    )
    val thread = numberOf(uri.getQueryParameter("comment_id"))
    val reply = numberOf(uri.getQueryParameter("reply_comment_id"))
    return PostAddress(post, reply ?: thread, thread)
}

private fun groupPostUrl(uri: Uri, group: String, post: String): String {
    val address = Uri.parse("$FACEBOOK_ORIGIN/groups/$group/posts/$post/").buildUpon()
    listOf("comment_id", "reply_comment_id", "notif_id", "notif_t").forEach { name ->
        uri.getQueryParameter(name)?.let { address.appendQueryParameter(name, it) }
    }
    return address.build().toString()
}

/** Comments go by a number, which links give as it is or encoded as "comment:<post>_<number>". */
private fun numberOf(reference: String?): String? {
    if (reference == null || reference.all { it.isDigit() }) return reference
    return runCatching { String(Base64.decode(reference, Base64.DEFAULT)) }.getOrNull()
        ?.substringAfterLast('_', "")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
}
