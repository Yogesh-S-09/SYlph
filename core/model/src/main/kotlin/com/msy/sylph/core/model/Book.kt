package com.msy.sylph.core.model

import java.io.Closeable

/**
 * A book the reader and listening open: an EPUB file, or a novel from an online source whose
 * chapters are fetched as they are needed. Close it when done. Comics, PDFs, audiobooks and
 * videos are books too: [PageBook] and [StreamBook] add their content; [content] (text) then
 * fails.
 */
interface Book : Closeable {
    val entry: Entry
    val installments: List<Installment>

    suspend fun content(installment: Installment): Result<InstallmentContent.Text>

    /**
     * The installment's content if it can be had without the network, for going through the
     * whole book (search); null otherwise.
     */
    suspend fun contentOffline(installment: Installment): InstallmentContent.Text? = content(installment).getOrNull()
}

/** A book of pictures: comics (CBZ, CBR, sources) and PDFs, read in the page reader. */
interface PageBook : Book {
    suspend fun pages(installment: Installment): Result<InstallmentContent.Pages>

    override suspend fun content(installment: Installment): Result<InstallmentContent.Text> =
        Result.failure(UnsupportedOperationException("${entry.title} has pages, not text"))
}

/** A book that is played: audiobooks and videos (files or sources' episodes). */
interface StreamBook : Book {
    suspend fun streams(installment: Installment): Result<InstallmentContent.Streams>

    override suspend fun content(installment: Installment): Result<InstallmentContent.Text> =
        Result.failure(UnsupportedOperationException("${entry.title} is played, not read"))
}

/** The library a [MediaKind] is shown in. */
enum class Shelf(val label: String) {
    NOVELS("Novels"),
    COMICS("Comics"),
    ANIME("Anime"),
    ;

    companion object {
        fun of(kind: MediaKind): Shelf = when (kind) {
            MediaKind.NOVEL, MediaKind.AUDIOBOOK -> NOVELS
            MediaKind.MANGA -> COMICS
            MediaKind.ANIME, MediaKind.VIDEO -> ANIME
        }
    }
}
