package com.chrisgrou.sanebook

import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chrisgrou.sanebook.feed.CommentsController
import com.chrisgrou.sanebook.feed.FeedMedia
import com.chrisgrou.sanebook.feed.FeedScreen
import com.chrisgrou.sanebook.feed.Feeds
import com.chrisgrou.sanebook.feed.PhotoSaver
import com.chrisgrou.sanebook.feed.PhotoViewer
import com.chrisgrou.sanebook.feed.PostScreen
import com.chrisgrou.sanebook.feed.VideoPlayer
import com.chrisgrou.sanebook.settings.SettingsScreen
import com.chrisgrou.sanebook.settings.shareTextFile
import com.chrisgrou.sanebook.sources.SourcesScreen
import com.chrisgrou.sanebook.sources.SourcesViewModel
import com.chrisgrou.sanebook.sources.ThemeChoice
import com.chrisgrou.sanebook.update.UpdateViewModel
import com.chrisgrou.sanebook.web.LoginScreen
import com.chrisgrou.sanebook.web.PostWebScreen
import com.chrisgrou.sanebook.web.isLoggedIn
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val sourcesViewModel: SourcesViewModel = viewModel()
            val theme by sourcesViewModel.theme.collectAsState()
            val dark = when (theme) {
                ThemeChoice.System -> isSystemInDarkTheme()
                ThemeChoice.Light -> false
                ThemeChoice.Dark -> true
            }
            // Keeps the clock and battery icons readable whichever theme was picked.
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            SaneBookTheme(dark) { App(sourcesViewModel) }
        }
    }
}

private sealed interface Screen {
    data object Login : Screen
    data object Feed : Screen
    data class Post(val comments: CommentsController) : Screen
    data class Web(val url: String, val from: Screen) : Screen
    data object Settings : Screen
    data class Sources(val from: Screen) : Screen
}

private sealed interface Viewer {
    data class Photos(val photos: List<FeedMedia>, val index: Int) : Viewer
    data class Video(val url: String, val postUrl: String?) : Viewer
}

@Composable
private fun App(sourcesViewModel: SourcesViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateViewModel: UpdateViewModel = viewModel()
    // Here rather than in the feed screen, so opening a post or the settings and coming
    // back finds the same posts at the same place.
    val feeds = remember { Feeds(context) }
    var screen by remember { mutableStateOf<Screen>(if (isLoggedIn()) Screen.Feed else Screen.Login) }

    var viewer by remember { mutableStateOf<Viewer?>(null) }
    val hideReactions by sourcesViewModel.hideReactions.collectAsState()

    fun openMedia(postUrl: String?, media: List<FeedMedia>, tapped: FeedMedia) {
        val photos = media.filter { !it.isVideo }
        when {
            !tapped.isVideo -> viewer = Viewer.Photos(photos, photos.indexOf(tapped))
            tapped.videoUrl != null -> viewer = Viewer.Video(tapped.videoUrl, postUrl)
            postUrl != null -> screen = Screen.Web(postUrl, from = screen)
        }
    }

    DisposableEffect(feeds) {
        onDispose {
            feeds.destroy()
            openPostOf(screen)?.destroy()
        }
    }
    // Facebook's pages keep polling otherwise, for nobody, on the user's battery.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { feeds.pauseTimers() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { feeds.resumeTimers() }

    when (val current = screen) {
        Screen.Login -> LoginScreen(onDone = { screen = Screen.Feed })
        Screen.Feed -> FeedScreen(
            feeds = feeds,
            sourcesViewModel = sourcesViewModel,
            onOpenPost = { screen = Screen.Post(CommentsController(context, it)) },
            onOpenLink = { screen = Screen.Web(it, from = current) },
            onOpenMedia = { post, media, tapped -> openMedia(post.url, media, tapped) },
            onOpenSettings = { screen = Screen.Settings },
            onOpenSources = { screen = Screen.Sources(from = Screen.Feed) },
            onLogin = { screen = Screen.Login },
        )
        is Screen.Post -> {
            fun leaveFor(next: Screen) {
                screen = next
                current.comments.destroy()
            }
            PostScreen(
                controller = current.comments,
                showReactions = !hideReactions,
                onBack = { leaveFor(Screen.Feed) },
                onLogin = { leaveFor(Screen.Login) },
                onOpenLink = { screen = Screen.Web(it, from = current) },
                onOpenMedia = { media, tapped -> openMedia(current.comments.post.url, media, tapped) },
                onSendDiagnostics = {
                    current.comments.diagnose { shareTextFile(context, "sanebook_comments", it) }
                },
            )
        }
        is Screen.Web -> PostWebScreen(url = current.url, onBack = { screen = current.from })
        Screen.Settings -> SettingsScreen(
            sourcesViewModel = sourcesViewModel,
            updateViewModel = updateViewModel,
            onBack = { screen = Screen.Feed },
            onOpenSources = { screen = Screen.Sources(from = Screen.Settings) },
            onSendDiagnostics = { feeds.diagnose { shareTextFile(context, "sanebook_next", it) } },
        )
        is Screen.Sources -> SourcesScreen(onBack = { screen = current.from }, sourcesViewModel = sourcesViewModel)
    }
    when (val open = viewer) {
        null -> Unit
        is Viewer.Photos -> PhotoViewer(
            photos = open.photos,
            initialIndex = open.index,
            onSave = { url ->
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
            onDismiss = { viewer = null },
        )
        is Viewer.Video -> VideoPlayer(
            url = open.url,
            onOpenOnFacebook = open.postUrl?.let { url ->
                {
                    viewer = null
                    screen = Screen.Web(url, from = screen)
                }
            },
            onDismiss = { viewer = null },
        )
    }
}

private fun openPostOf(screen: Screen): CommentsController? = when (screen) {
    is Screen.Post -> screen.comments
    is Screen.Web -> openPostOf(screen.from)
    else -> null
}
