package com.chrisgrou.sanebook

import com.chrisgrou.sanebook.web.whereTo
import android.content.Intent
import com.chrisgrou.sanebook.feed.FeedStatus
import com.chrisgrou.sanebook.feed.PostAddress
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.Coil
import coil.ImageLoader
import coil.decode.ImageDecoderDecoder
import com.chrisgrou.sanebook.feed.CommentsController
import com.chrisgrou.sanebook.feed.FeedController
import com.chrisgrou.sanebook.feed.FeedMedia
import com.chrisgrou.sanebook.feed.FeedPage
import com.chrisgrou.sanebook.feed.FeedPost
import com.chrisgrou.sanebook.feed.FeedScreen
import com.chrisgrou.sanebook.feed.HiddenPage
import com.chrisgrou.sanebook.feed.Interactions
import com.chrisgrou.sanebook.feed.LocalInteractions
import com.chrisgrou.sanebook.feed.LocalOpenSource
import com.chrisgrou.sanebook.feed.Feeds
import com.chrisgrou.sanebook.feed.NOTIFICATIONS_URL
import com.chrisgrou.sanebook.feed.NotificationsController
import com.chrisgrou.sanebook.feed.NotificationsPopup
import com.chrisgrou.sanebook.feed.PhotoSaver
import com.chrisgrou.sanebook.feed.PhotoViewer
import com.chrisgrou.sanebook.feed.PostScreen
import com.chrisgrou.sanebook.feed.PostSource
import com.chrisgrou.sanebook.feed.SearchController
import com.chrisgrou.sanebook.feed.SearchScreen
import com.chrisgrou.sanebook.feed.SourceScreen
import com.chrisgrou.sanebook.feed.VideoPlayer
import com.chrisgrou.sanebook.feed.postAt
import com.chrisgrou.sanebook.settings.MutedScreen
import com.chrisgrou.sanebook.settings.SavedScreen
import com.chrisgrou.sanebook.settings.SettingsScreen
import com.chrisgrou.sanebook.settings.shareTextFile
import com.chrisgrou.sanebook.sources.Choices
import com.chrisgrou.sanebook.sources.LocalChoices
import com.chrisgrou.sanebook.sources.SourcesScreen
import com.chrisgrou.sanebook.sources.SourcesViewModel
import com.chrisgrou.sanebook.sources.ThemeChoice
import com.chrisgrou.sanebook.sources.hasSource
import com.chrisgrou.sanebook.update.UpdateViewModel
import com.chrisgrou.sanebook.web.LoginScreen
import com.chrisgrou.sanebook.web.PostWebScreen
import com.chrisgrou.sanebook.web.isLoggedIn
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** A link of Facebook's that some other app wants opened. */
    private var link by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeLink(intent)
    }

    private fun takeLink(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) link = intent.dataString
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) takeLink(intent)
        enableEdgeToEdge()
        // Without this a GIF shows its first picture only.
        Coil.setImageLoader(ImageLoader.Builder(this).components { add(ImageDecoderDecoder.Factory()) }.build())
        setContent {
            val sourcesViewModel: SourcesViewModel = viewModel()
            val theme by sourcesViewModel.theme.collectAsState()
            val accent by sourcesViewModel.accent.collectAsState()
            // On the way out, see there.
            LifecycleEventEffect(Lifecycle.Event.ON_STOP) { accent?.let { showIcon(this, it) } }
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
            SaneBookTheme(dark, accent ?: Accent.Green) { App(sourcesViewModel, link, onLinkTaken = { link = null }) }
        }
    }
}

private sealed interface Screen {
    /** Frees what the screen holds, once there is no way back to it. */
    fun close() = Unit

    data object Login : Screen
    data object Feed : Screen
    class Post(
        val comments: CommentsController,
        val interactions: Interactions,
        val compose: Boolean,
    ) : Screen {
        override fun close() = interactions.release(comments)
    }
    class Source(val source: PostSource, val controller: FeedController) : Screen {
        override fun close() = controller.destroy()
    }
    data class Web(val url: String) : Screen
    data object Settings : Screen
    data object Sources : Screen
    class Search(val controller: SearchController) : Screen {
        override fun close() = controller.destroy()
    }
    data object Muted : Screen
    data object Saved : Screen
}

private fun failureOf(interactions: Interactions) =
    interactions.history.joinToString("") { "\n\n########## action $it" } +
        interactions.failures.joinToString("") { "\n\n########## failed action\n$it" }

private sealed interface Viewer {
    data class Photos(val photos: List<FeedMedia>, val index: Int) : Viewer
    data class Video(val url: String, val postUrl: String?) : Viewer
}

@Composable
private fun App(sourcesViewModel: SourcesViewModel, link: String?, onLinkTaken: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateViewModel: UpdateViewModel = viewModel()
    // Here rather than in the feed screen, so opening a post or the settings and coming
    // back finds the same posts at the same place.
    val feeds = remember { Feeds(context) }
    val interactions = remember { Interactions(context) }
    val snackbar = remember { SnackbarHostState() }
    val choices = remember { Choices(sourcesViewModel, snackbar, scope) }
    val emojiReactions by sourcesViewModel.emojiReactions.collectAsState()
    val leftHanded by sourcesViewModel.leftHanded.collectAsState()
    interactions.emoji = emojiReactions
    interactions.rightHanded = !leftHanded
    // The last one shows; the ones before it are where "back" leads.
    val stack = remember { mutableStateListOf<Screen>(if (isLoggedIn()) Screen.Feed else Screen.Login) }

    var viewer by remember { mutableStateOf<Viewer?>(null) }
    val sources by sourcesViewModel.sources.collectAsState()

    // Ignored once another screen is on top, so a double tap doesn't open two.
    fun open(from: Screen, next: () -> Screen) {
        if (stack.last() === from) stack += next()
    }

    fun back(from: Screen) {
        if (stack.last() !== from || stack.size == 1) return
        stack.removeAt(stack.lastIndex)
        from.close()
    }

    fun startAt(screen: Screen) {
        val old = stack.toList()
        stack.clear()
        stack += screen
        old.forEach { it.close() }
    }

    fun openMedia(from: Screen, postUrl: String?, media: List<FeedMedia>, tapped: FeedMedia) {
        val photos = media.filter { !it.isVideo }
        when {
            !tapped.isVideo -> viewer = Viewer.Photos(photos, photos.indexOf(tapped))
            tapped.videoUrl != null -> viewer = Viewer.Video(tapped.videoUrl, postUrl)
            postUrl != null -> open(from) { Screen.Web(postUrl) }
        }
    }

    fun openPost(from: Screen, post: FeedPost, compose: Boolean = false) = open(from) {
        Screen.Post(CommentsController(context, post, sourcesViewModel.commentSort.value), interactions, compose)
    }

    // Made the first time the bell is pressed.
    var notifications by remember { mutableStateOf<NotificationsController?>(null) }
    var showNotifications by remember { mutableStateOf(false) }
    // The post a notification led to, in the middle of the screen.
    var peek by remember { mutableStateOf<Screen.Post?>(null) }

    // The post of the newest unread notification, read while the list is being looked at.
    var ahead by remember { mutableStateOf<Pair<String, CommentsController>?>(null) }

    fun readerOf(address: PostAddress) =
        CommentsController(context, address.post, sourcesViewModel.commentSort.value, address.commentId, address.threadId)

    fun openNotification(from: Screen, url: String) {
        showNotifications = false
        val address = postAt(url)
        if (address == null) {
            open(from) { Screen.Web(url) }
        } else if (peek == null) {
            val ready = ahead?.takeIf { it.first == url }?.second
            if (ready != null) ahead = null
            peek = Screen.Post(ready ?: readerOf(address), interactions, false)
        }
    }

    fun openSource(from: Screen, source: PostSource) =
        open(from) { Screen.Source(source, FeedController(context, FeedPage.of(source))) }

    DisposableEffect(feeds) {
        onDispose {
            stack.forEach { it.close() }
            peek?.close()
            ahead?.second?.destroy()
            feeds.destroy()
            interactions.destroy()
            notifications?.destroy()
        }
    }
    // Facebook's pages keep polling otherwise, for nobody, on the user's battery.
    // Quiet between looks: the page would go on asking for new ones.
    LaunchedEffect(showNotifications) { if (showNotifications) notifications?.wake() else notifications?.rest() }
    // One only: each is a whole page of Facebook's. Not before the list has come anew.
    val newest = notifications?.takeIf { showNotifications && it.status == FeedStatus.Idle }
        ?.items?.firstOrNull { it.unread }?.url
    LaunchedEffect(showNotifications, newest) {
        if (showNotifications && (newest == null || newest == ahead?.first)) return@LaunchedEffect
        ahead?.second?.destroy()
        ahead = newest?.let { url -> postAt(url)?.let { url to readerOf(it) } }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { interactions.whenIdle { feeds.pauseTimers() } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        interactions.whenIdle(null)
        feeds.resumeTimers()
    }

    /** A post over the screen it was opened from turns into a screen of its own. */
    fun settle() {
        val post = peek ?: return
        peek = null
        stack += post
    }

    fun closePeek() {
        val post = peek ?: return
        peek = null
        post.close()
    }

    // Kept until the user is logged in.
    val loggedIn = stack.last() != Screen.Login
    LaunchedEffect(link, loggedIn) {
        if (link == null || !loggedIn) return@LaunchedEffect
        val url = whereTo(link)
        showNotifications = false
        viewer = null
        settle()
        val address = postAt(url)
        stack += if (address != null) Screen.Post(readerOf(address), interactions, false) else Screen.Web(url)
        onLinkTaken()
    }

    @Composable
    fun PostView(screen: Screen.Post, popup: Boolean = false) {
        PostScreen(
            controller = screen.comments,
            isListed = sources.orEmpty().hasSource(screen.comments.post.source),
            onAdd = { sourcesViewModel.add(listOf(screen.comments.post.source)) },
            onRemove = { sourcesViewModel.remove(screen.comments.post.source) },
            onBack = if (popup) ::closePeek else { { back(screen) } },
            onLogin = {
                settle()
                startAt(Screen.Login)
            },
            onOpenSource = {
                settle()
                openSource(screen, it)
            },
            onOpenPost = {
                settle()
                openPost(screen, it)
            },
            onOpenLink = {
                settle()
                open(screen) { Screen.Web(it) }
            },
            onOpenMedia = { media, tapped ->
                // Only a video that can't be played here leads to another screen.
                if (tapped.isVideo && tapped.videoUrl == null) settle()
                openMedia(screen, screen.comments.post.url, media, tapped)
            },
            compose = screen.compose,
            onSendDiagnostics = {
                screen.comments.diagnose {
                    shareTextFile(context, "sanebook_comments", it + failureOf(interactions))
                }
            },
            popup = popup,
        )
    }

    CompositionLocalProvider(
        LocalInteractions provides interactions,
        LocalChoices provides choices,
        LocalOpenSource provides {
            settle()
            openSource(stack.last(), it)
        },
    ) {
      Box(Modifier.fillMaxSize()) {
        // Behind whatever is on screen: pages busy reacting or commenting.
        interactions.sessions.forEach { HiddenPage(it.webView, loading = true) }
        ahead?.let { HiddenPage(it.second.webView, loading = true) }
        notifications?.let { HiddenPage(it.webView, loading = showNotifications) }
            when (val current = stack.last()) {
                Screen.Login -> LoginScreen(onDone = { startAt(Screen.Feed) })
                Screen.Feed -> FeedScreen(
                    feeds = feeds,
                    sourcesViewModel = sourcesViewModel,
                    onOpenPost = { openPost(current, it) },
                    onOpenSource = { openSource(current, it) },
                    onOpenLink = { open(current) { Screen.Web(it) } },
                    onOpenMedia = { post, media, tapped -> openMedia(current, post.url, media, tapped) },
                    onOpenSettings = { open(current) { Screen.Settings } },
                    onOpenSources = { open(current) { Screen.Sources } },
                    onLogin = { startAt(Screen.Login) },
                    onSearch = { open(current) { Screen.Search(SearchController(context)) } },
                    onCompose = { openPost(current, it, compose = true) },
                    onNotifications = {
                        val controller = notifications ?: NotificationsController(context).also { notifications = it }
                        controller.load()
                        showNotifications = true
                    },
                    notifications = {
                        val controller = notifications
                        if (controller != null && showNotifications) {
                            NotificationsPopup(
                                items = controller.items,
                                status = controller.status,
                                onDismiss = { showNotifications = false },
                                onOpen = { openNotification(current, it.url) },
                                onOpenPage = {
                                    showNotifications = false
                                    open(current) { Screen.Web(NOTIFICATIONS_URL) }
                                },
                                onRetry = controller::load,
                                onOlder = controller::loadOlder,
                                onSendDiagnostics = {
                                    controller.diagnose { shareTextFile(context, "sanebook_notifications", it) }
                                },
                            )
                        }
                    },
                )
                is Screen.Search -> SearchScreen(
                    controller = current.controller,
                    feeds = feeds,
                    sources = sources.orEmpty(),
                    onBack = { back(current) },
                    onOpenPost = { openPost(current, it) },
                    onOpenSource = { openSource(current, it) },
                    onOpenLink = { open(current) { Screen.Web(it) } },
                    onOpenMedia = { post, media, tapped -> openMedia(current, post.url, media, tapped) },
                    onCompose = { openPost(current, it, compose = true) },
                    onAdd = { sourcesViewModel.add(listOf(it)) },
                    onRemove = { sourcesViewModel.remove(it) },
                    onLogin = { startAt(Screen.Login) },
                    onSendDiagnostics = {
                        current.controller.diagnose { shareTextFile(context, "sanebook_search", it) }
                    },
                )
                // Keyed: the one below may be of the same kind, and must not inherit its state.
                is Screen.Post -> key(current) {
                    PostView(current)
                }
                is Screen.Source -> key(current) {
                    SourceScreen(
                        source = current.source,
                        controller = current.controller,
                        sourcesViewModel = sourcesViewModel,
                        onBack = { back(current) },
                        onLogin = { startAt(Screen.Login) },
                        onOpenPost = { openPost(current, it) },
                        onOpenSource = { openSource(current, it) },
                        onOpenLink = { open(current) { Screen.Web(it) } },
                        onOpenMedia = { post, media, tapped -> openMedia(current, post.url, media, tapped) },
                        onSendDiagnostics = {
                            current.controller.diagnose {
                                shareTextFile(context, "sanebook_source", it + failureOf(interactions))
                            }
                        },
                        onCompose = { openPost(current, it, compose = true) },
                    )
                }
                is Screen.Web -> PostWebScreen(url = current.url, onBack = { back(current) })
                Screen.Settings -> SettingsScreen(
                    sourcesViewModel = sourcesViewModel,
                    updateViewModel = updateViewModel,
                    onBack = { back(current) },
                    onOpenSources = { open(current) { Screen.Sources } },
                    onOpenMuted = { open(current) { Screen.Muted } },
                    onOpenSaved = { open(current) { Screen.Saved } },
                    onSendDiagnostics = {
                        feeds.diagnose { shareTextFile(context, "sanebook_next", it + failureOf(interactions)) }
                    },
                )
                Screen.Muted -> MutedScreen(sourcesViewModel, onBack = { back(current) })
                Screen.Saved -> SavedScreen(
                    sourcesViewModel = sourcesViewModel,
                    onBack = { back(current) },
                    onOpenPost = { openPost(current, it) },
                    onOpenSource = { openSource(current, it) },
                    onOpenLink = { open(current) { Screen.Web(it) } },
                    onOpenMedia = { post, media, tapped -> openMedia(current, post.url, media, tapped) },
                )
                Screen.Sources -> SourcesScreen(onBack = { back(current) }, sourcesViewModel = sourcesViewModel)
            }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        peek?.let { post ->
            key(post) {
                Peek(onDismiss = { if (!post.comments.hasDraft && post.comments.attachment == null) closePeek() }) { PostView(post, popup = true) }
            }
        }
      }
    }
    when (val shown = viewer) {
        null -> Unit
        is Viewer.Photos -> PhotoViewer(
            photos = shown.photos,
            initialIndex = shown.index,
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
            url = shown.url,
            onOpenOnFacebook = shown.postUrl?.let { url ->
                {
                    viewer = null
                    open(stack.last()) { Screen.Web(url) }
                }
            },
            onDismiss = { viewer = null },
        )
    }
}

/** Something in the middle of the screen, over what is there. */
@Composable
private fun Peek(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(if (shown) 1f else 0f, tween(200), label = "peek")
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = progress }
            .background(ScrimColor)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            // Taken here, so what is inside doesn't make room for the bars again.
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 10.dp, vertical = 18.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = 0.94f + 0.06f * progress
                    scaleY = scaleX
                }
                // A tap that nothing inside takes must not reach the way out behind.
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
        ) { content() }
    }
}

private val ScrimColor = androidx.compose.ui.graphics.Color(0xA6000000)
