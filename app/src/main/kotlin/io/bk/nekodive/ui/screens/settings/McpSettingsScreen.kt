// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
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
        title = "MCP 服务",
        onBack = onBack,
        overlay = { backdrop ->
            GlassDialog(
                show = showPortDialog,
                backdrop = backdrop,
                title = "监听端口",
                summary = "范围：1024 ~ 65535",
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
                    confirmText = "保存",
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
                    title = "启用服务",
                    summary = when {
                        serverStatus.error != null -> "启动失败：${serverStatus.error}"
                        serverStatus.running -> "运行中"
                        else -> "已停止"
                    },
                    checked = settings.mcp.enabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateMcp { it.copy(enabled = enabled) }
                    },
                )
                ArrowPreference(
                    title = "服务地址",
                    summary = endpointUrl,
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("MCP Endpoint", endpointUrl))
                        Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    },
                )
                ArrowPreference(
                    title = "监听端口",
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
            SmallTitle(text = "访问令牌")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = "当前令牌",
                    summary = settings.mcp.bearerToken.ifBlank { "生成中" },
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText("MCP Token", settings.mcp.bearerToken),
                        )
                        Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    },
                )
                ArrowPreference(
                    title = "重新生成",
                    summary = "旧令牌将失效",
                    onClick = {
                        settingsRepository.updateMcp {
                            it.copy(bearerToken = generateBearerToken())
                        }
                        Toast.makeText(context, "已重新生成", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }
}
