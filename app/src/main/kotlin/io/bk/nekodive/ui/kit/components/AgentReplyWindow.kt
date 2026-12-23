// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.kit.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import kotlin.math.roundToInt

private const val CURSOR_INLINE_ID = "terminal_underscore_cursor"

@Composable
fun AgentReplyWindow(
    visible: Boolean,
    text: String,
    modifier: Modifier = Modifier,
    isStreaming: Boolean = true,
    draggable: Boolean = true,
    cornerRadius: Dp = 20.dp,
    minWidth: Dp = 180.dp,
    maxWidth: Dp = 300.dp,
) {
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val blinkTransition = rememberInfiniteTransition(label = "terminalCursorBlink")
    val blinkAlpha by blinkTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 520),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "cursorAlpha",
    )
    val cursorAlpha = if (isStreaming) 1f else blinkAlpha

    val annotatedText = remember(text) {
        buildAnnotatedString {
            append(text)
            appendInlineContent(CURSOR_INLINE_ID, "_")
        }
    }

    val inlineContent = remember(cursorAlpha) {
        mapOf(
            CURSOR_INLINE_ID to InlineTextContent(
                placeholder = Placeholder(
                    width = 10.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextBottom,
                ),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Box(
                        modifier = Modifier
                            .width(8.dp)
                            .height(3.dp)
                            .background(Color.White.copy(alpha = cursorAlpha)),
                    )
                }
            },
        )
    }

    val visibilityModifier = if (draggable) {
        modifier.offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
    } else {
        modifier
    }

    val cardModifier = if (draggable) {
        Modifier
            .widthIn(min = minWidth, max = maxWidth)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    offsetX += dragAmount.x
                    offsetY += dragAmount.y
                }
            }
    } else {
        Modifier.widthIn(min = minWidth, max = maxWidth)
    }

    AnimatedVisibility(
        visible = visible,
        modifier = visibilityModifier,
        enter = fadeIn(animationSpec = spring(dampingRatio = 0.96f, stiffness = 1200f)) +
            scaleIn(
                initialScale = 0.90f,
                transformOrigin = TransformOrigin(0.5f, 0.2f),
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 900f),
            ),
        exit = fadeOut(animationSpec = spring(dampingRatio = 0.98f, stiffness = 1400f)) +
            scaleOut(
                targetScale = 0.92f,
                transformOrigin = TransformOrigin(0.5f, 0.2f),
                animationSpec = spring(dampingRatio = 0.96f, stiffness = 1300f),
            ),
    ) {
        Card(
            modifier = cardModifier,
            cornerRadius = cornerRadius,
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            colors = CardDefaults.defaultColors(
                color = Color(0xFF0A0A0D),
                contentColor = Color(0xFFF2F2F5),
            ),
        ) {
            BasicText(
                text = annotatedText,
                style = TextStyle(
                    color = Color(0xFFF2F2F5),
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                ),
                inlineContent = inlineContent,
            )
        }
    }
}
