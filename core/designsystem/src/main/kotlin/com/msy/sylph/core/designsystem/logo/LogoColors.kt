package com.msy.sylph.core.designsystem.logo

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.msy.sylph.core.designsystem.theme.AppTheme
import com.msy.sylph.core.designsystem.theme.LocalSylphThemeInfo

@Immutable
data class LogoColors(
    val badgeInner: Color,
    val badgeOuter: Color,
    val yTop: Color,
    val yBottom: Color,
    val yShade: Color,
    val serpentHead: Color,
    val serpentMid: Color,
    val serpentTail: Color,
    val eye: Color,
    val sparkle: Color,
) {
    companion object {
        /** Exact brand colours (matches docs/brand/sylph-logo.svg). */
        val Brand = LogoColors(
            badgeInner = Color(0xFF232C3D),
            badgeOuter = Color(0xFF141824),
            yTop = Color(0xFFF0456A),
            yBottom = Color(0xFFB3173A),
            yShade = Color(0xFF8E0F30),
            serpentHead = Color(0xFF5FF0DC),
            serpentMid = Color(0xFF2FB7C8),
            serpentTail = Color(0xFF2F6FD8),
            eye = Color(0xFFE9FFFB),
            sparkle = Color(0xFFA8FFF3),
        )

        /**
         * Logo tinted for the active theme: Y = primary, serpent = tertiary → secondary.
         * The brand theme keeps the exact brand colours.
         */
        @Composable
        fun themed(): LogoColors {
            val info = LocalSylphThemeInfo.current
            val scheme = MaterialTheme.colorScheme
            if (info.appTheme == AppTheme.SYLPH) {
                return if (info.isDark) Brand else Brand.copy(sparkle = scheme.tertiary)
            }
            return LogoColors(
                badgeInner = scheme.surfaceContainerHigh,
                badgeOuter = scheme.surfaceContainerLowest,
                yTop = scheme.primary,
                yBottom = lerp(scheme.primary, Color.Black, 0.35f),
                yShade = lerp(scheme.primary, Color.Black, 0.6f),
                serpentHead = scheme.tertiary,
                serpentMid = lerp(scheme.tertiary, scheme.secondary, 0.5f),
                serpentTail = scheme.secondary,
                eye = lerp(scheme.tertiary, Color.White, 0.85f),
                sparkle = if (info.isDark) lerp(scheme.tertiary, Color.White, 0.5f) else scheme.tertiary,
            )
        }
    }
}
