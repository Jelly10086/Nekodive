// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.workbench

import android.content.Intent
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.bk.nekodive.R
import io.bk.nekodive.data.HitokotoClient
import io.bk.nekodive.data.HitokotoQuote
import io.bk.nekodive.model.AttachedImage
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.bk.nekodive.agent.AgentRuntimeState
import io.bk.nekodive.agent.PendingActionConfirmation
import io.bk.nekodive.agent.VoiceInputState
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.ConfirmationMode
import io.bk.nekodive.data.DisplayTarget
import io.bk.nekodive.data.provider.AccountProfile
import io.bk.nekodive.data.provider.BuiltinProviders
import io.bk.nekodive.data.provider.ProviderModelTarget
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.data.provider.SpeedTier
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.skydive.SkydiveModels
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.TaskSessionLog
import io.bk.nekodive.data.TaskSessionStatus
import io.bk.nekodive.data.TaskStepLog
import io.bk.nekodive.engine.PermissionHealthState
import io.bk.nekodive.model.TokenUsage
import io.bk.nekodive.model.auth.ProviderCredentials
import io.bk.nekodive.overlay.OverlayUiState
import io.bk.nekodive.ui.kit.components.AgentCapsuleState
import io.bk.nekodive.ui.kit.components.NekoShimmerText
import io.bk.nekodive.ui.kit.glass.NekoGlassPopupHost
import io.bk.nekodive.ui.kit.glass.currentNekoGlassOverlayBackdrop
import io.bk.nekodive.ui.kit.glass.rememberDemandNekoBackdrop
import io.bk.nekodive.ui.kit.icons.NekoIcons
import io.bk.nekodive.ui.kit.theme.LocalAppearanceSettings
import io.bk.nekodive.ui.kit.theme.LocalResolvedDarkMode
import io.bk.nekodive.ui.screens.settings.SettingsSubRoute
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassPopupAnchor
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class WorkbenchPopup {
    None,
    Confirmation,
    Plus,
    Context,
    Model,
    Display,
}

@Composable
fun WorkbenchScreen(
    settings: AppSettings,
    permissionHealth: PermissionHealthState,
    agentState: AgentRuntimeState,
    voiceState: VoiceInputState,
    overlayState: OverlayUiState,
    settingsRepository: SettingsRepository,
    providerCredentials: ProviderCredentials,
    isCompactWidth: Boolean,
    onOpenCompactNav: (() -> Unit)?,
    onToggleOverlayCapsule: (Boolean) -> Unit,
    onSubmitTask: (String, List<AttachedImage>) -> Unit,
    onStopTask: () -> Unit,
    onApproveAction: (Boolean) -> Unit,
    onResumeTakeover: () -> Unit,
    onClearContext: () -> Unit,
    onCompactContext: () -> Unit,
    onDismissCompactionNotice: () -> Unit = {},
    onToggleVoiceInput: () -> Unit,
    onCancelVoiceInput: () -> Unit = {},
    onOpenSettings: (SettingsSubRoute) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val surfaceColor = scheme.surface

    val context = LocalContext.current
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = with(density) { windowSize.width.toDp() }
    val windowHeightDp = with(density) { windowSize.height.toDp() }
    val popupMaxWidth = (windowWidthDp - 24.dp).coerceAtLeast(200.dp)
    val modelPopupMaxHeight = if (isCompactWidth) {
        (windowHeightDp * 0.52f).coerceIn(260.dp, 460.dp)
    } else {
        // Keep height within the space below the centered tablet composer so the popup opens downward.
        330.dp
    }
    val modelTriggerMaxWidth = if (isCompactWidth) 170.dp else 220.dp
    val coroutineScope = rememberCoroutineScope()
    var draftText by remember { mutableStateOf("") }
    var attachScreenHint by remember { mutableStateOf(false) }
    var attachments by remember { mutableStateOf<List<ComposerAttachment>>(emptyList()) }
    var showPathDialog by remember { mutableStateOf(false) }
    val pathTextState = rememberTextFieldState("")
    var activePopup by remember { mutableStateOf(WorkbenchPopup.None) }
    var syncingModels by remember { mutableStateOf(false) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }.onFailure { }
                    resolveComposerFileAttachment(context, uri, AttachmentKind.Image)
                }
            }
            attachments = attachments + added
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }.onFailure { }
                    resolveComposerFileAttachment(context, uri, AttachmentKind.File)
                }
            }
            attachments = attachments + added
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }.onFailure { }
        attachments = attachments + resolveComposerFolderAttachment(context, uri)
    }

    val plusAnchor = rememberGlassPopupAnchor()
    val confirmationAnchor = rememberGlassPopupAnchor()
    val contextAnchor = rememberGlassPopupAnchor()
    val modelAnchor = rememberGlassPopupAnchor()
    val displayAnchor = rememberGlassPopupAnchor()

    val activeSession = agentState.activeSession
    val isIdleView = activeSession == null &&
        agentState.sessionHistory.isEmpty() &&
        agentState.conversationMessages.isEmpty() &&
        !agentState.isRunning &&
        agentState.pendingConfirmation == null

    val selectedTarget = settings.selectedTarget()
    val modelMenuOpen = activePopup == WorkbenchPopup.Model
    val readyProviders = remember(settings.providers, providerCredentials, modelMenuOpen) {
        settings.providers.filter { provider ->
            provider.isEnabled &&
                providerCredentials.hasCredential(provider) &&
                provider.models.any { model ->
                    model.isEnabled &&
                        (!SkydiveModels.isSkydiveModelId(model.modelId) || provider.accountProfile == AccountProfile.OPENAI_CODEX)
                }
        }
    }
    val activeTarget = selectedTarget?.takeIf { target ->
        readyProviders.any { it.id == target.provider.id }
    }
    val thinkingLevels = activeTarget?.model?.selectableEfforts.orEmpty()
    val effectiveSpeedTier = if (activeTarget?.isOpenAiModel == true) {
        settings.effectiveSpeedTier()
    } else {
        SpeedTier.STANDARD
    }
    val modelShortName = activeTarget?.model?.displayName ?: stringResource(R.string.wb_model_unconfigured)
    val thinkingShortLabel = when {
        thinkingLevels.isEmpty() -> ""
        settings.adaptiveThinking && activeTarget?.isSkydiveModel == false -> stringResource(R.string.wb_thinking_auto)
        else -> settings.effectiveReasoningEffort().label
    }
    var hitokoto by remember(settings.appLanguage) { mutableStateOf(HitokotoClient.loadCached(context)) }
    var fetchingHitokoto by remember { mutableStateOf(false) }

    fun refreshHitokoto() {
        if (fetchingHitokoto) return
        coroutineScope.launch {
            fetchingHitokoto = true
            try {
                HitokotoClient.fetch(context)?.let { fetched ->
                    hitokoto = fetched
                }
            } finally {
                fetchingHitokoto = false
            }
        }
    }

    LaunchedEffect(isIdleView, settings.appLanguage) {
        if (isIdleView && (hitokoto == null || !HitokotoClient.isCachedForToday(context))) {
            refreshHitokoto()
        }
    }

    LaunchedEffect(agentState.errorMessage) {
        val error = agentState.errorMessage
        if (!error.isNullOrBlank()) {
            onShowMessage(error)
        }
    }

    LaunchedEffect(voiceState.errorMessage) {
        val error = voiceState.errorMessage
        if (!error.isNullOrBlank()) {
            onShowMessage(error)
        }
    }

    var lastCompactionNotice by remember { mutableStateOf("") }

    LaunchedEffect(agentState.compactionNotice, agentState.isCompacting) {
        val current = agentState.compactionNotice
        if (!current.isNullOrBlank()) {
            lastCompactionNotice = current
        }
        if (!agentState.isCompacting && !current.isNullOrBlank()) {
            delay(6_000L)
            onDismissCompactionNotice()
        }
    }

    val effectiveFieldValue = if (voiceState.isListening || voiceState.isTranscribing) {
        voiceState.partialText.ifBlank { draftText }
    } else {
        draftText
    }
    val composerInputState = rememberTextFieldState(draftText)
    val latestEffectiveFieldValue by rememberUpdatedState(effectiveFieldValue)
    val latestVoiceActive by rememberUpdatedState(voiceState.isActive)
    LaunchedEffect(effectiveFieldValue) {
        if (composerInputState.text.toString() != effectiveFieldValue) {
            composerInputState.setTextAndPlaceCursorAtEnd(effectiveFieldValue)
        }
    }
    LaunchedEffect(composerInputState) {
        snapshotFlow { composerInputState.text.toString() }.collect { value ->
            if (!latestVoiceActive && value != latestEffectiveFieldValue) {
                draftText = value
            }
        }
    }

    var rootTopLeftInWindow by remember { mutableStateOf(Offset.Zero) }
    var composerBoundsInWindow by remember { mutableStateOf<Rect?>(null) }

    val slashMatches = if (voiceState.isActive || activePopup != WorkbenchPopup.None) {
        emptyList()
    } else {
        matchSlashCommands(composerInputState.text.toString())
    }
    val hasWorkbenchOverlay = activePopup != WorkbenchPopup.None ||
        showPathDialog ||
        (slashMatches.isNotEmpty() && composerBoundsInWindow?.let { it.width > 0f } == true)
    val layerBackdrop = rememberDemandNekoBackdrop(
        containerColor = surfaceColor,
        forceActive = hasWorkbenchOverlay,
    )

    fun dispatchPrompt(raw: String) {
        val trimmed = raw.trim()
        val currentAttachments = attachments
        val includeHint = attachScreenHint
        if (trimmed.isEmpty() && currentAttachments.isEmpty()) return
        draftText = ""
        composerInputState.setTextAndPlaceCursorAtEnd("")
        attachScreenHint = false
        attachments = emptyList()
        activePopup = WorkbenchPopup.None
        if (isCompactSlashCommand(trimmed)) {
            onSubmitTask(trimmed, emptyList())
            return
        }
        if (currentAttachments.isEmpty()) {
            val finalPrompt = if (includeHint) {
                AppLocaleManager.string(context, R.string.wb_prompt_observe_screen, trimmed)
            } else {
                trimmed
            }
            onSubmitTask(finalPrompt, emptyList())
            return
        }
        coroutineScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                prepareComposerAttachments(context, currentAttachments)
            }
            val basePrompt = when {
                trimmed.isEmpty() -> AppLocaleManager.string(context, R.string.wb_prompt_analyze_attachments)
                includeHint -> AppLocaleManager.string(context, R.string.wb_prompt_observe_screen, trimmed)
                else -> trimmed
            }
            val finalPrompt = if (prepared.contextBlock.isBlank()) {
                basePrompt
            } else {
                AppLocaleManager.string(context, R.string.wb_prompt_attachments_block, basePrompt, prepared.contextBlock)
            }
            onSubmitTask(finalPrompt, prepared.images)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = surfaceColor,
        popupHost = { NekoGlassPopupHost() },
    ) { _ ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    rootTopLeftInWindow = coords.positionInWindow()
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(layerBackdrop.captureModifier(forceActive = hasWorkbenchOverlay))
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
            ) {
                WorkbenchTopBar(
                    isCompactWidth = isCompactWidth,
                    isRunning = agentState.isRunning,
                    isCompacting = agentState.isCompacting,
                    statusLabel = agentState.statusLabel,
                    hasSession = !isIdleView,
                    capsuleVisible = overlayState.capsuleVisible,
                    onOpenCompactNav = onOpenCompactNav,
                    onNewTask = onClearContext,
                    onToggleOverlayCapsule = { onToggleOverlayCapsule(!overlayState.capsuleVisible) },
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 680.dp)
                            .fillMaxSize()
                            .padding(horizontal = if (isCompactWidth) 12.dp else 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (isIdleView) {
                            if (isCompactWidth) {
                                Spacer(Modifier.weight(1f))
                                HitokotoBanner(
                                    quote = hitokoto,
                                    centered = true,
                                    onClick = { refreshHitokoto() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                )
                                Spacer(Modifier.weight(1.1f))
                            } else {
                                Spacer(Modifier.weight(0.85f))
                                HitokotoBanner(
                                    quote = hitokoto,
                                    centered = false,
                                    onClick = { refreshHitokoto() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                                )
                            }
                        } else {
                            LiveTaskFeed(
                                session = activeSession,
                                agentState = agentState,
                                isCompactWidth = isCompactWidth,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            )
                        }

                        AnimatedVisibility(
                            visible = agentState.pendingConfirmation != null,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            agentState.pendingConfirmation?.let { pending ->
                                PendingConfirmationCard(
                                    pending = pending,
                                    onDeny = { onApproveAction(false) },
                                    onApprove = { onApproveAction(true) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp),
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = agentState.capsuleState == AgentCapsuleState.Takeover &&
                                agentState.pendingConfirmation == null,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            ManualTakeoverCard(
                                reason = agentState.streamingReply.ifBlank { stringResource(R.string.wb_takeover_default_reason) },
                                onResume = onResumeTakeover,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp),
                            )
                        }

                        AnimatedVisibility(
                            visible = agentState.isCompacting || !agentState.compactionNotice.isNullOrBlank(),
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            CompactionStatusBanner(
                                isCompacting = agentState.isCompacting,
                                notice = agentState.compactionNotice ?: lastCompactionNotice,
                                onDismiss = onDismissCompactionNotice,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp),
                            )
                        }

                        ComposerBlock(
                            modifier = Modifier.onGloballyPositioned { coords ->
                                composerBoundsInWindow = coords.boundsInWindow()
                            },
                            isCompactWidth = isCompactWidth,
                            draftText = effectiveFieldValue,
                            inputState = composerInputState,
                            attachScreenHint = attachScreenHint,
                            onRemoveScreenHint = { attachScreenHint = false },
                            attachments = attachments,
                            onRemoveAttachment = { id ->
                                attachments = attachments.filterNot { it.id == id }
                            },
                            confirmationMode = settings.engine.confirmationMode,
                            contextUsage = agentState.contextUsage,
                            modelLabel = modelShortName,
                            thinkingLabel = thinkingShortLabel,
                            speedTier = effectiveSpeedTier,
                            isRunning = agentState.isRunning,
                            voiceState = voiceState,
                            trayAboveComposer = !isIdleView,
                            displayTarget = settings.engine.displayTarget,
                            mcpEnabled = settings.mcp.enabled,
                            plusAnchor = plusAnchor,
                            confirmationAnchor = confirmationAnchor,
                            contextAnchor = contextAnchor,
                            modelAnchor = modelAnchor,
                            displayAnchor = displayAnchor,
                            onPlusClick = {
                                activePopup = if (activePopup == WorkbenchPopup.Plus) {
                                    WorkbenchPopup.None
                                } else {
                                    WorkbenchPopup.Plus
                                }
                            },
                            onConfirmationClick = {
                                activePopup = if (activePopup == WorkbenchPopup.Confirmation) {
                                    WorkbenchPopup.None
                                } else {
                                    WorkbenchPopup.Confirmation
                                }
                            },
                            onContextClick = {
                                activePopup = if (activePopup == WorkbenchPopup.Context) {
                                    WorkbenchPopup.None
                                } else {
                                    WorkbenchPopup.Context
                                }
                            },
                            onModelClick = {
                                activePopup = if (activePopup == WorkbenchPopup.Model) {
                                    WorkbenchPopup.None
                                } else {
                                    WorkbenchPopup.Model
                                }
                            },
                            onMicClick = onToggleVoiceInput,
                            onCancelVoiceClick = onCancelVoiceInput,
                            onPrimaryActionClick = {
                                if (agentState.isRunning) {
                                    onStopTask()
                                } else if (effectiveFieldValue.isNotBlank() || attachments.isNotEmpty()) {
                                    dispatchPrompt(effectiveFieldValue)
                                }
                            },
                            onDisplayClick = {
                                activePopup = if (activePopup == WorkbenchPopup.Display) {
                                    WorkbenchPopup.None
                                } else {
                                    WorkbenchPopup.Display
                                }
                            },
                            onOpenMcp = {
                                activePopup = WorkbenchPopup.None
                                onOpenSettings(SettingsSubRoute.Mcp)
                            },
                        )

                        if (isIdleView && !isCompactWidth) {
                            Spacer(Modifier.weight(1.15f))
                        } else {
                            Spacer(Modifier.height(if (isCompactWidth) 10.dp else 12.dp))
                        }
                    }
                }
            }

            // Anchored popups sit above the backdrop capture layer so live glass blur samples the workbench.
            var displayedSlashCommands by remember { mutableStateOf<List<SlashCommandSpec>>(emptyList()) }
            if (slashMatches.isNotEmpty()) {
                displayedSlashCommands = slashMatches
            }
            SlashCommandPopupOverlay(
                visible = slashMatches.isNotEmpty() &&
                    composerBoundsInWindow?.let { it.width > 0f } == true,
                commands = displayedSlashCommands,
                anchorBoundsInWindow = composerBoundsInWindow,
                rootTopLeftInWindow = rootTopLeftInWindow,
                backdrop = layerBackdrop,
                onSelectCommand = { command ->
                    val completed = "${command.command} "
                    composerInputState.edit {
                        replace(0, length, completed)
                        placeCursorAtEnd()
                    }
                    draftText = completed
                },
            )

            GlassTransformPopup(
                show = activePopup == WorkbenchPopup.Plus,
                onDismissRequest = { activePopup = WorkbenchPopup.None },
                anchor = plusAnchor,
                backdrop = layerBackdrop,
                sizing = GlassPopupSizing(minWidth = 210.dp, maxWidth = minOf(290.dp, popupMaxWidth)),
                horizontalAlignment = Alignment.Start,
                anchorContent = {
                    Box(
                        modifier = Modifier.size(34.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        PlusButtonContent()
                    }
                },
            ) {
                GlassPopupItem(
                    text = stringResource(R.string.wb_attach_current_screen),
                    icon = NekoIcons.ScanEye,
                    selected = attachScreenHint,
                    onClick = {
                        attachScreenHint = !attachScreenHint
                        activePopup = WorkbenchPopup.None
                    },
                )
                PopupSectionDivider()
                GlassPopupItem(
                    text = stringResource(R.string.wb_attach_images),
                    icon = NekoIcons.Photo,
                    onClick = {
                        activePopup = WorkbenchPopup.None
                        imagePickerLauncher.launch(arrayOf("image/*"))
                    },
                )
                GlassPopupItem(
                    text = stringResource(R.string.wb_attach_files),
                    icon = NekoIcons.FileText,
                    onClick = {
                        activePopup = WorkbenchPopup.None
                        filePickerLauncher.launch(arrayOf("*/*"))
                    },
                )
                GlassPopupItem(
                    text = stringResource(R.string.wb_attach_folder),
                    icon = NekoIcons.Folder,
                    onClick = {
                        activePopup = WorkbenchPopup.None
                        folderPickerLauncher.launch(null)
                    },
                )
                GlassPopupItem(
                    text = stringResource(R.string.wb_attach_enter_path),
                    icon = NekoIcons.SquarePen,
                    onClick = {
                        activePopup = WorkbenchPopup.None
                        pathTextState.setTextAndPlaceCursorAtEnd("")
                        showPathDialog = true
                    },
                )
            }

            GlassTransformPopup(
                show = activePopup == WorkbenchPopup.Confirmation,
                onDismissRequest = { activePopup = WorkbenchPopup.None },
                anchor = confirmationAnchor,
                backdrop = layerBackdrop,
                sizing = GlassPopupSizing(minWidth = 228.dp, maxWidth = minOf(310.dp, popupMaxWidth)),
                horizontalAlignment = if (isCompactWidth) Alignment.End else Alignment.Start,
                anchorContent = {
                    ConfirmationPillContent(mode = settings.engine.confirmationMode)
                },
            ) {
                GlassPopupItem(
                    text = stringResource(R.string.wb_confirm_mode_ask),
                    summary = stringResource(R.string.wb_confirm_mode_ask_summary),
                    selected = settings.engine.confirmationMode == ConfirmationMode.AskWhenNeeded,
                    onClick = {
                        settingsRepository.updateEngine {
                            it.copy(confirmationMode = ConfirmationMode.AskWhenNeeded)
                        }
                        activePopup = WorkbenchPopup.None
                    },
                )
                GlassPopupItem(
                    text = stringResource(R.string.wb_confirm_mode_auto),
                    summary = stringResource(R.string.wb_confirm_mode_auto_summary),
                    selected = settings.engine.confirmationMode == ConfirmationMode.AutoExecute,
                    onClick = {
                        settingsRepository.updateEngine {
                            it.copy(confirmationMode = ConfirmationMode.AutoExecute)
                        }
                        activePopup = WorkbenchPopup.None
                    },
                )
                GlassPopupItem(
                    text = stringResource(R.string.wb_confirm_mode_observe),
                    summary = stringResource(R.string.wb_confirm_mode_observe_summary),
                    selected = settings.engine.confirmationMode == ConfirmationMode.ObserveOnly,
                    onClick = {
                        settingsRepository.updateEngine {
                            it.copy(confirmationMode = ConfirmationMode.ObserveOnly)
                        }
                        activePopup = WorkbenchPopup.None
                    },
                )
            }

            GlassTransformPopup(
                show = activePopup == WorkbenchPopup.Context,
                onDismissRequest = { activePopup = WorkbenchPopup.None },
                anchor = contextAnchor,
                backdrop = layerBackdrop,
                sizing = GlassPopupSizing(minWidth = 256.dp, maxWidth = minOf(320.dp, popupMaxWidth)),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                anchorContent = { ContextRingContent(usage = agentState.contextUsage) },
            ) {
                // Single Column wrapper prevents GlassPopupColumn's 8-child intrinsic cap from clipping actions.
                ContextUsagePopoverBody(
                    usage = agentState.contextUsage,
                    isRunning = agentState.isRunning,
                    isCompacting = agentState.isCompacting,
                    hasMessages = agentState.conversationMessages.isNotEmpty(),
                    compactedCount = agentState.compactedCount,
                    hasCompactedSummary = agentState.hasCompactedSummary,
                    onCompactContext = onCompactContext,
                    onClearContext = {
                        activePopup = WorkbenchPopup.None
                        onClearContext()
                    },
                )
            }

            GlassTransformPopup(
                show = activePopup == WorkbenchPopup.Model,
                onDismissRequest = { activePopup = WorkbenchPopup.None },
                anchor = modelAnchor,
                backdrop = layerBackdrop,
                sizing = GlassPopupSizing(
                    minWidth = 236.dp,
                    maxWidth = minOf(320.dp, popupMaxWidth),
                    maxHeight = modelPopupMaxHeight,
                ),
                horizontalAlignment = Alignment.End,
                contentPadding = PaddingValues(vertical = 8.dp),
                anchorContent = {
                    Box(modifier = Modifier.widthIn(max = modelTriggerMaxWidth)) {
                        ModelTriggerContent(
                            modelLabel = modelShortName,
                            thinkingLabel = thinkingShortLabel,
                            speedTier = effectiveSpeedTier,
                        )
                    }
                },
            ) {
                ModelThinkingPopoverBody(
                    settings = settings,
                    activeTarget = activeTarget,
                    readyProviders = readyProviders,
                    thinkingLevels = thinkingLevels,
                    speedTier = effectiveSpeedTier,
                    onCycleSpeedTier = {
                        val supportsUltra = activeTarget?.model?.supportsUltraFast == true
                        settingsRepository.setSpeedTier(effectiveSpeedTier.next(supportsUltra))
                    },
                    onSelectThinking = { level ->
                        settingsRepository.selectManualReasoningEffort(level)
                    },
                    onToggleAdaptiveThinking = {
                        settingsRepository.setAdaptiveThinking(!settings.adaptiveThinking)
                    },
                    onSelectModel = { providerId, modelId ->
                        settingsRepository.selectModel(providerId, modelId)
                        activePopup = WorkbenchPopup.None
                    },
                    syncingModels = syncingModels,
                    onSyncRemoteModels = {
                        if (syncingModels) return@ModelThinkingPopoverBody
                        val targets = readyProviders.ifEmpty {
                            settings.providers.filter { provider ->
                                provider.isEnabled &&
                                    providerCredentials.hasCredential(provider) &&
                                    !provider.effectiveProtocol.isVertexAi
                            }
                        }.filter { !it.effectiveProtocol.isVertexAi }
                        if (targets.isEmpty()) {
                            onShowMessage(AppLocaleManager.string(context, R.string.wb_model_sync_need_provider))
                            return@ModelThinkingPopoverBody
                        }
                        coroutineScope.launch {
                            syncingModels = true
                            val modelClient = io.bk.nekodive.NekoDiveApp.from(context).modelClient
                            var totalFetched = 0
                            var totalAdded = 0
                            var failedCount = 0
                            var lastError: String? = null
                            try {
                                for (provider in targets) {
                                    try {
                                        val fetched = withContext(Dispatchers.IO) {
                                            modelClient.fetchModels(provider)
                                        }
                                        val result = settingsRepository.mergeRemoteModels(
                                            providerId = provider.id,
                                            fetched = fetched,
                                            adoptModelIds = null,
                                        )
                                        totalFetched += result.fetchedCount
                                        totalAdded += result.addedCount
                                    } catch (error: Exception) {
                                        failedCount++
                                        lastError = error.message ?: error.javaClass.simpleName
                                    }
                                }
                                val summary = when {
                                    totalFetched == 0 && failedCount > 0 -> AppLocaleManager.string(
                                        context,
                                        R.string.wb_model_sync_failed,
                                        lastError ?: AppLocaleManager.string(context, R.string.wb_model_sync_check_network),
                                    )
                                    totalAdded > 0 -> AppLocaleManager.string(
                                        context,
                                        R.string.wb_model_sync_added,
                                        totalFetched,
                                        totalAdded,
                                    )
                                    failedCount > 0 -> AppLocaleManager.string(
                                        context,
                                        R.string.wb_model_sync_partial,
                                        totalFetched,
                                        failedCount,
                                    )
                                    else -> AppLocaleManager.string(
                                        context,
                                        R.string.wb_model_sync_up_to_date,
                                        totalFetched,
                                    )
                                }
                                onShowMessage(summary)
                            } finally {
                                syncingModels = false
                            }
                        }
                    },
                    onOpenModelSettings = {
                        activePopup = WorkbenchPopup.None
                        onOpenSettings(SettingsSubRoute.Models)
                    },
                )
            }

            GlassTransformPopup(
                show = activePopup == WorkbenchPopup.Display,
                onDismissRequest = { activePopup = WorkbenchPopup.None },
                anchor = displayAnchor,
                backdrop = layerBackdrop,
                sizing = GlassPopupSizing(minWidth = 200.dp, maxWidth = minOf(270.dp, popupMaxWidth)),
                horizontalAlignment = Alignment.Start,
                anchorContent = {
                    DisplayTargetChipContent(target = settings.engine.displayTarget)
                },
            ) {
                GlassPopupItem(
                    text = stringResource(R.string.wb_display_main),
                    icon = NekoIcons.Monitor,
                    selected = settings.engine.displayTarget == DisplayTarget.MainScreen,
                    onClick = {
                        settingsRepository.updateEngine {
                            it.copy(displayTarget = DisplayTarget.MainScreen)
                        }
                        activePopup = WorkbenchPopup.None
                    },
                )
                GlassPopupItem(
                    text = stringResource(R.string.wb_display_virtual),
                    icon = NekoIcons.Stack2,
                    summary = stringResource(
                        if (permissionHealth.virtualDisplaySupported) {
                            R.string.wb_display_virtual_summary
                        } else {
                            R.string.wb_display_virtual_requires_root
                        },
                    ),
                    selected = settings.engine.displayTarget == DisplayTarget.VirtualDisplay,
                    onClick = {
                        settingsRepository.updateEngine {
                            it.copy(displayTarget = DisplayTarget.VirtualDisplay)
                        }
                        activePopup = WorkbenchPopup.None
                        if (!permissionHealth.virtualDisplaySupported) {
                            onShowMessage(AppLocaleManager.string(context, R.string.wb_display_virtual_fallback_toast))
                        }
                    },
                )
            }

            GlassDialog(
                show = showPathDialog,
                backdrop = currentNekoGlassOverlayBackdrop(layerBackdrop) ?: layerBackdrop,
                title = stringResource(R.string.wb_attach_enter_path),
                onDismissRequest = { showPathDialog = false },
            ) {
                GlassTextField(
                    state = pathTextState,
                    modifier = Modifier.fillMaxWidth(),
                    label = "/sdcard/...",
                )
                Spacer(Modifier.height(12.dp))
                NekoGlassDialogActions(
                    confirmText = stringResource(R.string.wb_common_add),
                    onCancel = { showPathDialog = false },
                    onConfirm = {
                        val raw = pathTextState.text.toString().trim()
                        if (raw.isNotEmpty()) {
                            attachments = attachments + createPathAttachment(raw)
                        }
                        showPathDialog = false
                    },
                )
            }
        }
    }
}

@Composable
private fun WorkbenchTopBar(
    isCompactWidth: Boolean,
    isRunning: Boolean,
    isCompacting: Boolean,
    statusLabel: String,
    hasSession: Boolean,
    capsuleVisible: Boolean,
    onOpenCompactNav: (() -> Unit)?,
    onNewTask: () -> Unit,
    onToggleOverlayCapsule: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val isBusy = isRunning || isCompacting
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isCompactWidth) 52.dp else 54.dp)
            .padding(horizontal = if (isCompactWidth) 12.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isCompactWidth) 4.dp else 8.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompactWidth) 6.dp else 8.dp),
        ) {
            if (onOpenCompactNav != null) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenCompactNav),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = NekoIcons.PanelLeft,
                        contentDescription = stringResource(R.string.wb_topbar_open_sidebar),
                        tint = scheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Text(
                text = stringResource(R.string.wb_title),
                color = scheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (isBusy) {
                Text(
                    text = "/",
                    color = scheme.onSurfaceVariantActions,
                    fontSize = 14.sp,
                )
                NekoShimmerText(
                    text = statusLabel,
                    baseColor = scheme.onSurfaceVariantActions,
                    highlightColor = scheme.onSurface,
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal),
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }

        if (hasSession && !isBusy) {
            IconButton(
                onClick = onNewTask,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = NekoIcons.SquarePen,
                    contentDescription = stringResource(R.string.wb_topbar_new_task),
                    tint = scheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        IconButton(
            onClick = onToggleOverlayCapsule,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                imageVector = NekoIcons.PictureInPictureTop,
                contentDescription = stringResource(R.string.wb_topbar_overlay_capsule),
                tint = if (capsuleVisible) scheme.primary else scheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun LiveTaskFeed(
    session: TaskSessionLog?,
    agentState: AgentRuntimeState,
    isCompactWidth: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    val userBubbleMaxWidth = if (isCompactWidth) 296.dp else 520.dp
    val listState = rememberLazyListState()
    val priorSessions = agentState.sessionHistory
    val stepCount = session?.steps?.size ?: 0
    val priorStepCount = remember(priorSessions) { priorSessions.sumOf { it.steps.size } }
    val priorMessages = remember(agentState.conversationMessages, session?.prompt, priorSessions.size) {
        if (priorSessions.isNotEmpty()) {
            // Prior turns already carry full prompt, steps, and reply in sessionHistory.
            emptyList()
        } else {
            val raw = agentState.conversationMessages
            val currentPrompt = session?.prompt?.trim()
            if (currentPrompt != null && raw.lastOrNull()?.let { it.role == "user" && it.text.trim() == currentPrompt } == true) {
                raw.dropLast(1)
            } else {
                raw
            }
        }
    }

    LaunchedEffect(priorMessages.size, priorSessions.size, priorStepCount, session?.id, stepCount, agentState.streamingReply.length) {
        if (listState.layoutInfo.totalItemsCount > 0) {
            listState.animateScrollToItem(listState.layoutInfo.totalItemsCount - 1)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .scrollEndHaptic()
            .overScrollVertical(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (priorMessages.isNotEmpty()) {
            items(
                count = priorMessages.size,
                key = { idx -> "history_${session?.id ?: "none"}_$idx" },
            ) { idx ->
                val msg = priorMessages[idx]
                val isUser = msg.role != "assistant"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                ) {
                    Card(
                        modifier = if (isUser) Modifier.widthIn(max = userBubbleMaxWidth) else Modifier.fillMaxWidth(),
                        cornerRadius = if (isUser) 20.dp else 16.dp,
                        colors = CardDefaults.defaultColors(
                            color = if (isUser) scheme.surfaceContainerHigh else scheme.surfaceContainer,
                        ),
                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = msg.text,
                            color = scheme.onSurface.copy(alpha = 0.88f),
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                        )
                    }
                }
            }
        }
        priorSessions.forEach { past ->
            item(key = "past_prompt_${past.id}") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Card(
                        modifier = Modifier.widthIn(max = userBubbleMaxWidth),
                        cornerRadius = 20.dp,
                        colors = CardDefaults.defaultColors(color = scheme.surfaceContainerHigh),
                        insideMargin = PaddingValues(horizontal = 15.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = past.prompt,
                            color = scheme.onSurface,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                        )
                    }
                }
            }
            item(key = "past_header_${past.id}") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text(
                        text = statusLabelFor(past.status),
                        color = scheme.onSurfaceSecondary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = past.modelLabel,
                        color = scheme.onSurfaceVariantActions,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            itemsIndexedStepLogs(past)
            val pastReply = past.finalReply.orEmpty()
            if (pastReply.isNotBlank()) {
                item(key = "past_reply_${past.id}") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 16.dp,
                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = pastReply,
                            color = scheme.onSurface,
                            fontSize = 14.5.sp,
                            lineHeight = 22.sp,
                        )
                    }
                }
            }
        }
        if (session != null) {
            item(key = "user_prompt_${session.id}") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Card(
                        modifier = Modifier.widthIn(max = userBubbleMaxWidth),
                        cornerRadius = 20.dp,
                        colors = CardDefaults.defaultColors(color = scheme.surfaceContainerHigh),
                        insideMargin = PaddingValues(horizontal = 15.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = session.prompt,
                            color = scheme.onSurface,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                        )
                    }
                }
            }

            item(key = "run_header_${session.id}") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    if (agentState.isRunning) {
                        NekoShimmerText(
                            text = agentState.statusLabel,
                            baseColor = scheme.onSurfaceSecondary,
                            highlightColor = scheme.onSurface,
                            style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                        )
                    } else {
                        Text(
                            text = statusLabelFor(session.status),
                            color = scheme.onSurfaceSecondary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Text(
                        text = session.modelLabel,
                        color = scheme.onSurfaceVariantActions,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            itemsIndexedStepLogs(session)
        }

        val replyText = agentState.streamingReply.ifBlank { session?.finalReply.orEmpty() }
        if (replyText.isNotBlank()) {
            item(key = "reply_block") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 16.dp,
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = replyText,
                        color = scheme.onSurface,
                        fontSize = 14.5.sp,
                        lineHeight = 22.sp,
                    )
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.itemsIndexedStepLogs(session: TaskSessionLog) {
    items(
        count = session.steps.size,
        key = { idx -> "${session.id}_step_${idx}_${session.steps[idx].stepIndex}_${session.steps[idx].timestamp}" },
    ) { idx ->
        CompactStepRow(step = session.steps[idx])
    }
}

@Composable
private fun CompactStepRow(step: TaskStepLog) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (step.success) "✓" else "✕",
            color = if (step.success) scheme.primary else scheme.error,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "#${step.stepIndex} ${step.summary}",
                    color = scheme.onSurface,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                step.tier?.takeIf { it.isNotBlank() }?.let { tier ->
                    Text(
                        text = tier,
                        color = scheme.onSurfaceVariantActions,
                        fontSize = 11.5.sp,
                    )
                }
            }
            step.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                Text(
                    text = detail,
                    color = scheme.onSurfaceSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun PendingConfirmationCard(
    pending: PendingActionConfirmation,
    onDeny: () -> Unit,
    onApprove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    Card(
        modifier = modifier,
        cornerRadius = 18.dp,
        colors = CardDefaults.defaultColors(color = scheme.surfaceContainerHigh),
        insideMargin = PaddingValues(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = NekoIcons.Shield,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.wb_confirm_card_title),
                color = scheme.onSurface,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = pending.summary,
            color = scheme.onSurface,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
        )
        if (pending.decision.reason.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = pending.decision.reason,
                color = scheme.onSurfaceSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(
                text = stringResource(R.string.wb_confirm_card_deny),
                onClick = onDeny,
                minHeight = 38.dp,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = stringResource(R.string.wb_confirm_card_allow),
                onClick = onApprove,
                colors = ButtonDefaults.textButtonColorsPrimary(),
                minHeight = 38.dp,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ManualTakeoverCard(
    reason: String,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    Card(
        modifier = modifier,
        cornerRadius = 18.dp,
        colors = CardDefaults.defaultColors(color = scheme.surfaceContainerHigh),
        insideMargin = PaddingValues(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = NekoIcons.Hand,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.wb_takeover_card_title),
                color = scheme.onSurface,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = reason,
            color = scheme.onSurfaceSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(10.dp))
        TextButton(
            text = stringResource(R.string.wb_takeover_resume),
            onClick = onResume,
            colors = ButtonDefaults.textButtonColorsPrimary(),
            minHeight = 38.dp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CompactionStatusBanner(
    isCompacting: Boolean,
    notice: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    Card(
        modifier = modifier,
        cornerRadius = 14.dp,
        colors = CardDefaults.defaultColors(color = scheme.surfaceContainerHigh),
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = NekoIcons.Sparkles,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(15.dp),
            )
            if (isCompacting) {
                NekoShimmerText(
                    text = stringResource(R.string.wb_compacting_banner),
                    baseColor = scheme.onSurfaceSecondary,
                    highlightColor = scheme.onSurface,
                    style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                    modifier = Modifier.weight(1f),
                )
            } else {
                Text(
                    text = notice.orEmpty(),
                    color = scheme.onSurfaceSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = NekoIcons.X,
                        contentDescription = stringResource(R.string.wb_compaction_dismiss),
                        tint = scheme.onSurfaceVariantActions,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ComposerBlock(
    isCompactWidth: Boolean,
    draftText: String,
    inputState: TextFieldState,
    attachScreenHint: Boolean,
    onRemoveScreenHint: () -> Unit,
    attachments: List<ComposerAttachment>,
    onRemoveAttachment: (String) -> Unit,
    confirmationMode: ConfirmationMode,
    contextUsage: TokenUsage,
    modelLabel: String,
    thinkingLabel: String,
    speedTier: SpeedTier,
    isRunning: Boolean,
    voiceState: VoiceInputState,
    trayAboveComposer: Boolean,
    displayTarget: DisplayTarget,
    mcpEnabled: Boolean,
    plusAnchor: GlassPopupAnchor,
    confirmationAnchor: GlassPopupAnchor,
    contextAnchor: GlassPopupAnchor,
    modelAnchor: GlassPopupAnchor,
    displayAnchor: GlassPopupAnchor,
    onPlusClick: () -> Unit,
    onConfirmationClick: () -> Unit,
    onContextClick: () -> Unit,
    onModelClick: () -> Unit,
    onMicClick: () -> Unit,
    onCancelVoiceClick: () -> Unit,
    onPrimaryActionClick: () -> Unit,
    onDisplayClick: () -> Unit,
    onOpenMcp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isListening = voiceState.isListening
    val isVoiceActive = voiceState.isActive
    val scheme = MiuixTheme.colorScheme
    val isDark = LocalResolvedDarkMode.current
    val monetEnabled = LocalAppearanceSettings.current.monetEnabled
    val composerColor = scheme.surfaceContainer
    val composerBorder = scheme.outline.copy(alpha = if (isDark) 0.5f else 0.35f)
    // Keep light-mode tray gently separated from the #F7F7F7 page surface and #FFFFFF composer.
    val trayColor = when {
        isDark -> scheme.surfaceContainerHigh
        monetEnabled -> lerp(scheme.surface, scheme.secondaryContainer, 0.48f)
        else -> Color(0xFFF1F1F3)
    }
    val bottomShadow = remember(isDark) {
        Shadow(
            radius = if (isDark) 10.dp else 8.dp,
            spread = (-3).dp,
            offset = DpOffset(0.dp, 4.dp),
            color = Color.Black,
            alpha = if (isDark) 0.28f else 0.08f,
        )
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val compactComposer = isCompactWidth || maxWidth < 460.dp
        val trayHorizontalInset = if (compactComposer) 10.dp else 16.dp
        val overlapDp = 16.dp
        val traySection: @Composable () -> Unit = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = trayHorizontalInset)
                    .zIndex(1f)
                    .layout { measurable, constraints ->
                        val overlapPx = overlapDp.roundToPx()
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, (placeable.height - overlapPx).coerceAtLeast(0)) {
                            placeable.place(0, if (trayAboveComposer) 0 else -overlapPx)
                        }
                    }
                    .squircleSurface(
                        color = trayColor,
                        cornerRadius = 22.dp,
                    )
                    .horizontalScroll(rememberScrollState())
                    .padding(
                        start = 8.dp,
                        end = 8.dp,
                        top = if (trayAboveComposer) 6.dp else overlapDp + 6.dp,
                        bottom = if (trayAboveComposer) overlapDp + 6.dp else 8.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compactComposer) 4.dp else 10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .glassPopupAnchor(anchor = displayAnchor, cornerRadius = 10.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onDisplayClick)
                        .glassPopupAnchorContent(displayAnchor),
                ) {
                    DisplayTargetChipContent(target = displayTarget)
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenMcp)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        imageVector = NekoIcons.Plug,
                        contentDescription = null,
                        tint = if (mcpEnabled) scheme.primary else scheme.onSurfaceSecondary,
                        modifier = Modifier.size(17.dp),
                    )
                    Text(
                        text = stringResource(R.string.wb_composer_mcp_servers),
                        color = scheme.onSurface.copy(alpha = 0.88f),
                        fontSize = if (compactComposer) 13.sp else 13.5.sp,
                        maxLines = 1,
                    )
                }

                if (compactComposer) {
                    Box(
                        modifier = Modifier
                            .glassPopupAnchor(anchor = confirmationAnchor, cornerRadius = 10.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onConfirmationClick)
                            .glassPopupAnchorContent(confirmationAnchor),
                    ) {
                        ConfirmationPillContent(mode = confirmationMode)
                    }
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            if (trayAboveComposer) {
                traySection()
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(2f)
                    .dropShadow(
                        shape = RoundedCornerShape(24.dp),
                        shadow = bottomShadow,
                    )
                    .squircleSurface(
                        color = composerColor,
                        cornerRadius = 24.dp,
                    )
                    .squircleBorder(
                        width = 1.dp,
                        color = composerBorder,
                        cornerRadius = 24.dp,
                    )
                    .padding(
                        start = if (compactComposer) 12.dp else 14.dp,
                        end = if (compactComposer) 10.dp else 12.dp,
                        top = if (isVoiceActive && draftText.isBlank()) 12.dp else if (compactComposer) 12.dp else 14.dp,
                        bottom = if (isVoiceActive && draftText.isBlank()) 12.dp else 10.dp,
                    ),
            ) {
                AnimatedVisibility(visible = attachScreenHint || attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (attachScreenHint) {
                            ComposerAttachmentChip(
                                icon = NekoIcons.ScanEye,
                                label = stringResource(R.string.wb_attach_current_screen),
                                highlighted = true,
                                onRemove = onRemoveScreenHint,
                            )
                        }
                        attachments.forEach { item ->
                            val chipIcon = when (item.kind) {
                                AttachmentKind.Image -> NekoIcons.Photo
                                AttachmentKind.File -> NekoIcons.FileText
                                AttachmentKind.Folder -> NekoIcons.Folder
                                AttachmentKind.Path -> NekoIcons.SquarePen
                            }
                            ComposerAttachmentChip(
                                icon = chipIcon,
                                label = item.displayName,
                                highlighted = false,
                                onRemove = { onRemoveAttachment(item.id) },
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = !isVoiceActive || draftText.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp, max = 148.dp)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        if (inputState.text.isEmpty()) {
                            Text(
                                text = stringResource(
                                    if (isListening) R.string.wb_composer_listening else R.string.wb_composer_placeholder,
                                ),
                                color = if (isListening) scheme.primary else scheme.onSurfaceVariantActions,
                                fontSize = 15.5.sp,
                                lineHeight = 22.sp,
                            )
                        }
                        BasicTextField(
                            state = inputState,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = TextStyle(
                                color = scheme.onSurface,
                                fontSize = 15.5.sp,
                                lineHeight = 22.sp,
                            ),
                            cursorBrush = SolidColor(scheme.primary),
                            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6),
                        )
                    }
                }

                Spacer(Modifier.height(if (isVoiceActive && draftText.isBlank()) 0.dp else 6.dp))

                AnimatedContent(
                    targetState = isVoiceActive,
                    transitionSpec = {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                    },
                    label = "composerFooterMode",
                ) { recordingMode ->
                    if (recordingMode) {
                        DictationRecordingBar(
                            voiceState = voiceState,
                            onCancel = onCancelVoiceClick,
                            onStopConfirm = onMicClick,
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (compactComposer) 2.dp else 4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .glassPopupAnchor(anchor = plusAnchor, cornerRadius = 17.dp)
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onPlusClick)
                                    .glassPopupAnchorContent(plusAnchor),
                                contentAlignment = Alignment.Center,
                            ) {
                                PlusButtonContent()
                            }

                            if (!compactComposer) {
                                Box(
                                    modifier = Modifier
                                        .glassPopupAnchor(anchor = confirmationAnchor, cornerRadius = 10.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(onClick = onConfirmationClick)
                                        .glassPopupAnchorContent(confirmationAnchor),
                                ) {
                                    ConfirmationPillContent(mode = confirmationMode)
                                }
                            }

                            // Constrain context + model as one flexible group so mic/send never clip on narrow screens.
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(
                                    space = if (compactComposer) 2.dp else 4.dp,
                                    alignment = Alignment.End,
                                ),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .glassPopupAnchor(anchor = contextAnchor, cornerRadius = 10.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(onClick = onContextClick)
                                        .glassPopupAnchorContent(contextAnchor),
                                ) {
                                    ContextRingContent(usage = contextUsage)
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .widthIn(max = if (compactComposer) 180.dp else 220.dp)
                                        .glassPopupAnchor(anchor = modelAnchor, cornerRadius = 10.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(onClick = onModelClick)
                                        .glassPopupAnchorContent(modelAnchor),
                                ) {
                                    ModelTriggerContent(
                                        modelLabel = modelLabel,
                                        thinkingLabel = thinkingLabel,
                                        speedTier = speedTier,
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onMicClick),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = NekoIcons.Mic,
                                    contentDescription = stringResource(R.string.wb_composer_voice_input),
                                    tint = scheme.onSurfaceSecondary,
                                    modifier = Modifier.size(19.dp),
                                )
                            }

                            Spacer(Modifier.width(2.dp))

                            ComposerPrimaryButton(
                                isRunning = isRunning,
                                onClick = onPrimaryActionClick,
                            )
                        }
                    }
                }
            }

            if (!trayAboveComposer) {
                traySection()
            }
        }
    }
}

@Composable
private fun PlusButtonContent() {
    Icon(
        imageVector = NekoIcons.Plus,
        contentDescription = stringResource(R.string.wb_composer_add_attachment),
        tint = MiuixTheme.colorScheme.onSurfaceSecondary,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
private fun ConfirmationPillContent(mode: ConfirmationMode) {
    Text(
        text = confirmationModeShortLabel(mode),
        color = MiuixTheme.colorScheme.primary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun ContextRingContent(usage: TokenUsage) {
    val scheme = MiuixTheme.colorScheme
    val isDark = LocalResolvedDarkMode.current
    val used = usage.totalTokens > 0
    val remaining = 1f - usage.usageFraction
    val trackColor = scheme.onSurface.copy(alpha = if (isDark) 0.30f else 0.22f)
    val ringColor = contextRemainingColor(remaining)

    Row(
        modifier = Modifier
            .height(34.dp)
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // Inset the ring stroke by halfStroke to avoid canvas clipping and visual off-centering.
        Canvas(modifier = Modifier.size(14.dp)) {
            val strokePx = 1.75.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            val topLeft = Offset(inset, inset)
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx),
            )
            if (used) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * usage.usageFraction.coerceIn(0.03f, 1f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }
        if (used) {
            Text(
                text = "${(remaining * 100f).roundToInt().coerceIn(0, 100)}%",
                color = scheme.onSurfaceVariantSummary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ComposerAttachmentChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlighted: Boolean,
    onRemove: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val containerColor = if (highlighted) scheme.tertiaryContainer else scheme.secondaryContainer
    val contentColor = if (highlighted) scheme.onTertiaryContainer else scheme.onSurface
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(containerColor)
            .clickable(onClick = onRemove)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = label,
            color = contentColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp),
        )
        Icon(
            imageVector = NekoIcons.X,
            contentDescription = stringResource(R.string.wb_common_remove),
            tint = contentColor,
            modifier = Modifier.size(13.dp),
        )
    }
}

/** Uses the primary color when ample context remains, shifting to warning and error near the limit. */
@Composable
private fun contextRemainingColor(remaining: Float): androidx.compose.ui.graphics.Color {
    val scheme = MiuixTheme.colorScheme
    return when {
        remaining <= 0.1f -> scheme.error
        remaining <= 0.3f -> androidx.compose.ui.graphics.Color(0xFFF5A623)
        else -> scheme.primary
    }
}

@Composable
private fun ModelTriggerContent(
    modelLabel: String,
    thinkingLabel: String,
    speedTier: SpeedTier = SpeedTier.STANDARD,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .height(34.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = modelLabel,
            color = scheme.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (speedTier != SpeedTier.STANDARD) {
            Icon(
                imageVector = if (speedTier == SpeedTier.ULTRA_FAST) NekoIcons.DoubleBolt else NekoIcons.Bolt,
                contentDescription = speedTierLabel(speedTier),
                tint = if (speedTier == SpeedTier.ULTRA_FAST) Color(0xFFD97706) else scheme.primary,
                modifier = Modifier.size(13.dp),
            )
        }
        if (thinkingLabel.isNotEmpty()) {
            Text(
                text = thinkingLabel,
                color = scheme.onSurfaceSecondary,
                fontSize = 12.5.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DisplayTargetChipContent(target: DisplayTarget) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(
            imageVector = if (target == DisplayTarget.MainScreen) NekoIcons.Monitor else NekoIcons.Stack2,
            contentDescription = null,
            tint = scheme.onSurfaceSecondary,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = stringResource(
                if (target == DisplayTarget.MainScreen) R.string.wb_display_main else R.string.wb_display_virtual,
            ),
            color = scheme.onSurface.copy(alpha = 0.88f),
            fontSize = 13.5.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun ContextUsagePopoverBody(
    usage: TokenUsage,
    isRunning: Boolean,
    isCompacting: Boolean,
    hasMessages: Boolean,
    compactedCount: Int,
    hasCompactedSummary: Boolean,
    onCompactContext: () -> Unit,
    onClearContext: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val used = usage.totalTokens > 0
    val remaining = 1f - usage.usageFraction
    val remainingTokens = (usage.contextLimit - usage.totalTokens).coerceAtLeast(0)
    val canCompact = hasMessages && !isRunning && !isCompacting
    val compactLabel = stringResource(if (isCompacting) R.string.wb_context_compacting else R.string.wb_context_compact)
    val remainingPct = (remaining * 100f).roundToInt().coerceIn(0, 100)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.wb_context_title),
                color = scheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (used) {
                    stringResource(R.string.wb_context_remaining_percent, remainingPct)
                } else {
                    stringResource(R.string.wb_context_unused)
                },
                color = if (used) contextRemainingColor(remaining) else scheme.onSurfaceVariantSummary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 10.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(scheme.secondaryContainer),
        ) {
            if (used) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(usage.usageFraction.coerceIn(0.02f, 1f))
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(contextRemainingColor(remaining)),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PopoverStatRow(
                stringResource(R.string.wb_context_used),
                "${formatTokens(usage.totalTokens)} / ${formatTokens(usage.contextLimit)}",
            )
            PopoverStatRow(stringResource(R.string.wb_context_remaining), formatTokens(remainingTokens))
            PopoverStatRow(stringResource(R.string.wb_context_input), formatTokens(usage.inputTokens))
            PopoverStatRow(stringResource(R.string.wb_context_cache_hit), formatTokens(usage.cachedTokens))
            PopoverStatRow(stringResource(R.string.wb_context_output), formatTokens(usage.outputTokens))
            if (hasCompactedSummary || compactedCount > 0) {
                PopoverStatRow(
                    stringResource(R.string.wb_context_summary),
                    if (compactedCount > 0) {
                        stringResource(R.string.wb_context_compacted_times, compactedCount)
                    } else {
                        stringResource(R.string.wb_context_summary_ready)
                    },
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(
                text = compactLabel,
                onClick = onCompactContext,
                enabled = canCompact,
                minWidth = 0.dp,
                minHeight = 36.dp,
                cornerRadius = 12.dp,
                colors = ButtonDefaults.textButtonColors(
                    color = scheme.primary.copy(alpha = 0.14f),
                    disabledColor = scheme.secondaryContainer.copy(alpha = 0.45f),
                    textColor = scheme.primary,
                    disabledTextColor = scheme.disabledOnSurface,
                ),
                insideMargin = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                textStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = stringResource(R.string.wb_context_clear),
                onClick = onClearContext,
                minWidth = 0.dp,
                minHeight = 36.dp,
                cornerRadius = 12.dp,
                colors = ButtonDefaults.textButtonColors(
                    color = scheme.error.copy(alpha = 0.12f),
                    textColor = scheme.error,
                ),
                insideMargin = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                textStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PopoverStatRow(
    label: String,
    value: String,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = scheme.onSurfaceVariantSummary,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            color = scheme.onSurface.copy(alpha = 0.85f),
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.End,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelThinkingPopoverBody(
    settings: AppSettings,
    activeTarget: ProviderModelTarget?,
    readyProviders: List<ProviderSetting>,
    thinkingLevels: List<ReasoningEffort>,
    speedTier: SpeedTier,
    onCycleSpeedTier: () -> Unit,
    onSelectThinking: (ReasoningEffort) -> Unit,
    onToggleAdaptiveThinking: () -> Unit,
    onSelectModel: (providerId: String, modelEntryId: String) -> Unit,
    syncingModels: Boolean,
    onSyncRemoteModels: () -> Unit,
    onOpenModelSettings: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val context = LocalContext.current
    val currentEffort = settings.effectiveReasoningEffort()
    val showSpeedToggle = activeTarget?.isOpenAiModel == true && activeTarget.isSkydiveModel == false
    val showThinking = activeTarget != null && thinkingLevels.isNotEmpty()
    val adaptiveEnabled = settings.adaptiveThinking && activeTarget?.isSkydiveModel == false
    // GlassTransformPopup already provides vertical scrolling; do not nest verticalScroll here.
    Column(modifier = Modifier.fillMaxWidth()) {
        if (showSpeedToggle) {
            val isUltra = speedTier == SpeedTier.ULTRA_FAST
            val isActive = speedTier != SpeedTier.STANDARD
            val activeTint = if (isUltra) Color(0xFFD97706) else scheme.primary
            val activeBg = if (isUltra) Color(0x26F59E0B) else scheme.primary.copy(alpha = 0.14f)
            val tierText = speedTierLabel(speedTier)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onCycleSpeedTier)
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.wb_model_fast_mode),
                        color = scheme.onSurface,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (isActive) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(activeBg)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = tierText,
                                color = activeTint,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(if (isActive) activeBg else scheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isUltra) NekoIcons.DoubleBolt else NekoIcons.Bolt,
                        contentDescription = tierText,
                        tint = if (isActive) activeTint else scheme.onSurfaceVariantActions,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        if (showThinking) {
            Text(
                text = stringResource(R.string.wb_model_reasoning_effort),
                color = scheme.onSurfaceVariantSummary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(
                    start = 18.dp,
                    end = 18.dp,
                    top = if (showSpeedToggle) 6.dp else 4.dp,
                    bottom = 4.dp,
                ),
            )
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!activeTarget.isSkydiveModel) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (adaptiveEnabled) scheme.primary else scheme.secondaryContainer)
                            .clickable(onClick = onToggleAdaptiveThinking)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.wb_thinking_adaptive),
                            color = if (adaptiveEnabled) scheme.onPrimary else scheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = if (adaptiveEnabled) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
                thinkingLevels.forEach { level ->
                    val selected = !adaptiveEnabled && level == currentEffort
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) scheme.primary else scheme.secondaryContainer)
                            .clickable { onSelectThinking(level) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = level.label,
                            color = if (selected) scheme.onPrimary else scheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (showSpeedToggle || showThinking) {
            PopupSectionDivider()
        }

        if (readyProviders.isEmpty()) {
            Text(
                text = stringResource(R.string.wb_model_none_ready),
                color = scheme.onSurfaceVariantSummary,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            )
        } else {
            readyProviders.forEachIndexed { groupIdx, provider ->
                if (groupIdx > 0) {
                    PopupSectionDivider()
                }
                Text(
                    text = BuiltinProviders.localizedName(provider, context),
                    color = scheme.onSurfaceVariantActions,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                )
                provider.models
                    .filter { model ->
                        model.isEnabled &&
                            (!SkydiveModels.isSkydiveModelId(model.modelId) || provider.accountProfile == AccountProfile.OPENAI_CODEX)
                    }
                    .sortedBy { it.sortOrder }
                    .forEach { model ->
                        GlassPopupItem(
                            text = model.displayName,
                            selected = provider.id == activeTarget?.provider?.id && model.id == activeTarget.model.id,
                            onClick = { onSelectModel(provider.id, model.id) },
                        )
                    }
            }
        }

        PopupSectionDivider()
        GlassPopupItem(
            text = stringResource(if (syncingModels) R.string.wb_model_syncing_remote else R.string.wb_model_sync_remote),
            icon = NekoIcons.Refresh,
            enabled = !syncingModels,
            onClick = onSyncRemoteModels,
        )
        GlassPopupItem(
            text = stringResource(R.string.wb_model_manage_providers),
            icon = NekoIcons.Settings,
            showArrow = true,
            onClick = onOpenModelSettings,
        )
    }
}

@Composable
private fun PopupSectionDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = GlassPopupDefaults.DividerPaddingHorizontal,
                vertical = GlassPopupDefaults.DividerPaddingVertical,
            )
            .height(GlassPopupDefaults.DividerThickness)
            .background(MiuixTheme.colorScheme.dividerLine),
    )
}

@Composable
private fun DictationRecordingBar(
    voiceState: VoiceInputState,
    onCancel: () -> Unit,
    onStopConfirm: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val isDark = LocalResolvedDarkMode.current
    val isTranscribing = voiceState.isTranscribing
    val cancelBg = if (isDark) Color(0xFF323239) else Color(0xFFF0F0F3)
    val confirmBg = if (isDark) Color.White else Color(0xFF141418)
    val confirmTint = if (isDark) Color(0xFF141418) else Color.White
    val barActiveColor = if (isDark) Color(0xFFE5E5EA) else Color(0xFF1C1C1E)
    val barIdleColor = if (isDark) Color(0xFF5A5A63) else Color(0xFFC7C7CC)

    val transition = rememberInfiniteTransition(label = "dictationWave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "dictationPhase",
    )
    val spinAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "dictationSpin",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(cancelBg)
                .clickable(onClick = onCancel),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = NekoIcons.X,
                contentDescription = stringResource(R.string.wb_voice_cancel),
                tint = scheme.onSurfaceSecondary,
                modifier = Modifier.size(16.dp),
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(34.dp)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isTranscribing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.wb_voice_transcribing),
                        color = scheme.onSurfaceVariantSummary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            } else {
                val levels = voiceState.waveformLevels
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val barWidthPx = 2.4.dp.toPx()
                    val gapPx = 3.2.dp.toPx()
                    val stepPx = barWidthPx + gapPx
                    val count = ((size.width + gapPx) / stepPx).toInt().coerceIn(12, 80)
                    val totalW = count * barWidthPx + (count - 1) * gapPx
                    val startX = (size.width - totalW) * 0.5f
                    val centerY = size.height * 0.5f
                    val maxHalf = size.height * 0.44f
                    val minHalf = 1.6.dp.toPx()

                    for (i in 0 until count) {
                        val rawLevel = if (levels.isNotEmpty()) {
                            val idx = (levels.size - count + i)
                            if (idx < 0) 0f else levels[idx.coerceIn(0, levels.lastIndex)]
                        } else {
                            0f
                        }
                        val idlePulse = ((sin(phase + i * 0.38f) + 1f) * 0.035f)
                        val level = maxOf(rawLevel, idlePulse).coerceIn(0f, 1f)
                        val half = minHalf + (maxHalf - minHalf) * level
                        val x = startX + i * stepPx
                        drawLine(
                            color = if (rawLevel > 0.06f) barActiveColor else barIdleColor,
                            start = Offset(x + barWidthPx * 0.5f, centerY - half),
                            end = Offset(x + barWidthPx * 0.5f, centerY + half),
                            strokeWidth = barWidthPx,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }

        Text(
            text = formatElapsedDuration(voiceState.elapsedMs),
            color = scheme.onSurfaceVariantSummary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(end = 2.dp),
        )

        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(confirmBg)
                .clickable(onClick = onStopConfirm),
            contentAlignment = Alignment.Center,
        ) {
            if (isTranscribing) {
                Canvas(modifier = Modifier.size(16.dp)) {
                    drawArc(
                        color = confirmTint.copy(alpha = 0.25f),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                    drawArc(
                        color = confirmTint,
                        startAngle = spinAngle,
                        sweepAngle = 110f,
                        useCenter = false,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            } else {
                Icon(
                    imageVector = NekoIcons.Check,
                    contentDescription = stringResource(R.string.wb_voice_confirm),
                    tint = confirmTint,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

private fun formatElapsedDuration(elapsedMs: Long): String {
    val totalSec = (elapsedMs / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.getDefault(), "%d:%02d", min, sec)
}

@Composable
private fun ComposerPrimaryButton(
    isRunning: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val bgColor = if (isRunning) scheme.errorContainer else scheme.primary

    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(bgColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isRunning,
            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
            label = "composerAction",
        ) { running ->
            if (running) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(scheme.error),
                )
            } else {
                Icon(
                    imageVector = NekoIcons.Send,
                    contentDescription = stringResource(R.string.wb_composer_send_task),
                    tint = scheme.onPrimary,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

private fun formatTokens(count: Int): String =
    String.format(Locale.getDefault(), "%,d", count.coerceAtLeast(0))

@Composable
private fun HitokotoBanner(
    quote: HitokotoQuote?,
    centered: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    AnimatedContent(
        targetState = quote,
        transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(180)) },
        modifier = modifier,
        label = "hitokotoBanner",
    ) { current ->
        if (current != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onClick)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                Text(
                    text = current.text,
                    color = scheme.onSurface,
                    fontSize = if (centered) 21.sp else 22.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 30.sp,
                    letterSpacing = (-0.3).sp,
                    textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!current.source.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "— ${current.source}",
                        color = scheme.onSurfaceVariantSummary,
                        fontSize = 12.5.sp,
                        textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Spacer(Modifier.height(36.dp))
        }
    }
}

private data class SlashCommandSpec(
    val command: String,
    val icon: ImageVector,
    @param:StringRes val descriptionRes: Int,
    @param:StringRes val argHintRes: Int? = null,
)

private val WorkbenchSlashCommands = listOf(
    SlashCommandSpec(
        command = "/compact",
        icon = NekoIcons.Sparkles,
        descriptionRes = R.string.wb_slash_compact_description,
        argHintRes = R.string.wb_slash_compact_arg_hint,
    ),
)

private fun matchSlashCommands(input: String): List<SlashCommandSpec> {
    val raw = input.trimStart()
    // Normalize full-width slash from CJK keyboards so users can trigger commands without switching IME mode.
    val token = if (raw.startsWith('\uFF0F')) "/${raw.substring(1)}" else raw
    if (!token.startsWith('/') || token.any { it.isWhitespace() }) {
        return emptyList()
    }
    return WorkbenchSlashCommands.filter { spec ->
        spec.command.startsWith(token, ignoreCase = true)
    }
}

@Composable
private fun SlashCommandPopupOverlay(
    visible: Boolean,
    commands: List<SlashCommandSpec>,
    anchorBoundsInWindow: Rect?,
    rootTopLeftInWindow: Offset,
    backdrop: Backdrop,
    onSelectCommand: (SlashCommandSpec) -> Unit,
) {
    if (anchorBoundsInWindow == null) return
    val density = LocalDensity.current
    val anchorLeftPx = (anchorBoundsInWindow.left - rootTopLeftInWindow.x).roundToInt().coerceAtLeast(0)
    val anchorTopPx = (anchorBoundsInWindow.top - rootTopLeftInWindow.y).roundToInt()
    val composerWidthDp = with(density) { anchorBoundsInWindow.width.toDp() }
    val cardMaxWidthDp = minOf(composerWidthDp, 360.dp).coerceAtLeast(220.dp)
    val gapPx = with(density) { 8.dp.roundToPx() }
    val minTopPx = with(density) { 8.dp.roundToPx() }

    // Positioned directly above the composer in the root overlay layer so chat and idle layouts never jump.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .layout { measurable, constraints ->
                val maxW = with(density) { cardMaxWidthDp.roundToPx() }.coerceIn(1, constraints.maxWidth)
                val maxH = (anchorTopPx - gapPx - minTopPx).coerceAtLeast(1)
                val placeable = measurable.measure(
                    constraints.copy(
                        minWidth = 0,
                        maxWidth = maxW,
                        minHeight = 0,
                        maxHeight = maxH,
                    ),
                )
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val x = anchorLeftPx.coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0))
                    val y = (anchorTopPx - gapPx - placeable.height).coerceAtLeast(minTopPx)
                    placeable.placeRelative(x, y)
                }
            },
    ) {
        AnimatedVisibility(
            visible = visible && commands.isNotEmpty(),
            enter = fadeIn(tween(150)) + slideInVertically(tween(180)) { it / 4 },
            exit = fadeOut(tween(120)) + slideOutVertically(tween(140)) { it / 4 },
        ) {
            SlashCommandSuggestionCard(
                commands = commands,
                backdrop = backdrop,
                maxWidth = cardMaxWidthDp,
                onSelectCommand = onSelectCommand,
            )
        }
    }
}

@Composable
private fun SlashCommandSuggestionCard(
    commands: List<SlashCommandSpec>,
    backdrop: Backdrop,
    maxWidth: Dp,
    onSelectCommand: (SlashCommandSpec) -> Unit,
) {
    val visuals = GlassPopupDefaults.visuals()
    val glassShape = GlassPopupDefaults.shape(16.dp)

    Column(
        modifier = Modifier
            .widthIn(min = minOf(240.dp, maxWidth), max = maxWidth)
            .fillMaxWidth()
            .heightIn(max = 240.dp)
            .glassPanel(
                backdrop = backdrop,
                shape = glassShape,
                style = visuals.style,
                alpha = visuals.alpha,
                material = visuals.material,
                stroke = visuals.stroke,
                shadow = visuals.shadow,
                shading = false,
                fallback = Modifier
                    .clip(glassShape)
                    .background(visuals.containerColor),
            )
            .verticalScroll(rememberScrollState())
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        commands.forEach { command ->
            SlashCommandSuggestionRow(
                command = command,
                onClick = { onSelectCommand(command) },
            )
        }
    }
}

@Composable
private fun SlashCommandSuggestionRow(
    command: SlashCommandSpec,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(scheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = command.icon,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = command.command,
                    color = scheme.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                command.argHintRes?.let { hintRes ->
                    Text(
                        text = stringResource(hintRes),
                        color = scheme.onSurfaceVariantActions,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = stringResource(command.descriptionRes),
                color = scheme.onSurfaceSecondary,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun isCompactSlashCommand(text: String): Boolean {
    if (!text.startsWith("/compact", ignoreCase = true)) return false
    return text.length == "/compact".length || text["/compact".length].isWhitespace()
}

@Composable
private fun confirmationModeShortLabel(mode: ConfirmationMode): String = stringResource(
    when (mode) {
        ConfirmationMode.AskWhenNeeded -> R.string.wb_confirm_mode_ask_short
        ConfirmationMode.AutoExecute -> R.string.wb_confirm_mode_auto_short
        ConfirmationMode.ObserveOnly -> R.string.wb_confirm_mode_observe_short
    },
)

@Composable
private fun speedTierLabel(tier: SpeedTier): String = stringResource(
    when (tier) {
        SpeedTier.STANDARD -> R.string.wb_speed_standard
        SpeedTier.FAST -> R.string.wb_speed_fast
        SpeedTier.ULTRA_FAST -> R.string.wb_speed_ultra_fast
    },
)

@Composable
private fun statusLabelFor(status: TaskSessionStatus): String = stringResource(
    when (status) {
        TaskSessionStatus.Running -> R.string.wb_status_running
        TaskSessionStatus.WaitingTakeover -> R.string.wb_status_waiting_takeover
        TaskSessionStatus.WaitingConfirmation -> R.string.wb_status_waiting_confirmation
        TaskSessionStatus.Completed -> R.string.wb_status_completed
        TaskSessionStatus.Failed -> R.string.wb_status_failed
        TaskSessionStatus.Cancelled -> R.string.wb_status_cancelled
    },
)
