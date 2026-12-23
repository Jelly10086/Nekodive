// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.kit.layout

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val WideScreenMinWidth: Dp = 600.dp
val DualPaneMinWidth: Dp = 760.dp
val MaxPageContentWidth: Dp = 840.dp

private val DualPaneMasterMinWidth: Dp = 340.dp
private val DualPaneMasterMaxWidth: Dp = 380.dp

val LocalShowTopBarBackButton = compositionLocalOf { true }

@Composable
fun rememberIsWideScreen(): Boolean {
    val containerSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return with(density) { containerSize.width.toDp() >= WideScreenMinWidth }
}

fun calculateDualPaneMasterWidth(availableWidth: Dp): Dp =
    (availableWidth * 0.36f).coerceIn(DualPaneMasterMinWidth, DualPaneMasterMaxWidth)

@Composable
fun WidePageContent(
    modifier: Modifier = Modifier,
    maxContentWidth: Dp = MaxPageContentWidth,
    content: @Composable (sidePadding: Dp) -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val sidePadding = if (maxWidth > maxContentWidth) {
            ((maxWidth - maxContentWidth) / 2).coerceAtLeast(0.dp)
        } else {
            0.dp
        }
        content(sidePadding)
    }
}
