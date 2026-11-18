package com.msy.sylph.ui.listen

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.msy.sylph.SylphApplication
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.playback.ListenState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ListenScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as SylphApplication
    val vm: ListenViewModel = viewModel { ListenViewModel(app) }
    val book by vm.bookUi.collectAsStateWithLifecycle()
    val listen by vm.listen.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::import)
    }
    val openBook = { picker.launch(arrayOf("application/epub+zip", "application/octet-stream")) }

    // The media notification needs this on Android 13+; playback works either way.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val entry = book.entry
    Column(Modifier.fillMaxSize()) {
        when {
            entry == null && book.loading -> Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                CircularProgressIndicator()
            }
            entry == null -> EmptyState(Modifier.weight(1f), onOpen = openBook)
            else -> {
                BookHeader(entry, loading = book.loading, onOpen = openBook)
                LazyColumn(Modifier.weight(1f)) {
                    items(book.installments, key = { it.key }) { installment ->
                        val playing = listen.installment?.key == installment.key &&
                            listen.entry?.key == entry.key
                        ListItem(
                            headlineContent = { Text(installment.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = installment.number?.let { n -> { Text("Section ${n.toInt()}") } },
                            trailingContent = if (playing) {
                                { Icon(SylphIcons.Listen, contentDescription = "Now listening", tint = MaterialTheme.colorScheme.primary) }
                            } else {
                                null
                            },
                            colors = if (playing) {
                                ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                            } else {
                                ListItemDefaults.colors()
                            },
                            modifier = Modifier.clickable {
                                ensureNotificationPermission()
                                vm.listen(installment)
                            },
                        )
                    }
                }
            }
        }

        book.error?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        if (listen.installment != null) {
            NowPlaying(
                listen,
                onTogglePause = vm::togglePause,
                onNext = vm::next,
                onPrevious = vm::previous,
                onStop = vm::stop,
            )
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier, onOpen: () -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SylphLogo(Modifier.size(112.dp), showBadge = true)
        Text("Listen to a book", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Open an EPUB and pick a chapter. Sylph reads it aloud with your device's " +
                "text-to-speech voice and keeps playing in the background.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onOpen) {
            Icon(SylphIcons.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Open EPUB")
        }
    }
}

@Composable
private fun BookHeader(entry: Entry, loading: Boolean, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(entry.coverUrl, Modifier.size(width = 64.dp, height = 96.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (entry.authors.isNotEmpty()) {
                Text(
                    entry.authors.joinToString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onOpen, enabled = !loading, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Text(if (loading) "Opening…" else "Open another EPUB")
            }
        }
    }
}

@Composable
private fun Cover(coverUrl: String?, modifier: Modifier) {
    val bitmap by produceState<Bitmap?>(null, coverUrl) {
        value = coverUrl?.let { url ->
            withContext(Dispatchers.IO) {
                Uri.parse(url).path?.let { path ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(path, bounds)
                    val sample = (bounds.outHeight / 384).coerceAtLeast(1)
                    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            }
        }
    }
    Surface(modifier, shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.clip(RoundedCornerShape(8.dp)))
        } ?: Box(contentAlignment = Alignment.Center) {
            SylphLogo(Modifier.size(40.dp))
        }
    }
}

@Composable
private fun NowPlaying(
    state: ListenState,
    onTogglePause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onStop: () -> Unit,
) {
    val status = state.position?.status
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                state.installment?.title.orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                statusLine(state),
                style = MaterialTheme.typography.labelMedium,
                color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            state.currentText?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPrevious) { Icon(SylphIcons.SkipPrevious, contentDescription = "Previous paragraph") }
                FilledIconButton(onClick = onTogglePause, modifier = Modifier.size(56.dp)) {
                    val playing = status == PlaybackStatus.PLAYING || status == PlaybackStatus.BUFFERING
                    Icon(
                        if (playing) SylphIcons.Pause else SylphIcons.Play,
                        contentDescription = if (playing) "Pause" else "Play",
                    )
                }
                IconButton(onClick = onNext) { Icon(SylphIcons.SkipNext, contentDescription = "Next paragraph") }
                IconButton(onClick = onStop) { Icon(SylphIcons.Stop, contentDescription = "Stop") }
            }
        }
    }
}

private fun statusLine(state: ListenState): String {
    state.error?.let { return it }
    val ready = "speech ${state.synthesized} of ${state.totalChunks} ready"
    return when (state.position?.status) {
        PlaybackStatus.PLAYING -> "Playing · $ready"
        PlaybackStatus.PAUSED -> "Paused · $ready"
        PlaybackStatus.BUFFERING -> if (state.synthesized == 0) "Preparing speech…" else "Generating speech · $ready"
        PlaybackStatus.COMPLETED -> "Finished chapter"
        PlaybackStatus.STOPPED, null -> "Stopped"
    }
}
