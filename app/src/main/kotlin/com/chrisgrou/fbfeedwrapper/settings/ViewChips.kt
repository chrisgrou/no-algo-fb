package com.chrisgrou.fbfeedwrapper.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.chrisgrou.fbfeedwrapper.dress.FeedView

/** One thing to hide, with the bar's own icons to choose where. [offered] are the views the
 *  app has as it is set now; one the thing doesn't exist in leaves its place empty. */
@Composable
fun HideableRow(
    what: Hideable,
    hiddenIn: Set<FeedView>,
    offered: List<FeedView>,
    onChange: (FeedView, Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(what.title) },
        supportingContent = { Text(what.detail) },
        trailingContent = {
            Row {
                offered.forEach { view ->
                    if (view in what.views) {
                        ViewChip(view, "Απόκρυψη ${what.title}", view in hiddenIn) { onChange(view, it) }
                    } else {
                        Box(Modifier.size(44.dp))
                    }
                }
            }
        },
    )
}

/** Which view the app opens in; none chosen is the one of the two home views last used. */
@Composable
fun StartRow(start: FeedView?, onChange: (FeedView?) -> Unit) {
    ListItem(
        headlineContent = { Text("Η εφαρμογή ανοίγει στο") },
        supportingContent = {
            Text(
                when (start) {
                    null -> "Όπως την άφησες, ★ ή f"
                    FeedView.Mine -> "Οι πηγές μου"
                    FeedView.Latest -> "Σειρά χρόνου. Αργεί λίγο: πατάει το «Feeds» στο μενού του Facebook σε κάθε άνοιγμα"
                    FeedView.All -> "Όλα"
                },
            )
        },
        trailingContent = {
            Row {
                FeedView.entries.forEach { view ->
                    ViewChip(view, "Άνοιγμα στο", view == start) { onChange(if (it) view else null) }
                }
            }
        },
    )
}

@Composable
private fun ViewChip(view: FeedView, what: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(44.dp).clip(CircleShape).toggleable(on, role = Role.Checkbox, onValueChange = onChange),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(if (on) colors.primary else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                view.icon,
                contentDescription = "$what: ${view.label}",
                tint = if (on) colors.onPrimary else colors.outline,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
