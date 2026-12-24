// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.skydive

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.bk.nekodive.MainActivity
import io.bk.nekodive.NekoDiveApp
import io.bk.nekodive.R
import io.bk.nekodive.data.LogLevel
import io.bk.nekodive.data.TaskLogRepository
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.engine.EngineImageCodec
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.provider.ProviderRequestException
import io.bk.nekodive.overlay.OverlayStateBus
import io.bk.nekodive.ui.kit.components.AgentCapsuleState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.PeerConnection
import java.util.concurrent.atomic.AtomicLong

sealed interface SkydiveEvent {
    data class Phase(val label: String) : SkydiveEvent
    data class Connected(val sessionId: String) : SkydiveEvent
    data class ActionExecuted(val commandId: String, val summary: String, val succeeded: Boolean, val detail: String?) : SkydiveEvent
    data class ReplyText(val text: String, val isDelta: Boolean) : SkydiveEvent
    data class Error(val message: String) : SkydiveEvent
    data class Closed(val reason: String) : SkydiveEvent
}

data class SkydiveSessionRequest(
    val resultCode: Int,
    val data: Intent,
    val provider: ProviderSetting,
    val modelSlug: String,
    val reasoningEffort: String,
    val initialPrompt: String,
    val sessionContext: String? = null,
)

object SkydiveSessionBus {
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    @Volatile
    private var pendingRequest: SkydiveSessionRequest? = null

    @Volatile
    private var activeService: SkydiveSessionService? = null

    @Volatile
    var onEvent: ((SkydiveEvent) -> Unit)? = null

    @Volatile
    var onRequestProjection: (((resultCode: Int, data: Intent) -> Unit) -> Unit)? = null

    fun currentModelSlug(): String? = activeService?.currentModelSlug

    fun isConnected(): Boolean = activeService?.isSessionConnected == true

    fun sendInstruction(text: String): Boolean = activeService?.sendInstruction(text) == true

    fun start(context: Context, request: SkydiveSessionRequest) {
        pendingRequest = request
        val intent = Intent(context.applicationContext, SkydiveSessionService::class.java).apply {
            action = SkydiveSessionService.ACTION_START
        }
        context.applicationContext.startForegroundService(intent)
    }

    fun stop(context: Context) {
        pendingRequest = null
        activeService?.shutdown(AppLocaleManager.string(context, R.string.rt_skydive_stopped_by_user))
        runCatching {
            val intent = Intent(context.applicationContext, SkydiveSessionService::class.java).apply {
                action = SkydiveSessionService.ACTION_STOP
            }
            context.applicationContext.startService(intent)
        }.onFailure { }
    }

    internal fun consumePendingRequest(): SkydiveSessionRequest? = pendingRequest.also { pendingRequest = null }

    internal fun attach(service: SkydiveSessionService) {
        activeService = service
        _active.value = true
    }

    internal fun detach(service: SkydiveSessionService) {
        if (activeService === service) {
            activeService = null
            _active.value = false
        }
    }
}

class SkydiveSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var eglBase: EglBase? = null
    private var capturer: SkydiveProjectionCapturer? = null
    private var rtcClient: SkydiveRtcClient? = null
    private var sessionJob: Job? = null
    private var statsJob: Job? = null
    private val eventChannel = Channel<SkydiveServerEvent>(Channel.UNLIMITED)
    private val cmdCount = AtomicLong(0L)
    private val cmdTotalMs = AtomicLong(0L)
    private val cmdMaxMs = AtomicLong(0L)

    @Volatile
    internal var currentModelSlug: String? = null
        private set

    @Volatile
    internal var isSessionConnected: Boolean = false
        private set

    @Volatile
    private var shuttingDown = false

    private var initialPrompt: String? = null
    private var initialPromptSent = false
    private val loggedOtherEventTypes = HashSet<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        SkydiveSessionBus.attach(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown(AppLocaleManager.string(this, R.string.rt_skydive_stopped_by_user))
            return START_NOT_STICKY
        }
        val req = SkydiveSessionBus.consumePendingRequest()
        if (req == null || req.resultCode != Activity.RESULT_OK) {
            stopSelf()
            return START_NOT_STICKY
        }
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        startForegroundCompat(hasMic)
        beginSession(req, hasMic)
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val phys = EngineImageCodec.physicalDisplaySize(this)
        val nextGeometry = SkydiveGeometry.create(phys.x, phys.y)
        capturer?.updateGeometry(nextGeometry)
        rtcClient?.updateVideoOutputFormat(nextGeometry)
    }

    override fun onDestroy() {
        cleanupResources()
        SkydiveSessionBus.detach(this)
        scope.cancel()
        super.onDestroy()
    }

    internal fun sendInstruction(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !isSessionConnected) return false
        return rtcClient?.sendText(SkydiveEvents.buildInputTextAppend(trimmed)) == true
    }

    internal fun shutdown(reason: String) {
        if (shuttingDown) return
        shuttingDown = true
        isSessionConnected = false
        val app = NekoDiveApp.from(this)
        app.taskLogRepository.log(LogLevel.Info, TAG, "Session closing: $reason")
        SkydiveSessionBus.onEvent?.invoke(SkydiveEvent.Closed(reason))
        cleanupResources()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun beginSession(req: SkydiveSessionRequest, hasMic: Boolean) {
        sessionJob?.cancel()
        statsJob?.cancel()
        statsJob = null
        shuttingDown = false
        isSessionConnected = false
        initialPromptSent = false
        loggedOtherEventTypes.clear()
        cmdCount.set(0L)
        cmdTotalMs.set(0L)
        cmdMaxMs.set(0L)
        initialPrompt = req.initialPrompt.trim().takeIf(String::isNotEmpty)
        currentModelSlug = req.modelSlug

        val app = NekoDiveApp.from(this)
        val taskLog = app.taskLogRepository
        sessionJob = scope.launch {
            try {
                emitPhase(AppLocaleManager.string(this@SkydiveSessionService, R.string.rt_skydive_phase_starting_stream))
                val projectionManager = getSystemService(MediaProjectionManager::class.java)
                val projection = projectionManager.getMediaProjection(req.resultCode, req.data)
                    ?: error(AppLocaleManager.string(this@SkydiveSessionService, R.string.rt_skydive_projection_failed))

                val egl = EglBase.create()
                eglBase = egl
                val phys = EngineImageCodec.physicalDisplaySize(this@SkydiveSessionService)
                val geometry = SkydiveGeometry.create(phys.x, phys.y)
                val screenCapturer = SkydiveProjectionCapturer(
                    context = this@SkydiveSessionService,
                    eglContext = egl.eglBaseContext,
                    mediaProjection = projection,
                    initialGeometry = geometry,
                    targetFps = SkydiveRtcClient.TARGET_FPS,
                    onProjectionStopped = {
                        shutdown(AppLocaleManager.string(this@SkydiveSessionService, R.string.rt_skydive_projection_ended))
                    },
                )
                capturer = screenCapturer

                val client = SkydiveRtcClient(
                    context = this@SkydiveSessionService,
                    eglBase = egl,
                    enableMicrophone = hasMic,
                    onDataChannelOpen = {
                        taskLog.log(LogLevel.Info, TAG, "DataChannel opened (${SkydiveModels.DATA_CHANNEL_LABEL})")
                    },
                    onDataChannelMessage = { raw ->
                        eventChannel.trySend(SkydiveEvents.parseServerEvent(raw))
                    },
                    onConnectionStateChanged = { state ->
                        when (state) {
                            PeerConnection.PeerConnectionState.FAILED,
                            PeerConnection.PeerConnectionState.CLOSED,
                            -> shutdown(
                                AppLocaleManager.string(
                                    this@SkydiveSessionService,
                                    R.string.rt_skydive_webrtc_disconnected,
                                ),
                            )
                            else -> Unit
                        }
                    },
                    onLogStats = { summary ->
                        taskLog.log(LogLevel.Info, STATS_TAG, summary)
                    },
                )
                rtcClient = client

                emitPhase(AppLocaleManager.string(this@SkydiveSessionService, R.string.rt_skydive_phase_connecting))
                val offerStartMs = SystemClock.elapsedRealtime()
                val offerSdp = client.prepareOffer(screenCapturer)
                val offerMs = SystemClock.elapsedRealtime() - offerStartMs
                val handshakeStartMs = SystemClock.elapsedRealtime()
                val handshake = SkydiveApi.createSession(
                    transport = app.modelClient.transport,
                    provider = req.provider,
                    offerSdp = offerSdp,
                    modelSlug = req.modelSlug,
                    reasoningEffort = req.reasoningEffort,
                    extraContext = req.sessionContext,
                )
                val handshakeMs = SystemClock.elapsedRealtime() - handshakeStartMs
                taskLog.log(
                    LogLevel.Info,
                    TAG,
                    "Skydive session created: ${handshake.sessionId} (offerMs=$offerMs handshakeMs=$handshakeMs fps=${SkydiveRtcClient.TARGET_FPS} res=${geometry.videoWidth}x${geometry.videoHeight})",
                )
                SkydiveSessionBus.onEvent?.invoke(SkydiveEvent.Connected(handshake.sessionId))
                client.applyAnswer(handshake.answerSdp)

                statsJob = launch {
                    val powerManager = getSystemService(PowerManager::class.java)
                    var prevRawFrames = screenCapturer.totalRawFrames()
                    var stalledIntervals = 0
                    while (isActive && !shuttingDown) {
                        delay(SkydiveRtcClient.STATS_INTERVAL_MS)
                        if (shuttingDown) break
                        client.requestStatsLog(buildStatsExtra(screenCapturer))
                        val currentRawFrames = screenCapturer.totalRawFrames()
                        val interactive = powerManager?.isInteractive != false
                        if (interactive && currentRawFrames == prevRawFrames) {
                            stalledIntervals++
                        } else {
                            stalledIntervals = 0
                        }
                        prevRawFrames = currentRawFrames
                        val visible = screenCapturer.isCapturedContentVisible()
                        val stalled = (!visible && stalledIntervals >= 1) || stalledIntervals >= 2
                        if (stalled) {
                            val stalledSec = stalledIntervals * (SkydiveRtcClient.STATS_INTERVAL_MS / 1000L)
                            val stallReason = AppLocaleManager.string(
                                this@SkydiveSessionService,
                                R.string.rt_skydive_capture_stalled,
                            )
                            taskLog.log(
                                LogLevel.Warn,
                                TAG,
                                "Screen capture stalled (0 frames in ${stalledSec}s, visible=$visible, rawFrames=$currentRawFrames)",
                            )
                            SkydiveSessionBus.onEvent?.invoke(SkydiveEvent.Error(stallReason))
                            shutdown(stallReason)
                            break
                        }
                    }
                }

                val executor = SkydiveCommandExecutor(
                    executionRouter = app.executionRouter,
                    geometryProvider = { screenCapturer.currentGeometry() },
                )

                for (event in eventChannel) {
                    if (shuttingDown) break
                    handleServerEvent(event, executor, client, taskLog)
                }
            } catch (_: CancellationException) {
                // Normal shutdown
            } catch (error: ProviderRequestException) {
                val msg = error.message ?: AppLocaleManager.string(
                    this@SkydiveSessionService,
                    R.string.rt_skydive_create_failed,
                )
                taskLog.log(LogLevel.Error, TAG, msg)
                SkydiveSessionBus.onEvent?.invoke(SkydiveEvent.Error(msg))
                shutdown(msg)
            } catch (error: Throwable) {
                val msg = error.message ?: AppLocaleManager.string(
                    this@SkydiveSessionService,
                    R.string.rt_skydive_connect_failed,
                )
                taskLog.log(LogLevel.Error, TAG, msg)
                SkydiveSessionBus.onEvent?.invoke(SkydiveEvent.Error(msg))
                shutdown(msg)
            }
        }
    }

    private suspend fun handleServerEvent(
        event: SkydiveServerEvent,
        executor: SkydiveCommandExecutor,
        client: SkydiveRtcClient,
        taskLog: TaskLogRepository,
    ) {
        when (event) {
            is SkydiveServerEvent.SessionCreated -> {
                isSessionConnected = true
                emitPhase(NekoDiveApp.from(this).settingsRepository.liveControlStatusLabel(this))
                if (!initialPromptSent) {
                    val prompt = initialPrompt
                    if (!prompt.isNullOrBlank()) {
                        initialPromptSent = true
                        client.sendText(SkydiveEvents.buildInputTextAppend(prompt))
                    }
                }
            }

            is SkydiveServerEvent.ComputerCommands -> {
                val updates = event.updates
                if (updates.isEmpty()) return
                val batchSize = updates.size
                val results = ArrayList<SkydiveCommandResult>(batchSize)
                val postEvents = ArrayList<SkydiveEvent>(batchSize)
                var closeAfterBatch = false
                val batchStartNs = SystemClock.elapsedRealtimeNanos()
                for (update in updates) {
                    if (closeAfterBatch) {
                        val ts = System.currentTimeMillis().toDouble()
                        results.add(SkydiveCommandResult(update.commandId, false, ts, "session_hung_up"))
                        continue
                    }
                    val cmdStartNs = SystemClock.elapsedRealtimeNanos()
                    val outcome = executor.execute(update.command)
                    val cmdMs = (SystemClock.elapsedRealtimeNanos() - cmdStartNs) / 1_000_000L
                    val completedTs = System.currentTimeMillis().toDouble()
                    recordCommandLatency(cmdMs)
                    if (outcome.isSuccess) {
                        val summary = outcome.getOrDefault("ok")
                        results.add(SkydiveCommandResult(update.commandId, true, completedTs))
                        when (val cmd = update.command) {
                            is SkydiveCommand.Label -> {
                                if (!cmd.text.isNullOrBlank()) {
                                    postEvents.add(SkydiveEvent.ReplyText(cmd.text, isDelta = false))
                                } else {
                                    taskLog.log(
                                        LogLevel.Info,
                                        TAG,
                                        "Skydive empty label payload: ${cmd.rawJson}",
                                    )
                                }
                            }
                            is SkydiveCommand.NoOp -> {
                                taskLog.log(LogLevel.Info, TAG, "Ignored no-op command: ${cmd.type}")
                            }
                            is SkydiveCommand.Hold,
                            SkydiveCommand.Wait,
                            -> Unit
                            is SkydiveCommand.Release -> {
                                if (summary != "noop") {
                                    postEvents.add(
                                        SkydiveEvent.ActionExecuted(update.commandId, summary, true, null),
                                    )
                                }
                            }
                            else -> {
                                postEvents.add(
                                    SkydiveEvent.ActionExecuted(update.commandId, summary, true, null),
                                )
                            }
                        }
                        if (cmdMs >= SLOW_CMD_MS && update.command !is SkydiveCommand.Sleep) {
                            taskLog.log(LogLevel.Warn, TAG, "Slow command (${cmdMs}ms): $summary")
                        }
                        if (update.command is SkydiveCommand.Hangup || update.command is SkydiveCommand.Stop) {
                            closeAfterBatch = true
                        }
                    } else {
                        val code = outcome.exceptionOrNull()?.message ?: "execution_failed"
                        results.add(SkydiveCommandResult(update.commandId, false, completedTs, code))
                        postEvents.add(
                            SkydiveEvent.ActionExecuted(
                                update.commandId,
                                AppLocaleManager.string(this, R.string.rt_skydive_action_failed, code),
                                false,
                                code,
                            ),
                        )
                    }
                }
                // Acknowledge results on the DataChannel before dispatching UI/listener work.
                client.sendText(SkydiveEvents.buildCommandResults(results))
                val batchMs = (SystemClock.elapsedRealtimeNanos() - batchStartNs) / 1_000_000L
                Log.d(TAG, "cmdBatch n=$batchSize cmdMs=$batchMs")
                val listener = SkydiveSessionBus.onEvent
                if (listener != null) {
                    for (item in postEvents) {
                        listener.invoke(item)
                    }
                }
                if (closeAfterBatch) {
                    shutdown(AppLocaleManager.string(this, R.string.rt_skydive_session_ended))
                }
            }

            is SkydiveServerEvent.ReplyText -> {
                SkydiveSessionBus.onEvent?.invoke(SkydiveEvent.ReplyText(event.text, event.isDelta))
            }

            is SkydiveServerEvent.Error -> {
                val msg = listOfNotNull(event.code, event.message).joinToString(": ").ifBlank {
                    AppLocaleManager.string(this, R.string.rt_skydive_server_error)
                }
                taskLog.log(LogLevel.Error, TAG, "Server error: $msg")
                SkydiveSessionBus.onEvent?.invoke(SkydiveEvent.Error(msg))
                if (event.code == "rate_limit_exceeded") {
                    shutdown(AppLocaleManager.string(this, R.string.rt_skydive_rate_limit))
                }
            }

            is SkydiveServerEvent.SafetyStarted -> {
                taskLog.log(LogLevel.Info, TAG, "Safety check started")
            }

            is SkydiveServerEvent.SafetyFinished -> {
                taskLog.log(LogLevel.Info, TAG, "Safety check finished")
            }

            SkydiveServerEvent.Closed -> shutdown(AppLocaleManager.string(this, R.string.rt_skydive_server_closed))
            is SkydiveServerEvent.InputAccepted -> Unit
            is SkydiveServerEvent.Other -> {
                if (event.type.isNotBlank() && loggedOtherEventTypes.add(event.type)) {
                    taskLog.log(LogLevel.Info, TAG, "Unhandled server event: ${event.type}")
                }
            }
        }
    }

    private fun recordCommandLatency(cmdMs: Long) {
        cmdCount.incrementAndGet()
        cmdTotalMs.addAndGet(cmdMs)
        while (true) {
            val prev = cmdMaxMs.get()
            if (cmdMs <= prev || cmdMaxMs.compareAndSet(prev, cmdMs)) break
        }
    }

    private fun buildStatsExtra(screenCapturer: SkydiveProjectionCapturer): String {
        val count = cmdCount.getAndSet(0L)
        val total = cmdTotalMs.getAndSet(0L)
        val max = cmdMaxMs.getAndSet(0L)
        val cap = screenCapturer.captureStatsSummary()
        return if (count > 0L) {
            "$cap cmdAvgMs=${total / count} cmdMaxMs=$max cmdN=$count"
        } else {
            cap
        }
    }

    private fun emitPhase(label: String) {
        SkydiveSessionBus.onEvent?.invoke(SkydiveEvent.Phase(label))
        OverlayStateBus.updateCapsule(AgentCapsuleState.Working, label, visible = true)
    }

    private fun cleanupResources() {
        statsJob?.cancel()
        statsJob = null
        sessionJob?.cancel()
        sessionJob = null
        // Dispose capturer before closing WebRTC PeerConnection/VideoSource to avoid native use-after-free.
        runCatching { capturer?.dispose() }.onFailure { }
        capturer = null
        runCatching { rtcClient?.close() }.onFailure { }
        rtcClient = null
        runCatching { eglBase?.release() }.onFailure { }
        eglBase = null
        currentModelSlug = null
    }

    private fun startForegroundCompat(includeMic: Boolean) {
        val stopIntent = Intent(this, SkydiveSessionService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            1,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_neocat_brand)
            .setContentTitle(AppLocaleManager.string(this, R.string.rt_skydive_notif_title))
            .setContentText(AppLocaleManager.string(this, R.string.rt_skydive_notif_text))
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, AppLocaleManager.string(this, R.string.rt_skydive_notif_stop), stopPending)
            .build()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (includeMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            type
        } else {
            0
        }
        startForeground(NOTIFICATION_ID, notification, fgsType)
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            AppLocaleManager.string(this, R.string.rt_skydive_notif_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        mgr.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "Skydive"
        private const val STATS_TAG = "SkydiveStats"
        private const val SLOW_CMD_MS = 150L
        private const val CHANNEL_ID = "nekodive_skydive"
        private const val NOTIFICATION_ID = 2042
        const val ACTION_START = "io.bk.nekodive.action.SKYDIVE_START"
        const val ACTION_STOP = "io.bk.nekodive.action.SKYDIVE_STOP"
    }
}
