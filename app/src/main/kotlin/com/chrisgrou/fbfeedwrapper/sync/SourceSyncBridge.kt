package com.chrisgrou.fbfeedwrapper.sync

import android.webkit.JavascriptInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray

/** One thing the sync script found that might be a group or page the user follows. */
data class SyncCandidate(
    val name: String,
    val href: String,
    /** False when the scan itself judged this not to be a source (see [reason]). */
    val ok: Boolean = true,
    val reason: String = "",
)

/**
 * Bridges the script that reads a list while the user scrolls it (see [START_SYNC_JS])
 * back to native.
 */
class SourceSyncBridge {

    /** How many names the running scan has so far. */
    private val _found = MutableStateFlow(0)
    val found: StateFlow<Int> = _found

    /** Non-null once a pass finishes. Reset with [clearResult] before the next pass. */
    private val _result = MutableStateFlow<List<SyncCandidate>?>(null)
    val result: StateFlow<List<SyncCandidate>?> = _result

    @JavascriptInterface
    fun onProgress(found: Int) {
        _found.value = found
    }

    @JavascriptInterface
    fun onComplete(json: String) {
        val parsed = runCatching {
            val array = JSONArray(json)
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                SyncCandidate(
                    name = item.optString("name"),
                    href = item.optString("href"),
                    ok = item.optBoolean("ok", true),
                    reason = item.optString("reason"),
                )
            }
        }.getOrDefault(emptyList())
        _result.value = parsed
    }

    fun clearResult() {
        _result.value = null
        _found.value = 0
    }
}
