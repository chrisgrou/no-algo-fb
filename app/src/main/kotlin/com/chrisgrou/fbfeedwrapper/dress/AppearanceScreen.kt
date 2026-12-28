package com.chrisgrou.fbfeedwrapper.dress

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Settings → Εμφάνιση. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(onBack: () -> Unit, preferences: DressPreferences) {
    val on by preferences.on.collectAsState()
    val accent by preferences.accent.collectAsState()
    val hideTop by preferences.hideTop.collectAsState()

    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Εμφάνιση") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            ListItem(
                headlineContent = { Text("Δική μας εμφάνιση") },
                supportingContent = { Text("Μπάρα και χρώματα του SaneBook πάνω στη σελίδα του Facebook. Κλειστό, όλα όπως πριν") },
                trailingContent = { Switch(checked = on, onCheckedChange = preferences::setOn) },
            )
            Colours(accent, preferences::setAccent)
            if (on) {
                ListItem(
                    headlineContent = { Text("Απόκρυψη stories και «What's on your mind»") },
                    supportingContent = { Text("Μόνο στο ★. Στο f φαίνονται πάντα") },
                    trailingContent = { Switch(checked = hideTop, onCheckedChange = preferences::setHideTop) },
                )
            }
        }
    }
}

@Composable
private fun Colours(chosen: Accent, onChoose: (Accent) -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Χρώμα", style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
            Accent.entries.forEach { accent ->
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(if (dark) accent.dark else accent.light)
                        .selectable(accent == chosen, role = Role.RadioButton) { onChoose(accent) }
                        .semantics { contentDescription = accent.label },
                    contentAlignment = Alignment.Center,
                ) {
                    if (accent == chosen) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
        Text(
            "Το εικονίδιο αλλάζει μόλις βγεις από την εφαρμογή.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
