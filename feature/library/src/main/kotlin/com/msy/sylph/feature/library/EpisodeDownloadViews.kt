package com.msy.sylph.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.data.EpisodeDownload
import com.msy.sylph.core.data.StreamTracks
import com.msy.sylph.core.data.TrackPick
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.InstallmentContent
import com.msy.sylph.core.model.Stream
import com.msy.sylph.core.model.SubtitleTrack

/**
 * An episode's download button: tap to download (the source's preferred video), pause or
 * resume; long-press to choose the video, its quality, audio and subtitles first.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EpisodeDownloadButton(download: EpisodeDownload?, title: String, onTap: () -> Unit, onLongPress: () -> Unit) {
    val (description, tint) = when (download?.state) {
        null -> "Download $title" to MaterialTheme.colorScheme.onSurfaceVariant
        EpisodeDownload.State.QUEUED -> "Waiting to download; tap to pause" to MaterialTheme.colorScheme.primary
        EpisodeDownload.State.DOWNLOADING -> "Downloading; tap to pause" to MaterialTheme.colorScheme.primary
        EpisodeDownload.State.PAUSED -> "Download paused; tap to resume" to MaterialTheme.colorScheme.onSurfaceVariant
        EpisodeDownload.State.FAILED -> "Download failed${download.error?.let { ": $it" }.orEmpty()}; tap to try again" to MaterialTheme.colorScheme.error
        EpisodeDownload.State.DONE -> "Downloaded; tap to delete" to MaterialTheme.colorScheme.primary
    }
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress, onClickLabel = description, onLongClickLabel = "Choose quality, audio and subtitles"),
        contentAlignment = Alignment.Center,
    ) {
        when (download?.state) {
            null -> Icon(SylphIcons.Download, contentDescription = description, tint = tint)
            EpisodeDownload.State.QUEUED -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            EpisodeDownload.State.DOWNLOADING -> {
                if (download.progress >= 0f) {
                    CircularProgressIndicator(progress = { download.progress }, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                } else {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                }
                Icon(SylphIcons.Pause, contentDescription = description, tint = tint, modifier = Modifier.size(14.dp))
            }
            EpisodeDownload.State.PAUSED -> Icon(SylphIcons.Play, contentDescription = description, tint = tint)
            EpisodeDownload.State.FAILED -> Icon(SylphIcons.Refresh, contentDescription = description, tint = tint)
            EpisodeDownload.State.DONE -> Icon(SylphIcons.DownloadDone, contentDescription = description, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * What to download of an episode: every video the source has for it (hosters, qualities), then
 * the chosen one's qualities, audio languages and subtitles, as its playlist lists them.
 */
@Composable
internal fun EpisodeDownloadDialog(
    title: String,
    load: suspend () -> Result<InstallmentContent.Streams>,
    tracksOf: suspend (Stream) -> Result<StreamTracks>,
    onDownload: (Stream, TrackPick?, List<SubtitleTrack>) -> Unit,
    onDismiss: () -> Unit,
) {
    var streams by remember { mutableStateOf<Result<InstallmentContent.Streams>?>(null) }
    var stream by remember { mutableStateOf<Stream?>(null) }
    var tracks by remember { mutableStateOf<Result<StreamTracks>?>(null) }
    var video by remember { mutableStateOf(setOf<String>()) }
    var audio by remember { mutableStateOf(setOf<String>()) }
    var text by remember { mutableStateOf(setOf<String>()) }
    var files by remember { mutableStateOf(setOf<String>()) }

    LaunchedEffect(Unit) {
        val result = load()
        streams = result
        result.getOrNull()?.streams?.singleOrNull()?.let { stream = it }
    }
    LaunchedEffect(stream) {
        val s = stream ?: return@LaunchedEffect
        tracks = null
        val result = tracksOf(s)
        result.getOrNull()?.let { t ->
            video = t.video.filter { it.selected }.map { it.id }.toSet()
            audio = t.audio.filter { it.selected }.map { it.id }.toSet()
            text = t.text.map { it.id }.toSet()
        }
        files = subtitlesOf(s, streams?.getOrNull()).map { it.url }.toSet()
        tracks = result
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download $title") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                val all = streams
                val chosen = stream
                when {
                    all == null -> Loading("Asking the source for the episode's videos…")
                    all.isFailure -> Text(all.exceptionOrNull()?.message ?: "The episode's videos couldn't be fetched", color = MaterialTheme.colorScheme.error)
                    chosen == null -> {
                        val list = all.getOrThrow().streams
                        if (list.isEmpty()) Text("No video was found for this episode")
                        Section("Video")
                        list.forEachIndexed { i, s ->
                            RadioRow(s.label + if (i == 0) " · preferred" else "", false) { stream = s }
                        }
                    }
                    else -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(chosen.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if ((all.getOrNull()?.streams?.size ?: 0) > 1) TextButton(onClick = { stream = null }) { Text("Change") }
                        }
                        val t = tracks
                        when {
                            t == null -> Loading("Reading the video's tracks…")
                            t.isFailure -> Text(t.exceptionOrNull()?.message ?: "The video's tracks couldn't be read", color = MaterialTheme.colorScheme.error)
                            else -> {
                                val info = t.getOrThrow()
                                if (info.video.size > 1) {
                                    Section("Quality")
                                    info.video.forEach { o -> RadioRow(o.label, o.id in video) { video = setOf(o.id) } }
                                }
                                if (info.audio.size > 1) {
                                    Section("Audio")
                                    info.audio.forEach { o -> CheckRow(o.label, o.id in audio) { on -> audio = if (on) audio + o.id else audio - o.id } }
                                }
                                val subs = subtitlesOf(chosen, all.getOrNull())
                                if (info.text.isNotEmpty() || subs.isNotEmpty()) {
                                    Section("Subtitles")
                                    info.text.forEach { o -> CheckRow(o.label, o.id in text) { on -> text = if (on) text + o.id else text - o.id } }
                                    subs.forEach { s -> CheckRow(s.label, s.url in files) { on -> files = if (on) files + s.url else files - s.url } }
                                }
                                if (info.video.size <= 1 && info.audio.size <= 1 && info.text.isEmpty() && subs.isEmpty()) {
                                    Text("One video, one audio track: it downloads as it is.", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val s = stream
            TextButton(
                enabled = s != null && tracks?.isSuccess == true,
                onClick = {
                    val chosen = s ?: return@TextButton
                    val info = tracks?.getOrNull()
                    val pick = info?.takeIf { it.video.isNotEmpty() || it.audio.isNotEmpty() || it.text.isNotEmpty() }?.let { TrackPick(video, audio, text) }
                    onDownload(chosen, pick, subtitlesOf(chosen, streams?.getOrNull()).filter { it.url in files })
                },
            ) { Text("Download") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun subtitlesOf(stream: Stream, content: InstallmentContent.Streams?): List<SubtitleTrack> =
    stream.subtitles.ifEmpty { content?.subtitles.orEmpty() }

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun Loading(message: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        Text(message, style = MaterialTheme.typography.bodyMedium)
    }
}
