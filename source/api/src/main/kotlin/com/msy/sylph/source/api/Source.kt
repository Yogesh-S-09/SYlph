package com.msy.sylph.source.api

import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.MediaKind
import com.msy.sylph.core.model.SourceId

/**
 * Version of this contract. Extensions declare the version they were built against;
 * the host refuses to load extensions with a different major version.
 */
const val SOURCE_API_VERSION: Int = 1

/** Anything that provides content. Capabilities are added by the sub-interfaces below. */
interface Source {
    val id: SourceId
    val name: String

    /** BCP-47 language tag, or "all" for multi-language sources. */
    val lang: String

    /** Media kinds this source can return. Drives which tabs/readers show it. */
    val kinds: Set<MediaKind>
}

/** A browsable catalogue: popular / latest / search, details and installment lists. */
interface CatalogueSource : Source {
    val supportsLatest: Boolean get() = false

    suspend fun popular(page: Int): EntriesPage

    suspend fun latest(page: Int): EntriesPage =
        throw UnsupportedOperationException("$name does not support latest updates")

    suspend fun search(query: String, page: Int, filters: FilterList = FilterList()): EntriesPage

    /** Filters the search UI should offer for this source. */
    fun filters(): FilterList = FilterList()

    /** Refreshes metadata (description, genres, status …) for [entry]. */
    suspend fun details(entry: Entry): Entry

    /** Chapters or episodes, in source order. */
    suspend fun installments(entry: Entry): List<Installment>
}

// --- Content capabilities: one per MediaKind family -------------------------------

/** Novels: returns chapter text normalised into blocks. */
interface TextContentSource : Source {
    suspend fun text(installment: Installment): InstallmentContent.Text
}

/** Manga / comics: returns page images. */
interface PageContentSource : Source {
    suspend fun pages(installment: Installment): InstallmentContent.Pages
}

/** Anime / video: returns playable streams + subtitles. */
interface StreamContentSource : Source {
    suspend fun streams(installment: Installment): InstallmentContent.Streams
}

// --- Convenience composites --------------------------------------------------------

interface NovelSource : CatalogueSource, TextContentSource {
    override val kinds: Set<MediaKind> get() = setOf(MediaKind.NOVEL)
}

interface MangaSource : CatalogueSource, PageContentSource {
    override val kinds: Set<MediaKind> get() = setOf(MediaKind.MANGA)
}

interface VideoSource : CatalogueSource, StreamContentSource {
    override val kinds: Set<MediaKind> get() = setOf(MediaKind.ANIME, MediaKind.VIDEO)
}

data class EntriesPage(
    val entries: List<Entry>,
    val hasNextPage: Boolean,
)
