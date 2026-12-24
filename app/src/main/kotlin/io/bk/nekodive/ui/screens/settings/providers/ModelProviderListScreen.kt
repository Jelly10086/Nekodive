// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings.providers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.bk.nekodive.R
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.model.auth.ProviderCredentials
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import io.bk.nekodive.ui.kit.layout.NekoScaffoldPage
import io.bk.nekodive.ui.kit.layout.NekoTopBarActionButton
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.CollapseList
import top.yukonga.miuix.kmp.icon.symbol.ExpandList
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val ReorderEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private fun <T> reorderMotion() = tween<T>(280, easing = ReorderEasing)

@Composable
fun ModelProviderListScreen(
    settings: AppSettings,
    settingsRepository: SettingsRepository,
    credentials: ProviderCredentials,
    onOpenProvider: (String) -> Unit,
    onCreateProvider: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val providers = settings.providers
    var searchQuery by remember { mutableStateOf("") }
    var showDisabled by rememberSaveable { mutableStateOf(false) }
    var reordering by remember { mutableStateOf(false) }
    var orderedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingDelete by remember { mutableStateOf<ProviderSetting?>(null) }

    val enabledProviders = providers.filter(ProviderSetting::isEnabled)
    val disabledProviders = providers.filterNot(ProviderSetting::isEnabled)
    val query = searchQuery.trim()
    val isSearching = query.isNotEmpty()
    val filtered = if (isSearching) {
        providers.filter { provider ->
            val protocol = provider.effectiveProtocol
            provider.name.contains(query, ignoreCase = true) ||
                provider.displayName(context).contains(query, ignoreCase = true) ||
                provider.baseUrl.contains(query, ignoreCase = true) ||
                protocol.displayName.contains(query, ignoreCase = true) ||
                protocol.shortLabel.contains(query, ignoreCase = true)
        }
    } else {
        emptyList()
    }
    val byId = providers.associateBy(ProviderSetting::id)
    val primary = when {
        reordering -> orderedIds.mapNotNull(byId::get)
        isSearching -> filtered
        else -> enabledProviders
    }
    val disabledExpanded = showDisabled || enabledProviders.isEmpty()

    fun enterReorder() {
        val target = if (enabledProviders.size > 1 && !showDisabled) enabledProviders else providers
        if (target.size > 1) {
            orderedIds = target.map(ProviderSetting::id)
            reordering = true
        }
    }

    fun move(from: Int, to: Int) {
        if (from !in orderedIds.indices || to !in orderedIds.indices) return
        val next = orderedIds.toMutableList().apply { add(to, removeAt(from)) }
        orderedIds = next
        settingsRepository.reorderProviders(next)
    }

    NekoScaffoldPage(
        title = stringResource(R.string.st_item_model_providers),
        onBack = { if (reordering) reordering = false else onBack() },
        actions = {
            if (providers.size > 1 && (reordering || !isSearching)) {
                NekoTopBarActionButton(
                    icon = if (reordering) MiuixIcons.Symbol.Ok else MiuixIcons.Symbol.Sort1,
                    contentDescription = stringResource(if (reordering) R.string.st_prov_done_reorder else R.string.st_prov_reorder),
                    onClick = { if (reordering) reordering = false else enterReorder() },
                )
            }
        },
        overlay = { backdrop ->
            val target = pendingDelete
            GlassDialog(
                show = target != null,
                backdrop = backdrop,
                title = stringResource(R.string.st_prov_remove_title),
                summary = stringResource(R.string.st_prov_remove_summary, target?.displayName(context).orEmpty()),
                onDismissRequest = { pendingDelete = null },
            ) {
                NekoGlassDialogActions(
                    cancelText = stringResource(R.string.st_cancel),
                    confirmText = stringResource(R.string.st_remove),
                    destructive = true,
                    onCancel = { pendingDelete = null },
                    onConfirm = {
                        target?.let {
                            settingsRepository.deleteProvider(it.id)
                            credentials.forget(it.id)
                        }
                        pendingDelete = null
                    },
                )
            }
        },
    ) {
        item(key = "header_controls") {
            AnimatedVisibility(
                visible = !reordering,
                enter = expandVertically(reorderMotion(), expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(reorderMotion(), shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    InputField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        onSearch = {},
                        expanded = false,
                        onExpandedChange = {},
                        label = stringResource(R.string.st_prov_search_label),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 4.dp),
                    )
                    ProviderSection(title = stringResource(R.string.st_prov_add_section)) {
                        ArrowPreference(
                            title = stringResource(R.string.st_prov_add_custom_title),
                            summary = stringResource(R.string.st_prov_add_custom_summary),
                            startAction = {
                                Icon(
                                    painter = rememberSymbolPainter(MiuixIcons.Symbol.Add),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .padding(end = 12.dp)
                                        .size(22.dp),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            },
                            onClick = onCreateProvider,
                        )
                    }
                }
            }
        }

        if (!reordering && primary.isEmpty() && (isSearching || providers.isEmpty())) {
            item(key = "list_empty") {
                ProviderSection(
                    title = stringResource(if (isSearching) R.string.st_prov_search_results else R.string.st_prov_configured),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(if (providers.isEmpty()) R.string.st_prov_empty else R.string.st_no_matches),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
            return@NekoScaffoldPage
        }

        if (primary.isNotEmpty()) {
            item(key = "primary_section") {
                val title = when {
                    reordering -> stringResource(R.string.st_prov_reorder_section)
                    isSearching -> stringResource(R.string.st_prov_search_results_count, primary.size)
                    else -> stringResource(R.string.st_prov_enabled_count, primary.size)
                }
                ProviderSection(title = title) {
                    primary.forEachIndexed { index, provider ->
                        ProviderRow(
                            provider = provider,
                            isSelected = provider.id == settings.selectedProviderId,
                            reordering = reordering,
                            canMoveUp = index > 0,
                            canMoveDown = index < primary.lastIndex,
                            onOpen = { onOpenProvider(provider.id) },
                            onDelete = if (provider.isBuiltIn) null else ({ pendingDelete = provider }),
                            onSelect = { settingsRepository.selectProvider(provider.id) },
                            onMoveUp = { move(index, index - 1) },
                            onMoveDown = { move(index, index + 1) },
                        )
                    }
                }
            }
        }

        if (!reordering && !isSearching && disabledProviders.isNotEmpty()) {
            item(key = "disabled_header") {
                CollapsibleHeader(
                    text = stringResource(R.string.st_prov_disabled_count, disabledProviders.size),
                    collapsible = enabledProviders.isNotEmpty(),
                    expanded = disabledExpanded,
                    onToggle = { showDisabled = !showDisabled },
                )
            }
            item(key = "disabled_section") {
                AnimatedVisibility(
                    visible = disabledExpanded,
                    enter = expandVertically(reorderMotion(), expandFrom = Alignment.Top) + fadeIn(),
                    exit = shrinkVertically(reorderMotion(), shrinkTowards = Alignment.Top) + fadeOut(),
                ) {
                    ProviderSection(title = null) {
                        disabledProviders.forEach { provider ->
                            ProviderRow(
                                provider = provider,
                                isSelected = false,
                                reordering = false,
                                canMoveUp = false,
                                canMoveDown = false,
                                onOpen = { onOpenProvider(provider.id) },
                                onDelete = if (provider.isBuiltIn) null else ({ pendingDelete = provider }),
                                onSelect = {},
                                onMoveUp = {},
                                onMoveDown = {},
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsibleHeader(
    text: String,
    collapsible: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -90f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "disabled_chevron",
    )
    val color = MiuixTheme.colorScheme.onBackgroundVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (collapsible) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onToggle,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 28.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, style = MiuixTheme.textStyles.subtitle, color = color)
        if (collapsible) {
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                painter = rememberSymbolPainter(MiuixIcons.Symbol.ExpandList),
                contentDescription = stringResource(if (expanded) R.string.st_collapse else R.string.st_expand),
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer { rotationZ = rotation },
                tint = color.copy(alpha = 0.85f),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProviderRow(
    provider: ProviderSetting,
    isSelected: Boolean,
    reordering: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onOpen: () -> Unit,
    onDelete: (() -> Unit)?,
    onSelect: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = MiuixTheme.colorScheme
    val protocol = provider.effectiveProtocol
    val modelCountLabel = pluralStringResource(R.plurals.st_prov_model_count, provider.models.size, provider.models.size)
    val multiProtocolLabel = stringResource(R.string.st_prov_multi_protocol)
    val disabledLabel = stringResource(R.string.st_disabled_tag)
    val subtitle = listOfNotNull(
        protocol.listLabel,
        modelCountLabel,
        multiProtocolLabel.takeIf { provider.hasModelProtocolOverrides },
        disabledLabel.takeIf { !provider.isEnabled },
    ).joinToString("  ")

    BasicComponent(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (reordering) Modifier else Modifier.combinedClickable(onClick = onOpen, onLongClick = onDelete))
            .graphicsLayer { alpha = if (provider.isEnabled) 1f else 0.6f },
        startAction = { ProviderIcon(provider) },
        endActions = {
            if (reordering) {
                IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.CollapseList),
                        contentDescription = stringResource(R.string.st_prov_move_up),
                        modifier = Modifier.size(20.dp),
                        tint = if (canMoveUp) scheme.onSurfaceVariantActions else scheme.disabledOnSecondaryVariant,
                    )
                }
                IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.ExpandList),
                        contentDescription = stringResource(R.string.st_prov_move_down),
                        modifier = Modifier.size(20.dp),
                        tint = if (canMoveDown) scheme.onSurfaceVariantActions else scheme.disabledOnSecondaryVariant,
                    )
                }
            } else {
                Checkbox(
                    state = ToggleableState(isSelected),
                    onClick = if (provider.isEnabled) onSelect else null,
                    enabled = provider.isEnabled,
                )
            }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = provider.displayName(context),
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = if (!reordering && isSelected) scheme.primary else scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!reordering && isSelected) {
                Spacer(modifier = Modifier.width(6.dp))
                TagChip(text = stringResource(R.string.st_current_tag), tone = TagChipTone.Emphasized)
            }
        }
        if (!reordering) {
            Text(
                text = provider.effectiveBaseUrl.ifBlank { stringResource(R.string.st_prov_no_base_url) },
                style = MiuixTheme.textStyles.body2,
                color = scheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            text = if (reordering) protocol.listLabel else subtitle,
            style = MiuixTheme.textStyles.footnote1,
            color = scheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = if (reordering) 2.dp else 4.dp),
        )
    }
}
