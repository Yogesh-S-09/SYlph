package com.msy.sylph.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

internal fun Color.mix(other: Color, fraction: Float): Color = lerp(this, other, fraction)

/** WCAG contrast ratio between two opaque colours. */
internal fun contrast(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

/** Whichever of white or a deep shade of [color] reads better on top of [color]. */
private fun onColorFor(color: Color): Color {
    val dark = color.mix(Color.Black, 0.85f)
    return if (contrast(Color.White, color) >= contrast(dark, color)) Color.White else dark
}

/**
 * Expands a 4-colour [ThemePalette] into a full Material 3 [ColorScheme] (containers,
 * surface tiers, outlines). Kept deliberately simple and deterministic so every theme
 * gets consistent tonal structure; `ColorSchemeContrastTest` guards legibility.
 */
internal fun deriveColorScheme(palette: ThemePalette, dark: Boolean): ColorScheme =
    if (dark) deriveDark(palette) else deriveLight(palette)

private fun deriveDark(p: ThemePalette): ColorScheme {
    val bg = p.background
    val fg = Color.White.mix(p.primary, 0.04f).mix(bg, 0.08f)
    return darkColorScheme(
        primary = p.primary,
        onPrimary = onColorFor(p.primary),
        primaryContainer = p.primary.mix(bg, 0.70f),
        onPrimaryContainer = p.primary.mix(Color.White, 0.65f),
        inversePrimary = p.primary.mix(Color.Black, 0.40f),
        secondary = p.secondary,
        onSecondary = onColorFor(p.secondary),
        secondaryContainer = p.secondary.mix(bg, 0.72f),
        onSecondaryContainer = p.secondary.mix(Color.White, 0.65f),
        tertiary = p.tertiary,
        onTertiary = onColorFor(p.tertiary),
        tertiaryContainer = p.tertiary.mix(bg, 0.72f),
        onTertiaryContainer = p.tertiary.mix(Color.White, 0.65f),
        background = bg,
        onBackground = fg,
        surface = bg,
        onSurface = fg,
        surfaceVariant = bg.mix(p.primary, 0.06f).mix(Color.White, 0.10f),
        onSurfaceVariant = fg.mix(bg, 0.18f),
        surfaceTint = p.primary,
        inverseSurface = fg,
        inverseOnSurface = bg,
        outline = bg.mix(fg, 0.45f),
        outlineVariant = bg.mix(fg, 0.20f),
        scrim = Color.Black,
        surfaceDim = bg,
        surfaceBright = bg.mix(Color.White, 0.18f),
        surfaceContainerLowest = bg.mix(Color.Black, 0.25f),
        surfaceContainerLow = bg.mix(Color.White, 0.03f),
        surfaceContainer = bg.mix(Color.White, 0.06f).mix(p.primary, 0.02f),
        surfaceContainerHigh = bg.mix(Color.White, 0.10f).mix(p.primary, 0.03f),
        surfaceContainerHighest = bg.mix(Color.White, 0.14f).mix(p.primary, 0.04f),
    )
}

private fun deriveLight(p: ThemePalette): ColorScheme {
    val bg = p.background
    val fg = Color(0xFF1B1B1F).mix(p.primary, 0.06f)
    return lightColorScheme(
        primary = p.primary,
        onPrimary = onColorFor(p.primary),
        primaryContainer = p.primary.mix(Color.White, 0.80f),
        onPrimaryContainer = p.primary.mix(Color.Black, 0.55f),
        inversePrimary = p.primary.mix(Color.White, 0.45f),
        secondary = p.secondary,
        onSecondary = onColorFor(p.secondary),
        secondaryContainer = p.secondary.mix(Color.White, 0.80f),
        onSecondaryContainer = p.secondary.mix(Color.Black, 0.55f),
        tertiary = p.tertiary,
        onTertiary = onColorFor(p.tertiary),
        tertiaryContainer = p.tertiary.mix(Color.White, 0.80f),
        onTertiaryContainer = p.tertiary.mix(Color.Black, 0.55f),
        background = bg,
        onBackground = fg,
        surface = bg,
        onSurface = fg,
        surfaceVariant = bg.mix(p.primary, 0.08f).mix(Color.Black, 0.03f),
        onSurfaceVariant = fg.mix(bg, 0.25f),
        surfaceTint = p.primary,
        inverseSurface = fg,
        inverseOnSurface = bg,
        outline = bg.mix(fg, 0.50f),
        outlineVariant = bg.mix(fg, 0.22f),
        scrim = Color.Black,
        surfaceDim = bg.mix(Color.Black, 0.10f),
        surfaceBright = bg,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = bg.mix(Color.Black, 0.02f),
        surfaceContainer = bg.mix(Color.Black, 0.04f).mix(p.primary, 0.03f),
        surfaceContainerHigh = bg.mix(Color.Black, 0.06f).mix(p.primary, 0.04f),
        surfaceContainerHighest = bg.mix(Color.Black, 0.09f).mix(p.primary, 0.05f),
    )
}

/** Pure-black variant for OLED screens (dark mode only). */
internal fun ColorScheme.toAmoled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color(0xFF101010),
    surfaceContainerHigh = Color(0xFF181818),
    surfaceContainerHighest = Color(0xFF202020),
    inverseOnSurface = Color.Black,
)
