// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.screens.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.engine.ExecutionRouter
import io.bk.nekodive.engine.PermissionHealthRepository
import io.bk.nekodive.engine.PermissionHealthState
import io.bk.nekodive.ui.kit.icons.NekoIcons
import io.bk.nekodive.ui.kit.layout.NekoScaffoldPage
import io.bk.nekodive.ui.kit.layout.NekoTopBarActionButton
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun PermissionsEngineScreen(
    settings: AppSettings,
    permissionHealth: PermissionHealthState,
    settingsRepository: SettingsRepository,
    permissionHealthRepository: PermissionHealthRepository,
    executionRouter: ExecutionRouter,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun openAppDetails() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { }
    }

    NekoScaffoldPage(
        title = "权限与引擎",
        onBack = onBack,
        actions = {
            NekoTopBarActionButton(
                icon = NekoIcons.Refresh,
                contentDescription = "刷新",
                onClick = {
                    scope.launch {
                        permissionHealthRepository.refresh(context)
                        Toast.makeText(context, "已刷新", Toast.LENGTH_SHORT).show()
                    }
                },
            )
        },
    ) {
        item(key = "required_permissions") {
            SmallTitle(text = "权限")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                if (permissionHealth.shizukuGranted || permissionHealth.rootDaemonAlive) {
                    ArrowPreference(
                        title = "一键授权",
                        summary = "通过 Shizuku 或 Root 授予权限",
                        onClick = {
                            scope.launch {
                                val ok = permissionHealthRepository.grantViaPrivileged(context)
                                permissionHealthRepository.refresh(context)
                                Toast.makeText(
                                    context,
                                    if (ok) "授权完成" else "授权失败",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                }

                ArrowPreference(
                    title = "无障碍服务",
                    summary = "读取界面与执行点击",
                    endActions = {
                        StatusBadge(
                            kind = if (permissionHealth.accessibilityEnabled) StatusBadgeKind.Ok else StatusBadgeKind.Error,
                            contentDescription = if (permissionHealth.accessibilityEnabled) "已开启" else "未开启",
                        )
                    },
                    onClick = {
                        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }.onFailure { }
                    },
                )

                ArrowPreference(
                    title = "Shizuku",
                    summary = when {
                        permissionHealth.shizukuBound -> "已连接"
                        permissionHealth.shizukuGranted -> "已授权，等待连接"
                        permissionHealth.shizukuRunning -> "点击授权"
                        else -> "未运行"
                    },
                    endActions = {
                        val kind = when {
                            permissionHealth.shizukuGranted -> StatusBadgeKind.Ok
                            permissionHealth.shizukuRunning -> StatusBadgeKind.Pending
                            else -> StatusBadgeKind.Error
                        }
                        StatusBadge(
                            kind = kind,
                            contentDescription = when (kind) {
                                StatusBadgeKind.Ok -> "已授权"
                                StatusBadgeKind.Pending -> "待授权"
                                StatusBadgeKind.Error -> "未运行"
                            },
                        )
                    },
                    onClick = {
                        val requested = permissionHealthRepository.requestShizukuPermission()
                        if (!requested) {
                            Toast.makeText(context, "请先启动 Shizuku", Toast.LENGTH_SHORT).show()
                        }
                    },
                )

                ArrowPreference(
                    title = "悬浮窗",
                    summary = "显示胶囊、光标与字幕",
                    endActions = {
                        StatusBadge(
                            kind = if (permissionHealth.overlayGranted) StatusBadgeKind.Ok else StatusBadgeKind.Error,
                            contentDescription = if (permissionHealth.overlayGranted) "已授权" else "未授权",
                        )
                    },
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }.onFailure { }
                    },
                )

                ArrowPreference(
                    title = "通知",
                    summary = "前台服务状态通知",
                    endActions = {
                        StatusBadge(
                            kind = if (permissionHealth.notificationGranted) StatusBadgeKind.Ok else StatusBadgeKind.Error,
                            contentDescription = if (permissionHealth.notificationGranted) "已授权" else "未授权",
                        )
                    },
                    onClick = ::openAppDetails,
                )

                ArrowPreference(
                    title = "麦克风",
                    summary = "语音输入",
                    endActions = {
                        StatusBadge(
                            kind = if (permissionHealth.microphoneGranted) StatusBadgeKind.Ok else StatusBadgeKind.Error,
                            contentDescription = if (permissionHealth.microphoneGranted) "已授权" else "未授权",
                        )
                    },
                    onClick = ::openAppDetails,
                )
            }
        }

        item(key = "root_acceleration") {
            SmallTitle(text = "执行与性能")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = "Root 状态",
                    summary = when {
                        permissionHealth.rootDaemonAlive -> "守护进程在线"
                        permissionHealth.rootAvailable -> "已检测到 Root"
                        else -> "未检测到 Root"
                    },
                    endActions = {
                        val kind = when {
                            permissionHealth.rootDaemonAlive -> StatusBadgeKind.Ok
                            permissionHealth.rootAvailable -> StatusBadgeKind.Pending
                            else -> StatusBadgeKind.Error
                        }
                        StatusBadge(
                            kind = kind,
                            contentDescription = when (kind) {
                                StatusBadgeKind.Ok -> "在线"
                                StatusBadgeKind.Pending -> "可用"
                                StatusBadgeKind.Error -> "不可用"
                            },
                        )
                    },
                    onClick = {
                        scope.launch {
                            val latency = permissionHealthRepository.probeRootDaemon(context)
                            permissionHealthRepository.refresh(context)
                            val msg = if (latency != null) {
                                "响应延迟 ${latency}ms"
                            } else {
                                "守护进程未运行"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                )

                SwitchPreference(
                    title = "Root 加速",
                    checked = settings.engine.rootAccelerationEnabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateEngine {
                            it.copy(rootAccelerationEnabled = enabled)
                        }
                        executionRouter.rootAccelerationEnabled = enabled
                    },
                )

                SwitchPreference(
                    title = "界面增量识别",
                    checked = settings.engine.uiTreeDiffEnabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateEngine {
                            it.copy(uiTreeDiffEnabled = enabled)
                        }
                        executionRouter.uiTreeDiffEnabled = enabled
                    },
                )
            }
        }
    }
}

private enum class StatusBadgeKind {
    Ok,
    Pending,
    Error,
}

@Composable
private fun StatusBadge(
    kind: StatusBadgeKind,
    contentDescription: String,
) {
    val bgColor = when (kind) {
        StatusBadgeKind.Ok -> MiuixTheme.colorScheme.primary
        StatusBadgeKind.Pending -> Color(0xFFF5A623)
        StatusBadgeKind.Error -> Color(0xFFFF453A)
    }
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(bgColor)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        when (kind) {
            StatusBadgeKind.Ok -> Canvas(modifier = Modifier.size(10.dp)) {
                val path = Path().apply {
                    moveTo(size.width * 0.06f, size.height * 0.54f)
                    lineTo(size.width * 0.38f, size.height * 0.84f)
                    lineTo(size.width * 0.94f, size.height * 0.20f)
                }
                drawPath(
                    path = path,
                    color = Color.White,
                    style = Stroke(
                        width = 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }

            StatusBadgeKind.Error -> Canvas(modifier = Modifier.size(9.dp)) {
                val stroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                drawLine(
                    color = Color.White,
                    start = Offset(size.width * 0.14f, size.height * 0.14f),
                    end = Offset(size.width * 0.86f, size.height * 0.86f),
                    strokeWidth = stroke.width,
                    cap = stroke.cap,
                )
                drawLine(
                    color = Color.White,
                    start = Offset(size.width * 0.86f, size.height * 0.14f),
                    end = Offset(size.width * 0.14f, size.height * 0.86f),
                    strokeWidth = stroke.width,
                    cap = stroke.cap,
                )
            }

            StatusBadgeKind.Pending -> Icon(
                imageVector = NekoIcons.QuestionMark,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
