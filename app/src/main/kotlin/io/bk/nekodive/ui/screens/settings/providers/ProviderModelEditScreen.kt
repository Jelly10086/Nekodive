// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.screens.settings.providers

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.ModelOrigin
import io.bk.nekodive.data.provider.ProviderModel
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.model.provider.CustomBody
import io.bk.nekodive.model.provider.ProviderUrls
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import io.bk.nekodive.ui.kit.layout.NekoScaffoldPage
import io.bk.nekodive.ui.kit.layout.NekoTopBarActionButton
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun ProviderModelEditScreen(
    providerId: String,
    modelEntryId: String?,
    settings: AppSettings,
    settingsRepository: SettingsRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val provider = settings.providers.firstOrNull { it.id == providerId }
    val existing = modelEntryId?.let { id -> provider?.models?.firstOrNull { it.id == id } }
    if (provider == null || (modelEntryId != null && existing == null)) {
        LaunchedEffect(providerId, modelEntryId) { onBack() }
        return
    }
    val isNew = existing == null
    val initial = existing ?: remember {
        ProviderModel(id = "", modelId = "", displayName = "", origin = ModelOrigin.MANUAL)
    }
    val formKey = "${provider.id}:${initial.id}"
    val allowProtocolOverride = provider.supportsModelProtocolOverride

    var displayName by remember(formKey) { mutableStateOf(initial.displayName) }
    var modelId by remember(formKey) { mutableStateOf(initial.modelId) }
    var contextText by remember(formKey) { mutableStateOf(initial.effectiveContextWindow?.toString().orEmpty()) }
    var maxOutputText by remember(formKey) { mutableStateOf(initial.effectiveMaxOutputTokens?.toString().orEmpty()) }
    var enabled by remember(formKey) { mutableStateOf(initial.isEnabled) }
    var vision by remember(formKey) { mutableStateOf(initial.supportsVision) }
    var reasoningOverridden by remember(formKey) {
        mutableStateOf(initial.reasoningOverride != null || initial.reasoningEffortsOverride != null)
    }
    var reasoning by remember(formKey) { mutableStateOf(initial.supportsReasoning) }
    var efforts by remember(formKey) {
        mutableStateOf((initial.reasoningEffortsOverride ?: initial.reasoningEfforts).toSet())
    }
    var canDisable by remember(formKey) {
        mutableStateOf(initial.reasoningCanDisable || ReasoningEffort.OFF in (initial.reasoningEffortsOverride ?: emptyList()))
    }
    var protocolOverride by remember(formKey) { mutableStateOf(initial.protocolOverride) }
    var baseUrlOverride by remember(formKey) { mutableStateOf(initial.normalizedBaseUrlOverride.orEmpty()) }
    var bodyJson by remember(formKey) { mutableStateOf(CustomBody.format(initial.customBody)) }
    var bodyExpanded by remember(formKey) { mutableStateOf(initial.customBody.isNotEmpty()) }
    var showDelete by remember { mutableStateOf(false) }

    val contextValue = contextText.trim().takeIf(String::isNotEmpty)?.toIntOrNull()
    val contextError = if (contextText.isNotBlank() && (contextValue == null || contextValue <= 0)) "上下文长度必须是正整数" else null
    val maxOutputValue = maxOutputText.trim().takeIf(String::isNotEmpty)?.toIntOrNull()
    val maxOutputError = if (maxOutputText.isNotBlank() && (maxOutputValue == null || maxOutputValue <= 0)) "最大输出必须是正整数" else null
    val baseUrlError = if (baseUrlOverride.isNotBlank() && !ProviderUrls.isValidHttpBaseUrl(baseUrlOverride)) {
        "Base URL 必须是有效的 HTTP(S) 地址"
    } else {
        null
    }
    val bodyParsed = CustomBody.parse(bodyJson)
    val duplicate = provider.models.any { it.id != initial.id && it.modelId.equals(modelId.trim(), ignoreCase = true) }
    val canSave = displayName.isNotBlank() && modelId.isNotBlank() && !duplicate &&
        contextError == null && maxOutputError == null && baseUrlError == null &&
        bodyParsed is CustomBody.ParseResult.Valid

    fun resetReasoning() {
        reasoningOverridden = false
        reasoning = initial.reasoning == true
        efforts = initial.reasoningEfforts.toSet()
        canDisable = initial.reasoningCanDisable
    }

    fun buildModel(): ProviderModel = initial.copy(
        displayName = displayName.trim(),
        modelId = modelId.trim(),
        isEnabled = enabled,
        contextWindowOverride = contextValue?.takeUnless { it == initial.contextWindow },
        maxOutputTokensOverride = maxOutputValue?.takeUnless { it == initial.maxOutputTokens },
        visionOverride = vision.takeUnless { it == (initial.vision ?: true) },
        reasoningOverride = reasoning.takeIf { reasoningOverridden },
        reasoningEffortsOverride = if (reasoningOverridden && reasoning) {
            ReasoningEffort.CONFIGURABLE.filter { it in efforts } + listOfNotNull(ReasoningEffort.OFF.takeIf { canDisable })
        } else {
            null
        },
        protocolOverride = if (allowProtocolOverride) protocolOverride else initial.protocolOverride,
        baseUrlOverride = if (allowProtocolOverride) baseUrlOverride.trim().takeIf(String::isNotEmpty) else initial.baseUrlOverride,
        customBody = (bodyParsed as? CustomBody.ParseResult.Valid)?.body ?: initial.customBody,
    )

    NekoScaffoldPage(
        title = if (isNew) "添加模型" else initial.displayName,
        onBack = onBack,
        modifier = Modifier.imePadding(),
        actions = {
            NekoTopBarActionButton(
                icon = MiuixIcons.Symbol.Ok,
                contentDescription = "保存",
                enabled = canSave,
                onClick = {
                    val saved = settingsRepository.saveModel(provider.id, buildModel())
                    Toast.makeText(context, "已保存 ${saved.displayName}", Toast.LENGTH_SHORT).show()
                    onBack()
                },
            )
        },
        overlay = { backdrop ->
            GlassDialog(
                show = showDelete,
                backdrop = backdrop,
                title = "删除模型",
                summary = "确定删除「${initial.displayName}」吗？无法撤销。",
                onDismissRequest = { showDelete = false },
            ) {
                NekoGlassDialogActions(
                    confirmText = "删除",
                    destructive = true,
                    onCancel = { showDelete = false },
                    onConfirm = {
                        showDelete = false
                        settingsRepository.deleteModels(provider.id, setOf(initial.id))
                        onBack()
                    },
                )
            }
        },
    ) {
        item(key = "basic") {
            ProviderSection(title = "基本信息") {
                Column(modifier = Modifier.padding(16.dp)) {
                    ProviderTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = "显示名称",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    ProviderTextField(
                        value = modelId,
                        onValueChange = {
                            if (displayName.isBlank() || displayName == modelId) displayName = it
                            modelId = it
                        },
                        label = "模型 ID",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (duplicate) FieldError("该提供商已存在相同模型 ID")
                    Spacer(modifier = Modifier.height(12.dp))
                    ProviderTextField(
                        value = contextText,
                        onValueChange = { contextText = it },
                        label = "上下文长度（tokens）",
                        digitsOnly = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FieldHint(
                        contextError ?: contextValue?.let { "约 ${formatTokenCount(it)}" }
                            ?: "留空自动估算",
                        isError = contextError != null,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    ProviderTextField(
                        value = maxOutputText,
                        onValueChange = { maxOutputText = it },
                        label = "最大输出（tokens）",
                        digitsOnly = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    maxOutputError?.let { FieldError(it) }
                }
                SwitchPreference(
                    title = "启用",
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                )
                SwitchPreference(
                    title = "视觉输入",
                    summary = "关闭后仅读取控件树",
                    checked = vision,
                    onCheckedChange = { vision = it },
                )
            }
        }

        item(key = "thinking") {
            ProviderSection(title = "思考") {
                SwitchPreference(
                    title = "支持思考",
                    summary = when {
                        reasoningOverridden -> "已手动设置"
                        initial.reasoning == true -> "自动识别：支持"
                        else -> "自动识别：不支持"
                    },
                    checked = reasoning,
                    onCheckedChange = {
                        reasoningOverridden = true
                        reasoning = it
                    },
                )
                if (reasoning) {
                    EffortCheckRow(
                        title = "允许关闭思考",
                        checked = canDisable,
                        onToggle = {
                            reasoningOverridden = true
                            canDisable = !canDisable
                        },
                    )
                    ReasoningEffort.CONFIGURABLE.forEach { effort ->
                        EffortCheckRow(
                            title = effort.label,
                            checked = effort in efforts,
                            onToggle = {
                                reasoningOverridden = true
                                efforts = if (effort in efforts) efforts - effort else efforts + effort
                            },
                        )
                    }
                    Text(
                        text = "未勾选时仅提供默认档位",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                if (reasoningOverridden) {
                    BasicComponent(title = "恢复自动识别", onClick = ::resetReasoning)
                }
            }
        }

        if (allowProtocolOverride) {
            item(key = "protocol") {
                val options = listOf<ApiProtocol?>(null) + ApiProtocol.MODEL_OVERRIDABLE
                ProviderSection(title = "请求协议") {
                    GlassDropdownPreference(
                        title = "协议",
                        items = options.map { it?.displayName ?: "跟随提供商" },
                        selectedIndex = options.indexOf(protocolOverride).coerceAtLeast(0),
                        backdrop = null,
                        onSelectedIndexChange = { index -> protocolOverride = options.getOrNull(index) },
                    )
                    if (protocolOverride != null || baseUrlOverride.isNotBlank()) {
                        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                            ProviderTextField(
                                value = baseUrlOverride,
                                onValueChange = { baseUrlOverride = it },
                                label = "Base URL（选填）",
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val preview = ProviderUrls.previewInferenceUrl(
                                protocol = protocolOverride ?: provider.effectiveProtocol,
                                baseUrl = baseUrlOverride.ifBlank { provider.baseUrl },
                                model = modelId.trim().ifEmpty { "{model}" },
                            )
                            FieldHint(
                                baseUrlError ?: preview?.let { "POST $it" } ?: "",
                                isError = baseUrlError != null,
                                monospace = baseUrlError == null,
                            )
                        }
                    }
                }
            }
        }

        item(key = "custom_body") {
            ProviderCustomBodyEditor(
                title = "模型请求体",
                json = bodyJson,
                expanded = bodyExpanded,
                enabled = true,
                onExpandedChange = { bodyExpanded = it },
                onJsonChange = { bodyJson = it },
            )
        }

        if (!isNew) {
            item(key = "delete") {
                TextButton(
                    text = "删除模型",
                    colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error),
                    onClick = { showDelete = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun EffortCheckRow(title: String, checked: Boolean, onToggle: () -> Unit) {
    BasicComponent(
        title = title,
        endActions = { Checkbox(state = ToggleableState(checked), onClick = onToggle) },
        onClick = onToggle,
    )
}

@Composable
private fun FieldHint(text: String, isError: Boolean = false, monospace: Boolean = false) {
    if (text.isEmpty()) return
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote2.copy(fontFamily = if (monospace) FontFamily.Monospace else null),
        color = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

@Composable
private fun FieldError(text: String) = FieldHint(text, isError = true)
