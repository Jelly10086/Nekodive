// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.screens.settings.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.bk.nekodive.data.provider.HttpHeaderEntry
import io.bk.nekodive.model.provider.CustomBody
import io.bk.nekodive.model.provider.CustomHeaders
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 自定义请求头编辑区：危险请求头（Host、Content-Length 等）会被拒绝保存。 */
@Composable
internal fun ProviderHeadersEditor(
    headers: List<HttpHeaderEntry>,
    expanded: Boolean,
    enabled: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onHeadersChange: (List<HttpHeaderEntry>) -> Unit,
) {
    val error = CustomHeaders.validationError(headers)
    ProviderSection(title = "请求头") {
        SwitchPreference(
            title = "自定义请求头",
            summary = if (headers.isEmpty()) null else "${headers.size} 项",
            checked = expanded,
            onCheckedChange = onExpandedChange,
        )
        if (expanded) {
            headers.forEachIndexed { index, header ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProviderTextField(
                        value = header.name,
                        onValueChange = { value ->
                            onHeadersChange(headers.toMutableList().apply { set(index, header.copy(name = value)) })
                        },
                        label = "名称",
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                    )
                    ProviderTextField(
                        value = header.value,
                        onValueChange = { value ->
                            onHeadersChange(headers.toMutableList().apply { set(index, header.copy(value = value)) })
                        },
                        label = "值",
                        enabled = enabled,
                        modifier = Modifier.weight(1.4f),
                    )
                    IconButton(
                        onClick = { onHeadersChange(headers.toMutableList().apply { removeAt(index) }) },
                        enabled = enabled,
                    ) {
                        Icon(
                            painter = rememberSymbolPainter(MiuixIcons.Symbol.Delete),
                            contentDescription = "删除请求头",
                            modifier = Modifier.size(20.dp),
                            tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    }
                }
            }
            error?.let {
                StatusMessage(
                    message = it,
                    isError = true,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            ArrowPreference(
                title = "添加请求头",
                startAction = {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Add),
                        contentDescription = null,
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .size(20.dp),
                        tint = MiuixTheme.colorScheme.primary,
                    )
                },
                enabled = enabled,
                onClick = { onHeadersChange(headers + HttpHeaderEntry("", "")) },
            )
        }
    }
}

/** 自定义请求体编辑区：JSON 对象会递归合并到请求体，模型级配置覆盖服务商级配置。 */
@Composable
internal fun ProviderCustomBodyEditor(
    title: String = "请求体",
    json: String,
    expanded: Boolean,
    enabled: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onJsonChange: (String) -> Unit,
) {
    val error = (CustomBody.parse(json) as? CustomBody.ParseResult.Invalid)?.message
    ProviderSection(title = title) {
        SwitchPreference(
            title = "自定义请求体",
            summary = "JSON 对象，如 {\"temperature\": 0.6}",
            checked = expanded,
            onCheckedChange = onExpandedChange,
        )
        if (expanded) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                ProviderTextField(
                    value = json,
                    onValueChange = onJsonChange,
                    label = "JSON",
                    minLines = 4,
                    maxLines = 12,
                    enabled = enabled,
                    monospace = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    StatusMessage(message = it, isError = true, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
                }
            }
        }
    }
}
