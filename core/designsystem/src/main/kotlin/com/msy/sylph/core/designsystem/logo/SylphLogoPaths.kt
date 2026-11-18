package com.msy.sylph.core.designsystem.logo

import androidx.compose.ui.geometry.Offset

/**
 * Hand-authored parts of the Sylph mark in a 512×512 viewport: the Y and the wind curl.
 * The serpent lives in the generated [SylphSerpentGeometry].
 *
 * docs/brand/generate_logo.py reads the constants below, so after editing them rerun
 *   python docs/brand/generate_logo.py
 * to refresh the SVGs, drawables and launcher icon.
 */
internal object SylphLogoPaths {
    const val VIEWPORT = 512f
    val Center = Offset(256f, 256f)
    const val BADGE_RADIUS = 248f

    // Y
    const val Y_BODY = "M116,112 L192,112 L261,237 L330,112 L396,112 L282,318 L282,420 L230,404 L230,318 Z"
    const val Y_SHADE = "M154,112 L192,112 L261,237 L256,246 L256,412 L230,404 L230,318 Z"
    val YGradientStart = Offset(116f, 112f)
    val YGradientEnd = Offset(282f, 420f)

    // Serpent colour runs head → tail along this line.
    val SerpentGradientStart = Offset(432f, 190f)
    val SerpentGradientEnd = Offset(120f, 440f)

    // Wind curl beside the head.
    const val CURL = "M404,282 C436,270 466,286 458,308 C452,322 432,318 436,302"
    const val CURL_WIDTH = 6f
}
