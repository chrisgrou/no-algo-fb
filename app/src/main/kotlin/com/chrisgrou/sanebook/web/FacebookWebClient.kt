package com.chrisgrou.sanebook.web

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/** Keeps Facebook's own pages in the WebView and sends everything else to the user's
 *  browser, unwrapped from the l.facebook.com redirect that would log the click. */
class FacebookWebClient : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame) return false
        val uri = request.url
        // "Open in the Facebook app" links (fb://, intent://) go nowhere.
        if (uri.scheme != "https" && uri.scheme != "http") return true
        val host = uri.host?.lowercase()
        if (host == "l.facebook.com" || host == "lm.facebook.com") {
            openExternally(view.context, uri.getQueryParameter("u")?.let(Uri::parse) ?: uri)
            return true
        }
        if (isFacebook(uri)) return false
        openExternally(view.context, uri)
        return true
    }
}

fun isFacebook(uri: Uri): Boolean {
    val host = uri.host?.lowercase() ?: return false
    return host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host == "fb.com" || host == "www.fb.com" || host == "fb.me"
}

fun openExternally(context: Context, uri: Uri) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        // Nothing on the phone opens this; staying where we are beats crashing.
    }
}
