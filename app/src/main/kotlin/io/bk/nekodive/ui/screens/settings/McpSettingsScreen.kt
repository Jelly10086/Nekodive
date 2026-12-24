// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.bk.nekodive.R
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.mcp.McpServer
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import io.bk.nekodive.ui.kit.layout.NekoScaffoldPage
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.security.SecureRandom

private val PortDigitsOnly = InputTransformation {
    if (!asCharSequence().all { it.isDigit() }) revertAllChanges()
}

private fun generateBearerToken(): String {
    val bytes = ByteArray(24)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
}

@Composable
fun McpSettingsScreen(
    settings: AppSettings,
    settingsRepository: SettingsRepository,
    mcpServer: McpServer,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val serverStatus by mcpServer.status.collectAsState()
    var showPortDialog by remember { mutableStateOf(false) }
    val portTextState = rememberTextFieldState()
    val endpointUrl = "http://${McpServer.LOOPBACK_HOST}:${settings.mcp.port}${McpServer.MCP_PATH}"

    LaunchedEffect(settings.mcp.bearerToken) {
        if (settings.mcp.bearerToken.isBlank()) {
            settingsRepository.updateMcp { it.copy(bearerToken = generateBearerToken()) }
        }
    }

    NekoScaffoldPage(
        title = stringResource(R.string.st_item_mcp_server),
        onBack = onBack,
        overlay = { backdrop ->
            GlassDialog(
                show = showPortDialog,
                backdrop = backdrop,
                title = stringResource(R.string.st_mcp_port),
                summary = stringResource(R.string.st_mcp_port_range),
                onDismissRequest = { showPortDialog = false },
            ) {
                GlassTextField(
                    state = portTextState,
                    modifier = Modifier.fillMaxWidth(),
                    inputTransformation = PortDigitsOnly.maxLengthReject(5),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Spacer(Modifier.height(12.dp))
                NekoGlassDialogActions(
                    cancelText = stringResource(R.string.st_cancel),
                    confirmText = stringResource(R.string.st_save),
                    onCancel = { showPortDialog = false },
                    onConfirm = {
                        val parsed = portTextState.text.toString().toIntOrNull()
                        if (parsed != null) {
                            settingsRepository.updateMcp { it.copy(port = parsed) }
                        }
                        showPortDialog = false
                    },
                )
            }
        },
    ) {
        item(key = "mcp_config") {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = stringResource(R.string.st_mcp_enable),
                    summary = when {
                        serverStatus.error != null -> stringResource(R.string.st_mcp_status_failed, serverStatus.error.orEmpty())
                        serverStatus.running -> stringResource(R.string.st_mcp_status_running)
                        else -> stringResource(R.string.st_mcp_status_stopped)
                    },
                    checked = settings.mcp.enabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateMcp { it.copy(enabled = enabled) }
                    },
                )
                ArrowPreference(
                    title = stringResource(R.string.st_mcp_endpoint),
                    summary = endpointUrl,
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("MCP Endpoint", endpointUrl))
                        Toast.makeText(
                            context,
                            context.getString(R.string.st_copied_to_clipboard),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
                ArrowPreference(
                    title = stringResource(R.string.st_mcp_port),
                    endActions = {
                        Text(
                            text = settings.mcp.port.toString(),
                            fontSize = MiuixTheme.textStyles.body2.fontSize,
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    },
                    onClick = {
                        portTextState.setTextAndPlaceCursorAtEnd(settings.mcp.port.toString())
                        showPortDialog = true
                    },
                    holdDownState = showPortDialog,
                )
            }
        }

        item(key = "mcp_token") {
            SmallTitle(text = stringResource(R.string.st_mcp_group_token))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.st_mcp_current_token),
                    summary = settings.mcp.bearerToken.ifBlank { stringResource(R.string.st_mcp_token_generating) },
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText("MCP Token", settings.mcp.bearerToken),
                        )
                        Toast.makeText(
                            context,
                            context.getString(R.string.st_copied_to_clipboard),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
                ArrowPreference(
                    title = stringResource(R.string.st_mcp_regenerate_token),
                    summary = stringResource(R.string.st_mcp_regenerate_token_summary),
                    onClick = {
                        settingsRepository.updateMcp {
                            it.copy(bearerToken = generateBearerToken())
                        }
                        Toast.makeText(
                            context,
                            context.getString(R.string.st_mcp_regenerated),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
            }
        }
    }
}
