package com.chrisgrou.fbfeedwrapper

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.media3.common.Player
import com.chrisgrou.fbfeedwrapper.debug.DebugButton
import com.chrisgrou.fbfeedwrapper.dress.Accent
import com.chrisgrou.fbfeedwrapper.dress.AppearanceScreen
import com.chrisgrou.fbfeedwrapper.dress.DressBridge
import com.chrisgrou.fbfeedwrapper.dress.DressPreferences
import com.chrisgrou.fbfeedwrapper.dress.FeedTopBar
import com.chrisgrou.fbfeedwrapper.dress.FeedView
import com.chrisgrou.fbfeedwrapper.dress.SaneBookTheme
import com.chrisgrou.fbfeedwrapper.dress.showIcon
import com.chrisgrou.fbfeedwrapper.media.VideoControls
import com.chrisgrou.fbfeedwrapper.media.VideoSource
import com.chrisgrou.fbfeedwrapper.page.PageBar
import com.chrisgrou.fbfeedwrapper.page.PopupFrame
import com.chrisgrou.fbfeedwrapper.page.SearchBar
import com.chrisgrou.fbfeedwrapper.page.leadsToNotifications
import com.chrisgrou.fbfeedwrapper.settings.AllowedSourcesScreen
import com.chrisgrou.fbfeedwrapper.settings.DebugToggles
import com.chrisgrou.fbfeedwrapper.settings.EnhancementsScreen
import com.chrisgrou.fbfeedwrapper.settings.FeedDisplayPreferences
import com.chrisgrou.fbfeedwrapper.settings.Hideable
import com.chrisgrou.fbfeedwrapper.settings.SettingsScreen
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.lang.reflect.Proxy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of the app's own screens, which CI attaches to the "screenshots" release, and
 *  what can be checked of the rest without Facebook. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w443dp-h900dp-420dpi")
class ScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()

    private fun shoot(name: String, dark: Boolean, accent: Accent, content: @Composable () -> Unit) {
        compose.setContent { SaneBookTheme(dark, accent) { Surface(Modifier.fillMaxSize()) { content() } } }
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/$name.png")
    }

    @Composable
    private fun Bars() = Column {
        FeedTopBar(FeedView.Mine, onView = {}, unread = 3, onSearch = {}, onNotifications = {}, onSettings = {})
        FeedTopBar(FeedView.All, onView = {}, unread = 0, onSearch = {}, onNotifications = {}, onSettings = {})
        FeedTopBar(FeedView.Latest, onView = {}, unread = 12, onSearch = {}, onNotifications = {}, onSettings = {})
        SearchBar(onBack = {}, onClose = {}, onSearch = {})
        DebugButton(visible = true, onClick = {})
        DebugButton(visible = false, onClick = {})
    }

    @Test fun barsDark() = shoot("bars-dark", true, Accent.Blue) { Bars() }

    @Test fun barsLight() = shoot("bars-light", false, Accent.Purple) { Bars() }

    @Test fun notifications() = shoot("notifications", true, Accent.Blue) {
        Box {
            FeedTopBar(FeedView.Mine, onView = {}, unread = 0, onSearch = {}, onNotifications = {}, onSettings = {})
            PopupFrame(whole = false, onClose = {}) {
                PageBar(onBack = null, onClose = {}) { Text("Ειδοποιήσεις", style = MaterialTheme.typography.titleMedium) }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Text("Η σελίδα του Facebook") }
            }
        }
    }

    @Test fun appearance() = shoot("appearance", true, Accent.Blue) { AppearanceScreen({}, DressPreferences(app)) }

    @Test fun settings() = shoot("settings", true, Accent.Blue) { SettingsScreen({}, {}, {}, DebugToggles(app)) }

    @Config(qualifiers = "w443dp-h1500dp-420dpi")
    @Test fun enhancements() = shoot("enhancements", true, Accent.Blue) {
        EnhancementsScreen({}, {}, {}, FeedDisplayPreferences(app).apply { setStart(FeedView.Latest); setCommentSortAuto(true) }, DressPreferences(app), DebugToggles(app))
    }

    @Test fun sources() = shoot("sources", true, Accent.Blue) {
        AllowedSourcesScreen({}, {}, FeedDisplayPreferences(app), dressed = true)
    }

    @Test fun player() = shoot("player", true, Accent.Blue) {
        Box(Modifier.background(Color(0xFF3A4A5A))) { VideoControls(stoppedPlayer(), null, {}, {}, {}, {}) }
    }

    @Test fun playerSaving() = shoot("player-saving", true, Accent.Blue) {
        Box(Modifier.background(Color(0xFF3A4A5A))) { VideoControls(stoppedPlayer(), 34, {}, {}, {}, {}) }
    }.also {
        compose.onNodeWithContentDescription("Περισσότερα").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/player-menu.png")
    }

    /** At 0:42 of 1:52. */
    private fun stoppedPlayer() = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
        when (method.name) {
            "getCurrentPosition" -> 42_000L
            "getDuration" -> 112_000L
            "getPlaybackState" -> Player.STATE_READY
            else -> when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                else -> null
            }
        }
    } as Player

    /** As in Facebook's page: two sizes and the sound, each a file of its own. */
    @Test
    fun videoSizes() {
        fun part(id: String, about: String, host: String = "scontent.example.fbcdn.net") =
            """<Representation id="$id" $about><BaseURL>https://$host/$id.mp4?a=1&amp;b=2</BaseURL>""" +
                """<SegmentBase indexRange="887-990" timescale="15360"><Initialization range="0-886"/></SegmentBase></Representation>"""
        fun manifest(large: String) = """<?xml version="1.0" encoding="UTF-8"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" minBufferTime="PT1.5S" type="static" mediaPresentationDuration="PT27.8S"><Period id="0" duration="PT27.8S">
            <AdaptationSet id="0" contentType="video" subsegmentAlignment="true">
            ${part("small", """bandwidth="381479" codecs="avc1.4d001e" mimeType="video/mp4" width="360" height="640"""")}
            $large</AdaptationSet>
            <AdaptationSet id="1" contentType="audio">${part("sound", """bandwidth="76432" codecs="mp4a.40.5" mimeType="audio/mp4" audioSamplingRate="44100"""")}</AdaptationSet>
            </Period></MPD>"""
        val largeOne = """bandwidth="1494914" codecs="avc1.64001f" mimeType="video/mp4" width="720" height="1280""""
        fun parse(file: String, manifest: String) =
            VideoSource.parse(JSONObject().put("file", file).put("manifest", manifest).toString())

        val file = "https://scontent.example.fbcdn.net/file.mp4"
        val whole = parse(file, manifest(part("large", largeOne)))!!
        assertEquals("https://scontent.example.fbcdn.net/large.mp4?a=1&b=2", whole.bestPicture)
        assertEquals("https://scontent.example.fbcdn.net/sound.mp4?a=1&b=2", whole.bestSound)
        assertEquals(file, whole.file)
        // Only the small file, then.
        assertEquals(listOf(file, null), parse(file, "")!!.run { listOf(this.file, bestPicture) })
        assertEquals(listOf(file, null), parse(file, "<MPD").run { listOf(this!!.file, bestPicture) })
        // Nothing is fetched from anywhere else.
        assertEquals(null, parse(file, manifest(part("large", largeOne, "example.com")))!!.manifest)
        assertEquals(null, parse("https://example.com/file.mp4", ""))
        assertEquals(null, VideoSource.parse("nothing"))
    }

    @Test
    fun look() {
        val dress = DressPreferences(app)
        val bridge = DressBridge(dress, FeedDisplayPreferences(app), bar = true)
        dress.setAccent(Accent.Purple)
        bridge.report("""{"feed":true,"dark":true,"unread":4}""")
        val look = JSONObject(bridge.getLook())
        assertEquals("#c5aef0", look.getString("accent"))
        assertEquals("#6b4fa0", look.getString("strong"))
        assertEquals(4, bridge.state.value.unread)
        // "Feeds" has no tabs to read the number from.
        bridge.report("""{"feed":true,"feeds":true,"dark":true,"unread":null}""")
        assertEquals(4, bridge.state.value.unread)
        assertEquals(true, bridge.state.value.feeds)
        // A page on its way doesn't change the colours, only one known to be light.
        bridge.report("""{"feed":false,"dark":null,"unread":null}""")
        assertEquals(true, bridge.state.value.dark && dress.dark.value)
        bridge.report("""{"feed":false,"dark":false,"unread":null}""")
        assertEquals(false, bridge.state.value.dark || dress.dark.value)
        bridge.report("""{"feed":false,"dark":null,"unread":null}""")
        assertEquals(false, bridge.state.value.dark || dress.dark.value)
    }

    /** What each view hides, starting from the switches of builds up to 181. */
    @Test
    fun hidingByView() {
        app.getSharedPreferences("feed_display", 0).edit()
            .putBoolean("hide_people_you_may_know", true).putBoolean("filtering_enabled", true).commit()
        app.getSharedPreferences("dress", 0).edit().putBoolean("hide_composer", false).commit()
        val prefs = FeedDisplayPreferences(app)
        assertEquals(FeedView.entries.toSet(), prefs.hidden.value[Hideable.People])
        assertEquals(emptySet<FeedView>(), prefs.hidden.value[Hideable.Suggested])
        assertEquals(setOf(FeedView.Latest, FeedView.All), prefs.hidden.value[Hideable.Bars])
        assertEquals(FeedView.entries.toSet(), prefs.hidden.value[Hideable.Question])
        assertEquals(setOf(FeedView.Mine), prefs.hidden.value[Hideable.Stories])
        assertEquals(emptySet<FeedView>(), prefs.hidden.value[Hideable.Composer])

        fun seen(view: FeedView) = prefs.apply { setView(view) }
            .run { listOf(getFilteringEnabled(), getHidePeopleYouMayKnow(), hides(Hideable.Stories)) }
        prefs.setHidden(Hideable.People, FeedView.All, false)
        assertEquals(listOf(true, true, true), seen(FeedView.Mine))
        assertEquals(listOf(true, true, false), seen(FeedView.Latest))
        assertEquals(listOf(false, false, false), seen(FeedView.All))
        prefs.setFilterLatest(false)
        assertEquals(listOf(false, true, false), seen(FeedView.Latest))

        // The order of time is not where the app starts, and back from it is where one was.
        val again = FeedDisplayPreferences(app)
        assertEquals(FeedView.All, again.view.value)
        assertEquals(setOf(FeedView.Mine, FeedView.Latest), again.hidden.value[Hideable.People])
        assertEquals(false, again.filterLatest.value)
    }

    @Test
    fun backFromANotification() {
        val list = "https://m.facebook.com/notifications"
        val post = "https://m.facebook.com/story.php?story_fbid=1&id=2"
        assertEquals(true, leadsToNotifications(list, post))
        assertEquals(true, leadsToNotifications("$list/?ref=x", post))
        // Within the list, or from one page of the post to another.
        assertEquals(false, leadsToNotifications(list, list))
        assertEquals(false, leadsToNotifications(post, "https://m.facebook.com/photo.php?fbid=3"))
        assertEquals(false, leadsToNotifications(null, post))
    }

    @Test
    fun start() {
        fun opened() = FeedDisplayPreferences(app)
        opened().setView(FeedView.All)
        assertEquals(FeedView.All, opened().view.value)
        opened().setStart(FeedView.Mine)
        assertEquals(FeedView.Mine, opened().view.value)
        opened().setStart(FeedView.Latest)
        assertEquals(listOf(FeedView.Latest, FeedView.All), opened().run { listOf(start.value, view.value) })
        opened().setStart(null)
        assertEquals(null, opened().start.value)
    }

    @Test
    fun oneIcon() {
        fun icons() = app.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName),
            0,
        ).map { it.activityInfo.name.substringAfterLast('.') }
        // The name shortcuts made with earlier versions point to.
        assertEquals(listOf("MainActivity"), icons())
        showIcon(app, Accent.Red)
        assertEquals(listOf("IconRed"), icons())
        showIcon(app, Accent.Blue)
        assertEquals(listOf("MainActivity"), icons())
    }
}
