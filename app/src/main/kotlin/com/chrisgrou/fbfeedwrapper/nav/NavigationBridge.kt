package com.chrisgrou.fbfeedwrapper.nav

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

/**
 * Leads from the tile in Facebook's menu (bookmarks_nav.js) to the app's settings: the only
 * way there while the app's look, and with it the bar, is switched off.
 */
class NavigationBridge(
    private val onOpenSettings: () -> Unit,
) {
    @JavascriptInterface
    fun requestOpenSettings() {
        // evaluateJavascript's JS callbacks (and this @JavascriptInterface call) run on
        // a background thread, but navigating the Compose UI must happen on the main
        // thread.
        Handler(Looper.getMainLooper()).post { onOpenSettings() }
    }
}
