package com.chrisgrou.sanebook

import com.chrisgrou.sanebook.feed.postAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The addresses notifications were seen to come with. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PostAddressTest {
    private val fb = "https://www.facebook.com"

    @Test
    fun mentionInAGroup() {
        val found = postAt("$fb/groups/53/?post_id=34&comment_id=7&reply_comment_id=8&notif_id=1&ref=notif")!!
        assertEquals("34", found.post.id)
        assertEquals("8", found.commentId)
        assertEquals("7", found.threadId)
        assertEquals("$fb/groups/53/posts/34/?comment_id=7&reply_comment_id=8&notif_id=1", found.post.url)
    }

    @Test
    fun postOfAPageAndOfAGroup() {
        val page = postAt("$fb/giorgio1977/posts/pfbid02jP?comment_id=14895&notif_id=2")!!
        assertEquals("pfbid02jP", page.post.target)
        assertEquals("14895", page.commentId)
        assertEquals("3473", postAt("$fb/groups/53/posts/3473/?comment_id=9")!!.post.id)
    }

    @Test
    fun photo() {
        val photo = postAt("$fb/photo/?fbid=18632&set=a.2&comment_id=3")!!
        assertEquals("18632", photo.post.id)
        assertEquals("3", photo.commentId)
    }

    @Test
    fun reel() {
        val reel = postAt("$fb/reel/2382179839237844/?comment_id=3&notif_id=4")!!
        assertEquals("2382179839237844", reel.post.id)
        assertEquals("3", reel.commentId)
    }

    @Test
    fun otherPagesOpenAsTheyAre() {
        assertNull(postAt("$fb/groups/53/"))
        assertNull(postAt("$fb/reel/"))
        assertNull(postAt("$fb/olympiacosbc"))
    }
}
