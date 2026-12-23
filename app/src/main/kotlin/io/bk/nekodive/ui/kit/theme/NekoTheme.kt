// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.kit.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle
import top.yukonga.miuix.kmp.theme.platformDynamicColors

val LocalAppearanceSettings = staticCompositionLocalOf { AppearanceSettings() }
val LocalResolvedDarkMode = staticCompositionLocalOf { true }

@Composable
fun NekoTheme(
    appearance: AppearanceSettings = AppearanceSettings(),
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = resolveDarkMode(appearance.themeMode, systemDark)
    val nekoColors = NekoColorTokens.forMode(appearance.themeMode, systemDark)

    val baseDensity = LocalDensity.current
    val densityScale = normalizeDensityScale(appearance.densityScale)
    val scaledDensity = remember(baseDensity, densityScale) {
        if (densityScale == DEFAULT_DENSITY_SCALE) {
            baseDensity
        } else {
            Density(
                density = baseDensity.density * densityScale,
                fontScale = baseDensity.fontScale,
            )
        }
    }

    if (appearance.monetEnabled) {
        val controller = rememberNekoThemeController(
            appearance = appearance,
            mode = appearance.themeMode,
            isDark = isDark,
            preserveSystemMode = true,
        )
        MiuixTheme(controller = controller) {
            // Read MiuixTheme.colorScheme directly so Compose tracks in-place mutableStateOf updates.
            val resolved = applyPureBlack(MiuixTheme.colorScheme, appearance.pureBlackEnabled && isDark)
            MiuixTheme(colors = resolved) {
                CompositionLocalProvider(
                    LocalContentColor provides resolved.onBackground,
                    LocalNekoColors provides nekoColors,
                    LocalAppearanceSettings provides appearance,
                    LocalResolvedDarkMode provides isDark,
                    LocalDensity provides scaledDensity,
                    content = content,
                )
            }
        }
    } else {
        val baseColors = NekoColorTokens.toMiuixColors(appearance.themeMode, systemDark)
        val resolved = applyPureBlack(baseColors, appearance.pureBlackEnabled && isDark)
        MiuixTheme(colors = resolved) {
            CompositionLocalProvider(
                LocalContentColor provides resolved.onBackground,
                LocalNekoColors provides nekoColors,
                LocalAppearanceSettings provides appearance,
                LocalResolvedDarkMode provides isDark,
                LocalDensity provides scaledDensity,
                content = content,
            )
        }
    }
}

object NekoTheme {
    val colors: NekoColors
        @Composable
        @ReadOnlyComposable
        get() = LocalNekoColors.current
}

@Composable
fun rememberPreviewColors(
    appearance: AppearanceSettings,
    mode: NekoThemeMode,
): Colors {
    val systemDark = isSystemInDarkTheme()
    val isDark = resolveDarkMode(mode, systemDark)
    if (!appearance.monetEnabled) {
        val base = NekoColorTokens.toMiuixColors(mode, systemDark)
        return remember(base, appearance.pureBlackEnabled, isDark) {
            applyPureBlack(base, appearance.pureBlackEnabled && isDark)
        }
    }
    val controller = rememberNekoThemeController(
        appearance = appearance,
        mode = mode,
        isDark = isDark,
        preserveSystemMode = false,
    )
    val raw = controller.currentColors()
    return remember(raw, appearance.pureBlackEnabled, isDark) {
        applyPureBlack(raw, appearance.pureBlackEnabled && isDark)
    }
}

private fun resolveDarkMode(mode: NekoThemeMode, systemDark: Boolean): Boolean = when (mode) {
    NekoThemeMode.System -> systemDark
    NekoThemeMode.Light -> false
    NekoThemeMode.Dark, NekoThemeMode.Oscurange -> true
}

@Composable
private fun rememberNekoThemeController(
    appearance: AppearanceSettings,
    mode: NekoThemeMode,
    isDark: Boolean,
    preserveSystemMode: Boolean,
): ThemeController {
    val schemeMode = when {
        !preserveSystemMode && isDark -> ColorSchemeMode.MonetDark
        !preserveSystemMode -> ColorSchemeMode.MonetLight
        mode == NekoThemeMode.Light -> ColorSchemeMode.MonetLight
        mode == NekoThemeMode.Dark || mode == NekoThemeMode.Oscurange -> ColorSchemeMode.MonetDark
        else -> ColorSchemeMode.MonetSystem
    }
    val systemSeed = if (
        appearance.accentColor == NekoAccentColor.System &&
        appearance.paletteStyle != NekoPaletteStyle.TonalSpot
    ) {
        platformDynamicColors(isDark).primary
    } else {
        null
    }
    val keyColor = if (appearance.accentColor == NekoAccentColor.System) {
        systemSeed
    } else {
        appearance.accentColor.toSeedColor()
    }
    return remember(schemeMode, keyColor, appearance.paletteStyle, isDark) {
        ThemeController(
            colorSchemeMode = schemeMode,
            keyColor = keyColor,
            colorSpec = ThemeColorSpec.Spec2025,
            paletteStyle = appearance.paletteStyle.toMiuixPaletteStyle(),
            isDark = isDark,
        )
    }
}

private fun applyPureBlack(colors: Colors, enabled: Boolean): Colors =
    if (enabled) {
        colors.copy(
            background = Color.Black,
            surface = Color.Black,
        )
    } else {
        colors
    }

private fun NekoPaletteStyle.toMiuixPaletteStyle(): ThemePaletteStyle = when (this) {
    NekoPaletteStyle.TonalSpot -> ThemePaletteStyle.TonalSpot
    NekoPaletteStyle.Neutral -> ThemePaletteStyle.Neutral
    NekoPaletteStyle.Vibrant -> ThemePaletteStyle.Vibrant
    NekoPaletteStyle.Expressive -> ThemePaletteStyle.Expressive
    NekoPaletteStyle.Rainbow -> ThemePaletteStyle.Rainbow
    NekoPaletteStyle.FruitSalad -> ThemePaletteStyle.FruitSalad
    NekoPaletteStyle.Monochrome -> ThemePaletteStyle.Monochrome
    NekoPaletteStyle.Fidelity -> ThemePaletteStyle.Fidelity
    NekoPaletteStyle.Content -> ThemePaletteStyle.Content
    NekoPaletteStyle.Cmf -> ThemePaletteStyle.Cmf
}

private fun NekoAccentColor.toSeedColor(): Color = when (this) {
    NekoAccentColor.System, NekoAccentColor.Blue -> Color(0xFF4285F4)
    NekoAccentColor.Purple -> Color(0xFF7C4DFF)
    NekoAccentColor.Pink -> Color(0xFFE91E63)
    NekoAccentColor.Red -> Color(0xFFEA4335)
    NekoAccentColor.Orange -> Color(0xFFFF5722)
    NekoAccentColor.Yellow -> Color(0xFFFBBC04)
    NekoAccentColor.Green -> Color(0xFF34A853)
    NekoAccentColor.Teal -> Color(0xFF00BCD4)
}
