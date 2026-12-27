package com.chrisgrou.sanebook.feed

import androidx.compose.runtime.Immutable
import org.json.JSONArray

@Immutable
data class PostComment(
    val id: String,
    /** The number of the post it says it is on; null when it doesn't. */
    val postId: String?,
    /** The comment this one answers; null for one on the post itself. */
    val parentId: String?,
    /** Its text, pictures and author, in the same shape as a post's. */
    val body: PostBody,
    val timeSeconds: Long,
    val myReaction: Int?,
    val replies: Int?,
    /** Written by the user, who can change it. */
    val mine: Boolean = false,
)

/** A comment in its place in the discussion. */
@Immutable
data class CommentRow(
    val comment: PostComment,
    val depth: Int,
    /** Replies Facebook says exist that haven't been loaded; only on top-level comments,
     *  for the whole discussion under them. */
    val hiddenReplies: Int,
)

enum class CommentSort(val label: String, val readerName: String) {
    /** Facebook's ranking. "All" because its default, "Most relevant", leaves some out. */
    Top("Κορυφαία", "all"),
    Recent("Πρόσφατα", "newest"),
    /** Of the comments loaded so far: Facebook has no such order to ask for. */
    Oldest("Παλαιότερα", "all"),
}

fun parseComments(json: String): List<PostComment> {
    val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        runCatching {
            val item = array.getJSONObject(index)
            PostComment(
                id = item.getString("id"),
                postId = item.text("post"),
                parentId = item.text("parent"),
                body = parseBody(item),
                timeSeconds = item.optLong("time", 0L),
                myReaction = item.count("myReaction"),
                replies = item.count("replies"),
                mine = item.optBoolean("mine"),
            )
        }.getOrNull()
    }
}

/**
 * Without the comments of other posts that were on the same page. Only once some name
 * [postId] itself: where none do, the numbers mean something else and say nothing.
 */
fun ofPost(comments: Collection<PostComment>, postId: String): Collection<PostComment> =
    if (comments.none { it.postId == postId }) {
        comments
    } else {
        comments.filter { it.postId == null || it.postId == postId }
    }

/** Every comment followed by its replies. [comments] is in the order they arrived, which
 *  for top-level ones is Facebook's ranking; replies always read oldest first. */
fun arrange(comments: Collection<PostComment>, sort: CommentSort, first: String? = null): List<CommentRow> {
    val ids = comments.mapTo(HashSet()) { it.id }
    val children = comments.filter { it.parentId in ids }.groupBy { it.parentId }
    // A reply whose parent never arrived still shows, on its own.
    val top = comments.filter { it.parentId !in ids }
    val placed = HashSet<String>()
    val rows = mutableListOf<CommentRow>()

    fun addReplies(parent: PostComment, depth: Int): Int {
        var hiddenBelow = 0
        val start = rows.size
        children[parent.id].orEmpty().sortedBy { it.timeSeconds }.forEach { reply ->
            if (!placed.add(reply.id)) return@forEach
            rows += CommentRow(reply, depth, 0)
            hiddenBelow += addReplies(reply, depth + 1)
        }
        // Facebook's count may or may not include replies to replies.
        return maxOf(hiddenBelow, (parent.replies ?: 0) - (rows.size - start))
    }

    // The discussion with the comment the post was opened for goes before the rest.
    val byId = comments.associateBy { it.id }
    var opened = first?.let { byId[it] }
    var steps = 0
    while (opened?.parentId in ids && steps++ < 10) opened = byId[opened?.parentId]
    val openedId = opened?.id

    when (sort) {
        CommentSort.Top -> top
        CommentSort.Recent -> top.sortedByDescending { it.timeSeconds }
        CommentSort.Oldest -> top.sortedBy { it.timeSeconds }
    }.sortedByDescending { it.id == openedId }.forEach { comment ->
        if (!placed.add(comment.id)) return@forEach
        val index = rows.size
        rows += CommentRow(comment, 0, 0)
        val hidden = addReplies(comment, 1)
        if (hidden > 0) rows[index] = rows[index].copy(hiddenReplies = hidden)
    }
    return rows
}
