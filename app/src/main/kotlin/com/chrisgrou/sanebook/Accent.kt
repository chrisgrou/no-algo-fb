package com.chrisgrou.sanebook

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.Color

/** The colour of the app and of its icon. The names are also those of the icons in the
 *  manifest, "Icon" before them, and are what is saved. */
enum class Accent(
    val label: String,
    val light: Color,
    val lightContainer: Color,
    /** The bars on top, in the light theme. */
    val lightBar: Color,
    val dark: Color,
    val darkContainer: Color,
) {
    Green("Πράσινο", Color(0xFF1F6F5C), Color(0xFFDCEFE8), Color(0xFFE3ECE7), Color(0xFF7FD1BA), Color(0xFF1F4A3E)),
    Blue("Μπλε", Color(0xFF2A5FA8), Color(0xFFDCE7F6), Color(0xFFE2E8F1), Color(0xFF9DC1F2), Color(0xFF223F66)),
    Purple("Μωβ", Color(0xFF6B4FA0), Color(0xFFE9E1F6), Color(0xFFE9E5F0), Color(0xFFC5AEF0), Color(0xFF44346A)),
    Pink("Ροζ", Color(0xFFA83F6F), Color(0xFFF7DFE9), Color(0xFFF1E5EA), Color(0xFFF0A5C5), Color(0xFF662E48)),
    Red("Κόκκινο", Color(0xFFB03A3A), Color(0xFFF8DFDD), Color(0xFFF1E5E4), Color(0xFFF2A9A3), Color(0xFF6A2D2A)),
    Orange("Πορτοκαλί", Color(0xFFA85A12), Color(0xFFF8E4D0), Color(0xFFF1E8DF), Color(0xFFF0B67F), Color(0xFF633B17)),
    Grey("Γκρι", Color(0xFF55636B), Color(0xFFE1E7EA), Color(0xFFE6EAEC), Color(0xFFB4C3CB), Color(0xFF36444B)),
}

/**
 * Has the launcher show the icon in [accent]. Each colour is an entry of its own in the
 * manifest, of which one is on. Not to be called while the app is on screen: some phones
 * close it when the entry it was opened from goes away.
 */
fun showIcon(context: Context, accent: Accent) {
    val manager = context.packageManager
    fun set(which: Accent, on: Boolean) {
        val entry = ComponentName(context.packageName, "com.chrisgrou.sanebook.Icon${which.name}")
        val now = when (manager.getComponentEnabledSetting(entry)) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> which == Accent.Green
            else -> manager.getComponentEnabledSetting(entry) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        if (now == on) return
        val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        manager.setComponentEnabledSetting(entry, state, PackageManager.DONT_KILL_APP)
    }
    // Never without one.
    set(accent, true)
    Accent.entries.filter { it != accent }.forEach { set(it, false) }
}
