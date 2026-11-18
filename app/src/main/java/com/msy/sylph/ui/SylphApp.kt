package com.msy.sylph.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import com.msy.sylph.settings.Appearance
import com.msy.sylph.settings.AppearanceStore
import com.msy.sylph.ui.listen.ListenScreen
import com.msy.sylph.ui.settings.AppearanceScreen

private enum class TopLevel(val label: String, val icon: ImageVector, val comingIn: String) {
    LIBRARY("Library", SylphIcons.Library, "Your library arrives in Phase 1: EPUB / TXT import, shelves and history."),
    BROWSE("Browse", SylphIcons.Browse, "Sources arrive in Phase 5: OPDS catalogues, then extensions for novels, manga and video."),
    LISTEN("Listen", SylphIcons.Listen, ""),
    MORE("More", SylphIcons.More, ""),
}

/** Top-level shell. Each tab will become a `:feature:*` module as it is built. */
@Composable
fun SylphApp(
    appearance: Appearance,
    store: AppearanceStore,
    onReplaySplash: () -> Unit,
) {
    var current by rememberSaveable { mutableStateOf(TopLevel.LIBRARY) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                TopLevel.entries.forEach { dest ->
                    NavigationBarItem(
                        selected = current == dest,
                        onClick = { current = dest },
                        icon = { Icon(dest.icon, contentDescription = null) },
                        label = { Text(dest.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (current) {
                TopLevel.MORE -> AppearanceScreen(appearance, store, onReplaySplash)
                TopLevel.LISTEN -> ListenScreen()
                else -> ComingSoon(current)
            }
        }
    }
}

@Composable
private fun ComingSoon(dest: TopLevel) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SylphLogo(Modifier.size(112.dp), showBadge = true)
        Text(dest.label, style = MaterialTheme.typography.headlineSmall)
        Text(
            dest.comingIn,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
