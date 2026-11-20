package com.msy.sylph.shortcut

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.msy.sylph.R
import com.msy.sylph.core.data.LibraryBook

/** Home-screen shortcuts that start listening to a book in the background. */
object ListenShortcuts {

    fun isSupported(context: Context): Boolean = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** Asks the launcher to pin a "listen to [book]" icon. Returns false if unsupported. */
    fun pin(context: Context, book: LibraryBook): Boolean {
        if (!isSupported(context)) return false
        val intent = Intent(context, ListenShortcutActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(ListenShortcutActivity.EXTRA_BOOK_KEY, book.key)
        val icon = book.coverPath?.let { coverIcon(it) } ?: IconCompat.createWithResource(context, R.drawable.ic_shortcut_listen)
        val info = ShortcutInfoCompat.Builder(context, "listen:" + book.key.hashCode())
            .setShortLabel(book.title.take(24))
            .setLongLabel("Listen: ${book.title}".take(48))
            .setIcon(icon)
            .setIntent(intent)
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, info, null)
    }

    /** The cover centred on the brand navy, in the safe zone of an adaptive icon. */
    private fun coverIcon(path: String): IconCompat? {
        val cover = BitmapFactory.decodeFile(path) ?: return null
        val size = 216 // 108dp at 2x
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(0x1B, 0x22, 0x33))
            val h = 132f
            val w = h * cover.width / cover.height
            drawBitmap(cover, Rect(0, 0, cover.width, cover.height), RectF((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2), null)
        }
        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }
}
