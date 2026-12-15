package com.msy.sylph

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.msy.sylph.core.designsystem.theme.SylphTheme
import kotlinx.coroutines.launch

/** A book for [MainActivity] to show when it opens: the reader ([read]) or the book's page. */
data class OpenBook(val key: String, val read: Boolean)

/**
 * "Open with" and "Share" target for EPUB files (file managers, downloads, mail and chat
 * apps). Copies the book into the library, then opens Sylph on it: the reader for "Open
 * with", the book's page for "Share". Several shared books are all added and the library
 * opens. A small card shows while the file is copied; the app itself opens in its own task,
 * so Back there doesn't lead into the other app.
 */
class OpenBookActivity : ComponentActivity() {

    private val adding = mutableStateOf<String?>(null)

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
                adding.value?.let { AddingCard(it) }
            }
        }

        val uris = incomingBooks(intent)
        if (uris.isEmpty()) {
            finishWith("There was no book to open")
            return
        }
        val read = intent.action == Intent.ACTION_VIEW
        lifecycleScope.launch {
            adding.value = if (uris.size == 1) displayName(uris[0]) ?: "Book" else "${uris.size} books"
            val keys = mutableListOf<String>()
            var failure: String? = null
            for (uri in uris) {
                app.library.importOne(uri)
                    .onSuccess { keys += it }
                    .onFailure { failure = (displayName(uri) ?: "A file") + ": " + (it.message ?: "not a file Sylph can open") }
            }
            if (keys.isEmpty()) {
                finishWith("Couldn't open ${failure ?: "the book"}")
                return@launch
            }
            when {
                failure != null -> Toast.makeText(this@OpenBookActivity, "Added ${keys.size}, but couldn't add $failure", Toast.LENGTH_LONG).show()
                keys.size > 1 -> Toast.makeText(this@OpenBookActivity, "Added ${keys.size} books", Toast.LENGTH_SHORT).show()
            }
            startActivity(
                Intent(this@OpenBookActivity, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    if (keys.size == 1) {
                        putExtra(EXTRA_BOOK_KEY, keys[0])
                        putExtra(EXTRA_READ, read)
                    }
                },
            )
            finish()
        }
    }

    /** The files of a "view" or "share" intent; a share may only carry them in its clip data. */
    private fun incomingBooks(intent: Intent): List<Uri> {
        val uris = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        val clip = intent.clipData
        val fromClip = if (uris.isEmpty() && clip != null) (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } else emptyList()
        return (uris + fromClip).distinct()
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun finishWith(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    @Composable
    private fun AddingCard(name: String) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
        ) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Adding to your library…", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
    }

    companion object {
        /** For [MainActivity]: the library key of the book to open. */
        const val EXTRA_BOOK_KEY = "com.msy.sylph.extra.OPEN_BOOK"

        /** For [MainActivity]: open the reader (true) or the book's page (false). */
        const val EXTRA_READ = "com.msy.sylph.extra.OPEN_READ"

        /** The book [intent] asks [MainActivity] to open, if any. */
        fun requested(intent: Intent?): OpenBook? {
            val key = intent?.getStringExtra(EXTRA_BOOK_KEY) ?: return null
            return OpenBook(key, intent.getBooleanExtra(EXTRA_READ, true))
        }
    }
}
