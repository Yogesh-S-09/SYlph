package com.msy.sylph.feature.reader

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

/**
 * Reader fonts. All but [SYSTEM] are bundled: OEM font themes (ColorOS, FlipFont …) replace
 * the system fonts, so only bundled fonts are guaranteed to look and measure as chosen.
 * Licences: Roboto, Droid and Coming Soon Apache 2.0; Noto Serif, Source Sans Pro, Inter
 * and Cutive Mono SIL OFL 1.1.
 */
enum class ReaderFont(val label: String, val family: FontFamily) {
    /** The phone's own font (follows its font theme). */
    SYSTEM("System", FontFamily.Default),
    NOTO_SERIF(
        "Noto Serif",
        FontFamily(
            Font(R.font.noto_serif_regular),
            Font(R.font.noto_serif_italic, style = FontStyle.Italic),
            Font(R.font.noto_serif_bold, FontWeight.Bold),
            Font(R.font.noto_serif_bold_italic, FontWeight.Bold, FontStyle.Italic),
        ),
    ),
    DROID_SERIF(
        "Droid Serif",
        FontFamily(
            Font(R.font.droid_serif_regular),
            Font(R.font.droid_serif_italic, style = FontStyle.Italic),
            Font(R.font.droid_serif_bold, FontWeight.Bold),
            Font(R.font.droid_serif_bold_italic, FontWeight.Bold, FontStyle.Italic),
        ),
    ),
    ROBOTO("Roboto", FontFamily(Font(R.font.roboto_regular))),
    SOURCE_SANS(
        "Source Sans",
        FontFamily(
            Font(R.font.source_sans_regular),
            Font(R.font.source_sans_italic, style = FontStyle.Italic),
            Font(R.font.source_sans_bold, FontWeight.Bold),
            Font(R.font.source_sans_bold_italic, FontWeight.Bold, FontStyle.Italic),
        ),
    ),
    INTER(
        "Inter",
        FontFamily(
            Font(R.font.inter_regular),
            Font(R.font.inter_italic, style = FontStyle.Italic),
            Font(R.font.inter_semibold, FontWeight.W600),
            Font(R.font.inter_semibold_italic, FontWeight.W600, FontStyle.Italic),
        ),
    ),
    DROID_SANS(
        "Droid Sans",
        FontFamily(
            Font(R.font.droid_sans_regular),
            Font(R.font.droid_sans_bold, FontWeight.Bold),
        ),
    ),
    CASUAL("Casual", FontFamily(Font(R.font.coming_soon))),
    TYPEWRITER("Typewriter", FontFamily(Font(R.font.cutive_mono))),
}
