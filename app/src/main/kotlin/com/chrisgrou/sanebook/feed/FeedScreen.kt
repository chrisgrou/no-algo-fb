package com.chrisgrou.sanebook.feed

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.chrisgrou.sanebook.sources.FeedLayout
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
 * out, with a button on every post to let its source in.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    feeds: Feeds,
    sourcesViewModel: SourcesViewModel,
    onOpenPost: (FeedPost) -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (FeedPost, List<FeedMedia>, FeedMedia) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSources: () -> Unit,
    onLogin: () -> Unit,
    onSearch: () -> Unit,
    onCompose: (FeedPost) -> Unit,
    onNotifications: () -> Unit,
    /** The open list of notifications, hung under the bar. */
    notifications: @Composable () -> Unit,
) {
    val sources by sourcesViewModel.sources.collectAsState()
    val layout by sourcesViewModel.layout.collectAsState()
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
    val unwanted by sourcesViewModel.unwanted.collectAsState()
    val visible = remember(posts, listed, filtered, unwanted) {
        val left = unwanted ?: return@remember emptyList()
        val now = System.currentTimeMillis()
        posts.filter { (!filtered || it.source in listed) && !left.covers(it, now) }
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

    // The post whose actions are showing.
    var held by remember { mutableStateOf<String?>(null) }
    val pull = rememberPullToRefreshState()
    if (pull.isRefreshing) {
        LaunchedEffect(Unit) { controller.refresh() }
    }
    LaunchedEffect(status) {
        if (status != FeedStatus.Loading) pull.endRefresh()
    }

    // Out of the way while reading on, back at the first move the other way.
    val bar = TopAppBarDefaults.enterAlwaysScrollBehavior()
    LaunchedEffect(view, visible.isEmpty()) { bar.state.heightOffset = 0f }

    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        topBar = {
            FeedTopBar(
                view = view,
                layout = layout,
                onView = { feeds.view = it },
                onLayout = sourcesViewModel::setLayout,
                onSearch = onSearch,
                onNotifications = {
                    // Facebook takes them for seen from here on, and so does the bell.
                    controller.unread = 0
                    onNotifications()
                },
                unread = controller.unread,
                scrollBehavior = bar,
                onSettings = onOpenSettings,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).clipToBounds().nestedScroll(pull.nestedScrollConnection)) {
            notifications()
            HiddenPage(
                controller.webView,
                loading = status == FeedStatus.Loading || status == FeedStatus.LoadingMore,
            )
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
                            Box {
                                PostItem(
                                    post = post,
                                    layout = layout,
                                    onOpen = { onOpenPost(post) },
                                    onLongPress = { held = post.id },
                                    onOpenSource = onOpenSource,
                                    onOpenLink = onOpenLink,
                                    onOpenMedia = { media, tapped -> onOpenMedia(post, media, tapped) },
                                    isListed = post.source in listed,
                                    onOpenShared = onOpenPost,
                                    onAdd = { changeSource(post.source, add = true) },
                                    onRemove = { changeSource(post.source, add = false) },
                                )
                                if (held == post.id) {
                                    PostActions(
                                        post = post,
                                        onDismiss = { held = null },
                                        onOpen = { onOpenPost(post) },
                                        onOpenSource = onOpenSource,
                                        onOpenLink = onOpenLink,
                                        onCompose = { onCompose(post) },
                                    )
                                }
                            }
                            PostDivider(layout)
                        }
                        item(contentType = "footer") {
                            ListFooter(status, onRetry = controller::refresh, onLoadMore = loadMore)
                        }
                    }
                }
            }
            if (status == FeedStatus.Loading && visible.isNotEmpty() && !pull.isRefreshing) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            // Only while in use: at rest this version of it leaves a grey disc behind.
            if (pull.isRefreshing || pull.progress > 0f) {
                PullToRefreshContainer(pull, Modifier.align(Alignment.TopCenter))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedTopBar(
    view: FeedView,
    layout: FeedLayout,
    onView: (FeedView) -> Unit,
    onLayout: (FeedLayout) -> Unit,
    onSearch: () -> Unit,
    onNotifications: () -> Unit,
    onSettings: () -> Unit,
    unread: Int = 0,
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    TopAppBar(
        scrollBehavior = scrollBehavior,
        colors = plainBar(),
        title = { ViewTitle(view, layout, onView, onLayout) },
        actions = {
            IconButton(onClick = onSearch) {
                Icon(Icons.Outlined.Search, contentDescription = "Αναζήτηση")
            }
            // Beside the button and not in it: buttons cut off what leaves their circle.
            Box {
                IconButton(onClick = onNotifications) {
                    Icon(Icons.Outlined.Notifications, contentDescription = "Ειδοποιήσεις")
                }
                if (unread > 0) {
                    Badge(
                        Modifier.align(Alignment.TopStart).padding(start = 25.dp, top = 5.dp),
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) { Text(if (unread > 99) "99+" else "$unread") }
                }
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Outlined.Settings, contentDescription = "Ρυθμίσεις")
            }
        },
    )
}

/** The same colour whether something is scrolled under it or not. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun plainBar() = TopAppBarDefaults.topAppBarColors(
    scrolledContainerColor = MaterialTheme.colorScheme.surface,
)

/** Which view this is, as the title; the other views and the two layouts drop down from it. */
@Composable
private fun ViewTitle(
    view: FeedView,
    layout: FeedLayout,
    onView: (FeedView) -> Unit,
    onLayout: (FeedLayout) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clickable { open = true }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(view.label, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Άλλη προβολή")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            FeedView.entries.forEach { option ->
                Choice(option.label, option == view) {
                    open = false
                    onView(option)
                }
            }
            HorizontalDivider()
            FeedLayout.entries.forEach { option ->
                Choice(option.label, option == layout) {
                    open = false
                    onLayout(option)
                }
            }
        }
    }
}

@Composable
private fun Choice(label: String, chosen: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal) },
        trailingIcon = if (chosen) {
            { Icon(Icons.Filled.Check, contentDescription = "Επιλεγμένο") }
        } else {
            null
        },
        onClick = onClick,
    )
}

/** A thick band between large posts, a hairline between compact ones. */
@Composable
fun PostDivider(layout: FeedLayout) {
    if (layout == FeedLayout.Large) {
        HorizontalDivider(thickness = 7.dp, color = MaterialTheme.colorScheme.surfaceVariant)
    } else {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
fun ListFooter(
    status: FeedStatus,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    failedText: String = "Η ανανέωση απέτυχε",
) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (status) {
            FeedStatus.Loading, FeedStatus.LoadingMore -> CircularProgressIndicator()
            FeedStatus.Failed -> {
                Text(failedText, textAlign = TextAlign.Center)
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
