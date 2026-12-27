package com.chrisgrou.sanebook.feed

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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

/** One post with its comments. Reading only: liking and answering happen on Facebook's
 *  own page, a tap away at the bottom. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostScreen(
    controller: CommentsController,
    showReactions: Boolean,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
    onSendDiagnostics: () -> Unit,
) {
    val post = controller.post
    val rows = controller.rows
    val status = controller.status
    val listState = controller.listState
    var menuOpen by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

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
                title = { Text(post.source, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Περισσότερα")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Φόρτωση των σχολίων ξανά") },
                                onClick = {
                                    menuOpen = false
                                    controller.load()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Αποστολή διαγνωστικών") },
                                onClick = {
                                    menuOpen = false
                                    onSendDiagnostics()
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            post.url?.let { url ->
                Surface(tonalElevation = 2.dp) {
                    TextButton(
                        onClick = { onOpenLink(url) },
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
                    ) { Text("Like ή σχόλιο στο Facebook") }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            HiddenPage(
                controller.webView,
                loading = status == FeedStatus.Loading || status == FeedStatus.LoadingMore ||
                    controller.loadingReplies.isNotEmpty(),
            )
            Surface(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    item(key = "post", contentType = "post") {
                        PostItem(
                            post = post,
                            showReactions = showReactions,
                            fullText = true,
                            onOpen = null,
                            onOpenSource = onOpenSource,
                            onOpenLink = onOpenLink,
                            onOpenMedia = onOpenMedia,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    item(key = "sort", contentType = "sort") { SortRow(controller.sort, controller::changeSort) }
                    items(rows, key = { it.comment.id }, contentType = { "comment" }) { row ->
                        CommentItem(row, showReactions, onOpenSource, onOpenLink, onOpenMedia)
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
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SortRow(sort: CommentSort, onChange: (CommentSort) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Σχόλια", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        CommentSort.entries.forEach { option ->
            FilterChip(selected = option == sort, onClick = { onChange(option) }, label = { Text(option.label) })
        }
    }
}

@Composable
private fun CommentItem(
    row: CommentRow,
    showReactions: Boolean,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (List<FeedMedia>, FeedMedia) -> Unit,
) {
    val comment = row.comment
    val author = comment.body.authorSource()
    val openAuthor = Modifier.clickable(enabled = author != null) { author?.let(onOpenSource) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp + 28.dp * row.depth.coerceAtMost(MAX_INDENT), end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Avatar(
            name = comment.body.author.orEmpty(),
            picture = comment.body.authorPicture,
            shape = CircleShape,
            modifier = openAuthor,
            size = if (row.depth == 0) 36.dp else 28.dp,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                comment.body.author.orEmpty(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = openAuthor,
            )
            if (comment.body.text.isNotBlank()) {
                PostText(
                    comment.body.text,
                    style = MaterialTheme.typography.bodyMedium,
                    collapsedLines = COMMENT_LINES,
                    onOpen = null,
                    onOpenLink = onOpenLink,
                )
            }
            if (comment.body.media.isNotEmpty()) {
                Box(Modifier.fillMaxWidth(0.7f)) {
                    MediaBlock(comment.body.media) { onOpenMedia(comment.body.media, it) }
                }
            }
            comment.body.link?.let { LinkCard(it) }
            val reactions = comment.reactions ?: 0
            Text(
                listOfNotNull(
                    relativeTime(comment.timeSeconds),
                    "♥ $reactions".takeIf { showReactions && reactions > 0 },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
            FeedStatus.Loading, FeedStatus.LoadingMore -> CircularProgressIndicator()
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
                accountedFor < expected -> {
                    Text(
                        "Ήρθαν $accountedFor από τα $expected σχόλια που μετράει το Facebook.",
                        textAlign = TextAlign.Center,
                    )
                    OutlinedButton(onClick = controller::loadMore) { Text("Ψάξε κι άλλα") }
                }
                else -> Text("Αυτά ήταν όλα", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
