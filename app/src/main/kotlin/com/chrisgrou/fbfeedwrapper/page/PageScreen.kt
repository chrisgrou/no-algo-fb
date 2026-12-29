package com.chrisgrou.fbfeedwrapper.page

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import com.chrisgrou.fbfeedwrapper.FbWebViewClient
import com.chrisgrou.fbfeedwrapper.PAGE_ASSETS
import com.chrisgrou.fbfeedwrapper.debug.DebugButton
import com.chrisgrou.fbfeedwrapper.dress.BarHeight
import com.chrisgrou.fbfeedwrapper.dress.DressBridge
import com.chrisgrou.fbfeedwrapper.dress.DressPreferences
import com.chrisgrou.fbfeedwrapper.dress.bar
import com.chrisgrou.fbfeedwrapper.media.CLOSE_ZOOM_JS
import com.chrisgrou.fbfeedwrapper.media.MediaBridge
import com.chrisgrou.fbfeedwrapper.media.VideoSource
import com.chrisgrou.fbfeedwrapper.settings.FeedDisplayPreferences

private const val IS_FEED_JS = "!!(window.__ffwIsFeedPage && window.__ffwIsFeedPage())"
// Facebook's tabs are over its lists and its feed, never over a post or a photo. (Only looked
// for on the way back: on the way in, the list is still there while the post is coming.)
private const val HAS_TABS_JS =
    "(function(){var t=document.querySelector('[role=\"tablist\"]');return !!t&&t.getBoundingClientRect().height>0})()"
private val TABS_LOOKS_MS = longArrayOf(0, 100, 300, 800)

/** Back, or a little later by the page itself when comment_sort.js is in the middle of something. */
internal fun WebView.stepBack() =
    evaluateJavascript("!!(window.__ffwBackLater && window.__ffwBackLater())") { later -> if (later != "true") goBack() }

/** Whether one step back from [current] is to the list of notifications. */
internal fun leadsToNotifications(previous: String?, current: String?): Boolean {
    fun isList(url: String?) = url != null && Uri.parse(url).path.orEmpty().startsWith("/notifications")
    return isList(previous) && !isList(current)
}

private const val NOTIFICATIONS_URL = "https://m.facebook.com/notifications"
private const val SEARCH_URL_PREFIX = "https://m.facebook.com/search/top/?q="

enum class PageKind { Notifications, Search, Post, Reel }

private const val OPEN_REEL_JS = "!!(window.__ffwVideo && window.__ffwVideo.openFirst())"
private const val REEL_LOOKS = 40
private const val REEL_LOOK_MS = 250L

/** Whether [url] is a reel, which gets a page and a player of its own. */
internal fun isReel(url: String): Boolean {
    val uri = Uri.parse(url)
    val host = uri.host?.lowercase() ?: return false
    if (host != "facebook.com" && !host.endsWith(".facebook.com")) return false
    val path = uri.path.orEmpty()
    return path.startsWith("/reel/") || path.startsWith("/share/r/")
}

/**
 * A page of Facebook's beside the feed, opened by the user and closed for good on the way
 * back. In a WebView of its own, so that the feed stays where it was.
 *
 * The notifications hang from the bar, over the feed. What is opened from them, or from
 * what a search found, looks as it does when opened from the feed: the whole screen, with
 * nothing on it but Facebook's page. From a notification's post the way back is to the feed,
 * from a search's to what else it found. A [PageKind.Post] is a post of the feed itself, at
 * [address], for when Facebook doesn't open it there. A [PageKind.Reel] is one opened from
 * another app: it goes to the app's player by itself, and stays covered underneath unless
 * [uncovered] asks for Facebook's page, or the video isn't found.
 */
@Composable
fun PageScreen(
    kind: PageKind,
    address: String? = null,
    uncovered: Boolean = false,
    onClose: () -> Unit,
    dressPreferences: DressPreferences,
    displayPreferences: FeedDisplayPreferences,
    onSaveImage: (String) -> Unit,
    onSaveImageDataUrl: (String) -> Unit,
    onImageResolveFailed: (String) -> Unit,
    onVideo: (WebView, VideoSource) -> Unit,
    debugButton: Boolean,
    onDebugDump: (WebView) -> Unit,
) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    val dress = remember { DressBridge(dressPreferences, displayPreferences, bar = false).apply { list = kind != PageKind.Post && kind != PageKind.Reel } }
    // Where the list is among the pages gone through, from which on something of it is open.
    var listAt by remember { mutableIntStateOf(0) }
    var listComing by remember { mutableStateOf(false) }
    var deeper by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    var zoomed by remember { mutableStateOf(false) }
    // Not a state: only compared from one move to the next.
    val lastAt = remember { intArrayOf(0) }

    fun open(url: String) {
        val view = webView ?: createPage(
            context,
            dress,
            displayPreferences,
            MediaBridge(
                onImageUrlCallback = onSaveImage,
                onImageDataUrlCallback = onSaveImageDataUrl,
                onImageResolveFailedCallback = onImageResolveFailed,
                onVideoCallback = { source -> webView?.let { onVideo(it, source) } },
                onZoomCallback = { zoomed = it },
            ),
            onMoved = {
                val at = it.copyBackForwardList().currentIndex
                if (listComing) {
                    listComing = false
                    listAt = at
                }
                val wasDeeper = deeper
                deeper = at > listAt
                dress.list = !deeper && kind != PageKind.Post && kind != PageKind.Reel
                shown = true
                zoomed = false
                // Facebook's own arrow on the post: back to the list, or on to a second feed.
                if (kind == PageKind.Notifications && wasDeeper && !deeper) onClose()
                // Facebook can put steps of its own between the list and the post, and then
                // counting them doesn't tell that this is the list again.
                if (kind == PageKind.Notifications && deeper && at < lastAt[0]) {
                    TABS_LOOKS_MS.forEach { wait ->
                        it.postDelayed({
                            if (webView === it && it.isAttachedToWindow && it.copyBackForwardList().currentIndex == at) {
                                it.evaluateJavascript(HAS_TABS_JS) { tabs -> if (tabs == "true") onClose() }
                            }
                        }, wait)
                    }
                }
                lastAt[0] = at
                if (deeper) it.evaluateJavascript(IS_FEED_JS) { feed -> if (feed == "true") onClose() }
            },
        ).also { webView = it }
        listComing = true
        view.loadUrl(url)
    }

    LaunchedEffect(Unit) {
        when (kind) {
            PageKind.Notifications -> open(NOTIFICATIONS_URL)
            PageKind.Post, PageKind.Reel -> address?.let(::open)
            PageKind.Search -> Unit
        }
    }

    webView?.let { view -> KeepWithActivity(view) }

    // The reel is asked for until it is there; if it never is, the page is shown as it is.
    var notFound by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(webView) {
        val view = webView ?: return@LaunchedEffect
        if (kind != PageKind.Reel) return@LaunchedEffect
        repeat(REEL_LOOKS) {
            if (playing) return@LaunchedEffect
            delay(REEL_LOOK_MS)
            view.evaluateJavascript(OPEN_REEL_JS) { opened -> if (opened == "true") playing = true }
        }
        if (!playing) notFound = true
    }
    val covered = kind == PageKind.Reel && !uncovered && !notFound

    // As in the feed: a page on its way is white by itself.
    val pageColor = MaterialTheme.colorScheme.background
    LaunchedEffect(webView, pageColor) { webView?.setBackgroundColor(pageColor.toArgb()) }

    fun back() {
        val view = webView
        if (view != null && zoomed) {
            view.evaluateJavascript(CLOSE_ZOOM_JS, null)
            return
        }
        // The first page after the notifications is what was opened from them.
        val first = if (kind == PageKind.Notifications) listAt + 1 else 0
        val pages = view?.copyBackForwardList()
        val at = pages?.currentIndex ?: 0
        val toList = kind == PageKind.Notifications && pages != null && at > 0 &&
            leadsToNotifications(pages.getItemAtIndex(at - 1).url, pages.getItemAtIndex(at).url)
        // Back from a reel is back to where its link was.
        if (kind != PageKind.Reel && view != null && view.canGoBack() && at > first && !toList) {
            view.stepBack()
        } else {
            onClose()
        }
    }
    BackHandler { back() }

    val page: @Composable () -> Unit = {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            webView?.let { view ->
                // White until there is a page to show, otherwise.
                AndroidView(
                    factory = { view },
                    update = { it.alpha = if (shown && !covered) 1f else 0f },
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                )
            }
            if (webView != null && (!shown || covered)) {
                Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            val view = webView
            if (debugButton && view != null && shown && !covered && !zoomed) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                    DebugButton(
                        visible = true,
                        onClick = { onDebugDump(view) },
                        modifier = Modifier.padding(start = 12.dp, bottom = 72.dp),
                    )
                }
            }
        }
    }

    when (kind) {
        PageKind.Notifications -> PopupFrame(whole = deeper, onClose = onClose) {
            if (!deeper) {
                PageBar(onBack = null, onClose = onClose) {
                    Text("Ειδοποιήσεις", style = MaterialTheme.typography.titleMedium)
                }
            }
            page()
        }
        PageKind.Post, PageKind.Reel -> page()
        PageKind.Search -> Column(Modifier.fillMaxSize()) {
            // Kept while out of sight, for the words in it.
            Box(if (deeper) Modifier.height(0.dp).clipToBounds() else Modifier) {
                SearchBar(
                    onBack = { back() },
                    onClose = onClose,
                    onSearch = { open(SEARCH_URL_PREFIX + Uri.encode(it)) },
                )
            }
            page()
        }
    }
}

/**
 * A card under the feed's bar, or the [whole] screen. Always as wide as the screen: the
 * page works out its layout for the width it was opened at.
 */
@Composable
internal fun PopupFrame(whole: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = "Κλείσιμο",
                    onClick = onClose,
                ),
        )
        Surface(
            shape = RoundedCornerShape(if (whole) 0.dp else 22.dp),
            color = MaterialTheme.colorScheme.bar,
            shadowElevation = 12.dp,
            modifier = Modifier
                .padding(top = if (whole) 0.dp else BarHeight + 4.dp)
                .fillMaxWidth()
                .height(if (whole) height else height * 0.76f),
        ) {
            Column(content = content)
        }
    }
}

@Composable
internal fun SearchBar(onBack: () -> Unit, onClose: () -> Unit, onSearch: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    PageBar(onBack, onClose) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) {
                Text("Αναζήτηση στο Facebook", style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (text.isNotBlank()) {
                            focusManager.clearFocus()
                            onSearch(text.trim())
                        }
                    },
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
    }
}

@Composable
internal fun PageBar(onBack: (() -> Unit)?, onClose: () -> Unit, title: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.bar, contentColor = MaterialTheme.colorScheme.onSurface) {
        Row(
            Modifier.fillMaxWidth().height(BarHeight).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Πίσω") }
            }
            Box(Modifier.weight(1f).padding(start = if (onBack != null) 4.dp else 16.dp)) { title() }
            // Straight to the feed, however deep the page was browsed.
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Επιστροφή στο feed") }
        }
    }
}

/** Quiet while the app is away, gone with the screen. */
@Composable
private fun KeepWithActivity(view: WebView) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createPage(
    context: android.content.Context,
    dress: DressBridge,
    displayPreferences: FeedDisplayPreferences,
    media: MediaBridge,
    onMoved: (WebView) -> Unit,
) = WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    addJavascriptInterface(dress, "NativeDress")
    addJavascriptInterface(displayPreferences, "NativeDisplay")
    addJavascriptInterface(media, "NativeMedia")
    webViewClient = FbWebViewClient(onHistoryChanged = onMoved, assets = PAGE_ASSETS)
}
