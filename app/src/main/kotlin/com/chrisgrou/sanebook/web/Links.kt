package com.chrisgrou.sanebook.web

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.CookieManager
import com.chrisgrou.sanebook.feed.DESKTOP_USER_AGENT
import com.chrisgrou.sanebook.feed.postAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private const val MOST_HOPS = 4
private const val TIMEOUT_MS = 6_000
private val SAME_SITE = setOf("facebook.com", "m.facebook.com", "web.facebook.com", "fb.com", "www.fb.com")

/** An address as the desktop site has it, which is what the readers are given. */
fun desktopAddress(url: String): String {
    val uri = Uri.parse(url)
    val host = uri.host?.lowercase()
    if (host == null || (host !in SAME_SITE && uri.scheme != "http")) return url
    return uri.buildUpon().scheme("https").authority(if (host in SAME_SITE) "www.facebook.com" else host).build().toString()
}

/** What a link from outside leads to. "Share" makes short ones that say nothing of the post
 *  until they are followed; one that leads nowhere known comes back as it was. */
suspend fun whereTo(link: String): String = withContext(Dispatchers.IO) {
    val first = desktopAddress(link)
    var address = first
    repeat(MOST_HOPS) {
        if (postAt(address) != null || !isFacebook(Uri.parse(address))) return@withContext address
        address = runCatching { next(address) }.getOrNull() ?: return@withContext first
    }
    first
}

private fun next(address: String): String? {
    val connection = URL(address).openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("User-Agent", DESKTOP_USER_AGENT)
        CookieManager.getInstance().getCookie(address)?.let { connection.setRequestProperty("Cookie", it) }
        if (connection.responseCode !in 300..399) return null
        val target = connection.getHeaderField("Location") ?: return null
        return desktopAddress(URL(URL(address), target).toString()).takeIf { isFacebook(Uri.parse(it)) }
    } finally {
        connection.disconnect()
    }
}

/** The phone's page where an app is allowed to open links. */
fun openLinkSettings(context: Context) {
    val page = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS
    } else {
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS
    }
    val app = Uri.parse("package:${context.packageName}")
    runCatching { context.startActivity(Intent(page, app)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)) } }
}
