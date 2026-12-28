package com.chrisgrou.fbfeedwrapper.settings

import android.content.Context
import android.webkit.JavascriptInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val PREFS_NAME = "debug_toggles"
private const val KEY_RESUME_GUARD = "resume_guard_enabled"
private const val KEY_DEBUG_BUTTON = "debug_button_enabled"

/** What is left of the debug switches: the button that captures the page, and whether the
 *  feed is kept as it was after the background (resume_guard.js). */
class DebugToggles(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _resumeGuardEnabled = MutableStateFlow(prefs.getBoolean(KEY_RESUME_GUARD, true))
    val resumeGuardEnabled: StateFlow<Boolean> = _resumeGuardEnabled.asStateFlow()

    private val _debugButtonEnabled = MutableStateFlow(prefs.getBoolean(KEY_DEBUG_BUTTON, true))
    val debugButtonEnabled: StateFlow<Boolean> = _debugButtonEnabled.asStateFlow()

    fun setResumeGuardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RESUME_GUARD, enabled).apply()
        _resumeGuardEnabled.value = enabled
    }

    fun setDebugButtonEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEBUG_BUTTON, enabled).apply()
        _debugButtonEnabled.value = enabled
    }

    @JavascriptInterface
    fun getResumeGuardEnabled(): Boolean = _resumeGuardEnabled.value
}
