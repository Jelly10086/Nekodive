// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.kit.motion

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.Dp

object NekoMotion {
    val PressDownFloat: SpringSpec<Float> = spring(
        dampingRatio = 0.86f,
        stiffness = 1000f,
    )

    val PressReleaseFloat: SpringSpec<Float> = spring(
        dampingRatio = 0.66f,
        stiffness = 700f,
    )

    val CornerMorphDown: SpringSpec<Dp> = spring(
        dampingRatio = 0.84f,
        stiffness = 1000f,
    )

    val CornerMorphRelease: SpringSpec<Dp> = spring(
        dampingRatio = 0.70f,
        stiffness = 740f,
    )

    val OverlayFloat: SpringSpec<Float> = spring(
        dampingRatio = 0.96f,
        stiffness = 1350f,
    )
}
