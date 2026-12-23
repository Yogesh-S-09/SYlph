package com.msy.sylph.shortcut

import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.msy.sylph.SylphApplication
import com.msy.sylph.core.designsystem.component.BookCover
import com.msy.sylph.core.designsystem.theme.SylphTheme
import com.msy.sylph.core.model.playback.PlaybackStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Starts reading aloud in the background from a launcher / home-screen shortcut, without
 * opening the app (like an e-reader's "read aloud" button). With [EXTRA_BOOK_KEY] it plays
 * that book, otherwise the last one read; either way from its saved position. If that book
 * is already being spoken, the shortcut pauses / resumes instead.
 *
 * Shows a small "starting" card at the bottom of the screen until speech is actually
 * playing. That visible window is what lets the media service go into the foreground;
 * without it Android freezes the app before the first sentence is ready. Touches outside
 * the card still reach the home screen.
 */
class ListenShortcutActivity : ComponentActivity() {

    private data class Starting(val title: String, val cover: String?, val audiobook: Boolean = false)

    private val starting = mutableStateOf<Starting?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setGravity(Gravity.BOTTOM)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setFinishOnTouchOutside(false)

        val app = application as SylphApplication
        setContent {
            val appearance by app.appearanceStore.appearance.collectAsState()
            SylphTheme(appTheme = appearance.theme, themeMode = appearance.mode, amoled = appearance.amoled) {
                starting.value?.let { StartingCard(it, onCancel = ::cancel) }
            }
        }

        val requested = intent.getStringExtra(EXTRA_BOOK_KEY)
        lifecycleScope.launch {
            val key = requested ?: app.library.lastRead()?.first ?: run {
                finishWith("Open a book in Sylph first")
                return@launch
            }
            val title = app.library.title(key) ?: run {
                finishWith("That book is no longer in your library")
                return@launch
            }

            if (intent.getBooleanExtra(EXTRA_AUDIOBOOK, false)) {
                playAudiobook(app, key, title)
                return@launch
            }

            val now = app.listening.state.value
            if (now.entry?.key == key && now.isActive) {
                app.listening.togglePause()
                finish()
                return@launch
            }

            starting.value = Starting(title, app.library.coverPath(key))
            val progress = app.library.progress(key)
            app.listening.play(key, progress?.chapterIndex ?: 0, progress?.blockIndex ?: 0, progress?.charOffset ?: 0)
                .onFailure {
                    finishWith(it.message ?: "Could not start listening")
                    return@launch
                }
            val started = withTimeoutOrNull(START_TIMEOUT_MS) {
                app.listening.state.first { it.status == PlaybackStatus.PLAYING || it.error != null }
            }
            when {
                started?.error != null -> finishWith(started.error!!)
                started == null -> finishWith("The speech engine is taking too long. Try again from Sylph.")
                else -> finish()
            }
        }
    }

    /** An audiobook's own recording, in the background: pauses / resumes it if it's the one playing. */
    private suspend fun playAudiobook(app: SylphApplication, key: String, title: String) {
        val books = app.audiobooks
        val now = books.state.value
        if (now.key == key && !now.loading) {
            books.toggle()
            finish()
            return
        }
        starting.value = Starting(title, app.library.coverPath(key), audiobook = true)
        books.play(key)
        val started = withTimeoutOrNull(START_TIMEOUT_MS) {
            books.state.first { (it.key == key && it.playing) || it.error != null }
        }
        when {
            started?.error != null -> finishWith(started.error!!)
            started == null -> finishWith("The audiobook is taking too long to start. Try again from Sylph.")
            else -> finish()
        }
    }

    private fun cancel() {
        val app = application as SylphApplication
        if (starting.value?.audiobook == true) app.audiobooks.stop() else app.listening.stop()
        finish()
    }

    private fun finishWith(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    @androidx.compose.runtime.Composable
    private fun StartingCard(s: Starting, onCancel: () -> Unit) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
        ) {
            Row(
                Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookCover(s.cover, s.title, Modifier.width(40.dp).aspectRatio(2f / 3f), corner = 4.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (s.audiobook) "Starting the audiobook…" else "Starting to read aloud…", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(s.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }

    companion object {
        const val EXTRA_BOOK_KEY = "com.msy.sylph.extra.BOOK_KEY"
        const val EXTRA_AUDIOBOOK = "com.msy.sylph.extra.AUDIOBOOK"
        private const val START_TIMEOUT_MS = 60_000L
    }
}
