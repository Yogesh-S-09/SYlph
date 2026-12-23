package com.msy.sylph.core.data

import com.msy.sylph.core.model.Stream
import com.msy.sylph.core.model.SubtitleTrack
import kotlinx.coroutines.flow.Flow

/**
 * Anime episodes saved for watching offline: downloads that pause and resume, and that fetch
 * a fresh link from the source when the old one has expired. The app's video downloader
 * ([LibraryRepository.episodeDownloads]) does the work.
 */
interface EpisodeDownloads {
    /** The downloads of [bookKey]'s episodes, by episode path. */
    fun of(bookKey: String): Flow<Map<String, EpisodeDownload>>

    /** Downloads [episodes] (indices) in the source's preferred video, best quality. */
    fun download(bookKey: String, episodes: Collection<Int>)

    /** The tracks of [stream] (qualities, audio, subtitles in its playlist) to choose from. */
    suspend fun tracks(stream: Stream): Result<StreamTracks>

    /** Downloads [episode] from [stream], with the chosen tracks ([pick] null: the best) and [subtitles]. */
    fun download(bookKey: String, episode: Int, stream: Stream, pick: TrackPick?, subtitles: List<SubtitleTrack>)

    fun pause(bookKey: String, path: String)
    fun resume(bookKey: String, path: String)
    fun remove(bookKey: String, paths: Collection<String>)
    fun removeAll(bookKey: String)

    /** Episodes of [bookKey] whose address changed on a refresh (old → new): their downloads follow them. */
    fun moved(bookKey: String, paths: Map<String, String>) {}
}

data class EpisodeDownload(
    val bookKey: String,
    val path: String,
    val title: String,
    val state: State,
    /** 0..1; -1 when not known yet (a playlist before its segments are counted). */
    val progress: Float,
    val bytes: Long,
    /** What went wrong, when [state] is [State.FAILED]. */
    val error: String? = null,
) {
    enum class State { QUEUED, DOWNLOADING, PAUSED, DONE, FAILED }
}

/** A stream's tracks: its qualities, audio languages and subtitles (from its playlist). */
data class StreamTracks(
    val video: List<TrackOption>,
    val audio: List<TrackOption>,
    val text: List<TrackOption>,
)

data class TrackOption(val id: String, val label: String, val selected: Boolean)

/** The tracks to download, by [TrackOption.id]. */
data class TrackPick(val video: Set<String>, val audio: Set<String>, val text: Set<String>)
