package com.chrisgrou.fbfeedwrapper.media

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

const val CLOSE_ZOOM_JS = "window.__ffwCloseZoom && window.__ffwCloseZoom();"

/**
 * Bridges image_save.js back to FeedActivity: a plain http(s) image URL (fetched
 * natively), a data: URL (a blob: source already resolved to bytes inside the page),
 * or the reason resolving one failed. Also video_player.js, with a video to play, and
 * photo_zoom.js, for whether a photo is being looked at over the page.
 */
class MediaBridge(
    // Named *Callback, not the same as the @JavascriptInterface methods below: with
    // identical names, a bare call inside the method binds to the method itself (Kotlin
    // prefers a real function over a property's invoke()) — an infinite self-call that
    // kept every save from ever reaching FeedActivity.
    private val onImageUrlCallback: (String) -> Unit,
    private val onImageDataUrlCallback: (String) -> Unit,
    private val onImageResolveFailedCallback: (String) -> Unit,
    private val onImageAskedCallback: () -> Unit = {},
    private val onVideoCallback: (VideoSource) -> Unit = {},
    private val onZoomCallback: (Boolean) -> Unit = {},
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

    /** "Save" was pressed in Facebook's menu, and the image is still to come. */
    @JavascriptInterface
    fun onImageAsked() {
        mainHandler.post { onImageAskedCallback() }
    }

    /** False if there is nothing in it to play, and Facebook should. */
    @JavascriptInterface
    fun onVideo(json: String): Boolean {
        val source = VideoSource.parse(json) ?: return false
        mainHandler.post { onVideoCallback(source) }
        return true
    }

    @JavascriptInterface
    fun onZoom(open: Boolean) {
        mainHandler.post { onZoomCallback(open) }
    }
}
