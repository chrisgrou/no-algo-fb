package com.chrisgrou.sanebook

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.robolectric.RuntimeEnvironment
import com.chrisgrou.sanebook.web.desktopAddress
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinksTest {
    private val context = RuntimeEnvironment.getApplication() as Context

    @Test
    fun addresses() {
        val post = "/groups/12/posts/34/?comment_id=5"
        listOf("https://m.facebook.com", "http://facebook.com", "https://www.facebook.com", "https://web.facebook.com").forEach {
            assertEquals("https://www.facebook.com$post", desktopAddress(it + post))
        }
        assertEquals("https://fb.watch/abc/", desktopAddress("https://fb.watch/abc/"))
    }

    @Test
    fun opensLinks() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.facebook.com/share/p/x/")).addCategory(Intent.CATEGORY_BROWSABLE)
        val found = context.packageManager.queryIntentActivities(link, 0).map { it.activityInfo.name }
        assertEquals(listOf(MainActivity::class.java.name), found)
    }

    @Test
    fun oneIconAtATime() {
        fun icons() = context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName), 0)
            .map { it.activityInfo.name.substringAfterLast('.') }
        assertEquals(listOf("IconGreen"), icons())
        Accent.entries.reversed().forEach {
            showIcon(context, it)
            assertEquals(listOf("Icon${it.name}"), icons())
        }
    }
}
