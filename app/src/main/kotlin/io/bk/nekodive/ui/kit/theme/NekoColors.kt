// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.kit.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

@Immutable
data class NekoColors(
    val mode: NekoThemeMode,
    val canvas: Color,
    val surface: Color,
    val soft: Color,
    val softHover: Color,
    val elevated: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val primarySolid: Color,
    val primaryInk: Color,
    val accent: Color,
    val accentText: Color,
    val accentSoft: Color,
    val borderSubtle: Color,
    val borderDefault: Color,
    val borderStrong: Color,
    val statusSuccess: Color,
    val statusSuccessInk: Color,
    val statusSuccessSoft: Color,
    val statusInfo: Color,
    val statusInfoInk: Color,
    val statusInfoSoft: Color,
    val statusWarning: Color,
    val statusWarningInk: Color,
    val statusWarningSoft: Color,
    val statusDanger: Color,
    val statusDangerInk: Color,
    val statusDangerSoft: Color,
    val capsuleBackground: Color,
    val capsuleBorder: Color,
    val capsuleText: Color,
    val capsuleWarm: Color,
    val capsuleWarmInk: Color,
    val capsuleStopBg: Color,
    val capsuleStopFg: Color,
)

object NekoColorTokens {
    val MiuixBlue = Color(0xFF3482FF)
    val MiuixDarkBlue = Color(0xFF277AF7)
    val PastelSuccess = Color(0xFF8AC3A2)
    val PastelInfo = Color(0xFF78C8FA)
    val PastelWarning = Color(0xFFF9B98C)
    val PastelDanger = Color(0xFFF18A83)

    val Light = NekoColors(
        mode = NekoThemeMode.Light,
        canvas = Color(0xFFF7F7F7),
        surface = Color(0xFFFFFFFF),
        soft = Color(0xFFF0F0F0),
        softHover = Color(0xFFE6E6E6),
        elevated = Color(0xFFFFFFFF),
        textPrimary = Color(0xFF000000),
        textSecondary = Color(0x99000000),
        textTertiary = Color(0x66000000),
        primarySolid = MiuixBlue,
        primaryInk = Color.White,
        accent = MiuixBlue,
        accentText = MiuixBlue,
        accentSoft = Color(0xFFEAF2FF),
        borderSubtle = Color(0x14000000),
        borderDefault = Color(0x22000000),
        borderStrong = Color(0x3D000000),
        statusSuccess = PastelSuccess,
        statusSuccessInk = Color(0xFF2F6F4D),
        statusSuccessSoft = Color(0x388AC3A2),
        statusInfo = PastelInfo,
        statusInfoInk = Color(0xFF1E6B9C),
        statusInfoSoft = Color(0x3878C8FA),
        statusWarning = PastelWarning,
        statusWarningInk = Color(0xFFA85C26),
        statusWarningSoft = Color(0x42F9B98C),
        statusDanger = PastelDanger,
        statusDangerInk = Color(0xFFA83C35),
        statusDangerSoft = Color(0x38F18A83),
        capsuleBackground = Color(0xFF141418),
        capsuleBorder = Color.Transparent,
        capsuleText = Color(0xFFF4F4F6),
        capsuleWarm = PastelWarning,
        capsuleWarmInk = Color(0xFF1A120C),
        capsuleStopBg = Color(0x2EF18A83),
        capsuleStopFg = Color(0xFFF16A63),
    )

    val Dark = NekoColors(
        mode = NekoThemeMode.Dark,
        canvas = Color(0xFF000000),
        surface = Color(0xFF161618),
        soft = Color(0xFF222226),
        softHover = Color(0xFF2C2C32),
        elevated = Color(0xFF1E1E22),
        textPrimary = Color(0xFFF2F2F4),
        textSecondary = Color(0xFF9A9AA2),
        textTertiary = Color(0xFF66666E),
        primarySolid = MiuixDarkBlue,
        primaryInk = Color.White,
        accent = MiuixDarkBlue,
        accentText = Color(0xFF4788FF),
        accentSoft = Color(0xFF2B3B54),
        borderSubtle = Color(0x11FFFFFF),
        borderDefault = Color(0x1CFFFFFF),
        borderStrong = Color(0x47FFFFFF),
        statusSuccess = PastelSuccess,
        statusSuccessInk = PastelSuccess,
        statusSuccessSoft = Color(0x298AC3A2),
        statusInfo = PastelInfo,
        statusInfoInk = PastelInfo,
        statusInfoSoft = Color(0x2978C8FA),
        statusWarning = PastelWarning,
        statusWarningInk = PastelWarning,
        statusWarningSoft = Color(0x29F9B98C),
        statusDanger = PastelDanger,
        statusDangerInk = PastelDanger,
        statusDangerSoft = Color(0x29F18A83),
        capsuleBackground = Color(0xFF0A0A0D),
        capsuleBorder = Color.Transparent,
        capsuleText = Color(0xFFF4F4F6),
        capsuleWarm = PastelWarning,
        capsuleWarmInk = Color(0xFF1A120C),
        capsuleStopBg = Color(0x2EF18A83),
        capsuleStopFg = Color(0xFFF16A63),
    )

    val Oscurange = NekoColors(
        mode = NekoThemeMode.Oscurange,
        canvas = Color(0xFF000000),
        surface = Color(0xFF131317),
        soft = Color(0xFF1F1F25),
        softHover = Color(0xFF282830),
        elevated = Color(0xFF1A1A20),
        textPrimary = Color(0xFFECECEF),
        textSecondary = Color(0xFF9297A0),
        textTertiary = Color(0xFF606670),
        primarySolid = PastelWarning,
        primaryInk = Color(0xFF0B0B0F),
        accent = PastelWarning,
        accentText = PastelWarning,
        accentSoft = Color(0x26F9B98C),
        borderSubtle = Color(0x11FFFFFF),
        borderDefault = Color(0x1CFFFFFF),
        borderStrong = Color(0x47FFFFFF),
        statusSuccess = PastelSuccess,
        statusSuccessInk = PastelSuccess,
        statusSuccessSoft = Color(0x298AC3A2),
        statusInfo = PastelInfo,
        statusInfoInk = PastelInfo,
        statusInfoSoft = Color(0x2978C8FA),
        statusWarning = PastelWarning,
        statusWarningInk = PastelWarning,
        statusWarningSoft = Color(0x29F9B98C),
        statusDanger = PastelDanger,
        statusDangerInk = PastelDanger,
        statusDangerSoft = Color(0x29F18A83),
        capsuleBackground = Color(0xFF0A0A0D),
        capsuleBorder = Color.Transparent,
        capsuleText = Color(0xFFF4F4F6),
        capsuleWarm = PastelWarning,
        capsuleWarmInk = Color(0xFF0B0B0F),
        capsuleStopBg = Color(0x2EF18A83),
        capsuleStopFg = Color(0xFFF16A63),
    )

    fun forMode(mode: NekoThemeMode, systemDark: Boolean = true): NekoColors = when (mode) {
        NekoThemeMode.Light -> Light
        NekoThemeMode.Dark -> Dark
        NekoThemeMode.Oscurange -> Oscurange
        NekoThemeMode.System -> if (systemDark) Dark else Light
    }

    fun toMiuixColors(mode: NekoThemeMode, systemDark: Boolean = true): Colors = when (mode) {
        NekoThemeMode.Light -> lightColorScheme()
        NekoThemeMode.Dark -> darkColorScheme(
            surface = Dark.canvas,
            background = Dark.surface,
            surfaceVariant = Dark.surface,
            surfaceContainer = Dark.surface,
            surfaceContainerHigh = Dark.elevated,
            surfaceContainerHighest = Dark.soft,
        )
        NekoThemeMode.Oscurange -> darkColorScheme(
            primary = Oscurange.primarySolid,
            onPrimary = Oscurange.primaryInk,
            primaryVariant = Color(0xFFFBC7A3),
            onPrimaryVariant = Oscurange.primaryInk,
            primaryContainer = Oscurange.primarySolid,
            onPrimaryContainer = Oscurange.primaryInk,
            disabledPrimary = Color(0xFF4A382B),
            disabledOnPrimary = Color(0xFF8F7B6C),
            disabledPrimaryButton = Color(0xFF332922),
            disabledOnPrimaryButton = Color(0xFF8A776A),
            disabledPrimarySlider = Color(0xFF5A4436),
            secondary = Oscurange.soft,
            onSecondary = Oscurange.textPrimary,
            secondaryVariant = Oscurange.softHover,
            onSecondaryVariant = Oscurange.textPrimary,
            secondaryContainer = Oscurange.soft,
            onSecondaryContainer = Oscurange.textSecondary,
            secondaryContainerVariant = Oscurange.softHover,
            onSecondaryContainerVariant = Oscurange.textSecondary,
            tertiaryContainer = Oscurange.accentSoft,
            onTertiaryContainer = Oscurange.accentText,
            background = Oscurange.surface,
            onBackground = Oscurange.textPrimary,
            onBackgroundVariant = Oscurange.textSecondary,
            surface = Oscurange.canvas,
            onSurface = Oscurange.textPrimary,
            surfaceVariant = Oscurange.surface,
            onSurfaceSecondary = Oscurange.textSecondary,
            onSurfaceVariantSummary = Oscurange.textSecondary,
            onSurfaceVariantActions = Oscurange.textTertiary,
            surfaceContainer = Oscurange.surface,
            onSurfaceContainer = Oscurange.textPrimary,
            onSurfaceContainerVariant = Oscurange.textSecondary,
            surfaceContainerHigh = Oscurange.elevated,
            onSurfaceContainerHigh = Oscurange.textSecondary,
            surfaceContainerHighest = Oscurange.soft,
            onSurfaceContainerHighest = Oscurange.textPrimary,
            outline = Oscurange.borderDefault,
            dividerLine = Oscurange.borderSubtle,
            error = Oscurange.statusDanger,
            onError = Color(0xFF1A0D0C),
            errorContainer = Oscurange.statusDangerSoft,
            onErrorContainer = Oscurange.statusDanger,
            sliderBackground = Oscurange.soft,
            sliderKeyPoint = Color(0xFF4A4A54),
            sliderKeyPointForeground = Color(0x660B0B0F),
        )
        NekoThemeMode.System -> if (systemDark) toMiuixColors(NekoThemeMode.Dark, true) else toMiuixColors(NekoThemeMode.Light, false)
    }
}

val LocalNekoColors = staticCompositionLocalOf { NekoColorTokens.Oscurange }
