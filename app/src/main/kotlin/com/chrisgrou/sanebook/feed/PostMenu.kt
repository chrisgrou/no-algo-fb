package com.chrisgrou.sanebook.feed

import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.chrisgrou.sanebook.sources.LocalChoices
import com.chrisgrou.sanebook.sources.MuteFor

/**
 * The ⋮ of a post. Above, what is done with the post; below, what is done about seeing it
 * and its like, unless [onHidden] is null: where everything is shown anyway.
 */
@Composable
fun PostMenu(
    post: FeedPost,
    isListed: Boolean?,
    onOpenLink: (String) -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onHidden: (() -> Unit)?,
    extra: @Composable (close: () -> Unit) -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(
            Icons.Filled.MoreVert,
            contentDescription = "Περισσότερα",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (open) AtFoot({ open = false }) { PostMenuContent(post, isListed, onOpenLink, onAdd, onRemove, onHidden, { open = false }, extra) }
}

/** A card at the foot of the screen, wherever it was asked for. */
@Composable
private fun AtFoot(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val margin = with(LocalDensity.current) { 28.dp.roundToPx() }
    Popup(
        popupPositionProvider = remember(margin) {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect,
                    windowSize: IntSize,
                    layoutDirection: LayoutDirection,
                    popupContentSize: IntSize,
                ) = IntOffset(
                    (windowSize.width - popupContentSize.width) / 2,
                    windowSize.height - popupContentSize.height - margin,
                )
            }
        },
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 12.dp,
            modifier = Modifier.padding(horizontal = 10.dp).fillMaxWidth(),
        ) { Box(Modifier.animateContentSize()) { content() } }
    }
}

@Composable
internal fun PostMenuContent(
    post: FeedPost,
    isListed: Boolean?,
    onOpenLink: (String) -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onHidden: (() -> Unit)?,
    onClose: () -> Unit,
    extra: @Composable (close: () -> Unit) -> Unit = {},
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val choices = LocalChoices.current
    val saved = choices?.savedIds?.collectAsState()?.value.orEmpty().contains(post.id)
    var muting by remember { mutableStateOf(false) }

    fun choose(action: () -> Unit) {
        onClose()
        action()
    }
    if (muting) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { muting = false }) {
                    Icon(Icons.Filled.KeyboardArrowLeft, contentDescription = "Πίσω")
                }
                Text(
                    "Σίγαση: ${post.source}",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 16.dp),
                )
            }
            MuteFor.entries.forEach { length ->
                Text(
                    length.label,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            choose {
                                choices?.mute(post.source, length)
                                onHidden?.invoke()
                            }
                        }
                        .padding(start = 48.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                )
            }
            Text(
                "Μένει στις πηγές σου. Τη βρίσκεις στις Ρυθμίσεις.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }
        return
    }
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            val text = post.body.text.ifBlank { post.shared?.text.orEmpty() }
            val button = Modifier.weight(1f)
            post.url?.let { url ->
                Button(Icons.Outlined.Link, "Σύνδεσμος", button) { choose { shareLink(context, url) } }
            }
            if (text.isNotBlank()) {
                Button(Icons.Filled.ContentCopy, "Αντιγραφή", button) {
                    choose {
                        clipboard.setText(AnnotatedString(text))
                        Toast.makeText(context, "Αντιγράφηκε", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            Button(
                if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                if (saved) "Κρατημένο" else "Για αργότερα",
                button,
            ) { choose { choices?.setSaved(post, !saved) } }
            post.url?.let { url ->
                Button(Icons.Filled.OpenInNew, "Facebook", button) { choose { onOpenLink(url) } }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        if (onHidden != null) {
            MenuRow(Icons.Outlined.VisibilityOff, "Απόκρυψη αυτού του ποστ") {
                choose {
                    choices?.hide(post)
                    onHidden()
                }
            }
            MenuRow(
                Icons.Outlined.NotificationsOff,
                "Σίγαση: ${post.source}",
                "Για λίγο ή μέχρι να το αλλάξεις",
                further = true,
            ) { muting = true }
            val author = post.body.author
            if (post.group != null && author != null) {
                MenuRow(Icons.Outlined.PersonOff, "Χωρίς ποστ από $author", "Μόνο σε αυτή την ομάδα") {
                    choose {
                        choices?.muteAuthor(post.source, author)
                        onHidden()
                    }
                }
            }
        }
        when (isListed) {
            true -> MenuRow(Icons.Outlined.RemoveCircleOutline, "Αφαίρεση από τις πηγές μου") { choose(onRemove) }
            false -> MenuRow(Icons.Outlined.AddCircleOutline, "Προσθήκη στις πηγές μου") { choose(onAdd) }
            null -> Unit
        }
        extra(onClose)
    }
}

@Composable
private fun Button(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clickable(onClick = onClick).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(23.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
fun MenuRow(
    icon: ImageVector,
    title: String,
    detail: String? = null,
    further: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(23.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (further) {
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
