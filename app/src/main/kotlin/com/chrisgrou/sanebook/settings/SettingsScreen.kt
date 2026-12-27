package com.chrisgrou.sanebook.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chrisgrou.sanebook.BuildConfig
import com.chrisgrou.sanebook.feed.CommentSort
import com.chrisgrou.sanebook.sources.FeedLayout
import com.chrisgrou.sanebook.sources.SourcesViewModel
import com.chrisgrou.sanebook.sources.ThemeChoice
import com.chrisgrou.sanebook.update.UpdateDialogHost
import com.chrisgrou.sanebook.update.UpdateState
import com.chrisgrou.sanebook.update.UpdateViewModel

@Composable
fun SettingsScreen(
    sourcesViewModel: SourcesViewModel,
    updateViewModel: UpdateViewModel,
    onBack: () -> Unit,
    onOpenSources: () -> Unit,
    onSendDiagnostics: () -> Unit,
    /** Null when none is under way. */
    surveyProgress: String?,
    onSurvey: () -> Unit,
    onOpenMuted: () -> Unit,
    onOpenSaved: () -> Unit,
) {
    val sources by sourcesViewModel.sources.collectAsState()
    val theme by sourcesViewModel.theme.collectAsState()
    val layout by sourcesViewModel.layout.collectAsState()
    val commentSort by sourcesViewModel.commentSort.collectAsState()
    val emojiReactions by sourcesViewModel.emojiReactions.collectAsState()
    val leftHanded by sourcesViewModel.leftHanded.collectAsState()
    val updateState by updateViewModel.state.collectAsState()

    BackHandler(onBack = onBack)

    SettingsContent(
        sourceCount = sources?.size ?: 0,
        theme = theme,
        layout = layout,
        commentSort = commentSort,
        emojiReactions = emojiReactions,
        leftHanded = leftHanded,
        version = if (updateState is UpdateState.Checking) "Έλεγχος…" else "Έκδοση ${BuildConfig.VERSION_CODE}",
        onTheme = sourcesViewModel::setTheme,
        onLayout = sourcesViewModel::setLayout,
        onCommentSort = sourcesViewModel::setCommentSort,
        onEmojiReactions = sourcesViewModel::setEmojiReactions,
        onLeftHanded = sourcesViewModel::setLeftHanded,
        onBack = onBack,
        onOpenSources = onOpenSources,
        onCheckUpdate = updateViewModel::checkForUpdate,
        onSendDiagnostics = onSendDiagnostics,
        surveyProgress = surveyProgress,
        onSurvey = onSurvey,
        onOpenMuted = onOpenMuted,
        onOpenSaved = onOpenSaved,
    )

    UpdateDialogHost(updateViewModel)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsContent(
    sourceCount: Int,
    theme: ThemeChoice,
    layout: FeedLayout,
    commentSort: CommentSort,
    emojiReactions: Boolean,
    leftHanded: Boolean,
    version: String,
    onTheme: (ThemeChoice) -> Unit,
    onLayout: (FeedLayout) -> Unit,
    onCommentSort: (CommentSort) -> Unit,
    onEmojiReactions: (Boolean) -> Unit,
    onLeftHanded: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpenSources: () -> Unit,
    onCheckUpdate: () -> Unit,
    onSendDiagnostics: () -> Unit,
    /** Null when none is under way. */
    surveyProgress: String?,
    onSurvey: () -> Unit,
    onOpenMuted: () -> Unit,
    onOpenSaved: () -> Unit,
) {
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
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
        ) {
            Section("Περιεχόμενο") {
                Link("Οι πηγές μου", "$sourceCount ομάδες, σελίδες και άτομα", onOpenSources)
                Line()
                Link("Για αργότερα", "Ποστ που κράτησες", onOpenSaved)
                Line()
                Link("Σίγαση και απόκρυψη", "Τι έχεις βγάλει από τη ροή", onOpenMuted)
            }
            Section("Εμφάνιση") {
                Choice("Θέμα", ThemeChoice.entries, theme, { it.shortLabel }, onTheme)
                Line()
                Choice("Ποστ", FeedLayout.entries, layout, { it.label }, onLayout)
            }
            Section("Σχόλια και αντιδράσεις") {
                Choice("Σειρά σχολίων", CommentSort.entries, commentSort, { it.label }, onCommentSort)
                Line()
                Choice(
                    "Εικονίδια",
                    listOf(false, true),
                    emojiReactions,
                    { if (it) "Emoji 👍 ❤️" else "Επίπεδα" },
                    onEmojiReactions,
                )
                Line()
                Choice(
                    "Χέρι που κρατάς το κινητό",
                    listOf(true, false),
                    leftHanded,
                    { if (it) "Αριστερό" else "Δεξί" },
                    onLeftHanded,
                )
            }
            Section("Εφαρμογή") {
                Link("Έλεγχος για ενημέρωση", version, onCheckUpdate)
                Line()
                Link("Αποστολή διαγνωστικών", "Όταν κάτι δεν δουλεύει. Περιέχει ονόματα και αποσπάσματα", onSendDiagnostics)
                Line()
                Link(
                    "Συλλογή στοιχείων",
                    surveyProgress?.let { "Μην κλείσεις την εφαρμογή: $it" }
                        ?: "Για αναζήτηση, reels, φωτογραφία, GIF και @. Δεν στέλνει τίποτα στο Facebook",
                    onSurvey,
                )
            }
        }
    }
}

private val ThemeChoice.shortLabel: String
    get() = if (this == ThemeChoice.System) "Αυτόματο" else label

/** A heading with its settings in one card. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 6.dp, top = 18.dp, bottom = 8.dp),
    )
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) { Column { content() } }
}

@Composable
private fun Line() = HorizontalDivider(Modifier.padding(horizontal = 16.dp))

@Composable
private fun Link(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A setting with a few values, all in view. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(title: String, options: List<T>, chosen: T, label: (T) -> String, onChoose: (T) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = option == chosen,
                    onClick = { onChoose(option) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    icon = {},
                ) { Text(label(option), maxLines = 1) }
            }
        }
    }
}
