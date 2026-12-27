package com.chrisgrou.sanebook

import com.chrisgrou.sanebook.feed.FeedMedia
import com.chrisgrou.sanebook.feed.FeedPost
import com.chrisgrou.sanebook.feed.PostBody
import com.chrisgrou.sanebook.feed.PostOrigin
import com.chrisgrou.sanebook.feed.TextLink
import com.chrisgrou.sanebook.feed.parsePosts
import com.chrisgrou.sanebook.feed.postsToJson
import com.chrisgrou.sanebook.sources.FOREVER
import com.chrisgrou.sanebook.sources.MutedAuthor
import com.chrisgrou.sanebook.sources.Unwanted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeptPostsTest {
    private val body = PostBody(
        "Ann", null, "https://x/ann", "Γεια @Bob", listOf(FeedMedia("https://x/1", 3, 2, true, "https://x/v")), null,
        textLinks = listOf(TextLink(5, 9, "https://x/bob", "User")),
    )
    private val shared = body.copy(origin = PostOrigin("9", "https://x/9", "pf", 5L, null, null, null))
    private val post = FeedPost("1", body, "Group", null, "https://x/g", 7L, "https://x/1", null, 1, 3, shared)

    @Test
    fun comeBackAsTheyWere() {
        assertEquals(listOf(post), parsePosts(postsToJson(listOf(post))))
        val alone = post.copy(group = null, groupUrl = null, myReaction = null, shared = null)
        assertEquals(listOf(alone), parsePosts(postsToJson(listOf(alone))))
    }

    @Test
    fun unwantedOnes() {
        assertFalse(Unwanted().covers(post, 10))
        assertTrue(Unwanted(posts = setOf("1")).covers(post, 10))
        assertTrue(Unwanted(muted = mapOf("Group" to FOREVER)).covers(post, 10))
        assertFalse(Unwanted(muted = mapOf("Group" to 9L)).covers(post, 10))
        assertTrue(Unwanted(authors = setOf(MutedAuthor("Group", "Ann"))).covers(post, 10))
        assertFalse(Unwanted(authors = setOf(MutedAuthor("Other", "Ann"))).covers(post, 10))
    }
}
