package com.chrisgrou.sanebook.feed

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * A held post, whole, in the middle of the screen, without leaving the feed. Scrolls inside
 * itself when it is long; a tap on it opens it, a tap beside it goes back.
 */
@Composable
fun PostPreview(
    post: FeedPost,
    byAuthor: Boolean,
    isListed: Boolean?,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
    onOpenShared: (FeedPost) -> Unit,
    onAdd: () -> Unit = {},
    onRemove: () -> Unit = {},
) {
    fun leave(then: () -> Unit) {
        onDismiss()
        then()
    }
    val open = { leave(onOpen) }
    val openSource = { source: PostSource -> leave { onOpenSource(source) } }
    val openLink = { url: String -> leave { onOpenLink(url) } }
    val openMedia = { media: List<FeedMedia>, tapped: FeedMedia -> leave { onOpenMedia(media, tapped) } }
    val asGroup = post.group != null && !byAuthor

    Held(
        onDismiss = onDismiss,
        card = {
            Row(
                Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PostAvatar(post, byAuthor, openSource)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(
                        if (asGroup) post.source else post.body.author.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(
                            post.body.author.takeIf { asGroup },
                            relativeTime(post.timeSeconds),
                            post.comments?.let { if (it == 1) "1 σχόλιο" else "$it σχόλια" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MyReaction(post.myReaction, 22.dp)
                PostMenu(post, isListed, openLink, onAdd = { leave(onAdd) }, onRemove = { leave(onRemove) })
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .clickable(onClick = open)
                    .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BodyContent(post.body, true, open, null, openLink, openMedia)
                post.shared?.let { shared ->
                    SharedPost(shared, true, { leave { onOpenShared(it) } }, null, openLink, openMedia, openSource)
                }
            }
        },
        actions = {
            val author = post.body.authorSource()
            // Takes what the buttons leave, so a long name can't push them out.
            Box(Modifier.weight(1f)) {
                ProfileChip(post.body.author, post.body.authorPicture, author?.let { { openSource(it) } })
            }
            CopyButton(post.body.text.ifBlank { post.shared?.text.orEmpty() })
            FilledTonalButton(onClick = open) {
                Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Σχόλια", modifier = Modifier.padding(start = 8.dp))
            }
        },
    )
}

/** The same for a held comment. */
@Composable
fun CommentPreview(
    comment: PostComment,
    onDismiss: () -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
) {
    fun leave(then: () -> Unit) {
        onDismiss()
        then()
    }
    Held(
        onDismiss = onDismiss,
        card = {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Avatar(comment.body.author.orEmpty(), comment.body.authorPicture, CircleShape, size = 32.dp)
                    Text(
                        comment.body.author.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                BodyContent(
                    comment.body,
                    true,
                    null,
                    null,
                    { url -> leave { onOpenLink(url) } },
                    { media, tapped -> leave { onOpenMedia(media, tapped) } },
                )
            }
        },
        actions = {
            val author = comment.body.authorSource()
            Box(Modifier.weight(1f)) {
                ProfileChip(
                    comment.body.author,
                    comment.body.authorPicture,
                    author?.let { { leave { onOpenSource(it) } } },
                )
            }
            CopyButton(comment.body.text)
        },
    )
}

/** A card with its actions under it, over the darkened screen. */
@Composable
private fun Held(
    onDismiss: () -> Unit,
    card: @Composable ColumnScope.() -> Unit,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(if (shown) 1f else 0f, tween(180), label = "preview")

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                .systemBarsPadding()
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.fillMaxWidth().graphicsLayer {
                    alpha = progress
                    scaleX = 0.93f + 0.07f * progress
                    scaleY = scaleX
                },
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Takes what the actions leave, and no more than it needs.
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .clickable(remember { MutableInteractionSource() }, indication = null) {},
                ) { Column(content = card) }
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        content = actions,
                    )
                }
            }
        }
    }
}

/** Who wrote. Shown even where Facebook gives nowhere to go. */
@Composable
private fun ProfileChip(name: String?, picture: String?, onClick: (() -> Unit)?) {
    if (name == null) return
    Row(
        Modifier.clickable(enabled = onClick != null) { onClick?.invoke() }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Avatar(name, picture, CircleShape, size = 28.dp, textStyle = MaterialTheme.typography.labelMedium)
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (onClick != null) {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun CopyButton(text: String) {
    if (text.isBlank()) return
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    IconButton(onClick = {
        clipboard.setText(AnnotatedString(text))
        Toast.makeText(context, "Αντιγράφηκε", Toast.LENGTH_SHORT).show()
    }) {
        Icon(
            Icons.Filled.ContentCopy,
            contentDescription = "Αντιγραφή",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
