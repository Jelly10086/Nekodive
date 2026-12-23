// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.kit.theme

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

const val DEFAULT_DENSITY_SCALE = 1.0f

@Serializable
enum class NekoThemeMode {
    System,
    Light,
    Dark,
    Oscurange,
}

@Serializable
enum class NekoPaletteStyle {
    TonalSpot,
    Neutral,
    Vibrant,
    Expressive,
    Rainbow,
    FruitSalad,
    Monochrome,
    Fidelity,
    Content,
    Cmf,
}

@Serializable
enum class NekoAccentColor {
    System,
    Blue,
    Purple,
    Pink,
    Red,
    Orange,
    Yellow,
    Green,
    Teal,
}

@Serializable
data class AppearanceSettings(
    val themeMode: NekoThemeMode = NekoThemeMode.Oscurange,
    val monetEnabled: Boolean = false,
    val paletteStyle: NekoPaletteStyle = NekoPaletteStyle.TonalSpot,
    val accentColor: NekoAccentColor = NekoAccentColor.System,
    val pureBlackEnabled: Boolean = false,
    val progressiveBlurEnabled: Boolean = true,
    val densityScale: Float = DEFAULT_DENSITY_SCALE,
)

fun normalizeDensityScale(value: Float): Float =
    (value.coerceIn(0.8f, 1.1f) * 100f).roundToInt() / 100f
