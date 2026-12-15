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

/**
 * One picture of a [InstallmentContent.Pages]. [imageUrl] is a web address, or one of Sylph's
 * own: `archive:<file>!<entry>` (an image in a CBZ / CBR), `pdf:<file>#<page>` (a PDF page),
 * or `source:<id>#<page url>` (a page whose image a source's extension finds); [headers] go
 * with web requests.
 */
data class Page(
    val index: Int,
    val imageUrl: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Something to play: a file or web address. [startMs] / [endMs] clip it, for an
 * audiobook's chapter inside one file.
 */
data class Stream(
    val url: String,
    val label: String,
    val quality: Int? = null,
    val mimeType: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val startMs: Long? = null,
    val endMs: Long? = null,
)

data class SubtitleTrack(
    val url: String,
    val language: String,
    val label: String = language,
)
