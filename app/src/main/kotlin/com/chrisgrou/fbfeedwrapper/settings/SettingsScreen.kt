package com.chrisgrou.fbfeedwrapper.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chrisgrou.fbfeedwrapper.BuildConfig
import com.chrisgrou.fbfeedwrapper.dress.DressPreferences
import com.chrisgrou.fbfeedwrapper.dress.FeedView
import com.chrisgrou.fbfeedwrapper.update.UpdateDialogHost
import com.chrisgrou.fbfeedwrapper.update.UpdateState
import com.chrisgrou.fbfeedwrapper.update.UpdateViewModel

/**
 * The app's single settings hub. The allow-list and what is hidden from the feed live under
 * "Βελτιώσεις", so new optional extras have one obvious place to land. Last come the rows
 * people touch least often.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenEnhancements: () -> Unit,
    debugToggles: DebugToggles,
    updateViewModel: UpdateViewModel = viewModel(),
) {
    val debugButtonEnabled by debugToggles.debugButtonEnabled.collectAsState()
    val updateState by updateViewModel.state.collectAsState()

    // Without this, the system back gesture has nothing registered to intercept it on
    // this screen and falls through to the default (exit the app) instead of stepping
    // back to the feed.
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
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                ListItem(
                    headlineContent = { Text("Εμφάνιση") },
                    supportingContent = { Text("Μπάρα, χρώμα, εικονίδιο") },
                    leadingContent = { Icon(Icons.Filled.Palette, contentDescription = null) },
                    trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenAppearance),
                )
                ListItem(
                    headlineContent = { Text("Βελτιώσεις") },
                    supportingContent = { Text("Οι πηγές σου, τι κρύβεται και σε ποια προβολή") },
                    leadingContent = { Icon(Icons.Filled.AutoAwesome, contentDescription = null) },
                    trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenEnhancements),
                )
                ListItem(
                    headlineContent = { Text("Κουμπί Debug") },
                    supportingContent = { Text("Κάτω αριστερά. Στέλνει αρχείο με ό,τι δείχνει η οθόνη, για να βρεθεί τι φταίει") },
                    leadingContent = { Icon(Icons.Filled.BugReport, contentDescription = null) },
                    trailingContent = {
                        Switch(checked = debugButtonEnabled, onCheckedChange = debugToggles::setDebugButtonEnabled)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                // The stable copy exists to stay as it is; an update offered there would
                // only install over the regular app instead.
                if (!BuildConfig.STABLE) {
                    ListItem(
                        headlineContent = { Text("Έλεγχος για ενημερώσεις") },
                        supportingContent = {
                            Text(if (updateState is UpdateState.Checking) "Έλεγχος..." else "Έλεγχος για νεότερη έκδοση στο GitHub")
                        },
                        leadingContent = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = updateViewModel::checkForUpdate),
                    )
                }
                // The number the releases and their APK files go by.
                Text(
                    "Έκδοση ${BuildConfig.VERSION_CODE}" + if (BuildConfig.STABLE) " (σταθερή)" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }

    UpdateDialogHost(updateViewModel)
}

/**
 * What the feed shows: the allow-list (its own sub-screen, since it can grow arbitrarily
 * long), what else is hidden and in which of the bar's views, the button to the top, and
 * the post-history log (see HistoryScreen).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnhancementsScreen(
    onBack: () -> Unit,
    onOpenAllowedSources: () -> Unit,
    onOpenHistory: () -> Unit,
    displayPreferences: FeedDisplayPreferences,
    dressPreferences: DressPreferences,
    debugToggles: DebugToggles,
) {
    val hidden by displayPreferences.hidden.collectAsState()
    val showScrollTopButton by displayPreferences.showScrollTopButton.collectAsState()
    val start by displayPreferences.start.collectAsState()
    val commentSortAuto by displayPreferences.commentSortAuto.collectAsState()
    val commentSort by displayPreferences.commentSort.collectAsState()
    val hideRelated by displayPreferences.hideRelated.collectAsState()
    val ownPlayer by displayPreferences.ownPlayer.collectAsState()
    val dressed by dressPreferences.on.collectAsState()
    val buttonSize by displayPreferences.buttonSize.collectAsState()
    val resumeGuardEnabled by debugToggles.resumeGuardEnabled.collectAsState()

    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Βελτιώσεις") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                ListItem(
                    headlineContent = { Text("Φιλτράρισμα") },
                    supportingContent = { Text("Ποιες ομάδες, σελίδες ή άτομα επιτρέπονται στο feed") },
                    trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenAllowedSources),
                )
                SectionTitle("Τι κρύβεται, και πού")
                // Without the look there is no bar: the filter's switch goes between the two.
                val offered = if (dressed) FeedView.entries else listOf(FeedView.Mine, FeedView.All)
                ViewsLegend(
                    if (dressed) {
                        listOf(FeedView.Mine to "οι πηγές μου", FeedView.Latest to "σειρά χρόνου", FeedView.All to "όλα")
                    } else {
                        listOf(FeedView.Mine to "με φιλτράρισμα", FeedView.All to "χωρίς")
                    },
                )
                // Nor is there anything to have in the place of Facebook's bars.
                Hideable.entries.filter { dressed || it != Hideable.Bars }.forEach { what ->
                    HideableRow(what, hidden.getValue(what), offered) { view, hide ->
                        displayPreferences.setHidden(what, view, hide)
                    }
                }
                SectionTitle("Στο feed")
                if (dressed) StartRow(start, displayPreferences::setStart)
                ListItem(
                    headlineContent = { Text("Χωρίς αυτόματη ανανέωση") },
                    supportingContent = { Text("Το feed δεν ανανεώνεται μόνο του όταν γυρίζεις από άλλη εφαρμογή") },
                    trailingContent = {
                        Switch(checked = resumeGuardEnabled, onCheckedChange = debugToggles::setResumeGuardEnabled)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                ListItem(
                    headlineContent = { Text("Κουμπί επιστροφής στην κορυφή") },
                    supportingContent = { Text("Γυρνάει στην αρχή του feed") },
                    trailingContent = {
                        Switch(
                            checked = showScrollTopButton,
                            onCheckedChange = displayPreferences::setShowScrollTopButton,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showScrollTopButton) {
                    ListItem(
                        headlineContent = { Text("Μέγεθος κουμπιού") },
                        supportingContent = {
                            Column {
                                Text("Επιστροφή στην κορυφή ($buttonSize dp)")
                                Slider(
                                    value = buttonSize.toFloat(),
                                    onValueChange = { displayPreferences.setButtonSize(it.toInt()) },
                                    valueRange = MIN_BUTTON_SIZE.toFloat()..MAX_BUTTON_SIZE.toFloat(),
                                    steps = (MAX_BUTTON_SIZE - MIN_BUTTON_SIZE) / 4 - 1,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                ListItem(
                    headlineContent = { Text("Ιστορικό posts") },
                    supportingContent = { Text("Τι έβλεπες πριν η εφαρμογή πάει στο παρασκήνιο") },
                    leadingContent = { Icon(Icons.Filled.History, contentDescription = null) },
                    trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenHistory),
                )
                SectionTitle("Σχόλια")
                ListItem(
                    headlineContent = { Text("Αυτόματη σειρά") },
                    supportingContent = {
                        Text("Σε κάθε ποστ που ανοίγεις, η εφαρμογή πατάει μόνη της το μενού του Facebook. Κλειστό: με τα κουμπιά πάνω από τα σχόλια")
                    },
                    trailingContent = { Switch(checked = commentSortAuto, onCheckedChange = displayPreferences::setCommentSortAuto) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (commentSortAuto) {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CommentSort.entries.forEach { sort ->
                            FilterChip(
                                selected = sort == commentSort,
                                onClick = { displayPreferences.setCommentSort(sort) },
                                label = { Text(sort.label) },
                            )
                        }
                    }
                }
                ListItem(
                    headlineContent = { Text("Απόκρυψη «Related groups»") },
                    supportingContent = { Text("Οι ομάδες που προτείνει το Facebook κάτω από ένα ποστ") },
                    trailingContent = { Switch(checked = hideRelated, onCheckedChange = displayPreferences::setHideRelated) },
                    modifier = Modifier.fillMaxWidth(),
                )
                SectionTitle("Βίντεο")
                ListItem(
                    headlineContent = { Text("Δικός μας player") },
                    supportingContent = { Text("Με κινήσεις, ταχύτητα και λήψη. Κλειστό: παίζουν μέσα στο Facebook") },
                    trailingContent = { Switch(checked = ownPlayer, onCheckedChange = displayPreferences::setOwnPlayer) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun ViewsLegend(views: List<Pair<FeedView, String>>) {
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        views.forEach { (view, text) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    view.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 5.dp),
                )
            }
        }
    }
}
