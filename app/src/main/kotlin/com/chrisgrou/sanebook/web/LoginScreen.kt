package com.chrisgrou.sanebook.web

import com.chrisgrou.sanebook.feed.plainBar
import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

private const val LOGIN_URL = "https://m.facebook.com/"
private const val CHECK_INTERVAL_MS = 1_000L

/** Facebook sets this cookie only once a login has fully gone through. */
fun isLoggedIn(): Boolean =
    CookieManager.getInstance().getCookie("https://www.facebook.com").orEmpty()
        .split(';').any { it.trim().startsWith("c_user=") }

/**
 * Facebook's own login page. The app never sees the password: it only watches for the
 * session cookie. When Facebook wants a confirmation although the cookie is already there,
 * nothing changes for us to notice, hence the button to go on by hand.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val alreadyLoggedIn = remember { isLoggedIn() }
    val webView = remember {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = FacebookWebClient()
            loadUrl(LOGIN_URL)
        }
    }
    DisposableEffect(webView) {
        onDispose {
            CookieManager.getInstance().flush()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
    }
    LaunchedEffect(Unit) {
        if (alreadyLoggedIn) return@LaunchedEffect
        while (!isLoggedIn()) delay(CHECK_INTERVAL_MS)
        // Lets the page finish what it does right after setting the cookie.
        delay(CHECK_INTERVAL_MS)
        onDone()
    }
    BackHandler(enabled = alreadyLoggedIn) { if (webView.canGoBack()) webView.goBack() else onDone() }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = plainBar(),
                title = { Text(if (alreadyLoggedIn) "Επιβεβαίωση" else "Σύνδεση στο Facebook") },
                actions = {
                    if (alreadyLoggedIn) TextButton(onClick = onDone) { Text("Συνέχεια") }
                },
            )
        },
    ) { padding ->
        AndroidView(
            factory = { webView },
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().clipToBounds(),
        )
    }
}
