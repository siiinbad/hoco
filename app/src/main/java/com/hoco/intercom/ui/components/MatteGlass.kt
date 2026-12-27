package com.hoco.intercom.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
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
 * Clean matte dark slate backdrop with one subtle status-tinted top ambient wash
 * and a crisp 2.dp top-edge status bar — lively yet restrained.
 */
@Composable
fun MatteGlassBackdrop(
    ambientTint: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val animatedTint by animateColorAsState(
        targetValue = ambientTint,
        animationSpec = tween(durationMillis = 360),
        label = "ambientTint"
    )
    val targetBar = if (ambientTint == HocoColors.AccentMist) {
        Color.Transparent
    } else {
        ambientTint.copy(alpha = 0.85f)
    }
    val barColor by animateColorAsState(
        targetValue = targetBar,
        animationSpec = tween(durationMillis = 300),
        label = "statusBarTint"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(HocoColors.BackgroundTop)
            .background(
                Brush.radialGradient(
                    colors = listOf(animatedTint.copy(alpha = 0.13f), Color.Transparent),
                    center = Offset(220f, 120f),
                    radius = 850f
                )
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .align(Alignment.TopCenter)
                .background(barColor)
        )
        content()
    }
}

@Composable
fun MatteGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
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
        shape = RoundedCornerShape(8.dp),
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
            .background(fillColor)
            .border(
                BorderStroke(width = 1.dp, color = borderTint),
                shape = shape
            ),
        content = content
    )
}
