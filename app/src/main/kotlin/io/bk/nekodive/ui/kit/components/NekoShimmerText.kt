// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.kit.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import io.bk.nekodive.ui.kit.theme.NekoTheme

@Composable
fun NekoShimmerText(
    text: String,
    modifier: Modifier = Modifier,
    baseColor: Color = NekoTheme.colors.textSecondary,
    highlightColor: Color = NekoTheme.colors.textPrimary,
    style: TextStyle = TextStyle.Default,
    durationMillis: Int = 1800,
    maxLines: Int = 1,
) {
    val transition = rememberInfiniteTransition(label = "nekoShimmer")
    val phase by transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerPhase",
    )

    val widthPx = 420f
    val startX = phase * widthPx
    val brush = Brush.linearGradient(
        colorStops = arrayOf(
            0.0f to baseColor,
            0.35f to baseColor,
            0.5f to highlightColor,
            0.65f to baseColor,
            1.0f to baseColor,
        ),
        start = Offset(startX - widthPx * 0.6f, 0f),
        end = Offset(startX + widthPx * 0.6f, 0f),
    )

    BasicText(
        text = text,
        modifier = modifier,
        style = style.copy(brush = brush),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}
