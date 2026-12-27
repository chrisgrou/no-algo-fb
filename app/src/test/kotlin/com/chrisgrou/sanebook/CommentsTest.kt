package com.chrisgrou.sanebook

import com.chrisgrou.sanebook.feed.CommentSort
import com.chrisgrou.sanebook.feed.PostBody
import com.chrisgrou.sanebook.feed.PostComment
import com.chrisgrou.sanebook.feed.arrange
import com.chrisgrou.sanebook.feed.ofPost
import org.junit.Assert.assertEquals
import org.junit.Test

class CommentsTest {
    private fun comment(id: String, post: String?, parent: String? = null) =
        PostComment(id, post, parent, PostBody("A", null, null, "", emptyList(), null), 0, null, 0)

    @Test
    fun theOneOpenedForComesFirst() {
        val all = listOf(comment("1", null), comment("2", null), comment("21", null, "2"), comment("3", null))
        assertEquals(listOf("2", "21", "1", "3"), arrange(all, CommentSort.Top, "21").map { it.comment.id })
        assertEquals(listOf("1", "2", "21", "3"), arrange(all, CommentSort.Top, "99").map { it.comment.id })
    }

    @Test
    fun leavesOutOtherPosts() {
        val all = listOf(comment("1", "100"), comment("2", "555"), comment("3", null))
        assertEquals(listOf("1", "3"), ofPost(all, "100").map { it.id })
        // None name this post: the numbers say nothing, so nothing is lost.
        assertEquals(3, ofPost(all, "42").size)
    }
}
