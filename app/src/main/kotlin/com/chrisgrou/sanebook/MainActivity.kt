package com.chrisgrou.sanebook

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chrisgrou.sanebook.feed.FeedScreen
import com.chrisgrou.sanebook.feed.Feeds
import com.chrisgrou.sanebook.feed.PhotoSaver
import com.chrisgrou.sanebook.settings.SettingsScreen
import com.chrisgrou.sanebook.settings.shareTextFile
import com.chrisgrou.sanebook.sources.SourcesScreen
import com.chrisgrou.sanebook.sources.SourcesViewModel
import com.chrisgrou.sanebook.update.UpdateViewModel
import com.chrisgrou.sanebook.web.LoginScreen
import com.chrisgrou.sanebook.web.PostWebScreen
import com.chrisgrou.sanebook.web.isLoggedIn
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { SaneBookTheme { App() } }
    }
}

private sealed interface Screen {
    data object Login : Screen
    data object Feed : Screen
    data class Post(val url: String) : Screen
    data object Settings : Screen
    data class Sources(val from: Screen) : Screen
}

@Composable
private fun App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sourcesViewModel: SourcesViewModel = viewModel()
    val updateViewModel: UpdateViewModel = viewModel()
    // Here rather than in the feed screen, so opening a post or the settings and coming
    // back finds the same posts at the same place.
    val feeds = remember { Feeds(context) }
    var screen by remember { mutableStateOf<Screen>(if (isLoggedIn()) Screen.Feed else Screen.Login) }

    DisposableEffect(feeds) { onDispose { feeds.destroy() } }
    // Facebook's pages keep polling otherwise, for nobody, on the user's battery.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { feeds.pauseTimers() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { feeds.resumeTimers() }

    when (val current = screen) {
        Screen.Login -> LoginScreen(onDone = { screen = Screen.Feed })
        Screen.Feed -> FeedScreen(
            feeds = feeds,
            sourcesViewModel = sourcesViewModel,
            onOpenPost = { screen = Screen.Post(it) },
            onOpenSettings = { screen = Screen.Settings },
            onOpenSources = { screen = Screen.Sources(from = Screen.Feed) },
            onLogin = { screen = Screen.Login },
            onSavePhoto = { url ->
                scope.launch {
                    val saved = PhotoSaver.saveImage(context, url)
                    Toast.makeText(
                        context,
                        if (saved.isSuccess) {
                            "Η εικόνα αποθηκεύτηκε στη Συλλογή"
                        } else {
                            "Αποτυχία αποθήκευσης: ${saved.exceptionOrNull()?.message}"
                        },
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
        )
        is Screen.Post -> PostWebScreen(url = current.url, onBack = { screen = Screen.Feed })
        Screen.Settings -> SettingsScreen(
            sourcesViewModel = sourcesViewModel,
            updateViewModel = updateViewModel,
            onBack = { screen = Screen.Feed },
            onOpenSources = { screen = Screen.Sources(from = Screen.Settings) },
            onSendDiagnostics = { feeds.diagnose { shareTextFile(context, "sanebook_next", it) } },
        )
        is Screen.Sources -> SourcesScreen(onBack = { screen = current.from }, sourcesViewModel = sourcesViewModel)
    }
}
