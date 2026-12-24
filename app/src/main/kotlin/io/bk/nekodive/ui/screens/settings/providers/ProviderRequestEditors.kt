// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.bk.nekodive.R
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

/** Custom HTTP header editor; unsafe headers (such as Host and Content-Length) are rejected on save. */
@Composable
internal fun ProviderHeadersEditor(
    headers: List<HttpHeaderEntry>,
    expanded: Boolean,
    enabled: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onHeadersChange: (List<HttpHeaderEntry>) -> Unit,
) {
    val error = CustomHeaders.validationError(headers)
    ProviderSection(title = stringResource(R.string.st_req_section_headers)) {
        SwitchPreference(
            title = stringResource(R.string.st_req_custom_headers),
            summary = if (headers.isEmpty()) null else pluralStringResource(R.plurals.st_req_headers_count, headers.size, headers.size),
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
                        label = stringResource(R.string.st_req_header_name),
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                    )
                    ProviderTextField(
                        value = header.value,
                        onValueChange = { value ->
                            onHeadersChange(headers.toMutableList().apply { set(index, header.copy(value = value)) })
                        },
                        label = stringResource(R.string.st_req_header_value),
                        enabled = enabled,
                        modifier = Modifier.weight(1.4f),
                    )
                    IconButton(
                        onClick = { onHeadersChange(headers.toMutableList().apply { removeAt(index) }) },
                        enabled = enabled,
                    ) {
                        Icon(
                            painter = rememberSymbolPainter(MiuixIcons.Symbol.Delete),
                            contentDescription = stringResource(R.string.st_req_delete_header),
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
                title = stringResource(R.string.st_req_add_header),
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

/** Custom request body editor; JSON objects are recursively merged into the payload, with model-level entries overriding provider-level entries. */
@Composable
internal fun ProviderCustomBodyEditor(
    title: String? = null,
    json: String,
    expanded: Boolean,
    enabled: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onJsonChange: (String) -> Unit,
) {
    val error = (CustomBody.parse(json) as? CustomBody.ParseResult.Invalid)?.message
    ProviderSection(title = title ?: stringResource(R.string.st_req_section_body)) {
        SwitchPreference(
            title = stringResource(R.string.st_req_custom_body),
            summary = stringResource(R.string.st_req_custom_body_summary),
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
