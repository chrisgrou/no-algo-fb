package com.chrisgrou.sanebook.feed

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.chrisgrou.sanebook.sources.FeedLayout
import com.chrisgrou.sanebook.sources.hasSource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.Normalizer

private const val MAX_POSTS = 30
private const val RESULTS_AHEAD = 4
private val MARKS = Regex("\\p{M}+")

/** Ignoring case and accents: Greek is often typed without them. */
private fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase()

/** While typing, looks through the user's list and the posts already read. Asked to, it shows
 *  what Facebook's own search finds. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    controller: SearchController,
    feeds: Feeds,
    sources: Set<String>,
    onBack: () -> Unit,
    onOpenPost: (FeedPost) -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (FeedPost, List<FeedMedia>, FeedMedia) -> Unit,
    onCompose: (FeedPost) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onLogin: () -> Unit,
    onSendDiagnostics: () -> Unit,
) {
    val query = controller.typed
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    // Coming back to results, they are what is wanted.
    LaunchedEffect(Unit) { if (controller.asked == null) focus.requestFocus() }
    BackHandler { if (controller.asked != null) controller.forget() else onBack() }

    fun searchFacebook(words: String) {
        controller.typed = words
        controller.search(words)
        keyboard?.hide()
    }

    val posts = remember { feeds.loadedPosts() }
    val known = remember(posts) {
        posts.flatMap { listOfNotNull(it.groupSource(), it.body.authorSource()) }.distinctBy { plain(it.name) }
    }
    val wanted = plain(query.trim())
    val listed = remember(wanted, sources) {
        if (wanted.isEmpty()) emptyList() else sources.filter { wanted in plain(it) }.sorted()
    }
    val others = remember(wanted, sources) {
        val mine = sources.mapTo(HashSet()) { plain(it) }
        if (wanted.isEmpty()) emptyList() else known.filter { wanted in plain(it.name) && plain(it.name) !in mine }
    }
    val found = remember(wanted) {
        if (wanted.isEmpty()) {
            emptyList()
        } else {
            posts.filter { wanted in plain("${it.source} ${it.body.author.orEmpty()} ${it.body.text} ${it.shared?.text.orEmpty()}") }
                .take(MAX_POSTS)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = plainBar(),
                title = {
                    TextField(
                        value = query,
                        onValueChange = {
                            controller.typed = it
                            if (controller.asked != null) controller.forget()
                        },
                        placeholder = { Text("Αναζήτηση") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) searchFacebook(query) }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω") }
                },
                actions = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = {
                            controller.typed = ""
                            controller.forget()
                            focus.requestFocus()
                        }) {
                            Icon(Icons.Filled.Close, contentDescription = "Καθάρισμα")
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (controller.asked != null) {
            Results(controller, sources, onOpenPost, onOpenSource, onOpenLink, onOpenMedia, onCompose, onAdd, onRemove, onLogin, onSendDiagnostics, Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            if (wanted.isEmpty()) return@LazyColumn
            item {
                ListItem(
                    headlineContent = { Text("Αναζήτηση «${query.trim()}» στο Facebook") },
                    leadingContent = { Icon(Icons.Filled.Search, contentDescription = null) },
                    modifier = Modifier.clickable { searchFacebook(query.trim()) },
                )
            }
            if (listed.isNotEmpty()) {
                item { Heading("Στις πηγές σου") }
                items(listed) { name ->
                    // The list holds names only; where nothing read so far says which page it
                    // is, Facebook's search does.
                    val source = known.find { plain(it.name) == plain(name) }
                    SourceRow(name, source) { if (source != null) onOpenSource(source) else searchFacebook(name) }
                }
            }
            if (others.isNotEmpty()) {
                item { Heading("Εκτός λίστας") }
                items(others) { source -> SourceRow(source.name, source) { onOpenSource(source) } }
            }
            if (found.isNotEmpty()) {
                item { Heading("Ποστ από όσα έχουν φορτωθεί") }
                items(found, key = { it.id }) { post ->
                    ListItem(
                        overlineContent = { Text(post.source, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        headlineContent = {
                            Text(
                                post.body.text.ifBlank { post.shared?.text.orEmpty() },
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        modifier = Modifier.clickable { onOpenPost(post) },
                    )
                }
            }
        }
    }
}

@Composable
private fun Results(
    controller: SearchController,
    sources: Set<String>,
    onOpenPost: (FeedPost) -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (FeedPost, List<FeedMedia>, FeedMedia) -> Unit,
    onCompose: (FeedPost) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onLogin: () -> Unit,
    onSendDiagnostics: () -> Unit,
    modifier: Modifier,
) {
    val status = controller.status
    val listState = controller.listState
    var held by remember { mutableStateOf<String?>(null) }
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - RESULTS_AHEAD
        }
    }
    // Stops by itself: a request that brings nothing leaves the status at NoMore.
    LaunchedEffect(nearEnd, status, controller.found.size + controller.posts.size) {
        if (nearEnd && status == FeedStatus.Idle) controller.loadMore()
    }
    Box(modifier.fillMaxSize()) {
        controller.webView?.let {
            HiddenPage(it, loading = status == FeedStatus.Loading || status == FeedStatus.LoadingMore)
        }
        Surface(Modifier.fillMaxSize()) {
            Column {
                SearchKinds(controller.kind) { controller.search(controller.asked.orEmpty(), it) }
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(controller.found, key = { "source " + it.source.url }, contentType = { "source" }) { result ->
                        FoundRow(result, sources.hasSource(result.source.name), onOpenSource, onAdd, onRemove)
                    }
                    items(controller.posts, key = { it.id }, contentType = { "post" }) { post ->
                        PostDivider(FeedLayout.Large)
                        Box {
                            PostItem(
                                post = post,
                                onLongPress = { held = post.id },
                                onOpen = { onOpenPost(post) },
                                onOpenShared = onOpenPost,
                                onOpenSource = onOpenSource,
                                onOpenLink = onOpenLink,
                                onOpenMedia = { media, tapped -> onOpenMedia(post, media, tapped) },
                                isListed = sources.hasSource(post.source),
                                onAdd = { onAdd(post.source) },
                                onRemove = { onRemove(post.source) },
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
                    }
                    item(key = "footer", contentType = "footer") {
                        when (status) {
                            FeedStatus.NeedsLogin ->
                                TextButton(onClick = onLogin, modifier = Modifier.fillMaxWidth().padding(24.dp)) { Text("Το Facebook ζητάει σύνδεση") }
                            FeedStatus.Failed -> Column(
                                Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("Δεν βρέθηκε τίποτα.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(onClick = controller::load) { Text("Δοκίμασε ξανά") }
                                TextButton(onClick = {
                                    onOpenLink("$FACEBOOK_ORIGIN/search/${controller.kind.path}?q=${Uri.encode(controller.asked)}")
                                }) { Text("Άνοιγμα στο Facebook") }
                                TextButton(onClick = onSendDiagnostics) { Text("Αποστολή διαγνωστικών") }
                            }
                            FeedStatus.Loading, FeedStatus.LoadingMore ->
                                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchKinds(chosen: SearchKind, onChoose: (SearchKind) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SearchKind.entries.forEach { kind ->
            FilterChip(selected = kind == chosen, onClick = { if (kind != chosen) onChoose(kind) }, label = { Text(kind.label) })
        }
    }
}

@Composable
internal fun FoundRow(
    result: FoundSource,
    isListed: Boolean,
    onOpenSource: (PostSource) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val source = result.source
    ListItem(
        headlineContent = { Text(source.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = result.detail?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        leadingContent = {
            Avatar(source.name, source.picture, if (source.isGroup) RoundedCornerShape(10.dp) else CircleShape)
        },
        trailingContent = { SourceAction(source.name, isListed, { onAdd(source.name) }, { onRemove(source.name) }) },
        modifier = Modifier.clickable { onOpenSource(source) },
    )
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun SourceRow(name: String, source: PostSource?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(name) },
        leadingContent = {
            Avatar(name, source?.picture, if (source?.isGroup == true) RoundedCornerShape(10.dp) else CircleShape)
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
