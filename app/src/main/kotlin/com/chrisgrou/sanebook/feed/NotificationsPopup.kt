package com.chrisgrou.sanebook.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/** The list under the bell. Put it in the box it should hang from the top of. */
@Composable
fun NotificationsPopup(
    items: List<FacebookNotification>,
    status: FeedStatus,
    onDismiss: () -> Unit,
    onOpen: (FacebookNotification) -> Unit,
    onOpenPage: () -> Unit,
    onRetry: () -> Unit,
    onOlder: () -> Unit,
    onSendDiagnostics: () -> Unit,
) {
    val tallest = (LocalConfiguration.current.screenHeightDp * 0.72f).dp
    var menu by remember { mutableStateOf(false) }
    Popup(
        alignment = Alignment.TopCenter,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 12.dp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp).fillMaxWidth().heightIn(max = tallest),
        ) {
            Column {
                Row(
                    Modifier.padding(start = 18.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Ειδοποιήσεις", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = "Περισσότερα",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Όλες στο Facebook") },
                                onClick = {
                                    menu = false
                                    onOpenPage()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Αποστολή διαγνωστικών") },
                                onClick = {
                                    menu = false
                                    onSendDiagnostics()
                                },
                            )
                        }
                    }
                }
                if (items.isEmpty()) {
                    NothingYet(status, onOpenPage, onRetry)
                } else {
                    // The last ones read stay up while the page is asked again.
                    if (status == FeedStatus.Loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    LazyColumn {
                        items(items, key = { it.id }) { NotificationRow(it) { onOpen(it) } }
                        item(key = "older") {
                            Box(Modifier.fillMaxWidth().padding(6.dp), contentAlignment = Alignment.Center) {
                                when (status) {
                                    FeedStatus.Idle -> TextButton(onClick = onOlder) { Text("Παλαιότερες") }
                                    FeedStatus.LoadingMore -> CircularProgressIndicator(Modifier.size(28.dp))
                                    else -> Unit
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NothingYet(status: FeedStatus, onOpenPage: () -> Unit, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (status == FeedStatus.Loading) {
            CircularProgressIndicator()
        } else {
            Text("Οι ειδοποιήσεις δεν διαβάστηκαν.", textAlign = TextAlign.Center)
            TextButton(onClick = onRetry) { Text("Δοκίμασε ξανά") }
            TextButton(onClick = onOpenPage) { Text("Άνοιγμα στο Facebook") }
        }
    }
}

@Composable
private fun NotificationRow(item: FacebookNotification, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(item.text, item.picture, CircleShape, size = 40.dp)
        Column(Modifier.weight(1f)) {
            Text(
                item.text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (item.unread) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            relativeTime(item.timeSeconds)?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (item.unread) Box(Modifier.size(9.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
    }
}
