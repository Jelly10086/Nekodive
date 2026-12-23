// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.screens.settings.providers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.bk.nekodive.data.provider.ProviderModel
import io.bk.nekodive.ui.kit.theme.LocalAppearanceSettings
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 拉取到新模型时让用户挑选需要加入的模型；已存在的模型只刷新元数据。 */
@Composable
internal fun RemoteModelImportSheet(
    fetched: List<ProviderModel>?,
    existingModelIds: Set<String>,
    backdrop: Backdrop,
    onDismiss: () -> Unit,
    onConfirm: (fetched: List<ProviderModel>, adoptedModelIds: Set<String>) -> Unit,
) {
    var shown by remember { mutableStateOf(fetched) }
    if (fetched != null) shown = fetched
    val progressiveBlur = isRuntimeShaderSupported() && LocalAppearanceSettings.current.progressiveBlurEnabled
    GlassBottomSheet(
        show = fetched != null,
        backdrop = backdrop,
        progressiveBlur = progressiveBlur,
        title = "添加模型",
        onDismissRequest = onDismiss,
        onDismissFinished = { if (fetched == null) shown = null },
        insideMargin = DpSize(0.dp, 0.dp),
    ) { contentPadding ->
        shown?.let { current ->
            key(current) {
                ImportContent(
                    fetched = current,
                    candidates = current.filter { it.modelId.lowercase() !in existingModelIds },
                    contentPadding = contentPadding,
                    onConfirm = { onConfirm(current, it) },
                )
            }
        }
    }
}

@Composable
private fun ImportContent(
    fetched: List<ProviderModel>,
    candidates: List<ProviderModel>,
    contentPadding: PaddingValues,
    onConfirm: (Set<String>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val visible = filterModels(candidates, query)
    val allVisibleSelected = visible.isNotEmpty() && visible.all { it.modelId in selected }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.72f).dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .padding(
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding(),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "新增 ${candidates.size} / 共 ${fetched.size}",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = if (allVisibleSelected) "全不选" else "全选",
                enabled = visible.isNotEmpty(),
                onClick = {
                    val ids = visible.mapTo(HashSet(), ProviderModel::modelId)
                    selected = if (allVisibleSelected) selected - ids else selected + ids
                },
            )
        }
        InputField(
            query = query,
            onQueryChange = { query = it },
            onSearch = {},
            expanded = false,
            onExpandedChange = {},
            label = "搜索模型",
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
            if (visible.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = "无匹配结果",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
            items(visible, key = { it.modelId }) { model ->
                val checked = model.modelId in selected
                val toggle = { selected = if (checked) selected - model.modelId else selected + model.modelId }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = toggle)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = model.displayName,
                            style = MiuixTheme.textStyles.body1,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (model.displayName != model.modelId) {
                            Text(
                                text = model.modelId,
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Checkbox(state = ToggleableState(checked), onClick = toggle)
                }
            }
        }
        TextButton(
            text = if (selected.isEmpty()) "仅更新元数据" else "添加 ${selected.size} 个模型",
            colors = ButtonDefaults.textButtonColorsPrimary(),
            onClick = { onConfirm(selected) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
        )
    }
}
