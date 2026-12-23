// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.agent

import android.content.Context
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
import io.bk.nekodive.model.AgentAction
import io.bk.nekodive.model.AttachedImage
import io.bk.nekodive.model.ConversationMessage
import io.bk.nekodive.model.ModelClient
import io.bk.nekodive.model.ModelTurnRequest
import io.bk.nekodive.model.TokenUsage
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
    val statusLabel: String = "等待中",
    val contextUsage: TokenUsage = TokenUsage(),
    val activeConversationId: String? = null,
    val activeSession: TaskSessionLog? = null,
    val sessionHistory: List<TaskSessionLog> = emptyList(),
    val conversationMessages: List<ConversationMessage> = emptyList(),
    val pendingConfirmation: PendingActionConfirmation? = null,
    val streamingReply: String = "",
    val errorMessage: String? = null,
    val isRunning: Boolean = false,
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
    private val activeTurnId = AtomicLong(0L)
    private val historyLock = Any()
    private val conversationHistory = mutableListOf<ConversationMessage>()
    private var skydiveStepIndex = 0
    private var skydiveSessionId: String? = null
    private var skydiveGoal: String? = null
    private var skydiveLastAnchorStep = 0
    private val skydiveRecentActions = ArrayDeque<String>()
    private val skydiveReplyBuffer = StringBuilder()

    @Volatile
    private var skydiveLimitReachedNotice: String? = null

    private val _state = MutableStateFlow(AgentRuntimeState())
    val state: StateFlow<AgentRuntimeState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var takeoverGate: CompletableDeferred<Unit>? = null

    @Volatile
    private var confirmationGate: CompletableDeferred<Boolean>? = null

    init {
        executionRouter.onActionVisual = { x, y, isClick ->
            OverlayStateBus.showPointer(x = x, y = y, clickPulse = isClick)
        }
        SkydiveSessionBus.onEvent = ::handleSkydiveEvent
    }

    fun startTask(
        prompt: String,
        attachedImages: List<AttachedImage> = emptyList(),
        attachedAudioWav: ByteArray? = null,
        fromOverlay: Boolean = false,
    ) {
        val trimmedPrompt = prompt.trim()
        if (trimmedPrompt.isEmpty() && attachedImages.isEmpty() && attachedAudioWav == null) return

        val settings = settingsRepository.settings.value
        val target = settings.selectedTarget()
        if (target == null) {
            publishError("未选择可用模型，请在模型提供商中启用")
            return
        }
        val provider = target.provider
        if (!modelClient.credentials.hasCredential(provider)) {
            val hint = if (provider.authMode.isAccount) {
                "请先登录 ${provider.name}"
            } else {
                "请先配置 ${provider.name} 的 API Key"
            }
            publishError(hint)
            return
        }

        if (target.isSkydiveModel) {
            startSkydiveTask(
                settings = settings,
                target = target,
                prompt = trimmedPrompt.ifEmpty { "请查看当前屏幕并协助处理。" },
            )
            return
        }

        stopCurrentTurn()

        // When continuing from the floating capsule after a restart or idle reset,
        // automatically attach to the most recent active conversation instead of starting blank.
        if (_state.value.activeConversationId == null && fromOverlay && isContinuationPrompt(trimmedPrompt)) {
            val latest = conversationRepository.conversations.value.firstOrNull { !it.isArchived }
            if (latest != null) {
                openConversation(latest.id)
            }
        }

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
                        it.text.contains("已执行 ${priorSession.steps.size} 步")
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
            if (attachedImages.isNotEmpty()) "[图片附件]" else "[语音指令]"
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
        val conversationId = _state.value.activeConversationId
            ?.takeIf { conversationRepository.get(it) != null }
            ?: conversationRepository.create(
                title = session.prompt,
                messages = synchronized(historyLock) { conversationHistory.toList() },
                lastSession = session,
                sessions = allSessions,
            ).id
        val preservedMessages = synchronized(historyLock) {
            if (conversationHistory.lastOrNull()?.let { it.role == "user" && it.text == displayPrompt } != true) {
                conversationHistory += ConversationMessage(role = "user", text = displayPrompt)
                if (conversationHistory.size > MAX_HISTORY_MESSAGES) {
                    conversationHistory.removeAt(0)
                }
            }
            conversationHistory.toList()
        }
        conversationRepository.updateSnapshot(
            id = conversationId,
            messages = preservedMessages,
            lastSession = session,
            lastUsage = _state.value.contextUsage,
            sessions = allSessions,
        )
        taskLogRepository.log(LogLevel.Info, TAG, "Task started (turn=$turnId, model=$modelLabel)")

        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Working,
                statusLabel = "分析屏幕中",
                activeConversationId = conversationId,
                activeSession = session,
                sessionHistory = nextSessionHistory,
                conversationMessages = preservedMessages,
                pendingConfirmation = null,
                streamingReply = "",
                errorMessage = null,
                isRunning = true,
            )
        }
        OverlayStateBus.updateCapsule(AgentCapsuleState.Working, "分析屏幕中", visible = true)
        OverlayStateBus.updateReply("", visible = false, streaming = false)

        activeJob = scope.launch {
            runAgentLoop(
                turnId = turnId,
                sessionId = session.id,
                initialPrompt = trimmedPrompt.ifEmpty {
                    if (attachedImages.isNotEmpty()) "请结合附带图片完成用户的请求。"
                    else "请理解附带语音并完成用户的屏幕操作请求。"
                },
                initialImages = attachedImages,
                initialAudioWav = if (target.protocol.isGemini) attachedAudioWav else null,
                promptAlreadyPersisted = true,
            )
        }
    }

    fun resumeAfterTakeover() {
        val gate = takeoverGate ?: return
        takeoverGate = null
        val sessionId = _state.value.activeSession?.id
        if (sessionId != null) {
            taskLogRepository.updateSessionStatus(sessionId, TaskSessionStatus.Running)
        }
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Working,
                statusLabel = "继续执行",
                activeSession = sessionId?.let { id -> taskLogRepository.getSession(id) } ?: it.activeSession,
            )
        }
        OverlayStateBus.updateCapsule(AgentCapsuleState.Working, "继续执行", visible = true)
        gate.complete(Unit)
    }

    fun approvePendingAction(approved: Boolean) {
        val gate = confirmationGate ?: return
        confirmationGate = null
        val sessionId = _state.value.activeSession?.id
        if (sessionId != null) {
            taskLogRepository.updateSessionStatus(sessionId, TaskSessionStatus.Running)
        }
        _state.update {
            it.copy(
                pendingConfirmation = null,
                capsuleState = AgentCapsuleState.Working,
                statusLabel = if (approved) "执行中" else "重新规划",
                activeSession = sessionId?.let { id -> taskLogRepository.getSession(id) } ?: it.activeSession,
            )
        }
        OverlayStateBus.updateCapsule(
            AgentCapsuleState.Working,
            if (approved) "执行中" else "重新规划",
            visible = true,
        )
        gate.complete(approved)
    }

    fun stopCurrentTurn() {
        val prevTurn = activeTurnId.getAndIncrement()
        activeJob?.cancel()
        activeJob = null
        takeoverGate?.cancel()
        takeoverGate = null
        confirmationGate?.cancel()
        confirmationGate = null

        skydiveLimitReachedNotice = null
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

        OverlayStateBus.hidePointer()
        OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, "等待中", visible = OverlayStateBus.state.value.capsuleVisible)
        OverlayStateBus.updateReply(_state.value.streamingReply, visible = false, streaming = false)

        val updatedSession = sessionId?.let { id -> taskLogRepository.getSession(id) } ?: _state.value.activeSession
        persistActiveConversationSnapshot(updatedSession)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Idle,
                statusLabel = "等待中",
                pendingConfirmation = null,
                isRunning = false,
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
                skydiveGoal = prompt
                skydiveLastAnchorStep = skydiveStepIndex
                appendHistory("user", prompt)
                _state.update {
                    it.copy(
                        capsuleState = AgentCapsuleState.Working,
                        statusLabel = "实时控制中",
                        errorMessage = null,
                        isRunning = true,
                    )
                }
                OverlayStateBus.updateCapsule(AgentCapsuleState.Working, "实时控制中", visible = true)
                return
            }
        }

        val requester = SkydiveSessionBus.onRequestProjection
        if (requester == null) {
            publishError("请先在主界面启动 Skydive 屏幕共享授权")
            return
        }

        val priorSession = _state.value.activeSession
        val priorHistory = synchronized(historyLock) { conversationHistory.toList() }
        val sessionContext = buildSkydiveSessionContext(
            goal = prompt,
            history = priorHistory,
            previousSteps = priorSession?.steps.orEmpty(),
        )

        stopCurrentTurn()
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
            ).id
        skydiveSessionId = session.id
        skydiveStepIndex = 0
        skydiveGoal = prompt
        skydiveLastAnchorStep = 0
        skydiveLimitReachedNotice = null
        synchronized(skydiveRecentActions) { skydiveRecentActions.clear() }
        skydiveReplyBuffer.setLength(0)
        val reasoningWire = SkydiveModels.resolveReasoningWire(settings.effectiveReasoningEffort())

        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Working,
                statusLabel = "等待屏幕共享授权",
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
        OverlayStateBus.updateCapsule(AgentCapsuleState.Working, "等待屏幕共享授权", visible = true)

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
                _state.update {
                    it.copy(
                        capsuleState = AgentCapsuleState.Idle,
                        statusLabel = "等待中",
                        isRunning = false,
                        errorMessage = "已取消屏幕共享授权",
                        activeSession = cancelledSession,
                    )
                }
                OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, "等待中", visible = OverlayStateBus.state.value.capsuleVisible)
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
                        skydiveStepIndex % SKYDIVE_SNAPSHOT_INTERVAL_STEPS == 0 ||
                        skydiveStepIndex >= MAX_SKYDIVE_STEPS
                    ) {
                        persistActiveConversationSnapshot(updated)
                    }
                    _state.update {
                        it.copy(activeSession = updated)
                    }
                    if (skydiveStepIndex >= MAX_SKYDIVE_STEPS && skydiveLimitReachedNotice == null) {
                        val notice = "已达 Skydive 最大步数限制（$MAX_SKYDIVE_STEPS 步），已自动停止以避免消耗过多额度"
                        taskLogRepository.log(LogLevel.Warn, TAG, notice)
                        skydiveLimitReachedNotice = notice
                        SkydiveSessionBus.stop(appContext)
                        return
                    }
                    val goal = skydiveGoal
                    if (!goal.isNullOrBlank() &&
                        skydiveStepIndex - skydiveLastAnchorStep >= GOAL_ANCHOR_INTERVAL_STEPS &&
                        SkydiveSessionBus.isConnected()
                    ) {
                        skydiveLastAnchorStep = skydiveStepIndex
                        val reminder = "[Reminder] Stay focused on the user's goal: $goal. Avoid repeating actions that did not make progress."
                        if (SkydiveSessionBus.sendInstruction(reminder)) {
                            taskLogRepository.log(
                                LogLevel.Info,
                                TAG,
                                "Sent Skydive goal reminder at step $skydiveStepIndex",
                            )
                        }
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
                val limitNotice = skydiveLimitReachedNotice
                skydiveLimitReachedNotice = null
                val reply = limitNotice ?: skydiveReplyBuffer.toString().trim().ifBlank { event.reason }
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
                if (limitNotice != null || stepCount > 0 || skydiveReplyBuffer.isNotEmpty()) {
                    val assistantNote = buildString {
                        append(reply)
                        if (stepCount > 0) {
                            append("（已执行 ").append(stepCount).append(" 步")
                            if (recentSummary.isNotEmpty()) {
                                append("：").append(recentSummary)
                            }
                            append("）")
                        }
                    }
                    appendHistory("assistant", assistantNote)
                }
                skydiveGoal = null
                skydiveLastAnchorStep = 0
                synchronized(skydiveRecentActions) { skydiveRecentActions.clear() }
                persistActiveConversationSnapshot(finished)
                OverlayStateBus.hidePointer()
                OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, "等待中", visible = OverlayStateBus.state.value.capsuleVisible)
                OverlayStateBus.updateReply(
                    reply,
                    visible = limitNotice != null && settingsRepository.settings.value.overlayVoice.replyWindowEnabled,
                    streaming = false,
                )
                _state.update {
                    it.copy(
                        capsuleState = AgentCapsuleState.Idle,
                        statusLabel = "等待中",
                        isRunning = false,
                        streamingReply = finished?.finalReply ?: reply,
                        errorMessage = limitNotice ?: it.errorMessage,
                        activeSession = finished,
                    )
                }
            }
        }
    }

    fun clearContext() {
        stopCurrentTurn()
        skydiveGoal = null
        skydiveLastAnchorStep = 0
        skydiveLimitReachedNotice = null
        synchronized(skydiveRecentActions) { skydiveRecentActions.clear() }
        synchronized(historyLock) {
            conversationHistory.clear()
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
            )
        }
    }

    fun openConversation(conversationId: String) {
        val record = conversationRepository.get(conversationId) ?: return
        stopCurrentTurn()
        val restoredMessages = synchronized(historyLock) {
            conversationHistory.clear()
            conversationHistory.addAll(record.messages.takeLast(MAX_HISTORY_MESSAGES))
            conversationHistory.toList()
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
                statusLabel = "等待中",
                contextUsage = record.restoredUsage(),
                activeConversationId = record.id,
                activeSession = restoredSession,
                sessionHistory = restoredHistory,
                conversationMessages = restoredMessages,
                pendingConfirmation = null,
                streamingReply = restoredSession?.finalReply.orEmpty(),
                errorMessage = null,
                isRunning = false,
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
    ) {
        val priorHistory = synchronized(historyLock) { conversationHistory.toList() }
        val stepHistory = mutableListOf<ConversationMessage>()
        val compactedStepNotes = mutableListOf<String>()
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

        try {
            while (stepIndex < MAX_STEPS && isTurnActive(turnId)) {
                stepIndex++
                val stepStart = System.currentTimeMillis()
                val settings = settingsRepository.settings.value
                val target = settings.selectedTarget() ?: error("未选择可用的模型")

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
                    updateWorkingStatus(turnId, "观察屏幕 ($stepIndex)")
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

                updateWorkingStatus(turnId, "思考中 ($stepIndex)")
                val streamBuffer = StringBuilder()
                val requestHistory = buildLoopHistory(
                    priorHistory = priorHistory,
                    initialPrompt = initialPrompt,
                    compactedNotes = compactedStepNotes,
                    stepHistory = stepHistory,
                    stepIndex = stepIndex,
                )
                val friction = (failureStreak + emptyActionStreak + repeatedActionStreak).coerceAtLeast(0)
                val stepEffort = resolveStepReasoningEffort(
                    settings = settings,
                    target = target,
                    friction = friction,
                )
                val request = ModelTurnRequest(
                    target = target,
                    reasoningEffort = stepEffort,
                    speedTier = settings.effectiveSpeedTier(),
                    systemPrompt = safetyPolicyEngine.buildSystemPrompt(settings.engine.confirmationMode),
                    userPrompt = nextPrompt,
                    history = requestHistory,
                    observation = observation,
                    attachedImages = imagesForStep,
                    audioWavBytes = audioForStep,
                )
                imagesForStep = emptyList()
                audioForStep = null

                val requestStart = System.currentTimeMillis()
                taskLogRepository.log(
                    LogLevel.Info,
                    TAG,
                    "Model request step=$stepIndex model=${target.model.modelId} speed=${request.speedTier.wireValue ?: "standard"} effort=${request.reasoningEffort.wireValue} adaptive=${settings.adaptiveThinking} friction=$friction",
                )
                val result = modelClient.runTurn(request) { delta ->
                    if (!isTurnActive(turnId)) return@runTurn
                    streamBuffer.append(delta)
                    val text = streamBuffer.toString()
                    _state.update { it.copy(streamingReply = text) }
                    if (settings.overlayVoice.replyWindowEnabled) {
                        OverlayStateBus.updateReply(text, visible = true, streaming = true)
                    }
                }
                if (!isTurnActive(turnId)) return
                val modelMs = System.currentTimeMillis() - requestStart
                taskLogRepository.log(
                    LogLevel.Info,
                    TAG,
                    "Model reply step=$stepIndex in ${modelMs}ms (chars=${result.replyText.length}, actions=${result.actions.size})",
                )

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
                    compactStepHistoryIfNeeded(stepHistory, compactedStepNotes)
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
                    listOf(AgentAction.Finish(result.replyText.ifBlank { "已完成" }))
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
                        val finalText = action.reply.ifBlank { result.replyText.ifBlank { "任务已完成" } }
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
                            recordStep(sessionId, stepIndex, action, "Denied", false, "User denied action")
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
                compactStepHistoryIfNeeded(stepHistory, compactedStepNotes)
            }

            if (isTurnActive(turnId)) {
                val limitReply = "已达最大步数 ($MAX_STEPS)"
                if (historyPersistedUserGoal) {
                    appendHistory("assistant", limitReply)
                }
                finishSession(turnId, sessionId, limitReply)
            }
        } catch (_: CancellationException) {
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
            OverlayStateBus.hidePointer()
            OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, "失败", visible = OverlayStateBus.state.value.capsuleVisible)
            OverlayStateBus.updateReply(message, visible = settingsRepository.settings.value.overlayVoice.replyWindowEnabled, streaming = false)
            val failedSession = taskLogRepository.getSession(sessionId)
            persistActiveConversationSnapshot(failedSession)
            _state.update {
                it.copy(
                    capsuleState = AgentCapsuleState.Idle,
                    statusLabel = "失败",
                    errorMessage = message,
                    isRunning = false,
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
        OverlayStateBus.hidePointer()
        OverlayStateBus.updateCapsule(AgentCapsuleState.Takeover, "需要人工接管", visible = true)
        if (settingsRepository.settings.value.overlayVoice.replyWindowEnabled) {
            OverlayStateBus.updateReply(reason, visible = true, streaming = false)
        }
        taskLogRepository.updateSessionStatus(sessionId, TaskSessionStatus.WaitingTakeover)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Takeover,
                statusLabel = "需要人工接管",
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
        OverlayStateBus.hidePointer()
        OverlayStateBus.updateCapsule(AgentCapsuleState.Takeover, "等待确认", visible = true)
        taskLogRepository.updateSessionStatus(sessionId, TaskSessionStatus.WaitingConfirmation)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Takeover,
                statusLabel = "等待确认",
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
        OverlayStateBus.hidePointer()
        OverlayStateBus.updateCapsule(AgentCapsuleState.Idle, "等待中", visible = OverlayStateBus.state.value.capsuleVisible)
        if (settingsRepository.settings.value.overlayVoice.replyWindowEnabled) {
            OverlayStateBus.updateReply(finalReply, visible = true, streaming = false)
        }
        val finishedSession = taskLogRepository.getSession(sessionId)
        persistActiveConversationSnapshot(finishedSession)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Idle,
                statusLabel = "等待中",
                streamingReply = finalReply,
                pendingConfirmation = null,
                isRunning = false,
                activeSession = finishedSession,
            )
        }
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
        conversationRepository.updateSnapshot(
            id = conversationId,
            messages = synchronized(historyLock) { conversationHistory.toList() },
            lastSession = currentSession,
            lastUsage = stateSnapshot.contextUsage,
            sessions = allSessions,
        )
    }

    private fun appendHistory(role: String, text: String) {
        val snapshot = synchronized(historyLock) {
            conversationHistory += ConversationMessage(role = role, text = text)
            if (conversationHistory.size > MAX_HISTORY_MESSAGES) {
                conversationHistory.removeAt(0)
            }
            conversationHistory.toList()
        }
        _state.update { it.copy(conversationMessages = snapshot) }
        persistActiveConversationSnapshot()
    }

    private fun buildSessionProgressSummary(session: TaskSessionLog): String = buildString {
        val reply = session.finalReply?.trim().orEmpty()
        if (reply.isNotEmpty()) {
            append(reply)
        } else {
            append("上一轮任务：").append(session.prompt.take(120))
        }
        if (session.steps.isNotEmpty()) {
            val recent = session.steps.takeLast(5).joinToString(" -> ") { it.summary }
            append("（已执行 ${session.steps.size} 步：$recent）")
        }
    }.trim()

    private fun isContinuationPrompt(prompt: String): Boolean {
        val normalized = prompt.trim().lowercase(Locale.ROOT)
        return normalized.length <= 24 && CONTINUATION_MARKERS.any { normalized.contains(it) }
    }

    private fun publishError(message: String) {
        taskLogRepository.log(LogLevel.Warn, TAG, message)
        _state.update {
            it.copy(
                capsuleState = AgentCapsuleState.Idle,
                statusLabel = "等待中",
                errorMessage = message,
                isRunning = false,
            )
        }
    }

    private fun isTurnActive(turnId: Long): Boolean = activeTurnId.get() == turnId

    private fun actionSummary(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> "点击 (${action.x.toInt()}, ${action.y.toInt()})"
        is AgentAction.TapElement -> "点击元素 #${action.index}"
        is AgentAction.LongPress -> if (action.index != null) "长按元素 #${action.index}" else "长按 (${action.x?.toInt() ?: 0}, ${action.y?.toInt() ?: 0})"
        is AgentAction.Scroll -> "滚动 ${action.direction}"
        is AgentAction.Swipe -> "滑动屏幕"
        is AgentAction.TypeText -> "输入文本"
        is AgentAction.PressKey -> "按键 ${action.key}"
        is AgentAction.LaunchApp -> "打开 ${action.packageName}"
        is AgentAction.Wait -> "等待 ${action.ms}ms"
        is AgentAction.RequestTakeover -> "请求人工接管"
        is AgentAction.Finish -> "完成任务"
    }

    private fun buildSkydiveSessionContext(
        goal: String,
        history: List<ConversationMessage>,
        previousSteps: List<TaskStepLog>,
    ): String = buildString {
        appendLine("Current user goal: $goal")
        val recentMessages = history.takeLast(6)
        if (recentMessages.isNotEmpty()) {
            appendLine()
            appendLine("Recent conversation context:")
            for (msg in recentMessages) {
                val role = if (msg.role == "assistant") "Assistant" else "User"
                val text = msg.text.replace('\n', ' ').trim().take(220)
                if (text.isNotEmpty()) {
                    appendLine("- $role: $text")
                }
            }
        }
        val recentSteps = previousSteps.takeLast(8)
        if (recentSteps.isNotEmpty()) {
            appendLine()
            appendLine("Recent actions already performed:")
            for (step in recentSteps) {
                val mark = if (step.success) "ok" else "failed"
                appendLine("- #${step.stepIndex} ${step.summary} ($mark)")
            }
        }
    }.trim()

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
        compactedNotes: List<String>,
        stepHistory: List<ConversationMessage>,
        stepIndex: Int,
    ): List<ConversationMessage> {
        if (stepIndex == 1) return priorHistory
        return buildList(priorHistory.size + stepHistory.size + 2) {
            addAll(priorHistory)
            // Keep the active task goal pinned at the start of the loop so long tasks never lose it.
            add(ConversationMessage(role = "user", text = "[Task Goal] $initialPrompt"))
            if (compactedNotes.isNotEmpty()) {
                add(
                    ConversationMessage(
                        role = "user",
                        text = "Earlier steps summary: ${compactedNotes.takeLast(MAX_COMPACTED_NOTES).joinToString(" | ")}",
                    ),
                )
            }
            addAll(stepHistory)
        }
    }

    private fun compactStepHistoryIfNeeded(
        stepHistory: MutableList<ConversationMessage>,
        compactedNotes: MutableList<String>,
    ) {
        if (stepHistory.size <= MAX_LOOP_HISTORY_MESSAGES) return
        val chunkSize = LOOP_HISTORY_COMPACT_CHUNK.coerceAtMost(stepHistory.size)
        val dropped = stepHistory.subList(0, chunkSize).toList()
        stepHistory.subList(0, chunkSize).clear()
        val summary = dropped.joinToString("; ") { msg ->
            val role = if (msg.role == "assistant") "A" else "U"
            "$role:${msg.text.replace('\n', ' ').trim().take(72)}"
        }
        compactedNotes += summary.take(MAX_COMPACTED_NOTE_CHARS)
        while (compactedNotes.size > MAX_COMPACTED_NOTES) {
            compactedNotes.removeAt(0)
        }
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
        const val MAX_STEPS = 120
        const val MAX_SKYDIVE_STEPS = 240
        const val MAX_HISTORY_MESSAGES = 24
        const val MAX_SESSION_HISTORY = 20
        const val MAX_LOOP_HISTORY_MESSAGES = 24
        const val LOOP_HISTORY_COMPACT_CHUNK = 12
        const val MAX_COMPACTED_NOTES = 4
        const val MAX_COMPACTED_NOTE_CHARS = 360
        const val MAX_STEP_REPLY_HISTORY_CHARS = 180
        const val MAX_CONSECUTIVE_EMPTY_ACTION_NUDGES = 2
        const val DEFAULT_UI_TREE_TIMEOUT_MS = 200L
        const val BROWSER_GAME_UI_TREE_TIMEOUT_MS = 150L
        const val A11Y_BACKOFF_FAILURE_THRESHOLD = 2
        const val A11Y_BACKOFF_SKIP_STEPS = 6
        val CONTINUATION_MARKERS = listOf("继续", "接着", "再试", "重试", "恢复", "continue", "resume", "retry")
        const val MAX_RECENT_SKYDIVE_ACTIONS = 12
        const val STEP_SNAPSHOT_INTERVAL = 4
        const val SKYDIVE_SNAPSHOT_INTERVAL_STEPS = 5
        const val GOAL_ANCHOR_INTERVAL_STEPS = 16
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
