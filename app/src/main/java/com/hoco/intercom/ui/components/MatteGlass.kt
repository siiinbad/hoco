package com.hoco.intercom.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hoco.intercom.ui.theme.HocoColors

/**
 * Matte dark slate backdrop with subtle frosted radial light pools that tint
 * smoothly with connection state — calm, tactile, and zero visual clutter.
 */
@Composable
fun MatteGlassBackdrop(
    ambientTint: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val animatedTint by animateColorAsState(
        targetValue = ambientTint,
        animationSpec = tween(durationMillis = 450),
        label = "ambientTint"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(HocoColors.BackgroundTop, HocoColors.BackgroundBottom)
                )
            )
            .background(
                Brush.radialGradient(
                    colors = listOf(animatedTint.copy(alpha = 0.24f), Color.Transparent),
                    center = Offset(180f, 180f),
                    radius = 900f
                )
            )
            .background(
                Brush.radialGradient(
                    colors = listOf(HocoColors.AccentMist.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(920f, 1550f),
                    radius = 1050f
                )
            ),
        content = content
    )
}

@Composable
fun MatteGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    fillColor: Color = HocoColors.GlassFill,
    borderTint: Color = HocoColors.GlassBorder,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    MatteGlassSurface(
        shape = shape,
        fillColor = fillColor,
        borderTint = borderTint,
        modifier = modifier,
        content = content
    )
}

@Composable
fun MatteGlassPill(
    modifier: Modifier = Modifier,
    fillColor: Color = HocoColors.GlassFillStrong,
    borderTint: Color = HocoColors.GlassBorder,
    content: @Composable BoxScope.() -> Unit
) {
    MatteGlassSurface(
        shape = RoundedCornerShape(999.dp),
        fillColor = fillColor,
        borderTint = borderTint,
        modifier = modifier,
        content = content
    )
}

@Composable
private fun MatteGlassSurface(
    shape: Shape,
    fillColor: Color,
    borderTint: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        fillColor.copy(alpha = (fillColor.alpha + 0.045f).coerceAtMost(1f)),
                        fillColor
                    )
                )
            )
            .border(
                BorderStroke(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(borderTint, HocoColors.GlassBorderSubtle)
                    )
                ),
                shape = shape
            ),
        content = content
    )
}
