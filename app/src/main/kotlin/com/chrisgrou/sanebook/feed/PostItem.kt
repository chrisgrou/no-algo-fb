package com.chrisgrou.sanebook.feed

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Patterns
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.chrisgrou.sanebook.sources.FeedLayout
import com.chrisgrou.sanebook.web.isFacebook
import com.chrisgrou.sanebook.web.openExternally

private const val COLLAPSED_LINES = 8
private const val URL_TAG = "url"

/**
 * One post. Tapping anything that isn't a picture or a link opens it and holding it shows the
 * preview, unless [onOpen] is null: then it is the one already open.
 *
 * [isListed] is whether it comes from the user's list; null where that doesn't matter (the
 * post's own screen, the page of one source), so there are no buttons to change the list.
 */
@Composable
fun PostItem(
    post: FeedPost,
    onOpen: (() -> Unit)?,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onLongPress: (() -> Unit)? = null,
    layout: FeedLayout = FeedLayout.Large,
    fullText: Boolean = false,
    byAuthor: Boolean = false,
    isListed: Boolean? = null,
    onAdd: () -> Unit = {},
    onRemove: () -> Unit = {},
    onOpenShared: (FeedPost) -> Unit = {},
) {
    val press = Modifier.pressable(onTap = onOpen, onHold = onLongPress)
    if (layout == FeedLayout.Compact) {
        CompactPost(post, press, byAuthor, isListed, onAdd, onOpenLink, onOpenMedia, onOpenSource, onLongPress)
        return
    }
    Column(
        Modifier.fillMaxWidth().then(press).padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PostHeader(post, byAuthor, onOpenSource) {
            if (isListed == false) AddButton(post.source, onAdd)
            // The open post has its menu in the bar above.
            if (onOpen != null) PostMenu(post, isListed, onOpenLink, onAdd, onRemove)
        }
        BodyContent(post.body, fullText, onOpen, onLongPress, onOpenLink, onOpenMedia)
        post.shared?.let { SharedPost(it, fullText, onOpenShared, onLongPress, onOpenLink, onOpenMedia, onOpenSource) }
        // The open post has the count over its comments.
        if (onOpen != null || post.myReaction != null || LocalInteractions.current != null) PostFooter(post, showComments = onOpen != null)
    }
}

/** A tap and a hold, with the hold felt. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.pressable(onTap: (() -> Unit)?, onHold: (() -> Unit)?): Modifier {
    if (onTap == null && onHold == null) return this
    val haptics = LocalHapticFeedback.current
    return combinedClickable(
        onClick = { onTap?.invoke() },
        onLongClick = onHold?.let { hold ->
            {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                hold()
            }
        },
    )
}

/** The post someone shared, inside theirs. A tap opens it on its own, with its comments. */
@Composable
fun SharedPost(
    shared: PostBody,
    fullText: Boolean,
    onOpenShared: (FeedPost) -> Unit,
    onLongPress: (() -> Unit)?,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
    onOpenSource: (PostSource) -> Unit,
) {
    val post = shared.asPost()
    val open: (() -> Unit)? = post?.let { { onOpenShared(it) } }
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .pressable(onTap = open, onHold = onLongPress)
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                shared.author?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.clickable(enabled = shared.authorUrl != null) {
                            shared.authorSource()?.let(onOpenSource)
                        },
                    )
                }
                post?.group?.let { group ->
                    Text(
                        group,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { post.groupSource()?.let(onOpenSource) },
                    )
                }
            }
            if (open != null) {
                Icon(
                    Icons.Filled.ChevronRight,
                    contentDescription = "Άνοιγμα του ποστ",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        BodyContent(shared, fullText, open, onLongPress, onOpenLink, onOpenMedia)
    }
}

/** A group's picture with a small one of who wrote on its corner; otherwise the person or
 *  page alone, round. */
@Composable
fun PostAvatar(post: FeedPost, byAuthor: Boolean, onOpenSource: (PostSource) -> Unit, size: Dp = 38.dp) {
    val asGroup = post.group != null && !byAuthor
    val author = post.body.authorSource()
    val main = if (asGroup) post.groupSource() else author
    Box {
        Avatar(
            name = if (asGroup) post.source else post.body.author.orEmpty(),
            picture = if (asGroup) post.groupPicture else post.body.authorPicture,
            shape = if (asGroup) RoundedCornerShape(10.dp) else CircleShape,
            modifier = Modifier.clickable(enabled = main != null) { main?.let(onOpenSource) },
            size = size,
        )
        if (asGroup && post.body.author != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(6.dp, 6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(2.dp),
            ) {
                Avatar(
                    name = post.body.author,
                    picture = post.body.authorPicture,
                    shape = CircleShape,
                    modifier = Modifier.clickable(enabled = author != null) { author?.let(onOpenSource) },
                    size = 18.dp,
                    textStyle = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun PostHeader(
    post: FeedPost,
    byAuthor: Boolean,
    onOpenSource: (PostSource) -> Unit,
    actions: @Composable () -> Unit,
) {
    val asGroup = post.group != null && !byAuthor
    val author = post.body.authorSource()
    val main = if (asGroup) post.groupSource() else author
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PostAvatar(post, byAuthor, onOpenSource)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                if (asGroup) post.source else post.body.author.orEmpty(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(enabled = main != null) { main?.let(onOpenSource) },
            )
            Text(
                listOfNotNull(post.body.author.takeIf { asGroup }, relativeTime(post.timeSeconds)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(enabled = asGroup && author != null) { author?.let(onOpenSource) },
            )
        }
        actions()
    }
}

/** The dense layout: a few lines of text beside a small picture. */
@Composable
private fun CompactPost(
    post: FeedPost,
    press: Modifier,
    byAuthor: Boolean,
    isListed: Boolean?,
    onAdd: () -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onLongPress: (() -> Unit)?,
) {
    val asGroup = post.group != null && !byAuthor
    Row(Modifier.fillMaxWidth().then(press).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Column(Modifier.width(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            PostAvatar(post, byAuthor, onOpenSource, size = 40.dp)
            if (isListed == false) AddButton(post.source, onAdd)
        }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (asGroup) post.source else post.body.author.orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
                )
                relativeTime(post.timeSeconds)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
            val text = post.body.text.ifBlank {
                post.shared?.let { listOfNotNull(it.author, it.text.ifBlank { null }).joinToString(": ") }.orEmpty()
            }.ifBlank { post.body.link?.title.orEmpty() }
            if (text.isNotBlank()) {
                Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Row(
                Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (asGroup) {
                    post.body.author?.let {
                        Footnote(it, Modifier.weight(1f, fill = false))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(
                        Icons.Outlined.ChatBubbleOutline,
                        contentDescription = "Σχόλια",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Footnote((post.comments ?: 0).toString())
                }
                MyReaction(post.id, post.myReaction, 18.dp)
            }
        }
        val media = post.body.media.ifEmpty { post.shared?.media.orEmpty() }
        val link = post.body.link ?: post.shared?.link
        val thumbnail = Modifier.padding(start = 10.dp).size(84.dp).clip(RoundedCornerShape(10.dp))
        if (media.isNotEmpty()) {
            MediaTile(media.first(), thumbnail, hiddenCount = media.size - 1, onHold = onLongPress, iconSize = 18.dp) {
                onOpenMedia(media, media.first())
            }
        } else if (link?.image != null) {
            AsyncImage(
                model = link.image,
                contentDescription = link.title,
                contentScale = ContentScale.Crop,
                modifier = thumbnail.pressable(onTap = { onOpenLink(link.url) }, onHold = onLongPress),
            )
        }
    }
}

@Composable
private fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** A bare plus: letting a source in is one tap, and can be undone. */
@Composable
private fun AddButton(source: String, onAdd: () -> Unit) {
    IconButton(onClick = onAdd) {
        Icon(
            Icons.Filled.Add,
            contentDescription = "Προσθήκη στις πηγές μου: $source",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
        )
    }
}

/** What is done with a post now and then. */
@Composable
fun PostMenu(
    post: FeedPost,
    isListed: Boolean?,
    onOpenLink: (String) -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    extra: @Composable (close: () -> Unit) -> Unit = {},
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = "Περισσότερα",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fun choose(action: () -> Unit) {
                open = false
                action()
            }
            post.url?.let { url ->
                DropdownMenuItem(text = { Text("Κοινοποίηση") }, onClick = { choose { shareLink(context, url) } })
                DropdownMenuItem(text = { Text("Άνοιγμα στο Facebook") }, onClick = { choose { onOpenLink(url) } })
            }
            // Where the held card offers sharing instead, this is where copying is.
            val text = post.body.text.ifBlank { post.shared?.text.orEmpty() }
            if (post.group == null && text.isNotBlank()) {
                DropdownMenuItem(
                    text = { Text("Αντιγραφή κειμένου") },
                    onClick = { choose { clipboard.setText(AnnotatedString(text)) } },
                )
            }
            when (isListed) {
                true -> DropdownMenuItem(
                    text = { Text("Αφαίρεση από τις πηγές μου") },
                    onClick = { choose(onRemove) },
                )
                false -> DropdownMenuItem(
                    text = { Text("Προσθήκη στις πηγές μου") },
                    onClick = { choose(onAdd) },
                )
                null -> Unit
            }
            extra { open = false }
        }
    }
}

fun shareLink(context: Context, url: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    context.startActivity(Intent.createChooser(send, null))
}

/** A visible button to let a source in, a quieter menu to take one out. */
@Composable
fun SourceAction(source: String, isSource: Boolean, onAdd: () -> Unit, onRemove: () -> Unit) {
    if (!isSource) {
        FilledTonalButton(onClick = onAdd, contentPadding = PaddingValues(start = 10.dp, end = 14.dp)) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Προσθήκη", modifier = Modifier.padding(start = 4.dp))
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = "Επιλογές για $source",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Αφαίρεση από τις πηγές μου") },
                onClick = {
                    open = false
                    onRemove()
                },
            )
        }
    }
}

/** Null when the time isn't known. */
@Composable
fun relativeTime(seconds: Long): String? = remember(seconds) { shortTime(seconds, System.currentTimeMillis()) }

fun shortTime(seconds: Long, now: Long): String? {
    if (seconds == 0L) return null
    val minutes = (now / 1000 - seconds) / 60
    return when {
        minutes < 1 -> "τώρα"
        minutes < 60 -> "$minutes΄"
        minutes < 24 * 60 -> "${minutes / 60} ώ."
        minutes < 7 * 24 * 60 -> "${minutes / (24 * 60)} ημ."
        else -> {
            val pattern = if (minutes < 330L * 24 * 60) "d MMM" else "d MMM yyyy"
            SimpleDateFormat(pattern, Locale("el")).format(Date(seconds * 1000))
        }
    }
}

@Composable
fun Avatar(
    name: String,
    picture: String?,
    shape: Shape,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    textStyle: TextStyle = MaterialTheme.typography.titleMedium,
) {
    Box(
        Modifier.size(size).clip(shape).then(modifier).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        // Stays visible underneath when there is no picture or it doesn't load.
        Text(
            name.firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty(),
            style = textStyle,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        if (picture != null) {
            AsyncImage(
                model = picture,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun BodyContent(
    body: PostBody,
    fullText: Boolean,
    onOpen: (() -> Unit)?,
    onLongPress: (() -> Unit)?,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
) {
    if (body.text.isNotBlank()) {
        PostText(
            body.text,
            style = MaterialTheme.typography.bodyLarge,
            collapsedLines = if (fullText) Int.MAX_VALUE else COLLAPSED_LINES,
            onOpen = onOpen,
            onOpenLink = onOpenLink,
            onLongPress = onLongPress,
            links = body.textLinks,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    if (body.media.isNotEmpty()) MediaBlock(body.media, onLongPress, all = fullText) { onOpenMedia(body.media, it) }
    body.link?.let { LinkCard(it, Modifier.padding(horizontal = 16.dp)) }
}

@Composable
fun PostText(
    text: String,
    style: TextStyle,
    collapsedLines: Int,
    onOpen: (() -> Unit)?,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
    links: List<TextLink> = emptyList(),
) {
    val context = LocalContext.current
    val openSource by rememberUpdatedState(LocalOpenSource.current)
    val haptics = LocalHapticFeedback.current
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated = remember(text, links, linkColor) { withLinks(text, links, linkColor) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var truncated by remember { mutableStateOf(false) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    // The gestures outlive a recomposition; they must call what is current.
    val open by rememberUpdatedState(onOpen)
    val openLink by rememberUpdatedState(onOpenLink)
    val hold by rememberUpdatedState(onLongPress)

    Column(modifier) {
        // Not ClickableText: that keeps a hold for itself, and the preview needs it.
        Text(
            text = annotated,
            style = style.copy(color = MaterialTheme.colorScheme.onSurface),
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = {
                layout = it
                if (!expanded) truncated = it.hasVisualOverflow
            },
            modifier = Modifier.pointerInput(annotated) {
                detectTapGestures(
                    onLongPress = {
                        hold?.let {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            it()
                        }
                    },
                    onTap = { position ->
                        val offset = layout?.getOffsetForPosition(position) ?: return@detectTapGestures
                        val url = annotated.getStringAnnotations(URL_TAG, offset, offset).firstOrNull()?.item
                        val source = links.find { offset in it.start until it.end }?.source(text)
                        when {
                            source != null -> openSource(source)
                            url == null -> open?.invoke()
                            isFacebook(Uri.parse(url)) -> openLink(url)
                            else -> openExternally(context, Uri.parse(url))
                        }
                    },
                )
            },
        )
        if (truncated || expanded) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Λιγότερα" else "Περισσότερα")
            }
        }
    }
}

/** One photo as it is (within reason), edge to edge. Several stand apart, the first one
 *  large: as many as fit a row under it, or [all] of them where the post is open. */
@Composable
fun MediaBlock(
    media: List<FeedMedia>,
    onHold: (() -> Unit)? = null,
    all: Boolean = false,
    onTap: (FeedMedia) -> Unit,
) {
    val first = media.first()
    val ratio = if (first.width > 0 && first.height > 0) first.width.toFloat() / first.height else 1.4f
    val large = Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.8f, 2f))
    if (media.size == 1) {
        MediaTile(first, large, onHold = onHold, onTap = { onTap(first) })
        return
    }
    val corners = Modifier.clip(RoundedCornerShape(12.dp))
    val rest = media.drop(1)
    val shown = if (all) rest else rest.take(3)
    val perRow = if (all) 2 else shown.size
    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MediaTile(first, large.then(corners), onHold = onHold, onTap = { onTap(first) })
        shown.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { item ->
                    MediaTile(
                        item,
                        // One alone in its row is as wide as two.
                        Modifier.weight(1f).aspectRatio(if (row.size == 1) 1.6f else 1f).then(corners),
                        hiddenCount = if (item === shown.last()) rest.size - shown.size else 0,
                        onHold = onHold,
                        onTap = { onTap(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaTile(
    media: FeedMedia,
    modifier: Modifier,
    hiddenCount: Int = 0,
    onHold: (() -> Unit)? = null,
    iconSize: Dp = 32.dp,
    onTap: () -> Unit,
) {
    Box(
        modifier.background(MaterialTheme.colorScheme.outlineVariant).pressable(onTap, onHold),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = media.uri,
            contentDescription = if (media.isVideo) "Βίντεο" else "Φωτογραφία",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (hiddenCount > 0) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), Alignment.Center) {
                Text("+$hiddenCount", color = Color.White, style = MaterialTheme.typography.headlineSmall)
            }
        } else if (media.isVideo) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(iconSize / 3)
                    .size(iconSize),
            )
        }
    }
}

@Composable
fun LinkCard(link: FeedLink, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable { openExternally(context, Uri.parse(link.url)) },
    ) {
        if (link.image != null) {
            AsyncImage(
                model = link.image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(1.9f),
            )
        }
        Column(Modifier.padding(12.dp)) {
            Text(
                Uri.parse(link.url).host.orEmpty().removePrefix("www."),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (link.title != null) {
                Text(
                    link.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PostFooter(post: FeedPost, showComments: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (showComments) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    Icons.Outlined.ChatBubbleOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
                Text(
                    when (val comments = post.comments ?: 0) {
                        1 -> "1 σχόλιο"
                        else -> "$comments σχόλια"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        MyReaction(post.id, post.myReaction, 22.dp)
    }
}

/** Opens a person, page or group named in a text; given by the app as a whole, since a
 *  text can be anywhere. */
val LocalOpenSource = staticCompositionLocalOf<(PostSource) -> Unit> { {} }

private fun withLinks(text: String, links: List<TextLink>, color: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    links.forEach {
        addStyle(SpanStyle(color = color), it.start, it.end)
        addStringAnnotation(URL_TAG, it.url, it.start, it.end)
    }
    val matcher = Patterns.WEB_URL.matcher(text)
    while (matcher.find()) {
        val found = matcher.group()
        // Without a scheme the pattern also matches things like "v15.2.is" mid-sentence.
        if (!found.startsWith("http://") && !found.startsWith("https://") && !found.startsWith("www.")) continue
        val url = if (found.startsWith("www.")) "https://$found" else found
        addStyle(SpanStyle(color = color, textDecoration = TextDecoration.Underline), matcher.start(), matcher.end())
        addStringAnnotation(URL_TAG, url, matcher.start(), matcher.end())
    }
}
