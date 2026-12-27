package com.chrisgrou.sanebook.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.outlined.GifBox
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

private const val MOST_NAMES = 4
private const val GIFS_AHEAD = 4

// How far the field grows by itself, so that comments stay in sight above, keyboard and all.
private const val FIELD_SHARE = 0.25f
private val LOWEST = 68.dp

// Of the place it is in, what a field pulled larger leaves: the title, some of the comments
// and its own buttons.
private val LEFT_ABOVE = 230.dp

/** What a comment can carry besides text, and what is offered while it is written. */
class WritingExtras(
    val attachment: Attachment? = null,
    /** Whether the post takes them. */
    val photo: Boolean = false,
    val gif: Boolean = false,
    val mentions: List<Mention> = emptyList(),
    val suggestions: List<NameSuggestion> = emptyList(),
    /** Null while no GIF is being chosen. */
    val gifs: List<Gif>? = null,
    val gifQuery: String = "",
    val caret: Int? = null,
    /** Told the text before the cursor whenever that changes. */
    val onBeforeCaret: (String) -> Unit = {},
    val onPickName: (NameSuggestion, cursor: Int) -> Unit = { _, _ -> },
    val onPhoto: () -> Unit = {},
    val onSearchGifs: (String) -> Unit = {},
    val onMoreGifs: () -> Unit = {},
    val onCloseGifs: () -> Unit = {},
    val onPickGif: (Gif) -> Unit = {},
    val onDropAttachment: () -> Unit = {},
)

/**
 * Where a comment or a reply is written, with the post's reaction beside it. While writing,
 * the field takes the whole width and grows with the text. The list above ends where this
 * begins, so nothing in it is ever out of reach. The handle on top makes the field as tall
 * as wanted until what was being written is sent.
 */
@Composable
internal fun ReplyBar(
    text: String,
    onText: (String) -> Unit,
    replyingTo: String?,
    onCancelReply: () -> Unit,
    sending: Boolean,
    error: String?,
    onSend: () -> Unit,
    onOpenOnFacebook: () -> Unit,
    reaction: Int?,
    onReact: (Int?) -> Unit,
    focusRequest: Int = 0,
    editing: Boolean = false,
    extras: WritingExtras = WritingExtras(),
) {
    var picking by remember { mutableStateOf(false) }
    var cursor by remember { mutableIntStateOf(0) }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val writing = keyboard || text.isNotEmpty() || extras.attachment != null || replyingTo != null || editing || sending
    var pulled by remember { mutableStateOf<Dp?>(null) }
    var fieldHeight by remember { mutableIntStateOf(0) }
    LaunchedEffect(writing) { if (!writing) pulled = null }
    val density = LocalDensity.current
    BoxWithConstraints {
        val most = maxOf(maxHeight - with(density) { WindowInsets.ime.getBottom(density).toDp() } - LEFT_ABOVE, LOWEST)
        val tallest = minOf((LocalConfiguration.current.screenHeightDp * FIELD_SHARE).dp, most).coerceAtLeast(LOWEST)
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
                if (writing) {
                    val pull = rememberDraggableState { delta ->
                        with(density) { pulled = ((pulled ?: fieldHeight.toDp()) - delta.toDp()).coerceIn(LOWEST, most) }
                    }
                    Box(
                        Modifier.fillMaxWidth().height(24.dp).draggable(pull, Orientation.Vertical).semantics { contentDescription = "Ύψος πεδίου" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)))
                    }
                }
                if (picking) {
                    Box(Modifier.padding(horizontal = 6.dp)) {
                        ReactionRow(reaction) {
                            picking = false
                            onReact(it)
                        }
                    }
                }
                AnimatedVisibility(replyingTo != null || editing) {
                    Row(Modifier.padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (editing) "Επεξεργασία του σχολίου σου" else "Απάντηση σε ${replyingTo.orEmpty()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onCancelReply) {
                            Icon(Icons.Filled.Close, contentDescription = "Ακύρωση")
                        }
                    }
                }
                if (error != null) {
                    Row(Modifier.padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onOpenOnFacebook) { Text("Facebook") }
                    }
                }
                if (extras.gifs != null) {
                    GifPanel(extras.gifs, extras.gifQuery, extras.onSearchGifs, extras.onMoreGifs, extras.onPickGif, extras.onCloseGifs)
                }
                Names(extras.suggestions) { extras.onPickName(it, cursor) }
                extras.attachment?.takeIf { !editing }?.let { AttachmentRow(it, text.isNotBlank(), sending, extras.onDropAttachment) }
                Row(
                    Modifier.padding(start = 12.dp, end = 12.dp, top = if (writing) 6.dp else 9.dp, bottom = if (writing) 0.dp else 9.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(22.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .then(
                                pulled?.takeIf { writing }?.let { Modifier.height(it.coerceAtMost(most)) }
                                    ?: Modifier.heightIn(min = if (writing) LOWEST else 44.dp, max = tallest),
                            )
                            .onSizeChanged { fieldHeight = it.height }
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        contentAlignment = if (writing) Alignment.TopStart else Alignment.CenterStart,
                    ) {
                        WritingField(
                            text = text,
                            onText = onText,
                            hint = if (replyingTo == null) "Γράψε σχόλιο…" else "Γράψε απάντηση…",
                            enabled = !sending,
                            focusRequest = focusRequest,
                            keyboard = keyboard,
                            // All of a field pulled larger can be touched to write.
                            modifier = if (pulled != null && writing) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
                            caret = extras.caret,
                            onCaret = { cursor = it },
                            names = remember(text, extras.mentions) { mentionRanges(text, extras.mentions).map { it.first } },
                        )
                    }
                    if (!writing) {
                        IconButton(onClick = { picking = !picking }) {
                            val mine = reaction?.let { Reaction.entries.getOrNull(it) }
                            if (mine != null) {
                                ReactionIcon(mine, 26.dp)
                            } else {
                                Icon(Icons.Outlined.ThumbUp, contentDescription = "Αντίδραση")
                            }
                        }
                    }
                }
                LaunchedEffect(text, cursor) { extras.onBeforeCaret(text.take(cursor)) }
                if (writing) {
                    Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        val tint = MaterialTheme.colorScheme.onSurfaceVariant
                        if (extras.photo && !editing) {
                            IconButton(onClick = extras.onPhoto, enabled = !sending) {
                                Icon(Icons.Outlined.Image, contentDescription = "Φωτογραφία", tint = tint)
                            }
                        }
                        if (extras.gif && !editing) {
                            IconButton(
                                onClick = { if (extras.gifs == null) extras.onSearchGifs("") else extras.onCloseGifs() },
                                enabled = !sending,
                            ) {
                                Icon(Icons.Outlined.GifBox, contentDescription = "GIF", tint = if (extras.gifs != null) MaterialTheme.colorScheme.primary else tint)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (sending) {
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                        } else {
                            val ready = text.isNotBlank() || extras.attachment != null && !editing
                            IconButton(onClick = onSend, enabled = ready) {
                                Icon(
                                    Icons.Filled.Send,
                                    contentDescription = "Αποστολή",
                                    tint = if (ready) MaterialTheme.colorScheme.primary else tint.copy(alpha = 0.4f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Names(names: List<NameSuggestion>, onPick: (NameSuggestion) -> Unit) {
    names.take(MOST_NAMES).forEach { person ->
        Row(
            Modifier.fillMaxWidth().clickable { onPick(person) }.padding(horizontal = 18.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Avatar(person.name, person.picture, CircleShape, size = 32.dp, textStyle = MaterialTheme.typography.labelLarge)
            Column {
                Text(person.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (person.detail.isNotBlank()) {
                    Text(
                        person.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun AttachmentRow(attachment: Attachment, hasText: Boolean, sending: Boolean, onDrop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            model = when (attachment) {
                is Attachment.Photo -> attachment.uri
                is Attachment.Animated -> attachment.gif.src
            },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Text(
            when {
                attachment is Attachment.Photo -> "Φωτογραφία"
                hasText -> "Το GIF στέλνεται μόνο του. Το κείμενο μένει για μετά."
                else -> "GIF"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDrop, enabled = !sending) { Icon(Icons.Filled.Close, contentDescription = "Αφαίρεση") }
    }
}

@Composable
private fun GifPanel(
    gifs: List<Gif>,
    query: String,
    onSearch: (String) -> Unit,
    onMore: () -> Unit,
    onPick: (Gif) -> Unit,
    onClose: () -> Unit,
) {
    val grid = rememberLazyGridState()
    val nearEnd by remember {
        derivedStateOf {
            val info = grid.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - GIFS_AHEAD
        }
    }
    LaunchedEffect(nearEnd, gifs.size) { if (nearEnd) onMore() }
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = onSearch,
                placeholder = { Text("Αναζήτηση GIF") },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Κλείσιμο") }
        }
        Box(Modifier.fillMaxWidth().height(200.dp).padding(top = 8.dp), contentAlignment = Alignment.Center) {
            if (gifs.isEmpty()) CircularProgressIndicator()
            LazyVerticalGrid(
                GridCells.Fixed(3),
                state = grid,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(gifs) { gif ->
                    AsyncImage(
                        model = gif.src,
                        contentDescription = gif.label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(96.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { onPick(gif) },
                    )
                }
            }
        }
    }
}
