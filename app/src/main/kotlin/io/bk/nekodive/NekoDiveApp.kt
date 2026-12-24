// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import io.bk.nekodive.agent.AgentOrchestrator
import io.bk.nekodive.agent.SafetyPolicyEngine
import io.bk.nekodive.agent.SpeechTranscriber
import io.bk.nekodive.agent.VoiceInputController
import io.bk.nekodive.data.ConversationRepository
import io.bk.nekodive.data.CredentialStorage
import io.bk.nekodive.data.DisplayTarget
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.TaskLogRepository
import io.bk.nekodive.engine.ExecutionRouter
import io.bk.nekodive.engine.PermissionHealthRepository
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.mcp.McpServer
import io.bk.nekodive.model.ModelClient
import io.bk.nekodive.model.auth.ProviderCredentials
import io.bk.nekodive.model.skydive.SkydiveSessionBus
import io.bk.nekodive.overlay.OverlayStateBus
import io.bk.nekodive.ui.kit.components.AgentCapsuleState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.lsposed.hiddenapibypass.HiddenApiBypass

class NekoDiveApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _keepScreenOnActive = MutableStateFlow(false)
    val keepScreenOnActive: StateFlow<Boolean> = _keepScreenOnActive.asStateFlow()

    private var screenWakeLock: PowerManager.WakeLock? = null

    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var credentialStorage: CredentialStorage
        private set
    lateinit var taskLogRepository: TaskLogRepository
        private set
    lateinit var conversationRepository: ConversationRepository
        private set
    lateinit var executionRouter: ExecutionRouter
        private set
    lateinit var permissionHealthRepository: PermissionHealthRepository
        private set
    lateinit var providerCredentials: ProviderCredentials
        private set
    lateinit var modelClient: ModelClient
        private set
    lateinit var safetyPolicyEngine: SafetyPolicyEngine
        private set
    lateinit var speechTranscriber: SpeechTranscriber
        private set
    lateinit var voiceInputController: VoiceInputController
        private set
    lateinit var agentOrchestrator: AgentOrchestrator
        private set
    lateinit var mcpServer: McpServer
        private set

    override fun onCreate() {
        super.onCreate()
        AppLocaleManager.init(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }.onFailure { }
        }

        settingsRepository = SettingsRepository(this)
        credentialStorage = CredentialStorage(this)
        taskLogRepository = TaskLogRepository(this)
        conversationRepository = ConversationRepository(this)
        executionRouter = ExecutionRouter(this)
        permissionHealthRepository = PermissionHealthRepository(
            injectedShizuku = executionRouter.shizukuBackend,
            injectedRootDaemon = executionRouter.rootDaemonBackend,
        )
        providerCredentials = ProviderCredentials(credentialStorage)
        modelClient = ModelClient(providerCredentials)
        safetyPolicyEngine = SafetyPolicyEngine()
        speechTranscriber = SpeechTranscriber(
            http = modelClient.httpClient,
            transport = modelClient.transport,
            credentialStorage = credentialStorage,
        )
        voiceInputController = VoiceInputController(this)
        voiceInputController.speechTranscriber = speechTranscriber
        voiceInputController.onRequestHostActivity = { focusMainActivity() }
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    if (activity is ComponentActivity) {
                        voiceInputController.attachHostActivity(activity)
                    }
                }

                override fun onActivityPaused(activity: Activity) {
                    if (activity is ComponentActivity) {
                        voiceInputController.detachHostActivity(activity)
                    }
                }

                override fun onActivityDestroyed(activity: Activity) {
                    if (activity is ComponentActivity) {
                        voiceInputController.onHostActivityDestroyed(activity)
                    }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            },
        )
        agentOrchestrator = AgentOrchestrator(
            context = this,
            executionRouter = executionRouter,
            modelClient = modelClient,
            safetyPolicyEngine = safetyPolicyEngine,
            taskLogRepository = taskLogRepository,
            conversationRepository = conversationRepository,
            settingsRepository = settingsRepository,
        )
        mcpServer = McpServer(
            context = this,
            executionRouter = executionRouter,
            permissionHealthRepository = permissionHealthRepository,
            taskLogRepository = taskLogRepository,
            tokenProvider = { settingsRepository.settings.value.mcp.bearerToken },
        )

        wireVisualAndOverlayCallbacks()
        observeSettingsSync()
        observeKeepScreenOnSync()
        observeVoiceOverlaySync()
    }

    fun startOverlayVoiceCommand() {
        if (!voiceInputController.hasRecordAudioPermission()) {
            focusMainActivity()
            return
        }
        val settings = settingsRepository.settings.value
        val captureNativeWav = speechTranscriber.shouldAttachNativeWav(settings)
        OverlayStateBus.updateCapsule(
            state = AgentCapsuleState.Listening,
            label = AppLocaleManager.string(this, R.string.overlay_capsule_listening),
            visible = true,
        )
        voiceInputController.startListening(
            enableDucking = settings.overlayVoice.audioDuckingEnabled,
            captureNativeWav = captureNativeWav,
            settings = settings,
        ) { text, wavBytes ->
            val trimmed = text.trim()
            if (trimmed.isNotEmpty() || wavBytes != null) {
                agentOrchestrator.startTask(
                    prompt = trimmed,
                    attachedAudioWav = wavBytes,
                )
            } else if (!agentOrchestrator.state.value.isRunning) {
                OverlayStateBus.updateCapsule(
                    state = AgentCapsuleState.Idle,
                    label = AppLocaleManager.string(this, R.string.overlay_capsule_idle),
                    visible = OverlayStateBus.state.value.capsuleVisible,
                )
            }
        }
    }

    fun focusMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(intent) }.onFailure { }
    }

    private fun wireVisualAndOverlayCallbacks() {
        executionRouter.onActionVisual = { x, y, isClick ->
            OverlayStateBus.showPointer(x = x, y = y, clickPulse = isClick)
        }

        OverlayStateBus.onCapsuleAction = {
            val isTaskRunning = agentOrchestrator.state.value.isRunning ||
                SkydiveSessionBus.active.value
            when (OverlayStateBus.state.value.capsuleState) {
                AgentCapsuleState.Working -> {
                    voiceInputController.stopListening()
                    agentOrchestrator.stopCurrentTurn()
                }
                AgentCapsuleState.Takeover -> {
                    if (agentOrchestrator.state.value.pendingConfirmation != null) {
                        focusMainActivity()
                    } else {
                        agentOrchestrator.resumeAfterTakeover()
                    }
                }
                AgentCapsuleState.Listening -> {
                    voiceInputController.stopListening()
                    if (isTaskRunning) {
                        agentOrchestrator.stopCurrentTurn()
                    } else {
                        OverlayStateBus.updateCapsule(
                            state = AgentCapsuleState.Idle,
                            label = AppLocaleManager.string(this, R.string.overlay_capsule_idle),
                            visible = OverlayStateBus.state.value.capsuleVisible,
                        )
                    }
                }
                AgentCapsuleState.Idle -> {
                    if (isTaskRunning) {
                        agentOrchestrator.stopCurrentTurn()
                    } else if (voiceInputController.hasRecordAudioPermission()) {
                        startOverlayVoiceCommand()
                    } else {
                        focusMainActivity()
                    }
                }
            }
        }

        OverlayStateBus.onCapsuleTap = {
            focusMainActivity()
        }

        OverlayStateBus.onCapsuleSubmitText = { raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                agentOrchestrator.startTask(prompt = trimmed, fromOverlay = true)
            }
        }

        OverlayStateBus.onCapsulePositionSaved = { x, y ->
            settingsRepository.updateOverlayVoice { current ->
                current.copy(capsuleOffsetX = x, capsuleOffsetY = y)
            }
        }
    }

    private fun observeSettingsSync() {
        appScope.launch {
            settingsRepository.settings.collect { settings ->
                executionRouter.rootAccelerationEnabled = settings.engine.rootAccelerationEnabled
                executionRouter.uiTreeDiffEnabled = settings.engine.uiTreeDiffEnabled
                executionRouter.displayTarget = settings.engine.displayTarget
                if (settings.engine.displayTarget == DisplayTarget.MainScreen && executionRouter.activeDisplayId != 0) {
                    executionRouter.releaseVirtualDisplay()
                }
                OverlayStateBus.setOrangeGlow(settings.overlayVoice.orangeGlowEnabled)
                OverlayStateBus.setReplyWindowEnabled(settings.overlayVoice.replyWindowEnabled)
                OverlayStateBus.setSavedCapsulePosition(
                    x = settings.overlayVoice.capsuleOffsetX,
                    y = settings.overlayVoice.capsuleOffsetY,
                )
                mcpServer.syncConfig(settings.mcp)
            }
        }
    }

    private fun observeKeepScreenOnSync() {
        appScope.launch {
            combine(
                settingsRepository.settings,
                agentOrchestrator.state,
                SkydiveSessionBus.active,
            ) { settings, agentState, skydiveActive ->
                settings.keepScreenOnWhileRunning && (agentState.isRunning || skydiveActive)
            }
                .distinctUntilChanged()
                .collect { enabled ->
                    applyKeepScreenOn(enabled)
                }
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun applyKeepScreenOn(enabled: Boolean) {
        _keepScreenOnActive.value = enabled
        if (enabled) {
            val wakeLock = screenWakeLock ?: runCatching {
                @Suppress("DEPRECATION")
                getSystemService(PowerManager::class.java)
                    ?.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, WAKE_LOCK_TAG)
                    ?.apply { setReferenceCounted(false) }
            }.getOrNull()?.also { screenWakeLock = it }
            if (wakeLock != null && !wakeLock.isHeld) {
                runCatching { wakeLock.acquire() }
            }
        } else {
            screenWakeLock?.let { wakeLock ->
                if (wakeLock.isHeld) {
                    runCatching { wakeLock.release() }
                }
            }
        }
    }

    private fun observeVoiceOverlaySync() {
        appScope.launch {
            voiceInputController.state.collect { voiceState ->
                val overlay = OverlayStateBus.state.value
                if (!overlay.serviceRunning) return@collect
                if (voiceState.isListening) {
                    val label = voiceState.partialText.trim()
                        .ifEmpty { AppLocaleManager.string(this@NekoDiveApp, R.string.overlay_capsule_listening) }
                    OverlayStateBus.updateCapsule(
                        state = AgentCapsuleState.Listening,
                        label = label,
                        visible = overlay.capsuleVisible,
                    )
                } else if (voiceState.isTranscribing) {
                    OverlayStateBus.updateCapsule(
                        state = AgentCapsuleState.Listening,
                        label = AppLocaleManager.string(this@NekoDiveApp, R.string.overlay_capsule_transcribing),
                        visible = overlay.capsuleVisible,
                    )
                } else if (overlay.capsuleState == AgentCapsuleState.Listening) {
                    val error = voiceState.errorMessage
                    if (!error.isNullOrBlank() && !voiceInputController.hasResumedHostActivity()) {
                        Toast.makeText(this@NekoDiveApp, error, Toast.LENGTH_SHORT).show()
                    }
                    if (agentOrchestrator.state.value.isRunning) {
                        OverlayStateBus.updateCapsule(
                            state = AgentCapsuleState.Working,
                            label = agentOrchestrator.state.value.statusLabel,
                            visible = overlay.capsuleVisible,
                        )
                    } else {
                        OverlayStateBus.updateCapsule(
                            state = AgentCapsuleState.Idle,
                            label = AppLocaleManager.string(this@NekoDiveApp, R.string.overlay_capsule_idle),
                            visible = overlay.capsuleVisible,
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val WAKE_LOCK_TAG = "Nekodive:KeepScreenOn"

        fun from(context: Context): NekoDiveApp = context.applicationContext as NekoDiveApp
    }
}
