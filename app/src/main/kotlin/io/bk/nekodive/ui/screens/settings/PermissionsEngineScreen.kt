// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.bk.nekodive.R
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
        title = stringResource(R.string.st_item_permissions_engine),
        onBack = onBack,
        actions = {
            NekoTopBarActionButton(
                icon = NekoIcons.Refresh,
                contentDescription = stringResource(R.string.st_refresh),
                onClick = {
                    scope.launch {
                        permissionHealthRepository.refresh(context)
                        Toast.makeText(context, context.getString(R.string.st_refreshed), Toast.LENGTH_SHORT).show()
                    }
                },
            )
        },
    ) {
        item(key = "required_permissions") {
            SmallTitle(text = stringResource(R.string.st_perm_group_permissions))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                if (permissionHealth.shizukuGranted || permissionHealth.rootDaemonAlive) {
                    ArrowPreference(
                        title = stringResource(R.string.st_perm_one_click_grant),
                        summary = stringResource(R.string.st_perm_one_click_grant_summary),
                        onClick = {
                            scope.launch {
                                val ok = permissionHealthRepository.grantViaPrivileged(context)
                                permissionHealthRepository.refresh(context)
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        if (ok) R.string.st_perm_grant_success else R.string.st_perm_grant_failed,
                                    ),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                }

                ArrowPreference(
                    title = stringResource(R.string.st_perm_accessibility),
                    summary = stringResource(R.string.st_perm_accessibility_summary),
                    endActions = {
                        StatusBadge(
                            kind = if (permissionHealth.accessibilityEnabled) StatusBadgeKind.Ok else StatusBadgeKind.Error,
                            contentDescription = stringResource(
                                if (permissionHealth.accessibilityEnabled) {
                                    R.string.st_perm_status_enabled
                                } else {
                                    R.string.st_perm_status_disabled
                                },
                            ),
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
                    summary = stringResource(
                        when {
                            permissionHealth.shizukuBound -> R.string.st_perm_shizuku_connected
                            permissionHealth.shizukuGranted -> R.string.st_perm_shizuku_granted_waiting
                            permissionHealth.shizukuRunning -> R.string.st_perm_shizuku_tap_to_grant
                            else -> R.string.st_perm_shizuku_not_running
                        },
                    ),
                    endActions = {
                        val kind = when {
                            permissionHealth.shizukuGranted -> StatusBadgeKind.Ok
                            permissionHealth.shizukuRunning -> StatusBadgeKind.Pending
                            else -> StatusBadgeKind.Error
                        }
                        StatusBadge(
                            kind = kind,
                            contentDescription = stringResource(
                                when (kind) {
                                    StatusBadgeKind.Ok -> R.string.st_perm_status_granted
                                    StatusBadgeKind.Pending -> R.string.st_perm_status_pending
                                    StatusBadgeKind.Error -> R.string.st_perm_shizuku_not_running
                                },
                            ),
                        )
                    },
                    onClick = {
                        val requested = permissionHealthRepository.requestShizukuPermission()
                        if (!requested) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.st_perm_shizuku_start_first),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )

                ArrowPreference(
                    title = stringResource(R.string.st_perm_overlay),
                    summary = stringResource(R.string.st_perm_overlay_summary),
                    endActions = {
                        StatusBadge(
                            kind = if (permissionHealth.overlayGranted) StatusBadgeKind.Ok else StatusBadgeKind.Error,
                            contentDescription = stringResource(
                                if (permissionHealth.overlayGranted) {
                                    R.string.st_perm_status_granted
                                } else {
                                    R.string.st_perm_status_not_granted
                                },
                            ),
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
                    title = stringResource(R.string.st_perm_notifications),
                    summary = stringResource(R.string.st_perm_notifications_summary),
                    endActions = {
                        StatusBadge(
                            kind = if (permissionHealth.notificationGranted) StatusBadgeKind.Ok else StatusBadgeKind.Error,
                            contentDescription = stringResource(
                                if (permissionHealth.notificationGranted) {
                                    R.string.st_perm_status_granted
                                } else {
                                    R.string.st_perm_status_not_granted
                                },
                            ),
                        )
                    },
                    onClick = ::openAppDetails,
                )

                ArrowPreference(
                    title = stringResource(R.string.st_perm_microphone),
                    summary = stringResource(R.string.st_perm_microphone_summary),
                    endActions = {
                        StatusBadge(
                            kind = if (permissionHealth.microphoneGranted) StatusBadgeKind.Ok else StatusBadgeKind.Error,
                            contentDescription = stringResource(
                                if (permissionHealth.microphoneGranted) {
                                    R.string.st_perm_status_granted
                                } else {
                                    R.string.st_perm_status_not_granted
                                },
                            ),
                        )
                    },
                    onClick = ::openAppDetails,
                )
            }
        }

        item(key = "root_acceleration") {
            SmallTitle(text = stringResource(R.string.st_perm_group_execution))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.st_perm_root_status),
                    summary = stringResource(
                        when {
                            permissionHealth.rootDaemonAlive -> R.string.st_perm_root_daemon_online
                            permissionHealth.rootAvailable -> R.string.st_perm_root_detected
                            else -> R.string.st_perm_root_not_detected
                        },
                    ),
                    endActions = {
                        val kind = when {
                            permissionHealth.rootDaemonAlive -> StatusBadgeKind.Ok
                            permissionHealth.rootAvailable -> StatusBadgeKind.Pending
                            else -> StatusBadgeKind.Error
                        }
                        StatusBadge(
                            kind = kind,
                            contentDescription = stringResource(
                                when (kind) {
                                    StatusBadgeKind.Ok -> R.string.st_perm_status_online
                                    StatusBadgeKind.Pending -> R.string.st_perm_status_available
                                    StatusBadgeKind.Error -> R.string.st_perm_status_unavailable
                                },
                            ),
                        )
                    },
                    onClick = {
                        scope.launch {
                            val latency = permissionHealthRepository.probeRootDaemon(context)
                            permissionHealthRepository.refresh(context)
                            val msg = if (latency != null) {
                                context.getString(R.string.st_perm_root_latency, latency)
                            } else {
                                context.getString(R.string.st_perm_root_daemon_not_running)
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                )

                SwitchPreference(
                    title = stringResource(R.string.st_perm_root_acceleration),
                    checked = settings.engine.rootAccelerationEnabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateEngine {
                            it.copy(rootAccelerationEnabled = enabled)
                        }
                        executionRouter.rootAccelerationEnabled = enabled
                    },
                )

                SwitchPreference(
                    title = stringResource(R.string.st_perm_ui_tree_diff),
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
