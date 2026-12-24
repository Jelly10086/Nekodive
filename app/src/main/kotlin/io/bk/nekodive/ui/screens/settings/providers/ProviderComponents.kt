// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings.providers

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.bk.nekodive.R
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.bk.nekodive.data.provider.ProviderBrand
import io.bk.nekodive.data.provider.ProviderBrands
import io.bk.nekodive.data.provider.ProviderSetting
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Router
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ProviderSection(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier) {
        if (title != null) SmallTitle(text = title)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 12.dp),
        ) {
            content()
        }
    }
}

@DrawableRes
internal fun providerLogoRes(brand: ProviderBrand): Int? = when (brand) {
    ProviderBrand.OPENAI -> R.drawable.provider_logo_openai
    ProviderBrand.ANTHROPIC -> R.drawable.provider_logo_anthropic
    ProviderBrand.GEMINI -> R.drawable.provider_logo_gemini
    ProviderBrand.XAI -> R.drawable.provider_logo_xai
    ProviderBrand.DEEPSEEK -> R.drawable.provider_logo_deepseek
    ProviderBrand.BAILIAN -> R.drawable.provider_logo_bailian
    ProviderBrand.VOLCENGINE -> R.drawable.provider_logo_volcengine
    ProviderBrand.ZHIPU -> R.drawable.provider_logo_zhipu
    ProviderBrand.HUNYUAN -> R.drawable.provider_logo_hunyuan
    ProviderBrand.MOONSHOT -> R.drawable.provider_logo_moonshot
    ProviderBrand.MIMO -> R.drawable.provider_logo_mimo
    ProviderBrand.MINIMAX -> R.drawable.provider_logo_minimax
    ProviderBrand.STEPFUN -> R.drawable.provider_logo_stepfun
    ProviderBrand.SILICONFLOW -> R.drawable.provider_logo_siliconflow
    ProviderBrand.OPENROUTER -> R.drawable.provider_logo_openrouter
    ProviderBrand.MISTRAL -> R.drawable.provider_logo_mistral
    ProviderBrand.CUSTOM -> null
}

/** Shows the brand logo for recognized official providers and a neutral router icon for third-party gateways. */
@Composable
internal fun ProviderIcon(
    provider: ProviderSetting,
    modifier: Modifier = Modifier,
) {
    val logo = ProviderBrands.resolveExplicit(provider)?.let(::providerLogoRes)
    Box(
        modifier = modifier
            .padding(end = 12.dp)
            .size(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (logo != null) {
            Image(
                painter = painterResource(logo),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape),
            )
        } else {
            Icon(
                painter = rememberSymbolPainter(MiuixIcons.Symbol.Router),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        }
    }
}

internal enum class TagChipTone { Normal, Emphasized }

@Composable
internal fun TagChip(
    text: String,
    tone: TagChipTone = TagChipTone.Normal,
) {
    val scheme = MiuixTheme.colorScheme
    val (background, foreground) = when (tone) {
        TagChipTone.Normal -> scheme.secondaryContainer to scheme.onSurfaceVariantSummary
        TagChipTone.Emphasized -> scheme.tertiaryContainer to scheme.onTertiaryContainer
    }
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote2,
        fontWeight = if (tone == TagChipTone.Emphasized) FontWeight.Medium else FontWeight.Normal,
        color = foreground,
        maxLines = 1,
        modifier = Modifier
            .squircleSurface(color = background, cornerRadius = 6.dp)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Displays an operation result message, using the error color on failure. */
@Composable
internal fun StatusMessage(
    message: String,
    isError: Boolean,
    modifier: Modifier = Modifier,
) {
    Text(
        text = message,
        style = MiuixTheme.textStyles.footnote2,
        color = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
        modifier = modifier,
    )
}

internal fun formatTokenCount(value: Int): String = when {
    value >= 1_000_000 && value % 1_000_000 == 0 -> "${value / 1_000_000}M"
    value >= 1_000_000 -> String.format(java.util.Locale.ROOT, "%.1fM", value / 1_000_000f).replace(".0M", "M")
    value >= 1_000 -> "${value / 1_000}K"
    else -> value.toString()
}

private val DigitsOnly = InputTransformation {
    if (!asCharSequence().all(Char::isDigit)) revertAllChanges()
}

private val MaskedOutput = OutputTransformation {
    if (length > 0) replace(0, length, "•".repeat(length))
}

/**
 * Form input backed by [TextFieldState] that syncs external draft updates (such as resetting defaults) back to the field.
 */
@Composable
internal fun ProviderTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = 1,
    masked: Boolean = false,
    digitsOnly: Boolean = false,
    monospace: Boolean = false,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val state = remember { TextFieldState(value) }
    val latestValue by rememberUpdatedState(value)
    val latestOnChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != latestValue) latestOnChange(text)
        }
    }
    val lineLimits = if (maxLines <= 1) {
        TextFieldLineLimits.SingleLine
    } else {
        TextFieldLineLimits.MultiLine(minHeightInLines = minLines, maxHeightInLines = maxLines)
    }
    val keyboardOptions = when {
        digitsOnly -> KeyboardOptions(keyboardType = KeyboardType.Number)
        masked -> KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
        else -> KeyboardOptions.Default
    }
    TextField(
        state = state,
        label = label,
        enabled = enabled,
        lineLimits = lineLimits,
        cornerRadius = 12.dp,
        insideMargin = DpSize(14.dp, 10.dp),
        keyboardOptions = keyboardOptions,
        inputTransformation = if (digitsOnly) DigitsOnly else null,
        outputTransformation = if (masked) MaskedOutput else null,
        textStyle = if (monospace) {
            MiuixTheme.textStyles.main.copy(fontFamily = FontFamily.Monospace)
        } else {
            MiuixTheme.textStyles.main
        },
        trailingIcon = trailingIcon,
        modifier = modifier,
    )
}
