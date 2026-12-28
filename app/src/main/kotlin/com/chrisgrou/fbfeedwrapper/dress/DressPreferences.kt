package com.chrisgrou.fbfeedwrapper.dress

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val PREFS_NAME = "dress"
private const val KEY_ON = "on"
private const val KEY_ACCENT = "accent"
private const val KEY_HIDE_STORIES = "hide_stories"
private const val KEY_HIDE_COMPOSER = "hide_composer"
// Both of them, in build 164.
private const val KEY_HIDE_TOP = "hide_top"
private const val KEY_DARK = "dark"

/** Settings → Εμφάνιση: how the app and Facebook's page in it look (see dress.js). */
class DressPreferences(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Off, the page is as Facebook makes it and the app has no bar of its own. */
    private val _on = MutableStateFlow(prefs.getBoolean(KEY_ON, true))
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _accent = MutableStateFlow(
        Accent.entries.firstOrNull { it.name == prefs.getString(KEY_ACCENT, null) } ?: Accent.Blue,
    )
    val accent: StateFlow<Accent> = _accent.asStateFlow()

    // What Facebook has over the first post, in the filtered feed only.
    private val _hideStories = MutableStateFlow(prefs.getBoolean(KEY_HIDE_STORIES, prefs.getBoolean(KEY_HIDE_TOP, true)))
    val hideStories: StateFlow<Boolean> = _hideStories.asStateFlow()

    private val _hideComposer = MutableStateFlow(prefs.getBoolean(KEY_HIDE_COMPOSER, prefs.getBoolean(KEY_HIDE_TOP, true)))
    val hideComposer: StateFlow<Boolean> = _hideComposer.asStateFlow()

    /** Whether Facebook's page is dark, which is chosen on Facebook. Saved for the
     *  screens that show before the page has loaded. */
    private val _dark = MutableStateFlow(prefs.getBoolean(KEY_DARK, true))
    val dark: StateFlow<Boolean> = _dark.asStateFlow()

    fun setOn(on: Boolean) {
        prefs.edit().putBoolean(KEY_ON, on).apply()
        _on.value = on
    }

    fun setAccent(accent: Accent) {
        prefs.edit().putString(KEY_ACCENT, accent.name).apply()
        _accent.value = accent
    }

    fun setHideStories(hide: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_STORIES, hide).apply()
        _hideStories.value = hide
    }

    fun setHideComposer(hide: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_COMPOSER, hide).apply()
        _hideComposer.value = hide
    }

    fun setDark(dark: Boolean) {
        if (dark == _dark.value) return
        prefs.edit().putBoolean(KEY_DARK, dark).apply()
        _dark.value = dark
    }
}
