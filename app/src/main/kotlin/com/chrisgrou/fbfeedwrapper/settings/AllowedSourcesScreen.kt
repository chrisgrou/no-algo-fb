package com.chrisgrou.fbfeedwrapper.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chrisgrou.fbfeedwrapper.dress.FeedView
import kotlinx.coroutines.launch

/**
 * The allow-list itself, plus the entry point for scanning it in from Facebook's own
 * groups/pages lists (SourceSyncScreen).
 *
 * Despite the name, an entry here isn't limited to a group or page: feed_filter.js
 * matches the post's source name, which for a friend's post that isn't shared through a
 * group is that friend's own name — so adding a person's name works exactly the same way.
 *
 * Layout: where the list applies with a one-line status first, then the two ways of adding
 * (import from Facebook, or type a name), then the list — searchable once it is long,
 * with a delete that can be undone, since one stray tap on a trash icon shouldn't cost
 * the user an entry they may have to scan or type in again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllowedSourcesScreen(
    onBack: () -> Unit,
    onOpenSync: () -> Unit,
    displayPreferences: FeedDisplayPreferences,
    dressed: Boolean,
    settingsViewModel: SettingsViewModel = viewModel(),
) {
    val allowedPages by settingsViewModel.allowedPages.collectAsState()
    val view by displayPreferences.view.collectAsState()
    val filterLatest by displayPreferences.filterLatest.collectAsState()
    // With the bar, where to go decides it. Without, the switch here does.
    val filteringEnabled = dressed || view != FeedView.All
    var newName by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var editingName by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    val sorted = remember(allowedPages) { allowedPages.sortedBy { it.lowercase() } }
    val visible = if (query.isBlank()) sorted else sorted.filter { it.contains(query, ignoreCase = true) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = SourceListFile.write(context, uri, sorted)
                snackbarHostState.showSnackbar(
                    if (result.isSuccess) "Αποθηκεύτηκαν ${sorted.size} πηγές" else "Η εξαγωγή απέτυχε",
                )
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val names = SourceListFile.read(context, uri).getOrNull()
                val message = if (names == null) {
                    "Το αρχείο δεν είναι λίστα πηγών του SaneBook"
                } else {
                    // Adds to the list, never replaces it: importing an old file must
                    // not be able to lose entries added since.
                    val added = names.filter { it !in allowedPages }
                    settingsViewModel.addPages(added)
                    "Προστέθηκαν ${added.size} πηγές, ${names.size - added.size} υπήρχαν ήδη"
                }
                snackbarHostState.showSnackbar(message)
            }
        }
    }

    fun addTyped() {
        if (newName.isNotBlank()) {
            settingsViewModel.addPage(newName)
            newName = ""
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Φιλτράρισμα") },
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
                                text = { Text("Εξαγωγή λίστας σε αρχείο") },
                                enabled = sorted.isNotEmpty(),
                                onClick = {
                                    menuOpen = false
                                    exportLauncher.launch(SOURCE_LIST_FILE_NAME)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Εισαγωγή λίστας από αρχείο") },
                                onClick = {
                                    menuOpen = false
                                    // Any type: file managers disagree on what a .json is.
                                    importLauncher.launch(arrayOf("*/*"))
                                },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (filteringEnabled) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                when {
                                    dressed && filterLatest -> "Στο ★ και στη σειρά χρόνου"
                                    dressed -> "Μόνο στο ★"
                                    else -> "Φιλτράρισμα feed"
                                },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                when {
                                    !filteringEnabled -> "Ανενεργό — φαίνονται όλα τα ποστ"
                                    allowedPages.isEmpty() -> "Η λίστα είναι άδεια, φαίνονται όλα τα ποστ"
                                    else -> "Φαίνονται μόνο ποστ από ${allowedPages.size} πηγές"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (!dressed) {
                            Switch(
                                checked = filteringEnabled,
                                onCheckedChange = { displayPreferences.setView(if (it) FeedView.Mine else FeedView.All) },
                            )
                        }
                    }
                    if (dressed) {
                        Row(
                            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(FeedView.Latest.icon, contentDescription = null)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Και στη σειρά χρόνου")
                                Text(
                                    if (filterLatest) "Μόνο οι πηγές σου" else "Ό,τι ακολουθείς, χωρίς φίλτρο",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(checked = filterLatest, onCheckedChange = displayPreferences::setFilterLatest)
                        }
                    }
                }
            }

            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    FilledTonalButton(onClick = onOpenSync, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.CloudSync, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Εισαγωγή από Facebook")
                    }
                    Text(
                        "Σαρώνει τις ομάδες, τις σελίδες ή τους φίλους σου.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 12.dp),
                    )
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Πρόσθεσε με το όνομα") },
                        supportingText = { Text("Ομάδα, σελίδα ή άτομο") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { addTyped() }),
                        trailingIcon = {
                            IconButton(onClick = { addTyped() }, enabled = newName.isNotBlank()) {
                                Icon(Icons.Filled.Add, contentDescription = "Προσθήκη")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (sorted.size > 8) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Αναζήτηση στη λίστα") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Filled.Clear, contentDescription = "Καθαρισμός")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            item {
                Text(
                    when {
                        sorted.isEmpty() -> "Η λίστα είναι άδεια"
                        query.isBlank() -> "Πηγές (${sorted.size}) — πάτα σε μία για επεξεργασία"
                        else -> "${visible.size} από ${sorted.size}"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
                )
            }

            items(visible, key = { it }) { name ->
                ListItem(
                    headlineContent = { Text(name) },
                    leadingContent = { SourceAvatar(name) },
                    trailingContent = {
                        IconButton(onClick = {
                            settingsViewModel.removePage(name)
                            scope.launch {
                                val result = snackbarHostState.showSnackbar(
                                    message = "Αφαιρέθηκε: $name",
                                    actionLabel = "Αναίρεση",
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    settingsViewModel.addPage(name)
                                }
                            }
                        }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Αφαίρεση")
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (filteringEnabled) 1f else 0.5f)
                        .clickable { editingName = name },
                )
            }
        }
    }

    val editing = editingName
    if (editing != null) {
        EditSourceDialog(
            currentName = editing,
            onDismiss = { editingName = null },
            onConfirm = { newValue ->
                settingsViewModel.editPage(editing, newValue)
                editingName = null
            },
        )
    }
}

/** First letter of the name in a coloured circle — quicker to scan a long list by than
 *  an identical icon on every row. */
@Composable
private fun SourceAvatar(name: String) {
    val initial = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•"
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                initial,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun EditSourceDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(currentName) { mutableStateOf(currentName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Επεξεργασία πηγής") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Όνομα ομάδας, σελίδας ή ατόμου") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                enabled = text.isNotBlank(),
            ) { Text("Αποθήκευση") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Άκυρο") } },
    )
}
