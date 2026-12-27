package com.chrisgrou.fbfeedwrapper.settings

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val KEY_SOURCES = "sources"

const val SOURCE_LIST_FILE_NAME = "sanebook-sources.json"

/**
 * Reads and writes the allow-list as a file the user picks, so it can survive an
 * uninstall or be carried over to the separately installed "SaneBook Stable".
 */
object SourceListFile {

    suspend fun write(context: Context, uri: Uri, sources: Collection<String>): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = JSONObject()
                    .put("app", "SaneBook")
                    .put("version", 1)
                    .put(KEY_SOURCES, JSONArray(sources.toList()))
                    .toString(2)
                // "wt": without truncating, a shorter list saved over a longer file
                // would leave the old tail behind and corrupt it.
                val stream = context.contentResolver.openOutputStream(uri, "wt")
                    ?: error("Δεν άνοιξε το αρχείο")
                stream.bufferedWriter().use { it.write(json) }
            }
        }

    /** Fails on a file that isn't one of ours, rather than importing nothing silently. */
    suspend fun read(context: Context, uri: Uri): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val stream = context.contentResolver.openInputStream(uri) ?: error("Δεν άνοιξε το αρχείο")
                val array = JSONObject(stream.bufferedReader().use { it.readText() }).getJSONArray(KEY_SOURCES)
                (0 until array.length()).map { array.getString(it).trim() }.filter { it.isNotEmpty() }.distinct()
            }
        }
}
