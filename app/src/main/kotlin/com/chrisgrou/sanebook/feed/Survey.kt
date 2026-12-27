package com.chrisgrou.sanebook.feed

import android.content.Context
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private const val PAGE_MS = 10_000L
private const val STEP_MS = 6_000L
private const val SAMPLE_WORDS = "Olympiacos"
private const val SAMPLE_REEL = "$FACEBOOK_ORIGIN/reel/2382179839237844/"

/**
 * Visits the pages that are to be read next (search, a reel, the pickers of a comment box)
 * and writes down what they are made of, in one file. Nothing is sent or changed.
 */
class Survey(context: Context, posts: List<FeedPost>, onDone: (String) -> Unit) {

    /** How far it is, for the settings. */
    var progress by mutableStateOf("")
        private set

    val webView: WebView = createPageReader(context, survey = true, handleLogin = {})
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    init {
        // One of each: they may differ, and a group's hasn't been seen at all.
        val written = listOfNotNull(
            posts.find { it.group != null && it.url != null },
            posts.find { it.group == null && it.url?.contains("/posts/") == true },
        )
        val pages = listOf("top", "groups", "pages", "people", "posts").map {
            "search $it" to "$FACEBOOK_ORIGIN/search/$it?q=$SAMPLE_WORDS"
        } + ("reel" to SAMPLE_REEL)
        val total = pages.size + written.size
        scope.launch {
            val report = StringBuilder()
            pages.forEachIndexed { index, (name, url) ->
                progress = "${index + 1} από $total…"
                webView.loadUrl(url)
                delay(PAGE_MS)
                report.append("\n\n################ $name\n").append(ask("survey()"))
            }
            written.forEachIndexed { index, post ->
                progress = "${pages.size + index + 1} από $total…"
                webView.loadUrl(post.url!!)
                delay(PAGE_MS)
                ask("surveyFiles()")
                ask("surveyMention()")
                delay(STEP_MS)
                ask("surveyGif()")
                delay(STEP_MS)
                report.append("\n\n################ ${if (post.group != null) "group" else "page"} post\n").append(ask("survey()"))
            }
            onDone(report.toString())
        }
    }

    fun destroy() {
        scope.cancel()
        webView.discard()
    }

    private suspend fun ask(call: String): String = suspendCancellableCoroutine { continuation ->
        webView.callReader(call) { if (continuation.isActive) continuation.resume(it) }
    }
}
