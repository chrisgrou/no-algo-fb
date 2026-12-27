package com.chrisgrou.sanebook.feed

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.Normalizer

private const val MAX_SIDE = 2048
private const val QUALITY = 88
private const val MIN_QUERY = 2
private const val MAX_QUERY = 30
private const val MAX_QUERY_WORDS = 3
private val ACCENTS = Regex("\\p{Mn}+")
private val NAME_BEING_TYPED = Regex("(?:^|\\s)@((?:\\S[^@\n]*)?)$")

/** Someone to name for the letters typed after "@": offered by the page, or [near], which is
 *  taking part in the discussion. */
@Immutable
data class NameSuggestion(val name: String, val detail: String, val picture: String?, val near: Boolean = false)

/** A name picked from them; [query] finds it again on the page when the comment is sent. */
@Immutable
data class Mention(
    val name: String,
    val query: String,
    val detail: String,
    /** For someone in the discussion, whose picture tells them from others of that name. */
    val near: Boolean = false,
    val picture: String? = null,
)

@Immutable
data class Gif(val label: String, val src: String)

/** What goes with a comment besides its text. */
sealed interface Attachment {
    data class Photo(val uri: Uri) : Attachment

    /** Sent on its own, without the text; [query] is what found it. */
    data class Animated(val gif: Gif, val query: String) : Attachment
}

/** The letters after an "@" just before the cursor, none yet perhaps; null when no name is
 *  being typed. */
fun nameBeingTyped(beforeCursor: String): String? =
    NAME_BEING_TYPED.find(beforeCursor)?.groupValues?.get(1)
        ?.takeIf { it.trim().length <= MAX_QUERY && it.trim().split(' ').size <= MAX_QUERY_WORDS }

/** The names in a comment that are tags; other links are made anew from their text. */
fun PostBody.tags(): List<String> =
    textLinks.sortedBy { it.start }.filter { it.source(text) != null }.map { text.substring(it.start, it.end) }

/** Too few letters bring anyone from Facebook. */
fun enoughToAsk(query: String): Boolean = query.trim().length >= MIN_QUERY

/** Those of [people] with a name, first or last, that starts with what was typed. */
fun matching(people: List<NameSuggestion>, query: String): List<NameSuggestion> {
    val typed = plain(query.trim())
    return people.filter { person -> plain(person.name).let { it.startsWith(typed) || it.contains(" $typed") } }
}

private fun plain(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase().replace('ς', 'σ')

/** Where each picked name stands in the text. One the user has changed since is just text. */
fun mentionRanges(text: String, mentions: List<Mention>): List<Pair<IntRange, Mention>> {
    val left = mentions.toMutableList()
    val ranges = mutableListOf<Pair<IntRange, Mention>>()
    var from = 0
    while (left.isNotEmpty()) {
        val (at, mention) = left.map { text.indexOf(it.name, from) to it }.filter { it.first >= 0 }
            .minWithOrNull(compareBy({ it.first }, { -it.second.name.length })) ?: break
        ranges += (at until at + mention.name.length) to mention
        from = at + mention.name.length
        left.remove(mention)
    }
    return ranges
}

/** The text as feed_reader.js writes it: pieces of text with the names to pick in between. */
fun partsOf(text: String, mentions: List<Mention>): JSONArray {
    val parts = JSONArray()
    fun plain(piece: String) {
        if (piece.isNotEmpty()) parts.put(JSONObject().put("text", piece))
    }
    var from = 0
    mentionRanges(text, mentions).forEach { (range, mention) ->
        plain(text.substring(from, range.first))
        val part = JSONObject().put("mention", mention.name).put("query", mention.query).put("detail", mention.detail)
        if (mention.near) part.put("near", true).put("picture", mention.picture)
        parts.put(part)
        from = range.last + 1
    }
    plain(text.substring(from))
    return parts
}

fun parseNames(json: String): List<NameSuggestion> = parseItems(json) {
    NameSuggestion(it.getString("name"), it.optString("detail"), it.text("picture"))
}

fun parseGifs(json: String): List<Gif> = parseItems(json) { Gif(it.getString("label"), it.optString("src")) }

private fun <T> parseItems(json: String, read: (JSONObject) -> T): List<T> {
    val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { runCatching { read(array.getJSONObject(it)) }.getOrNull() }
}

/** The picture upright, no larger than Facebook keeps, and without where it was taken. Null
 *  when it can't be read. */
suspend fun photoForUpload(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val largest = maxOf(info.size.width, info.size.height)
            if (largest > MAX_SIDE) {
                decoder.setTargetSize(
                    (info.size.width * MAX_SIDE / largest).coerceAtLeast(1),
                    (info.size.height * MAX_SIDE / largest).coerceAtLeast(1),
                )
            }
        }
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    }.getOrNull()
}
