package com.msy.sylph.feature.manga

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.msy.sylph.core.model.Page

/** Loads a page's picture; the app knows local files, web addresses and sources' pages. */
fun interface PageImages {
    /** The picture of [page], at most about [maxWidth] pixels wide; null if it can't be had. */
    suspend fun bitmap(page: Page, maxWidth: Int): Bitmap?
}

/** Recently shown pages, so turning back doesn't load them again. */
internal class PageCache(maxBytes: Int) {
    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    operator fun get(key: String): Bitmap? = cache.get(key)

    operator fun set(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

/**
 * Decodes [bytes] no wider than [maxWidth] and (for very long webtoon strips) no larger than
 * about 32 MB, which Android can still draw.
 */
fun decodePage(bytes: ByteArray, maxWidth: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxWidth ||
        (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) * 4 > MAX_BITMAP_BYTES
    ) {
        sample *= 2
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

private const val MAX_BITMAP_BYTES = 32L * 1024 * 1024
