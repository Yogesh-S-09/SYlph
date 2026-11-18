package com.msy.sylph.core.designsystem.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/** Which theme is active — read by components that need more than colours (e.g. the logo). */
@Immutable
data class SylphThemeInfo(
    val appTheme: AppTheme,
    val isDark: Boolean,
    val isAmoled: Boolean,
)

val LocalSylphThemeInfo = staticCompositionLocalOf {
    SylphThemeInfo(AppTheme.Default, isDark = true, isAmoled = false)
}

@Composable
fun SylphTheme(
    appTheme: AppTheme = AppTheme.Default,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    amoled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = themeMode.isDark(isSystemInDarkTheme())
    val colorScheme = rememberColorScheme(appTheme, dark, amoled)
    CompositionLocalProvider(
        LocalSylphThemeInfo provides SylphThemeInfo(appTheme, dark, amoled && dark),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SylphTypography,
            content = content,
        )
    }
}

@Composable
fun rememberColorScheme(appTheme: AppTheme, dark: Boolean, amoled: Boolean): ColorScheme {
    val context = LocalContext.current
    return remember(appTheme, dark, amoled) {
        val base = when {
            appTheme == AppTheme.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            else -> deriveColorScheme(if (dark) appTheme.dark else appTheme.light, dark)
        }
        if (dark && amoled) base.toAmoled() else base
    }
}
