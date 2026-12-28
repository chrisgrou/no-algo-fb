package com.chrisgrou.fbfeedwrapper.sync

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Lets the user browse to whichever list they want imported — their groups, their
 * followed pages, their friends — and scan it on demand. The allow-list this feeds
 * isn't actually limited to groups/pages (feed_filter.js matches a post's own first
 * link text either way), so a friends list scans in exactly the same way.
 *
 * Landing on the real list first (instead of a hardcoded URL) matters because Facebook
 * moves these lists around and sometimes serves an interstitial instead; scanning is
 * explicit so what gets captured is never a surprise. The review step separates what
 * the scan judged to be real sources from what it didn't (with the reason) and from
 * what is already in the allow-list, so nothing is silently dropped and nothing
 * already added gets added twice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SourceSyncScreen(
    existing: Set<String>,
    onCancel: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    val bridge = remember { SourceSyncBridge() }
    val collected = remember { mutableStateListOf<SyncCandidate>() }
    val selected = remember { mutableStateListOf<String>() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf(false) }

    val found by bridge.found.collectAsState()
    val result by bridge.result.collectAsState()

    LaunchedEffect(result) {
        val pass = result ?: return@LaunchedEffect
        pass.forEach { candidate ->
            val at = collected.indexOfFirst { it.name.equals(candidate.name, ignoreCase = true) }
            if (at < 0) collected.add(candidate)
            // A later, better read of the same row wins over an earlier rejection.
            else if (!collected[at].ok && candidate.ok) collected[at] = candidate
        }
        bridge.clearResult()
        scanning = false
    }

    // Back goes through the page's own history first, so browsing to a list and
    // stepping back doesn't drop the user out of the sync flow.
    BackHandler(enabled = !reviewing) {
        val web = webViewRef
        if (web != null && web.canGoBack()) web.goBack() else onCancel()
    }
    BackHandler(enabled = reviewing) { reviewing = false }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(if (reviewing) "Έλεγχος αποτελεσμάτων" else "Εισαγωγή πηγών")
                },
                navigationIcon = {
                    IconButton(onClick = { if (reviewing) reviewing = false else onCancel() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω")
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (reviewing) {
                ReviewList(
                    candidates = collected,
                    existing = existing,
                    selected = selected,
                    onConfirm = { onConfirm(selected.toList()) },
                )
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true

                            // Shares the app's cookie jar, so these pages load logged in.
                            val cookieManager = CookieManager.getInstance()
                            cookieManager.setAcceptCookie(true)
                            cookieManager.setAcceptThirdPartyCookies(this, true)

                            addJavascriptInterface(bridge, "NativeSync")
                            webViewClient = WebViewClient()
                            webViewRef = this
                            loadUrl(GROUPS_URL)
                        }
                    },
                )

                SyncControls(
                    scanning = scanning,
                    scanFound = found,
                    collectedCount = collected.size,
                    onScan = {
                        scanning = true
                        webViewRef?.evaluateJavascript(START_SYNC_JS, null)
                    },
                    onFinish = {
                        webViewRef?.evaluateJavascript(FINISH_SYNC_JS) { running ->
                            if (running != "true") {
                                bridge.clearResult()
                                scanning = false
                            }
                        }
                    },
                    onReview = {
                        // Pre-tick every real source that isn't in the list yet: on a
                        // real list page nearly all of it is wanted, and unticking the
                        // odd stray is less work than ticking fifty groups by hand.
                        val have = existing.map { it.lowercase() }.toSet()
                        selected.clear()
                        selected.addAll(
                            collected
                                .filter { it.ok && it.name.lowercase() !in have }
                                .map { it.name },
                        )
                        reviewing = true
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

@Composable
private fun SyncControls(
    scanning: Boolean,
    scanFound: Int,
    collectedCount: Int,
    onScan: () -> Unit,
    onFinish: () -> Unit,
    onReview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (scanning) {
                Text("Διαβάζω τη λίστα… βρέθηκαν $scanFound", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Κύλησέ την εσύ, με την ησυχία σου, μέχρι το τέλος.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Button(onClick = onFinish, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text("Έφτασα στο τέλος")
                }
            } else {
                Text(
                    if (collectedCount == 0) {
                        "Άνοιξε μια λίστα (ομάδες, σελίδες ή φίλοι) και πάτα Σάρωση."
                    } else {
                        "Συλλέχθηκαν $collectedCount. Σάρωσε κι άλλη λίστα ή πάτα Έλεγχος."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (collectedCount == 0) {
                        Button(onClick = onScan, modifier = Modifier.weight(1f)) {
                            Text("Σάρωση αυτής της σελίδας")
                        }
                    } else {
                        OutlinedButton(onClick = onScan, modifier = Modifier.weight(1f)) {
                            Text("Σάρωση σελίδας")
                        }
                        FilledTonalButton(onClick = onReview, modifier = Modifier.weight(1f)) {
                            Text("Έλεγχος ($collectedCount)")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewList(
    candidates: List<SyncCandidate>,
    existing: Set<String>,
    selected: SnapshotStateList<String>,
    onConfirm: () -> Unit,
) {
    val have = remember(existing) { existing.map { it.lowercase() }.toSet() }
    val fresh = remember(candidates, have) { candidates.filter { it.ok && it.name.lowercase() !in have } }
    val already = remember(candidates, have) { candidates.filter { it.ok && it.name.lowercase() in have } }
    val rejected = remember(candidates) { candidates.filter { !it.ok } }
    var showRejected by remember { mutableStateOf(false) }

    fun toggle(name: String) {
        if (selected.contains(name)) selected.remove(name) else selected.add(name)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Νέες πηγές (${fresh.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                selected.clear()
                selected.addAll(fresh.map { it.name })
            }) { Text("Όλες") }
            TextButton(onClick = { selected.clear() }) { Text("Καμία") }
        }
        HorizontalDivider()

        LazyColumn(Modifier.weight(1f)) {
            if (fresh.isEmpty()) {
                item {
                    Text(
                        "Δεν βρέθηκε τίποτα καινούριο. Αν περίμενες περισσότερα, άνοιξε τη λίστα " +
                            "των ομάδων/σελίδων σου και σάρωσε ξανά.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            items(fresh, key = { it.name }, contentType = { "row" }) { candidate ->
                SourceCheckRow(
                    name = candidate.name,
                    checked = selected.contains(candidate.name),
                    onToggle = { toggle(candidate.name) },
                )
            }

            if (already.isNotEmpty()) {
                item {
                    Text(
                        "${already.size} ήδη στη λίστα σου — δεν θα προστεθούν ξανά.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }

            if (rejected.isNotEmpty()) {
                item {
                    TextButton(
                        onClick = { showRejected = !showRejected },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) {
                        Text("Πιθανώς όχι πηγές (${rejected.size})")
                        Icon(
                            if (showRejected) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null,
                        )
                    }
                }
                if (showRejected) {
                    items(rejected, key = { "r:" + it.name }) { candidate ->
                        SourceCheckRow(
                            name = candidate.name,
                                                        checked = selected.contains(candidate.name),
                            onToggle = { toggle(candidate.name) },
                        )
                    }
                }
            }
        }

        Surface(tonalElevation = 6.dp, shadowElevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onConfirm,
                enabled = selected.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                Text("Προσθήκη ${selected.size} στη λίστα")
            }
        }
    }
}

@Composable
private fun SourceCheckRow(
    name: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    // A plain Row: ListItem is noticeably heavier to compose and measure, which
    // shows when flicking through fifty-odd rows.
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(
            name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}
