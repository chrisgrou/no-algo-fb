package com.chrisgrou.fbfeedwrapper.dress

import android.webkit.JavascriptInterface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.chrisgrou.fbfeedwrapper.settings.FeedDisplayPreferences
import com.chrisgrou.fbfeedwrapper.settings.Hideable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** What dress.js sees of the page. */
data class DressState(
    /** The feed is what's on screen: not a post, a photo or a menu over it. */
    val feed: Boolean = false,
    /** And that is Facebook's "Feeds", in order of time, not its home page. */
    val feeds: Boolean = false,
    val dark: Boolean = true,
    /** The number on Facebook's own notifications tab. */
    val unread: Int = 0,
)

/**
 * Tells dress.js how to look, and hears from it what the page is.
 *
 * [bar] is whether the app's bar lies over the page's top, as it does in the feed.
 */
class DressBridge(
    private val preferences: DressPreferences,
    private val displayPreferences: FeedDisplayPreferences,
    private val bar: Boolean,
) {
    /** Beside the feed only: a list with the app's bar over it, so without Facebook's. Read
     *  from the page's own thread. */
    @Volatile
    var list = true

    private val _state = MutableStateFlow(DressState(dark = preferences.dark.value))
    val state: StateFlow<DressState> = _state.asStateFlow()

    private val _post = MutableStateFlow<String?>(null)
    /** The address of a post Facebook didn't open when it was tapped (see feed_place.js). */
    val post: StateFlow<String?> = _post.asStateFlow()

    @JavascriptInterface
    fun openPost(url: String) {
        // Any frame of the page can call this.
        if (url.startsWith("https://m.facebook.com/")) _post.value = url
    }

    fun postClosed() {
        _post.value = null
    }

    @JavascriptInterface
    fun getLook(): String {
        val accent = preferences.accent.value
        val dark = _state.value.dark
        return JSONObject()
            .put("on", preferences.on.value)
            .put("bar", bar)
            .put("list", list)
            .put("dark", dark)
            .put("hideBars", displayPreferences.run { view.value == FeedView.Mine || hides(Hideable.Bars) })
            .put("hideStories", displayPreferences.hides(Hideable.Stories))
            .put("hideComposer", displayPreferences.hides(Hideable.Composer))
            .put("accent", hex(if (dark) accent.dark else accent.light))
            // Under white text, so the deep one in either theme.
            .put("strong", hex(accent.light))
            .put("onAccent", if (dark) "#101418" else "#ffffff")
            .toString()
    }

    @JavascriptInterface
    fun report(json: String) {
        val said = runCatching { JSONObject(json) }.getOrNull() ?: return
        val before = _state.value
        val state = DressState(
            feed = said.optBoolean("feed"),
            feeds = said.optBoolean("feeds"),
            // Not said while the page is on its way.
            dark = if (said.isNull("dark")) before.dark else said.optBoolean("dark"),
            unread = said.optInt("unread", before.unread),
        )
        _state.value = state
        preferences.setDark(state.dark)
    }

    private fun hex(color: Color) = "#%06x".format(color.toArgb() and 0xFFFFFF)
}
