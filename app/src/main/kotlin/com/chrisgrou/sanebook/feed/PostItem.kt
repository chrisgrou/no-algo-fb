package com.chrisgrou.sanebook.feed

import android.net.Uri
import android.text.format.DateUtils
import android.util.Patterns
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.chrisgrou.sanebook.web.isFacebook
import com.chrisgrou.sanebook.web.openExternally

private const val COLLAPSED_LINES = 8
private const val URL_TAG = "url"

/** One post. Tapping anything that isn't a picture, a link or "more" opens it, unless
 *  [onOpen] is null: then it is the one already open, and has no source button either. */
@Composable
fun PostItem(
    post: FeedPost,
    showReactions: Boolean,
    onOpen: (() -> Unit)?,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
    onOpenSource: (PostSource) -> Unit,
    fullText: Boolean = false,
    byAuthor: Boolean = false,
    sourceAction: @Composable () -> Unit = {},
) {
    Column(
        Modifier.fillMaxWidth().clickable(enabled = onOpen != null) { onOpen?.invoke() }.padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PostHeader(post, byAuthor, onOpenSource, sourceAction)
        BodyContent(post.body, fullText, onOpen, onOpenLink, onOpenMedia)
        post.shared?.let { shared ->
            Column(
                Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                shared.author?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier
                            .clickable(enabled = shared.authorUrl != null) { shared.authorSource()?.let(onOpenSource) }
                            .padding(horizontal = 16.dp),
                    )
                }
                BodyContent(shared, fullText, onOpen, onOpenLink, onOpenMedia)
            }
        }
        PostFooter(post, showReactions)
    }
}

@Composable
private fun PostHeader(
    post: FeedPost,
    byAuthor: Boolean,
    onOpenSource: (PostSource) -> Unit,
    sourceAction: @Composable () -> Unit,
) {
    val asGroup = post.group != null && !byAuthor
    val author = post.body.authorSource()
    val main = if (asGroup) post.groupSource() else author
    val openMain = Modifier.clickable(enabled = main != null) { main?.let(onOpenSource) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Square for a group, round for a person or page.
        Avatar(
            name = if (asGroup) post.source else post.body.author.orEmpty(),
            picture = if (asGroup) post.groupPicture else post.body.authorPicture,
            shape = if (asGroup) RoundedCornerShape(10.dp) else CircleShape,
            modifier = openMain,
        )
        Column(Modifier.weight(1f)) {
            Text(
                if (asGroup) post.source else post.body.author.orEmpty(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = openMain,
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
        sourceAction()
    }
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
fun relativeTime(seconds: Long): String? = remember(seconds) {
    if (seconds == 0L) {
        null
    } else {
        DateUtils.getRelativeTimeSpanString(
            seconds * 1000,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS,
        ).toString()
    }
}

@Composable
fun Avatar(name: String, picture: String?, shape: Shape, modifier: Modifier = Modifier, size: Dp = 42.dp) {
    Box(
        Modifier.size(size).clip(shape).then(modifier).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        // Stays visible underneath when there is no picture or it doesn't load.
        Text(
            name.firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty(),
            style = MaterialTheme.typography.titleMedium,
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
private fun BodyContent(
    body: PostBody,
    fullText: Boolean,
    onOpen: (() -> Unit)?,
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
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    if (body.media.isNotEmpty()) MediaBlock(body.media) { onOpenMedia(body.media, it) }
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
) {
    val context = LocalContext.current
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated = remember(text, linkColor) { withLinks(text, linkColor) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var truncated by remember { mutableStateOf(false) }

    Column(modifier) {
        ClickableText(
            text = annotated,
            style = style.copy(color = MaterialTheme.colorScheme.onSurface),
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow },
            onClick = { offset ->
                val url = annotated.getStringAnnotations(URL_TAG, offset, offset).firstOrNull()?.item
                when {
                    url == null -> onOpen?.invoke()
                    isFacebook(Uri.parse(url)) -> onOpenLink(url)
                    else -> openExternally(context, Uri.parse(url))
                }
            },
        )
        if (truncated || expanded) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Λιγότερα" else "Περισσότερα")
            }
        }
    }
}

/** One photo as it is (within reason); several as a big one over a row of small ones. */
@Composable
fun MediaBlock(media: List<FeedMedia>, onTap: (FeedMedia) -> Unit) {
    val first = media.first()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val ratio = if (first.width > 0 && first.height > 0) first.width.toFloat() / first.height else 1.4f
        MediaTile(
            first,
            Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.8f, 2f)),
            onTap = { onTap(first) },
        )
        val rest = media.drop(1)
        if (rest.isNotEmpty()) {
            val shown = rest.take(3)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                shown.forEachIndexed { index, item ->
                    MediaTile(
                        item,
                        Modifier.weight(1f).aspectRatio(if (shown.size == 1) 1.6f else 1f),
                        hiddenCount = if (index == shown.lastIndex) rest.size - shown.size else 0,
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
    onTap: () -> Unit,
) {
    Box(
        modifier.background(MaterialTheme.colorScheme.outlineVariant).clickable(onClick = onTap),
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
                    .padding(12.dp)
                    .size(32.dp),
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
private fun PostFooter(post: FeedPost, showReactions: Boolean) {
    val parts = buildList {
        val reactions = post.reactions ?: 0
        if (showReactions && reactions > 0) add(if (reactions == 1) "1 αντίδραση" else "$reactions αντιδράσεις")
        val comments = post.comments ?: 0
        add(
            when (comments) {
                0 -> "Κανένα σχόλιο"
                1 -> "1 σχόλιο"
                else -> "$comments σχόλια"
            },
        )
    }
    Text(
        parts.joinToString(" · "),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

private fun withLinks(text: String, color: Color): AnnotatedString = buildAnnotatedString {
    append(text)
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
