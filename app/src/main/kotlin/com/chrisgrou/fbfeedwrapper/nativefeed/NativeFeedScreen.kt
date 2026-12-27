package com.chrisgrou.fbfeedwrapper.nativefeed

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.chrisgrou.fbfeedwrapper.debug.shareDebugText
import com.chrisgrou.fbfeedwrapper.settings.FeedDisplayPreferences
import com.chrisgrou.fbfeedwrapper.settings.SettingsViewModel

// Start fetching when this many posts are left below the last visible one.
private const val LOAD_AHEAD = 6
// Batches fetched in a row without a single post passing the filter before stopping to
// ask: otherwise a short source list would page through the whole feed on its own.
private const val MAX_FRUITLESS_LOADS = 5

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F6F5C),
    secondaryContainer = Color(0xFFD5EBE3),
    onSecondaryContainer = Color(0xFF0B3D31),
    background = Color(0xFFFBFCFA),
    surface = Color(0xFFFBFCFA),
    onSurface = Color(0xFF1A1D1B),
    onSurfaceVariant = Color(0xFF5C6460),
    outlineVariant = Color(0xFFDFE4E0),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD1BA),
    secondaryContainer = Color(0xFF1F4A3E),
    onSecondaryContainer = Color(0xFFCDEBE1),
    background = Color(0xFF111413),
    surface = Color(0xFF111413),
    onSurface = Color(0xFFE4E8E5),
    onSurfaceVariant = Color(0xFF9CA5A0),
    outlineVariant = Color(0xFF2B312E),
)

/**
 * The native feed: posts read by [NativeFeedController], drawn by us. Reading only — a
 * post opens on Facebook's own page for comments, reactions and video. The classic feed
 * is untouched and one tap (or Back) away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NativeFeedScreen(
    controller: NativeFeedController,
    settingsViewModel: SettingsViewModel,
    displayPreferences: FeedDisplayPreferences,
    onOpenPost: (String) -> Unit,
    onOpenClassic: () -> Unit,
    onSaveImage: (String) -> Unit,
) {
    val context = LocalContext.current
    val allowed by settingsViewModel.allowedPages.collectAsState()
    val hideReactions by displayPreferences.hideReactions.collectAsState()
    val onlyMine = controller.onlyAllowed
    var menuOpen by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<Pair<List<FeedMedia>, Int>?>(null) }

    val posts = controller.posts
    val status = controller.status
    val visible = remember(posts, allowed, onlyMine) {
        if (onlyMine) posts.filter { it.source in allowed } else posts
    }
    // Index of the first post already seen last time; the divider goes above it.
    val seenFrom = remember(visible, controller.seenUntilSeconds) {
        visible.indexOfFirst { it.timeSeconds <= controller.seenUntilSeconds }
    }

    BackHandler(onBack = onOpenClassic)
    DisposableEffect(controller) {
        controller.onShown()
        onDispose { controller.onHidden() }
    }

    val nearEnd by remember(controller) {
        derivedStateOf {
            val info = controller.listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - LOAD_AHEAD
        }
    }
    var fruitlessLoads by remember(visible.size, onlyMine) { mutableIntStateOf(0) }
    LaunchedEffect(nearEnd, status, visible.size, posts.size) {
        if (nearEnd && status == FeedStatus.Idle && fruitlessLoads < MAX_FRUITLESS_LOADS) {
            fruitlessLoads++
            controller.loadMore()
        }
    }

    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Feed", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        FilterChip(
                            selected = onlyMine,
                            onClick = { controller.showOnlyAllowed(!onlyMine) },
                            label = { Text("Οι πηγές μου") },
                        )
                        IconButton(onClick = controller::refresh) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Ανανέωση")
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Περισσότερα")
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Κλασικό feed") },
                                    onClick = {
                                        menuOpen = false
                                        onOpenClassic()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Αποστολή διαγνωστικών") },
                                    onClick = {
                                        menuOpen = false
                                        controller.diagnose { shareDebugText(context, "native_feed", it) }
                                    },
                                )
                            }
                        }
                    },
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                // Behind the list, at full size: Facebook only loads more posts in a page
                // that is laid out and, as far as it can tell, on screen.
                AndroidView(
                    factory = { viewContext ->
                        FrameLayout(viewContext).apply {
                            (controller.webView.parent as? ViewGroup)?.removeView(controller.webView)
                            addView(controller.webView)
                        }
                    },
                    onRelease = { it.removeAllViews() },
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                )
                Surface(Modifier.fillMaxSize()) {
                    if (visible.isEmpty()) {
                        EmptyFeed(
                            status = status,
                            filtered = posts.isNotEmpty(),
                            onRetry = controller::refresh,
                            onLoadMore = {
                                fruitlessLoads = 0
                                controller.loadMore()
                            },
                            onOpenClassic = onOpenClassic,
                        )
                    } else {
                        LazyColumn(Modifier.fillMaxSize(), state = controller.listState) {
                            itemsIndexed(
                                visible,
                                key = { _, post -> post.id },
                                contentType = { _, _ -> "post" },
                            ) { index, post ->
                                if (index == seenFrom && index > 0) SeenDivider()
                                PostItem(
                                    post = post,
                                    showReactions = !hideReactions,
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
                                ListFooter(status) {
                                    fruitlessLoads = 0
                                    if (status == FeedStatus.Failed) controller.refresh() else controller.loadMore()
                                }
                            }
                        }
                    }
                }
                if (status == FeedStatus.Loading && posts.isNotEmpty()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }

        viewer?.let { (media, index) ->
            PhotoViewer(media, index, onSave = onSaveImage, onDismiss = { viewer = null })
        }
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
private fun ListFooter(status: FeedStatus, onLoadMore: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (status) {
            FeedStatus.Loading, FeedStatus.LoadingMore -> CircularProgressIndicator()
            FeedStatus.NeedsLogin -> Text("Το Facebook ζητάει σύνδεση. Άνοιξε το κλασικό feed από το μενού.")
            else -> {
                if (status == FeedStatus.NoMore) Text("Δεν ήρθαν άλλα ποστ")
                if (status == FeedStatus.Failed) Text("Η ανανέωση απέτυχε")
                OutlinedButton(onClick = onLoadMore) {
                    Text(if (status == FeedStatus.Failed) "Δοκίμασε ξανά" else "Φόρτωσε κι άλλα")
                }
            }
        }
    }
}

@Composable
private fun EmptyFeed(
    status: FeedStatus,
    filtered: Boolean,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenClassic: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        when (status) {
            FeedStatus.Loading, FeedStatus.LoadingMore -> {
                CircularProgressIndicator()
                Text(if (filtered) "Ψάχνω ποστ από τις πηγές σου…" else "Φορτώνει το feed σου…")
            }
            FeedStatus.NeedsLogin -> {
                Text(
                    "Το Facebook ζητάει σύνδεση ή επιβεβαίωση. Κάν' την από το κλασικό feed και γύρνα εδώ.",
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onOpenClassic) { Text("Άνοιγμα κλασικού feed") }
            }
            else -> if (filtered) {
                Text("Κανένα από τα ποστ που φορτώθηκαν δεν είναι από τις πηγές σου.", textAlign = TextAlign.Center)
                Button(onClick = onLoadMore) { Text("Ψάξε πιο πίσω") }
            } else {
                Text("Δεν φορτώθηκαν ποστ. Έλεγξε τη σύνδεσή σου και δοκίμασε ξανά.", textAlign = TextAlign.Center)
                Button(onClick = onRetry) { Text("Δοκίμασε ξανά") }
                OutlinedButton(onClick = onOpenClassic) { Text("Άνοιγμα κλασικού feed") }
            }
        }
    }
}
