package com.chrisgrou.fbfeedwrapper.media

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

/**
 * Bridges image_save.js back to MainActivity: a plain http(s) image URL (fetched
 * natively), a data: URL (a blob: source already resolved to bytes inside the page),
 * or the reason resolving one failed.
 */
class MediaBridge(
    // Named *Callback, not the same as the @JavascriptInterface methods below: with
    // identical names, a bare call inside the method binds to the method itself (Kotlin
    // prefers a real function over a property's invoke()) — an infinite self-call that
    // kept every save from ever reaching MainActivity.
    private val onImageUrlCallback: (String) -> Unit,
    private val onImageDataUrlCallback: (String) -> Unit,
    private val onImageResolveFailedCallback: (String) -> Unit,
) {
    // JavascriptInterface calls arrive on a background thread; everything downstream
    // (permission requests, Toasts) needs the main thread.
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onImageUrl(url: String) {
        mainHandler.post { onImageUrlCallback(url) }
    }

    @JavascriptInterface
    fun onImageDataUrl(dataUrl: String) {
        mainHandler.post { onImageDataUrlCallback(dataUrl) }
    }

    @JavascriptInterface
    fun onImageResolveFailed(reason: String) {
        mainHandler.post { onImageResolveFailedCallback(reason) }
    }
}
