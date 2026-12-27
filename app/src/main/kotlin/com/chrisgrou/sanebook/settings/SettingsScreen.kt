package com.chrisgrou.sanebook.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Mood
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chrisgrou.sanebook.BuildConfig
import com.chrisgrou.sanebook.feed.CommentSort
import com.chrisgrou.sanebook.sources.SourcesViewModel
import com.chrisgrou.sanebook.sources.ThemeChoice
import com.chrisgrou.sanebook.update.UpdateDialogHost
import com.chrisgrou.sanebook.update.UpdateState
import com.chrisgrou.sanebook.update.UpdateViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    sourcesViewModel: SourcesViewModel,
    updateViewModel: UpdateViewModel,
    onBack: () -> Unit,
    onOpenSources: () -> Unit,
    onSendDiagnostics: () -> Unit,
) {
    val sources by sourcesViewModel.sources.collectAsState()
    val theme by sourcesViewModel.theme.collectAsState()
    val commentSort by sourcesViewModel.commentSort.collectAsState()
    val emojiReactions by sourcesViewModel.emojiReactions.collectAsState()
    val leftHanded by sourcesViewModel.leftHanded.collectAsState()
    val updateState by updateViewModel.state.collectAsState()

    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ρυθμίσεις") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            ListItem(
                headlineContent = { Text("Οι πηγές μου") },
                supportingContent = { Text("${sources?.size ?: 0} ομάδες, σελίδες και άτομα") },
                leadingContent = { Icon(Icons.Filled.FilterList, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onOpenSources),
            )
            ListItem(
                headlineContent = { Text("Εμφάνιση") },
                supportingContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeChoice.entries.forEach { option ->
                            FilterChip(
                                selected = option == theme,
                                onClick = { sourcesViewModel.setTheme(option) },
                                label = { Text(option.label) },
                            )
                        }
                    }
                },
                leadingContent = { Icon(Icons.Filled.DarkMode, contentDescription = null) },
            )
            ListItem(
                headlineContent = { Text("Σειρά σχολίων") },
                supportingContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CommentSort.entries.forEach { option ->
                            FilterChip(
                                selected = option == commentSort,
                                onClick = { sourcesViewModel.setCommentSort(option) },
                                label = { Text(option.label) },
                            )
                        }
                    }
                },
                leadingContent = { Icon(Icons.Filled.SwapVert, contentDescription = null) },
            )
            ListItem(
                headlineContent = { Text("Εικονίδια αντιδράσεων") },
                supportingContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(false to "Επίπεδα", true to "Emoji").forEach { (emoji, label) ->
                            FilterChip(
                                selected = emoji == emojiReactions,
                                onClick = { sourcesViewModel.setEmojiReactions(emoji) },
                                label = { Text(label) },
                            )
                        }
                    }
                },
                leadingContent = { Icon(Icons.Filled.Mood, contentDescription = null) },
            )
            ListItem(
                headlineContent = { Text("Χέρι που κρατάς το κινητό") },
                supportingContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(true to "Αριστερό", false to "Δεξί").forEach { (left, label) ->
                            FilterChip(
                                selected = left == leftHanded,
                                onClick = { sourcesViewModel.setLeftHanded(left) },
                                label = { Text(label) },
                            )
                        }
                    }
                },
                leadingContent = { Icon(Icons.Filled.PanTool, contentDescription = null) },
            )
            ListItem(
                headlineContent = { Text("Έλεγχος για ενημερώσεις") },
                supportingContent = {
                    Text(if (updateState is UpdateState.Checking) "Έλεγχος…" else "Έκδοση ${BuildConfig.VERSION_CODE}")
                },
                leadingContent = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) },
                modifier = Modifier.clickable { updateViewModel.checkForUpdate() },
            )
            ListItem(
                headlineContent = { Text("Αποστολή διαγνωστικών") },
                supportingContent = { Text("Για όταν κάτι δεν φορτώνει. Περιέχει ονόματα και αποσπάσματα από ποστ") },
                leadingContent = { Icon(Icons.Filled.BugReport, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onSendDiagnostics),
            )
        }
    }

    UpdateDialogHost(updateViewModel)
}
