package com.chrisgrou.sanebook.sources

import com.chrisgrou.sanebook.Accent
import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chrisgrou.sanebook.feed.CommentSort
import com.chrisgrou.sanebook.feed.FeedPost
import com.chrisgrou.sanebook.feed.parsePosts
import com.chrisgrou.sanebook.feed.postsToJson
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.settingsDataStore by preferencesDataStore(name = "settings")
private val SOURCES_KEY = stringSetPreferencesKey("sources")
private val LAYOUT_KEY = stringPreferencesKey("feed_layout")

private val COMMENT_SORT_KEY = stringPreferencesKey("comment_sort")
private val EMOJI_KEY = booleanPreferencesKey("emoji_reactions")
private val LEFT_HAND_KEY = booleanPreferencesKey("left_handed")
private val MUTED_KEY = stringSetPreferencesKey("muted_sources")
private val MUTED_AUTHORS_KEY = stringSetPreferencesKey("muted_authors")
private val HIDDEN_KEY = stringSetPreferencesKey("hidden_posts")
private val SAVED_KEY = stringPreferencesKey("saved_posts")

// Between the parts of one entry: in no name or number.
private const val PART = '\u0001'
// Posts long gone from the feed needn't be remembered as hidden.
private const val MOST_HIDDEN = 500
private val THEME_KEY = stringPreferencesKey("theme")
private val ACCENT_KEY = stringPreferencesKey("accent")

enum class ThemeChoice(val label: String) { System("Όπως το κινητό"), Light("Φωτεινό"), Dark("Σκούρο") }

enum class FeedLayout(val label: String) { Large("Μεγάλες εικόνες"), Compact("Λίστα") }

private val WHITESPACE = Regex("\\s+")

/** Names are compared ignoring case and spacing, since the user may have typed them. */
private fun normalized(name: String) = name.replace(WHITESPACE, " ").trim().lowercase()

fun Set<String>.hasSource(name: String): Boolean = name in SourceMatcher(this)

/** The list prepared once for looking up many names. */
class SourceMatcher(sources: Set<String>) {
    private val names = sources.mapTo(HashSet()) { normalized(it) }

    operator fun contains(name: String): Boolean = normalized(name) in names
}

/** What the user has chosen: the allow-list, and how posts are shown. */
class SourcesViewModel(application: Application) : AndroidViewModel(application) {

    private val store = application.settingsDataStore

    /** Null until read from disk, so "not loaded yet" is never taken for "empty". */
    val sources: StateFlow<Set<String>?> = store.data.map { it[SOURCES_KEY] ?: emptySet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val layout: StateFlow<FeedLayout> = store.data
        .map { saved -> FeedLayout.entries.find { it.name == saved[LAYOUT_KEY] } ?: FeedLayout.Large }
        .stateIn(viewModelScope, SharingStarted.Eagerly, FeedLayout.Large)

    fun setLayout(layout: FeedLayout) {
        viewModelScope.launch { store.edit { it[LAYOUT_KEY] = layout.name } }
    }

    /** The order a post's comments open in. */
    val commentSort: StateFlow<CommentSort> = store.data
        .map { saved -> CommentSort.entries.find { it.name == saved[COMMENT_SORT_KEY] } ?: CommentSort.Top }
        .stateIn(viewModelScope, SharingStarted.Eagerly, CommentSort.Top)

    fun setCommentSort(sort: CommentSort) {
        viewModelScope.launch { store.edit { it[COMMENT_SORT_KEY] = sort.name } }
    }

    val emojiReactions: StateFlow<Boolean> = store.data.map { it[EMOJI_KEY] ?: false }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val leftHanded: StateFlow<Boolean> = store.data.map { it[LEFT_HAND_KEY] ?: false }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setEmojiReactions(emoji: Boolean) {
        viewModelScope.launch { store.edit { it[EMOJI_KEY] = emoji } }
    }

    fun setLeftHanded(left: Boolean) {
        viewModelScope.launch { store.edit { it[LEFT_HAND_KEY] = left } }
    }

    /** Null until read, so that nothing unwanted flashes by first. */
    val unwanted: StateFlow<Unwanted?> = store.data.map { saved ->
        Unwanted(
            muted = saved[MUTED_KEY].orEmpty().associate { it.substringBefore(PART) to it.substringAfter(PART).toLong() },
            authors = saved[MUTED_AUTHORS_KEY].orEmpty()
                .mapTo(HashSet()) { MutedAuthor(it.substringBefore(PART), it.substringAfter(PART)) },
            posts = saved[HIDDEN_KEY].orEmpty().mapTo(HashSet()) { it.substringBefore(PART) },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Kept for later, the latest first. */
    val saved: StateFlow<List<FeedPost>> = store.data.map { parsePosts(it[SAVED_KEY] ?: "[]") }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val savedIds: StateFlow<Set<String>> = saved.map { posts -> posts.mapTo(HashSet()) { it.id } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** [until] null ends it. */
    fun setMuted(source: String, until: Long?) = change(MUTED_KEY) { entries ->
        entries.filterNot { it.substringBefore(PART) == source }.toSet() + listOfNotNull(until?.let { "$source$PART$it" })
    }

    fun setAuthorMuted(entry: MutedAuthor, muted: Boolean) = change(MUTED_AUTHORS_KEY) {
        val text = "${entry.group}$PART${entry.author}"
        if (muted) it + text else it - text
    }

    fun setHidden(postId: String, hidden: Boolean) = change(HIDDEN_KEY) { entries ->
        val others = entries.filterNot { it.substringBefore(PART) == postId }
        if (hidden) {
            (others + "$postId$PART${System.currentTimeMillis()}")
                .sortedByDescending { it.substringAfter(PART).toLong() }.take(MOST_HIDDEN).toSet()
        } else {
            others.toSet()
        }
    }

    fun showAllHidden() = change(HIDDEN_KEY) { emptySet() }

    fun setSaved(post: FeedPost, keep: Boolean) {
        viewModelScope.launch {
            store.edit { saved ->
                val others = parsePosts(saved[SAVED_KEY] ?: "[]").filter { it.id != post.id }
                saved[SAVED_KEY] = postsToJson(if (keep) listOf(post) + others else others)
            }
        }
    }

    private fun change(key: Preferences.Key<Set<String>>, how: (Set<String>) -> Set<String>) {
        viewModelScope.launch { store.edit { it[key] = how(it[key].orEmpty()) } }
    }

    val theme: StateFlow<ThemeChoice> = store.data
        .map { saved -> ThemeChoice.entries.find { it.name == saved[THEME_KEY] } ?: ThemeChoice.System }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeChoice.System)

    /** Null until read. */
    val accent: StateFlow<Accent?> = store.data
        .map { saved -> Accent.entries.find { it.name == saved[ACCENT_KEY] } ?: Accent.Green }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setAccent(accent: Accent) {
        viewModelScope.launch { store.edit { it[ACCENT_KEY] = accent.name } }
    }

    fun setTheme(theme: ThemeChoice) {
        viewModelScope.launch { store.edit { it[THEME_KEY] = theme.name } }
    }

    fun add(names: List<String>) = update { current ->
        names.map { it.trim() }.filter { it.isNotEmpty() }
            .fold(current) { list, name -> if (list.hasSource(name)) list else list + name }
    }

    fun remove(name: String) = update { current ->
        current.filterNot { normalized(it) == normalized(name) }.toSet()
    }

    fun rename(oldName: String, newName: String) = update { it - oldName + newName.trim() }

    private fun update(change: (Set<String>) -> Set<String>) {
        viewModelScope.launch { store.edit { it[SOURCES_KEY] = change(it[SOURCES_KEY] ?: emptySet()) } }
    }
}
