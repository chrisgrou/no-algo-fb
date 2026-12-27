package com.chrisgrou.sanebook.settings

import com.chrisgrou.sanebook.feed.plainBar
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.chrisgrou.sanebook.feed.FeedMedia
import com.chrisgrou.sanebook.feed.FeedPost
import com.chrisgrou.sanebook.feed.PostDivider
import com.chrisgrou.sanebook.feed.PostItem
import com.chrisgrou.sanebook.feed.PostSource
import com.chrisgrou.sanebook.sources.FOREVER
import com.chrisgrou.sanebook.sources.FeedLayout
import com.chrisgrou.sanebook.sources.SourcesViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What is muted or hidden, to be let back in. */
@Composable
fun MutedScreen(sourcesViewModel: SourcesViewModel, onBack: () -> Unit) {
    val unwanted by sourcesViewModel.unwanted.collectAsState()
    val now = System.currentTimeMillis()
    val muted = unwanted?.muted.orEmpty().filterValues { it > now }.toList().sortedBy { it.first }
    val authors = unwanted?.authors.orEmpty().sortedBy { it.author }
    val hidden = unwanted?.posts.orEmpty().size

    Kept("Σίγαση και απόκρυψη", muted.isEmpty() && authors.isEmpty() && hidden == 0, "Δεν έχεις τίποτα σε σίγαση.", onBack) {
        LazyColumn {
            items(muted, key = { it.first }) { (source, until) ->
                Entry(
                    source,
                    if (until == FOREVER) "Μέχρι να το αλλάξεις" else "Έως ${SimpleDateFormat("d MMMM", Locale("el")).format(Date(until))}",
                    "Τέλος",
                ) { sourcesViewModel.setMuted(source, null) }
            }
            items(authors, key = { "${it.group}/${it.author}" }) { entry ->
                Entry(entry.author, "Στην ομάδα ${entry.group}", "Τέλος") { sourcesViewModel.setAuthorMuted(entry, false) }
            }
            if (hidden > 0) {
                item {
                    Entry("Κρυμμένα ποστ", if (hidden == 1) "1 ποστ" else "$hidden ποστ", "Εμφάνιση") { sourcesViewModel.showAllHidden() }
                }
            }
        }
    }
}

/** The posts kept for later. */
@Composable
fun SavedScreen(
    sourcesViewModel: SourcesViewModel,
    onBack: () -> Unit,
    onOpenPost: (FeedPost) -> Unit,
    onOpenSource: (PostSource) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (FeedPost, List<FeedMedia>, FeedMedia) -> Unit,
) {
    val saved by sourcesViewModel.saved.collectAsState()
    Kept("Για αργότερα", saved.isEmpty(), "Κράτα ένα ποστ από το μενού του, και θα το βρεις εδώ.", onBack) {
        LazyColumn {
            items(saved, key = { it.id }) { post ->
                PostItem(
                    post = post,
                    layout = FeedLayout.Compact,
                    onOpen = { onOpenPost(post) },
                    onOpenLink = onOpenLink,
                    onOpenMedia = { media, tapped -> onOpenMedia(post, media, tapped) },
                    onOpenSource = onOpenSource,
                )
                TextButton(
                    onClick = { sourcesViewModel.setSaved(post, false) },
                    modifier = Modifier.padding(start = 60.dp),
                ) { Text("Αφαίρεση") }
                PostDivider(FeedLayout.Compact)
            }
        }
    }
}

@Composable
private fun Entry(title: String, detail: String, action: String, onAction: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        trailingContent = { TextButton(onClick = onAction) { Text(action) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Kept(title: String, empty: Boolean, emptyText: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                colors = plainBar(),
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (empty) {
                Text(
                    emptyText,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
            } else {
                content()
            }
        }
    }
}
