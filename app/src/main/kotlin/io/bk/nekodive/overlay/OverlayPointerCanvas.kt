// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.unit.dp
import io.bk.nekodive.ui.kit.components.AGENT_CURSOR_BURST_RAYS
import io.bk.nekodive.ui.kit.components.AGENT_CURSOR_PATH_DATA
import io.bk.nekodive.ui.kit.components.AGENT_CURSOR_VIEWBOX
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val POINTER_TIP_VIEWBOX_X = 23.5f
private const val POINTER_TIP_VIEWBOX_Y = 23.5f
private const val POINTER_PIVOT_VIEWBOX = 40f

private val GlowCoreColor = Color(0x52F9B98C)
private val GlowMidColor = Color(0x20FF9F5A)
private val PointerFillColor = Color(0xFF0D0D10)
private val PointerShadowColor = Color(0x2C000000)

private val PressDownEasing = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)
private val ReboundEasing = CubicBezierEasing(0.22f, 1.35f, 0.36f, 1f)
private val BurstEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

@Composable
fun OverlayPointerCanvas(
    pointerState: PointerState,
    orangeGlowEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val basePath = remember {
        PathParser().parsePathString(AGENT_CURSOR_PATH_DATA).toNodes().toPath()
    }
    val scaledPath = remember { Path() }

    val animX = remember { Animatable(pointerState.x) }
    val animY = remember { Animatable(pointerState.y) }
    var wasVisible by remember { mutableStateOf(false) }

    LaunchedEffect(pointerState.visible, pointerState.x, pointerState.y) {
        if (!pointerState.visible) {
            wasVisible = false
            return@LaunchedEffect
        }
        if (!wasVisible) {
            animX.snapTo(pointerState.x)
            animY.snapTo(pointerState.y)
            wasVisible = true
        } else {
            val moveSpec = spring<Float>(dampingRatio = 0.84f, stiffness = 320f)
            coroutineScope {
                launch { animX.animateTo(pointerState.x, moveSpec) }
                launch { animY.animateTo(pointerState.y, moveSpec) }
            }
        }
    }

    val visibilityAlpha by animateFloatAsState(
        targetValue = if (pointerState.visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (pointerState.visible) 180 else 220),
        label = "pointerVisibilityAlpha",
    )

    val dragScale by animateFloatAsState(
        targetValue = if (pointerState.isDragging) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
        label = "pointerDragScale",
    )

    val clickScale = remember { Animatable(1f) }
    val rayProgress = remember { Animatable(0f) }
    val rayAlpha = remember { Animatable(0f) }
    var handledPulseId by remember { mutableLongStateOf(pointerState.clickPulseId) }

    LaunchedEffect(pointerState.clickPulseId) {
        if (pointerState.clickPulseId <= handledPulseId) return@LaunchedEffect
        handledPulseId = pointerState.clickPulseId
        coroutineScope {
            launch {
                clickScale.snapTo(1f)
                clickScale.animateTo(0.85f, tween(90, easing = PressDownEasing))
                clickScale.animateTo(1.03f, tween(160, easing = ReboundEasing))
                clickScale.animateTo(1f, tween(120, easing = FastOutSlowInEasing))
            }
            launch {
                rayProgress.snapTo(0f)
                rayProgress.animateTo(1f, tween(420, easing = BurstEasing))
            }
            launch {
                rayAlpha.snapTo(0f)
                rayAlpha.animateTo(1f, tween(95, easing = BurstEasing))
                rayAlpha.animateTo(0f, tween(325, easing = LinearEasing))
            }
        }
    }

    if (visibilityAlpha <= 0.005f) return

    val glowBreath = if (orangeGlowEnabled) {
        val glowTransition = rememberInfiniteTransition(label = "pointerGlowBreath")
        val breath by glowTransition.animateFloat(
            initialValue = 0.78f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "glowBreathAlpha",
        )
        breath
    } else {
        1f
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val pointerSizePx = 46.dp.toPx()
        val factor = pointerSizePx / AGENT_CURSOR_VIEWBOX
        val tipOffsetX = POINTER_TIP_VIEWBOX_X * factor
        val tipOffsetY = POINTER_TIP_VIEWBOX_Y * factor
        val topLeftX = animX.value - tipOffsetX
        val topLeftY = animY.value - tipOffsetY
        val pivot = Offset(
            x = topLeftX + POINTER_PIVOT_VIEWBOX * factor,
            y = topLeftY + POINTER_PIVOT_VIEWBOX * factor,
        )

        if (orangeGlowEnabled) {
            val haloRadius = 56.dp.toPx()
            val haloAlpha = visibilityAlpha * glowBreath
            drawCircle(
                brush = Brush.radialGradient(
                    0f to GlowCoreColor.copy(alpha = GlowCoreColor.alpha * haloAlpha),
                    0.45f to GlowMidColor.copy(alpha = GlowMidColor.alpha * haloAlpha),
                    1f to Color.Transparent,
                    center = pivot,
                    radius = haloRadius,
                ),
                radius = haloRadius,
                center = pivot,
            )
        }

        val currentRayAlpha = rayAlpha.value * visibilityAlpha
        if (currentRayAlpha > 0.005f) {
            val rayAlphaClamped = currentRayAlpha.coerceIn(0f, 1f)
            val strokeW = 2.8f * factor
            val rayHaloColor = Color.White.copy(alpha = rayAlphaClamped)
            val rayInnerColor = PointerFillColor.copy(alpha = rayAlphaClamped)
            // 0..0.5 expands inward->outward; 0.5..1.0 trims tail outward for a crisp click burst
            val startFrac = ((rayProgress.value - 0.5f) * 2f).coerceIn(0f, 1f)
            val endFrac = (rayProgress.value * 2f).coerceIn(0f, 1f)
            for ((p1, p2) in AGENT_CURSOR_BURST_RAYS) {
                val dx = p2.x - p1.x
                val dy = p2.y - p1.y
                val s = Offset(
                    x = topLeftX + (p1.x + dx * startFrac) * factor,
                    y = topLeftY + (p1.y + dy * startFrac) * factor,
                )
                val e = Offset(
                    x = topLeftX + (p1.x + dx * endFrac) * factor,
                    y = topLeftY + (p1.y + dy * endFrac) * factor,
                )
                drawLine(
                    color = rayHaloColor,
                    start = s,
                    end = e,
                    strokeWidth = strokeW + 2.2f * factor,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = rayInnerColor,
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

        val totalScale = clickScale.value * dragScale
        val shadowOffsetYPx = 1.5.dp.toPx()
        // Double stroke width so the inner black fill keeps its full shape behind a 3x white border.
        val outlineStroke = Stroke(
            width = 6.0f * factor,
            join = StrokeJoin.Round,
            cap = StrokeCap.Round,
        )
        withTransform({
            translate(left = topLeftX, top = topLeftY)
            scale(
                scaleX = totalScale,
                scaleY = totalScale,
                pivot = Offset(POINTER_PIVOT_VIEWBOX * factor, POINTER_PIVOT_VIEWBOX * factor),
            )
        }) {
            withTransform({ translate(top = shadowOffsetYPx) }) {
                drawPath(
                    path = scaledPath,
                    color = PointerShadowColor.copy(alpha = PointerShadowColor.alpha * visibilityAlpha),
                    style = outlineStroke,
                )
            }
            drawPath(
                path = scaledPath,
                color = Color.White.copy(alpha = visibilityAlpha),
                style = outlineStroke,
            )
            drawPath(
                path = scaledPath,
                color = PointerFillColor.copy(alpha = visibilityAlpha),
            )
        }
    }
}
