package com.chrisgrou.sanebook.feed

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

private const val NONE = -1
private const val MAX_FAILURES = 4
private const val MAX_HISTORY = 8

/** Null where nothing can be done with a post, as in the screenshot tests. */
val LocalInteractions = staticCompositionLocalOf<Interactions?> { null }

/**
 * Reacting and writing. Both happen by pressing Facebook's own buttons on the post's page
 * out of sight (feed_reader.js), so they take seconds and can fail. A reaction shows at
 * once and is taken back if Facebook didn't accept it; a comment stays typed until it did.
 */
class Interactions(private val context: Context) {

    /** Show Facebook's reactions as the phone's emoji instead of our own icons. */
    var emoji by mutableStateOf(false)

    /** Which side "like" is on in the row of reactions: under the holding thumb. */
    var rightHanded by mutableStateOf(true)

    /** Pages that must stay laid out, behind what is on screen, until their action is over. */
    val sessions = mutableStateListOf<CommentsController>()

    /** What the page looked like the last few times something failed, for the diagnostics. */
    val failures = ArrayDeque<String>()

    /** The last few actions, successful ones too, step by step. */
    val history = ArrayDeque<String>()

    /** Comments on their way out, shown faded. */
    var deleting by mutableStateOf<Set<String>>(emptySet())
        private set

    private var running = 0
    private var onIdle: (() -> Unit)? = null
    private val reactions = mutableStateMapOf<String, Int>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The user's reaction, including one just given. */
    fun reactionTo(id: String, loaded: Int?): Int? = (reactions[id] ?: loaded)?.takeIf { it != NONE }

    /** [reaction] null takes it back. [comment] null means the post itself. [open] is the
     *  post's own screen, whose page is already there. */
    fun react(post: FeedPost, comment: PostComment?, reaction: Int?, open: CommentsController? = null) {
        val id = comment?.id ?: post.id
        val before = reactions[id]
        reactions[id] = reaction ?: NONE
        // A page of its own where there is none to use: from the feed.
        val controller = open ?: CommentsController(context, post).also { sessions += it }
        val key = comment?.let { JSONObject.quote(it.id) } ?: "null"
        run(controller, "react($key, ${reaction ?: NONE})", temporary = open == null) { result ->
            if (result != "done") {
                if (before == null) reactions.remove(id) else reactions[id] = before
                tell(result)
            }
        }
    }

    /** Sends what is in [controller]'s box and with it, as a reply if one was chosen there. */
    fun send(controller: CommentsController) {
        val text = controller.draft.trim()
        val attachment = controller.attachment.takeIf { controller.editing == null }
        if (text.isEmpty() && attachment == null || controller.sending) return
        controller.sending = true
        controller.sendError = null
        val edited = controller.editing
        if (edited != null) {
            val was = JSONObject.quote(edited.body.text)
            val tags = mentionRanges(text, controller.mentions)
            val names = JSONArray(tags.map { it.second.name })
            val call = "edit(${JSONObject.quote(edited.id)}, $was, ${JSONObject.quote(text)}, $names)"
            run(controller, call, temporary = false) { result ->
                controller.sending = false
                if (result == "done") {
                    controller.showEdited(edited.id, text, tags.map { it.first })
                    controller.stopEditing()
                } else {
                    controller.sendError = explain(result)
                    if (controller in sessions) tell(result)
                }
            }
            return
        }
        val key = controller.replyTo?.let { JSONObject.quote(it.id) } ?: "null"
        val before = controller.ids()
        if (attachment is Attachment.Animated) {
            val gif = attachment.gif
            val call = "sendGif($key, ${JSONObject.quote(attachment.query)}, ${JSONObject.quote(gif.src)}, ${JSONObject.quote(gif.label)})"
            run(controller, call, temporary = false) { result ->
                controller.sending = false
                if (result == "done") {
                    // The text wasn't part of it.
                    controller.attachment = null
                    controller.expectSent("", before) { refresh(controller) }
                    if (!controller.hasDraft) controller.answer(null)
                } else {
                    controller.sendError = explain(result)
                    if (controller in sessions) tell(result)
                }
            }
            return
        }
        val photo = attachment as? Attachment.Photo
        val call = "write($key, ${partsOf(text, controller.mentions)}, ${photo != null})"
        run(controller, call, temporary = false, photo = photo) { result ->
            controller.sending = false
            if (result == "done") {
                controller.clearWritten()
                // A photo doesn't come by itself with what the page shows at once.
                controller.expectSent(if (photo == null) text else "", before) { refresh(controller) }
            } else {
                controller.sendError = explain(result)
                // Said beside the text, unless its screen is gone.
                if (controller in sessions) tell(result)
                // It may still hang on the page's form, and would go out with the next one.
                else if (photo != null) refresh(controller)
            }
        }
    }

    /** Deletes one of the user's own comments; it goes from the list once Facebook has done it. */
    fun delete(controller: CommentsController, comment: PostComment) {
        if (comment.id in deleting) return
        deleting += comment.id
        run(controller, "remove(${JSONObject.quote(comment.id)})", temporary = false) { result ->
            deleting -= comment.id
            if (result == "done") controller.showDeleted(comment.id) else tell(result)
        }
    }

    /** Loads a post's page anew; what it says then counts, not what was pressed here. */
    fun refresh(controller: CommentsController) {
        if (controller.pending > 0) return
        controller.ids().forEach { reactions.remove(it) }
        controller.load()
    }

    /** Runs [then] once no page is busy: at once, or when the last action is over. Null
     *  forgets about it. Stopping the pages in the middle was seen to lose a reaction. */
    fun whenIdle(then: (() -> Unit)?) {
        if (running == 0) then?.invoke() else onIdle = then
        if (then == null) onIdle = null
    }

    /** For a post's screen that is being left: its page stays until it has nothing to do. */
    fun release(controller: CommentsController) {
        if (controller.pending > 0) sessions += controller else controller.destroy()
    }

    fun destroy() {
        scope.cancel()
        sessions.forEach { it.destroy() }
        sessions.clear()
    }

    private fun run(controller: CommentsController, call: String, temporary: Boolean, photo: Attachment.Photo? = null, then: (String) -> Unit) {
        controller.pending++
        running++
        scope.launch {
            val picture = photo?.let { photoForUpload(context, it.uri) }
            val result = if (photo != null && picture == null) "failed:unreadable" else controller.perform(call, picture)
            history.addLast("${call.substringBefore('(')}: $result, ${controller.post.url}\n${controller.record()}")
            if (history.size > MAX_HISTORY) history.removeFirst()
            if (result != "done") {
                val failure = "action: ${call.substringBefore('(')}, result: $result\n" +
                    suspendCancellableCoroutine { continuation ->
                        controller.diagnose { if (continuation.isActive) continuation.resume(it) }
                    }
                failures.addLast(failure)
                if (failures.size > MAX_FAILURES) failures.removeFirst()
            }
            controller.pending--
            running--
            if (running == 0) {
                onIdle?.invoke()
                onIdle = null
            }
            then(result)
            // Either made for this, or left by its screen while it was busy.
            if (controller.pending == 0 && (temporary || controller in sessions)) {
                sessions.remove(controller)
                controller.destroy()
            }
        }
    }

    private fun explain(result: String) = when (result) {
        "unconfirmed" -> "Δεν ήρθε επιβεβαίωση. Έλεγξε στο Facebook πριν ξαναδοκιμάσεις."
        "failed:button", "failed:box" ->
            "Δεν βρήκα με σιγουριά πού να πατήσω, δεν έγινε τίποτα."
        "failed:menu", "failed:dialog" -> "Δεν βρήκα την επιλογή στη σελίδα, δεν έγινε τίποτα."
        "failed:picker" -> "Δεν άνοιξαν οι αντιδράσεις στη σελίδα."
        "failed:typing" -> "Το κείμενο δεν γράφτηκε στη σελίδα."
        "failed:mention" -> "Το Facebook δεν πρότεινε αυτό το άτομο για @, οπότε δεν στάλθηκε τίποτα. Αν αλλάξεις ένα γράμμα στο όνομα, στέλνεται ως απλό κείμενο."
        "failed:tag" -> "Το όνομα δεν έμεινε ως tag στη σελίδα και θα φαινόταν σαν απλό κείμενο, οπότε δεν στάλθηκε τίποτα."
        "failed:photo" -> "Η φωτογραφία δεν ανέβηκε, οπότε δεν στάλθηκε τίποτα."
        "failed:nophoto" -> "Εδώ δεν γίνονται δεκτές φωτογραφίες, δεν στάλθηκε τίποτα."
        "failed:unreadable" -> "Η φωτογραφία δεν διαβάστηκε από το κινητό."
        "failed:gif", "failed:nogif" -> "Το GIF δεν βρέθηκε στη σελίδα, δεν στάλθηκε τίποτα."
        "failed:refused" -> "Το Facebook δεν το δέχτηκε."
        "failed:login" -> "Το Facebook ζητάει σύνδεση."
        else -> "Δεν έγινε. Η σελίδα του ποστ δεν απάντησε."
    }

    private fun tell(result: String) = Toast.makeText(context, explain(result), Toast.LENGTH_LONG).show()
}
