package com.chrisgrou.fbfeedwrapper.nativefeed

import org.json.JSONArray
import org.json.JSONObject

data class FeedMedia(val uri: String, val width: Int, val height: Int, val isVideo: Boolean)

data class FeedLink(val url: String, val title: String?, val image: String?)

/** What a post says, separate from where it was posted: a shared post is a second one of these. */
data class PostBody(
    val author: String?,
    val authorPicture: String?,
    val text: String,
    val media: List<FeedMedia>,
    val link: FeedLink?,
)

data class FeedPost(
    val id: String,
    val body: PostBody,
    val group: String?,
    val groupPicture: String?,
    val timeSeconds: Long,
    val url: String?,
    val reactions: Int?,
    val comments: Int?,
    val shared: PostBody?,
) {
    /** What the allow-list is matched against — the same rule the classic feed uses. */
    val source: String = (group ?: body.author.orEmpty()).replace(Regex("\\s+"), " ").trim()
}

/** Parses what native_feed.js hands over; a post it can't make sense of is skipped. */
fun parsePosts(json: String): List<FeedPost> {
    val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        runCatching { parsePost(array.getJSONObject(index)) }.getOrNull()
    }
}

private fun parsePost(json: JSONObject) = FeedPost(
    id = json.getString("id"),
    body = parseBody(json),
    group = json.text("group"),
    groupPicture = json.text("groupPicture"),
    timeSeconds = json.getLong("time"),
    url = json.text("url"),
    reactions = json.count("reactions"),
    comments = json.count("comments"),
    shared = json.optJSONObject("shared")?.let(::parseBody),
)

private fun parseBody(json: JSONObject): PostBody {
    val media = json.optJSONArray("media") ?: JSONArray()
    return PostBody(
        author = json.text("author"),
        authorPicture = json.text("authorPicture"),
        text = json.text("text").orEmpty(),
        media = (0 until media.length()).map { index ->
            val item = media.getJSONObject(index)
            FeedMedia(
                uri = item.getString("uri"),
                width = item.optInt("width"),
                height = item.optInt("height"),
                isVideo = item.optBoolean("video"),
            )
        },
        link = json.optJSONObject("link")?.let {
            FeedLink(url = it.getString("url"), title = it.text("title"), image = it.text("image"))
        },
    )
}

// optString would turn a JSON null into the text "null".
private fun JSONObject.text(key: String): String? =
    if (isNull(key)) null else getString(key).ifBlank { null }

private fun JSONObject.count(key: String): Int? = if (isNull(key)) null else getInt(key)
