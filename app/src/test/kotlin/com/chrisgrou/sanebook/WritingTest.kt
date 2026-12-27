package com.chrisgrou.sanebook

import com.chrisgrou.sanebook.feed.Mention
import com.chrisgrou.sanebook.feed.NameSuggestion
import com.chrisgrou.sanebook.feed.PostBody
import com.chrisgrou.sanebook.feed.TextLink
import com.chrisgrou.sanebook.feed.matching
import com.chrisgrou.sanebook.feed.mentionRanges
import com.chrisgrou.sanebook.feed.nameBeingTyped
import com.chrisgrou.sanebook.feed.partsOf
import com.chrisgrou.sanebook.feed.tags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WritingTest {
    private val ann = Mention("Ann Lee", "ann", "Friend")
    private val bob = Mention("Bob", "bo", "")

    @Test
    fun aNameIsBeingTyped() {
        assertEquals("oly", nameBeingTyped("Γεια @oly"))
        assertEquals("ann le", nameBeingTyped("@ann le"))
        assertEquals("a", nameBeingTyped("@a"))
        assertEquals("", nameBeingTyped("Γεια @"))
        assertNull(nameBeingTyped("me@mail"))
        assertNull(nameBeingTyped("@ann που λες και εσύ"))
        assertNull(nameBeingTyped("Γεια"))
    }

    @Test
    fun peopleInTheDiscussion() {
        val people = listOf("Γιώργος Πάπας", "Άννα Λη", "Ann Lee").map { NameSuggestion(it, "", null, near = true) }
        assertEquals(people, matching(people, ""))
        assertEquals(listOf("Γιώργος Πάπας"), matching(people, "παπ").map { it.name })
        assertEquals(listOf("Άννα Λη"), matching(people, "αννα").map { it.name })
        assertEquals(emptyList<Any>(), matching(people, "ώργος"))
    }

    @Test
    fun textInParts() {
        assertEquals(
            """[{"text":"Γεια "},{"mention":"Bob","query":"bo","detail":""},{"text":" και "},""" +
                """{"mention":"Ann Lee","query":"ann","detail":"Friend"},{"text":"!"}]""",
            partsOf("Γεια Bob και Ann Lee!", listOf(ann, bob)).toString(),
        )
        assertEquals("""[{"text":"μόνο κείμενο"}]""", partsOf("μόνο κείμενο", emptyList()).toString())
    }

    @Test
    fun tagsOfAComment() {
        val links = listOf(TextLink(9, 12, "https://x/b", "User"), TextLink(0, 3, "https://x/a", "Page"), TextLink(13, 17, "https://x/t", "Hashtag"))
        assertEquals(listOf("Ann", "Bob"), PostBody(null, null, null, "Ann, και Bob #tag", emptyList(), null, textLinks = links).tags())
    }

    @Test
    fun aChangedNameIsJustText() {
        assertEquals(emptyList<Any>(), mentionRanges("Γεια Ann", listOf(ann)))
    }
}
