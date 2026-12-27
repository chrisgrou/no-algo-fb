package com.chrisgrou.sanebook.feed

import androidx.activity.compose.BackHandler
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private const val COMMENTS_AHEAD = 5
private const val COMMENT_LINES = 12
private const val MAX_INDENT = 2
// Up to this many replies open by themselves.
private const val AUTO_REPLIES = 3

/** One post with its comments, and the box to answer in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostScreen(
    controller: CommentsController,
    isListed: Boolean,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenPost: (FeedPost) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
    onSendDiagnostics: () -> Unit,
    /** Opened to write: the box takes the keyboard. */
    compose: Boolean = false,
    /** Given when shown over another screen: makes it a whole one. */
    onExpand: (() -> Unit)? = null,
) {
    val post = controller.post
    val rows = controller.rows
    val status = controller.status
    val listState = controller.listState
    // Facebook's own count lags behind, and can say none above comments that are there.
    val count = maxOf(post.comments ?: 0, rows.size + rows.sumOf { it.hiddenReplies })
    var held by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<PostComment?>(null) }
    val interactions = LocalInteractions.current
    val box = remember { FocusRequester() }
    var wantsBox by remember { mutableStateOf(compose) }
    LaunchedEffect(wantsBox) {
        if (wantsBox) {
            box.requestFocus()
            wantsBox = false
        }
    }
    fun replyTo(comment: PostComment) {
        controller.answer(comment)
        wantsBox = true
    }
    // Opened for one comment, as from a notification: it is the first under the post. Under
    // a tall post it is brought up, with the end of the post still showing over it.
    LaunchedEffect(controller) {
        val wanted = controller.wantedComment ?: return@LaunchedEffect
        // The post may take longer to come than the comment, and pushes it down.
        val index = snapshotFlow {
            if (controller.post.body.author == null) -1 else controller.rows.indexOfFirst { it.comment.id == wanted }
        }.first { it >= 0 }
        // Pictures take their height at once, texts with the next frame.
        delay(300)
        val info = listState.layoutInfo
        val height = info.viewportEndOffset - info.viewportStartOffset
        val item = info.visibleItemsInfo.find { it.key == wanted }
        if (item == null || item.offset + item.size > info.viewportEndOffset) {
            // After the post and the line with the order.
            listState.animateScrollToItem(index + 2, -(height * 0.45f).toInt())
        }
    }
    val pull = rememberPullToRefreshState()
    fun refresh() {
        if (interactions != null) interactions.refresh(controller) else controller.load()
    }
    if (pull.isRefreshing) {
        LaunchedEffect(Unit) {
            refresh()
            // Refused while something is being sent.
            if (controller.status != FeedStatus.Loading) pull.endRefresh()
        }
    }
    LaunchedEffect(status) {
        if (status != FeedStatus.Loading) pull.endRefresh()
    }

    BackHandler(onBack = onBack)

    toDelete?.let { comment ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Διαγραφή σχολίου;") },
            text = { Text(comment.body.text, maxLines = 4, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    interactions?.delete(controller, comment)
                }) { Text("Διαγραφή", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Άκυρο") } },
        )
    }

    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - COMMENTS_AHEAD
        }
    }
    // Stops by itself: a request that brings nothing leaves the status at NoMore.
    LaunchedEffect(nearEnd, status, rows.size) {
        if (nearEnd && status == FeedStatus.Idle) controller.loadMore()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        if (onExpand == null) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω")
                        } else {
                            Icon(Icons.Filled.Close, contentDescription = "Κλείσιμο")
                        }
                    }
                },
                actions = {
                    if (onExpand != null) {
                        IconButton(onClick = onExpand) {
                            Icon(
                                Icons.Filled.OpenInFull,
                                contentDescription = "Σε όλη την οθόνη",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    PostMenu(post, isListed, onOpenLink, onAdd, onRemove) { close ->
                        DropdownMenuItem(
                            text = { Text("Ανανέωση") },
                            onClick = {
                                close()
                                refresh()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Αποστολή διαγνωστικών") },
                            onClick = {
                                close()
                                onSendDiagnostics()
                            },
                        )
                    }
                },
            )
        },
        bottomBar = {
            post.url?.let { url ->
                ReplyBar(
                    text = controller.draft,
                    onText = { controller.draft = it },
                    replyingTo = controller.replyTo?.body?.author,
                    editing = controller.editing != null,
                    onCancelReply = { controller.answer(null) },
                    sending = controller.sending,
                    error = controller.sendError,
                    onSend = { interactions?.send(controller) },
                    onOpenOnFacebook = { onOpenLink(url) },
                    reaction = interactions?.reactionTo(post.id, post.myReaction) ?: post.myReaction,
                    onReact = { interactions?.react(post, null, it, controller) },
                    focus = box,
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).clipToBounds().nestedScroll(pull.nestedScrollConnection)) {
            HiddenPage(
                controller.webView,
                loading = status == FeedStatus.Loading || status == FeedStatus.LoadingMore ||
                    controller.pending > 0 ||
                    controller.loadingReplies.isNotEmpty(),
            )
            Surface(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    item(key = "post", contentType = "post") {
                      if (post.body.author == null) {
                          UnknownPost(status, onOpen = { post.url?.let(onOpenLink) })
                      } else Box {
                        PostItem(
                            post = post,
                            fullText = true,
                            onOpen = null,
                            onOpenSource = onOpenSource,
                            onOpenLink = onOpenLink,
                            onOpenMedia = onOpenMedia,
                            onOpenShared = onOpenPost,
                            onLongPress = { held = post.id },
                        )
                        if (held == post.id) {
                            PostActions(
                                post = post,
                                onDismiss = { held = null },
                                onOpen = {},
                                onOpenSource = onOpenSource,
                                onOpenLink = onOpenLink,
                                onCompose = {
                                    controller.answer(null)
                                    wantsBox = true
                                },
                                open = controller,
                            )
                        }
                      }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    // Nothing to count or order where there are none.
                    if (post.comments != 0 || rows.isNotEmpty()) {
                        item(key = "sort", contentType = "sort") {
                            SortRow(count.takeIf { it > 0 || post.comments != null }, controller.sort, controller::changeSort)
                        }
                    }
                    items(rows, key = { it.comment.id }, contentType = { "comment" }) { row ->
                        val leaving = interactions != null && row.comment.id in interactions.deleting
                        Box(
                            Modifier
                                .alpha(if (leaving) 0.4f else 1f)
                                .background(
                                    if (row.comment.id == controller.wantedComment) {
                                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                                    } else {
                                        Color.Transparent
                                    },
                                ),
                        ) {
                            CommentItem(
                                row,
                                { held = row.comment.id },
                                onOpenSource,
                                onOpenLink,
                                onOpenMedia,
                                onReply = { replyTo(row.comment) },
                            )
                            if (held == row.comment.id) {
                                CommentActions(
                                    row.comment,
                                    controller,
                                    { held = null },
                                    onOpenSource,
                                    onReply = { replyTo(row.comment) },
                                    onEdit = {
                                        controller.startEditing(row.comment)
                                        wantsBox = true
                                    },
                                    onDelete = { toDelete = row.comment },
                                )
                            }
                        }
                        if (row.hiddenReplies in 1..AUTO_REPLIES) {
                            LaunchedEffect(row.comment.id) { controller.autoLoadReplies(row.comment.id) }
                        }
                        if (row.hiddenReplies > 0) {
                            RepliesButton(
                                count = row.hiddenReplies,
                                loading = row.comment.id in controller.loadingReplies,
                                failed = row.comment.id in controller.failedReplies,
                                onClick = { controller.loadReplies(row.comment.id) },
                            )
                        }
                    }
                    item(key = "footer", contentType = "footer") {
                        CommentsFooter(controller, onLogin)
                    }
                }
            }
            if (pull.isRefreshing || pull.progress > 0f) {
                PullToRefreshContainer(pull, Modifier.align(Alignment.TopCenter))
            }
        }
    }
}

/** In place of a post whose own page hasn't told about it, or not in a way known here. */
@Composable
private fun UnknownPost(status: FeedStatus, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (status == FeedStatus.Loading) {
            CircularProgressIndicator()
        } else {
            Text("Το ίδιο το ποστ δεν διαβάστηκε εδώ.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = onOpen) { Text("Άνοιγμα στο Facebook") }
        }
    }
}

@Composable
internal fun SortRow(count: Int?, sort: CommentSort, onChange: (CommentSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            when (count) {
                null -> "Σχόλια"
                1 -> "1 σχόλιο"
                else -> "$count σχόλια"
            },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Box {
            TextButton(onClick = { open = true }) {
                Text(sort.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = "Σειρά σχολίων",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                CommentSort.entries.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(option.label, fontWeight = if (option == sort) FontWeight.SemiBold else FontWeight.Normal)
                        },
                        onClick = {
                            open = false
                            onChange(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun CommentItem(
    row: CommentRow,
    onHold: () -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
    onReply: () -> Unit = {},
) {
    val comment = row.comment
    val author = comment.body.authorSource()
    val openAuthor = Modifier.clickable(enabled = author != null) { author?.let(onOpenSource) }
    val depth = row.depth.coerceAtMost(MAX_INDENT)
    val line = MaterialTheme.colorScheme.outlineVariant
    // Sliding a comment to the right by its picture answers it. Only from there: anywhere
    // else it got in the way of scrolling.
    var slid by remember { mutableFloatStateOf(0f) }
    val reply by rememberUpdatedState(onReply)
    val haptics = LocalHapticFeedback.current
    val far = with(LocalDensity.current) { 56.dp.toPx() }
    val pictureEnd = with(LocalDensity.current) { (18.dp + 28.dp * depth + 40.dp).toPx() }
    Row(
        Modifier
            .fillMaxWidth()
            // Listened to here and not on the picture, which moves away under the finger.
            .pointerInput(comment.id, pictureEnd) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.position.x > pictureEnd) return@awaitEachGesture
                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                        ?: return@awaitEachGesture
                    val finished = horizontalDrag(start.id) { change ->
                        val next = (slid + change.positionChange().x).coerceIn(0f, far * 1.3f)
                        if (slid < far && next >= far) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        slid = next
                        change.consume()
                    }
                    if (finished && slid >= far) reply()
                    slid = 0f
                }
            }
            .offset { IntOffset(slid.roundToInt(), 0) }
            .pressable(onTap = null, onHold = onHold)
            // The line beside a reply, saying whose thread it belongs to.
            .drawBehind {
                if (depth > 0) {
                    val x = (34.dp + 28.dp * (depth - 1)).toPx()
                    drawLine(line, Offset(x, 4.dp.toPx()), Offset(x, size.height - 4.dp.toPx()), 2.dp.toPx())
                }
            }
            .padding(start = 18.dp + 28.dp * depth, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Avatar(
            name = comment.body.author.orEmpty(),
            picture = comment.body.authorPicture,
            shape = CircleShape,
            modifier = openAuthor,
            size = if (row.depth == 0) 34.dp else 28.dp,
            textStyle = MaterialTheme.typography.labelLarge,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    comment.body.author.orEmpty(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).then(openAuthor),
                )
                relativeTime(comment.timeSeconds)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                MyReaction(comment.id, comment.myReaction, 18.dp)
            }
            if (comment.body.text.isNotBlank()) {
                PostText(
                    comment.body.text,
                    style = MaterialTheme.typography.bodyMedium,
                    collapsedLines = COMMENT_LINES,
                    onOpen = null,
                    onOpenLink = onOpenLink,
                    onLongPress = onHold,
                    links = comment.body.textLinks,
                )
            }
            if (comment.body.media.isNotEmpty()) {
                Box(Modifier.fillMaxWidth(0.7f)) {
                    MediaBlock(comment.body.media, onHold) { onOpenMedia(comment.body.media, it) }
                }
            }
            comment.body.link?.let { LinkCard(it) }
        }
    }
}

/** Where a comment or a reply is written, with the post's reaction beside it. */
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
    focus: FocusRequester = remember { FocusRequester() },
    editing: Boolean = false,
) {
    var picking by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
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
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = onText,
                    enabled = !sending,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    maxLines = 5,
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    decorationBox = { field ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(22.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .heightIn(min = 44.dp)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            if (text.isEmpty()) {
                                Text(
                                    if (replyingTo == null) "Γράψε σχόλιο…" else "Γράψε απάντηση…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            field()
                        }
                    },
                )
                when {
                    sending -> Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                    text.isNotBlank() || replyingTo != null || editing -> IconButton(onClick = onSend, enabled = text.isNotBlank()) {
                        Icon(Icons.Filled.Send, contentDescription = "Αποστολή")
                    }
                    else -> IconButton(onClick = { picking = !picking }) {
                        val mine = reaction?.let { Reaction.entries.getOrNull(it) }
                        if (mine != null) {
                            ReactionIcon(mine, 26.dp)
                        } else {
                            Icon(Icons.Outlined.ThumbUp, contentDescription = "Αντίδραση")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepliesButton(count: Int, loading: Boolean, failed: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = !loading, modifier = Modifier.padding(start = 50.dp)) {
        Text(
            when {
                loading -> "Φορτώνουν οι απαντήσεις…"
                failed -> "Οι απαντήσεις δεν ήρθαν. Δοκίμασε ξανά"
                count == 1 -> "Δες 1 απάντηση"
                else -> "Δες $count απαντήσεις"
            },
        )
    }
}

@Composable
private fun CommentsFooter(controller: CommentsController, onLogin: () -> Unit) {
    val rows = controller.rows
    val expected = controller.post.comments ?: 0
    // What the reply buttons above still offer isn't missing.
    val accountedFor = rows.size + rows.sumOf { it.hiddenReplies }
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (controller.status) {
            FeedStatus.Loading, FeedStatus.LoadingMore ->
                if (controller.post.comments == 0 && rows.isEmpty()) {
                    Text("Κανένα σχόλιο ακόμα", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    CircularProgressIndicator()
                }
            FeedStatus.NeedsLogin -> {
                Text("Το Facebook ζητάει σύνδεση ή επιβεβαίωση.", textAlign = TextAlign.Center)
                OutlinedButton(onClick = onLogin) { Text("Σύνδεση") }
            }
            FeedStatus.Failed -> {
                Text("Τα σχόλια δεν φορτώθηκαν.", textAlign = TextAlign.Center)
                OutlinedButton(onClick = controller::load) { Text("Δοκίμασε ξανά") }
            }
            FeedStatus.Idle, FeedStatus.NoMore -> when {
                rows.isEmpty() -> Text("Κανένα σχόλιο ακόμα")
                // Facebook counts some it shows to nobody, so a few missing mean nothing.
                expected - accountedFor > maxOf(2, expected / 10) ->
                    TextButton(onClick = controller::loadMore) { Text("Φόρτωσε κι άλλα σχόλια") }
                else -> Unit
            }
        }
    }
}
