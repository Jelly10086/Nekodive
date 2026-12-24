// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.bk.nekodive.data.ConversationRecord
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.skydive.SkydiveSessionBus
import io.bk.nekodive.overlay.AgentOverlayService
import io.bk.nekodive.overlay.OverlayStateBus
import io.bk.nekodive.ui.kit.glass.LocalNekoGlassBackdrop
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import io.bk.nekodive.ui.kit.glass.NekoGlassPopupHost
import io.bk.nekodive.ui.kit.glass.rememberDemandNekoBackdrop
import io.bk.nekodive.ui.kit.glass.rememberSymbolVector
import io.bk.nekodive.ui.kit.layout.ConversationSidebar
import io.bk.nekodive.ui.kit.layout.rememberIsWideScreen
import io.bk.nekodive.ui.kit.theme.LocalResolvedDarkMode
import io.bk.nekodive.ui.kit.theme.NekoTheme
import io.bk.nekodive.ui.screens.settings.SettingsHostScreen
import io.bk.nekodive.ui.screens.settings.SettingsSubRoute
import io.bk.nekodive.ui.screens.workbench.WorkbenchScreen
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassPopupAnchor
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.MoveFile
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

private sealed interface TopDestination : NavKey {
    data object Workbench : TopDestination
    data class Settings(val initialSubRoute: SettingsSubRoute = SettingsSubRoute.Root) : TopDestination
}

private data class ConversationMenuState(
    val record: ConversationRecord,
    val anchor: GlassPopupAnchor,
)

class MainActivity : ComponentActivity() {
    private var pendingVoiceStart = false
    private var pendingOverlayShow = false
    private var pendingProjectionCallback: ((resultCode: Int, data: Intent) -> Unit)? = null

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val callback = pendingProjectionCallback
        pendingProjectionCallback = null
        val data = result.data
        if (callback != null) {
            if (result.resultCode == RESULT_OK && data != null) {
                callback(result.resultCode, data)
            } else {
                callback(RESULT_CANCELED, Intent())
            }
        }
    }

    private val recordAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val app = NekoDiveApp.from(this)
        lifecycleScope.launch { app.permissionHealthRepository.refresh(this@MainActivity) }
        if (granted) {
            if (pendingVoiceStart) {
                pendingVoiceStart = false
                startWorkbenchVoiceInput()
            }
        } else {
            pendingVoiceStart = false
            showToast(AppLocaleManager.string(this, R.string.toast_mic_permission_required))
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        val app = NekoDiveApp.from(this)
        lifecycleScope.launch { app.permissionHealthRepository.refresh(this@MainActivity) }
        if (pendingOverlayShow) {
            pendingOverlayShow = false
            if (Settings.canDrawOverlays(this)) {
                AgentOverlayService.showOverlay(this)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val app = NekoDiveApp.from(this)
        SkydiveSessionBus.onRequestProjection = { callback ->
            runOnUiThread {
                val mgr = getSystemService(MediaProjectionManager::class.java)
                if (mgr == null) {
                    callback(RESULT_CANCELED, Intent())
                } else {
                    pendingProjectionCallback = callback
                    mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
                }
            }
        }

        setContent {
            val settings by app.settingsRepository.settings.collectAsState()
            val settingsLoaded by app.settingsRepository.isLoaded.collectAsState()
            val keepScreenOnActive by app.keepScreenOnActive.collectAsState()
            val permissionHealth by app.permissionHealthRepository.state.collectAsState()
            val agentState by app.agentOrchestrator.state.collectAsState()
            val voiceState by app.voiceInputController.state.collectAsState()
            val overlayState by OverlayStateBus.state.collectAsState()
            val sessions by app.taskLogRepository.sessions.collectAsState()
            val runtimeLogs by app.taskLogRepository.runtimeLogs.collectAsState()
            val conversations by app.conversationRepository.conversations.collectAsState()

            LaunchedEffect(keepScreenOnActive) {
                if (keepScreenOnActive) {
                    window.addFlags(FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(FLAG_KEEP_SCREEN_ON)
                }
            }

            LaunchedEffect(settingsLoaded) {
                if (!settingsLoaded) return@LaunchedEffect
                if (settings.overlayVoice.capsuleVisible &&
                    Settings.canDrawOverlays(this@MainActivity) &&
                    !OverlayStateBus.state.value.capsuleVisible
                ) {
                    AgentOverlayService.showOverlay(this@MainActivity)
                }
            }

            NekoTheme(appearance = settings.appearance) {
                val isDark = LocalResolvedDarkMode.current
                LaunchedEffect(isDark) {
                    val style = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }

                val rootSurface = MiuixTheme.colorScheme.surface
                val isWide = rememberIsWideScreen()
                val systemCornerRadius = rememberNavSystemCornerRadius()
                val backStack = remember { mutableStateListOf<NavKey>(TopDestination.Workbench) }
                var sidebarExpanded by remember { mutableStateOf(true) }
                var showCompactDrawer by remember { mutableStateOf(false) }
                var menuState by remember { mutableStateOf<ConversationMenuState?>(null) }
                var menuVisible by remember { mutableStateOf(false) }
                var renameTarget by remember { mutableStateOf<ConversationRecord?>(null) }
                var deleteTarget by remember { mutableStateOf<ConversationRecord?>(null) }
                var hasActiveMiuixPopup by remember { mutableStateOf(false) }
                val renameTextState = rememberTextFieldState("")
                val hasActiveRootOverlay = hasActiveMiuixPopup || menuVisible || renameTarget != null || deleteTarget != null
                val rootBackdrop = rememberDemandNekoBackdrop(
                    containerColor = rootSurface,
                    forceActive = hasActiveRootOverlay,
                )

                val currentDestination = (backStack.lastOrNull() as? TopDestination) ?: TopDestination.Workbench

                fun closeMenu() {
                    menuVisible = false
                }

                fun openMenu(record: ConversationRecord, anchor: GlassPopupAnchor) {
                    if (menuState?.anchor === anchor) {
                        menuState = ConversationMenuState(record, anchor)
                        menuVisible = true
                    } else {
                        menuVisible = false
                        menuState = ConversationMenuState(record, anchor)
                    }
                }

                LaunchedEffect(menuState?.anchor) {
                    if (menuState != null) {
                        kotlinx.coroutines.yield()
                        menuVisible = true
                    }
                }

                fun navigateTo(target: TopDestination) {
                    closeMenu()
                    showCompactDrawer = false
                    if (currentDestination == target) return
                    when (target) {
                        TopDestination.Workbench -> {
                            while (backStack.size > 1) {
                                backStack.removeAt(backStack.lastIndex)
                            }
                            if (backStack.isEmpty()) backStack.add(TopDestination.Workbench)
                        }

                        else -> {
                            if (backStack.size > 1) {
                                backStack[backStack.lastIndex] = target
                            } else {
                                backStack.add(target)
                            }
                        }
                    }
                }

                fun popTop() {
                    closeMenu()
                    if (backStack.size > 1) {
                        backStack.removeAt(backStack.lastIndex)
                    }
                }

                fun openRenameDialog(record: ConversationRecord) {
                    renameTextState.setTextAndPlaceCursorAtEnd(record.title)
                    renameTarget = record
                }

                BackHandler(
                    enabled = showCompactDrawer || backStack.size > 1,
                ) {
                    if (showCompactDrawer) {
                        showCompactDrawer = false
                    } else {
                        popTop()
                    }
                }

                CompositionLocalProvider(LocalNekoGlassBackdrop provides rootBackdrop) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = rootSurface,
                        popupHost = {
                            NekoGlassPopupHost(
                                backdrop = rootBackdrop,
                                onActiveChanged = { hasActiveMiuixPopup = it },
                            )
                        },
                    ) { _ ->
                        Box(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(rootBackdrop.captureModifier(forceActive = hasActiveRootOverlay)),
                            ) {
                                val subSwipe = if (isWide) {
                                    NavSwipeDirection.None
                                } else {
                                    NavSwipeDirection.LeftToRight
                                }
                                NavDisplay(
                                    backStack = backStack,
                                    onBack = ::popTop,
                                    transition = NavTransitions.MiuixDefault,
                                    effects = NavDisplayEffects(
                                        cornerClipRadius = if (isWide) 0.dp else systemCornerRadius,
                                        backdropColor = rootSurface,
                                    ),
                                ) {
                                    entry<TopDestination.Workbench>(swipeDismiss = NavSwipeDirection.None) {
                                        Row(modifier = Modifier.fillMaxSize()) {
                                            if (isWide) {
                                                AnimatedVisibility(
                                                    visible = sidebarExpanded,
                                                    enter = expandHorizontally(
                                                        animationSpec = tween(220, easing = FastOutSlowInEasing),
                                                        expandFrom = Alignment.Start,
                                                        clip = true,
                                                    ) + fadeIn(animationSpec = tween(160)),
                                                    exit = shrinkHorizontally(
                                                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                                                        shrinkTowards = Alignment.Start,
                                                        clip = true,
                                                    ) + fadeOut(animationSpec = tween(120)),
                                                ) {
                                                    Row(modifier = Modifier.fillMaxHeight()) {
                                                        ConversationSidebar(
                                                            conversations = conversations,
                                                            activeConversationId = agentState.activeConversationId,
                                                            onCollapseSidebar = {
                                                                closeMenu()
                                                                sidebarExpanded = false
                                                            },
                                                            onNewConversation = {
                                                                closeMenu()
                                                                app.agentOrchestrator.clearContext()
                                                                navigateTo(TopDestination.Workbench)
                                                            },
                                                            onSelectConversation = { id ->
                                                                closeMenu()
                                                                app.agentOrchestrator.openConversation(id)
                                                                navigateTo(TopDestination.Workbench)
                                                            },
                                                            onOpenConversationMenu = { record, anchor ->
                                                                openMenu(record, anchor)
                                                            },
                                                            onOpenSettings = {
                                                                navigateTo(TopDestination.Settings(SettingsSubRoute.Root))
                                                            },
                                                            modifier = Modifier.width(276.dp),
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .width(0.5.dp)
                                                                .fillMaxHeight()
                                                                .background(MiuixTheme.colorScheme.dividerLine),
                                                        )
                                                    }
                                                }
                                            }

                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                                    .background(rootSurface)
                                                    .clipToBounds(),
                                            ) {
                                                WorkbenchScreen(
                                                    settings = settings,
                                                    permissionHealth = permissionHealth,
                                                    agentState = agentState,
                                                    voiceState = voiceState,
                                                    overlayState = overlayState,
                                                    settingsRepository = app.settingsRepository,
                                                    providerCredentials = app.modelClient.credentials,
                                                    isCompactWidth = !isWide,
                                                    onOpenCompactNav = if (!isWide || !sidebarExpanded) {
                                                        {
                                                            if (isWide) {
                                                                sidebarExpanded = true
                                                            } else {
                                                                showCompactDrawer = true
                                                            }
                                                        }
                                                    } else {
                                                        null
                                                    },
                                                    onToggleOverlayCapsule = ::handleToggleOverlayCapsule,
                                                    onSubmitTask = { prompt, images ->
                                                        app.agentOrchestrator.startTask(
                                                            prompt = prompt,
                                                            attachedImages = images,
                                                        )
                                                    },
                                                    onStopTask = { app.agentOrchestrator.stopCurrentTurn() },
                                                    onApproveAction = { approved ->
                                                        app.agentOrchestrator.approvePendingAction(approved)
                                                    },
                                                    onResumeTakeover = {
                                                        app.agentOrchestrator.resumeAfterTakeover()
                                                    },
                                                    onClearContext = { app.agentOrchestrator.clearContext() },
                                                    onCompactContext = { app.agentOrchestrator.compactContext() },
                                                    onDismissCompactionNotice = {
                                                        app.agentOrchestrator.dismissCompactionNotice()
                                                    },
                                                    onToggleVoiceInput = ::handleToggleVoiceInput,
                                                    onCancelVoiceInput = { app.voiceInputController.cancel() },
                                                    onOpenSettings = { route ->
                                                        navigateTo(TopDestination.Settings(route))
                                                    },
                                                    onShowMessage = ::showToast,
                                                )
                                            }
                                        }
                                    }

                                    entry<TopDestination.Settings>(swipeDismiss = subSwipe) { dest ->
                                        SettingsHostScreen(
                                            settings = settings,
                                            permissionHealth = permissionHealth,
                                            settingsRepository = app.settingsRepository,
                                            permissionHealthRepository = app.permissionHealthRepository,
                                            executionRouter = app.executionRouter,
                                            modelClient = app.modelClient,
                                            mcpServer = app.mcpServer,
                                            sessions = sessions,
                                            runtimeLogs = runtimeLogs,
                                            onRerunPrompt = { prompt ->
                                                navigateTo(TopDestination.Workbench)
                                                app.agentOrchestrator.startTask(prompt)
                                            },
                                            onClearSessions = { app.taskLogRepository.clearSessions() },
                                            onClearRuntimeLogs = {
                                                app.taskLogRepository.clearRuntimeLogs()
                                            },
                                            onStartPreviewExecution = ::handleStartPreviewExecution,
                                            onToggleOverlayCapsule = ::handleToggleOverlayCapsule,
                                            initialSubRoute = dest.initialSubRoute,
                                            onBackToWorkbench = ::popTop,
                                        )
                                    }
                                }

                                // Compact slide-over sidebar drawer
                                if (!isWide) {
                                    AnimatedVisibility(
                                        visible = showCompactDrawer,
                                        enter = fadeIn(),
                                        exit = fadeOut(),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color.Black.copy(alpha = 0.28f))
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    onClick = { showCompactDrawer = false },
                                                ),
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = showCompactDrawer,
                                        enter = slideInHorizontally { -it },
                                        exit = slideOutHorizontally { -it },
                                    ) {
                                        ConversationSidebar(
                                            conversations = conversations,
                                            activeConversationId = agentState.activeConversationId,
                                            onCollapseSidebar = {
                                                closeMenu()
                                                showCompactDrawer = false
                                            },
                                            onNewConversation = {
                                                closeMenu()
                                                showCompactDrawer = false
                                                app.agentOrchestrator.clearContext()
                                                navigateTo(TopDestination.Workbench)
                                            },
                                            onSelectConversation = { id ->
                                                closeMenu()
                                                showCompactDrawer = false
                                                app.agentOrchestrator.openConversation(id)
                                                navigateTo(TopDestination.Workbench)
                                            },
                                            onOpenConversationMenu = { record, anchor ->
                                                openMenu(record, anchor)
                                            },
                                            onOpenSettings = {
                                                navigateTo(TopDestination.Settings(SettingsSubRoute.Root))
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth(0.84f)
                                                .widthIn(max = 304.dp),
                                        )
                                    }
                                }
                            }

                            // Hoisted OS4 glass overlays inside Scaffold so OverlayDialog reaches MiuixPopupHost
                            menuState?.let { activeMenu ->
                                androidx.compose.runtime.key(activeMenu.anchor) {
                                    GlassTransformPopup(
                                        show = menuVisible,
                                        onDismissRequest = { closeMenu() },
                                        anchor = activeMenu.anchor,
                                        backdrop = rootBackdrop,
                                        horizontalAlignment = Alignment.End,
                                        sizing = GlassPopupSizing(minWidth = 176.dp, maxWidth = 220.dp),
                                        anchorContent = {
                                            Box(
                                                modifier = Modifier.size(30.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    painter = rememberSymbolPainter(MiuixIcons.Symbol.More),
                                                    contentDescription = null,
                                                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        },
                                    ) {
                                        GlassPopupItem(
                                            text = stringResource(R.string.action_rename),
                                            icon = rememberSymbolVector(MiuixIcons.Symbol.Edit),
                                            onClick = {
                                                val target = activeMenu.record
                                                closeMenu()
                                                openRenameDialog(target)
                                            },
                                        )
                                        GlassPopupItem(
                                            text = stringResource(
                                                if (activeMenu.record.isArchived) {
                                                    R.string.action_unarchive
                                                } else {
                                                    R.string.action_archive
                                                },
                                            ),
                                            icon = rememberSymbolVector(MiuixIcons.Symbol.MoveFile),
                                            onClick = {
                                                val target = activeMenu.record
                                                val nextArchived = !target.isArchived
                                                closeMenu()
                                                app.conversationRepository.setArchived(target.id, nextArchived)
                                                showToast(
                                                    AppLocaleManager.string(
                                                        this@MainActivity,
                                                        if (nextArchived) {
                                                            R.string.toast_archived
                                                        } else {
                                                            R.string.toast_unarchived
                                                        },
                                                    ),
                                                )
                                            },
                                        )
                                        Spacer(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(
                                                    horizontal = GlassPopupDefaults.DividerPaddingHorizontal,
                                                    vertical = GlassPopupDefaults.DividerPaddingVertical,
                                                )
                                                .height(GlassPopupDefaults.DividerThickness)
                                                .background(MiuixTheme.colorScheme.dividerLine),
                                        )
                                        GlassPopupItem(
                                            text = stringResource(R.string.action_delete),
                                            icon = rememberSymbolVector(MiuixIcons.Symbol.Delete),
                                            contentColor = MiuixTheme.colorScheme.error,
                                            onClick = {
                                                val target = activeMenu.record
                                                closeMenu()
                                                deleteTarget = target
                                            },
                                        )
                                    }
                                }
                            }

                            GlassDialog(
                                show = renameTarget != null,
                                backdrop = rootBackdrop,
                                title = stringResource(R.string.dialog_rename_conversation_title),
                                onDismissRequest = { renameTarget = null },
                            ) {
                                GlassTextField(
                                    state = renameTextState,
                                    label = stringResource(R.string.dialog_rename_conversation_label),
                                    lineLimits = TextFieldLineLimits.SingleLine,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(12.dp))
                                NekoGlassDialogActions(
                                    confirmText = stringResource(R.string.action_save),
                                    confirmEnabled = renameTextState.text.toString().isNotBlank(),
                                    onCancel = { renameTarget = null },
                                    onConfirm = {
                                        renameTarget?.let { target ->
                                            app.conversationRepository.rename(target.id, renameTextState.text.toString())
                                        }
                                        renameTarget = null
                                    },
                                )
                            }

                            GlassDialog(
                                show = deleteTarget != null,
                                backdrop = rootBackdrop,
                                title = stringResource(R.string.dialog_delete_conversation_title),
                                summary = deleteTarget?.let {
                                    stringResource(R.string.dialog_delete_conversation_summary, it.title)
                                }.orEmpty(),
                                onDismissRequest = { deleteTarget = null },
                            ) {
                                NekoGlassDialogActions(
                                    confirmText = stringResource(R.string.action_delete),
                                    destructive = true,
                                    onCancel = { deleteTarget = null },
                                    onConfirm = {
                                        deleteTarget?.let { target ->
                                            app.conversationRepository.delete(target.id)
                                            app.agentOrchestrator.onConversationDeleted(target.id)
                                            showToast(AppLocaleManager.string(this@MainActivity, R.string.toast_deleted))
                                        }
                                        deleteTarget = null
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = NekoDiveApp.from(this)
        app.settingsRepository.syncAppLanguageFromSystem()
        lifecycleScope.launch {
            app.permissionHealthRepository.refresh(this@MainActivity)
        }
    }

    override fun onDestroy() {
        window.clearFlags(FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    private fun handleToggleOverlayCapsule(enable: Boolean) {
        val app = NekoDiveApp.from(this)
        if (!enable) {
            app.settingsRepository.updateOverlayVoice { it.copy(capsuleVisible = false) }
            AgentOverlayService.hideOverlay(this)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            openOverlayPermissionSettings()
            return
        }
        app.settingsRepository.updateOverlayVoice { it.copy(capsuleVisible = true) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingOverlayShow = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        AgentOverlayService.showOverlay(this)
    }

    private fun handleStartPreviewExecution() {
        if (!Settings.canDrawOverlays(this)) {
            openOverlayPermissionSettings()
            return
        }
        AgentOverlayService.startPreview(this)
        showToast(AppLocaleManager.string(this, R.string.toast_preview_started))
    }

    private fun handleToggleVoiceInput() {
        val app = NekoDiveApp.from(this)
        val voiceState = app.voiceInputController.state.value
        if (voiceState.isListening || voiceState.isTranscribing) {
            app.voiceInputController.stopListening()
            return
        }
        if (!app.voiceInputController.hasRecordAudioPermission()) {
            pendingVoiceStart = true
            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        startWorkbenchVoiceInput()
    }

    private fun startWorkbenchVoiceInput() {
        val app = NekoDiveApp.from(this)
        val settings = app.settingsRepository.settings.value
        val captureNativeWav = app.speechTranscriber.shouldAttachNativeWav(settings)
        app.voiceInputController.startListening(
            enableDucking = settings.overlayVoice.audioDuckingEnabled,
            captureNativeWav = captureNativeWav,
            settings = settings,
        ) { text, wavBytes ->
            val trimmed = text.trim()
            if (trimmed.isNotEmpty() || wavBytes != null) {
                app.agentOrchestrator.startTask(
                    prompt = trimmed,
                    attachedAudioWav = wavBytes,
                )
            }
        }
    }

    private fun openOverlayPermissionSettings() {
        showToast(AppLocaleManager.string(this, R.string.toast_overlay_permission_required))
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        runCatching { startActivity(intent) }.onFailure { }
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
