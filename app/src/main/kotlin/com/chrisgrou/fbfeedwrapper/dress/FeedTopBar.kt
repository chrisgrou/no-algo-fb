package com.chrisgrou.fbfeedwrapper.dress

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Facebook
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** dress.js leaves this much room for it on top of the page (BAR_HEIGHT). */
val BarHeight = 58.dp

/** How far the finger has to go one way for the bar to follow. */
private val Slack = 12.dp

/** The app's bar, over the page's top. The page is Facebook's all the while.
 *
 *  [onBack] is for "Feeds", whose own way back is under the bar. */
@Composable
fun FeedTopBar(
    mine: Boolean,
    onMine: (Boolean) -> Unit,
    unread: Int,
    onMenu: () -> Unit,
    onSearch: () -> Unit,
    onNotifications: () -> Unit,
    onSettings: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    Surface(color = MaterialTheme.colorScheme.bar, contentColor = MaterialTheme.colorScheme.onSurface) {
        Row(
            Modifier.fillMaxWidth().height(BarHeight).padding(start = if (onBack == null) 12.dp else 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω στην αρχική")
                }
            }
            ViewSwitch(mine, onMine)
            Spacer(Modifier.weight(1f))
            // With all of Facebook on, its own is right below.
            if (mine) {
                IconButton(onClick = onMenu) {
                    Icon(Icons.Outlined.Menu, contentDescription = "Μενού του Facebook")
                }
            }
            IconButton(onClick = onSearch) {
                Icon(Icons.Outlined.Search, contentDescription = "Αναζήτηση")
            }
            // Beside the button and not in it: buttons cut off what leaves their circle.
            Box {
                IconButton(onClick = onNotifications) {
                    Icon(Icons.Outlined.Notifications, contentDescription = "Ειδοποιήσεις")
                }
                if (unread > 0) {
                    Badge(
                        Modifier.align(Alignment.TopStart).padding(start = 25.dp, top = 5.dp),
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) { Text(if (unread > 99) "99+" else "$unread") }
                }
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Outlined.Settings, contentDescription = "Ρυθμίσεις")
            }
        }
    }
}

/** The filtered feed, or everything with Facebook's own bars. */
@Composable
private fun ViewSwitch(mine: Boolean, onMine: (Boolean) -> Unit) {
    Row(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.background).padding(3.dp).selectableGroup()) {
        ViewOption(Icons.Filled.Star, "Οι πηγές μου", mine) { onMine(true) }
        ViewOption(Icons.Filled.Facebook, "Όλο το Facebook", !mine) { onMine(false) }
    }
}

@Composable
private fun ViewOption(icon: ImageVector, label: String, chosen: Boolean, onChoose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(width = 52.dp, height = 36.dp)
            .clip(CircleShape)
            .background(if (chosen) colors.secondaryContainer else Color.Transparent)
            .selectable(chosen, role = Role.Tab, onClick = onChoose),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (chosen) colors.onSecondaryContainer else colors.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** Away on the way down the page, back on the way up and at the top. */
@Composable
fun rememberBarShown(webView: WebView): State<Boolean> {
    val shown = remember(webView) { mutableStateOf(true) }
    val near = with(LocalDensity.current) { BarHeight.roundToPx() }
    val slack = with(LocalDensity.current) { Slack.roundToPx() }
    DisposableEffect(webView) {
        // Where the page last changed direction.
        var turn = webView.scrollY
        var down = false
        webView.setOnScrollChangeListener { _, _, y, _, oldY ->
            if (y != oldY && (y > oldY) != down) {
                down = y > oldY
                turn = oldY
            }
            when {
                y <= near -> shown.value = true
                y - turn > slack -> shown.value = false
                turn - y > slack -> shown.value = true
            }
        }
        onDispose { webView.setOnScrollChangeListener(null) }
    }
    return shown
}
