// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings.providers

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.bk.nekodive.R
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.provider.ProviderModel
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.model.ModelClient
import io.bk.nekodive.model.provider.ProviderUrls
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun filterModels(models: List<ProviderModel>, query: String): List<ProviderModel> {
    val tokens = query.trim().lowercase().split(Regex("\\s+")).filter(String::isNotEmpty)
    return models
        .sortedBy(ProviderModel::sortOrder)
        .filter { model ->
            val haystack = "${model.displayName} ${model.modelId}".lowercase()
            tokens.all { it in haystack }
        }
}

@Composable
internal fun ProviderModelsTab(
    provider: ProviderSetting,
    selectedModelId: String?,
    settingsRepository: SettingsRepository,
    modelClient: ModelClient,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    sidePadding: Dp,
    topPadding: Dp,
    pageBackdrop: Backdrop,
    onOpenModelEditor: (String?) -> Unit,
    onShowDialog: ((@Composable (top.yukonga.miuix.kmp.blur.Backdrop) -> Unit)?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fetching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var selectionMode by remember(provider.id) { mutableStateOf(false) }
    var checkedIds by remember(provider.id) { mutableStateOf(emptySet<String>()) }
    var query by remember(provider.id) { mutableStateOf("") }
    var pendingImport by remember(provider.id) { mutableStateOf<List<ProviderModel>?>(null) }
    val filtered = filterModels(provider.models, query)
    val protocolBase = provider.effectiveProtocol
    val listTitle = if (query.isBlank()) {
        stringResource(R.string.st_models_list_count, provider.models.size)
    } else {
        stringResource(R.string.st_models_match_count, filtered.size, provider.models.size)
    }

    BackHandler(enabled = selectionMode) { selectionMode = false }

    val onPull: () -> Unit = {
        scope.launch {
            fetching = true
            message = null
            try {
                val fetched = modelClient.fetchModels(provider)
                if (provider.authMode.isAccount) {
                    val result = settingsRepository.mergeRemoteModels(provider.id, fetched, adoptModelIds = null)
                    message = context.resources.getQuantityString(
                        R.plurals.st_models_synced_remote,
                        result.fetchedCount,
                        result.fetchedCount,
                    ) to false
                } else {
                    val existing = provider.models.mapTo(HashSet()) { it.modelId.lowercase() }
                    val candidates = fetched.filter { it.modelId.lowercase() !in existing }
                    if (candidates.isNotEmpty()) {
                        pendingImport = fetched
                    } else {
                        settingsRepository.mergeRemoteModels(provider.id, fetched, adoptModelIds = emptySet())
                        message = context.getString(
                            if (fetched.isEmpty()) R.string.st_models_remote_empty else R.string.st_models_up_to_date,
                        ) to false
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = context.getString(
                    R.string.st_failed_with_reason,
                    error.message ?: error.javaClass.simpleName,
                ) to true
            } finally {
                fetching = false
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ProviderLazyColumn(listState, scrollBehavior, sidePadding, topPadding) {
            item(key = "actions") {
                AnimatedVisibility(visible = !selectionMode) {
                    ProviderSection(title = stringResource(R.string.st_models_section_manage)) {
                        ArrowPreference(
                            title = stringResource(if (fetching) R.string.st_models_fetching else R.string.st_models_fetch),
                            summary = if (protocolBase.isVertexAi) {
                                stringResource(R.string.st_models_fetch_unsupported)
                            } else {
                                "GET ${modelsEndpoint(provider)}"
                            },
                            enabled = !fetching && !protocolBase.isVertexAi,
                            onClick = onPull,
                        )
                        ArrowPreference(
                            title = stringResource(R.string.st_models_add_manual),
                            enabled = !fetching,
                            onClick = { onOpenModelEditor(null) },
                        )
                        message?.let { (text, isError) ->
                            StatusMessage(
                                message = text,
                                isError = isError,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }

            item(key = "search") {
                InputField(
                    query = query,
                    onQueryChange = { query = it },
                    onSearch = {},
                    expanded = false,
                    onExpandedChange = {},
                    label = stringResource(R.string.st_models_search_label),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(top = 4.dp, bottom = 8.dp),
                )
            }

            if (filtered.isEmpty()) {
                item(key = "empty") {
                    ProviderSection(title = listTitle) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    if (provider.models.isEmpty()) R.string.st_models_empty else R.string.st_no_matches,
                                ),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            } else {
                item(key = "models") {
                    if (selectionMode) {
                        val visibleIds = filtered.mapTo(HashSet(), ProviderModel::id)
                        val allSelected = checkedIds.containsAll(visibleIds)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SmallTitle(
                                text = stringResource(R.string.st_models_selected_count, checkedIds.size),
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = stringResource(if (allSelected) R.string.st_deselect_all else R.string.st_select_all),
                                onClick = { checkedIds = if (allSelected) checkedIds - visibleIds else checkedIds + visibleIds },
                            )
                        }
                    } else {
                        SmallTitle(text = listTitle)
                    }
                    ProviderSection(title = null) {
                        filtered.forEach { model ->
                            ModelRow(
                                model = model,
                                protocolBadge = provider.protocolFor(model)
                                    .takeIf { provider.supportsModelProtocolOverride && it != protocolBase }
                                    ?.shortLabel,
                                isCurrent = model.id == selectedModelId,
                                enabled = !fetching,
                                selectionMode = selectionMode,
                                checked = model.id in checkedIds,
                                onToggleChecked = {
                                    checkedIds = if (model.id in checkedIds) checkedIds - model.id else checkedIds + model.id
                                },
                                onEnterSelection = {
                                    selectionMode = true
                                    checkedIds = setOf(model.id)
                                },
                                onEdit = { onOpenModelEditor(model.id) },
                                onSetCurrent = {
                                    if (provider.isEnabled && model.isEnabled) {
                                        settingsRepository.selectModel(provider.id, model.id)
                                    } else {
                                        message = context.getString(R.string.st_models_enable_first) to true
                                    }
                                },
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(if (selectionMode) 88.dp else 0.dp))
                }
            }
        }

        AnimatedVisibility(
            visible = selectionMode,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            GlassFloatingToolbar(
                backdrop = pageBackdrop,
                outSidePadding = PaddingValues(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 20.dp + navBottom),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(text = stringResource(R.string.st_cancel), onClick = { selectionMode = false })
                    TextButton(
                        text = if (checkedIds.isEmpty()) {
                            stringResource(R.string.st_delete)
                        } else {
                            stringResource(R.string.st_models_delete_count, checkedIds.size)
                        },
                        enabled = checkedIds.isNotEmpty(),
                        colors = ButtonDefaults.textButtonColorsPrimary(
                            color = MiuixTheme.colorScheme.error,
                            textColor = MiuixTheme.colorScheme.onError,
                        ),
                        onClick = {
                            val ids = checkedIds
                            onShowDialog { backdrop ->
                                var show by remember { mutableStateOf(true) }
                                GlassDialog(
                                    show = show,
                                    backdrop = backdrop,
                                    title = stringResource(R.string.st_model_delete_title),
                                    summary = pluralStringResource(
                                        R.plurals.st_models_delete_batch_summary,
                                        ids.size,
                                        ids.size,
                                    ),
                                    onDismissRequest = { show = false },
                                    onDismissFinished = { onShowDialog(null) },
                                ) {
                                    NekoGlassDialogActions(
                                        cancelText = stringResource(R.string.st_cancel),
                                        confirmText = stringResource(R.string.st_delete),
                                        destructive = true,
                                        onCancel = { show = false },
                                        onConfirm = {
                                            show = false
                                            settingsRepository.deleteModels(provider.id, ids)
                                            message = context.resources.getQuantityString(
                                                R.plurals.st_models_deleted_count,
                                                ids.size,
                                                ids.size,
                                            ) to false
                                            selectionMode = false
                                        },
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    RemoteModelImportSheet(
        fetched = pendingImport,
        existingModelIds = provider.models.mapTo(HashSet()) { it.modelId.lowercase() },
        backdrop = pageBackdrop,
        onDismiss = { pendingImport = null },
        onConfirm = { fetched, adopted ->
            pendingImport = null
            val result = settingsRepository.mergeRemoteModels(provider.id, fetched, adopted)
            message = (if (adopted.isEmpty()) {
                context.getString(R.string.st_models_up_to_date)
            } else {
                context.resources.getQuantityString(
                    R.plurals.st_models_added_count,
                    result.addedCount,
                    result.addedCount,
                )
            }) to false
        },
    )
}

private fun modelsEndpoint(provider: ProviderSetting): String {
    val base = provider.effectiveBaseUrl
    return when {
        provider.accountProfile != null -> ProviderUrls.openAiModelsUrl(base)
        provider.protocol.isAnthropic -> ProviderUrls.anthropicModelsUrl(base)
        provider.protocol.isGemini -> ProviderUrls.geminiModelsUrl(base).substringBefore('?')
        else -> ProviderUrls.openAiModelsUrl(base)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModelRow(
    model: ProviderModel,
    protocolBadge: String?,
    isCurrent: Boolean,
    enabled: Boolean,
    selectionMode: Boolean,
    checked: Boolean,
    onToggleChecked: () -> Unit,
    onEnterSelection: () -> Unit,
    onEdit: () -> Unit,
    onSetCurrent: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                enabled = enabled,
                onClick = if (selectionMode) onToggleChecked else onSetCurrent,
                onLongClick = { if (selectionMode) onToggleChecked() else onEnterSelection() },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = model.displayName,
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = when {
                    !model.isEnabled -> scheme.disabledOnSecondaryVariant
                    isCurrent && !selectionMode -> scheme.primary
                    else -> scheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = model.modelId,
                style = MiuixTheme.textStyles.body2,
                color = scheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 6.dp),
            ) {
                protocolBadge?.let { TagChip(text = it) }
                model.effectiveContextWindow?.let { TagChip(text = formatTokenCount(it)) }
                if (model.supportsReasoning) TagChip(text = stringResource(R.string.st_models_tag_thinking))
                if (!model.supportsVision) TagChip(text = stringResource(R.string.st_models_tag_text_only))
                if (!model.isEnabled) TagChip(text = stringResource(R.string.st_disabled_tag))
                if (isCurrent) TagChip(text = stringResource(R.string.st_current_tag), tone = TagChipTone.Emphasized)
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (selectionMode) {
            Checkbox(
                state = ToggleableState(checked),
                onClick = onToggleChecked,
                enabled = enabled,
            )
        } else {
            IconButton(onClick = onEdit, enabled = enabled) {
                Icon(
                    painter = rememberSymbolPainter(MiuixIcons.Symbol.Tune),
                    contentDescription = stringResource(R.string.st_models_edit_desc),
                    modifier = Modifier.size(22.dp),
                    tint = scheme.onSurfaceVariantActions,
                )
            }
        }
    }
}
