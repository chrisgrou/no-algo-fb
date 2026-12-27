package com.chrisgrou.sanebook

import com.chrisgrou.sanebook.feed.PostBody
import com.chrisgrou.sanebook.feed.PostComment
import com.chrisgrou.sanebook.feed.ofPost
import org.junit.Assert.assertEquals
import org.junit.Test

class CommentsTest {
    private fun comment(id: String, post: String?) =
        PostComment(id, post, null, PostBody("A", null, null, "", emptyList(), null), 0, null, 0)

    @Test
    fun leavesOutOtherPosts() {
        val all = listOf(comment("1", "100"), comment("2", "555"), comment("3", null))
        assertEquals(listOf("1", "3"), ofPost(all, "100").map { it.id })
        // None name this post: the numbers say nothing, so nothing is lost.
        assertEquals(3, ofPost(all, "42").size)
    }
}
