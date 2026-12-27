package com.chrisgrou.sanebook.feed

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chrisgrou.sanebook.sources.SourcesViewModel
import com.chrisgrou.sanebook.sources.hasSource

private const val POSTS_AHEAD = 4

/** Everything one group, page or person has posted, whether or not it is on the list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceScreen(
    source: PostSource,
    controller: FeedController,
    sourcesViewModel: SourcesViewModel,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onOpenPost: (FeedPost) -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (FeedPost, List<FeedMedia>, FeedMedia) -> Unit,
    onSendDiagnostics: () -> Unit,
    onCompose: (FeedPost) -> Unit,
) {
    val sources by sourcesViewModel.sources.collectAsState()
    val layout by sourcesViewModel.layout.collectAsState()
    var held by remember { mutableStateOf<String?>(null) }
    val posts = controller.posts
    val status = controller.status
    val listState = controller.fullListState
    var menuOpen by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)
    DisposableEffect(controller) {
        controller.onShown()
        onDispose { controller.onHidden() }
    }

    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - POSTS_AHEAD
        }
    }
    // Stops by itself: a request that brings nothing leaves the status at NoMore.
    LaunchedEffect(nearEnd, status, posts.size) {
        if (nearEnd && status == FeedStatus.Idle) controller.loadMore()
    }

    val bar = TopAppBarDefaults.enterAlwaysScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        topBar = {
            TopAppBar(
                scrollBehavior = bar,
                colors = plainBar(),
                title = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω") }
                },
                actions = {
                    IconButton(onClick = controller::refresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Ανανέωση")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Περισσότερα")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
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
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            HiddenPage(
                controller.webView,
                loading = status == FeedStatus.Loading || status == FeedStatus.LoadingMore,
            )
            Surface(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    item(key = "header", contentType = "header") {
                        SourceHeader(
                            source = source,
                            isListed = sources.orEmpty().hasSource(source.name),
                            onAdd = { sourcesViewModel.add(listOf(source.name)) },
                            onRemove = { sourcesViewModel.remove(source.name) },
                            onOpenOnFacebook = { onOpenLink(source.url) },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    items(posts, key = { it.id }, contentType = { it.body.media.size.coerceAtMost(4) }) { post ->
                        Box {
                            PostItem(
                                post = post,
                                layout = layout,
                                onLongPress = { held = post.id },
                                // In a group the interesting name is who wrote, not the group again.
                                byAuthor = true,
                                onOpenShared = onOpenPost,
                                onOpen = { onOpenPost(post) },
                                onOpenSource = { if (it.url != source.url) onOpenSource(it) },
                                onOpenLink = onOpenLink,
                                onOpenMedia = { media, tapped -> onOpenMedia(post, media, tapped) },
                            )
                            if (held == post.id) {
                                PostActions(
                                    post = post,
                                    onDismiss = { held = null },
                                    onOpen = { onOpenPost(post) },
                                    onOpenSource = { if (it.url != source.url) onOpenSource(it) },
                                    onOpenLink = onOpenLink,
                                    onCompose = { onCompose(post) },
                                )
                            }
                        }
                        PostDivider(layout)
                    }
                    item(key = "footer", contentType = "footer") {
                        if (status == FeedStatus.NeedsLogin) {
                            OutlinedButton(onClick = onLogin, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                                Text("Το Facebook ζητάει σύνδεση")
                            }
                        } else {
                            ListFooter(
                                status,
                                failedText = "Δεν ήρθαν ποστ. Ίσως δεν είναι ορατά σε εσένα.",
                                onRetry = controller::refresh,
                                onLoadMore = controller::loadMore,
                            )
                        }
                    }
                }
            }
            BackToTop(listState, bar, Modifier.align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun SourceHeader(
    source: PostSource,
    isListed: Boolean,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onOpenOnFacebook: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Avatar(
                name = source.name,
                picture = source.picture,
                shape = if (source.isGroup) RoundedCornerShape(16.dp) else CircleShape,
                size = 64.dp,
            )
            Column(Modifier.weight(1f)) {
                Text(source.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    listOf(
                        if (source.isGroup) "Ομάδα" else "Προφίλ ή σελίδα",
                        if (isListed) "στις πηγές σου" else "εκτός λίστας",
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SourceAction(source.name, isListed, onAdd, onRemove)
        }
        OutlinedButton(onClick = onOpenOnFacebook) { Text("Πληροφορίες και φωτογραφίες στο Facebook") }
    }
}
