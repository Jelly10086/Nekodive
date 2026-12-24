// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.bk.nekodive.R
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.RuntimeLogEntry
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.TaskSessionLog
import io.bk.nekodive.engine.ExecutionRouter
import io.bk.nekodive.engine.PermissionHealthRepository
import io.bk.nekodive.engine.PermissionHealthState
import io.bk.nekodive.i18n.AppLanguage
import io.bk.nekodive.mcp.McpServer
import io.bk.nekodive.model.ModelClient
import io.bk.nekodive.ui.kit.glass.LocalNekoGlassBackdrop
import io.bk.nekodive.ui.kit.icons.NekoIcons
import io.bk.nekodive.ui.screens.logs.LogsScreen
import io.bk.nekodive.ui.screens.settings.providers.ModelProviderListScreen
import io.bk.nekodive.ui.screens.settings.providers.ProviderDetailScreen
import io.bk.nekodive.ui.screens.settings.providers.ProviderModelEditScreen
import io.bk.nekodive.ui.kit.layout.DualPaneMinWidth
import io.bk.nekodive.ui.kit.layout.LocalShowTopBarBackButton
import io.bk.nekodive.ui.kit.layout.NekoScaffoldPage
import io.bk.nekodive.ui.kit.layout.calculateDualPaneMasterWidth
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.DisplayBrightness
import top.yukonga.miuix.kmp.icon.symbol.Translate
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

sealed interface SettingsSubRoute : NavKey {
    data object Root : SettingsSubRoute
    data object Appearance : SettingsSubRoute
    data object Models : SettingsSubRoute
    data object ProviderNew : SettingsSubRoute
    data object Permissions : SettingsSubRoute
    data object OverlayVoice : SettingsSubRoute
    data object Logs : SettingsSubRoute
    data object Mcp : SettingsSubRoute
    data object About : SettingsSubRoute
    data class ProviderDetail(val providerId: String) : SettingsSubRoute
    data class ModelEditor(val providerId: String, val modelEntryId: String?) : SettingsSubRoute
}

@Composable
fun SettingsHostScreen(
    settings: AppSettings,
    permissionHealth: PermissionHealthState,
    settingsRepository: SettingsRepository,
    permissionHealthRepository: PermissionHealthRepository,
    executionRouter: ExecutionRouter,
    modelClient: ModelClient,
    mcpServer: McpServer,
    sessions: List<TaskSessionLog>,
    runtimeLogs: List<RuntimeLogEntry>,
    onRerunPrompt: (String) -> Unit,
    onClearSessions: () -> Unit,
    onClearRuntimeLogs: () -> Unit,
    onStartPreviewExecution: () -> Unit,
    onToggleOverlayCapsule: (Boolean) -> Unit,
    initialSubRoute: SettingsSubRoute = SettingsSubRoute.Root,
    onBackToWorkbench: (() -> Unit)? = null,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface)
            .clipToBounds(),
    ) {
        val isDualPane = maxWidth >= DualPaneMinWidth
        val initialDetail = if (initialSubRoute == SettingsSubRoute.Root) {
            SettingsSubRoute.Appearance
        } else {
            initialSubRoute
        }

        if (isDualPane) {
            val masterWidth = calculateDualPaneMasterWidth(maxWidth)
            val detailStack = remember(initialSubRoute) {
                mutableStateListOf<NavKey>(initialDetail)
            }
            val currentDetail = detailStack.lastOrNull() as? SettingsSubRoute
                ?: SettingsSubRoute.Appearance
            val highlightedRoute = when (currentDetail) {
                is SettingsSubRoute.ProviderDetail,
                is SettingsSubRoute.ModelEditor,
                SettingsSubRoute.ProviderNew,
                -> SettingsSubRoute.Models
                else -> currentDetail
            }

            fun selectDetail(route: SettingsSubRoute) {
                // Read the live top of detailStack directly so the local function does not capture a stale currentDetail when switching back to Appearance.
                if (detailStack.lastOrNull() == route) return
                detailStack.clear()
                detailStack.add(route)
            }

            fun popDetail() {
                if (detailStack.size > 1) {
                    detailStack.removeAt(detailStack.lastIndex)
                } else {
                    onBackToWorkbench?.invoke()
                }
            }

            val showDetailBack = detailStack.size > 1

            Row(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.width(masterWidth).fillMaxHeight()) {
                    SettingsRootScreen(
                        settings = settings,
                        settingsRepository = settingsRepository,
                        selectedRoute = highlightedRoute,
                        onNavigate = ::selectDetail,
                        onBack = onBackToWorkbench,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(MiuixTheme.colorScheme.surface)
                        .clipToBounds(),
                ) {
                    CompositionLocalProvider(LocalShowTopBarBackButton provides showDetailBack) {
                        NavDisplay(
                            backStack = detailStack,
                            onBack = ::popDetail,
                            transition = NavTransitions.MiuixDefault,
                            effects = NavDisplayEffects(cornerClipRadius = 0.dp),
                        ) {
                            registerDetailEntries(
                                swipeDismiss = if (showDetailBack) {
                                    NavSwipeDirection.LeftToRight
                                } else {
                                    NavSwipeDirection.None
                                },
                                settings = settings,
                                permissionHealth = permissionHealth,
                                settingsRepository = settingsRepository,
                                permissionHealthRepository = permissionHealthRepository,
                                executionRouter = executionRouter,
                                modelClient = modelClient,
                                mcpServer = mcpServer,
                                sessions = sessions,
                                runtimeLogs = runtimeLogs,
                                onRerunPrompt = onRerunPrompt,
                                onClearSessions = onClearSessions,
                                onClearRuntimeLogs = onClearRuntimeLogs,
                                onStartPreviewExecution = onStartPreviewExecution,
                                onToggleOverlayCapsule = onToggleOverlayCapsule,
                                onPushRoute = { target ->
                                    if (detailStack.none { it == target }) {
                                        detailStack.add(target)
                                    }
                                },
                                onReplaceRoute = { target ->
                                    if (detailStack.isNotEmpty()) detailStack.removeAt(detailStack.lastIndex)
                                    detailStack.add(target)
                                },
                                onBack = ::popDetail,
                            )
                        }
                    }
                }
            }
        } else {
            val singleStack = remember(initialSubRoute) {
                if (initialSubRoute == SettingsSubRoute.Root) {
                    mutableStateListOf<NavKey>(SettingsSubRoute.Root)
                } else {
                    mutableStateListOf<NavKey>(SettingsSubRoute.Root, initialSubRoute)
                }
            }
            val systemCornerRadius = rememberNavSystemCornerRadius()

            fun popSingle() {
                if (singleStack.size > 1) {
                    singleStack.removeAt(singleStack.lastIndex)
                } else {
                    onBackToWorkbench?.invoke()
                }
            }

            BackHandler(enabled = singleStack.size > 1) {
                popSingle()
            }

            NavDisplay(
                backStack = singleStack,
                onBack = ::popSingle,
                transition = NavTransitions.MiuixDefault,
                effects = NavDisplayEffects(
                    cornerClipRadius = systemCornerRadius,
                    backdropColor = MiuixTheme.colorScheme.surface,
                ),
            ) {
                entry<SettingsSubRoute.Root>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                    SettingsRootScreen(
                        settings = settings,
                        settingsRepository = settingsRepository,
                        selectedRoute = null,
                        onNavigate = { target ->
                            if (target != SettingsSubRoute.Root && singleStack.none { it == target }) {
                                singleStack.add(target)
                            }
                        },
                        onBack = onBackToWorkbench,
                    )
                }
                registerDetailEntries(
                    swipeDismiss = NavSwipeDirection.LeftToRight,
                    settings = settings,
                    permissionHealth = permissionHealth,
                    settingsRepository = settingsRepository,
                    permissionHealthRepository = permissionHealthRepository,
                    executionRouter = executionRouter,
                    modelClient = modelClient,
                    mcpServer = mcpServer,
                    sessions = sessions,
                    runtimeLogs = runtimeLogs,
                    onRerunPrompt = onRerunPrompt,
                    onClearSessions = onClearSessions,
                    onClearRuntimeLogs = onClearRuntimeLogs,
                    onStartPreviewExecution = onStartPreviewExecution,
                    onToggleOverlayCapsule = onToggleOverlayCapsule,
                    onPushRoute = { target ->
                        if (singleStack.none { it == target }) {
                            singleStack.add(target)
                        }
                    },
                    onReplaceRoute = { target ->
                        if (singleStack.size > 1) singleStack.removeAt(singleStack.lastIndex)
                        singleStack.add(target)
                    },
                    onBack = ::popSingle,
                )
            }
        }
    }
}

private fun NavEntryBuilder.registerDetailEntries(
    swipeDismiss: NavSwipeDirection?,
    settings: AppSettings,
    permissionHealth: PermissionHealthState,
    settingsRepository: SettingsRepository,
    permissionHealthRepository: PermissionHealthRepository,
    executionRouter: ExecutionRouter,
    modelClient: ModelClient,
    mcpServer: McpServer,
    sessions: List<TaskSessionLog>,
    runtimeLogs: List<RuntimeLogEntry>,
    onRerunPrompt: (String) -> Unit,
    onClearSessions: () -> Unit,
    onClearRuntimeLogs: () -> Unit,
    onStartPreviewExecution: () -> Unit,
    onToggleOverlayCapsule: (Boolean) -> Unit,
    onPushRoute: (SettingsSubRoute) -> Unit,
    onReplaceRoute: (SettingsSubRoute) -> Unit,
    onBack: () -> Unit,
) {
    val content: @androidx.compose.runtime.Composable (SettingsSubRoute) -> Unit = { route ->
        SettingsDetailContent(
            route = route,
            settings = settings,
            permissionHealth = permissionHealth,
            settingsRepository = settingsRepository,
            permissionHealthRepository = permissionHealthRepository,
            executionRouter = executionRouter,
            modelClient = modelClient,
            mcpServer = mcpServer,
            sessions = sessions,
            runtimeLogs = runtimeLogs,
            onRerunPrompt = onRerunPrompt,
            onClearSessions = onClearSessions,
            onClearRuntimeLogs = onClearRuntimeLogs,
            onStartPreviewExecution = onStartPreviewExecution,
            onToggleOverlayCapsule = onToggleOverlayCapsule,
            onPushRoute = onPushRoute,
            onReplaceRoute = onReplaceRoute,
            onBack = onBack,
        )
    }
    entry<SettingsSubRoute.Appearance>(swipeDismiss = swipeDismiss) { content(it) }
    entry<SettingsSubRoute.Models>(swipeDismiss = swipeDismiss) { content(it) }
    entry<SettingsSubRoute.ProviderNew>(swipeDismiss = swipeDismiss) { content(it) }
    entry<SettingsSubRoute.ProviderDetail>(swipeDismiss = swipeDismiss) { content(it) }
    entry<SettingsSubRoute.ModelEditor>(swipeDismiss = swipeDismiss) { content(it) }
    entry<SettingsSubRoute.Permissions>(swipeDismiss = swipeDismiss) { content(it) }
    entry<SettingsSubRoute.OverlayVoice>(swipeDismiss = swipeDismiss) { content(it) }
    entry<SettingsSubRoute.Logs>(swipeDismiss = swipeDismiss) { content(it) }
    entry<SettingsSubRoute.Mcp>(swipeDismiss = swipeDismiss) { content(it) }
    entry<SettingsSubRoute.About>(swipeDismiss = swipeDismiss) { content(it) }
}

@Composable
private fun SettingsDetailContent(
    route: SettingsSubRoute,
    settings: AppSettings,
    permissionHealth: PermissionHealthState,
    settingsRepository: SettingsRepository,
    permissionHealthRepository: PermissionHealthRepository,
    executionRouter: ExecutionRouter,
    modelClient: ModelClient,
    mcpServer: McpServer,
    sessions: List<TaskSessionLog>,
    runtimeLogs: List<RuntimeLogEntry>,
    onRerunPrompt: (String) -> Unit,
    onClearSessions: () -> Unit,
    onClearRuntimeLogs: () -> Unit,
    onStartPreviewExecution: () -> Unit,
    onToggleOverlayCapsule: (Boolean) -> Unit,
    onPushRoute: (SettingsSubRoute) -> Unit,
    onReplaceRoute: (SettingsSubRoute) -> Unit,
    onBack: () -> Unit,
) {
    when (route) {
        SettingsSubRoute.Appearance -> AppearanceSettingsScreen(
            appearance = settings.appearance,
            onUpdate = settingsRepository::updateAppearance,
            onBack = onBack,
        )

        SettingsSubRoute.Models -> ModelProviderListScreen(
            settings = settings,
            settingsRepository = settingsRepository,
            credentials = modelClient.credentials,
            onOpenProvider = { providerId -> onPushRoute(SettingsSubRoute.ProviderDetail(providerId)) },
            onCreateProvider = { onPushRoute(SettingsSubRoute.ProviderNew) },
            onBack = onBack,
        )

        SettingsSubRoute.ProviderNew -> ProviderDetailScreen(
            providerId = null,
            settings = settings,
            settingsRepository = settingsRepository,
            modelClient = modelClient,
            onOpenModelEditor = { providerId, modelId -> onPushRoute(SettingsSubRoute.ModelEditor(providerId, modelId)) },
            onProviderCreated = { providerId -> onReplaceRoute(SettingsSubRoute.ProviderDetail(providerId)) },
            onBack = onBack,
        )

        is SettingsSubRoute.ProviderDetail -> ProviderDetailScreen(
            providerId = route.providerId,
            settings = settings,
            settingsRepository = settingsRepository,
            modelClient = modelClient,
            onOpenModelEditor = { providerId, modelId -> onPushRoute(SettingsSubRoute.ModelEditor(providerId, modelId)) },
            onProviderCreated = { providerId -> onReplaceRoute(SettingsSubRoute.ProviderDetail(providerId)) },
            onBack = onBack,
        )

        is SettingsSubRoute.ModelEditor -> ProviderModelEditScreen(
            providerId = route.providerId,
            modelEntryId = route.modelEntryId,
            settings = settings,
            settingsRepository = settingsRepository,
            onBack = onBack,
        )

        SettingsSubRoute.Permissions -> PermissionsEngineScreen(
            settings = settings,
            permissionHealth = permissionHealth,
            settingsRepository = settingsRepository,
            permissionHealthRepository = permissionHealthRepository,
            executionRouter = executionRouter,
            onBack = onBack,
        )

        SettingsSubRoute.OverlayVoice -> OverlayVoiceSettingsScreen(
            settings = settings,
            settingsRepository = settingsRepository,
            onStartPreviewExecution = onStartPreviewExecution,
            onToggleOverlayCapsule = onToggleOverlayCapsule,
            onBack = onBack,
        )

        SettingsSubRoute.Logs -> LogsScreen(
            sessions = sessions,
            runtimeLogs = runtimeLogs,
            onRerunPrompt = onRerunPrompt,
            onClearSessions = onClearSessions,
            onClearRuntimeLogs = onClearRuntimeLogs,
            onBackToWorkbench = if (LocalShowTopBarBackButton.current) onBack else null,
        )

        SettingsSubRoute.Mcp -> McpSettingsScreen(
            settings = settings,
            settingsRepository = settingsRepository,
            mcpServer = mcpServer,
            onBack = onBack,
        )

        SettingsSubRoute.About -> AboutScreen(
            onBack = if (LocalShowTopBarBackButton.current) onBack else null,
        )

        SettingsSubRoute.Root -> Unit
    }
}

@Composable
private fun SettingsRootScreen(
    settings: AppSettings,
    settingsRepository: SettingsRepository,
    selectedRoute: SettingsSubRoute?,
    onNavigate: (SettingsSubRoute) -> Unit,
    onBack: (() -> Unit)?,
) {
    val context = LocalContext.current
    val iconTint = MiuixTheme.colorScheme.onSurface
    val languages = AppLanguage.entries
    val languageLabels = languages.map { it.displayLabel(context) }

    NekoScaffoldPage(
        title = stringResource(R.string.st_title_settings),
        onBack = onBack,
    ) {
        item(key = "group_general") {
            SmallTitle(text = stringResource(R.string.st_group_general))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                GlassDropdownPreference(
                    title = stringResource(R.string.st_language_title),
                    items = languageLabels,
                    selectedIndex = languages.indexOf(settings.appLanguage).coerceAtLeast(0),
                    backdrop = LocalNekoGlassBackdrop.current,
                    startAction = {
                        Icon(
                            painter = rememberSymbolPainter(MiuixIcons.Symbol.Translate),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            tint = iconTint,
                        )
                    },
                    onSelectedIndexChange = { index ->
                        languages.getOrNull(index)?.let(settingsRepository::setAppLanguage)
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.st_keep_screen_on_title),
                    checked = settings.keepScreenOnWhileRunning,
                    startAction = {
                        Icon(
                            painter = rememberSymbolPainter(MiuixIcons.Symbol.DisplayBrightness),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            tint = iconTint,
                        )
                    },
                    onCheckedChange = settingsRepository::setKeepScreenOnWhileRunning,
                )
                ArrowPreference(
                    title = stringResource(R.string.st_item_appearance),
                    startAction = {
                        Icon(
                            imageVector = NekoIcons.Sun,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            tint = iconTint,
                        )
                    },
                    holdDownState = selectedRoute == SettingsSubRoute.Appearance,
                    onClick = { onNavigate(SettingsSubRoute.Appearance) },
                )
                ArrowPreference(
                    title = stringResource(R.string.st_item_model_providers),
                    startAction = {
                        Icon(
                            imageVector = NekoIcons.Sparkles,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            tint = iconTint,
                        )
                    },
                    holdDownState = selectedRoute == SettingsSubRoute.Models,
                    onClick = { onNavigate(SettingsSubRoute.Models) },
                )
            }
        }

        item(key = "group_runtime") {
            SmallTitle(text = stringResource(R.string.st_group_runtime))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.st_item_permissions_engine),
                    startAction = {
                        Icon(
                            imageVector = NekoIcons.Box,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            tint = iconTint,
                        )
                    },
                    holdDownState = selectedRoute == SettingsSubRoute.Permissions,
                    onClick = { onNavigate(SettingsSubRoute.Permissions) },
                )
                ArrowPreference(
                    title = stringResource(R.string.st_item_overlay_voice),
                    startAction = {
                        Icon(
                            imageVector = NekoIcons.AppWindow,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            tint = iconTint,
                        )
                    },
                    holdDownState = selectedRoute == SettingsSubRoute.OverlayVoice,
                    onClick = { onNavigate(SettingsSubRoute.OverlayVoice) },
                )
                ArrowPreference(
                    title = stringResource(R.string.st_item_logs),
                    startAction = {
                        Icon(
                            imageVector = NekoIcons.FileText,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            tint = iconTint,
                        )
                    },
                    holdDownState = selectedRoute == SettingsSubRoute.Logs,
                    onClick = { onNavigate(SettingsSubRoute.Logs) },
                )
            }
        }

        item(key = "group_extensions") {
            SmallTitle(text = stringResource(R.string.st_group_extensions))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.st_item_mcp_server),
                    startAction = {
                        Icon(
                            imageVector = NekoIcons.Plug,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            tint = iconTint,
                        )
                    },
                    holdDownState = selectedRoute == SettingsSubRoute.Mcp,
                    onClick = { onNavigate(SettingsSubRoute.Mcp) },
                )
            }
        }

        item(key = "group_other") {
            SmallTitle(text = stringResource(R.string.st_group_other))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.st_item_about),
                    startAction = {
                        Icon(
                            imageVector = NekoIcons.Info,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            tint = iconTint,
                        )
                    },
                    holdDownState = selectedRoute == SettingsSubRoute.About,
                    onClick = { onNavigate(SettingsSubRoute.About) },
                )
            }
        }
    }
}
