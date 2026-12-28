package com.chrisgrou.fbfeedwrapper.filter

import android.webkit.JavascriptInterface
import org.json.JSONArray

/**
 * window.NativeFilter for the injected feed_filter.js: the allow-list, read-only. There is
 * no setter reachable from JS running on facebook.com's pages.
 */
class FeedFilterBridge {

    @Volatile
    var allowedAuthors: Set<String> = emptySet()

    @JavascriptInterface
    fun getAllowedAuthorsJson(): String = JSONArray(allowedAuthors).toString()
}
