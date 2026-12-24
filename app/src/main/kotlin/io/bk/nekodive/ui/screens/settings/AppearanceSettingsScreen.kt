// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.bk.nekodive.R
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import io.bk.nekodive.ui.kit.glass.currentNekoGlassOverlayBackdrop
import io.bk.nekodive.ui.kit.layout.NekoScaffoldPage
import io.bk.nekodive.ui.kit.theme.AppearanceSettings
import io.bk.nekodive.ui.kit.theme.NekoAccentColor
import io.bk.nekodive.ui.kit.theme.NekoPaletteStyle
import io.bk.nekodive.ui.kit.theme.NekoThemeMode
import io.bk.nekodive.ui.kit.theme.normalizeDensityScale
import io.bk.nekodive.ui.kit.theme.rememberPreviewColors
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

private const val MIN_DENSITY_PERCENT = 80f
private const val MAX_DENSITY_PERCENT = 110f
private val DENSITY_KEY_POINTS = listOf(80f, 90f, 100f, 110f)

private val PALETTE_STYLE_LABEL_RES = listOf(
    R.string.st_palette_tonal_spot,
    R.string.st_palette_neutral,
    R.string.st_palette_vibrant,
    R.string.st_palette_expressive,
    R.string.st_palette_rainbow,
    R.string.st_palette_fruit_salad,
    R.string.st_palette_monochrome,
    R.string.st_palette_fidelity,
    R.string.st_palette_content,
    R.string.st_palette_cmf,
)

private val ACCENT_COLOR_LABEL_RES = listOf(
    R.string.st_accent_follow_system,
    R.string.st_accent_blue,
    R.string.st_accent_purple,
    R.string.st_accent_pink,
    R.string.st_accent_red,
    R.string.st_accent_orange,
    R.string.st_accent_yellow,
    R.string.st_accent_green,
    R.string.st_accent_cyan,
)

private val DigitsOnlyTransformation = InputTransformation {
    if (!asCharSequence().all { it.isDigit() }) revertAllChanges()
}

@Composable
fun AppearanceSettingsScreen(
    appearance: AppearanceSettings,
    onUpdate: ((AppearanceSettings) -> AppearanceSettings) -> Unit,
    onBack: () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val blurSupported = isRuntimeShaderSupported()
    val useProgressiveBlur = appearance.progressiveBlurEnabled && blurSupported

    var densityPercentDraft by remember {
        mutableFloatStateOf((appearance.densityScale * 100f).roundToInt().toFloat())
    }
    var showDensityDialog by remember { mutableStateOf(false) }
    val densityTextState = rememberTextFieldState()

    LaunchedEffect(appearance.densityScale) {
        densityPercentDraft = (appearance.densityScale * 100f).roundToInt().toFloat()
    }

    fun commitDensityPercent(percent: Float) {
        val clamped = percent.roundToInt().coerceIn(
            MIN_DENSITY_PERCENT.roundToInt(),
            MAX_DENSITY_PERCENT.roundToInt(),
        )
        val normalized = normalizeDensityScale(clamped / 100f)
        densityPercentDraft = (normalized * 100f).roundToInt().toFloat()
        onUpdate { it.copy(densityScale = normalized) }
    }

    val isOscurange = appearance.themeMode == NekoThemeMode.Oscurange
    val effectiveMonet = appearance.monetEnabled && !isOscurange
    val paletteStyles = NekoPaletteStyle.entries
    val accentColors = NekoAccentColor.entries
    val paletteStyleLabels = PALETTE_STYLE_LABEL_RES.map { stringResource(it) }
    val accentColorLabels = ACCENT_COLOR_LABEL_RES.map { stringResource(it) }

    NekoScaffoldPage(
        title = stringResource(R.string.st_item_appearance),
        onBack = onBack,
        overlay = { backdrop ->
            GlassDialog(
                show = showDensityDialog,
                backdrop = backdrop,
                title = stringResource(R.string.st_appearance_ui_scale),
                summary = stringResource(R.string.st_appearance_ui_scale_range),
                onDismissRequest = { showDensityDialog = false },
            ) {
                GlassTextField(
                    state = densityTextState,
                    modifier = Modifier.fillMaxWidth(),
                    inputTransformation = DigitsOnlyTransformation.maxLengthReject(3),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    trailingIcon = {
                        Text(
                            text = "%",
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    },
                )
                Spacer(Modifier.height(12.dp))
                NekoGlassDialogActions(
                    cancelText = stringResource(R.string.st_cancel),
                    confirmText = stringResource(R.string.st_confirm),
                    onCancel = { showDensityDialog = false },
                    onConfirm = {
                        val value = densityTextState.text.toString().toIntOrNull()?.toFloat()
                            ?: densityPercentDraft
                        commitDensityPercent(value)
                        showDensityDialog = false
                    },
                )
            }
        },
    ) {
        item(key = "theme_preview_row") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val lightSelected = appearance.themeMode == NekoThemeMode.Light ||
                    (appearance.themeMode == NekoThemeMode.System && !systemDark)
                val darkSelected = appearance.themeMode == NekoThemeMode.Dark ||
                    (appearance.themeMode == NekoThemeMode.System && systemDark)

                ThemePreviewCard(
                    title = stringResource(R.string.st_appearance_theme_light),
                    colors = rememberPreviewColors(appearance, NekoThemeMode.Light),
                    selected = lightSelected,
                    onClick = { onUpdate { it.copy(themeMode = NekoThemeMode.Light) } },
                    modifier = Modifier.weight(1f),
                )
                ThemePreviewCard(
                    title = stringResource(R.string.st_appearance_theme_dark),
                    colors = rememberPreviewColors(appearance, NekoThemeMode.Dark),
                    selected = darkSelected,
                    onClick = { onUpdate { it.copy(themeMode = NekoThemeMode.Dark) } },
                    modifier = Modifier.weight(1f),
                )
                ThemePreviewCard(
                    title = "Oscurange",
                    colors = rememberPreviewColors(
                        appearance.copy(monetEnabled = false),
                        NekoThemeMode.Oscurange,
                    ),
                    selected = isOscurange,
                    onClick = {
                        onUpdate {
                            it.copy(
                                themeMode = NekoThemeMode.Oscurange,
                                monetEnabled = false,
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item(key = "appearance_color_card") {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = stringResource(R.string.st_appearance_follow_system),
                    checked = appearance.themeMode == NekoThemeMode.System,
                    onCheckedChange = { followSystem ->
                        val next = when {
                            followSystem -> NekoThemeMode.System
                            systemDark -> NekoThemeMode.Dark
                            else -> NekoThemeMode.Light
                        }
                        onUpdate { it.copy(themeMode = next) }
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.st_appearance_monet),
                    summary = if (isOscurange) stringResource(R.string.st_appearance_monet_unsupported) else null,
                    checked = effectiveMonet,
                    enabled = !isOscurange,
                    onCheckedChange = { enabled ->
                        onUpdate { it.copy(monetEnabled = enabled) }
                    },
                )
                AnimatedVisibility(
                    visible = effectiveMonet,
                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                ) {
                    Column {
                        GlassDropdownPreference(
                            title = stringResource(R.string.st_appearance_palette_style),
                            items = paletteStyleLabels,
                            selectedIndex = appearance.paletteStyle.ordinal,
                            backdrop = currentNekoGlassOverlayBackdrop(),
                            onSelectedIndexChange = { index ->
                                paletteStyles.getOrNull(index)?.let { style ->
                                    onUpdate { it.copy(paletteStyle = style) }
                                }
                            },
                        )
                        GlassDropdownPreference(
                            title = stringResource(R.string.st_appearance_accent_color),
                            items = accentColorLabels,
                            selectedIndex = appearance.accentColor.ordinal,
                            backdrop = currentNekoGlassOverlayBackdrop(),
                            onSelectedIndexChange = { index ->
                                accentColors.getOrNull(index)?.let { accent ->
                                    onUpdate { it.copy(accentColor = accent) }
                                }
                            },
                        )
                        SwitchPreference(
                            title = stringResource(R.string.st_appearance_pure_black),
                            checked = appearance.pureBlackEnabled,
                            onCheckedChange = { enabled ->
                                onUpdate { it.copy(pureBlackEnabled = enabled) }
                            },
                        )
                    }
                }
            }
        }

        item(key = "appearance_interface_card") {
            SmallTitle(text = stringResource(R.string.st_appearance_group_interface))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.st_appearance_ui_scale),
                    endActions = {
                        Text(
                            text = "${densityPercentDraft.roundToInt()}%",
                            fontSize = MiuixTheme.textStyles.body2.fontSize,
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    },
                    bottomAction = {
                        // Update draft only during drag; commit on release to avoid global density churn.
                        Slider(
                            value = densityPercentDraft.coerceIn(
                                MIN_DENSITY_PERCENT,
                                MAX_DENSITY_PERCENT,
                            ),
                            onValueChange = { densityPercentDraft = it },
                            modifier = Modifier.fillMaxWidth(),
                            valueRange = MIN_DENSITY_PERCENT..MAX_DENSITY_PERCENT,
                            onValueChangeFinished = { commitDensityPercent(densityPercentDraft) },
                            showKeyPoints = true,
                            keyPoints = DENSITY_KEY_POINTS,
                            magnetThreshold = 0.01f,
                            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                        )
                    },
                    onClick = {
                        densityTextState.setTextAndPlaceCursorAtEnd(
                            densityPercentDraft.roundToInt().toString(),
                        )
                        showDensityDialog = true
                    },
                    holdDownState = showDensityDialog,
                )
                SwitchPreference(
                    title = stringResource(R.string.st_appearance_progressive_blur),
                    checked = useProgressiveBlur,
                    enabled = blurSupported,
                    onCheckedChange = { enabled ->
                        onUpdate { it.copy(progressiveBlurEnabled = enabled) }
                    },
                )
            }
        }
    }
}

@Composable
private fun ThemePreviewCard(
    title: String,
    colors: Colors,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MiuixTheme.colorScheme.primary
    val borderColor by animateColorAsState(
        targetValue = if (selected) accent else Color.Transparent,
        animationSpec = tween(durationMillis = 180),
        label = "previewBorder",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) accent else MiuixTheme.colorScheme.onSurfaceSecondary,
        animationSpec = tween(durationMillis = 180),
        label = "previewLabel",
    )

    Card(
        modifier = modifier.semantics(mergeDescendants = true) {
            role = Role.RadioButton
            this.selected = selected
        },
        cornerRadius = 22.dp,
        insideMargin = PaddingValues(vertical = 6.dp),
        colors = CardDefaults.defaultColors(color = Color.Transparent),
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .squircleBorder(
                    width = 2.5.dp,
                    color = borderColor,
                    cornerRadius = 22.dp,
                )
                .padding(5.dp),
        ) {
            ThemeMockupCanvas(colors = colors)
        }
        Text(
            text = title,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            color = labelColor,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

@Composable
private fun ThemeMockupCanvas(
    colors: Colors,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(0.92f)
            .squircleClip(17.dp),
    ) {
        val w = size.width
        val h = size.height
        val pad = w * 0.11f
        val innerW = w - pad * 2f

        drawRect(color = colors.surface)

        drawRoundRect(
            color = colors.primary,
            topLeft = Offset(pad, h * 0.14f),
            size = Size(innerW * 0.42f, h * 0.08f),
            cornerRadius = CornerRadius(h * 0.04f),
        )

        val card1Top = h * 0.30f
        val cardH = h * 0.24f
        drawRoundRect(
            color = colors.surfaceContainer,
            topLeft = Offset(pad, card1Top),
            size = Size(innerW, cardH),
            cornerRadius = CornerRadius(w * 0.10f),
        )
        drawRoundRect(
            color = colors.onSurface.copy(alpha = 0.28f),
            topLeft = Offset(pad + innerW * 0.12f, card1Top + cardH * 0.30f),
            size = Size(innerW * 0.56f, cardH * 0.16f),
            cornerRadius = CornerRadius(cardH * 0.08f),
        )
        drawRoundRect(
            color = colors.onSurface.copy(alpha = 0.16f),
            topLeft = Offset(pad + innerW * 0.12f, card1Top + cardH * 0.60f),
            size = Size(innerW * 0.36f, cardH * 0.14f),
            cornerRadius = CornerRadius(cardH * 0.07f),
        )

        val card2Top = h * 0.62f
        drawRoundRect(
            color = colors.surfaceContainerHigh,
            topLeft = Offset(pad, card2Top),
            size = Size(innerW, cardH),
            cornerRadius = CornerRadius(w * 0.10f),
        )
        drawRoundRect(
            color = colors.primary.copy(alpha = 0.85f),
            topLeft = Offset(pad + innerW * 0.12f, card2Top + cardH * 0.32f),
            size = Size(innerW * 0.34f, cardH * 0.18f),
            cornerRadius = CornerRadius(cardH * 0.09f),
        )
        drawRoundRect(
            color = colors.onSurface.copy(alpha = 0.20f),
            topLeft = Offset(pad + innerW * 0.12f, card2Top + cardH * 0.62f),
            size = Size(innerW * 0.62f, cardH * 0.14f),
            cornerRadius = CornerRadius(cardH * 0.07f),
        )
    }
}
