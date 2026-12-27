package com.chrisgrou.sanebook.sources

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.settingsDataStore by preferencesDataStore(name = "settings")
private val SOURCES_KEY = stringSetPreferencesKey("sources")
private val HIDE_REACTIONS_KEY = booleanPreferencesKey("hide_reactions")

private val THEME_KEY = stringPreferencesKey("theme")

enum class ThemeChoice(val label: String) { System("Όπως το κινητό"), Light("Φωτεινό"), Dark("Σκούρο") }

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

    val hideReactions: StateFlow<Boolean> = store.data.map { it[HIDE_REACTIONS_KEY] ?: false }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val theme: StateFlow<ThemeChoice> = store.data
        .map { saved -> ThemeChoice.entries.find { it.name == saved[THEME_KEY] } ?: ThemeChoice.System }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeChoice.System)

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

    fun setHideReactions(hide: Boolean) {
        viewModelScope.launch { store.edit { it[HIDE_REACTIONS_KEY] = hide } }
    }

    private fun update(change: (Set<String>) -> Set<String>) {
        viewModelScope.launch { store.edit { it[SOURCES_KEY] = change(it[SOURCES_KEY] ?: emptySet()) } }
    }
}
