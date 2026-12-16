package com.msy.sylph.core.data

import com.msy.sylph.core.database.SylphDatabase
import com.msy.sylph.core.model.Shelf

/**
 * One database per library, as Aniyomi keeps manga and anime apart: novels (`sylph.db`, the
 * original file), comics (`sylph-comics.db`) and anime (`sylph-anime.db`). Each has its own
 * books, progress, history, categories and updates.
 */
class LibraryDatabases(
    private val novels: SylphDatabase,
    private val comics: SylphDatabase,
    private val anime: SylphDatabase,
) {
    fun of(shelf: Shelf): SylphDatabase = when (shelf) {
        Shelf.NOVELS -> novels
        Shelf.COMICS -> comics
        Shelf.ANIME -> anime
    }

    val all: List<Pair<Shelf, SylphDatabase>> get() = Shelf.entries.map { it to of(it) }

    companion object {
        fun fileName(shelf: Shelf) = when (shelf) {
            Shelf.NOVELS -> "sylph.db"
            Shelf.COMICS -> "sylph-comics.db"
            Shelf.ANIME -> "sylph-anime.db"
        }
    }
}
