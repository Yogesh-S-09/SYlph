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
            // An audiobook plays its recording; a book is read aloud.
            .putExtra(ListenShortcutActivity.EXTRA_AUDIOBOOK, book.kind == com.msy.sylph.core.model.MediaKind.AUDIOBOOK)
        val icon = book.coverPath?.let { coverIcon(it) } ?: IconCompat.createWithResource(context, R.drawable.ic_shortcut_listen)
        val info = ShortcutInfoCompat.Builder(context, "listen:" + book.key.hashCode())
            .setShortLabel(book.title.take(24))
            .setLongLabel("Listen: ${book.title}".take(48))
            .setIcon(icon)
            .setIntent(intent)
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, info, null)
    }

    /**
     * The whole cover, as large as the visible part of an adaptive icon allows, on a
     * dimmed, enlarged copy of itself (no plain background around it).
     */
    private fun coverIcon(path: String): IconCompat? {
        val cover = BitmapFactory.decodeFile(path) ?: return null
        val size = 432 // 108dp at 4x
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        // The visible part of an adaptive icon is the middle 72 of 108 dp.
        val h = size * 72f / 108f
        val w = (h * cover.width / cover.height).coerceAtMost(size * 72f / 108f)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        Canvas(bitmap).apply {
            // Behind it, the middle of the cover over the whole icon, dimmed.
            val square = minOf(cover.width, cover.height)
            val src = Rect((cover.width - square) / 2, (cover.height - square) / 2, (cover.width + square) / 2, (cover.height + square) / 2)
            drawBitmap(cover, src, RectF(0f, 0f, size.toFloat(), size.toFloat()), paint)
            drawColor(Color.argb(90, 0, 0, 0))
            drawBitmap(cover, Rect(0, 0, cover.width, cover.height), RectF((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2), paint)
        }
        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }
}
