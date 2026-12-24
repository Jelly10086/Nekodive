// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.agent

import android.content.Context
import androidx.annotation.StringRes
import io.bk.nekodive.R
import io.bk.nekodive.data.ConfirmationMode
import io.bk.nekodive.data.ConversationRepository
import io.bk.nekodive.data.LogLevel
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.TaskLogRepository
import io.bk.nekodive.data.TaskSessionLog
import io.bk.nekodive.data.TaskSessionStatus
import io.bk.nekodive.data.TaskStepLog
import io.bk.nekodive.engine.ExecutionRouter
import io.bk.nekodive.engine.ScreenObservation
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.AgentAction
import io.bk.nekodive.model.AttachedImage
import io.bk.nekodive.model.ConversationMessage
import io.bk.nekodive.model.ModelClient
import io.bk.nekodive.model.ModelTurnRequest
import io.bk.nekodive.model.ModelTurnResult
import io.bk.nekodive.model.TokenUsage
import io.bk.nekodive.model.estimateContextLimit
import io.bk.nekodive.data.provider.ProviderModelTarget
import io.bk.nekodive.data.provider.SpeedTier
import io.bk.nekodive.model.skydive.SkydiveEvent
import io.bk.nekodive.model.skydive.SkydiveModels
import io.bk.nekodive.model.skydive.SkydiveSessionBus
import io.bk.nekodive.model.skydive.SkydiveSessionRequest
import io.bk.nekodive.overlay.OverlayStateBus
import io.bk.nekodive.ui.kit.components.AgentCapsuleState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class PendingActionConfirmation(
    val action: AgentAction,
    val decision: SafetyDecision,
    val summary: String,
)

data class AgentRuntimeState(
    val capsuleState: AgentCapsuleState = AgentCapsuleState.Idle,
    val statusLabel: String = "",
    val contextUsage: TokenUsage = TokenUsage(),
    val activeConversationId: String? = null,
    val activeSession: TaskSessionLog? = null,
    val sessionHistory: List<TaskSessionLog> = emptyList(),
    val conversationMessages: List<ConversationMessage> = emptyList(),
    val pendingConfirmation: PendingActionConfirmation? = null,
    val streamingReply: String = "",
    val errorMessage: String? = null,
    val isRunning: Boolean = false,
    val isCompacting: Boolean = false,
    val compactedCount: Int = 0,
    val hasCompactedSummary: Boolean = false,
    val compactionNotice: String? = null,
)

class AgentOrchestrator(
    context: Context,
    private val executionRouter: ExecutionRouter,
    private val modelClient: ModelClient,
    private val safetyPolicyEngine: SafetyPolicyEngine,
    private val taskLogRepository: TaskLogRepository,
    private val conversationRepository: ConversationRepository,
    private val settingsRepository: SettingsRepository,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val contextCompactor = ContextCompactor(modelClient)
    private val activeTurnId = AtomicLong(0L)
    private val compactionGeneration = AtomicLong(0L)
    private val historyLock = Any()
    private val conversationHistory = mutableListOf<ConversationMessage>()
    private var compactionState = CompactionState()
    private var lastUsageAnchorMessageIndex = 0
    private var historyEpoch = 0L
    private var skydiveStepIndex = 0
    private var skydiveSessionId: String? = null
    private val skydiveRecentActions = ArrayDeque<String>()
    private val skydiveReplyBuffer = StringBuilder()

    @Volatile
    private var contextExplicitlyCleared = false

    private val _state = MutableStateFlow(AgentRuntimeState(statusLabel = rt(R.string.rt_status_idle)))
    val state: StateFlow<AgentRuntimeState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var compactionJob: Job? = null

    @Volatile
    private var takeoverGate: CompletableDeferred<Unit>? = null

    @Volatile
    private var confirmationGate: CompletableDeferred<Boolean>? = null

    init {
        executionRouter.onActionVisual = { x, y, isClick ->
            OverlayStateBus.showPointer(x = x, y = y, clickPulse = isClick)
        }
        SkydiveSessionBus.onEvent = ::handleSkydiveEvent
        scope.launch {
            AppLocaleManager.languageFlow.drop(1).collect {
                val idle = rt(R.string.rt_status_idle)
                _state.update { current ->
                    if (!current.isRunning && !current.isCompacting && current.capsuleState == AgentCapsuleState.Idle) {
                        current.copy(statusLabel = idle)
                    } else {
                        current
                    }
                }
                val overlay = OverlayStateBus.state.value
                if (overlay.capsuleState == AgentCapsuleState.Idle) {
                    OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, idle, visible = overlay.capsuleVisible)
                }
            }
        }
        scope.launch {
            settingsRepository.settings
                .map { it.liuliumeiEasterEggEnabled }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    if (SkydiveSessionBus.isConnected()) {
                        val liveLabel = settingsRepository.liveControlStatusLabel(appContext)
                        _state.update { current ->
                            if (current.isRunning && current.capsuleState == AgentCapsuleState.Working) {
                                current.copy(statusLabel = liveLabel)
                            } else {
                                current
                            }
                        }
                        val overlay = OverlayStateBus.state.value
                        if (overlay.capsuleState == AgentCapsuleState.Working) {
                            OverlayStateBus.updateCapsule(AgentCapsuleState.Working, liveLabel, visible = overlay.capsuleVisible)
                        }
                    }
                }
        }
    }

    fun startTask(
        prompt: String,
        attachedImages: List<AttachedImage> = emptyList(),
        attachedAudioWav: ByteArray? = null,
        fromOverlay: Boolean = false,
    ) {
        val trimmedPrompt = prompt.trim()
        if (trimmedPrompt.isEmpty() && attachedImages.isEmpty() && attachedAudioWav == null) return

        // When continuing from the floating capsule after a restart or idle reset,
        // automatically attach to the most recent active conversation unless explicitly cleared.
        attachLatestConversationIfNeeded(fromOverlay)

        if (attachedImages.isEmpty() && attachedAudioWav == null) {
            val (isCompactCommand, customFocus) = parseCompactCommand(trimmedPrompt)
            if (isCompactCommand) {
                compactContext(customInstructions = customFocus)
                return
            }
        }

        val settings = settingsRepository.settings.value
        val target = settings.selectedTarget()
        if (target == null) {
            publishError(rt(R.string.rt_err_no_model_selected))
            return
        }
        val provider = target.provider
        if (!modelClient.credentials.hasCredential(provider)) {
            val hint = if (provider.authMode.isAccount) {
                rt(R.string.rt_err_provider_sign_in_required, provider.name)
            } else {
                rt(R.string.rt_err_provider_api_key_required, provider.name)
            }
            publishError(hint)
            return
        }

        if (target.isSkydiveModel) {
            startSkydiveTask(
                settings = settings,
                target = target,
                prompt = trimmedPrompt.ifEmpty { rt(R.string.rt_prompt_default_screen_assist) },
            )
            return
        }

        stopCurrentTurn()
        contextExplicitlyCleared = false

        val turnId = activeTurnId.incrementAndGet()

        executionRouter.rootAccelerationEnabled = settings.engine.rootAccelerationEnabled
        executionRouter.uiTreeDiffEnabled = settings.engine.uiTreeDiffEnabled
        OverlayStateBus.setOrangeGlow(settings.overlayVoice.orangeGlowEnabled)
        OverlayStateBus.setReplyWindowEnabled(settings.overlayVoice.replyWindowEnabled)

        val priorSession = _state.value.activeSession
        val priorHistorySnapshot = synchronized(historyLock) { conversationHistory.toList() }
        if (priorSession != null && (priorSession.steps.isNotEmpty() || !priorSession.finalReply.isNullOrBlank())) {
            val alreadySummarized = priorHistorySnapshot.lastOrNull()?.let {
                it.role == "assistant" && (
                    (!priorSession.finalReply.isNullOrBlank() && it.text.contains(priorSession.finalReply.take(40))) ||
                        it.text.contains("已执行 ${priorSession.steps.size} 步") ||
                        it.text.contains("Executed ${priorSession.steps.size} steps")
                    )
            } == true
            if (!alreadySummarized) {
                val summary = buildSessionProgressSummary(priorSession)
                if (summary.isNotBlank()) {
                    appendHistory("assistant", summary)
                }
            }
        }

        val modelLabel = "${provider.name} / ${target.model.displayName}"
        val displayPrompt = trimmedPrompt.ifEmpty {
            if (attachedImages.isNotEmpty()) rt(R.string.rt_attachment_image_label) else rt(R.string.rt_attachment_voice_label)
        }
        val archivedPriorSession = priorSession?.let { prior ->
            taskLogRepository.getSession(prior.id) ?: prior
        }
        val nextSessionHistory = if (archivedPriorSession != null) {
            val existing = _state.value.sessionHistory.filterNot { it.id == archivedPriorSession.id }
            (existing + archivedPriorSession).takeLast(MAX_SESSION_HISTORY)
        } else {
            _state.value.sessionHistory
        }
        val session = taskLogRepository.startSession(
            prompt = displayPrompt,
            modelLabel = modelLabel,
        )
        val allSessions = (nextSessionHistory + session).takeLast(MAX_SESSION_HISTORY)
        val (initialMessagesSnapshot, initialCompactionSnapshot) = synchronized(historyLock) {
            conversationHistory.toList() to compactionState
        }
        val conversationId = _state.value.activeConversationId
            ?.takeIf { conversationRepository.get(it) != null }
            ?: conversationRepository.create(
                title = session.prompt,
                messages = initialMessagesSnapshot,
                lastSession = session,
                sessions = allSessions,
                contextSummary = initialCompactionSnapshot.summary,
                compactedUpToIndex = initialCompactionSnapshot.compactedUpToIndex,
                compactedCount = initialCompactionSnapshot.compactedCount,
            ).id
        val (preservedMessages, priorHistoryEndIndex, currentCompaction) = synchronized(historyLock) {
            if (conversationHistory.lastOrNull()?.let { it.role == "user" && it.text == displayPrompt } != true) {
                conversationHistory += ConversationMessage(role = "user", text = displayPrompt)
                trimUiHistoryIfNeededLocked()
            }
            val endIdx = (conversationHistory.size - 1).coerceAtLeast(0)
            Triple(conversationHistory.toList(), endIdx, compactionState)
        }
        conversationRepository.updateSnapshot(
            id = conversationId,
            messages = preservedMessages,
            lastSession = session,
            lastUsage = _state.value.contextUsage,
            sessions = allSessions,
            contextSummary = currentCompaction.summary,
            compactedUpToIndex = currentCompaction.compactedUpToIndex,
            compactedCount = currentCompaction.compactedCount,
            updateCompaction = true,
        )
        taskLogRepository.log(LogLevel.Info, TAG, "Task started (turn=$turnId, model=$modelLabel)")

        val analyzingLabel = rt(R.string.rt_status_analyzing_screen)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Working,
                statusLabel = analyzingLabel,
                activeConversationId = conversationId,
                activeSession = session,
                sessionHistory = nextSessionHistory,
                conversationMessages = preservedMessages,
                pendingConfirmation = null,
                streamingReply = "",
                errorMessage = null,
                isRunning = true,
                isCompacting = false,
                compactedCount = currentCompaction.compactedCount,
                hasCompactedSummary = currentCompaction.hasSummary,
                compactionNotice = null,
            )
        }
        OverlayStateBus.updateCapsule(AgentCapsuleState.Working, analyzingLabel, visible = true)
        OverlayStateBus.updateReply("", visible = false, streaming = false)

        activeJob = scope.launch {
            runAgentLoop(
                turnId = turnId,
                sessionId = session.id,
                initialPrompt = trimmedPrompt.ifEmpty {
                    if (attachedImages.isNotEmpty()) rt(R.string.rt_prompt_default_image_assist)
                    else rt(R.string.rt_prompt_default_voice_assist)
                },
                initialImages = attachedImages,
                initialAudioWav = if (target.protocol.isGemini) attachedAudioWav else null,
                promptAlreadyPersisted = true,
                priorHistoryEndIndex = priorHistoryEndIndex,
            )
        }
    }

    fun compactContext(customInstructions: String? = null) {
        if (_state.value.isCompacting) {
            _state.update { it.copy(compactionNotice = rt(R.string.rt_compact_already_running)) }
            return
        }
        if (_state.value.isRunning) {
            _state.update { it.copy(compactionNotice = rt(R.string.rt_compact_wait_for_task)) }
            return
        }
        val snapshotMessages = synchronized(historyLock) { conversationHistory.toList() }
        if (snapshotMessages.isEmpty()) {
            _state.update { it.copy(compactionNotice = rt(R.string.rt_compact_no_context)) }
            return
        }

        val settings = settingsRepository.settings.value
        val target = resolveCompactionTarget(settings)
        if (target == null) {
            _state.update { it.copy(compactionNotice = rt(R.string.rt_compact_no_model_or_cred)) }
            return
        }

        val expectedConversationId = _state.value.activeConversationId
        val generation = compactionGeneration.incrementAndGet()
        compactionJob?.cancel()
        val compactingLabel = rt(R.string.rt_status_compacting_context)
        _state.update {
            it.copy(
                isCompacting = true,
                statusLabel = compactingLabel,
                compactionNotice = null,
                errorMessage = null,
            )
        }
        if (OverlayStateBus.state.value.capsuleVisible) {
            OverlayStateBus.updateCapsule(AgentCapsuleState.Working, compactingLabel, visible = true)
        }

        compactionJob = scope.launch {
            try {
                runConversationCompaction(
                    expectedConversationId = expectedConversationId,
                    target = target,
                    speedTier = settings.effectiveSpeedTier(),
                    endIndexOverride = null,
                    isManual = true,
                    isOverflowRecovery = false,
                    customInstructions = customInstructions?.trim()?.ifBlank { null },
                    updateStatusWhenDone = true,
                    generation = generation,
                )
            } catch (_: CancellationException) {
                if (compactionGeneration.get() == generation) {
                    _state.update {
                        if (it.isCompacting && !it.isRunning) {
                            it.copy(isCompacting = false, statusLabel = rt(R.string.rt_status_idle))
                        } else {
                            it.copy(isCompacting = false)
                        }
                    }
                }
            }
        }
    }

    fun dismissCompactionNotice() {
        _state.update { it.copy(compactionNotice = null) }
    }

    fun resumeAfterTakeover() {
        val gate = takeoverGate ?: return
        takeoverGate = null
        val sessionId = _state.value.activeSession?.id
        if (sessionId != null) {
            taskLogRepository.updateSessionStatus(sessionId, TaskSessionStatus.Running)
        }
        val resumingLabel = rt(R.string.rt_status_resuming)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Working,
                statusLabel = resumingLabel,
                activeSession = sessionId?.let { id -> taskLogRepository.getSession(id) } ?: it.activeSession,
            )
        }
        OverlayStateBus.updateCapsule(AgentCapsuleState.Working, resumingLabel, visible = true)
        gate.complete(Unit)
    }

    fun approvePendingAction(approved: Boolean) {
        val gate = confirmationGate ?: return
        confirmationGate = null
        val sessionId = _state.value.activeSession?.id
        if (sessionId != null) {
            taskLogRepository.updateSessionStatus(sessionId, TaskSessionStatus.Running)
        }
        val nextLabel = if (approved) rt(R.string.rt_status_executing) else rt(R.string.rt_status_replanning)
        _state.update {
            it.copy(
                pendingConfirmation = null,
                capsuleState = AgentCapsuleState.Working,
                statusLabel = nextLabel,
                activeSession = sessionId?.let { id -> taskLogRepository.getSession(id) } ?: it.activeSession,
            )
        }
        OverlayStateBus.updateCapsule(
            AgentCapsuleState.Working,
            nextLabel,
            visible = true,
        )
        gate.complete(approved)
    }

    fun stopCurrentTurn() {
        val prevTurn = activeTurnId.getAndIncrement()
        activeJob?.cancel()
        activeJob = null
        cancelBackgroundCompaction()
        takeoverGate?.cancel()
        takeoverGate = null
        confirmationGate?.cancel()
        confirmationGate = null

        if (SkydiveSessionBus.active.value) {
            SkydiveSessionBus.stop(appContext)
        }
        skydiveSessionId = null

        val sessionId = _state.value.activeSession?.id
        if (sessionId != null && _state.value.isRunning) {
            taskLogRepository.updateSessionStatus(
                sessionId = sessionId,
                status = TaskSessionStatus.Cancelled,
                finishedAt = System.currentTimeMillis(),
            )
            taskLogRepository.log(LogLevel.Info, TAG, "Turn $prevTurn cancelled by user")
        }

        val idleLabel = rt(R.string.rt_status_idle)
        OverlayStateBus.hidePointer()
        OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, idleLabel, visible = OverlayStateBus.state.value.capsuleVisible)
        OverlayStateBus.updateReply(_state.value.streamingReply, visible = false, streaming = false)

        val updatedSession = sessionId?.let { id -> taskLogRepository.getSession(id) } ?: _state.value.activeSession
        persistActiveConversationSnapshot(updatedSession)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Idle,
                statusLabel = idleLabel,
                pendingConfirmation = null,
                isRunning = false,
                isCompacting = false,
                activeSession = updatedSession,
            )
        }

        scope.launch {
            runCatching { executionRouter.cancelTurn(prevTurn) }.onFailure { }
        }
    }

    private fun startSkydiveTask(
        settings: io.bk.nekodive.data.AppSettings,
        target: io.bk.nekodive.data.provider.ProviderModelTarget,
        prompt: String,
    ) {
        val provider = target.provider
        val modelSlug = target.model.modelId
        executionRouter.rootAccelerationEnabled = settings.engine.rootAccelerationEnabled
        executionRouter.uiTreeDiffEnabled = settings.engine.uiTreeDiffEnabled
        OverlayStateBus.setOrangeGlow(settings.overlayVoice.orangeGlowEnabled)
        OverlayStateBus.setReplyWindowEnabled(settings.overlayVoice.replyWindowEnabled)

        if (SkydiveSessionBus.isConnected() && SkydiveSessionBus.currentModelSlug() == modelSlug) {
            val sent = SkydiveSessionBus.sendInstruction(prompt)
            if (sent) {
                appendHistory("user", prompt)
                val liveLabel = settingsRepository.liveControlStatusLabel(appContext)
                _state.update {
                    it.copy(
                        capsuleState = AgentCapsuleState.Working,
                        statusLabel = liveLabel,
                        errorMessage = null,
                        isRunning = true,
                    )
                }
                OverlayStateBus.updateCapsule(AgentCapsuleState.Working, liveLabel, visible = true)
                return
            }
        }

        val requester = SkydiveSessionBus.onRequestProjection
        if (requester == null) {
            publishError(rt(R.string.rt_err_skydive_share_from_main))
            return
        }

        val priorSession = _state.value.activeSession
        val (priorHistory, priorCompaction, uncompactedHistory) = synchronized(historyLock) {
            val all = conversationHistory.toList()
            val comp = compactionState
            val safeStart = comp.compactedUpToIndex.coerceIn(0, all.size)
            Triple(all, comp, all.subList(safeStart, all.size))
        }
        val sessionContext = buildSkydiveSessionContext(
            goal = prompt,
            contextSummary = priorCompaction.summary,
            history = uncompactedHistory,
            previousSteps = priorSession?.steps.orEmpty(),
        )

        stopCurrentTurn()
        contextExplicitlyCleared = false
        val modelLabel = "${provider.name} / ${target.model.displayName}"
        val archivedPriorSession = priorSession?.let { prior ->
            taskLogRepository.getSession(prior.id) ?: prior
        }
        val nextSessionHistory = if (archivedPriorSession != null) {
            val existing = _state.value.sessionHistory.filterNot { it.id == archivedPriorSession.id }
            (existing + archivedPriorSession).takeLast(MAX_SESSION_HISTORY)
        } else {
            _state.value.sessionHistory
        }
        val session = taskLogRepository.startSession(prompt = prompt, modelLabel = modelLabel)
        val allSessions = (nextSessionHistory + session).takeLast(MAX_SESSION_HISTORY)
        val conversationId = _state.value.activeConversationId
            ?.takeIf { conversationRepository.get(it) != null }
            ?: conversationRepository.create(
                title = session.prompt,
                messages = priorHistory,
                lastSession = session,
                sessions = allSessions,
                contextSummary = priorCompaction.summary,
                compactedUpToIndex = priorCompaction.compactedUpToIndex,
                compactedCount = priorCompaction.compactedCount,
            ).id
        skydiveSessionId = session.id
        skydiveStepIndex = 0
        synchronized(skydiveRecentActions) { skydiveRecentActions.clear() }
        skydiveReplyBuffer.setLength(0)
        val reasoningWire = SkydiveModels.resolveReasoningWire(settings.effectiveReasoningEffort())

        val waitingShareLabel = rt(R.string.rt_status_waiting_screen_share)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Working,
                statusLabel = waitingShareLabel,
                activeConversationId = conversationId,
                activeSession = session,
                sessionHistory = nextSessionHistory,
                pendingConfirmation = null,
                streamingReply = "",
                errorMessage = null,
                isRunning = true,
            )
        }
        appendHistory("user", prompt)
        OverlayStateBus.updateCapsule(AgentCapsuleState.Working, waitingShareLabel, visible = true)

        requester.invoke { resultCode, data ->
            if (resultCode != android.app.Activity.RESULT_OK) {
                taskLogRepository.updateSessionStatus(
                    sessionId = session.id,
                    status = TaskSessionStatus.Cancelled,
                    finishedAt = System.currentTimeMillis(),
                )
                skydiveSessionId = null
                val cancelledSession = taskLogRepository.getSession(session.id) ?: _state.value.activeSession
                persistActiveConversationSnapshot(cancelledSession)
                val idleLabel = rt(R.string.rt_status_idle)
                _state.update {
                    it.copy(
                        capsuleState = AgentCapsuleState.Idle,
                        statusLabel = idleLabel,
                        isRunning = false,
                        errorMessage = rt(R.string.rt_err_screen_share_cancelled),
                        activeSession = cancelledSession,
                    )
                }
                OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, idleLabel, visible = OverlayStateBus.state.value.capsuleVisible)
                return@invoke
            }
            SkydiveSessionBus.start(
                appContext,
                SkydiveSessionRequest(
                    resultCode = resultCode,
                    data = data,
                    provider = provider,
                    modelSlug = modelSlug,
                    reasoningEffort = reasoningWire,
                    initialPrompt = prompt,
                    sessionContext = sessionContext,
                ),
            )
        }
    }

    private fun handleSkydiveEvent(event: SkydiveEvent) {
        val sessionId = skydiveSessionId
        when (event) {
            is SkydiveEvent.Phase -> {
                _state.update { it.copy(capsuleState = AgentCapsuleState.Working, statusLabel = event.label, isRunning = true) }
            }
            is SkydiveEvent.Connected -> {
                taskLogRepository.log(LogLevel.Info, TAG, "Skydive connected: ${event.sessionId}")
            }
            is SkydiveEvent.ActionExecuted -> {
                if (sessionId != null) {
                    skydiveStepIndex++
                    synchronized(skydiveRecentActions) {
                        skydiveRecentActions.addLast(event.summary)
                        while (skydiveRecentActions.size > MAX_RECENT_SKYDIVE_ACTIONS) {
                            skydiveRecentActions.removeFirst()
                        }
                    }
                    taskLogRepository.appendStep(
                        sessionId = sessionId,
                        step = TaskStepLog(
                            stepIndex = skydiveStepIndex,
                            actionType = "skydive",
                            summary = event.summary,
                            tier = "Skydive",
                            success = event.succeeded,
                            detail = event.detail,
                        ),
                    )
                    val updated = taskLogRepository.getSession(sessionId) ?: _state.value.activeSession
                    if (skydiveStepIndex == 1 ||
                        !event.succeeded ||
                        skydiveStepIndex % SKYDIVE_SNAPSHOT_INTERVAL_STEPS == 0
                    ) {
                        persistActiveConversationSnapshot(updated)
                    }
                    _state.update {
                        it.copy(activeSession = updated)
                    }
                }
                if (settingsRepository.settings.value.overlayVoice.replyWindowEnabled &&
                    skydiveReplyBuffer.isEmpty()
                ) {
                    OverlayStateBus.updateReply(event.summary, visible = true, streaming = true)
                }
            }
            is SkydiveEvent.ReplyText -> {
                val text = if (event.isDelta) {
                    skydiveReplyBuffer.append(event.text)
                    skydiveReplyBuffer.toString()
                } else {
                    skydiveReplyBuffer.setLength(0)
                    skydiveReplyBuffer.append(event.text)
                    event.text
                }
                _state.update { it.copy(streamingReply = text) }
                if (settingsRepository.settings.value.overlayVoice.replyWindowEnabled) {
                    OverlayStateBus.updateReply(text, visible = true, streaming = event.isDelta)
                }
            }
            is SkydiveEvent.Error -> {
                publishError(event.message)
                persistActiveConversationSnapshot()
            }
            is SkydiveEvent.Closed -> {
                val reply = skydiveReplyBuffer.toString().trim().ifBlank { event.reason }
                val stepCount = skydiveStepIndex
                val recentSummary = synchronized(skydiveRecentActions) {
                    skydiveRecentActions.toList().takeLast(5).joinToString(" -> ")
                }
                if (sessionId != null) {
                    taskLogRepository.updateSessionStatus(
                        sessionId = sessionId,
                        status = TaskSessionStatus.Completed,
                        finalReply = reply,
                        finishedAt = System.currentTimeMillis(),
                    )
                    skydiveSessionId = null
                }
                val finished = sessionId?.let { id -> taskLogRepository.getSession(id) } ?: _state.value.activeSession
                if (stepCount > 0 || skydiveReplyBuffer.isNotEmpty()) {
                    val assistantNote = buildString {
                        append(reply)
                        if (stepCount > 0) {
                            if (recentSummary.isNotEmpty()) {
                                append(rt(R.string.rt_session_steps_with_recent_suffix, stepCount, recentSummary))
                            } else {
                                append(rt(R.string.rt_session_steps_suffix, stepCount))
                            }
                        }
                    }
                    appendHistory("assistant", assistantNote)
                }
                synchronized(skydiveRecentActions) { skydiveRecentActions.clear() }
                persistActiveConversationSnapshot(finished)
                val idleLabel = rt(R.string.rt_status_idle)
                OverlayStateBus.hidePointer()
                OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, idleLabel, visible = OverlayStateBus.state.value.capsuleVisible)
                OverlayStateBus.updateReply(
                    reply,
                    visible = false,
                    streaming = false,
                )
                _state.update {
                    it.copy(
                        capsuleState = AgentCapsuleState.Idle,
                        statusLabel = idleLabel,
                        isRunning = false,
                        streamingReply = finished?.finalReply ?: reply,
                        activeSession = finished,
                    )
                }
            }
        }
    }

    fun clearContext() {
        stopCurrentTurn()
        contextExplicitlyCleared = true
        synchronized(skydiveRecentActions) { skydiveRecentActions.clear() }
        synchronized(historyLock) {
            conversationHistory.clear()
            compactionState = CompactionState()
            lastUsageAnchorMessageIndex = 0
            historyEpoch++
        }
        executionRouter.resetUiTreeDiff()
        OverlayStateBus.updateReply("", visible = false, streaming = false)
        _state.update {
            it.copy(
                contextUsage = TokenUsage(),
                activeConversationId = null,
                activeSession = null,
                sessionHistory = emptyList(),
                conversationMessages = emptyList(),
                streamingReply = "",
                errorMessage = null,
                isCompacting = false,
                compactedCount = 0,
                hasCompactedSummary = false,
                compactionNotice = null,
            )
        }
    }

    fun openConversation(conversationId: String) {
        val record = conversationRepository.get(conversationId) ?: return
        stopCurrentTurn()
        contextExplicitlyCleared = false
        val (restoredMessages, restoredCompaction) = synchronized(historyLock) {
            conversationHistory.clear()
            val loaded = record.messages.takeLast(MAX_UI_HISTORY_MESSAGES)
            val trimmedPrefix = (record.messages.size - loaded.size).coerceAtLeast(0)
            conversationHistory.addAll(loaded)
            val restoredIndex = (record.compactedUpToIndex - trimmedPrefix).coerceIn(0, conversationHistory.size)
            val comp = CompactionState(
                summary = record.contextSummary?.takeIf(String::isNotBlank),
                compactedUpToIndex = restoredIndex,
                compactedCount = record.compactedCount.coerceAtLeast(0),
            )
            compactionState = comp
            lastUsageAnchorMessageIndex = conversationHistory.size
            historyEpoch++
            conversationHistory.toList() to comp
        }
        executionRouter.resetUiTreeDiff()
        OverlayStateBus.updateReply("", visible = false, streaming = false)
        val hydratedSessions = record.resolvedSessions().map { saved ->
            taskLogRepository.getSession(saved.id) ?: saved
        }.mapIndexed { idx, session ->
            val isLast = idx == record.resolvedSessions().lastIndex
            if (isLast && (session.status == TaskSessionStatus.Running ||
                    session.status == TaskSessionStatus.WaitingTakeover ||
                    session.status == TaskSessionStatus.WaitingConfirmation)
            ) {
                session.copy(
                    status = TaskSessionStatus.Cancelled,
                    finishedAt = session.finishedAt ?: session.startedAt,
                )
            } else {
                session
            }
        }
        val restoredSession = hydratedSessions.lastOrNull()
        val restoredHistory = if (hydratedSessions.size > 1) hydratedSessions.dropLast(1) else emptyList()
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Idle,
                statusLabel = rt(R.string.rt_status_idle),
                contextUsage = record.restoredUsage(),
                activeConversationId = record.id,
                activeSession = restoredSession,
                sessionHistory = restoredHistory,
                conversationMessages = restoredMessages,
                pendingConfirmation = null,
                streamingReply = restoredSession?.finalReply.orEmpty(),
                errorMessage = null,
                isRunning = false,
                isCompacting = false,
                compactedCount = restoredCompaction.compactedCount,
                hasCompactedSummary = restoredCompaction.hasSummary,
                compactionNotice = null,
            )
        }
    }

    fun onConversationDeleted(conversationId: String) {
        if (_state.value.activeConversationId == conversationId) {
            clearContext()
        }
    }

    private suspend fun runAgentLoop(
        turnId: Long,
        sessionId: String,
        initialPrompt: String,
        initialImages: List<AttachedImage>,
        initialAudioWav: ByteArray?,
        promptAlreadyPersisted: Boolean = false,
        priorHistoryEndIndex: Int = synchronized(historyLock) { conversationHistory.size },
    ) {
        val stepHistory = mutableListOf<ConversationMessage>()
        var stepCompactedSummary: String? = null
        var stepIndex = 0
        var nextPrompt = initialPrompt
        var pendingStepUserFeedback: String? = null
        var imagesForStep = initialImages
        var audioForStep = initialAudioWav
        var lastTopPackage: String? = null
        var emptyActionStreak = 0
        var failureStreak = 0
        var repeatedActionStreak = 0
        var cleanSuccessStreak = 0
        var lastActionSignature: String? = null
        var lastScreenshotBytes: Int = -1
        var historyPersistedUserGoal = promptAlreadyPersisted
        var emptyUiTreeStreak = 0
        var a11ySkipRemaining = 0
        var backoffPackage: String? = null
        var lastStepUsage: TokenUsage? = null

        try {
            // Checkpoint 1 (pre-turn): auto-compact prior cross-turn history before step 1 if over threshold.
            val preTurnSettings = settingsRepository.settings.value
            val preTurnTarget = preTurnSettings.selectedTarget()
            if (preTurnTarget != null && !preTurnTarget.isSkydiveModel && priorHistoryEndIndex > 0) {
                val preTurnWindow = resolveContextWindow(preTurnTarget)
                val pendingImageTokens = initialImages.size * ContextCompactor.DEFAULT_SCREENSHOT_TOKENS
                val preTurnTokens = synchronized(historyLock) {
                    val priorSlice = conversationHistory.subList(
                        0,
                        priorHistoryEndIndex.coerceIn(0, conversationHistory.size),
                    )
                    contextCompactor.estimateActiveContextTokens(
                        lastUsage = _state.value.contextUsage,
                        allMessages = priorSlice,
                        compactionState = compactionState,
                        usageAnchorIndex = lastUsageAnchorMessageIndex,
                        pendingPrompt = initialPrompt,
                        pendingImageTokens = pendingImageTokens,
                    )
                }
                if (contextCompactor.shouldAutoCompact(preTurnTokens, preTurnWindow)) {
                    updateWorkingStatus(turnId, rt(R.string.rt_status_auto_compacting_context))
                    _state.update { it.copy(isCompacting = true) }
                    runConversationCompaction(
                        expectedConversationId = _state.value.activeConversationId,
                        target = preTurnTarget,
                        speedTier = preTurnSettings.effectiveSpeedTier(),
                        endIndexOverride = priorHistoryEndIndex,
                        isManual = false,
                        isOverflowRecovery = false,
                        customInstructions = null,
                        updateStatusWhenDone = false,
                    )
                    if (!isTurnActive(turnId)) return
                }
            }

            var priorHistory = buildModelPriorHistory(priorHistoryEndIndex)

            while (isTurnActive(turnId)) {
                stepIndex++
                val stepStart = System.currentTimeMillis()
                val settings = settingsRepository.settings.value
                val target = settings.selectedTarget() ?: error(rt(R.string.rt_err_no_model_available))
                val contextWindow = resolveContextWindow(target)

                val skipInitialObserve = stepIndex == 1 &&
                    imagesForStep.isEmpty() &&
                    audioForStep == null &&
                    shouldSkipInitialObservation(nextPrompt)
                val observeMs: Long
                val observation: ScreenObservation?
                if (skipInitialObserve) {
                    observeMs = 0L
                    observation = null
                    taskLogRepository.log(
                        LogLevel.Info,
                        TAG,
                        "Observed step=$stepIndex skipped (pure conversational prompt)",
                    )
                } else {
                    updateWorkingStatus(turnId, rt(R.string.rt_status_observing_screen, stepIndex))
                    val inBrowserOrGame = isBrowserOrGamePackage(lastTopPackage)
                    val sameBackoffPkg = !lastTopPackage.isNullOrBlank() && lastTopPackage == backoffPackage
                    val shouldIncludeUiTree = if (inBrowserOrGame && sameBackoffPkg && a11ySkipRemaining > 0) {
                        a11ySkipRemaining--
                        false
                    } else {
                        true
                    }
                    val uiTreeTimeoutMs = if (inBrowserOrGame) {
                        BROWSER_GAME_UI_TREE_TIMEOUT_MS
                    } else {
                        DEFAULT_UI_TREE_TIMEOUT_MS
                    }
                    val observeStart = System.currentTimeMillis()
                    val rawObservation = executionRouter.observe(
                        includeScreenshot = true,
                        useUiTreeDiff = settings.engine.uiTreeDiffEnabled,
                        turnId = turnId,
                        includeUiTree = shouldIncludeUiTree,
                        uiTreeTimeoutMs = uiTreeTimeoutMs,
                    )
                    if (!isTurnActive(turnId)) return
                    observeMs = System.currentTimeMillis() - observeStart
                    val observedPkg = rawObservation.topPackage ?: lastTopPackage
                    if (observedPkg != backoffPackage) {
                        backoffPackage = observedPkg
                        emptyUiTreeStreak = 0
                        a11ySkipRemaining = 0
                    }
                    lastTopPackage = observedPkg
                    val hasUiTree = !rawObservation.uiTreeText.isNullOrBlank()
                    if (shouldIncludeUiTree) {
                        if (hasUiTree) {
                            emptyUiTreeStreak = 0
                            a11ySkipRemaining = 0
                        } else if (isBrowserOrGamePackage(observedPkg)) {
                            emptyUiTreeStreak++
                            if (emptyUiTreeStreak >= A11Y_BACKOFF_FAILURE_THRESHOLD) {
                                a11ySkipRemaining = A11Y_BACKOFF_SKIP_STEPS
                            }
                        }
                    }
                    taskLogRepository.log(
                        LogLevel.Info,
                        TAG,
                        "Observed step=$stepIndex in ${observeMs}ms (backend=${rawObservation.backendUsed}, hasImage=${rawObservation.jpegBytes != null}, hasUiTree=$hasUiTree, uiTreeReq=$shouldIncludeUiTree, pkg=${rawObservation.topPackage ?: "-"}, uiTimeout=${uiTreeTimeoutMs}ms)",
                    )
                    observation = rawObservation.copy(
                        uiTreeText = safetyPolicyEngine.sanitizeObservationText(rawObservation.uiTreeText),
                    )
                }

                // Checkpoint 2 (mid-turn): compact long loop or cross-turn history before next LLM call if over threshold.
                if (stepIndex > 1) {
                    val obsImageTokens = if (observation?.jpegBytes != null && target.model.supportsVision) {
                        ContextCompactor.estimateImageTokens(
                            width = observation.imageWidth,
                            height = observation.imageHeight,
                            protocol = target.protocol,
                        )
                    } else {
                        0
                    }
                    val obsTextTokens = observation?.uiTreeText?.let(ContextCompactor::estimateTextTokens) ?: 0
                    val stepExtra = buildList {
                        stepCompactedSummary?.takeIf(String::isNotBlank)?.let {
                            add(ConversationMessage(role = "user", text = ContextCompactor.formatInjectedSummary(it)))
                        }
                        addAll(stepHistory)
                    }
                    val midTurnTokens = synchronized(historyLock) {
                        val priorSlice = conversationHistory.subList(
                            0,
                            priorHistoryEndIndex.coerceIn(0, conversationHistory.size),
                        )
                        contextCompactor.estimateActiveContextTokens(
                            lastUsage = lastStepUsage ?: _state.value.contextUsage,
                            allMessages = priorSlice,
                            compactionState = compactionState,
                            usageAnchorIndex = lastUsageAnchorMessageIndex,
                            extraMessages = stepExtra,
                            pendingPrompt = nextPrompt,
                            pendingImageTokens = obsImageTokens,
                        ) + obsTextTokens
                    }
                    if (contextCompactor.shouldAutoCompact(midTurnTokens, contextWindow)) {
                        if (stepHistory.size > KEEP_RECENT_STEP_MESSAGES) {
                            stepCompactedSummary = compactStepHistorySlice(
                                turnId = turnId,
                                target = target,
                                speedTier = settings.effectiveSpeedTier(),
                                taskGoal = initialPrompt,
                                previousSummary = stepCompactedSummary,
                                stepHistory = stepHistory,
                                keepRecent = KEEP_RECENT_STEP_MESSAGES,
                                lastTopPackage = lastTopPackage,
                            )
                            if (!isTurnActive(turnId)) return
                        }
                        val hasUncompactedPrior = synchronized(historyLock) {
                            compactionState.compactedUpToIndex < priorHistoryEndIndex
                        }
                        if (hasUncompactedPrior) {
                            updateWorkingStatus(turnId, rt(R.string.rt_status_auto_compacting_context))
                            _state.update { it.copy(isCompacting = true) }
                            val midResult = runConversationCompaction(
                                expectedConversationId = _state.value.activeConversationId,
                                target = target,
                                speedTier = settings.effectiveSpeedTier(),
                                endIndexOverride = priorHistoryEndIndex,
                                isManual = false,
                                isOverflowRecovery = false,
                                customInstructions = null,
                                updateStatusWhenDone = false,
                            )
                            if (!isTurnActive(turnId)) return
                            if (midResult is CompactionResult.Compacted) {
                                priorHistory = buildModelPriorHistory(priorHistoryEndIndex)
                            }
                        }
                    }
                }

                updateWorkingStatus(turnId, rt(R.string.rt_status_thinking, stepIndex))
                val streamBuffer = StringBuilder()
                val friction = (failureStreak + emptyActionStreak + repeatedActionStreak).coerceAtLeast(0)
                val stepEffort = resolveStepReasoningEffort(
                    settings = settings,
                    target = target,
                    friction = friction,
                )
                val stepImages = imagesForStep
                val stepAudio = audioForStep
                imagesForStep = emptyList()
                audioForStep = null

                val requestStart = System.currentTimeMillis()
                var turnResult: ModelTurnResult? = null
                var overflowRecoveredThisStep = false
                while (turnResult == null) {
                    val requestHistory = buildLoopHistory(
                        priorHistory = priorHistory,
                        initialPrompt = initialPrompt,
                        stepSummary = stepCompactedSummary,
                        stepHistory = stepHistory,
                        stepIndex = stepIndex,
                    )
                    val request = ModelTurnRequest(
                        target = target,
                        reasoningEffort = stepEffort,
                        speedTier = settings.effectiveSpeedTier(),
                        systemPrompt = safetyPolicyEngine.buildSystemPrompt(settings.engine.confirmationMode),
                        userPrompt = nextPrompt,
                        history = requestHistory,
                        observation = observation,
                        attachedImages = stepImages,
                        audioWavBytes = stepAudio,
                    )
                    taskLogRepository.log(
                        LogLevel.Info,
                        TAG,
                        "Model request step=$stepIndex model=${target.model.modelId} speed=${request.speedTier.wireValue ?: "standard"} effort=${request.reasoningEffort.wireValue} adaptive=${settings.adaptiveThinking} friction=$friction",
                    )
                    streamBuffer.setLength(0)
                    try {
                        turnResult = modelClient.runTurn(request) { delta ->
                            if (!isTurnActive(turnId)) return@runTurn
                            streamBuffer.append(delta)
                            val text = streamBuffer.toString()
                            _state.update { it.copy(streamingReply = text) }
                            if (settings.overlayVoice.replyWindowEnabled) {
                                OverlayStateBus.updateReply(text, visible = true, streaming = true)
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        val knownTokens = maxOf(
                            lastStepUsage?.totalTokens ?: 0,
                            _state.value.contextUsage.totalTokens,
                            ContextCompactor.estimateHistoryTokens(requestHistory) +
                                ContextCompactor.estimateTextTokens(nextPrompt),
                        )
                        if (overflowRecoveredThisStep ||
                            !contextCompactor.isContextOverflowError(t, knownTokens, contextWindow)
                        ) {
                            throw t
                        }
                        overflowRecoveredThisStep = true
                        taskLogRepository.log(
                            LogLevel.Warn,
                            TAG,
                            "Context overflow detected on step=$stepIndex; running emergency compaction and retrying once",
                        )
                        updateWorkingStatus(turnId, rt(R.string.rt_status_overflow_compacting))
                        _state.update { it.copy(isCompacting = true) }
                        var shrunk = false
                        if (stepHistory.size > OVERFLOW_KEEP_RECENT_STEP_MESSAGES) {
                            val beforeStepTokens = ContextCompactor.estimateHistoryTokens(
                                stepHistory,
                                stepCompactedSummary,
                            )
                            stepCompactedSummary = compactStepHistorySlice(
                                turnId = turnId,
                                target = target,
                                speedTier = settings.effectiveSpeedTier(),
                                taskGoal = initialPrompt,
                                previousSummary = stepCompactedSummary,
                                stepHistory = stepHistory,
                                keepRecent = OVERFLOW_KEEP_RECENT_STEP_MESSAGES,
                                lastTopPackage = lastTopPackage,
                            )
                            if (!isTurnActive(turnId)) return
                            val afterStepTokens = ContextCompactor.estimateHistoryTokens(
                                stepHistory,
                                stepCompactedSummary,
                            )
                            if (afterStepTokens < beforeStepTokens) shrunk = true
                        }
                        val hasPriorToCompact = synchronized(historyLock) {
                            compactionState.compactedUpToIndex < priorHistoryEndIndex
                        }
                        if (hasPriorToCompact) {
                            val recovery = runConversationCompaction(
                                expectedConversationId = _state.value.activeConversationId,
                                target = target,
                                speedTier = settings.effectiveSpeedTier(),
                                endIndexOverride = priorHistoryEndIndex,
                                isManual = false,
                                isOverflowRecovery = true,
                                customInstructions = null,
                                updateStatusWhenDone = false,
                            )
                            if (!isTurnActive(turnId)) return
                            if (recovery is CompactionResult.Compacted) {
                                priorHistory = buildModelPriorHistory(priorHistoryEndIndex)
                                shrunk = true
                            }
                        } else {
                            _state.update { it.copy(isCompacting = false) }
                        }
                        if (!shrunk) {
                            throw t
                        }
                        updateWorkingStatus(turnId, rt(R.string.rt_status_thinking, stepIndex))
                    }
                }
                val result = turnResult
                if (!isTurnActive(turnId)) return
                val modelMs = System.currentTimeMillis() - requestStart
                taskLogRepository.log(
                    LogLevel.Info,
                    TAG,
                    "Model reply step=$stepIndex in ${modelMs}ms (chars=${result.replyText.length}, actions=${result.actions.size})",
                )

                lastStepUsage = result.usage
                if (result.usage.totalTokens > 0) {
                    synchronized(historyLock) {
                        lastUsageAnchorMessageIndex = conversationHistory.size
                    }
                }
                _state.update { it.copy(contextUsage = result.usage) }
                if (result.replyText.isNotBlank()) {
                    _state.update { it.copy(streamingReply = result.replyText) }
                    if (settings.overlayVoice.replyWindowEnabled) {
                        OverlayStateBus.updateReply(result.replyText, visible = true, streaming = false)
                    }
                }

                if (!historyPersistedUserGoal) {
                    appendHistory("user", initialPrompt)
                    historyPersistedUserGoal = true
                }
                pendingStepUserFeedback?.let { feedback ->
                    stepHistory += ConversationMessage(role = "user", text = feedback)
                    pendingStepUserFeedback = null
                }

                val shouldNudge = result.actions.isEmpty() && shouldContinueAfterEmptyActions(
                    initialPrompt = initialPrompt,
                    replyText = result.replyText,
                    stepIndex = stepIndex,
                    skipInitialObserve = skipInitialObserve,
                    confirmationMode = settings.engine.confirmationMode,
                    emptyActionStreak = emptyActionStreak,
                )
                if (shouldNudge) {
                    emptyActionStreak++
                    taskLogRepository.log(
                        LogLevel.Info,
                        TAG,
                        "Model returned no actions on step=$stepIndex (streak=$emptyActionStreak/$MAX_CONSECUTIVE_EMPTY_ACTION_NUDGES); continuing loop",
                    )
                    val nudgeAssistant = result.replyText.trim()
                        .take(MAX_STEP_REPLY_HISTORY_CHARS)
                        .ifBlank { "(no tool call emitted)" }
                    stepHistory += ConversationMessage(role = "assistant", text = nudgeAssistant)
                    val nudgeText = "Task is still in progress. Re-observe the current screen and immediately call the next tool action toward the goal: \"$initialPrompt\". Do not reply with plain text only; call finish only when the goal is genuinely achieved or blocked."
                    pendingStepUserFeedback = nudgeText
                    stepCompactedSummary = compactStepHistoryIfNeeded(
                        turnId = turnId,
                        target = target,
                        speedTier = settings.effectiveSpeedTier(),
                        taskGoal = initialPrompt,
                        stepHistory = stepHistory,
                        previousSummary = stepCompactedSummary,
                        lastTopPackage = lastTopPackage,
                    )
                    logStepBreakdown(
                        stepIndex = stepIndex,
                        observeMs = observeMs,
                        modelMs = modelMs,
                        actionMs = 0L,
                        usage = result.usage,
                        stepTotalMs = System.currentTimeMillis() - stepStart,
                    )
                    nextPrompt = nudgeText
                    continue
                }

                val actions = if (result.actions.isEmpty()) {
                    listOf(AgentAction.Finish(result.replyText.ifBlank { rt(R.string.rt_agent_done_default) }))
                } else {
                    emptyActionStreak = 0
                    result.actions
                }

                val feedbackLines = mutableListOf<String>()
                var actionMs = 0L
                var stepHadFailure = false
                val stepTier = observation?.backendUsed?.name ?: "NoScreen"
                val curScreenshotBytes = observation?.jpegBytes?.size ?: -1
                val screenBarelyChanged = curScreenshotBytes > 0 && lastScreenshotBytes > 0 &&
                    kotlin.math.abs(curScreenshotBytes - lastScreenshotBytes) <= maxOf(128, lastScreenshotBytes / 50)
                lastScreenshotBytes = curScreenshotBytes
                val stepActionSignature = actions.joinToString("|") { stallActionSignature(it) }
                if (stepActionSignature == lastActionSignature || (stepIndex > 1 && screenBarelyChanged && actions.none { it is AgentAction.Wait || it is AgentAction.Finish })) {
                    repeatedActionStreak++
                } else {
                    repeatedActionStreak = 0
                    lastActionSignature = stepActionSignature
                }

                for (idx in actions.indices) {
                    val action = actions[idx]
                    if (!isTurnActive(turnId)) return

                    val decision = safetyPolicyEngine.classify(
                        action = action,
                        observation = observation,
                        confirmationMode = settings.engine.confirmationMode,
                    )

                    if (action is AgentAction.Finish) {
                        val finalText = action.reply.ifBlank {
                            result.replyText.ifBlank { rt(R.string.rt_agent_task_completed_default) }
                        }
                        appendHistory("assistant", finalText)
                        recordStep(sessionId, stepIndex, action, stepTier, true, finalText)
                        logStepBreakdown(
                            stepIndex = stepIndex,
                            observeMs = observeMs,
                            modelMs = modelMs,
                            actionMs = actionMs,
                            usage = result.usage,
                            stepTotalMs = System.currentTimeMillis() - stepStart,
                        )
                        finishSession(turnId, sessionId, finalText)
                        return
                    }

                    if (safetyPolicyEngine.requiresTakeover(decision)) {
                        recordStep(sessionId, stepIndex, action, "Takeover", true, decision.reason)
                        waitForTakeover(turnId, sessionId, decision.reason)
                        if (!isTurnActive(turnId)) return
                        feedbackLines += "User completed manual takeover for: ${decision.reason}. Re-observe screen."
                        break
                    }

                    if (safetyPolicyEngine.requiresUserConfirmation(decision, settings.engine.confirmationMode)) {
                        val approved = waitForConfirmation(turnId, sessionId, action, decision)
                        if (!isTurnActive(turnId)) return
                        if (!approved) {
                            recordStep(
                                sessionId,
                                stepIndex,
                                action,
                                "Denied",
                                false,
                                rt(R.string.rt_safety_user_denied),
                            )
                            feedbackLines += "User denied action (${actionSummary(action)}). Choose a safer alternative or finish."
                            break
                        }
                    }

                    if (observation == null && requiresScreenObservation(action)) {
                        recordStep(sessionId, stepIndex, action, "NoScreen", false, "No screen observation available")
                        feedbackLines += "No screen observation was captured on this step; re-observing screen."
                        break
                    }

                    updateWorkingStatus(turnId, actionSummary(action))
                    val settleSeq = executionRouter.currentUiActivitySequence()
                    val actionStart = System.currentTimeMillis()
                    val ok = executeAction(action, observation, turnId)
                    actionMs += System.currentTimeMillis() - actionStart
                    if (!ok) stepHadFailure = true
                    if (!isTurnActive(turnId)) return
                    recordStep(
                        sessionId = sessionId,
                        stepIndex = stepIndex,
                        action = action,
                        tier = stepTier,
                        success = ok,
                        detail = action.reason.ifBlank { null },
                    )
                    feedbackLines += if (ok) {
                        "ok: ${compactActionLabel(action)}"
                    } else if (action is AgentAction.LaunchApp) {
                        val candidates = executionRouter.resolveAppCandidates(action.packageName, 5)
                        if (candidates.isNotEmpty()) {
                            val formatted = candidates.joinToString(", ") { (label, pkg) -> "$label ($pkg)" }
                            "fail: launch_app(${action.packageName}). Installed matching apps: $formatted. Do NOT retry '${action.packageName}'; call launch_app with the exact matching package name from the list above."
                        } else {
                            "fail: launch_app(${action.packageName}). No matching installed app found. Do NOT retry '${action.packageName}'; try a different app name or package keyword."
                        }
                    } else {
                        "fail: ${compactActionLabel(action)}"
                    }

                    val nextAction = actions.getOrNull(idx + 1)
                    if (ok &&
                        action !is AgentAction.Wait &&
                        nextAction !is AgentAction.Wait &&
                        nextAction !is AgentAction.Finish
                    ) {
                        val useDynamicSettle = !isBrowserOrGamePackage(lastTopPackage)
                        val toolName = if (useDynamicSettle) settleToolName(action) else null
                        val settled = if (toolName != null) {
                            executionRouter.awaitUiSettle(settleSeq, toolName)
                        } else {
                            null
                        }
                        if (settled == null) {
                            val delayMs = settleDelayMs(action, ok)
                            if (delayMs > 0L) delay(delayMs)
                        }
                    }
                }

                if (stepHadFailure) {
                    failureStreak++
                    cleanSuccessStreak = 0
                } else {
                    cleanSuccessStreak++
                    if (cleanSuccessStreak >= 2) {
                        failureStreak = 0
                        repeatedActionStreak = 0
                    }
                }
                logStepBreakdown(
                    stepIndex = stepIndex,
                    observeMs = observeMs,
                    modelMs = modelMs,
                    actionMs = actionMs,
                    usage = result.usage,
                    stepTotalMs = System.currentTimeMillis() - stepStart,
                )
                val compactAssistantTurn = result.replyText.trim()
                    .take(MAX_STEP_REPLY_HISTORY_CHARS)
                    .ifBlank { "act: ${actions.joinToString(", ") { compactActionLabel(it) }}" }
                stepHistory += ConversationMessage(role = "assistant", text = compactAssistantTurn)
                nextPrompt = feedbackLines.joinToString("; ").ifBlank { "Continue toward goal." }
                pendingStepUserFeedback = "s$stepIndex: $nextPrompt"
                stepCompactedSummary = compactStepHistoryIfNeeded(
                    turnId = turnId,
                    target = target,
                    speedTier = settings.effectiveSpeedTier(),
                    taskGoal = initialPrompt,
                    stepHistory = stepHistory,
                    previousSummary = stepCompactedSummary,
                    lastTopPackage = lastTopPackage,
                )
            }
        } catch (_: CancellationException) {
            _state.update { it.copy(isCompacting = false) }
            return
        } catch (t: Throwable) {
            if (!isTurnActive(turnId)) return
            val message = t.message ?: t.javaClass.simpleName
            taskLogRepository.log(LogLevel.Error, TAG, "Turn $turnId failed: $message")
            taskLogRepository.updateSessionStatus(
                sessionId = sessionId,
                status = TaskSessionStatus.Failed,
                finalReply = message,
                finishedAt = System.currentTimeMillis(),
            )
            val failedLabel = rt(R.string.rt_status_failed)
            OverlayStateBus.hidePointer()
            OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, failedLabel, visible = OverlayStateBus.state.value.capsuleVisible)
            OverlayStateBus.updateReply(message, visible = settingsRepository.settings.value.overlayVoice.replyWindowEnabled, streaming = false)
            val failedSession = taskLogRepository.getSession(sessionId)
            persistActiveConversationSnapshot(failedSession)
            _state.update {
                it.copy(
                    capsuleState = AgentCapsuleState.Idle,
                    statusLabel = failedLabel,
                    errorMessage = message,
                    isRunning = false,
                    isCompacting = false,
                    pendingConfirmation = null,
                    activeSession = failedSession,
                )
            }
        }
    }

    private suspend fun executeAction(
        action: AgentAction,
        observation: ScreenObservation?,
        turnId: Long,
    ): Boolean = when (action) {
        is AgentAction.Tap -> executionRouter.tap(
            x = action.x,
            y = action.y,
            screenshotId = action.screenshotId ?: observation?.screenshotId,
            turnId = turnId,
        )
        is AgentAction.TapElement -> executionRouter.tapElement(
            index = action.index,
            turnId = turnId,
        )
        is AgentAction.LongPress -> {
            val idx = action.index
            if (idx != null) {
                executionRouter.longPressElement(
                    index = idx,
                    durationMs = action.durationMs,
                    turnId = turnId,
                )
            } else {
                executionRouter.longPress(
                    x = action.x ?: 0f,
                    y = action.y ?: 0f,
                    durationMs = action.durationMs,
                    screenshotId = action.screenshotId ?: observation?.screenshotId,
                    turnId = turnId,
                )
            }
        }
        is AgentAction.Scroll -> executionRouter.scroll(
            direction = action.direction,
            index = action.index,
            amount = action.amount,
            turnId = turnId,
        )
        is AgentAction.Swipe -> executionRouter.swipe(
            x1 = action.x1,
            y1 = action.y1,
            x2 = action.x2,
            y2 = action.y2,
            durationMs = action.durationMs,
            screenshotId = observation?.screenshotId,
            turnId = turnId,
        )
        is AgentAction.TypeText -> executionRouter.typeText(
            text = action.text,
            turnId = turnId,
        )
        is AgentAction.PressKey -> executionRouter.pressKey(
            key = action.key,
            turnId = turnId,
        )
        is AgentAction.LaunchApp -> executionRouter.launchApp(
            packageName = action.packageName,
            turnId = turnId,
        )
        is AgentAction.Wait -> {
            delay(action.ms.coerceIn(50L, 10_000L))
            true
        }
        is AgentAction.RequestTakeover,
        is AgentAction.Finish,
        -> true
    }

    private suspend fun waitForTakeover(
        turnId: Long,
        sessionId: String,
        reason: String,
    ) {
        val gate = CompletableDeferred<Unit>()
        takeoverGate = gate
        val takeoverLabel = rt(R.string.rt_status_takeover_required)
        OverlayStateBus.hidePointer()
        OverlayStateBus.updateCapsule(AgentCapsuleState.Takeover, takeoverLabel, visible = true)
        if (settingsRepository.settings.value.overlayVoice.replyWindowEnabled) {
            OverlayStateBus.updateReply(reason, visible = true, streaming = false)
        }
        taskLogRepository.updateSessionStatus(sessionId, TaskSessionStatus.WaitingTakeover)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Takeover,
                statusLabel = takeoverLabel,
                streamingReply = reason,
                activeSession = taskLogRepository.getSession(sessionId),
            )
        }
        gate.await()
        if (!isTurnActive(turnId)) return
    }

    private suspend fun waitForConfirmation(
        turnId: Long,
        sessionId: String,
        action: AgentAction,
        decision: SafetyDecision,
    ): Boolean {
        val gate = CompletableDeferred<Boolean>()
        confirmationGate = gate
        val pending = PendingActionConfirmation(
            action = action,
            decision = decision,
            summary = actionSummary(action),
        )
        val confirmLabel = rt(R.string.rt_status_waiting_confirmation)
        OverlayStateBus.hidePointer()
        OverlayStateBus.updateCapsule(AgentCapsuleState.Takeover, confirmLabel, visible = true)
        taskLogRepository.updateSessionStatus(sessionId, TaskSessionStatus.WaitingConfirmation)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Takeover,
                statusLabel = confirmLabel,
                pendingConfirmation = pending,
                activeSession = taskLogRepository.getSession(sessionId),
            )
        }
        val approved = gate.await()
        return approved && isTurnActive(turnId)
    }

    private fun finishSession(
        turnId: Long,
        sessionId: String,
        finalReply: String,
    ) {
        if (!isTurnActive(turnId)) return
        taskLogRepository.updateSessionStatus(
            sessionId = sessionId,
            status = TaskSessionStatus.Completed,
            finalReply = finalReply,
            finishedAt = System.currentTimeMillis(),
        )
        taskLogRepository.log(LogLevel.Info, TAG, "Turn $turnId completed")
        val idleLabel = rt(R.string.rt_status_idle)
        OverlayStateBus.hidePointer()
        OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, idleLabel, visible = OverlayStateBus.state.value.capsuleVisible)
        if (settingsRepository.settings.value.overlayVoice.replyWindowEnabled) {
            OverlayStateBus.updateReply(finalReply, visible = true, streaming = false)
        }
        val finishedSession = taskLogRepository.getSession(sessionId)
        persistActiveConversationSnapshot(finishedSession)
        val finishedConversationId = _state.value.activeConversationId
        val finishedUsage = _state.value.contextUsage
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Idle,
                statusLabel = idleLabel,
                streamingReply = finalReply,
                pendingConfirmation = null,
                isRunning = false,
                isCompacting = false,
                activeSession = finishedSession,
            )
        }
        maybeSchedulePostTurnAutoCompaction(finishedConversationId, finishedUsage)
    }

    private fun updateWorkingStatus(turnId: Long, label: String) {
        if (!isTurnActive(turnId)) return
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Working,
                statusLabel = label,
            )
        }
        OverlayStateBus.updateCapsule(AgentCapsuleState.Working, label, visible = true)
    }

    private fun recordStep(
        sessionId: String,
        stepIndex: Int,
        action: AgentAction,
        tier: String?,
        success: Boolean,
        detail: String?,
    ) {
        taskLogRepository.appendStep(
            sessionId,
            TaskStepLog(
                stepIndex = stepIndex,
                actionType = action::class.simpleName ?: "Action",
                summary = actionSummary(action),
                tier = tier,
                success = success,
                detail = detail,
            ),
        )
        val updated = taskLogRepository.getSession(sessionId)
        val shouldPersistNow = stepIndex == 1 ||
            !success ||
            action is AgentAction.Finish ||
            stepIndex % STEP_SNAPSHOT_INTERVAL == 0
        if (shouldPersistNow) {
            persistActiveConversationSnapshot(updated)
        }
        _state.update {
            it.copy(activeSession = updated)
        }
    }

    private fun persistActiveConversationSnapshot(sessionOverride: TaskSessionLog? = null) {
        val stateSnapshot = _state.value
        val conversationId = stateSnapshot.activeConversationId ?: return
        val currentSession = sessionOverride ?: stateSnapshot.activeSession
        val allSessions = buildList {
            addAll(stateSnapshot.sessionHistory.filterNot { currentSession != null && it.id == currentSession.id })
            if (currentSession != null) add(currentSession)
        }.takeLast(MAX_SESSION_HISTORY)
        val (messagesSnapshot, compactionSnapshot) = synchronized(historyLock) {
            conversationHistory.toList() to compactionState
        }
        conversationRepository.updateSnapshot(
            id = conversationId,
            messages = messagesSnapshot,
            lastSession = currentSession,
            lastUsage = stateSnapshot.contextUsage,
            sessions = allSessions,
            contextSummary = compactionSnapshot.summary,
            compactedUpToIndex = compactionSnapshot.compactedUpToIndex,
            compactedCount = compactionSnapshot.compactedCount,
            updateCompaction = true,
        )
    }

    private fun appendHistory(role: String, text: String) {
        val snapshot = synchronized(historyLock) {
            conversationHistory += ConversationMessage(role = role, text = text)
            trimUiHistoryIfNeededLocked()
            conversationHistory.toList()
        }
        _state.update { it.copy(conversationMessages = snapshot) }
        persistActiveConversationSnapshot()
    }

    private fun cancelBackgroundCompaction() {
        compactionGeneration.incrementAndGet()
        compactionJob?.cancel()
        compactionJob = null
    }

    private fun trimUiHistoryIfNeededLocked() {
        val excess = conversationHistory.size - MAX_UI_HISTORY_MESSAGES
        if (excess <= 0) return
        conversationHistory.subList(0, excess).clear()
        compactionState = compactionState.copy(
            compactedUpToIndex = (compactionState.compactedUpToIndex - excess).coerceAtLeast(0),
        )
        lastUsageAnchorMessageIndex = (lastUsageAnchorMessageIndex - excess).coerceAtLeast(0)
        historyEpoch++
    }

    private fun buildModelPriorHistory(endIndexExclusive: Int): List<ConversationMessage> =
        synchronized(historyLock) {
            val safeEnd = endIndexExclusive.coerceIn(0, conversationHistory.size)
            val safeStart = compactionState.compactedUpToIndex.coerceIn(0, safeEnd)
            val summary = compactionState.summary
            buildList {
                if (!summary.isNullOrBlank()) {
                    add(
                        ConversationMessage(
                            role = "user",
                            text = ContextCompactor.formatInjectedSummary(summary),
                        ),
                    )
                }
                if (safeStart < safeEnd) {
                    addAll(conversationHistory.subList(safeStart, safeEnd))
                }
            }
        }

    private fun attachLatestConversationIfNeeded(fromOverlay: Boolean) {
        if (_state.value.activeConversationId != null || !fromOverlay || contextExplicitlyCleared) return
        val latest = conversationRepository.conversations.value.firstOrNull { !it.isArchived }
        if (latest != null) {
            openConversation(latest.id)
        }
    }

    private fun parseCompactCommand(prompt: String): Pair<Boolean, String?> {
        val trimmed = prompt.trim()
        if (trimmed.equals("/compact", ignoreCase = true)) {
            return true to null
        }
        if (trimmed.length > 8 &&
            trimmed.startsWith("/compact", ignoreCase = true) &&
            trimmed[8].isWhitespace()
        ) {
            return true to trimmed.substring(8).trim().ifBlank { null }
        }
        return false to null
    }

    private fun resolveCompactionTarget(settings: io.bk.nekodive.data.AppSettings): ProviderModelTarget? {
        val selected = settings.selectedTarget()
        if (selected != null && !selected.isSkydiveModel && modelClient.credentials.hasCredential(selected.provider)) {
            return selected
        }
        // If a live-streaming Skydive model is selected, prefer a standard text model on the same provider first.
        val sameProvider = selected?.provider
        if (sameProvider != null && modelClient.credentials.hasCredential(sameProvider)) {
            val fallbackTarget = sameProvider.models
                .asSequence()
                .filter { it.isEnabled }
                .map { ProviderModelTarget(sameProvider, it) }
                .firstOrNull { !it.isSkydiveModel }
            if (fallbackTarget != null) {
                return fallbackTarget
            }
        }
        for (provider in settings.providers) {
            if (!provider.isEnabled || !modelClient.credentials.hasCredential(provider)) continue
            val candidate = provider.models
                .asSequence()
                .filter { it.isEnabled }
                .map { ProviderModelTarget(provider, it) }
                .firstOrNull { !it.isSkydiveModel }
            if (candidate != null) return candidate
        }
        return null
    }

    private fun resolveContextWindow(target: ProviderModelTarget): Int =
        target.model.effectiveContextWindow?.takeIf { it > 0 }
            ?: estimateContextLimit(target.model.modelId).takeIf { it > 0 }
            ?: ContextCompactor.DEFAULT_CONTEXT_WINDOW_FALLBACK

    private suspend fun runConversationCompaction(
        expectedConversationId: String?,
        target: ProviderModelTarget,
        speedTier: SpeedTier,
        endIndexOverride: Int?,
        isManual: Boolean,
        isOverflowRecovery: Boolean,
        customInstructions: String?,
        updateStatusWhenDone: Boolean,
        generation: Long? = null,
    ): CompactionResult {
        val (messagesSnapshot, compactionSnapshot, startEpoch) = synchronized(historyLock) {
            Triple(conversationHistory.toList(), compactionState, historyEpoch)
        }
        val snapshotEndIndex = (endIndexOverride ?: messagesSnapshot.size).coerceIn(0, messagesSnapshot.size)
        val usageSnapshot = _state.value.contextUsage
        val result = contextCompactor.compactConversation(
            target = target,
            speedTier = speedTier,
            allMessages = messagesSnapshot,
            endIndex = snapshotEndIndex,
            currentState = compactionSnapshot,
            lastUsage = usageSnapshot,
            isManual = isManual,
            isOverflowRecovery = isOverflowRecovery,
            customInstructions = customInstructions,
        )

        if (generation != null && compactionGeneration.get() != generation) {
            return CompactionResult.Skipped(rt(R.string.rt_compact_cancelled))
        }
        if (_state.value.activeConversationId != expectedConversationId) {
            return CompactionResult.Skipped(rt(R.string.rt_compact_conversation_switched))
        }

        val idleLabel = rt(R.string.rt_status_idle)
        when (result) {
            is CompactionResult.Compacted -> {
                val committed = synchronized(historyLock) {
                    if (historyEpoch != startEpoch ||
                        _state.value.activeConversationId != expectedConversationId ||
                        (generation != null && compactionGeneration.get() != generation) ||
                        conversationHistory.size < result.compactedUpToIndex
                    ) {
                        null
                    } else {
                        val next = CompactionState(
                            summary = result.summary,
                            compactedUpToIndex = result.compactedUpToIndex,
                            compactedCount = compactionState.compactedCount + 1,
                        )
                        compactionState = next
                        lastUsageAnchorMessageIndex = snapshotEndIndex.coerceAtMost(conversationHistory.size)
                        historyEpoch++
                        next
                    }
                }
                if (committed == null) {
                    if ((generation == null || compactionGeneration.get() == generation) &&
                        _state.value.activeConversationId == expectedConversationId
                    ) {
                        _state.update {
                            it.copy(
                                isCompacting = false,
                                statusLabel = if (updateStatusWhenDone && !it.isRunning) idleLabel else it.statusLabel,
                            )
                        }
                    }
                    return CompactionResult.Skipped(rt(R.string.rt_compact_context_changed))
                }

                val contextWindow = resolveContextWindow(target)
                val updatedUsage = TokenUsage(
                    inputTokens = result.tokensAfter,
                    cachedTokens = 0,
                    outputTokens = 0,
                    contextLimit = contextWindow,
                )
                val notice = if (isManual) {
                    rt(
                        R.string.rt_compact_manual_success,
                        result.compactedMessageCount,
                        formatCompactTokenCount(result.tokensBefore),
                        formatCompactTokenCount(result.tokensAfter),
                    )
                } else {
                    rt(R.string.rt_compact_auto_success, result.compactedMessageCount)
                }
                taskLogRepository.log(
                    LogLevel.Info,
                    TAG,
                    "Context compacted (manual=$isManual, overflow=$isOverflowRecovery, msgs=${result.compactedMessageCount}, tokens=${result.tokensBefore}->${result.tokensAfter}, count=${committed.compactedCount})",
                )
                _state.update {
                    it.copy(
                        isCompacting = false,
                        statusLabel = if (updateStatusWhenDone) idleLabel else it.statusLabel,
                        contextUsage = updatedUsage,
                        compactedCount = committed.compactedCount,
                        hasCompactedSummary = committed.hasSummary,
                        compactionNotice = notice,
                    )
                }
                persistActiveConversationSnapshot()
                if (updateStatusWhenDone && OverlayStateBus.state.value.capsuleVisible) {
                    OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, idleLabel, visible = true)
                    if (isManual && settingsRepository.settings.value.overlayVoice.replyWindowEnabled) {
                        OverlayStateBus.updateReply(notice, visible = true, streaming = false)
                    }
                }
            }
            is CompactionResult.Skipped -> {
                _state.update {
                    it.copy(
                        isCompacting = false,
                        statusLabel = if (updateStatusWhenDone) idleLabel else it.statusLabel,
                        compactionNotice = if (isManual) result.reason else it.compactionNotice,
                    )
                }
                if (updateStatusWhenDone && OverlayStateBus.state.value.capsuleVisible) {
                    OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, idleLabel, visible = true)
                    if (isManual && settingsRepository.settings.value.overlayVoice.replyWindowEnabled) {
                        OverlayStateBus.updateReply(result.reason, visible = true, streaming = false)
                    }
                }
            }
            is CompactionResult.Failed -> {
                val failureNotice = rt(R.string.rt_compact_failed_with_reason, result.reason)
                taskLogRepository.log(LogLevel.Warn, TAG, failureNotice)
                _state.update {
                    it.copy(
                        isCompacting = false,
                        statusLabel = if (updateStatusWhenDone) idleLabel else it.statusLabel,
                        compactionNotice = if (isManual) failureNotice else it.compactionNotice,
                    )
                }
                if (updateStatusWhenDone && OverlayStateBus.state.value.capsuleVisible) {
                    OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, idleLabel, visible = true)
                    if (isManual && settingsRepository.settings.value.overlayVoice.replyWindowEnabled) {
                        OverlayStateBus.updateReply(failureNotice, visible = true, streaming = false)
                    }
                }
            }
        }
        return result
    }

    private fun maybeSchedulePostTurnAutoCompaction(
        conversationId: String?,
        lastUsage: TokenUsage,
    ) {
        if (conversationId == null) return
        val settings = settingsRepository.settings.value
        val target = resolveCompactionTarget(settings) ?: return
        val contextWindow = resolveContextWindow(target)
        val postTurnTokens = synchronized(historyLock) {
            if (conversationHistory.size <= compactionState.compactedUpToIndex) return
            contextCompactor.estimateActiveContextTokens(
                lastUsage = lastUsage,
                allMessages = conversationHistory.toList(),
                compactionState = compactionState,
                usageAnchorIndex = lastUsageAnchorMessageIndex,
            )
        }
        val shouldCompact = contextCompactor.shouldAutoCompact(postTurnTokens, contextWindow) ||
            contextCompactor.isContextOverflowUsage(lastUsage, contextWindow)
        if (!shouldCompact) return

        val generation = compactionGeneration.incrementAndGet()
        compactionJob?.cancel()
        _state.update { it.copy(isCompacting = true) }
        compactionJob = scope.launch {
            try {
                runConversationCompaction(
                    expectedConversationId = conversationId,
                    target = target,
                    speedTier = settings.effectiveSpeedTier(),
                    endIndexOverride = null,
                    isManual = false,
                    isOverflowRecovery = false,
                    customInstructions = null,
                    updateStatusWhenDone = false,
                    generation = generation,
                )
            } catch (_: CancellationException) {
                if (compactionGeneration.get() == generation) {
                    _state.update { it.copy(isCompacting = false) }
                }
            }
        }
    }

    private fun formatCompactTokenCount(tokens: Int): String = when {
        tokens >= 1_000_000 -> String.format(Locale.US, "%.1fM", tokens / 1_000_000f)
        tokens >= 1_000 -> String.format(Locale.US, "%.1fk", tokens / 1_000f)
        else -> tokens.toString()
    }

    private fun buildSessionProgressSummary(session: TaskSessionLog): String = buildString {
        val reply = session.finalReply?.trim().orEmpty()
        if (reply.isNotEmpty()) {
            append(reply)
        } else {
            append(rt(R.string.rt_session_previous_task_prefix, session.prompt.take(120)))
        }
        if (session.steps.isNotEmpty()) {
            val recent = session.steps.takeLast(5).joinToString(" -> ") { it.summary }
            append(rt(R.string.rt_session_steps_with_recent_suffix, session.steps.size, recent))
        }
    }.trim()

    private fun publishError(message: String) {
        taskLogRepository.log(LogLevel.Warn, TAG, message)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Idle,
                statusLabel = rt(R.string.rt_status_idle),
                errorMessage = message,
                isRunning = false,
            )
        }
    }

    private fun isTurnActive(turnId: Long): Boolean = activeTurnId.get() == turnId

    private fun rt(@StringRes id: Int, vararg args: Any): String =
        AppLocaleManager.string(appContext, id, *args)

    private fun actionSummary(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> rt(R.string.rt_action_tap, action.x.toInt(), action.y.toInt())
        is AgentAction.TapElement -> rt(R.string.rt_action_tap_element, action.index)
        is AgentAction.LongPress -> if (action.index != null) {
            rt(R.string.rt_action_long_press_element, action.index)
        } else {
            rt(R.string.rt_action_long_press, action.x?.toInt() ?: 0, action.y?.toInt() ?: 0)
        }
        is AgentAction.Scroll -> rt(R.string.rt_action_scroll, action.direction)
        is AgentAction.Swipe -> rt(R.string.rt_action_swipe)
        is AgentAction.TypeText -> rt(R.string.rt_action_type_text)
        is AgentAction.PressKey -> rt(R.string.rt_action_press_key, action.key)
        is AgentAction.LaunchApp -> rt(R.string.rt_action_launch_app, action.packageName)
        is AgentAction.Wait -> rt(R.string.rt_action_wait, action.ms)
        is AgentAction.RequestTakeover -> rt(R.string.rt_action_request_takeover)
        is AgentAction.Finish -> rt(R.string.rt_action_finish)
    }

    private fun buildSkydiveSessionContext(
        goal: String,
        contextSummary: String?,
        history: List<ConversationMessage>,
        previousSteps: List<TaskStepLog>,
    ): String {
        val trimmedGoal = goal.trim()
        val trimmedSummary = contextSummary?.trim().orEmpty()
        val header = buildString {
            appendLine("Current user goal:")
            appendLine(trimmedGoal)
            if (trimmedSummary.isNotEmpty()) {
                appendLine()
                appendLine("Prior compacted conversation summary:")
                appendLine(trimmedSummary)
            }
        }.trimEnd()

        val remainingAfterHeader = (SKYDIVE_SESSION_CONTEXT_MAX_CHARS - header.length).coerceAtLeast(0)
        // Reserve modest space for recent actions while dedicating most of the budget to full conversation messages.
        val stepsReserve = minOf(SKYDIVE_CONTEXT_STEPS_RESERVE_CHARS, remainingAfterHeader / 4)
        val messagesBudget = (remainingAfterHeader - stepsReserve).coerceAtLeast(0)

        val messageEntries = ArrayList<String>()
        if (messagesBudget > 0 && history.isNotEmpty()) {
            val sectionOverhead = "\n\nRecent conversation context:\n".length
            var used = sectionOverhead
            for (msg in history.takeLast(SKYDIVE_CONTEXT_MAX_HISTORY_MESSAGES).asReversed()) {
                val role = if (msg.role == "assistant") "Assistant" else "User"
                val text = msg.text.trim()
                if (text.isEmpty()) continue
                val formatted = "- $role: $text\n"
                if (used + formatted.length <= messagesBudget) {
                    messageEntries.add(formatted)
                    used += formatted.length
                } else if (messageEntries.isEmpty() && messagesBudget > sectionOverhead + 64) {
                    val avail = (messagesBudget - sectionOverhead - role.length - 8).coerceAtLeast(32)
                    messageEntries.add("- $role: ${text.take(avail)}\n")
                    break
                } else {
                    break
                }
            }
            messageEntries.reverse()
        }

        val messagesSection = if (messageEntries.isNotEmpty()) {
            buildString {
                appendLine()
                appendLine("Recent conversation context:")
                for (entry in messageEntries) {
                    append(entry)
                }
            }.trimEnd()
        } else {
            ""
        }

        val remainingForSteps = (SKYDIVE_SESSION_CONTEXT_MAX_CHARS - header.length - messagesSection.length).coerceAtLeast(0)
        val stepEntries = ArrayList<String>()
        if (remainingForSteps > 0 && previousSteps.isNotEmpty()) {
            val sectionOverhead = "\n\nRecent actions already performed:\n".length
            var used = sectionOverhead
            for (step in previousSteps.takeLast(SKYDIVE_CONTEXT_MAX_PREVIOUS_STEPS).asReversed()) {
                val mark = if (step.success) "ok" else "failed"
                val formatted = "- #${step.stepIndex} ${step.summary} ($mark)\n"
                if (used + formatted.length <= remainingForSteps) {
                    stepEntries.add(formatted)
                    used += formatted.length
                } else {
                    break
                }
            }
            stepEntries.reverse()
        }

        return buildString {
            append(header)
            if (messagesSection.isNotEmpty()) {
                appendLine()
                append(messagesSection)
            }
            if (stepEntries.isNotEmpty()) {
                appendLine()
                appendLine()
                appendLine("Recent actions already performed:")
                for (entry in stepEntries) {
                    append(entry)
                }
            }
        }.trim()
    }

    private fun shouldSkipInitialObservation(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_GREETING_LENGTH) return false
        val normalized = trimmed
            .lowercase(Locale.ROOT)
            .replace(NON_GREETING_PUNCT_REGEX, "")
        return normalized in PURE_CONVERSATIONAL_PROMPTS
    }

    private fun requiresScreenObservation(action: AgentAction): Boolean = when (action) {
        is AgentAction.Tap,
        is AgentAction.TapElement,
        is AgentAction.LongPress,
        is AgentAction.Scroll,
        is AgentAction.Swipe,
        is AgentAction.TypeText,
        -> true
        is AgentAction.PressKey,
        is AgentAction.LaunchApp,
        is AgentAction.Wait,
        is AgentAction.RequestTakeover,
        is AgentAction.Finish,
        -> false
    }

    private fun buildLoopHistory(
        priorHistory: List<ConversationMessage>,
        initialPrompt: String,
        stepSummary: String?,
        stepHistory: List<ConversationMessage>,
        stepIndex: Int,
    ): List<ConversationMessage> {
        if (stepIndex == 1) return priorHistory
        return buildList(priorHistory.size + stepHistory.size + 2) {
            addAll(priorHistory)
            // Keep the active task goal pinned at the start of the loop so long tasks never lose it.
            add(ConversationMessage(role = "user", text = "[Task Goal] $initialPrompt"))
            if (!stepSummary.isNullOrBlank()) {
                add(
                    ConversationMessage(
                        role = "user",
                        text = ContextCompactor.formatInjectedSummary(stepSummary),
                    ),
                )
            }
            addAll(stepHistory)
        }
    }

    private suspend fun compactStepHistoryIfNeeded(
        turnId: Long,
        target: ProviderModelTarget,
        speedTier: SpeedTier,
        taskGoal: String,
        stepHistory: MutableList<ConversationMessage>,
        previousSummary: String?,
        lastTopPackage: String?,
    ): String? {
        val estimatedTokens = ContextCompactor.estimateHistoryTokens(stepHistory)
        if (stepHistory.size <= MAX_LOOP_HISTORY_MESSAGES && estimatedTokens <= MAX_STEP_HISTORY_TOKENS) {
            return previousSummary
        }
        return compactStepHistorySlice(
            turnId = turnId,
            target = target,
            speedTier = speedTier,
            taskGoal = taskGoal,
            previousSummary = previousSummary,
            stepHistory = stepHistory,
            keepRecent = KEEP_RECENT_STEP_MESSAGES,
            lastTopPackage = lastTopPackage,
        )
    }

    private suspend fun compactStepHistorySlice(
        turnId: Long,
        target: ProviderModelTarget,
        speedTier: SpeedTier,
        taskGoal: String,
        previousSummary: String?,
        stepHistory: MutableList<ConversationMessage>,
        keepRecent: Int,
        lastTopPackage: String?,
    ): String? {
        val dropCount = (stepHistory.size - keepRecent).coerceAtLeast(0)
        if (dropCount <= 0) return previousSummary
        val dropped = stepHistory.subList(0, dropCount).toList()
        if (!isTurnActive(turnId)) return previousSummary
        val result = contextCompactor.compactStepHistory(
            target = target,
            speedTier = speedTier,
            taskGoal = taskGoal,
            previousSummary = previousSummary,
            stepsToCompact = dropped,
            lastTopPackage = lastTopPackage,
        )
        if (!isTurnActive(turnId)) return previousSummary
        stepHistory.subList(0, dropCount).clear()
        taskLogRepository.log(
            LogLevel.Info,
            TAG,
            "Intra-loop step history compacted (dropped=$dropCount, kept=${stepHistory.size}, fallback=${result.usedFallback})",
        )
        return result.summary.takeIf(String::isNotBlank) ?: previousSummary
    }

    private fun shouldContinueAfterEmptyActions(
        initialPrompt: String,
        replyText: String,
        stepIndex: Int,
        skipInitialObserve: Boolean,
        confirmationMode: ConfirmationMode,
        emptyActionStreak: Int,
    ): Boolean {
        if (skipInitialObserve) return false
        if (confirmationMode == ConfirmationMode.ObserveOnly) return false
        if (emptyActionStreak >= MAX_CONSECUTIVE_EMPTY_ACTION_NUDGES) return false
        val trimmed = replyText.trim()
        if (trimmed.isEmpty()) return true
        val lower = trimmed.lowercase(Locale.ROOT)
        if (BLOCKED_OR_HANDOFF_MARKERS.any { lower.contains(it) }) return false
        if (ONGOING_REPLY_MARKERS.any { lower.contains(it) }) return true
        if (COMPLETION_REPLY_MARKERS.any { lower.contains(it) }) return false
        return stepIndex > 1 || hasActionIntent(initialPrompt)
    }

    private fun hasActionIntent(prompt: String): Boolean {
        val lower = prompt.lowercase(Locale.ROOT)
        return ACTION_INTENT_KEYWORDS.any { lower.contains(it) }
    }

    private fun isBrowserOrGamePackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val lower = pkg.lowercase(Locale.ROOT)
        return BROWSER_OR_GAME_TOKENS.any { lower.contains(it) }
    }

    private fun compactActionLabel(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> "tap(${action.x.toInt()},${action.y.toInt()})"
        is AgentAction.TapElement -> "tap_element(#${action.index})"
        is AgentAction.LongPress -> if (action.index != null) "long_press(#${action.index})" else "long_press(${action.x?.toInt() ?: 0},${action.y?.toInt() ?: 0})"
        is AgentAction.Scroll -> if (action.index != null) "scroll(${action.direction},#${action.index})" else "scroll(${action.direction})"
        is AgentAction.Swipe -> "swipe(${action.x1.toInt()},${action.y1.toInt()}->${action.x2.toInt()},${action.y2.toInt()})"
        is AgentAction.TypeText -> "type_text(${action.text.take(24)})"
        is AgentAction.PressKey -> "press_key(${action.key})"
        is AgentAction.LaunchApp -> "launch_app(${action.packageName})"
        is AgentAction.Wait -> "wait(${action.ms}ms)"
        is AgentAction.RequestTakeover -> "takeover"
        is AgentAction.Finish -> "finish"
    }

    private fun stallActionSignature(action: AgentAction): String = when (action) {
        is AgentAction.Swipe -> {
            val dx = action.x2 - action.x1
            val dy = action.y2 - action.y1
            val dir = if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                if (dx >= 0f) "right" else "left"
            } else {
                if (dy >= 0f) "down" else "up"
            }
            "swipe:$dir"
        }
        is AgentAction.Tap -> "tap:${(action.x / 40f).toInt()},${(action.y / 40f).toInt()}"
        else -> compactActionLabel(action)
    }

    private fun resolveStepReasoningEffort(
        settings: io.bk.nekodive.data.AppSettings,
        target: io.bk.nekodive.data.provider.ProviderModelTarget,
        friction: Int,
    ): io.bk.nekodive.data.provider.ReasoningEffort {
        val model = target.model
        if (!model.supportsReasoning) return io.bk.nekodive.data.provider.ReasoningEffort.DEFAULT
        if (!settings.adaptiveThinking || target.isSkydiveModel) {
            return settings.effectiveReasoningEffort()
        }
        // Live benchmarks showed LOW matches OFF latency (~1.6s/step) while keeping much stronger navigation and game reasoning.
        val desired = when {
            friction >= 3 -> io.bk.nekodive.data.provider.ReasoningEffort.HIGH
            friction >= 2 -> io.bk.nekodive.data.provider.ReasoningEffort.MEDIUM
            else -> io.bk.nekodive.data.provider.ReasoningEffort.LOW
        }
        return model.normalizeEffort(desired)
    }

    private fun settleToolName(action: AgentAction): String? = when (action) {
        is AgentAction.Tap -> "tap"
        is AgentAction.TapElement -> "tap_element"
        is AgentAction.LongPress -> "long_press"
        is AgentAction.Scroll -> "scroll"
        is AgentAction.Swipe -> "swipe"
        is AgentAction.TypeText -> "type_text"
        is AgentAction.PressKey -> "press_key"
        is AgentAction.LaunchApp -> "launch_app"
        is AgentAction.Wait,
        is AgentAction.RequestTakeover,
        is AgentAction.Finish,
        -> null
    }

    private fun settleDelayMs(action: AgentAction, succeeded: Boolean): Long {
        if (!succeeded || action is AgentAction.Wait) return 0L
        return when (action) {
            is AgentAction.Tap,
            is AgentAction.TapElement,
            is AgentAction.LongPress,
            is AgentAction.PressKey,
            -> 30L
            is AgentAction.Scroll,
            is AgentAction.Swipe,
            -> 90L
            is AgentAction.TypeText,
            is AgentAction.LaunchApp,
            -> 140L
            is AgentAction.Wait,
            is AgentAction.RequestTakeover,
            is AgentAction.Finish,
            -> 0L
        }
    }

    private fun logStepBreakdown(
        stepIndex: Int,
        observeMs: Long,
        modelMs: Long,
        actionMs: Long,
        usage: TokenUsage,
        stepTotalMs: Long,
    ) {
        taskLogRepository.log(
            LogLevel.Info,
            TAG,
            "Step breakdown step=$stepIndex observeMs=$observeMs modelMs=$modelMs actionMs=$actionMs usage=${usage.inputTokens}/${usage.cachedTokens}/${usage.outputTokens} stepTotalMs=$stepTotalMs",
        )
    }

    private companion object {
        const val TAG = "AgentOrchestrator"
        const val MAX_UI_HISTORY_MESSAGES = 500
        const val MAX_SESSION_HISTORY = 20
        const val MAX_LOOP_HISTORY_MESSAGES = 24
        const val KEEP_RECENT_STEP_MESSAGES = 12
        const val OVERFLOW_KEEP_RECENT_STEP_MESSAGES = 4
        const val MAX_STEP_HISTORY_TOKENS = 12_000
        const val MAX_STEP_REPLY_HISTORY_CHARS = 180
        const val MAX_CONSECUTIVE_EMPTY_ACTION_NUDGES = 2
        const val DEFAULT_UI_TREE_TIMEOUT_MS = 200L
        const val BROWSER_GAME_UI_TREE_TIMEOUT_MS = 150L
        const val A11Y_BACKOFF_FAILURE_THRESHOLD = 2
        const val A11Y_BACKOFF_SKIP_STEPS = 6
        const val MAX_RECENT_SKYDIVE_ACTIONS = 12
        const val SKYDIVE_SESSION_CONTEXT_MAX_CHARS = 15_000
        const val SKYDIVE_CONTEXT_STEPS_RESERVE_CHARS = 2_000
        const val SKYDIVE_CONTEXT_MAX_HISTORY_MESSAGES = 24
        const val SKYDIVE_CONTEXT_MAX_PREVIOUS_STEPS = 24
        const val STEP_SNAPSHOT_INTERVAL = 4
        const val SKYDIVE_SNAPSHOT_INTERVAL_STEPS = 20
        const val MAX_GREETING_LENGTH = 24
        val BROWSER_OR_GAME_TOKENS = listOf(
            "chrome",
            "browser",
            "firefox",
            "edge",
            "brave",
            "opera",
            "kiwi",
            "via",
            "webview",
            "game",
            "unity",
            "unreal",
            "godot",
            "cocos",
            "minecraft",
            "2048",
        )
        val BLOCKED_OR_HANDOFF_MARKERS = listOf(
            "无法",
            "不能",
            "失败",
            "出错",
            "登录",
            "密码",
            "验证码",
            "人机验证",
            "支付",
            "付款",
            "接管",
            "请手动",
            "需要你",
            "不支持",
            "没有找到",
            "cannot",
            "can't",
            "unable",
            "failed",
            "login",
            "sign in",
            "password",
            "captcha",
            "takeover",
            "please take over",
            "blocked",
        )
        val ONGOING_REPLY_MARKERS = listOf(
            "继续",
            "正在",
            "接下来",
            "下一步",
            "让我",
            "稍等",
            "等待",
            "加载中",
            "准备",
            "尝试",
            "再次",
            "我来",
            "我将",
            "现在去",
            "going to",
            "i will",
            "i'll",
            "let me",
            "continuing",
            "next step",
            "still loading",
            "wait for",
            "trying to",
        )
        val COMPLETION_REPLY_MARKERS = listOf(
            "已完成",
            "完成了",
            "已打开",
            "已关闭",
            "已设置",
            "已发送",
            "已切换",
            "搞定",
            "通关",
            "胜利",
            "已经完成",
            "已经打开",
            "completed",
            "finished",
            "won the",
            "achieved",
            "task done",
            "already open",
            "all set",
        )
        val ACTION_INTENT_KEYWORDS = listOf(
            "打开",
            "玩",
            "通关",
            "打通",
            "点击",
            "搜索",
            "查找",
            "帮我",
            "游戏",
            "操作",
            "刷",
            "完成",
            "浏览",
            "滑动",
            "输入",
            "切换",
            "设置",
            "play",
            "beat",
            "win",
            "open",
            "click",
            "tap",
            "swipe",
            "search",
            "game",
            "navigate",
        )
        val NON_GREETING_PUNCT_REGEX = Regex("""[\s!！?？.。,，~～、·:：;；"'“”‘’()（）]+""")
        val PURE_CONVERSATIONAL_PROMPTS = setOf(
            "你好",
            "你好呀",
            "你好啊",
            "您好",
            "嗨",
            "嗨呀",
            "哈喽",
            "哈喽呀",
            "嘿",
            "在吗",
            "在嘛",
            "早上好",
            "早安",
            "上午好",
            "中午好",
            "下午好",
            "晚上好",
            "晚安",
            "谢谢",
            "谢谢你",
            "谢谢啦",
            "谢谢呀",
            "多谢",
            "感谢",
            "辛苦了",
            "再见",
            "拜拜",
            "你是谁",
            "你叫什么",
            "你叫什么名字",
            "你能做什么",
            "你会做什么",
            "自我介绍",
            "介绍一下你自己",
            "hi",
            "hithere",
            "hello",
            "hellothere",
            "hey",
            "heythere",
            "yo",
            "hola",
            "goodmorning",
            "goodafternoon",
            "goodevening",
            "goodnight",
            "thanks",
            "thankyou",
            "thx",
            "bye",
            "goodbye",
            "whoareyou",
            "whatsyourname",
            "whatcanyoudo",
            "howareyou",
        )
    }
}
