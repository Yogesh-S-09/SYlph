package com.msy.sylph.core.model

/** Stable identifier of a content source (built-in, OPDS catalogue or extension). */
@JvmInline
value class SourceId(val value: String) {
    override fun toString(): String = value

    companion object {
        /** Files imported from the device (EPUB, TXT, CBZ, MP4 …). */
        val Local = SourceId("local")
    }
}

/**
 * A title in the library or a catalogue: a novel, a manga series, an anime, a movie.
 *
 * [key] is source-defined and opaque (URL path, OPDS id, file URI); the pair
 * ([sourceId], [key]) is globally unique.
 */
data class Entry(
    val sourceId: SourceId,
    val key: String,
    val kind: MediaKind,
    val title: String,
    val authors: List<String> = emptyList(),
    val coverUrl: String? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val status: EntryStatus = EntryStatus.UNKNOWN,
    val language: String? = null,
)

enum class EntryStatus { UNKNOWN, ONGOING, COMPLETED, HIATUS, CANCELLED }

/**
 * One consumable part of an [Entry]: a chapter (novel, manga) or an episode (anime, video).
 * Named generically so the library, downloader and history treat them identically.
 */
data class Installment(
    val sourceId: SourceId,
    val entryKey: String,
    val key: String,
    val title: String,
    /** Display order / chapter or episode number when the source provides one. */
    val number: Float? = null,
    val uploadedAtEpochMs: Long? = null,
    /** Translator, scanlator, fansub group … */
    val group: String? = null,
    /** The headings it sits under, outermost first (a season; a book's part and volume), for a grouped list. */
    val sections: List<String> = emptyList(),
    /** A picture of it (an episode's still) and what it is about, when the source gives them. */
    val thumbnailUrl: String? = null,
    val summary: String? = null,
)
