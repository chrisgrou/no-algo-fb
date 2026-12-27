package com.chrisgrou.sanebook.feed

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

private val WHITESPACE = Regex("\\s+")

@Immutable
data class FeedMedia(
    val uri: String,
    val width: Int,
    val height: Int,
    val isVideo: Boolean,
    /** Null when the post came without one; [uri] is always the still picture. */
    val videoUrl: String?,
)

@Immutable
data class FeedLink(val url: String, val title: String?, val image: String?)

/** A name or hashtag in a text that leads somewhere on Facebook. */
@Immutable
data class TextLink(val start: Int, val end: Int, val url: String, val kind: String) {
    /** A person, page or group can be shown in the app; the rest only on Facebook. */
    fun source(text: String): PostSource? =
        if (kind != "User" && kind != "Page" && kind != "Group") {
            null
        } else {
            PostSource(text.substring(start, end), null, url, isGroup = kind == "Group")
        }
}

/** What a post says, separate from where it was posted: a shared post is a second one of these. */
@Immutable
data class PostBody(
    val author: String?,
    val authorPicture: String?,
    val authorUrl: String?,
    val text: String,
    val media: List<FeedMedia>,
    val link: FeedLink?,
    /** For a shared post: enough to open it as a post of its own. */
    val origin: PostOrigin? = null,
    val textLinks: List<TextLink> = emptyList(),
)

@Immutable
data class PostOrigin(
    val id: String,
    val url: String,
    val target: String?,
    val timeSeconds: Long,
    val group: String?,
    val groupPicture: String?,
    val groupUrl: String?,
)

/** The post a shared one was, or null when the data didn't say where it is. */
fun PostBody.asPost(): FeedPost? = origin?.let {
    FeedPost(
        id = it.id,
        body = copy(origin = null),
        group = it.group,
        groupPicture = it.groupPicture,
        groupUrl = it.groupUrl,
        timeSeconds = it.timeSeconds,
        url = it.url,
        target = it.target,
        myReaction = null,
        comments = null,
        shared = null,
    )
}

/** A group, page or person, to be looked at on its own. */
@Immutable
data class PostSource(val name: String, val picture: String?, val url: String, val isGroup: Boolean)

/** Null when there is nothing to open, as for an anonymous author. */
fun PostBody.authorSource(): PostSource? =
    if (author == null || authorUrl == null) null else PostSource(author, authorPicture, authorUrl, isGroup = false)

fun FeedPost.groupSource(): PostSource? =
    if (group == null || groupUrl == null) null else PostSource(source, groupPicture, groupUrl, isGroup = true)

@Immutable
data class FeedPost(
    val id: String,
    val body: PostBody,
    val group: String?,
    val groupPicture: String?,
    val groupUrl: String?,
    /** 0 when Facebook didn't say. */
    val timeSeconds: Long,
    val url: String?,
    /** What its comments' ids say they belong to; see feed_reader.js. */
    val target: String?,
    /** The user's own reaction, see [Reaction]; other people's aren't shown anywhere. */
    val myReaction: Int?,
    val comments: Int?,
    val shared: PostBody?,
    /** False when the data had nothing to say about [myReaction]. */
    val reactionKnown: Boolean = true,
) {
    /** Where the post comes from, and what the allow-list is matched against: the group if
     *  there is one, otherwise the person or page. */
    val source: String = (group ?: body.author.orEmpty()).replace(WHITESPACE, " ").trim()
}

/** Parses what feed_reader.js hands over; a post it can't make sense of is skipped. */
fun parsePosts(json: String): List<FeedPost> {
    val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        runCatching { parsePost(array.getJSONObject(index)) }.getOrNull()
    }
}

/** The other way round, for keeping posts: [parsePosts] reads it back. */
fun postsToJson(posts: List<FeedPost>): String = JSONArray(posts.map { post ->
    post.body.toJson()
        .put("id", post.id)
        .put("group", post.group ?: JSONObject.NULL)
        .putOpt("groupPicture", post.groupPicture)
        .putOpt("groupUrl", post.groupUrl)
        .put("time", post.timeSeconds)
        .putOpt("url", post.url)
        .putOpt("target", post.target)
        .putOpt("myReaction", post.myReaction)
        .putOpt("comments", post.comments)
        .putOpt("shared", post.shared?.let { shared ->
            val origin = shared.origin
            shared.toJson().also {
                if (origin != null) {
                    it.put("id", origin.id).put("url", origin.url).put("time", origin.timeSeconds)
                        .put("group", origin.group ?: JSONObject.NULL)
                        .putOpt("target", origin.target)
                        .putOpt("groupPicture", origin.groupPicture)
                        .putOpt("groupUrl", origin.groupUrl)
                }
            }
        })
}).toString()

private fun PostBody.toJson(): JSONObject = JSONObject()
    .putOpt("author", author)
    .putOpt("authorPicture", authorPicture)
    .putOpt("authorUrl", authorUrl)
    .put("text", text)
    .put("media", JSONArray(media.map {
        JSONObject().put("uri", it.uri).put("width", it.width).put("height", it.height)
            .put("video", it.isVideo).putOpt("videoUrl", it.videoUrl)
    }))
    .put("textLinks", JSONArray(textLinks.map {
        JSONObject().put("start", it.start).put("end", it.end).put("url", it.url).put("kind", it.kind)
    }))
    .putOpt("link", link?.let { JSONObject().put("url", it.url).putOpt("title", it.title).putOpt("image", it.image) })

private fun parsePost(json: JSONObject) = FeedPost(
    id = json.getString("id"),
    body = parseBody(json).copy(origin = null),
    group = json.text("group"),
    groupPicture = json.text("groupPicture"),
    groupUrl = json.text("groupUrl"),
    timeSeconds = json.optLong("time", 0L),
    url = json.text("url"),
    target = json.text("target"),
    myReaction = json.count("myReaction"),
    comments = json.count("comments"),
    shared = json.optJSONObject("shared")?.let(::parseBody),
    reactionKnown = json.optBoolean("reactionKnown", true),
)

fun parseBody(json: JSONObject): PostBody {
    val media = json.optJSONArray("media") ?: JSONArray()
    return PostBody(
        author = json.text("author"),
        authorPicture = json.text("authorPicture"),
        authorUrl = json.text("authorUrl"),
        text = json.text("text").orEmpty(),
        media = (0 until media.length()).map { index ->
            val item = media.getJSONObject(index)
            FeedMedia(
                uri = item.getString("uri"),
                width = item.optInt("width"),
                height = item.optInt("height"),
                isVideo = item.optBoolean("video"),
                videoUrl = item.text("videoUrl"),
            )
        },
        link = json.optJSONObject("link")?.let {
            FeedLink(url = it.getString("url"), title = it.text("title"), image = it.text("image"))
        },
        textLinks = json.optJSONArray("textLinks")?.let { links ->
            val length = json.text("text").orEmpty().length
            (0 until links.length()).map { links.getJSONObject(it) }
                .map { TextLink(it.getInt("start"), it.getInt("end"), it.getString("url"), it.optString("kind")) }
                .filter { it.start >= 0 && it.end <= length && it.start < it.end }
        }.orEmpty(),
        origin = json.text("url")?.let { url ->
            // Only a shared post carries these; on a post itself they are read into FeedPost.
            if (!json.has("group")) return@let null
            PostOrigin(
                id = json.text("id") ?: url,
                url = url,
                target = json.text("target"),
                timeSeconds = json.optLong("time", 0L),
                group = json.text("group"),
                groupPicture = json.text("groupPicture"),
                groupUrl = json.text("groupUrl"),
            )
        },
    )
}

// optString would turn a JSON null into the text "null".
fun JSONObject.text(key: String): String? =
    if (isNull(key)) null else getString(key).ifBlank { null }

fun JSONObject.count(key: String): Int? = if (isNull(key)) null else getInt(key)
