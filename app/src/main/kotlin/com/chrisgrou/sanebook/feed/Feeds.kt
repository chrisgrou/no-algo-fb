package com.chrisgrou.sanebook.feed

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class FeedView(val label: String, val page: FeedPage) {
    /** Only the allow-list. Always the one the app opens on. */
    Mine("Οι πηγές μου", FeedPage.Following),

    /** Everything the account follows, listed or not. */
    Following("Ακολουθώ", FeedPage.Following),

    /** Facebook's own choice, suggestions included. */
    Facebook("Facebook", FeedPage.Home),
}

/** The feeds behind the three views. A page is only loaded once a view needs it. */
class Feeds(private val context: Context) {

    var view by mutableStateOf(FeedView.Mine)

    private val controllers = mutableMapOf<FeedPage, FeedController>()

    fun controllerFor(view: FeedView): FeedController =
        controllers.getOrPut(view.page) { FeedController(context, view.page) }

    /** Every post read so far, whichever view it was read for. */
    fun loadedPosts(): List<FeedPost> = controllers.values.flatMap { it.posts }.distinctBy { it.id }

    fun pauseTimers() {
        controllers.values.firstOrNull()?.webView?.pauseTimers()
    }

    fun resumeTimers() {
        controllers.values.firstOrNull()?.webView?.resumeTimers()
    }

    fun diagnose(onResult: (String) -> Unit) {
        val parts = mutableListOf<String>()
        val all = controllers.values.toList()
        if (all.isEmpty()) onResult("no feed loaded")
        all.forEach { controller ->
            controller.diagnose {
                parts += it
                if (parts.size == all.size) onResult(parts.joinToString("\n\n##########\n\n"))
            }
        }
    }

    fun destroy() {
        controllers.values.forEach { it.destroy() }
        controllers.clear()
    }
}
