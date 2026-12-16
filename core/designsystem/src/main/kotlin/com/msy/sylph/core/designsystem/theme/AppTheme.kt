package com.msy.sylph.core.designsystem.theme

import android.os.Build
import androidx.compose.ui.graphics.Color

/** Light / dark preference. */
enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark");

    fun isDark(systemIsDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemIsDark
        LIGHT -> false
        DARK -> true
    }
}

/**
 * Selectable app colour themes. Each has a hand-tuned light and dark palette; the full
 * Material 3 scheme is derived from those four colours in [deriveColorScheme].
 *
 * To add a theme: add an entry here. Nothing else needs to change; the picker,
 * splash screen and logo all read colours from the active scheme.
 */
enum class AppTheme(
    val label: String,
    internal val dark: ThemePalette,
    internal val light: ThemePalette,
) {
    /** Brand theme: crimson Y + teal wind serpent on night navy. */
    SYLPH(
        label = "Sylph",
        dark = palette(primary = 0xFFFF5A7A, secondary = 0xFF6FA8FF, tertiary = 0xFF4FE0CF, background = 0xFF141824),
        light = palette(primary = 0xFFC2183F, secondary = 0xFF2F6FD8, tertiary = 0xFF00897B, background = 0xFFFAF8FA),
    ),

    /** Material You wallpaper colours (Android 12+). Falls back to [SYLPH] below that. */
    DYNAMIC(
        label = "Dynamic",
        dark = SYLPH.dark,
        light = SYLPH.light,
    ),
    /** Mihon's and TachiyomiSY's default: light blue on deep navy. */
    TACHIYOMI(
        label = "Tachiyomi",
        dark = palette(primary = 0xFFB0C6FF, secondary = 0xFFC0C6DC, tertiary = 0xFFE0BBDD, background = 0xFF121318),
        light = palette(primary = 0xFF0058CA, secondary = 0xFF585E71, tertiary = 0xFF715573, background = 0xFFFEFBFF),
    ),
    TEMPEST(
        label = "Tempest",
        dark = palette(primary = 0xFF9DB7FF, secondary = 0xFFB7C3E0, tertiary = 0xFFE0B7FF, background = 0xFF12141A),
        light = palette(primary = 0xFF3A5BC7, secondary = 0xFF56607A, tertiary = 0xFF7A4CA8, background = 0xFFF7F8FC),
    ),
    AURORA(
        label = "Aurora",
        dark = palette(primary = 0xFF4FE0B0, secondary = 0xFF8FD3FF, tertiary = 0xFFC6A2FF, background = 0xFF0E1A1A),
        light = palette(primary = 0xFF00796B, secondary = 0xFF2D6EA0, tertiary = 0xFF7C4DCB, background = 0xFFF5FBF9),
    ),
    EMBER(
        label = "Ember",
        dark = palette(primary = 0xFFFF8A5B, secondary = 0xFFFFC46B, tertiary = 0xFFFF5A7A, background = 0xFF1A1412),
        light = palette(primary = 0xFFB5471A, secondary = 0xFF8A5A00, tertiary = 0xFFB3173A, background = 0xFFFFF8F4),
    ),
    SAKURA(
        label = "Sakura",
        dark = palette(primary = 0xFFFF9EC4, secondary = 0xFFE0B3FF, tertiary = 0xFFFFD3A8, background = 0xFF1C1418),
        light = palette(primary = 0xFFB0336B, secondary = 0xFF7A4DA8, tertiary = 0xFF8A5A2B, background = 0xFFFFF7FA),
    ),
    VERDANT(
        label = "Verdant",
        dark = palette(primary = 0xFF8BD88B, secondary = 0xFFC9D88B, tertiary = 0xFF7FD3D3, background = 0xFF111811),
        light = palette(primary = 0xFF2E7D32, secondary = 0xFF5E6B1E, tertiary = 0xFF00706F, background = 0xFFF6FAF3),
    ),
    MIDNIGHT(
        label = "Midnight",
        dark = palette(primary = 0xFFB39DFF, secondary = 0xFF8FA8FF, tertiary = 0xFFFF9ED8, background = 0xFF110F1E),
        light = palette(primary = 0xFF5B3FD1, secondary = 0xFF3A55B8, tertiary = 0xFFA8326E, background = 0xFFF8F6FF),
    ),

    /** Warm paper tones, easy on the eyes for long reading sessions. */
    SEPIA(
        label = "Sepia",
        dark = palette(primary = 0xFFE0B87A, secondary = 0xFFC9A88B, tertiary = 0xFFA8C99B, background = 0xFF1E1A14),
        light = palette(primary = 0xFF8A5A1E, secondary = 0xFF6E5A44, tertiary = 0xFF4E6E3A, background = 0xFFF6EEDC),
    ),

    /** Community palette — https://www.nordtheme.com (MIT). */
    NORD(
        label = "Nord",
        dark = palette(primary = 0xFF88C0D0, secondary = 0xFF81A1C1, tertiary = 0xFFB48EAD, background = 0xFF2E3440),
        light = palette(primary = 0xFF5E81AC, secondary = 0xFF4C566A, tertiary = 0xFF8F6A8A, background = 0xFFECEFF4),
    ),

    /** Community palette — https://catppuccin.com, Mocha / Latte (MIT). */
    CATPPUCCIN(
        label = "Catppuccin",
        dark = palette(primary = 0xFFCBA6F7, secondary = 0xFF89B4FA, tertiary = 0xFFF5C2E7, background = 0xFF1E1E2E),
        light = palette(primary = 0xFF8839EF, secondary = 0xFF1E66F5, tertiary = 0xFFD2449F, background = 0xFFEFF1F5),
    );

    val isAvailable: Boolean
        get() = this != DYNAMIC || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    companion object {
        val Default = SYLPH

        fun fromName(name: String?): AppTheme = entries.firstOrNull { it.name == name } ?: Default
    }
}

/** The four seed colours a theme is defined by. */
internal data class ThemePalette(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val background: Color,
)

private fun palette(primary: Long, secondary: Long, tertiary: Long, background: Long) =
    ThemePalette(Color(primary), Color(secondary), Color(tertiary), Color(background))
