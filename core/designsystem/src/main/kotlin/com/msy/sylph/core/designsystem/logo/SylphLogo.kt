package com.msy.sylph.core.designsystem.logo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.ceil
import com.msy.sylph.core.designsystem.logo.SylphLogoPaths as P
import com.msy.sylph.core.designsystem.logo.SylphSerpentGeometry as G

/**
 * The Sylph mark: a crimson Y with a wind serpent (sylph) weaving through it. Drawn from
 * vector data so it can be tinted per theme and animated.
 *
 * @param showBadge draw the round badge behind the mark (app-icon look).
 * @param markAlpha fade for the Y and decorations (0..1).
 * @param serpentProgress how much of the serpent's body is drawn, head → tail (0..1).
 */
@Composable
fun SylphLogo(
    modifier: Modifier = Modifier,
    colors: LogoColors = LogoColors.themed(),
    showBadge: Boolean = false,
    markAlpha: Float = 1f,
    serpentProgress: Float = 1f,
) {
    Canvas(
        modifier
            .aspectRatio(1f)
            .semantics { contentDescription = "Sylph" },
    ) {
        val s = size.minDimension / P.VIEWPORT
        translate((size.width - P.VIEWPORT * s) / 2f, (size.height - P.VIEWPORT * s) / 2f) {
            scale(s, s, pivot = Offset.Zero) {
                drawMark(colors, showBadge, markAlpha.coerceIn(0f, 1f), serpentProgress.coerceIn(0f, 1f))
            }
        }
    }
}

private object Shapes {
    private fun parse(d: String): Path = PathParser().parsePathString(d).toPath()

    val yBody = parse(P.Y_BODY)
    val yShade = parse(P.Y_SHADE)
    val curl = parse(P.CURL)

    val weave = parse(G.WEAVE)
    val weaveShade = parse(G.WEAVE_SHADE)
    val head = parse(G.HEAD)
    val jaw = parse(G.JAW)
    val mouth = parse(G.MOUTH)
    val eye = parse(G.EYE)
    val pupil = parse(G.PUPIL)
    val brow = parse(G.BROW)
    val nostril = parse(G.NOSTRIL)
    val horn1 = parse(G.HORN_1)
    val horn2 = parse(G.HORN_2)
    val mane1 = parse(G.MANE_1)
    val mane2 = parse(G.MANE_2)
    val whisker1 = parse(G.WHISKER_1)
    val whisker2 = parse(G.WHISKER_2)
    val sparkles = parse(G.SPARKLES)

    val fullBody = ribbon(G.bodyLeft, G.bodyRight, G.SAMPLES - 1)
    val fullGlint = ribbon(G.glintLeft, G.glintRight, G.SAMPLES - 1)

    /** Closed outline of the ribbon from the head up to sample [last]. */
    fun ribbon(left: FloatArray, right: FloatArray, last: Int): Path = Path().apply {
        moveTo(left[0], left[1])
        for (i in 1..last) lineTo(left[2 * i], left[2 * i + 1])
        for (i in last downTo 0) lineTo(right[2 * i], right[2 * i + 1])
        close()
    }
}

private fun DrawScope.drawMark(c: LogoColors, showBadge: Boolean, alpha: Float, progress: Float) {
    if (showBadge) {
        drawCircle(
            brush = Brush.radialGradient(listOf(c.badgeInner, c.badgeOuter), center = Offset(256f, 215f), radius = 307f),
            radius = P.BADGE_RADIUS,
            center = P.Center,
            alpha = alpha,
        )
    }

    val yBrush = Brush.linearGradient(listOf(c.yTop, c.yBottom), P.YGradientStart, P.YGradientEnd)
    drawPath(Shapes.yBody, yBrush, alpha = alpha)
    drawPath(Shapes.yShade, c.yShade, alpha = alpha * 0.55f)

    val serpent = Brush.linearGradient(
        0f to c.serpentHead, 0.55f to c.serpentMid, 1f to c.serpentTail,
        start = P.SerpentGradientStart, end = P.SerpentGradientEnd,
    )
    // Head, mane and horns appear as soon as the body starts to grow out of them.
    val headAlpha = (progress * 8f).coerceAtMost(1f)

    if (headAlpha > 0f) {
        drawPath(Shapes.mane1, serpent, alpha = headAlpha * 0.95f)
        drawPath(Shapes.mane2, serpent, alpha = headAlpha * 0.7f)
        drawPath(Shapes.horn1, c.serpentMid, alpha = headAlpha)
        drawPath(Shapes.horn2, c.serpentHead, alpha = headAlpha)
    }

    drawBody(serpent, c.sparkle, progress)

    // The Y stem passes in front of the serpent's middle crossing.
    drawPath(Shapes.weave, yBrush, alpha = alpha)
    drawPath(Shapes.weaveShade, c.yShade, alpha = alpha * 0.55f)

    if (headAlpha > 0f) {
        drawPath(Shapes.head, serpent, alpha = headAlpha)
        drawPath(Shapes.jaw, c.serpentMid, alpha = headAlpha * 0.55f)
        drawPath(
            Shapes.mouth, c.serpentTail, alpha = headAlpha * 0.45f,
            style = Stroke(width = G.MOUTH_WIDTH, cap = StrokeCap.Round),
        )
        drawPath(Shapes.brow, c.serpentMid, alpha = headAlpha)
        drawPath(Shapes.nostril, c.serpentMid, alpha = headAlpha)
        drawPath(Shapes.eye, c.eye, alpha = headAlpha)
        drawPath(Shapes.pupil, c.serpentTail, alpha = headAlpha)
        drawPath(Shapes.whisker1, c.serpentHead, alpha = headAlpha * 0.85f)
        drawPath(Shapes.whisker2, c.serpentHead, alpha = headAlpha * 0.7f)
    }

    // Wind curl and sparkles settle in over the last part of the animation.
    val decoAlpha = ((progress - 0.6f) / 0.4f).coerceIn(0f, 1f) * alpha
    if (decoAlpha > 0f) {
        drawPath(
            Shapes.curl, c.serpentHead, alpha = decoAlpha * 0.6f,
            style = Stroke(width = P.CURL_WIDTH, cap = StrokeCap.Round),
        )
        drawPath(Shapes.sparkles, c.sparkle, alpha = decoAlpha)
    }
}

private fun DrawScope.drawBody(brush: Brush, sheen: Color, progress: Float) {
    if (progress <= 0f) return
    if (progress >= 1f) {
        drawPath(Shapes.fullBody, brush)
        drawPath(Shapes.fullGlint, sheen, alpha = 0.45f)
        return
    }
    val last = ceil(progress * (G.SAMPLES - 1)).toInt().coerceIn(1, G.SAMPLES - 1)
    drawPath(Shapes.ribbon(G.bodyLeft, G.bodyRight, last), brush)
    drawPath(Shapes.ribbon(G.glintLeft, G.glintRight, last), sheen, alpha = 0.45f)
    // Rounded growing tip.
    drawCircle(
        brush = brush,
        radius = G.bodyHalfWidth[last],
        center = Offset(G.bodyCenter[2 * last], G.bodyCenter[2 * last + 1]),
    )
}
