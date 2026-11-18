package com.msy.sylph.core.model

/**
 * The payload of an [Installment]. Each [MediaKind] has its own shape; readers and
 * players only depend on the variant they render.
 */
sealed interface InstallmentContent {

    /** Novel chapter, normalised into addressable blocks (used for TTS sync + highlighting). */
    data class Text(
        val title: String?,
        val blocks: List<TextBlock>,
    ) : InstallmentContent

    /** Manga / comic chapter. */
    data class Pages(
        val pages: List<Page>,
    ) : InstallmentContent

    /** Anime / video episode. */
    data class Streams(
        val streams: List<Stream>,
        val subtitles: List<SubtitleTrack> = emptyList(),
    ) : InstallmentContent
}

/**
 * A paragraph-level unit of text. [index] is stable for a given chapter revision and is
 * what reading progress, bookmarks and TTS playback position refer to.
 */
data class TextBlock(
    val index: Int,
    val kind: Kind,
    val text: String,
) {
    enum class Kind { HEADING, PARAGRAPH, QUOTE, SEPARATOR, IMAGE_CAPTION }
}

data class Page(
    val index: Int,
    val imageUrl: String,
    val headers: Map<String, String> = emptyMap(),
)

data class Stream(
    val url: String,
    val label: String,
    val quality: Int? = null,
    val mimeType: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

data class SubtitleTrack(
    val url: String,
    val language: String,
    val label: String = language,
)
