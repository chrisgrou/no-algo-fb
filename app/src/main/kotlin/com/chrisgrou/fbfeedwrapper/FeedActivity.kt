package com.chrisgrou.fbfeedwrapper

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chrisgrou.fbfeedwrapper.debug.DUMP_FILTER_REPORT_JS
import com.chrisgrou.fbfeedwrapper.debug.DUMP_NAV_REPORT_JS
import com.chrisgrou.fbfeedwrapper.debug.DUMP_VIEWPORT_HTML_JS
import com.chrisgrou.fbfeedwrapper.debug.DebugButton
import com.chrisgrou.fbfeedwrapper.debug.shareHtmlDump
import com.chrisgrou.fbfeedwrapper.dress.AppearanceScreen
import com.chrisgrou.fbfeedwrapper.dress.DressBridge
import com.chrisgrou.fbfeedwrapper.dress.DressPreferences
import com.chrisgrou.fbfeedwrapper.dress.FeedTopBar
import com.chrisgrou.fbfeedwrapper.dress.FeedView
import com.chrisgrou.fbfeedwrapper.dress.SaneBookTheme
import com.chrisgrou.fbfeedwrapper.dress.SystemBars
import com.chrisgrou.fbfeedwrapper.dress.rememberBarShown
import com.chrisgrou.fbfeedwrapper.dress.showIcon
import com.chrisgrou.fbfeedwrapper.filter.FeedFilterBridge
import com.chrisgrou.fbfeedwrapper.history.HistoryScreen
import com.chrisgrou.fbfeedwrapper.history.PostHistoryPreferences
import com.chrisgrou.fbfeedwrapper.media.CLOSE_ZOOM_JS
import com.chrisgrou.fbfeedwrapper.media.MediaBridge
import com.chrisgrou.fbfeedwrapper.media.MediaDownloader
import com.chrisgrou.fbfeedwrapper.media.VideoPlayer
import com.chrisgrou.fbfeedwrapper.media.VideoSaver
import com.chrisgrou.fbfeedwrapper.media.VideoSource
import com.chrisgrou.fbfeedwrapper.nav.NavigationBridge
import com.chrisgrou.fbfeedwrapper.page.PageKind
import com.chrisgrou.fbfeedwrapper.page.PageScreen
import com.chrisgrou.fbfeedwrapper.page.isReel
import com.chrisgrou.fbfeedwrapper.page.stepBack
import com.chrisgrou.fbfeedwrapper.settings.AllowedSourcesScreen
import com.chrisgrou.fbfeedwrapper.settings.DebugToggles
import com.chrisgrou.fbfeedwrapper.settings.EnhancementsScreen
import com.chrisgrou.fbfeedwrapper.settings.FeedDisplayPreferences
import com.chrisgrou.fbfeedwrapper.settings.SettingsScreen
import com.chrisgrou.fbfeedwrapper.settings.SettingsViewModel
import com.chrisgrou.fbfeedwrapper.sync.SourceSyncScreen
import com.chrisgrou.fbfeedwrapper.update.UpdateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener

private const val FEED_URL = "https://m.facebook.com"

private const val WEBVIEW_STATE_KEY = "webview_state"
private const val REFRESH_FILTER_JS = "window.__ffwRefreshAllowed && window.__ffwRefreshAllowed();"
private const val REFRESH_DISPLAY_JS = "window.__ffwRefreshDisplay && window.__ffwRefreshDisplay();"
private const val REFRESH_SCROLL_TOP_JS = "window.__ffwRefreshScrollTop && window.__ffwRefreshScrollTop();"
private const val REFRESH_DRESS_JS = "window.__ffwDress && window.__ffwDress();"
private const val CAPTURE_HISTORY_JS = "window.__ffwCaptureHistory && window.__ffwCaptureHistory();"
private const val SEARCH_URL_PREFIX = "https://m.facebook.com/search/top/?q="

private const val VIDEO_CLOSED_JS = "window.__ffwVideo && window.__ffwVideo.closed();"
private const val VIDEO_ON_FACEBOOK_JS = "window.__ffwVideo && window.__ffwVideo.onFacebook();"

// See FeedActivity.isRecentDuplicateSave.
private const val DUPLICATE_SAVE_WINDOW_MS = 15_000L

class FeedActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var restoredState: Bundle? = null
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // Set once on a cold start from a tapped Facebook link (see the manifest's VIEW
    // intent-filter) and read once by App() to decide the very first page loaded —
    // separate from pendingExternalUrl below, which is Compose state read reactively on
    // every subsequent link tap while the Activity is already alive.
    private var startUrl: String = FEED_URL
    // Backed by Compose state (not a plain var) so App()'s LaunchedEffect actually
    // re-runs when singleTask hands this Activity a new VIEW intent for a link tapped
    // while the app was already running — a plain var wouldn't trigger recomposition.
    private var pendingExternalUrl by mutableStateOf<String?>(null)
    // A reel from a link elsewhere: over everything, and what was on screen stays under it.
    private var reel by mutableStateOf<String?>(null)
    // Left since it came: then closing it is not the way back to the other app any more.
    private var leftSinceReel = false

    // Only ever needed below API 29 (see the manifest's own maxSdkVersion note) — a
    // launcher has to be registered before the Activity reaches STARTED, so this lives
    // here as a property rather than being created on demand inside saveImage().
    private var pendingImageAction: (() -> Unit)? = null
    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingImageAction
            pendingImageAction = null
            if (granted) action?.invoke()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoredState = savedInstanceState?.getBundle(WEBVIEW_STATE_KEY)
        // A restored WebView state already has its own last-loaded URL, which
        // restoreState() below wins with regardless — this only matters for a genuine
        // cold start (restoredState == null), where it decides what loadUrl() sees
        // instead of the feed root.
        // A reel only when it was just tapped: not when the activity is made again, or
        // brought back from the list of recent apps, with the same intent.
        val link = urlFromIntent(intent)
        if (link != null && isReel(link)) {
            val old = savedInstanceState != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
            if (!old) openReel(link)
        }
        startUrl = link?.takeUnless(::isReel) ?: FEED_URL

        setContent {
            App(
                restoredState = restoredState,
                startUrl = startUrl,
                pendingExternalUrl = pendingExternalUrl,
                onPendingExternalUrlHandled = { pendingExternalUrl = null },
                reel = reel,
                onReelClosed = {
                    reel = null
                    // To the app the link was in.
                    if (!leftSinceReel) moveTaskToBack(true)
                },
                onWebViewCreated = { webView = it },
                onDebugDump = ::captureDebugDump,
                onSaveImage = ::saveImage,
                onSaveImageDataUrl = ::saveImageDataUrl,
                onImageResolveFailed = ::onImageResolveFailed,
                savingVideo = savingVideo,
                onSaveVideo = ::saveVideo,
            )
        }
    }

    // singleTask (see the manifest) means a second tap on a Facebook link while this
    // Activity is already running hands the URL here instead of going through
    // onCreate again — the WebView (and everything else) stays exactly as it was.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        urlFromIntent(intent)?.let { if (isReel(it)) openReel(it) else pendingExternalUrl = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val state = Bundle()
        webView?.saveState(state)
        outState.putBundle(WEBVIEW_STATE_KEY, state)
    }

    // Freezing the page while we're backgrounded is the second half of "come back to
    // the feed exactly where you left it" (resume_guard.js is the first): left running,
    // Facebook's own polling keeps ticking off-screen and can re-fetch the feed out
    // from under the user, so returning shows fresh content at the top even though the
    // WebView was never recreated. Paused, its JS simply picks up mid-thought.
    //
    // Note these fire on real backgrounding only — moving between the feed and Settings
    // is Compose navigation inside one Activity, which never reaches onPause.
    override fun onPause() {
        super.onPause()
        // Before anything is paused: records the topmost visible post (see
        // post_history.js) so Settings → Ιστορικό has a "what was I looking at" entry
        // for this backgrounding to show, even though scroll position itself isn't
        // recoverable.
        webView?.evaluateJavascript(CAPTURE_HISTORY_JS, null)
        webView?.onPause()
        webView?.pauseTimers()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        webView?.resumeTimers()
    }

    private fun openReel(url: String) {
        reel = url
        leftSinceReel = false
    }

    // Not while the app is on screen: some phones close it when the launcher entry it was
    // opened from is swapped for another.
    override fun onStop() {
        super.onStop()
        if (reel != null) leftSinceReel = true
        showIcon(this, DressPreferences(this).accent.value)
    }

    // The WebView now outlives every composition (see App()), so nothing else would
    // ever release it — and it holds the whole rendered feed plus its JS heap.
    override fun onDestroy() {
        webView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
        webView = null
        activityScope.cancel()
        super.onDestroy()
    }

    // Only android.intent.action.VIEW carries a link tapped elsewhere — MAIN (the
    // launcher icon) has no data, and this returning null for it is what keeps a plain
    // app-icon tap loading the normal feed instead of trying to "open" nothing.
    private fun urlFromIntent(intent: Intent?): String? =
        intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data?.toString()

    // Shared by saveImage() and saveImageDataUrl() below: both need the same
    // below-API-29 permission gate before touching MediaStore at all, differing only
    // in which suspend call they actually make once it's granted.
    private fun withStoragePermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            pendingImageAction = action
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        action()
    }

    // The "..." menu's Save gives no feedback until Facebook has finished producing the
    // image on its own side, which can take a while — and a second tap in the meantime
    // used to save the same photo again. The same content arriving again within this
    // window is treated as that repeat, not as a new request.
    private var lastSaveKey: String? = null
    private var lastSaveAtMs = 0L

    private fun isRecentDuplicateSave(key: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (key == lastSaveKey && now - lastSaveAtMs < DUPLICATE_SAVE_WINDOW_MS) {
            Toast.makeText(this, "Η φωτογραφία έχει ήδη αποθηκευτεί", Toast.LENGTH_SHORT).show()
            return true
        }
        lastSaveKey = key
        lastSaveAtMs = now
        return false
    }

    // Reachable from WebView.setDownloadListener for a plain http(s) image URL — see
    // MediaBridge.onImageUrl / MediaDownloader.saveImage.
    private fun saveImage(url: String) = withStoragePermission {
        if (isRecentDuplicateSave(url)) return@withStoragePermission
        activityScope.launch { reportSaveResult(MediaDownloader.saveImage(this@FeedActivity, url)) }
    }

    // The blob:/data: counterpart: image_save.js resolves those inside the page's own
    // JS context first (see its own comment on why a blob: URL can't be fetched from
    // here at all) and hands over the actual bytes as a data: URL instead — see
    // MediaBridge.onImageDataUrl / MediaDownloader.saveImageDataUrl.
    private fun saveImageDataUrl(dataUrl: String) = withStoragePermission {
        if (isRecentDuplicateSave("data:${dataUrl.length}:${dataUrl.hashCode()}")) return@withStoragePermission
        activityScope.launch { reportSaveResult(MediaDownloader.saveImageDataUrl(this@FeedActivity, dataUrl)) }
    }

    // A blob:/data: resolve that failed inside the page's own JS — see
    // MediaBridge.onImageResolveFailed / image_save.js.
    private fun onImageResolveFailed(reason: String) {
        Toast.makeText(this, "Αποτυχία αποθήκευσης εικόνας: $reason", Toast.LENGTH_LONG).show()
    }

    // The one being saved and how much of it, in percent. Goes on with the player closed.
    private var savingVideo by mutableStateOf<Pair<VideoSource, Int>?>(null)

    private fun saveVideo(source: VideoSource) = withStoragePermission {
        if (savingVideo != null) {
            Toast.makeText(this, "Κατεβαίνει ακόμα το προηγούμενο βίντεο", Toast.LENGTH_SHORT).show()
            return@withStoragePermission
        }
        savingVideo = source to 0
        activityScope.launch {
            val result = VideoSaver.save(this@FeedActivity, source) { savingVideo = source to it }
            savingVideo = null
            val message = result.fold(
                onSuccess = { if (it.small) "Το βίντεο αποθηκεύτηκε, αλλά σε μικρή ανάλυση" else "Αποθηκεύτηκε στη Συλλογή" },
                onFailure = { "Αποτυχία αποθήκευσης βίντεο: ${it.message}" },
            )
            Toast.makeText(this@FeedActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    // The reason, not just pass/fail, so a network/CDN problem can be told apart from a
    // MediaStore one.
    private fun reportSaveResult(result: Result<Uri>) {
        if (result.isSuccess) {
            Toast.makeText(this, "Αποθηκεύτηκε στη Συλλογή", Toast.LENGTH_SHORT).show()
        } else {
            // Another try is no repeat.
            lastSaveKey = null
            val error = result.exceptionOrNull()
            Toast.makeText(
                this,
                "Αποτυχία αποθήκευσης εικόνας: ${error?.message}",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    // Held here (Activity-scoped), not in FbWebViewScreen's own composable state, so
    // it's still callable from the Debug menu inside Settings — a different screen,
    // where FbWebViewScreen (and any local WebView reference it held) isn't part of
    // the composition. Compose doesn't destroy the underlying WebView just because
    // AndroidView left composition (nothing here calls WebView.destroy()), so this
    // reference and evaluateJavascript on it both stay valid across screens — the
    // same assumption onSaveInstanceState above already relies on.
    private fun captureDebugDump(web: WebView) {
        web.evaluateJavascript(DUMP_FILTER_REPORT_JS) { reportResult ->
            val filterReport = runCatching { JSONTokener(reportResult).nextValue() as String }
                .getOrNull().orEmpty()
            web.evaluateJavascript(DUMP_NAV_REPORT_JS) { navResult ->
                val navReport = runCatching { JSONTokener(navResult).nextValue() as String }
                    .getOrNull().orEmpty()
                val steps = web.copyBackForwardList()
                val history = "===== PAGES GONE THROUGH =====\n" + (0 until steps.size).joinToString("\n") {
                    val page = steps.getItemAtIndex(it)
                    "${if (it == steps.currentIndex) ">" else " "} [$it] ${page.title} | ${page.url}"
                }
                val report = listOf(filterReport, navReport, history).filter { it.isNotBlank() }.joinToString("\n\n")
                web.evaluateJavascript(DUMP_VIEWPORT_HTML_JS) { htmlResult ->
                    val html = runCatching { JSONTokener(htmlResult).nextValue() as String }
                        .getOrNull().orEmpty()
                    if (filterReport.isBlank() && navReport.isBlank() && html.isBlank()) {
                        Toast.makeText(this, "Δεν βρέθηκε περιεχόμενο", Toast.LENGTH_SHORT).show()
                        return@evaluateJavascript
                    }
                    shareHtmlDump(this, report, html)
                }
            }
        }
    }
}

/** Facebook's own menu. Its "Feeds", the feed in order of time, has no address of its own: the
 *  menu's button is the only way there. */
private const val MENU_URL = "https://m.facebook.com/bookmarks/"

/** Presses it, once the page is ready for that. */
private const val PRESS_FEEDS_JS = """
(function () {
  if (location.pathname.indexOf('/bookmarks') !== 0 || document.readyState !== 'complete') return false;
  if (document.querySelector('.pre-hydration')) return false;
  var button = document.querySelector('[role="button"][aria-label="Feeds"]');
  if (!button) return false;
  button.click();
  return true;
})();
"""

private enum class Screen { Feed, Settings, Sync, AllowedSources, Enhancements, History, Appearance }

@Composable
private fun App(
    restoredState: Bundle?,
    startUrl: String,
    pendingExternalUrl: String?,
    onPendingExternalUrlHandled: () -> Unit,
    reel: String?,
    onReelClosed: () -> Unit,
    onWebViewCreated: (WebView) -> Unit,
    onDebugDump: (WebView) -> Unit,
    onSaveImage: (String) -> Unit,
    onSaveImageDataUrl: (String) -> Unit,
    onImageResolveFailed: (String) -> Unit,
    savingVideo: Pair<VideoSource, Int>?,
    onSaveVideo: (VideoSource) -> Unit,
) {
    var screen by remember { mutableStateOf(Screen.Feed) }
    // Activity-scoped, so results (list edits, sync imports, an update check) land
    // wherever the app navigates back to afterwards.
    val settingsViewModel: SettingsViewModel = viewModel()
    val updateViewModel: UpdateViewModel = viewModel()
    val context = LocalContext.current
    val debugToggles = remember { DebugToggles(context) }
    val displayPreferences = remember { FeedDisplayPreferences(context) }
    val historyPreferences = remember { PostHistoryPreferences(context) }

    val dressPreferences = remember { DressPreferences(context) }
    val dressBridge = remember { DressBridge(dressPreferences, displayPreferences, bar = true) }

    val filterBridge = remember { FeedFilterBridge() }
    val navBridge = remember { NavigationBridge(onOpenSettings = { screen = Screen.Settings }) }
    val debugButtonEnabled by debugToggles.debugButtonEnabled.collectAsState()
    var canGoBack by remember { mutableStateOf(false) }

    // A photo made larger over the page, and a video with the page it was tapped on.
    var zoomed by remember { mutableStateOf(false) }
    var video by remember { mutableStateOf<Pair<WebView, VideoSource>?>(null) }

    // Back must not lead from the home page to where it was left for.
    val forgetHistory = remember { booleanArrayOf(false) }

    // Built once here, for as long as this Activity lives — deliberately not inside
    // FbWebViewScreen's AndroidView factory, where it used to be. A factory lambda runs
    // again every time its AndroidView re-enters composition, so opening Settings and
    // coming back built a second WebView and loadUrl'd the feed from scratch (leaking
    // the first, which nothing ever destroyed): the user lost their place for the same
    // reason a backgrounded-and-recreated Activity loses it. One instance, reattached
    // to whichever composition currently wants it, keeps the live DOM — scroll offset,
    // loaded posts and all — across both.
    // Not with a link to open, nor without the look, which is what tells where the page is.
    val startsLatest = remember {
        (startUrl == FEED_URL && dressPreferences.on.value && displayPreferences.start.value == FeedView.Latest)
            // The bar says so from the start, and not the home view until the page is there.
            .also { if (it) displayPreferences.setView(FeedView.Latest) }
    }
    val webView = remember {
        createFeedWebView(
            context = context,
            restoredState = restoredState.takeIf { !startsLatest },
            startUrl = if (startsLatest) MENU_URL else startUrl,
            filterBridge = filterBridge,
            navBridge = navBridge,
            debugToggles = debugToggles,
            displayPreferences = displayPreferences,
            dressBridge = dressBridge,
            historyPreferences = historyPreferences,
            onHistoryChanged = {
                if (forgetHistory[0]) {
                    forgetHistory[0] = false
                    it.clearHistory()
                }
                canGoBack = it.canGoBack()
                zoomed = false
            },
            onSaveImage = onSaveImage,
            onSaveImageDataUrl = onSaveImageDataUrl,
            onImageResolveFailed = onImageResolveFailed,
            onVideo = { page, source -> video = page to source },
            onZoom = { zoomed = it },
        )
    }
    LaunchedEffect(webView) { onWebViewCreated(webView) }

    // From the bar's clock to Facebook's "Feeds". The menu passes by covered; if it comes to
    // nothing it is uncovered, for the user to press there.
    var openingLatest by remember { mutableStateOf(startsLatest) }
    val menuLoading = remember { booleanArrayOf(startsLatest) }
    LaunchedEffect(openingLatest) {
        if (!openingLatest) return@LaunchedEffect
        if (menuLoading[0]) menuLoading[0] = false else webView.loadUrl(MENU_URL)
        var presses = 0
        // Quarters of a second to give a press before the next, and until the page answered.
        var wait = 0
        var asked = false
        repeat(48) {
            delay(250)
            if (dressBridge.state.value.feeds) {
                openingLatest = false
                return@LaunchedEffect
            }
            if (wait > 0) wait--
            if (wait == 0 && !asked && presses < 2) {
                asked = true
                webView.evaluateJavascript(PRESS_FEEDS_JS) { pressed ->
                    asked = false
                    if (pressed == "true") {
                        presses++
                        wait = 14
                    }
                }
            }
        }
        openingLatest = false
        Toast.makeText(context, "Πάτα «Feeds» στο μενού", Toast.LENGTH_LONG).show()
    }

    // Over the feed, which stays as it is underneath.
    var page by remember { mutableStateOf<PageKind?>(null) }
    val post by dressBridge.post.collectAsState()
    LaunchedEffect(post) {
        if (post == null) return@LaunchedEffect
        if (page == null && screen == Screen.Feed) page = PageKind.Post else dressBridge.postClosed()
    }

    // Handles a Facebook link tapped while the app was already running (singleTask
    // hands FeedActivity.onNewIntent the new intent instead of recreating anything —
    // see there). A cold start's own first URL is startUrl above, loaded once by
    // createFeedWebView itself; this is only for every load after that.
    LaunchedEffect(pendingExternalUrl) {
        val url = pendingExternalUrl ?: return@LaunchedEffect
        openingLatest = false
        webView.loadUrl(url)
        screen = Screen.Feed
        page = null
        dressBridge.postClosed()
        onPendingExternalUrlHandled()
    }

    // Facebook's number as it was when the notifications were last opened. The feed's own
    // page doesn't hear that they were seen on the other one.
    var seenUnread by remember { mutableIntStateOf(0) }
    val dressState by dressBridge.state.collectAsState()
    LaunchedEffect(dressState.unread) { if (dressState.unread < seenUnread) seenUnread = 0 }

    val dressed by dressPreferences.on.collectAsState()
    val accent by dressPreferences.accent.collectAsState()
    val dark by dressPreferences.dark.collectAsState()

    // The page can also change places by itself: to "Feeds" through Facebook's menu, or away
    // from it by Facebook's own arrow. A post over the feed is still in the view it is from.
    // Without the look nothing tells the app where the page is.
    LaunchedEffect(dressState, openingLatest, dressed) {
        val now = dressBridge.state.value
        if (dressed && (openingLatest || !now.feed)) return@LaunchedEffect
        if (dressed && now.feeds) {
            displayPreferences.setView(FeedView.Latest)
        } else if (displayPreferences.view.value == FeedView.Latest) {
            displayPreferences.setView(displayPreferences.homeView)
        }
    }

    SaneBookTheme(dark = dressed && dark, accent = accent) {
        SystemBars(dressed)
        when (screen) {
            Screen.Appearance -> AppearanceScreen(
                onBack = { screen = Screen.Settings },
                preferences = dressPreferences,
            )
            Screen.Feed -> FbWebViewScreen(
                webView = webView,
                canGoBack = canGoBack,
                zoomed = zoomed,
                onDebugDump = { onDebugDump(webView) },
                settingsViewModel = settingsViewModel,
                filterBridge = filterBridge,
                debugToggles = debugToggles,
                displayPreferences = displayPreferences,
                dressPreferences = dressPreferences,
                dressBridge = dressBridge,
                unread = dressState.unread - seenUnread,
                onOpenPage = { kind ->
                    if (kind == PageKind.Notifications) seenUnread = dressState.unread
                    page = kind
                },
                onOpenSettings = { screen = Screen.Settings },
                openingLatest = openingLatest,
                onLatest = { openingLatest = true },
                onHome = {
                    openingLatest = false
                    forgetHistory[0] = true
                    webView.loadUrl(FEED_URL)
                },
            )
            Screen.Settings -> SettingsScreen(
                onBack = { screen = Screen.Feed },
                onOpenAppearance = { screen = Screen.Appearance },
                onOpenEnhancements = { screen = Screen.Enhancements },
                debugToggles = debugToggles,
                updateViewModel = updateViewModel,
            )
            Screen.Sync -> SourceSyncScreen(
                existing = settingsViewModel.allowedPages.collectAsState().value,
                onCancel = { screen = Screen.AllowedSources },
                onConfirm = { names ->
                    settingsViewModel.addPages(names)
                    screen = Screen.AllowedSources
                },
            )
            Screen.AllowedSources -> AllowedSourcesScreen(
                onBack = { screen = Screen.Enhancements },
                onOpenSync = { screen = Screen.Sync },
                displayPreferences = displayPreferences,
                dressed = dressed,
                settingsViewModel = settingsViewModel,
            )
            Screen.Enhancements -> EnhancementsScreen(
                onBack = { screen = Screen.Settings },
                onOpenAllowedSources = { screen = Screen.AllowedSources },
                onOpenHistory = { screen = Screen.History },
                displayPreferences = displayPreferences,
                dressPreferences = dressPreferences,
                debugToggles = debugToggles,
            )
            Screen.History -> HistoryScreen(
                onBack = { screen = Screen.Enhancements },
                historyPreferences = historyPreferences,
                // No real permalink is ever available (see PostHistoryPreferences' own
                // comment on why) — a Facebook search for the source's name is the closest
                // this can get the user back, so this leaves Settings and drops straight
                // into the feed screen showing that search's results.
                onOpenSearch = { query ->
                    webView.loadUrl(SEARCH_URL_PREFIX + Uri.encode(query))
                    screen = Screen.Feed
                },
            )
        }
        page?.let { kind ->
            PageScreen(
                kind = kind,
                address = post,
                onClose = {
                    page = null
                    dressBridge.postClosed()
                },
                dressPreferences = dressPreferences,
                displayPreferences = displayPreferences,
                onSaveImage = onSaveImage,
                onSaveImageDataUrl = onSaveImageDataUrl,
                onImageResolveFailed = onImageResolveFailed,
                onVideo = { from, source -> video = from to source },
                debugButton = BuildConfig.DEBUG && debugButtonEnabled,
                onDebugDump = onDebugDump,
            )
        }
        // Facebook's own page of the reel, asked for in the player's menu.
        var reelOnFacebook by remember(reel) { mutableStateOf(false) }
        LaunchedEffect(reel) { video = null }
        reel?.let { address ->
            key(address) {
                PageScreen(
                    kind = PageKind.Reel,
                    address = address,
                    uncovered = reelOnFacebook,
                    onClose = {
                        video = null
                        onReelClosed()
                    },
                    dressPreferences = dressPreferences,
                    displayPreferences = displayPreferences,
                    onSaveImage = onSaveImage,
                    onSaveImageDataUrl = onSaveImageDataUrl,
                    onImageResolveFailed = onImageResolveFailed,
                    onVideo = { from, source -> video = from to source },
                    debugButton = BuildConfig.DEBUG && debugButtonEnabled,
                    onDebugDump = onDebugDump,
                )
            }
        }
        video?.let { (from, source) ->
            VideoPlayer(
                source = source,
                saving = savingVideo?.takeIf { it.first === source }?.second,
                onSave = { onSaveVideo(source) },
                onOpenOnFacebook = {
                    video = null
                    if (reel != null) reelOnFacebook = true
                    from.evaluateJavascript(VIDEO_ON_FACEBOOK_JS, null)
                },
                onDismiss = {
                    video = null
                    from.evaluateJavascript(VIDEO_CLOSED_JS, null)
                    // The reel's player is all there is of it.
                    if (reel != null && !reelOnFacebook) onReelClosed()
                },
            )
        }
    }
}

/**
 * Builds the single WebView the whole Activity shares. Split out of the composition so
 * it can't accidentally be tied to one — see App()'s remember{} for why that mattered.
 */
@SuppressLint("SetJavaScriptEnabled")
private fun createFeedWebView(
    context: android.content.Context,
    restoredState: Bundle?,
    startUrl: String,
    filterBridge: FeedFilterBridge,
    navBridge: NavigationBridge,
    debugToggles: DebugToggles,
    displayPreferences: FeedDisplayPreferences,
    dressBridge: DressBridge,
    historyPreferences: PostHistoryPreferences,
    onHistoryChanged: (WebView) -> Unit,
    onSaveImage: (String) -> Unit,
    onSaveImageDataUrl: (String) -> Unit,
    onImageResolveFailed: (String) -> Unit,
    onVideo: (WebView, VideoSource) -> Unit,
    onZoom: (Boolean) -> Unit,
): WebView {
    // Lets `chrome://inspect` on a USB-connected desktop attach DevTools to this
    // WebView's live, authenticated session — the only practical way to read
    // m.facebook.com's real DOM and fix the feed_filter.js selectors.
    if (BuildConfig.DEBUG) {
        WebView.setWebContentsDebuggingEnabled(true)
    }

    return WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )

        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true

        // Persistent session: cookies are never cleared on close, so the user stays
        // logged in across app restarts.
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(this, true)

        addJavascriptInterface(filterBridge, "NativeFilter")
        addJavascriptInterface(debugToggles, "NativeFlags")
        addJavascriptInterface(navBridge, "NativeNav")
        addJavascriptInterface(displayPreferences, "NativeDisplay")
        addJavascriptInterface(dressBridge, "NativeDress")
        addJavascriptInterface(historyPreferences, "NativeHistory")
        webViewClient = FbWebViewClient(onHistoryChanged = onHistoryChanged)
        webChromeClient = WebChromeClient()

        // Catches a real HTTP download Facebook's own UI triggers directly (an
        // unrenderable mimetype, or a Content-Disposition: attachment response) — a
        // secondary path alongside the long-press handler below. An on-device test of
        // the "..." menu's own Save button hit this and failed with "Expected URL
        // scheme 'http' or 'https'": the url here can itself be a blob: URL (how some
        // of Facebook's own "Save" buttons work internally), which no native HTTP
        // client can fetch — only the page's own JS, which is what created it, can.
        // __ffwResolveImageForSave (image_save.js) does exactly what it does for a
        // long-press on the same kind of source: fetch the blob and hand the actual
        // bytes back over NativeMedia.onImageDataUrl. Video isn't handled yet —
        // PROJECT_CONTENT.md's own roadmap keeps it as a separate, later step.
        setDownloadListener { url, _, _, mimetype, _ ->
            // Reported as producing no feedback at all even after every path below was
            // given a guaranteed Toast — logged first, before any of that logic, in
            // case onDownloadStart itself either never fires or throws before reaching
            // any of it. Same shared timeline image_save.js and resume_guard.js already
            // log into, surfaced in the debug dump.
            evaluateJavascript(
                "window.__ffwLog && window.__ffwLog('setDownloadListener: mimetype=' + " +
                    "${JSONObject.quote(mimetype ?: "null")} + ' url=' + ${JSONObject.quote(url.take(80))});",
                null,
            )
            // mimetype is a Java String crossing the SAM boundary — Kotlin infers it
            // as non-null here, but nothing stops the actual WebView engine from
            // handing over a real null underneath that; ?.startsWith(...) == true
            // (not mimetype?.startsWith(...) ?: false, which reads the same but hides
            // the intent less) treats that the same as "not an image" instead of
            // crashing this callback with an NPE the WebView engine would otherwise
            // swallow silently — exactly the kind of total silence this was meant to
            // stop happening.
            if (mimetype?.startsWith("image/") != true) {
                Toast.makeText(context, "Η αποθήκευση υποστηρίζει προς το παρόν μόνο εικόνες", Toast.LENGTH_SHORT).show()
            } else if (url.startsWith("blob:") || url.startsWith("data:")) {
                evaluateJavascript(
                    "window.__ffwResolveImageForSave && window.__ffwResolveImageForSave(${JSONObject.quote(url)});",
                    null,
                )
            } else {
                onSaveImage(url)
            }
        }

        // The reliable path: image_save.js's own JS long-press detection, not
        // WebView's native OnLongClickListener/HitTestResult — an on-device test found
        // that never fired at all on a Facebook photo (see MediaBridge's own comment
        // on why: Facebook's photo viewer almost certainly preventDefault()s
        // touchstart for its own pinch/zoom/swipe gestures, which stops the platform's
        // long-press gesture detection before it ever starts).
        addJavascriptInterface(
            MediaBridge(
                onImageUrlCallback = onSaveImage,
                onImageDataUrlCallback = onSaveImageDataUrl,
                onImageResolveFailedCallback = onImageResolveFailed,
                onVideoCallback = { onVideo(this, it) },
                onZoomCallback = onZoom,
            ),
            "NativeMedia",
        )

        if (restoredState != null) {
            restoreState(restoredState)
        } else {
            loadUrl(startUrl)
        }
    }
}

@Composable
private fun FbWebViewScreen(
    webView: WebView,
    canGoBack: Boolean,
    zoomed: Boolean,
    onDebugDump: () -> Unit,
    settingsViewModel: SettingsViewModel = viewModel(),
    filterBridge: FeedFilterBridge,
    debugToggles: DebugToggles,
    displayPreferences: FeedDisplayPreferences,
    dressPreferences: DressPreferences,
    dressBridge: DressBridge,
    unread: Int,
    onOpenPage: (PageKind) -> Unit,
    onOpenSettings: () -> Unit,
    openingLatest: Boolean,
    onLatest: () -> Unit,
    onHome: () -> Unit,
) {
    val allowedPages by settingsViewModel.allowedPages.collectAsState()
    val view by displayPreferences.view.collectAsState()
    val filterLatest by displayPreferences.filterLatest.collectAsState()
    val hidden by displayPreferences.hidden.collectAsState()
    val debugButtonEnabled by debugToggles.debugButtonEnabled.collectAsState()
    val showScrollTopButton by displayPreferences.showScrollTopButton.collectAsState()
    val buttonSize by displayPreferences.buttonSize.collectAsState()
    val dressed by dressPreferences.on.collectAsState()
    val accent by dressPreferences.accent.collectAsState()
    val dressState by dressBridge.state.collectAsState()
    val barShown by rememberBarShown(webView)

    // Re-applies the filter in the already-loaded page whenever the user edits the
    // allowed-pages list in Settings, or goes to a view with other rules.
    LaunchedEffect(allowedPages, view, filterLatest) {
        filterBridge.allowedAuthors = allowedPages
        webView.evaluateJavascript(REFRESH_FILTER_JS, null)
    }

    // Same for dress.js: its look also depends on whether the page is dark or light, and
    // on which of the two views is chosen.
    LaunchedEffect(dressed, accent, hidden, view, dressState.dark) {
        webView.evaluateJavascript(REFRESH_DRESS_JS, null)
    }

    // Facebook's page has no colour of its own until it is there, and a WebView is white.
    // The app's own colours follow the page's; with the look off they don't, but this does.
    val pageColor = when {
        dressed -> MaterialTheme.colorScheme.background
        dressState.dark -> Color(0xFF18191A)
        else -> Color.White
    }
    LaunchedEffect(webView, pageColor) { webView.setBackgroundColor(pageColor.toArgb()) }

    // Re-applies feed_display.js's hide/show state whenever the user flips a display
    // toggle in Settings — including the first composition after navigating back to
    // the feed from there, which is what actually picks up a change made while this
    // screen wasn't on screen to react to it live.
    LaunchedEffect(hidden, view) {
        webView.evaluateJavascript(REFRESH_DISPLAY_JS, null)
    }

    // Re-applies the return-to-top button's on/off preference and size the same way.
    LaunchedEffect(showScrollTopButton, buttonSize) {
        webView.evaluateJavascript(REFRESH_SCROLL_TOP_JS, null)
    }

    // Without this, the system back gesture has nothing registered to intercept it, so
    // it falls straight through to the default (exit the app) instead of stepping back
    // through the page the user was just on — opening a post, going back, and getting
    // dumped on the Android home screen instead of the feed.
    BackHandler(enabled = canGoBack || dressState.feeds || openingLatest) {
        if (dressState.feeds || openingLatest) {
            displayPreferences.setView(displayPreferences.homeView)
            onHome()
        } else {
            webView.stepBack()
        }
    }
    // After the one above, to come before it.
    BackHandler(enabled = zoomed) { webView.evaluateJavascript(CLOSE_ZOOM_JS, null) }

    // The keyboard takes its room from the page.
    var tallest by remember { mutableStateOf(IntSize.Zero) }
    var typing by remember { mutableStateOf(false) }

    Box(
        Modifier.fillMaxSize().onSizeChanged {
            if (it.width != tallest.width || it.height > tallest.height) tallest = it
            typing = it.height < tallest.height * 3 / 4
        },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            // Hands back the Activity's existing WebView rather than building one. It
            // may still be attached to the holder of a previous composition (Compose
            // detaches the holder, not the child), and a View can only have one parent,
            // so unhook it first.
            factory = { webView.also { view -> (view.parent as? ViewGroup)?.removeView(view) } },
        )

        if (openingLatest) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp) }
            }
        }

        AnimatedVisibility(
            // In "Feeds" Facebook's own title is under it, and would come out in its place.
            visible = dressed && !zoomed && (openingLatest || dressState.feed && (barShown || dressState.feeds)),
            enter = slideInVertically { -it },
            exit = slideOutVertically { -it },
        ) {
            FeedTopBar(
                view = view,
                onView = { chosen ->
                    displayPreferences.setView(chosen)
                    val there = dressState.feeds || openingLatest
                    if (chosen == FeedView.Latest) {
                        if (!there) onLatest()
                    } else if (there) {
                        onHome()
                    }
                },
                unread = unread,
                onSearch = { onOpenPage(PageKind.Search) },
                onNotifications = { onOpenPage(PageKind.Notifications) },
                onSettings = onOpenSettings,
            )
        }

        // Settings → Debug. In the feed it comes and goes with the bar; anywhere else it stays,
        // since a post or a menu is what there is to capture.
        if (BuildConfig.DEBUG && debugButtonEnabled) {
            DebugButton(
                visible = !typing && !zoomed && (barShown || !dressState.feed),
                onClick = onDebugDump,
                // Level with the button to the top; elsewhere above the field of a comment.
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = if (dressState.feed) 16.dp else 72.dp),
            )
        }
    }
}
