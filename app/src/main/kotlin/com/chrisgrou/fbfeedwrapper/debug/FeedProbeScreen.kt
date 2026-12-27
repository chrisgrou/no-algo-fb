package com.chrisgrou.fbfeedwrapper.debug

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

private const val DESKTOP_ORIGIN = "https://www.facebook.com"
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

// Kept deliberately small and slow: enough scrolling to see whether more posts keep
// arriving, not enough to look like bulk collection.
private const val SCROLL_STEPS = 6
private const val SCROLL_PAUSE_MS = 3_000L
private const val PAGE_TIMEOUT_MS = 30_000L
private const val SETTLE_MS = 5_000L

private class ProbeSource(val title: String, val url: String, val desktop: Boolean)

private val PROBE_SOURCES = listOf(
    // sk=h_chr is Facebook's own "Feeds" view: newest first, only what the user follows.
    ProbeSource("Desktop: χρονολογικό, όλα", "$DESKTOP_ORIGIN/?filter=all&sk=h_chr", true),
    ProbeSource("Desktop: χρονολογικό, ομάδες", "$DESKTOP_ORIGIN/?filter=groups&sk=h_chr", true),
    ProbeSource("Desktop: αρχική", "$DESKTOP_ORIGIN/", true),
    ProbeSource("Mobile: αρχική", "https://m.facebook.com/", false),
)

/**
 * Feasibility check for a native feed: loads the same account's feed from a few places,
 * reads posts out of each, and reports how complete they are. Read-only, runs only when
 * its button is pressed, and uses its own WebView so the real feed isn't disturbed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedProbeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val probe = remember { FeedProbe(context) }
    var status by remember { mutableStateOf<String?>(null) }
    var summary by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onBack)
    DisposableEffect(probe) { onDispose { probe.destroy() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Δοκιμή πηγών feed") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                val running = status
                if (running != null) {
                    Text(running, style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                } else {
                    Text(
                        "Φορτώνει το feed σου από 4 σημεία και ελέγχει τι διαβάζεται από κάθε ποστ. " +
                            "Κράτα την οθόνη ανοιχτή (περίπου 2 λεπτά).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(
                        onClick = {
                            status = "Ξεκινάει…"
                            summary = ""
                            report = null
                            scope.launch {
                                val full = StringBuilder(probe.environment())
                                PROBE_SOURCES.forEachIndexed { index, source ->
                                    status = "${index + 1}/${PROBE_SOURCES.size} ${source.title}"
                                    val result = probe.run(source)
                                    val short = summarize(source.title, result)
                                    summary += short + "\n\n"
                                    full.append("\n\n===== ").append(short).append("\n\n").append(details(result))
                                }
                                report = full.toString()
                                status = null
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    ) { Text("Έναρξη δοκιμής") }
                }
                report?.let { text ->
                    Button(
                        onClick = { shareDebugText(context, "feed_probe", text) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) { Text("Αποστολή αποτελέσματος") }
                    Text(
                        "Το αρχείο περιέχει ονόματα και την αρχή του κειμένου από ποστ του feed σου.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            // On screen rather than hidden: a WebView with no visible area may never lay
            // out or load more posts, which would make the probe fail for its own reasons.
            // Only while running, and clipped twice over: an idle WebView that has loaded
            // nothing paints its white background past its own bounds, which covered this
            // whole screen, start button included.
            if (status != null) {
                AndroidView(
                    factory = { viewContext ->
                        FrameLayout(viewContext).apply {
                            clipChildren = true
                            (probe.webView.parent as? ViewGroup)?.removeView(probe.webView)
                            addView(probe.webView)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private class FeedProbe(private val context: Context) {
    private val desktopScript = asset("feed_probe_desktop.js")
    private val mobileScript = asset("feed_probe_mobile.js")
    private val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    private var pageFinished = CompletableDeferred<Unit>()
    private var desktop = false

    val webView: WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        keepScreenOn = true
        // Shares the app's cookie jar, so these pages load logged in.
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : WebViewClient() {
            // Best effort where document-start scripts aren't supported; Facebook's own
            // code can win that race, which the report's "documentStart" line explains.
            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (desktop && !documentStart) view.evaluateJavascript(desktopScript, null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (url?.startsWith("https://") != true) return
                if (!desktop) view.evaluateJavascript(mobileScript, null)
                pageFinished.complete(Unit)
            }

            // Keeps an "open in the app" redirect (fb://, intent://) from leaving the probe.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme != "https"
        }
    }

    init {
        if (documentStart) {
            WebViewCompat.addDocumentStartJavaScript(webView, desktopScript, setOf(DESKTOP_ORIGIN))
        }
    }

    fun environment(): String =
        "===== FEED PROBE =====\n" +
            "webview: ${WebView.getCurrentWebViewPackage()?.versionName}\n" +
            "documentStart: $documentStart"

    suspend fun run(source: ProbeSource): JSONObject? {
        // A new user agent reloads whatever page is showing, so blank it first.
        webView.loadUrl("about:blank")
        delay(500)
        desktop = source.desktop
        webView.settings.setUserAgentString(if (source.desktop) DESKTOP_USER_AGENT else null)
        delay(500)

        pageFinished = CompletableDeferred()
        webView.loadUrl(source.url)
        withTimeoutOrNull(PAGE_TIMEOUT_MS) { pageFinished.await() }
        delay(SETTLE_MS)
        repeat(SCROLL_STEPS) {
            evaluate("window.__ffwProbe && window.__ffwProbe.scroll()")
            delay(SCROLL_PAUSE_MS)
        }
        val raw = evaluate("window.__ffwProbe ? window.__ffwProbe.report() : null")
        return runCatching { JSONObject(JSONTokener(raw).nextValue() as String) }.getOrNull()
    }

    fun destroy() {
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    private suspend fun evaluate(script: String): String {
        val result = CompletableDeferred<String>()
        webView.evaluateJavascript(script) { result.complete(it ?: "null") }
        return withTimeoutOrNull(PAGE_TIMEOUT_MS) { result.await() } ?: "null"
    }

    private fun asset(name: String) =
        context.assets.open(name).bufferedReader().use { it.readText() }
}

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

private fun summarize(title: String, result: JSONObject?): String {
    if (result == null) return "$title\nΑπέτυχε: η σελίδα δεν απάντησε"
    if (result.optBoolean("hasLoginForm")) return "$title\nΖητάει σύνδεση"
    val posts = result.getJSONArray("posts").objects()
    fun with(key: String) = posts.count { !it.isNull(key) }
    fun positive(key: String) = posts.count { it.optInt(key) > 0 }
    return "$title\n" +
        "Ποστ: ${posts.size} (διαφημίσεις: ${posts.count { it.optBoolean("sponsored") }})\n" +
        "Με συγγραφέα: ${with("author")}, ομάδα: ${with("group")}, κείμενο: ${with("text")}\n" +
        "Με ώρα: ${with("time")}, link: ${with("url")}, εικόνες: ${positive("images")}, βίντεο: ${positive("videos")}"
}

private fun details(result: JSONObject?): String {
    if (result == null) return "(no result)"
    val out = StringBuilder()
    for (key in listOf("location", "title", "stats", "categories", "domArticles", "hasLoginForm")) {
        out.append(key).append(": ").append(result.opt(key)).append('\n')
    }
    result.getJSONArray("posts").objects().forEachIndexed { index, post ->
        // Shortened for sharing: enough to recognise a post, not to republish it.
        if (!post.isNull("text")) post.put("text", post.getString("text").take(80))
        if (!post.isNull("url")) post.put("url", post.getString("url").substringBefore('?'))
        out.append('[').append(index).append("] ").append(post).append('\n')
    }
    return out.append('\n').append(result.optString("structure")).toString()
}
