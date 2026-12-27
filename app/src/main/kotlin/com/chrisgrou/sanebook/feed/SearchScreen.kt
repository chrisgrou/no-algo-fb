package com.chrisgrou.sanebook.feed

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.saveable.rememberSaveable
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
private val MARKS = Regex("\\p{M}+")

/** Ignoring case and accents: Greek is often typed without them. */
private fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase()

/** Looks through the user's list and the posts already read; anything else is Facebook's
 *  own search, one row away. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    feeds: Feeds,
    sources: Set<String>,
    onBack: () -> Unit,
    onOpenPost: (FeedPost) -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(onBack = onBack)

    fun searchFacebook(words: String) =
        onOpenLink("$FACEBOOK_ORIGIN/search/top?q=${Uri.encode(words)}")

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
                title = {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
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
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Καθάρισμα")
                        }
                    }
                },
            )
        },
    ) { padding ->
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
