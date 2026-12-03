package com.msy.sylph.feature.library

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.msy.sylph.core.data.LibraryBook
import com.msy.sylph.core.designsystem.icon.SylphIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/** Full-screen cover, like Mihon's: share, save to the gallery, or change it. */
@Composable
internal fun CoverViewer(
    book: LibraryBook,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onEdit: () -> Unit,
    onReset: (() -> Unit)?,
) {
    val image by produceState<ImageBitmap?>(null, book.coverPath) {
        value = book.coverPath?.let { path ->
            withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path)?.asImageBitmap() }
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.88f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        ) {
            IconButton(onClick = onDismiss, modifier = Modifier.statusBarsPadding().padding(8.dp).align(Alignment.TopStart)) {
                Icon(SylphIcons.Close, contentDescription = "Close", tint = Color.White)
            }
            val bitmap = image
            if (bitmap != null) {
                Image(
                    bitmap,
                    contentDescription = "Cover of ${book.title}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 24.dp, vertical = 96.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            } else if (book.coverPath != null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else {
                Text("This book has no cover", color = Color.White, modifier = Modifier.align(Alignment.Center))
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(24.dp),
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (book.coverPath != null) {
                        BarAction(SylphIcons.Share, "Share", onShare)
                        BarAction(SylphIcons.Save, "Save", onSave)
                    }
                    BarAction(SylphIcons.Edit, "Edit", onEdit)
                    if (onReset != null) BarAction(SylphIcons.Refresh, "Reset", onReset)
                }
            }
        }
    }
}

/** Pick a new cover, share the cover, or save it to the device. */
internal class CoverActions(
    val pick: () -> Unit,
    val share: (LibraryBook) -> Unit,
    val save: (LibraryBook) -> Unit,
)

@Composable
internal fun rememberCoverActions(onPicked: (open: () -> InputStream?) -> Unit): CoverActions {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onPicked { context.contentResolver.openInputStream(uri) }
    }
    var pendingSave by remember { mutableStateOf<String?>(null) }
    // Android 8–9: no MediaStore relative paths without storage permission; let the user pick where.
    val creator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { uri ->
        val path = pendingSave ?: return@rememberLauncherForActivityResult
        pendingSave = null
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out -> File(path).inputStream().use { it.copyTo(out) } }
            }.isSuccess
            Toast.makeText(context, if (ok) "Cover saved" else "Couldn't save the cover", Toast.LENGTH_SHORT).show()
        }
    }
    return remember(context) {
        CoverActions(
            pick = { picker.launch("image/*") },
            share = { book -> shareCover(context, book) },
            save = { book ->
                val path = book.coverPath ?: return@CoverActions
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val ok = runCatching { saveToPictures(context, path, book.title) }.isSuccess
                    Toast.makeText(context, if (ok) "Cover saved to Pictures/Sylph" else "Couldn't save the cover", Toast.LENGTH_SHORT).show()
                } else {
                    pendingSave = path
                    creator.launch(fileName(book.title, path))
                }
            },
        )
    }
}

private fun fileName(title: String, path: String): String =
    title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(60).ifEmpty { "cover" } + "." + File(path).extension.ifEmpty { "jpg" }

private fun mimeOf(path: String) = if (path.endsWith(".png", ignoreCase = true)) "image/png" else "image/jpeg"

private fun shareCover(context: Context, book: LibraryBook) {
    val path = book.coverPath ?: return
    runCatching {
        val dir = File(context.cacheDir, "shared_covers").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val copy = File(dir, fileName(book.title, path))
        File(path).copyTo(copy, overwrite = true)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.covers", copy)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeOf(path)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share cover").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(context, "Couldn't share the cover", Toast.LENGTH_SHORT).show() }
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
private fun saveToPictures(context: Context, path: String, title: String) {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, fileName(title, path))
        put(MediaStore.Images.Media.MIME_TYPE, mimeOf(path))
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Sylph")
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("insert failed")
    resolver.openOutputStream(uri)?.use { out -> File(path).inputStream().use { it.copyTo(out) } } ?: error("no stream")
}
