package com.chrisgrou.sanebook.feed

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Delete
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/**
 * What can be done with a held post, in a small card beside it. Put it in the same box as
 * the post: that is what it is placed against.
 */
@Composable
fun PostActions(
    post: FeedPost,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onCompose: () -> Unit,
    /** The post's own screen, whose page a reaction can use. */
    open: CommentsController? = null,
) {
    fun leave(then: () -> Unit) {
        onDismiss()
        then()
    }
    val interactions = LocalInteractions.current
    Held(
        onDismiss,
        reactions = {
            ReactionRow(interactions?.reactionTo(post.id, post.myReaction)) { picked ->
                onDismiss()
                interactions?.react(post, null, picked, open)
            }
        },
    ) {
        val author = post.body.authorSource()
        // Takes what the buttons leave, so a long name can't push them out.
        Box(Modifier.weight(1f)) {
            ProfileChip(post.body.author, post.body.authorPicture, author?.let { { leave { onOpenSource(it) } } })
        }
        // A page's or profile's post can be passed on; a group's is seen by its members
        // only, so there the text is what is worth having. A comment's copy sits here too.
        val text = post.body.text.ifBlank { post.shared?.text.orEmpty() }
        val link = post.url?.takeIf { post.group == null }
        if (link != null) {
            val context = LocalContext.current
            IconButton(onClick = {
                onDismiss()
                shareLink(context, link)
            }) {
                Icon(
                    Icons.Filled.Share,
                    contentDescription = "Κοινοποίηση συνδέσμου",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            CopyButton(text, onDismiss)
        }
        FilledTonalButton(onClick = { leave(onCompose) }) {
            Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Σχόλιο", modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** The same for a held comment. */
@Composable
fun CommentActions(
    comment: PostComment,
    open: CommentsController,
    onDismiss: () -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val interactions = LocalInteractions.current
    Held(
        onDismiss,
        reactions = {
            ReactionRow(interactions?.reactionTo(comment.id, comment.myReaction)) { picked ->
                onDismiss()
                interactions?.react(open.post, comment, picked, open)
            }
        },
    ) {
        val author = comment.body.authorSource()
        Box(Modifier.weight(1f)) {
            // Nobody needs the way to their own profile, and its place goes to the buttons.
            if (!comment.mine) {
                ProfileChip(
                    comment.body.author,
                    comment.body.authorPicture,
                    author?.let {
                        {
                            onDismiss()
                            onOpenSource(it)
                        }
                    },
                )
            }
        }
        CopyButton(comment.body.text, onDismiss)
        if (comment.mine) {
            IconButton(onClick = {
                onDismiss()
                onEdit()
            }) {
                Icon(
                    Icons.Filled.Edit,
                    contentDescription = "Επεξεργασία",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = {
                onDismiss()
                onDelete()
            }) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = "Διαγραφή",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        FilledTonalButton(onClick = {
            onDismiss()
            onReply()
        }) {
            Icon(Icons.Filled.Reply, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Απάντηση", modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Under what was held if it fits there, else over it, else at the foot of the screen. */
private class BesideAnchor(private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = (windowSize.width - popupContentSize.width) / 2
        val lowest = windowSize.height - popupContentSize.height - margin * 4
        val y = when {
            anchorBounds.bottom <= lowest -> anchorBounds.bottom
            anchorBounds.top - popupContentSize.height >= margin * 6 -> anchorBounds.top - popupContentSize.height
            else -> lowest
        }
        return IntOffset(x, y)
    }
}

@Composable
private fun Held(
    onDismiss: () -> Unit,
    reactions: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(if (shown) 1f else 0f, tween(140), label = "actions")
    val margin = with(LocalDensity.current) { 8.dp.roundToPx() }

    Popup(
        popupPositionProvider = remember(margin) { BesideAnchor(margin) },
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 8.dp,
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = progress
                    scaleX = 0.94f + 0.06f * progress
                    scaleY = scaleX
                },
        ) {
            Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                reactions()
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    content = actions,
                )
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
private fun CopyButton(text: String, onCopied: () -> Unit) {
    if (text.isBlank()) return
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    IconButton(onClick = {
        clipboard.setText(AnnotatedString(text))
        Toast.makeText(context, "Αντιγράφηκε", Toast.LENGTH_SHORT).show()
        onCopied()
    }) {
        Icon(
            Icons.Filled.ContentCopy,
            contentDescription = "Αντιγραφή",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
