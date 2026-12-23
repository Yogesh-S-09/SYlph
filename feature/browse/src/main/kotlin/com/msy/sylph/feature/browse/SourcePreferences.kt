package com.msy.sylph.feature.browse

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Browse's own choices, like Mihon's: pinned sources (shown first), the last source used,
 * and how global search and the Migrate tab list sources. Sources are named by [web] and
 * catalogues by [catalogue]. Kept in the "browse" preferences, which backups include; the
 * Anime library's Browse keeps its own ("browse-anime").
 */
class SourcePreferences(context: Context, file: String = "browse") {
    private val prefs = context.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)

    private val _pinned = MutableStateFlow(prefs.getStringSet(KEY_PINNED, null).orEmpty().toSet())
    val pinned: StateFlow<Set<String>> = _pinned.asStateFlow()

    private val _comicLanguages = MutableStateFlow(
        prefs.getStringSet(KEY_COMIC_LANGUAGES, null)?.toSet() ?: setOf(ALL_LANGUAGES, java.util.Locale.getDefault().language),
    )

    /**
     * Languages whose comic extensions and sources show (Mihon's extension languages); "all" is
     * the multi-language ones. By default the phone's language and "all".
     */
    val comicLanguages: StateFlow<Set<String>> = _comicLanguages.asStateFlow()

    fun setComicLanguage(language: String, shown: Boolean) {
        _comicLanguages.update { if (shown) it + language else it - language }
        prefs.edit().putStringSet(KEY_COMIC_LANGUAGES, _comicLanguages.value).apply()
    }

    private val _lastUsed = MutableStateFlow(prefs.getString(KEY_LAST_USED, null))
    val lastUsed: StateFlow<String?> = _lastUsed.asStateFlow()

    private val _searchPinnedOnly = MutableStateFlow(prefs.getBoolean(KEY_SEARCH_PINNED, false))

    /** Global search asks the pinned sources only. */
    val searchPinnedOnly: StateFlow<Boolean> = _searchPinnedOnly.asStateFlow()

    private val _migrateByCount = MutableStateFlow(prefs.getBoolean(KEY_MIGRATE_BY_COUNT, false))

    /** The Migrate tab lists sources by how many books are from them (else by name). */
    val migrateByCount: StateFlow<Boolean> = _migrateByCount.asStateFlow()

    private val _feed = MutableStateFlow(readFeed())

    /** The Feed tab's rows, in order: comic sources and whether each shows its latest series. */
    val feed: StateFlow<List<FeedEntry>> = _feed.asStateFlow()

    fun addFeed(entry: FeedEntry) {
        if (entry in _feed.value) return
        _feed.update { it + entry }
        saveFeed()
    }

    fun removeFeed(entry: FeedEntry) {
        _feed.update { it - entry }
        saveFeed()
    }

    private fun readFeed(): List<FeedEntry> = prefs.getString(KEY_FEED, null).orEmpty().split(',').mapNotNull { item ->
        val id = item.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
        FeedEntry(id, latest = item.substringAfter(':', "latest") == "latest")
    }

    private fun saveFeed() {
        prefs.edit().putString(KEY_FEED, _feed.value.joinToString(",") { "${it.sourceId}:${if (it.latest) "latest" else "popular"}" }).apply()
    }

    fun isPinned(id: String) = id in _pinned.value

    fun togglePin(id: String) {
        _pinned.update { if (id in it) it - id else it + id }
        prefs.edit().putStringSet(KEY_PINNED, _pinned.value).apply()
    }

    /** Remembers [id] as the source used last (shown at the top of the list). */
    fun used(id: String) {
        if (_lastUsed.value == id) return
        _lastUsed.value = id
        prefs.edit().putString(KEY_LAST_USED, id).apply()
    }

    fun setSearchPinnedOnly(on: Boolean) {
        _searchPinnedOnly.value = on
        prefs.edit().putBoolean(KEY_SEARCH_PINNED, on).apply()
    }

    fun setMigrateByCount(on: Boolean) {
        _migrateByCount.value = on
        prefs.edit().putBoolean(KEY_MIGRATE_BY_COUNT, on).apply()
    }

    companion object {
        private const val KEY_PINNED = "pinnedSources"
        private const val KEY_LAST_USED = "lastUsedSource"
        private const val KEY_SEARCH_PINNED = "searchPinnedOnly"
        private const val KEY_MIGRATE_BY_COUNT = "migrateSortByCount"
        private const val KEY_FEED = "comicFeed"
        private const val KEY_COMIC_LANGUAGES = "comicLanguages"

        /** Multi-language extensions and sources. */
        const val ALL_LANGUAGES = "all"

        /** One code per language: "mul" (Mihon's multi-language) and "" count as "all". */
        fun languageKey(code: String): String = when (code) {
            "", "mul", "all", "und", "other" -> ALL_LANGUAGES
            else -> code
        }

        /** The name of a web novel source among pins. */
        fun web(sourceId: String) = "web:$sourceId"

        /** The name of an OPDS catalogue among pins. */
        fun catalogue(catalogueId: String) = "opds:$catalogueId"
    }
}

/** A row of the Feed tab: a comic source's latest series, or its popular ones. */
data class FeedEntry(val sourceId: Long, val latest: Boolean = true)
