package com.chrisgrou.sanebook.feed

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.chrisgrou.sanebook.sources.SourceMatcher
import com.chrisgrou.sanebook.sources.SourcesViewModel
import kotlinx.coroutines.launch

// Start fetching when this many posts are left below the last visible one.
private const val LOAD_AHEAD = 6
// Batches fetched in a row without a single post passing the filter before stopping to
// ask: otherwise a short source list would page through the whole feed on its own.
private const val MAX_FRUITLESS_LOADS = 5

/**
 * The feed. Opens on the user's own list; the other two views show what the list leaves
 * out, with a button on every post to let its source in. Reading only: a post opens on
 * Facebook's own page for comments, reactions and video.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    feeds: Feeds,
    sourcesViewModel: SourcesViewModel,
    onOpenPost: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSources: () -> Unit,
    onLogin: () -> Unit,
    onSavePhoto: (String) -> Unit,
) {
    val sources by sourcesViewModel.sources.collectAsState()
    val hideReactions by sourcesViewModel.hideReactions.collectAsState()
    var viewer by remember { mutableStateOf<Pair<List<FeedMedia>, Int>?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val view = feeds.view
    val controller = remember(view.page) { feeds.controllerFor(view) }
    val filtered = view == FeedView.Mine
    val listState = if (filtered) controller.filteredListState else controller.fullListState
    val posts = controller.posts
    val status = controller.status

    // Worked out once per source rather than per row on every scroll frame.
    val listed = remember(posts, sources) {
        val matcher = SourceMatcher(sources.orEmpty())
        posts.map { it.source }.distinct().filter { it in matcher }.toSet()
    }
    val visible = remember(posts, listed, filtered) {
        if (filtered) posts.filter { it.source in listed } else posts
    }
    // Index of the first post already seen last time; the divider goes above it.
    val seenFrom = remember(visible, controller.seenUntilSeconds) {
        visible.indexOfFirst { it.timeSeconds in 1..controller.seenUntilSeconds }
    }
    val noSources = filtered && sources?.isEmpty() == true

    BackHandler(enabled = !filtered) { feeds.view = FeedView.Mine }
    DisposableEffect(controller) {
        controller.onShown()
        onDispose { controller.onHidden() }
    }

    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - LOAD_AHEAD
        }
    }
    var fruitlessLoads by remember(visible.size, view) { mutableIntStateOf(0) }
    LaunchedEffect(view, nearEnd, status, visible.size, posts.size, noSources) {
        if (nearEnd && !noSources && status == FeedStatus.Idle && fruitlessLoads < MAX_FRUITLESS_LOADS) {
            fruitlessLoads++
            controller.loadMore()
        }
    }
    val loadMore = {
        fruitlessLoads = 0
        controller.loadMore()
    }

    // Both directions can be undone: one is a single tap while scrolling, the other makes
    // posts disappear.
    fun changeSource(name: String, add: Boolean) {
        if (add) sourcesViewModel.add(listOf(name)) else sourcesViewModel.remove(name)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                message = if (add) "Στις πηγές σου: $name" else "Αφαιρέθηκε: $name",
                actionLabel = "Αναίρεση",
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) {
                if (add) sourcesViewModel.remove(name) else sourcesViewModel.add(listOf(name))
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("SaneBook", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        IconButton(onClick = controller::refresh) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Ανανέωση")
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Filled.Settings, contentDescription = "Ρυθμίσεις")
                        }
                    },
                )
                SingleChoiceSegmentedButtonRow(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                ) {
                    FeedView.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = option == view,
                            onClick = { feeds.view = option },
                            shape = SegmentedButtonDefaults.itemShape(index, FeedView.entries.size),
                            icon = {},
                        ) { Text(option.label, maxLines = 1) }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            // Behind the list, at full size: Facebook only loads more posts in a page that
            // is laid out and, as far as it can tell, on screen. Between loads it isn't
            // drawn at all, so it takes nothing from scrolling. Not paused or hidden
            // instead: Facebook notices that, and refreshes the feed when it ends.
            val loading = status == FeedStatus.Loading || status == FeedStatus.LoadingMore
            key(controller) {
                AndroidView(
                    factory = { viewContext ->
                        FrameLayout(viewContext).apply {
                            (controller.webView.parent as? ViewGroup)?.removeView(controller.webView)
                            addView(controller.webView)
                        }
                    },
                    onRelease = { it.removeAllViews() },
                    modifier = Modifier.fillMaxSize().clipToBounds()
                        .graphicsLayer { alpha = if (loading) 1f else 0f },
                )
            }
            Surface(Modifier.fillMaxSize()) {
                when {
                    status == FeedStatus.NeedsLogin -> Message(
                        "Το Facebook ζητάει σύνδεση ή επιβεβαίωση.",
                        "Σύνδεση",
                        onLogin,
                    )
                    noSources -> NoSources(
                        onImport = onOpenSources,
                        onBrowse = { feeds.view = FeedView.Following },
                    )
                    visible.isEmpty() -> EmptyFeed(
                        status = status,
                        hasHidden = posts.isNotEmpty(),
                        onRetry = controller::refresh,
                        onLoadMore = loadMore,
                    )
                    else -> LazyColumn(Modifier.fillMaxSize(), state = listState) {
                        itemsIndexed(
                            visible,
                            key = { _, post -> post.id },
                            // Rows are reused among posts laid out alike, which is cheaper.
                            contentType = { _, post -> post.body.media.size.coerceAtMost(4) },
                        ) { index, post ->
                            if (index == seenFrom && index > 0) SeenDivider()
                            PostItem(
                                post = post,
                                isSource = post.source in listed,
                                showReactions = !hideReactions,
                                onAddSource = { changeSource(post.source, add = true) },
                                onRemoveSource = { changeSource(post.source, add = false) },
                                onOpen = { post.url?.let(onOpenPost) },
                                onOpenPost = onOpenPost,
                                onOpenPhoto = { media, photoIndex -> viewer = media to photoIndex },
                            )
                            HorizontalDivider(
                                thickness = 6.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )
                        }
                        item(contentType = "footer") {
                            ListFooter(status, onRetry = controller::refresh, onLoadMore = loadMore)
                        }
                    }
                }
            }
            if (status == FeedStatus.Loading && visible.isNotEmpty()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }

    viewer?.let { (media, index) ->
        PhotoViewer(media, index, onSave = onSavePhoto, onDismiss = { viewer = null })
    }
}

@Composable
private fun SeenDivider() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
        Text(
            "Από εδώ και κάτω τα έχεις δει",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ListFooter(status: FeedStatus, onRetry: () -> Unit, onLoadMore: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (status) {
            FeedStatus.Loading, FeedStatus.LoadingMore -> CircularProgressIndicator()
            FeedStatus.Failed -> {
                Text("Η ανανέωση απέτυχε")
                OutlinedButton(onClick = onRetry) { Text("Δοκίμασε ξανά") }
            }
            else -> {
                if (status == FeedStatus.NoMore) Text("Δεν ήρθαν άλλα ποστ")
                OutlinedButton(onClick = onLoadMore) { Text("Φόρτωσε κι άλλα") }
            }
        }
    }
}

@Composable
private fun EmptyFeed(status: FeedStatus, hasHidden: Boolean, onRetry: () -> Unit, onLoadMore: () -> Unit) {
    when {
        status == FeedStatus.Loading || status == FeedStatus.LoadingMore -> Message(
            if (hasHidden) "Ψάχνω ποστ από τις πηγές σου…" else "Φορτώνει…",
            busy = true,
        )
        hasHidden -> Message("Κανένα από τα ποστ που φορτώθηκαν δεν είναι από τις πηγές σου.", "Ψάξε πιο πίσω", onLoadMore)
        else -> Message("Δεν φορτώθηκαν ποστ. Έλεγξε τη σύνδεσή σου στο διαδίκτυο.", "Δοκίμασε ξανά", onRetry)
    }
}

@Composable
private fun NoSources(onImport: () -> Unit, onBrowse: () -> Unit) {
    Message(
        "Η λίστα σου είναι άδεια. Διάλεξε πηγές από τα ποστ όσων ακολουθείς, ή φέρε τη λίστα από το παλιό SaneBook.",
        "Διάλεξε από όσα ακολουθώ",
        onBrowse,
    ) {
        OutlinedButton(onClick = onImport) { Text("Εισαγωγή ή προσθήκη με όνομα") }
    }
}

/** A screenful of nothing but an explanation and what to do about it. */
@Composable
private fun Message(
    text: String,
    action: String? = null,
    onAction: () -> Unit = {},
    busy: Boolean = false,
    extra: @Composable () -> Unit = {},
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        if (busy) CircularProgressIndicator()
        Text(text, textAlign = TextAlign.Center)
        if (action != null) Button(onClick = onAction) { Text(action) }
        extra()
    }
}
