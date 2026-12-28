package com.chrisgrou.fbfeedwrapper

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import com.chrisgrou.fbfeedwrapper.debug.DebugButton
import com.chrisgrou.fbfeedwrapper.dress.Accent
import com.chrisgrou.fbfeedwrapper.dress.AppearanceScreen
import com.chrisgrou.fbfeedwrapper.dress.DressBridge
import com.chrisgrou.fbfeedwrapper.dress.DressPreferences
import com.chrisgrou.fbfeedwrapper.dress.FeedTopBar
import com.chrisgrou.fbfeedwrapper.dress.FeedView
import com.chrisgrou.fbfeedwrapper.dress.SaneBookTheme
import com.chrisgrou.fbfeedwrapper.dress.showIcon
import com.chrisgrou.fbfeedwrapper.page.PageBar
import com.chrisgrou.fbfeedwrapper.page.PopupFrame
import com.chrisgrou.fbfeedwrapper.page.SearchBar
import com.chrisgrou.fbfeedwrapper.settings.AllowedSourcesScreen
import com.chrisgrou.fbfeedwrapper.settings.DebugToggles
import com.chrisgrou.fbfeedwrapper.settings.EnhancementsScreen
import com.chrisgrou.fbfeedwrapper.settings.FeedDisplayPreferences
import com.chrisgrou.fbfeedwrapper.settings.Hideable
import com.chrisgrou.fbfeedwrapper.settings.SettingsScreen
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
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

    @Test fun enhancements() = shoot("enhancements", true, Accent.Blue) {
        EnhancementsScreen({}, {}, {}, FeedDisplayPreferences(app), DressPreferences(app), DebugToggles(app))
    }

    @Test fun sources() = shoot("sources", true, Accent.Blue) {
        AllowedSourcesScreen({}, {}, FeedDisplayPreferences(app), dressed = true)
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
