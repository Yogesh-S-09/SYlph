package com.msy.sylph.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import com.msy.sylph.core.designsystem.theme.AppTheme
import com.msy.sylph.core.designsystem.theme.SylphTheme
import com.msy.sylph.core.designsystem.theme.ThemeMode
import com.msy.sylph.settings.Appearance
import com.msy.sylph.settings.AppearanceStore

@Composable
fun AppearanceScreen(
    appearance: Appearance,
    store: AppearanceStore,
    onReplaySplash: () -> Unit,
    showTitle: Boolean = true,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = if (showTitle) 24.dp else 0.dp),
    ) {
        if (showTitle) {
            Text(
                "Appearance",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        SectionTitle("Theme mode")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            ThemeMode.entries.forEachIndexed { i, mode ->
                SegmentedButton(
                    selected = appearance.mode == mode,
                    onClick = { store.setMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                ) { Text(mode.label) }
            }
        }

        SectionTitle("App theme")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(AppTheme.entries.filter { it.isAvailable }, key = { it.name }) { theme ->
                ThemePreviewCard(
                    theme = theme,
                    appearance = appearance,
                    selected = theme == appearance.theme,
                    onClick = { store.setTheme(theme) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { store.setAmoled(!appearance.amoled) }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Pure black dark mode", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "AMOLED black backgrounds when dark",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = appearance.amoled, onCheckedChange = store::setAmoled)
        }

        OutlinedButton(
            onClick = onReplaySplash,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        ) { Text("Preview splash screen") }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 12.dp),
    )
}

/**
 * Miniature of the app rendered in [theme] (respecting the current light/dark and
 * AMOLED settings), like Mihon's theme picker.
 */
@Composable
private fun ThemePreviewCard(
    theme: AppTheme,
    appearance: Appearance,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(112.dp),
    ) {
        SylphTheme(appTheme = theme, themeMode = appearance.mode, amoled = appearance.amoled) {
            val c = MaterialTheme.colorScheme
            val shape = RoundedCornerShape(16.dp)
            Surface(
                color = c.background,
                shape = shape,
                border = BorderStroke(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) c.primary else c.outlineVariant,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(184.dp)
                    .clip(shape)
                    .clickable(onClick = onClick),
            ) {
                Column(Modifier.padding(8.dp)) {
                    // Top bar
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Bar(c.onSurface, 48.dp, 8.dp)
                        Spacer(Modifier.weight(1f))
                        if (selected) {
                            Box(
                                Modifier.size(18.dp).background(c.primary, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(SylphIcons.Check, null, tint = c.onPrimary, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    // "Book card" with logo cover
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(c.surfaceContainerHigh, RoundedCornerShape(8.dp))
                            .padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SylphLogo(Modifier.size(34.dp), showBadge = true)
                        Spacer(Modifier.width(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Bar(c.onSurface, 40.dp, 6.dp)
                            Bar(c.onSurfaceVariant.copy(alpha = 0.6f), 28.dp, 5.dp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Bar(c.onSurfaceVariant.copy(alpha = 0.5f), 80.dp, 5.dp)
                    Spacer(Modifier.height(4.dp))
                    Bar(c.onSurfaceVariant.copy(alpha = 0.5f), 64.dp, 5.dp)
                    Spacer(Modifier.height(10.dp))
                    // Primary action + tertiary chip
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(width = 40.dp, height = 16.dp).background(c.primary, CircleShape))
                        Box(Modifier.size(width = 24.dp, height = 16.dp).background(c.tertiaryContainer, CircleShape))
                    }
                    Spacer(Modifier.weight(1f))
                    // Bottom navigation
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(c.surfaceContainer, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(Modifier.size(width = 18.dp, height = 8.dp).background(c.secondaryContainer, CircleShape))
                        repeat(3) { Box(Modifier.size(8.dp).border(1.5.dp, c.onSurfaceVariant, CircleShape)) }
                    }
                }
            }
        }
        Text(
            theme.label,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun Bar(color: androidx.compose.ui.graphics.Color, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(width, height).background(color, CircleShape))
}
