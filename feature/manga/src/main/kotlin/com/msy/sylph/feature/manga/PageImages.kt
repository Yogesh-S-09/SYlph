package com.msy.sylph.feature.manga

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.msy.sylph.core.model.Page

/** Loads a page's picture; the app knows local files, web addresses and sources' pages. */
fun interface PageImages {
    /** The picture of [page], at most about [maxWidth] pixels wide; null if it can't be had. */
    suspend fun bitmap(page: Page, maxWidth: Int): Bitmap?

    /**
     * The picture in full-resolution slices, top to bottom, for the long strip: a webtoon's very
     * tall page would otherwise have to be shrunk to fit in one bitmap (see [decodePageParts]).
     */
    suspend fun parts(page: Page, maxWidth: Int): List<Bitmap>? = bitmap(page, maxWidth)?.let(::listOf)
}

/** Recently shown pages (each one or more slices), so turning back doesn't load them again. */
internal class PageCache(maxBytes: Int) {
    private val cache = object : LruCache<String, List<Bitmap>>(maxBytes) {
        override fun sizeOf(key: String, value: List<Bitmap>) = value.sumOf { it.allocationByteCount }.coerceAtLeast(1)
    }

    operator fun get(key: String): List<Bitmap>? = cache.get(key)

    operator fun set(key: String, parts: List<Bitmap>) {
        cache.put(key, parts)
    }

    companion object {
        /** A quarter of what the app may use, between 48 and 256 MB. */
        fun sized(): PageCache =
            PageCache((Runtime.getRuntime().maxMemory() / 4).coerceIn(48L * 1024 * 1024, 256L * 1024 * 1024).toInt())
    }
}

/**
 * Decodes [bytes] for the long strip: in one piece when it fits, else (a webtoon's very tall
 * page) in full-resolution slices of a few MB each, as TachiyomiSY's tiled view shows them,
 * instead of shrinking the whole page. Only as wide as [maxWidth] needs (halving).
 */
fun decodePageParts(bytes: ByteArray, maxWidth: Int): List<Bitmap>? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val w = bounds.outWidth
    val h = bounds.outHeight
    if (w <= 0 || h <= 0) return null
    var sample = 1
    while (w / (sample * 2) >= maxWidth) sample *= 2
    if ((w.toLong() / sample) * (h.toLong() / sample) * 4 <= MAX_BITMAP_BYTES) {
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.let(::listOf)
    }
    val decoder = runCatching {
        @Suppress("DEPRECATION")
        android.graphics.BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
    }.getOrNull() ?: return decodePage(bytes, maxWidth)?.let(::listOf)
    return try {
        // Slices of about SLICE_BYTES each, in the source's pixels (a multiple of the sample).
        val rowBytes = (w / sample).coerceAtLeast(1).toLong() * 4
        val sliceRows = ((SLICE_BYTES / rowBytes) * sample).toInt().coerceAtLeast(sample * 64)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        (0 until h step sliceRows).mapNotNull { top ->
            decoder.decodeRegion(android.graphics.Rect(0, top, w, minOf(top + sliceRows, h)), options)
        }.ifEmpty { null }
    } catch (e: Exception) {
        decodePage(bytes, maxWidth)?.let(::listOf)
    } finally {
        decoder.recycle()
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
private const val SLICE_BYTES = 8L * 1024 * 1024

/**
 * Pages load two at a time (the one shown and the next ones ahead), as Mihon's page loader
 * does; a boosted page skips the line.
 */
internal class PageLoader(private val images: PageImages) {
    private val slots = kotlinx.coroutines.sync.Semaphore(SLOTS)

    suspend fun bitmap(page: Page, maxWidth: Int, boost: Boolean = false): Bitmap? = slot(boost) { images.bitmap(page, maxWidth) }

    /** The page in full-resolution slices, for the long strip. */
    suspend fun parts(page: Page, maxWidth: Int, boost: Boolean = false): List<Bitmap>? = slot(boost) { images.parts(page, maxWidth) }

    private suspend fun <T> slot(boost: Boolean, load: suspend () -> T): T =
        if (boost) load() else slots.acquire().let {
            try {
                load()
            } finally {
                slots.release()
            }
        }

    private companion object {
        const val SLOTS = 2
    }
}
