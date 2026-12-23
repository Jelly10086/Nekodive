// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.kit.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

const val AGENT_CURSOR_VIEWBOX = 80f

const val AGENT_CURSOR_PATH_DATA =
    "M 24.06 23.15 C 24.50 22.71 25.11 22.31 25.65 22.01 " +
        "C 26.30 21.65 27.07 21.22 27.79 21.10 C 28.86 20.92 30.20 20.78 31.26 21.10 " +
        "L 55.29 29.37 C 55.65 29.50 56.04 29.70 56.36 29.92 C 56.88 30.27 57.51 30.68 57.92 31.15 " +
        "C 58.44 31.76 58.98 32.54 59.28 33.28 C 59.68 34.25 60.02 35.45 60.08 36.49 " +
        "C 60.13 37.25 59.88 38.15 59.65 38.89 C 59.42 39.60 59.10 40.43 58.65 41.02 " +
        "C 58.05 41.82 57.25 42.76 56.36 43.22 L 48.08 46.43 C 47.71 46.59 47.32 46.88 47.05 47.17 " +
        "C 46.79 47.46 46.54 47.86 46.42 48.23 L 44.40 55.71 C 44.16 56.44 43.70 57.23 43.23 57.84 " +
        "C 42.75 58.48 42.06 59.15 41.41 59.61 C 40.80 60.03 39.98 60.38 39.27 60.60 " +
        "C 38.53 60.83 37.64 60.99 36.87 61.00 C 36.27 61.01 35.58 60.83 35.00 60.68 " +
        "C 34.56 60.57 34.07 60.38 33.66 60.18 C 33.22 59.97 32.71 59.71 32.33 59.41 " +
        "C 31.86 59.05 31.40 58.55 31.00 58.11 C 30.72 57.79 30.41 57.41 30.20 57.04 " +
        "C 29.93 56.56 29.66 55.98 29.50 55.44 L 21.95 30.08 C 21.70 29.09 21.83 27.86 22.01 26.87 " +
        "C 22.14 26.16 22.57 25.39 22.93 24.74 C 23.22 24.19 23.62 23.58 24.06 23.15 Z"

val AGENT_CURSOR_BURST_RAYS: List<Pair<Offset, Offset>> = listOf(
    Pair(Offset(19.05f, 32.17f), Offset(12.39f, 33.56f)),
    Pair(Offset(22.37f, 21.43f), Offset(17.66f, 16.52f)),
    Pair(Offset(33.25f, 18.55f), Offset(34.91f, 11.96f)),
)

private val AnticipationEasing = CubicBezierEasing(0.4f, 0f, 0.6f, 1f)
private val SpinOutEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val PressDownEasing = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)
private val ReboundEasing = CubicBezierEasing(0.22f, 1.35f, 0.36f, 1f)

@Composable
fun AgentCursorIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    animated: Boolean = true,
    tint: Color = Color.White,
    alpha: Float = 1f,
    replayKey: Int = 0,
) {
    val basePath = remember {
        PathParser().parsePathString(AGENT_CURSOR_PATH_DATA).toNodes().toPath()
    }

    if (!animated) {
        AgentCursorCanvas(
            basePath = basePath,
            rotation = 0f,
            scale = 1f,
            rayProgress = 0f,
            rayAlpha = 0f,
            tint = tint.copy(alpha = alpha),
            modifier = modifier.size(size),
        )
        return
    }

    key(replayKey) {
        val transition = rememberInfiniteTransition(label = "agentCursorCycle")
        val cycleMs = 3600

        val rotation by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    durationMillis = cycleMs
                    0f at 0 using LinearEasing
                    0f at 1500 using AnticipationEasing
                    -12f at 1638 using SpinOutEasing
                    366f at 2196 using PressDownEasing
                    360f at 2376 using LinearEasing
                    360f at cycleMs
                },
                repeatMode = RepeatMode.Restart,
            ),
            label = "cursorRotation",
        )

        val scale by transition.animateFloat(
            initialValue = 1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    durationMillis = cycleMs
                    1f at 0 using LinearEasing
                    1f at 1500 using AnticipationEasing
                    0.96f at 1638 using SpinOutEasing
                    1f at 2196 using PressDownEasing
                    0.85f at 2376 using ReboundEasing
                    1.03f at 2628 using FastOutSlowInEasing
                    1f at 2808 using LinearEasing
                    1f at cycleMs
                },
                repeatMode = RepeatMode.Restart,
            ),
            label = "cursorScale",
        )

        val rayProgress by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    durationMillis = cycleMs
                    0f at 0 using LinearEasing
                    0f at 2232 using SpinOutEasing
                    0.5f at 2358 using SpinOutEasing
                    1f at 2736 using LinearEasing
                    1f at cycleMs
                },
                repeatMode = RepeatMode.Restart,
            ),
            label = "burstRayProgress",
        )

        val rayAlpha by transition.animateFloat(
            initialValue = 0f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    durationMillis = cycleMs
                    0f at 0 using LinearEasing
                    0f at 2232 using SpinOutEasing
                    1f at 2358 using SpinOutEasing
                    0f at 2736 using LinearEasing
                    0f at cycleMs
                },
                repeatMode = RepeatMode.Restart,
            ),
            label = "burstRayAlpha",
        )

        AgentCursorCanvas(
            basePath = basePath,
            rotation = rotation,
            scale = scale,
            rayProgress = rayProgress,
            rayAlpha = rayAlpha * alpha,
            tint = tint.copy(alpha = alpha),
            modifier = modifier.size(size),
        )
    }
}

@Composable
private fun AgentCursorCanvas(
    basePath: Path,
    rotation: Float,
    scale: Float,
    rayProgress: Float,
    rayAlpha: Float,
    tint: Color,
    modifier: Modifier,
) {
    val scaledPath = remember { Path() }
    Canvas(modifier = modifier) {
        val factor = minOf(size.width, size.height) / AGENT_CURSOR_VIEWBOX
        val pivot = Offset(40f * factor, 40f * factor)

        if (rayAlpha > 0.005f) {
            val strokeW = 2.6f * factor
            val rayColor = tint.copy(alpha = rayAlpha.coerceIn(0f, 1f))
            // First half extends outward; second half trims the tail for a crisp click burst.
            val startFrac = ((rayProgress - 0.5f) * 2f).coerceIn(0f, 1f)
            val endFrac = (rayProgress * 2f).coerceIn(0f, 1f)
            for ((p1, p2) in AGENT_CURSOR_BURST_RAYS) {
                val dx = p2.x - p1.x
                val dy = p2.y - p1.y
                val s = Offset((p1.x + dx * startFrac) * factor, (p1.y + dy * startFrac) * factor)
                val e = Offset((p1.x + dx * endFrac) * factor, (p1.y + dy * endFrac) * factor)
                drawLine(
                    color = rayColor,
                    start = s,
                    end = e,
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round,
                )
            }
        }

        scaledPath.reset()
        scaledPath.addPath(basePath)
        scaledPath.transform(Matrix().apply { scale(factor, factor) })

        withTransform({
            rotate(degrees = rotation, pivot = pivot)
            scale(scaleX = scale, scaleY = scale, pivot = pivot)
        }) {
            drawPath(path = scaledPath, color = tint)
        }
    }
}
