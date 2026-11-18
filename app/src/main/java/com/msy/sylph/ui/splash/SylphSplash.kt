package com.msy.sylph.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.logo.SylphLogo
import com.msy.sylph.core.designsystem.theme.WordmarkTextStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * In-app splash shown right after the system splash. Unlike the system splash it uses
 * the user's chosen theme: background, glow, logo tint and wordmark all come from the
 * active colour scheme. Tap to skip.
 *
 * Sequence (~1.2 s): Y fades/scales in → serpent draws head-to-tail → sparkles + wordmark.
 */
@Composable
fun SylphSplash(onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val finish by rememberUpdatedState(onFinished)
    val reveal = remember { Animatable(0f) }
    val serpent = remember { Animatable(0f) }
    val wordmark = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch { reveal.animateTo(1f, tween(380, easing = LinearOutSlowInEasing)) }
        delay(120)
        serpent.animateTo(1f, tween(720, easing = FastOutSlowInEasing))
        wordmark.animateTo(1f, tween(240))
        delay(220)
        finish()
    }

    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .fillMaxSize()
            .background(scheme.background)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finish() },
        contentAlignment = Alignment.Center,
    ) {
        // Soft glow in the serpent colour behind the mark.
        Box(
            Modifier
                .size(320.dp)
                .graphicsLayer { alpha = reveal.value * 0.9f }
                .background(
                    Brush.radialGradient(
                        listOf(scheme.tertiary.copy(alpha = 0.22f), scheme.background.copy(alpha = 0f)),
                    ),
                ),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            SylphLogo(
                modifier = Modifier
                    .size(196.dp)
                    .graphicsLayer {
                        val s = 0.86f + 0.14f * reveal.value
                        scaleX = s
                        scaleY = s
                    },
                markAlpha = reveal.value,
                serpentProgress = serpent.value,
            )
            Spacer(Modifier.height(20.dp))
            Text(
                text = "SYLPH",
                style = WordmarkTextStyle,
                color = lerp(scheme.tertiary, scheme.onBackground, 0.35f),
                modifier = Modifier.graphicsLayer {
                    alpha = wordmark.value
                    translationY = (1f - wordmark.value) * 12.dp.toPx()
                },
            )
        }
    }
}
