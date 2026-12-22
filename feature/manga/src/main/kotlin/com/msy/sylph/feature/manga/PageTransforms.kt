package com.msy.sylph.feature.manga

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import kotlin.math.abs

/** What the reader does to a page's picture before showing it. */
internal object PageTransforms {
    /**
     * Cuts plain white or black margins off [bitmap] (TachiyomiSY's "Crop borders"). Margins
     * are rows and columns whose pixels all stay close to the corner's color.
     */
    fun cropBorders(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 32 || h < 32) return bitmap
        val corner = bitmap.getPixel(0, 0)
        if (!isPlain(corner)) return bitmap
        val row = IntArray(w)
        val column = IntArray(h)
        fun rowPlain(y: Int): Boolean {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            return sampledPlain(row, corner)
        }
        fun columnPlain(x: Int): Boolean {
            bitmap.getPixels(column, 0, 1, x, 0, 1, h)
            return sampledPlain(column, corner)
        }
        var top = 0
        while (top < h / 3 && rowPlain(top)) top++
        var bottom = h - 1
        while (bottom > h * 2 / 3 && rowPlain(bottom)) bottom--
        var left = 0
        while (left < w / 3 && columnPlain(left)) left++
        var right = w - 1
        while (right > w * 2 / 3 && columnPlain(right)) right--
        // Keep a little air, and leave pages alone when there is nothing worth cutting.
        top = (top - MARGIN).coerceAtLeast(0)
        left = (left - MARGIN).coerceAtLeast(0)
        bottom = (bottom + MARGIN).coerceAtMost(h - 1)
        right = (right + MARGIN).coerceAtMost(w - 1)
        val cw = right - left + 1
        val ch = bottom - top + 1
        if (cw >= w * 0.98f && ch >= h * 0.98f) return bitmap
        return Bitmap.createBitmap(bitmap, left, top, cw, ch)
    }

    /** A wide page turned a quarter so it fills a tall screen ("Rotate wide pages to fit"). */
    fun rotate(bitmap: Bitmap): Bitmap =
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(90f) }, true)

    /** One half of a wide page ("Split wide pages"): [first] is the half read first. */
    fun half(bitmap: Bitmap, first: Boolean, rightToLeft: Boolean): Bitmap {
        val mid = bitmap.width / 2
        val leftHalf = first != rightToLeft
        return if (leftHalf) Bitmap.createBitmap(bitmap, 0, 0, mid, bitmap.height) else Bitmap.createBitmap(bitmap, mid, 0, bitmap.width - mid, bitmap.height)
    }

    fun isWide(bitmap: Bitmap) = bitmap.width > bitmap.height * 1.05f

    /** The background a page asks for ("Auto"): white for light pages, black for dark ones. */
    fun isLight(bitmap: Bitmap): Boolean {
        val points = listOf(0 to 0, bitmap.width - 1 to 0, 0 to bitmap.height - 1, bitmap.width - 1 to bitmap.height - 1, bitmap.width / 2 to 0, bitmap.width / 2 to bitmap.height - 1)
        val light = points.count { (x, y) -> luminance(bitmap.getPixel(x, y)) > 0.6f }
        return light * 2 > points.size
    }

    private fun luminance(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    private fun isPlain(c: Int): Boolean {
        val l = luminance(c)
        return l > 0.85f || l < 0.15f
    }

    private fun sampledPlain(pixels: IntArray, corner: Int): Boolean {
        val step = (pixels.size / 64).coerceAtLeast(1)
        var i = 0
        while (i < pixels.size) {
            val p = pixels[i]
            if (abs(Color.red(p) - Color.red(corner)) > TOLERANCE ||
                abs(Color.green(p) - Color.green(corner)) > TOLERANCE ||
                abs(Color.blue(p) - Color.blue(corner)) > TOLERANCE
            ) {
                return false
            }
            i += step
        }
        return true
    }

    private const val TOLERANCE = 24
    private const val MARGIN = 4
}
