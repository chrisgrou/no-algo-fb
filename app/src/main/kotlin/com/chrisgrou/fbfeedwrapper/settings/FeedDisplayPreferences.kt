package com.chrisgrou.fbfeedwrapper.settings

import android.content.Context
import android.content.SharedPreferences
import android.webkit.JavascriptInterface
import com.chrisgrou.fbfeedwrapper.dress.FeedView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val PREFS_NAME = "feed_display"
private const val KEY_FILTERING_ENABLED = "filtering_enabled"
private const val KEY_FILTER_LATEST = "filter_latest"
private const val KEY_SHOW_SCROLL_TOP = "show_scroll_top_button"
private const val KEY_START = "start_view"
private const val KEY_OWN_PLAYER = "own_player"
private const val KEY_HIDE_RELATED = "hide_related_groups"
private const val KEY_COMMENT_SORT_AUTO = "comment_sort_auto"
private const val KEY_COMMENT_SORT = "comment_sort"
private const val KEY_BUTTON_SIZE = "floating_button_size"
const val MIN_BUTTON_SIZE = 44
const val MAX_BUTTON_SIZE = 88
const val DEFAULT_BUTTON_SIZE = 48

// Where builds up to 181 kept the last two of [Hideable], as one switch each.
private const val OLD_DRESS_PREFS = "dress"
private const val OLD_KEY_HIDE_TOP = "hide_top"

/**
 * What of Facebook's page can be left out, separately in each view of the bar.
 *
 * [views] are the ones it exists in: Facebook's "Feeds" has neither stories nor the field
 * for a new post.
 */
enum class Hideable(
    val key: String,
    val title: String,
    val detail: String,
    val views: List<FeedView> = FeedView.entries,
) {
    Bars("hide_bars", "Μπάρες του Facebook", "Καρτέλες, μενού ≡, επιλογές του 🕒. Στο ★ κρύβονται πάντα", listOf(FeedView.Latest, FeedView.All)),
    Reactions("hide_reactions", "Reactions", "Ο αριθμός κάτω από ποστ και σχόλια"),
    Suggested("hide_suggested", "Suggested for you", "Προτεινόμενες ομάδες και σελίδες"),
    People("hide_people_you_may_know", "People you may know", "Προτεινόμενοι φίλοι"),
    Creators("hide_creators", "Discover more creators", "Προτεινόμενοι δημιουργοί"),
    Question("hide_question", "Are you interested?", "Η ερώτηση με τα δύο κουμπιά μέσα σε ποστ"),
    Stories("hide_stories", "Stories", "Η σειρά στην κορυφή", listOf(FeedView.Mine, FeedView.All)),
    Composer("hide_composer", "Νέα δημοσίευση", "Το «What's on your mind»", listOf(FeedView.Mine, FeedView.All)),
}

/** The orders of comments that comment_sort.js can ask Facebook for, by these names. */
enum class CommentSort(val label: String) { All("Όλα"), Newest("Νεότερα") }

/**
 * Which view of the feed is on, and what each of them shows (Settings → Βελτιώσεις). The
 * page's scripts only ever ask about the view that is on, and are asked to look again when
 * it changes.
 */
class FeedDisplayPreferences(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Of the two that are Facebook's home page, the one last chosen: where the app starts,
     *  and where back leads from [FeedView.Latest]. */
    val homeView: FeedView
        get() = if (prefs.getBoolean(KEY_FILTERING_ENABLED, true)) FeedView.Mine else FeedView.All

    /** Where the app opens; null for [homeView]. */
    private val _start = MutableStateFlow(FeedView.entries.find { it.name == prefs.getString(KEY_START, null) })
    val start: StateFlow<FeedView?> = _start.asStateFlow()

    // The order of time isn't there yet when the app opens: it goes there from the home page.
    private val _view = MutableStateFlow(_start.value?.takeIf { it != FeedView.Latest } ?: homeView)
    val view: StateFlow<FeedView> = _view.asStateFlow()

    /** Whether [FeedView.Latest] is only my sources too, or all that I follow. */
    private val _filterLatest = MutableStateFlow(prefs.getBoolean(KEY_FILTER_LATEST, true))
    val filterLatest: StateFlow<Boolean> = _filterLatest.asStateFlow()

    private val _hidden = MutableStateFlow(
        loadHidden(context.getSharedPreferences(OLD_DRESS_PREFS, Context.MODE_PRIVATE)),
    )
    val hidden: StateFlow<Map<Hideable, Set<FeedView>>> = _hidden.asStateFlow()

    private val _showScrollTopButton = MutableStateFlow(prefs.getBoolean(KEY_SHOW_SCROLL_TOP, true))
    val showScrollTopButton: StateFlow<Boolean> = _showScrollTopButton.asStateFlow()

    private val _ownPlayer = MutableStateFlow(prefs.getBoolean(KEY_OWN_PLAYER, true))
    val ownPlayer: StateFlow<Boolean> = _ownPlayer.asStateFlow()

    /** Whether every post's comments are put in the order of [commentSort] by themselves. */
    private val _commentSortAuto = MutableStateFlow(prefs.getBoolean(KEY_COMMENT_SORT_AUTO, false))
    val commentSortAuto: StateFlow<Boolean> = _commentSortAuto.asStateFlow()

    private val _commentSort = MutableStateFlow(
        CommentSort.entries.find { it.name == prefs.getString(KEY_COMMENT_SORT, null) } ?: CommentSort.All,
    )
    val commentSort: StateFlow<CommentSort> = _commentSort.asStateFlow()

    /** Facebook's "Related groups", between a post and its comments. */
    private val _hideRelated = MutableStateFlow(prefs.getBoolean(KEY_HIDE_RELATED, true))
    val hideRelated: StateFlow<Boolean> = _hideRelated.asStateFlow()

    private val _buttonSize = MutableStateFlow(prefs.getInt(KEY_BUTTON_SIZE, DEFAULT_BUTTON_SIZE))
    val buttonSize: StateFlow<Int> = _buttonSize.asStateFlow()

    // Not chosen per view yet: as the single switch had it, which was for the filtered home
    // page with the last two, and for everywhere with the rest.
    private fun loadHidden(oldDress: SharedPreferences) = Hideable.entries.associateWith { what ->
        val saved = prefs.getStringSet(viewsKey(what), null)
        when {
            saved != null -> what.views.filter { it.name in saved }.toSet()
            // The first under a bar of the app's own.
            what == Hideable.Bars || what == Hideable.Question -> what.views.toSet()
            what == Hideable.Stories || what == Hideable.Composer ->
                if (oldDress.getBoolean(what.key, oldDress.getBoolean(OLD_KEY_HIDE_TOP, true))) setOf(FeedView.Mine) else emptySet()
            prefs.getBoolean(what.key, false) -> what.views.toSet()
            else -> emptySet()
        }
    }

    private fun viewsKey(what: Hideable) = what.key + "_in"

    fun setView(view: FeedView) {
        if (view != FeedView.Latest) {
            prefs.edit().putBoolean(KEY_FILTERING_ENABLED, view == FeedView.Mine).apply()
        }
        _view.value = view
    }

    fun setFilterLatest(filter: Boolean) {
        prefs.edit().putBoolean(KEY_FILTER_LATEST, filter).apply()
        _filterLatest.value = filter
    }

    fun setHidden(what: Hideable, view: FeedView, hide: Boolean) {
        val views = _hidden.value.getValue(what).let { if (hide) it + view else it - view }
        prefs.edit().putStringSet(viewsKey(what), views.map { it.name }.toSet()).apply()
        _hidden.value = _hidden.value + (what to views)
    }

    fun hides(what: Hideable): Boolean = _view.value in _hidden.value.getValue(what)

    fun setShowScrollTopButton(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_SCROLL_TOP, enabled).apply()
        _showScrollTopButton.value = enabled
    }

    fun setStart(view: FeedView?) {
        prefs.edit().putString(KEY_START, view?.name).apply()
        _start.value = view
    }

    fun setOwnPlayer(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OWN_PLAYER, enabled).apply()
        _ownPlayer.value = enabled
    }

    fun setCommentSortAuto(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_COMMENT_SORT_AUTO, enabled).apply()
        _commentSortAuto.value = enabled
    }

    fun setCommentSort(sort: CommentSort) {
        prefs.edit().putString(KEY_COMMENT_SORT, sort.name).apply()
        _commentSort.value = sort
    }

    fun setHideRelated(hide: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_RELATED, hide).apply()
        _hideRelated.value = hide
    }

    fun setButtonSize(size: Int) {
        val clamped = size.coerceIn(MIN_BUTTON_SIZE, MAX_BUTTON_SIZE)
        prefs.edit().putInt(KEY_BUTTON_SIZE, clamped).apply()
        _buttonSize.value = clamped
    }

    @JavascriptInterface
    fun getFilteringEnabled(): Boolean = when (_view.value) {
        FeedView.Mine -> true
        FeedView.Latest -> _filterLatest.value
        FeedView.All -> false
    }

    @JavascriptInterface
    fun getHideReactions(): Boolean = hides(Hideable.Reactions)

    @JavascriptInterface
    fun getHideSuggested(): Boolean = hides(Hideable.Suggested)

    @JavascriptInterface
    fun getHidePeopleYouMayKnow(): Boolean = hides(Hideable.People)

    @JavascriptInterface
    fun getHideCreators(): Boolean = hides(Hideable.Creators)

    @JavascriptInterface
    fun getHideQuestion(): Boolean = hides(Hideable.Question)

    @JavascriptInterface
    fun getHideRelated(): Boolean = _hideRelated.value

    @JavascriptInterface
    fun getShowScrollTopButton(): Boolean = _showScrollTopButton.value

    @JavascriptInterface
    fun getOwnPlayer(): Boolean = _ownPlayer.value

    /** The order to ask for unasked, or nothing. */
    @JavascriptInterface
    fun getCommentSort(): String = if (_commentSortAuto.value) _commentSort.value.name else ""

    @JavascriptInterface
    fun getButtonSize(): Int = _buttonSize.value
}
