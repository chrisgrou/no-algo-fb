package com.chrisgrou.sanebook

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import com.chrisgrou.sanebook.feed.CommentItem
import com.chrisgrou.sanebook.feed.CommentRow
import com.chrisgrou.sanebook.feed.CommentSort
import com.chrisgrou.sanebook.feed.FacebookNotification
import com.chrisgrou.sanebook.feed.FeedMedia
import com.chrisgrou.sanebook.feed.FeedStatus
import com.chrisgrou.sanebook.feed.NotificationsPopup
import com.chrisgrou.sanebook.feed.FeedPost
import com.chrisgrou.sanebook.feed.FeedTopBar
import com.chrisgrou.sanebook.feed.FeedView
import com.chrisgrou.sanebook.feed.TopPill
import com.chrisgrou.sanebook.feed.PostBody
import com.chrisgrou.sanebook.feed.PostComment
import com.chrisgrou.sanebook.feed.PostDivider
import com.chrisgrou.sanebook.feed.PostItem
import com.chrisgrou.sanebook.feed.Attachment
import com.chrisgrou.sanebook.feed.FoundRow
import com.chrisgrou.sanebook.feed.FoundSource
import com.chrisgrou.sanebook.feed.Gif
import com.chrisgrou.sanebook.feed.Mention
import com.chrisgrou.sanebook.feed.NameSuggestion
import com.chrisgrou.sanebook.feed.PostSource
import com.chrisgrou.sanebook.feed.SearchKind
import com.chrisgrou.sanebook.feed.SearchKinds
import com.chrisgrou.sanebook.feed.WritingExtras
import com.chrisgrou.sanebook.feed.PostMenuContent
import com.chrisgrou.sanebook.feed.PostActions
import com.chrisgrou.sanebook.feed.ReplyBar
import com.chrisgrou.sanebook.feed.SortRow
import com.chrisgrou.sanebook.settings.SettingsContent
import com.chrisgrou.sanebook.sources.FeedLayout
import com.chrisgrou.sanebook.sources.ThemeChoice
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of the real screens with made-up posts, to hold against the mock-ups. CI
 *  attaches them to the "next-screenshots" release. */
@OptIn(ExperimentalRoborazziApi::class, ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-440dpi")
class ScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val now = System.currentTimeMillis() / 1000

    private fun body(author: String?, text: String) =
        PostBody(author, null, "https://www.facebook.com/x", text, emptyList(), null)

    private fun post(
        id: String,
        author: String,
        text: String,
        group: String? = null,
        minutes: Long = 25,
        reaction: Int? = null,
        shared: PostBody? = null,
    ) = FeedPost(
        id = id,
        body = body(author, text),
        group = group,
        groupPicture = null,
        groupUrl = group?.let { "https://www.facebook.com/groups/1" },
        timeSeconds = now - minutes * 60,
        url = "https://www.facebook.com/$id",
        target = null,
        myReaction = reaction,
        comments = 12,
        shared = shared,
    )

    private val posts = listOf(
        post("1", "Νίκος Α.", "Τελείωσα την εγκατάσταση στη σκεπή, 6 πάνελ των 450 W με υβριδικό inverter.", "Φωτοβολταϊκά DIY"),
        post("2", "NotATeslaApp", "Η νέα έκδοση φέρνει αλλαγές στον προγραμματισμό φόρτισης.", minutes = 40, reaction = 1),
        post("3", "Redopinion", "Πάμε!", minutes = 75, shared = body("Olympiacos B.C.", "Let's do this!")),
    )

    private fun shoot(name: String, dark: Boolean = false, accent: Accent = Accent.Green, content: @Composable () -> Unit) {
        compose.setContent { SaneBookTheme(dark, accent) { Surface(Modifier.fillMaxSize()) { content() } } }
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/$name.png")
    }

    @Composable
    private fun Feed(layout: FeedLayout) {
        Column {
            FeedTopBar(FeedView.Mine, {}, {}, {}, {}, unread = 1)
            if (layout == FeedLayout.Compact) TopPill {}
            posts.forEach { post ->
                PostItem(
                    post = post,
                    layout = layout,
                    onOpen = {},
                    onOpenLink = {},
                    onOpenMedia = { _, _ -> },
                    onOpenSource = {},
                    isListed = post.id != "2",
                )
                PostDivider(layout)
            }
        }
    }

    @Test
    fun feedLarge() = shoot("feed-large") { Feed(FeedLayout.Large) }

    @Test
    fun feedList() = shoot("feed-list") { Feed(FeedLayout.Compact) }

    @Test
    fun feedDark() = shoot("feed-dark", dark = true) { Feed(FeedLayout.Large) }

    @Test
    fun feedPurple() = shoot("feed-purple", accent = Accent.Purple) { Feed(FeedLayout.Large) }

    @Test
    fun held() = shoot("held") {
        Column {
            FeedTopBar(FeedView.Facebook, {}, {}, {}, {}, unread = 120)
            Box {
                PostItem(posts[0], onOpen = {}, onOpenLink = {}, onOpenMedia = { _, _ -> }, onOpenSource = {})
                PostActions(posts[0], {}, {}, {}, {}, {})
            }
        }
    }

    @Test
    fun photos() = shoot("photos", dark = true) {
        val photos = (1..5).map { FeedMedia("https://x.invalid/$it", 1500, 1000, false, null) }
        val post = posts[1].copy(body = posts[1].body.copy(media = photos))
        Column {
            PostItem(post, onOpen = {}, onOpenLink = {}, onOpenMedia = { _, _ -> }, onOpenSource = {})
            PostItem(post, onOpen = null, onOpenLink = {}, onOpenMedia = { _, _ -> }, onOpenSource = {}, fullText = true)
        }
    }

    @Test
    fun notifications() = shoot("notifications", dark = true) {
        Column {
            FeedTopBar(FeedView.Mine, {}, {}, {}, {}, unread = 3)
            Box {
                Feed(FeedLayout.Large)
                NotificationsPopup(
                    items = listOf(
                        FacebookNotification("1", "Ο Νίκος Α. απάντησε στο σχόλιό σου στην ομάδα Φωτοβολταϊκά DIY.", "x", null, now - 300, true),
                        FacebookNotification("2", "Στην Laura M. και άλλους 3 αρέσει το σχόλιό σου.", "x", null, now - 7200, false),
                    ),
                    status = FeedStatus.Idle,
                    onDismiss = {}, onOpen = {}, onOpenPage = {}, onRetry = {}, onOlder = {}, onSendDiagnostics = {},
                )
            }
        }
    }

    @Test
    fun menu() = shoot("menu") {
        PostMenuContent(posts[0], true, {}, {}, {}, {}, {})
    }

    @Test
    fun writing() = shoot("writing", dark = true) {
        val text = "Olympiacos FC πολύ καλή ανάλυση. Να προσθέσω ότι στο δεύτερο ημίχρονο άλλαξε εντελώς η εικόνα, " +
            "και αυτό φάνηκε κυρίως στα ριμπάουντ.\nΑν δεν διορθωθεί, θα το ξαναδούμε.\nΤι λέει ο @oly"
        Column {
            Box(Modifier.weight(1f)) {
                CommentItem(CommentRow(PostComment("a", null, null, body("Γιώργος Π.", "Πολύ καθαρό!"), now - 600, null, 0), 0, 0), {}, {}, {}, { _, _ -> })
            }
            ReplyBar(
                text, {}, "Laura M.", {}, false, null, {}, {}, null, {},
                extras = WritingExtras(
                    photo = true, gif = true,
                    mentions = listOf(Mention("Olympiacos FC", "oly", "Page")),
                    suggestions = listOf(NameSuggestion("Olympia Μ.", "Απαντάς σε αυτό το σχόλιο", null, near = true), NameSuggestion("Olympiacos B.C.", "Page · 435K followers", null), NameSuggestion("Olympiacos SFP", "Page · 108K followers", null)),
                ),
            )
            ReplyBar(
                "", {}, null, {}, false, null, {}, {}, null, {},
                extras = WritingExtras(photo = true, gif = true, attachment = Attachment.Animated(Gif("cat", ""), "cat")),
            )
            ReplyBar("", {}, null, {}, false, null, {}, {}, null, {})
        }
    }

    @Test
    fun search() = shoot("search") {
        Column {
            SearchKinds(SearchKind.Top) {}
            FoundRow(FoundSource(PostSource("Olympiacos FC", null, "https://x/1", false), "Sports team · 1.5M followers"), true, {}, {}, {})
            FoundRow(FoundSource(PostSource("Φωτοβολταϊκά DIY", null, "https://x/2", true), "Public · 28K members"), false, {}, {}, {})
        }
    }

    @Test
    fun settings() = shoot("settings") {
        SettingsContent(
            42, ThemeChoice.System, FeedLayout.Large, CommentSort.Top, false, false, "Έκδοση 130",
            {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {},
        )
    }

    @Test
    fun comments() = shoot("comments") {
        fun comment(id: String, author: String, text: String, reaction: Int? = null) =
            PostComment(id, null, null, body(author, text), now - 600, reaction, 0)
        Column {
            Column(Modifier.weight(1f)) {
                PostItem(posts[0], onOpen = null, onOpenLink = {}, onOpenMedia = { _, _ -> }, onOpenSource = {})
                SortRow(12, CommentSort.Top) {}
                listOf(
                    CommentRow(comment("a", "Γιώργος Π.", "Πολύ καθαρό! Τι inverter είναι;", 0), 0, 0),
                    CommentRow(comment("b", "Laura M.", "Ένα υβριδικό των 5 kW."), 1, 0),
                    CommentRow(comment("c", "Ελένη Τ.", "Πόσο κόστισαν όλα μαζί, αν επιτρέπεται;"), 0, 0),
                ).forEach { CommentItem(it, {}, {}, {}, { _, _ -> }) }
            }
            ReplyBar("", {}, "Laura M.", {}, false, null, {}, {}, null, {})
            ReplyBar("Ένα υβριδικό των 5 kW.", {}, null, {}, false, null, {}, {}, null, {}, editing = true)
        }
    }
}
