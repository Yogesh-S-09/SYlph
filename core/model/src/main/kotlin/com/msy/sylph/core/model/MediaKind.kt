package com.msy.sylph.core.model

/**
 * What kind of media an [Entry] is. Every layer (library, sources, downloads, history)
 * is keyed on this so manga / anime / video support can be added as new readers and
 * players without changing the library or source framework.
 */
enum class MediaKind {
    /** Prose: web novels, EPUB, TXT. Read on screen or listened to via TTS. */
    NOVEL,

    /** Image pages: manga, manhwa, comics. */
    MANGA,

    /** Episodic video: anime series. */
    ANIME,

    /** Movies, shows and other video streams. */
    VIDEO,

    /** Pre-recorded audio books. */
    AUDIOBOOK,
}
