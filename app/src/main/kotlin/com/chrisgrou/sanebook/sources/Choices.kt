package com.chrisgrou.sanebook.sources

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.chrisgrou.sanebook.feed.FeedPost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private const val DAY_MS = 24L * 60 * 60 * 1000

/** Not a date: until the user says otherwise. */
const val FOREVER = Long.MAX_VALUE

enum class MuteFor(val label: String, private val days: Int?) {
    Day("Για σήμερα", 1),
    Week("Για μία εβδομάδα", 7),
    Month("Για έναν μήνα", 30),
    Always("Μέχρι να το αλλάξω", null),
    ;

    fun until(now: Long): Long = if (days == null) FOREVER else now + days * DAY_MS
}

/** Someone's posts left out of one group. */
@Immutable
data class MutedAuthor(val group: String, val author: String)

/** What the user would rather not see, whatever the list of sources says. Kept on the
 *  phone only; Facebook is told nothing. */
@Immutable
data class Unwanted(
    /** Source to the time it is muted until. */
    val muted: Map<String, Long> = emptyMap(),
    val authors: Set<MutedAuthor> = emptySet(),
    val posts: Set<String> = emptySet(),
) {
    fun covers(post: FeedPost, now: Long): Boolean =
        post.id in posts ||
            (muted[post.source] ?: 0L) > now ||
            (post.group != null && MutedAuthor(post.source, post.body.author.orEmpty()) in authors)
}

/** Null where there is nobody to choose, as in the screenshot tests. */
val LocalChoices = staticCompositionLocalOf<Choices?> { null }

/** The choices of a post's menu, each of which can be taken back for a moment. */
class Choices(
    private val store: SourcesViewModel,
    val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    val savedIds: StateFlow<Set<String>> = store.savedIds

    fun hide(post: FeedPost) {
        store.setHidden(post.id, true)
        offerUndo("Το ποστ κρύφτηκε") { store.setHidden(post.id, false) }
    }

    fun mute(source: String, length: MuteFor) {
        store.setMuted(source, length.until(System.currentTimeMillis()))
        offerUndo("Σε σίγαση: $source") { store.setMuted(source, null) }
    }

    fun muteAuthor(group: String, author: String) {
        store.setAuthorMuted(MutedAuthor(group, author), true)
        offerUndo("Χωρίς ποστ από $author") { store.setAuthorMuted(MutedAuthor(group, author), false) }
    }

    fun setSaved(post: FeedPost, saved: Boolean) {
        store.setSaved(post, saved)
        offerUndo(if (saved) "Το κράτησα για αργότερα" else "Βγήκε από τα «Για αργότερα»") { store.setSaved(post, !saved) }
    }

    private fun offerUndo(message: String, undo: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Αναίρεση", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }
}
