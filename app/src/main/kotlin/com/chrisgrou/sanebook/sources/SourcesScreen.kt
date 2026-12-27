package com.chrisgrou.sanebook.sources

import com.chrisgrou.sanebook.feed.plainBar
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * The allow-list: the groups, pages and people whose posts "Οι πηγές μου" shows. Most are
 * added with the button on a post; this is for typing a name, moving the list to or from a
 * file, and cleaning up. Deleting can be undone, so a stray tap doesn't cost an entry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(
    onBack: () -> Unit,
    sourcesViewModel: SourcesViewModel,
) {
    val loaded by sourcesViewModel.sources.collectAsState()
    val sources = loaded.orEmpty()
    var newName by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var editingName by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    val sorted = remember(sources) { sources.sortedBy { it.lowercase() } }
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
                    val added = names.filter { !sources.hasSource(it) }
                    sourcesViewModel.add(added)
                    "Προστέθηκαν ${added.size} πηγές, ${names.size - added.size} υπήρχαν ήδη"
                }
                snackbarHostState.showSnackbar(message)
            }
        }
    }

    fun addTyped() {
        if (newName.isNotBlank()) {
            sourcesViewModel.add(listOf(newName))
            newName = ""
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = plainBar(),
                title = { Text("Οι πηγές μου") },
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
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // In the menu too, but somebody starting out with a file shouldn't have to look.
            if (loaded?.isEmpty() == true) {
                item {
                    FilledTonalButton(
                        onClick = { importLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    ) { Text("Εισαγωγή λίστας από αρχείο") }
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
                            sourcesViewModel.remove(name)
                            scope.launch {
                                val result = snackbarHostState.showSnackbar(
                                    message = "Αφαιρέθηκε: $name",
                                    actionLabel = "Αναίρεση",
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    sourcesViewModel.add(listOf(name))
                                }
                            }
                        }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Αφαίρεση")
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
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
                sourcesViewModel.rename(editing, newValue)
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
