package com.msy.sylph.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every derived theme must stay legible (WCAG ratios) in both light and dark. */
class ColorSchemeContrastTest {

    private fun check(label: String, fg: Color, bg: Color, min: Float, failures: MutableList<String>) {
        val ratio = contrast(fg, bg)
        if (ratio < min) failures += "$label: %.2f < %.1f".format(ratio, min)
    }

    @Test
    fun allThemesMeetContrastMinimums() {
        val failures = mutableListOf<String>()
        for (theme in AppTheme.entries) {
            for (dark in listOf(false, true)) {
                val s = deriveColorScheme(if (dark) theme.dark else theme.light, dark)
                val tag = "${theme.name}/${if (dark) "dark" else "light"}"
                check("$tag onBackground", s.onBackground, s.background, 7f, failures)
                check("$tag onSurfaceVariant", s.onSurfaceVariant, s.surfaceVariant, 4.5f, failures)
                check("$tag onPrimary", s.onPrimary, s.primary, 3f, failures)
                check("$tag onSecondary", s.onSecondary, s.secondary, 3f, failures)
                check("$tag onTertiary", s.onTertiary, s.tertiary, 3f, failures)
                check("$tag onPrimaryContainer", s.onPrimaryContainer, s.primaryContainer, 4.5f, failures)
                check("$tag onSecondaryContainer", s.onSecondaryContainer, s.secondaryContainer, 4.5f, failures)
                check("$tag onTertiaryContainer", s.onTertiaryContainer, s.tertiaryContainer, 4.5f, failures)
                check("$tag primary on background", s.primary, s.background, 3f, failures)
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun amoledIsPureBlack() {
        val s = deriveColorScheme(AppTheme.SYLPH.dark, dark = true).toAmoled()
        assertTrue(s.background == Color.Black && s.surface == Color.Black)
    }
}
