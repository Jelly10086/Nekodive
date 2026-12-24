// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.agent

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import io.bk.nekodive.R
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.VoiceEngineMode
import io.bk.nekodive.i18n.AppLocaleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

data class VoiceInputState(
    val isListening: Boolean = false,
    val isTranscribing: Boolean = false,
    val partialText: String = "",
    val finalText: String = "",
    val errorMessage: String? = null,
    val isRecordingAudio: Boolean = false,
    val elapsedMs: Long = 0L,
    val waveformLevels: List<Float> = emptyList(),
    val activeBackend: String? = null,
) {
    val isActive: Boolean get() = isListening || isTranscribing
}

class VoiceInputController(context: Context) {
    private data class RecognitionCandidate(
        val component: ComponentName,
        val label: String,
        val isSystem: Boolean,
        val hasMicPermission: Boolean,
        val isDefault: Boolean,
    )

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(VoiceInputState())
    val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val sessionSeq = AtomicInteger(0)
    private val launcherSeq = AtomicInteger(0)
    private val blockedServiceComponents: MutableSet<ComponentName> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var speechRecognizer: SpeechRecognizer? = null
    private var activeServiceComponent: ComponentName? = null
    private var activeServicePackage: String? = null
    private var activeServiceLabel: String? = null
    private var sessionStartElapsedMs: Long = 0L
    private var serviceReady: Boolean = false
    private var heardSpeech: Boolean = false
    private var startupWatchdogJob: Job? = null
    private var candidateQueue: ArrayDeque<RecognitionCandidate> = ArrayDeque()
    private var captureNativeWavActive: Boolean = false
    private var localPcmSessionActive: Boolean = false
    private var activeSettings: AppSettings? = null
    private var transcribeJob: Job? = null
    private var elapsedTickerJob: Job? = null

    private var resumedHostActivity: WeakReference<ComponentActivity>? = null
    private var activeLauncherHost: WeakReference<ComponentActivity>? = null
    private var activeActivityLauncher: ActivityResultLauncher<Intent>? = null
    private var pendingActivitySessionId: Int? = null
    private var pendingActivityIntent: Intent? = null
    private var hostWaitTimeoutJob: Job? = null

    /** Called when foreground system speech activity fallback needs a resumed host Activity. */
    var onRequestHostActivity: (() -> Unit)? = null

    /** Optional built-in transcriber used for local PCM capture modes. */
    var speechTranscriber: SpeechTranscriber? = null

    private var focusRequest: AudioFocusRequest? = null
    private var audioRecord: AudioRecord? = null
    private var recordJob: Job? = null
    private val pcmBuffer = ByteArrayOutputStream()
    private val pcmLock = Any()
    private val waveformRing = FloatArray(WAVEFORM_BAR_COUNT)
    private var onFinalCallback: ((String, ByteArray?) -> Unit)? = null

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    fun hasResumedHostActivity(): Boolean {
        val host = resumedHostActivity?.get() ?: return false
        return !host.isFinishing && !host.isDestroyed
    }

    fun attachHostActivity(activity: ComponentActivity) {
        resumedHostActivity = WeakReference(activity)
        val pendingSession = pendingActivitySessionId
        val pendingIntent = pendingActivityIntent
        if (pendingSession != null && pendingIntent != null && pendingSession == sessionSeq.get()) {
            pendingActivitySessionId = null
            pendingActivityIntent = null
            hostWaitTimeoutJob?.cancel()
            hostWaitTimeoutJob = null
            launchSpeechActivityOnHost(pendingSession, activity, pendingIntent)
        }
    }

    fun detachHostActivity(activity: ComponentActivity) {
        if (resumedHostActivity?.get() === activity) {
            resumedHostActivity = null
        }
    }

    fun onHostActivityDestroyed(activity: ComponentActivity) {
        detachHostActivity(activity)
        if (activeLauncherHost?.get() === activity) {
            unregisterActiveLauncher()
            if (!activity.isChangingConfigurations && _state.value.isListening) {
                stopInternal(deliverResult = false)
            }
        }
    }

    fun dismissError() {
        if (_state.value.errorMessage != null) {
            _state.value = _state.value.copy(errorMessage = null)
        }
    }

    fun startListening(
        enableDucking: Boolean = true,
        captureNativeWav: Boolean = false,
        settings: AppSettings? = null,
        onFinalResult: ((text: String, wavBytes: ByteArray?) -> Unit)? = null,
    ) {
        if (!hasRecordAudioPermission()) {
            _state.value = VoiceInputState(
                isListening = false,
                errorMessage = AppLocaleManager.string(appContext, R.string.rt_voice_mic_permission_required),
            )
            return
        }
        stopInternal(deliverResult = false)
        val sessionId = sessionSeq.incrementAndGet()
        onFinalCallback = onFinalResult
        activeSettings = settings
        val transcriber = speechTranscriber
        val recordLocally = when {
            captureNativeWav -> true
            settings != null && transcriber != null -> transcriber.shouldRecordLocally(settings)
            else -> false
        }
        val attachWav = when {
            captureNativeWav -> true
            settings != null && transcriber != null -> transcriber.shouldAttachNativeWav(settings)
            else -> false
        }
        captureNativeWavActive = attachWav
        localPcmSessionActive = recordLocally
        serviceReady = false
        heardSpeech = false
        sessionStartElapsedMs = SystemClock.elapsedRealtime()
        waveformRing.fill(0f)

        if (enableDucking) {
            requestDuckingFocus()
        }
        _partialTranscript.value = ""
        val backendLabel = when {
            attachWav -> "gemini"
            recordLocally -> when (settings?.overlayVoice?.voiceEngineMode) {
                VoiceEngineMode.OpenAiCompatible -> "api"
                else -> "builtin"
            }
            else -> "system"
        }
        _state.value = VoiceInputState(
            isListening = true,
            isRecordingAudio = recordLocally,
            elapsedMs = 0L,
            waveformLevels = List(WAVEFORM_BAR_COUNT) { 0f },
            activeBackend = backendLabel,
        )

        if (recordLocally) {
            val autoStop = settings?.overlayVoice?.voiceAutoStopOnSilence ?: false
            if (!startPcmCapture(sessionId = sessionId, autoStopOnSilence = autoStop)) {
                abandonDuckingFocus()
                _state.value = VoiceInputState(
                    isListening = false,
                    isRecordingAudio = false,
                    errorMessage = AppLocaleManager.string(appContext, R.string.rt_voice_record_start_failed),
                )
                onFinalCallback = null
                captureNativeWavActive = false
                localPcmSessionActive = false
                return
            }
            startElapsedTicker(sessionId)
            return
        }

        startSystemRecognitionFlow(sessionId)
    }

    fun stopListening(): ByteArray? {
        val current = _state.value
        if (current.isTranscribing) {
            cancel()
            return null
        }
        if (localPcmSessionActive) {
            val sessionId = sessionSeq.get()
            val attachWav = captureNativeWavActive
            val settings = activeSettings
            val callback = onFinalCallback
            val wav = stopPcmCaptureAndEncodeWav()
            elapsedTickerJob?.cancel()
            elapsedTickerJob = null
            abandonDuckingFocus()
            localPcmSessionActive = false
            captureNativeWavActive = false
            onFinalCallback = null

            if (wav == null || wav.size <= MIN_VALID_WAV_BYTES) {
                _state.value = VoiceInputState(
                    isListening = false,
                    isTranscribing = false,
                    isRecordingAudio = false,
                    errorMessage = AppLocaleManager.string(appContext, R.string.rt_voice_recording_too_short),
                )
                return null
            }

            if (!attachWav && !heardSpeech) {
                _state.value = VoiceInputState(
                    isListening = false,
                    isTranscribing = false,
                    isRecordingAudio = false,
                    errorMessage = AppLocaleManager.string(appContext, R.string.rt_voice_no_speech_detected),
                )
                return null
            }

            if (attachWav) {
                _state.value = VoiceInputState(
                    isListening = false,
                    isTranscribing = false,
                    isRecordingAudio = false,
                )
                callback?.invoke("", wav)
                return wav
            }

            val transcriber = speechTranscriber
            if (transcriber != null && settings != null) {
                startTranscription(
                    sessionId = sessionId,
                    wavBytes = wav,
                    settings = settings,
                    transcriber = transcriber,
                    callback = callback,
                )
                return wav
            }

            _state.value = VoiceInputState(
                isListening = false,
                isTranscribing = false,
                isRecordingAudio = false,
                errorMessage = AppLocaleManager.string(appContext, R.string.rt_voice_no_transcriber),
            )
            return null
        }

        val text = _state.value.finalText.ifBlank { _state.value.partialText }
        val callback = onFinalCallback
        stopInternal(deliverResult = false)
        if (callback != null && text.isNotBlank()) {
            callback(text, null)
        }
        return null
    }

    fun cancel() {
        stopInternal(deliverResult = false)
        _partialTranscript.value = ""
        _state.value = VoiceInputState()
    }

    fun release() {
        cancel()
    }

    private fun startTranscription(
        sessionId: Int,
        wavBytes: ByteArray,
        settings: AppSettings,
        transcriber: SpeechTranscriber,
        callback: ((String, ByteArray?) -> Unit)?,
    ) {
        transcribeJob?.cancel()
        _state.value = _state.value.copy(
            isListening = false,
            isTranscribing = true,
            isRecordingAudio = false,
            errorMessage = null,
        )
        transcribeJob = mainScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                transcriber.transcribe(wavBytes, settings)
            }
            if (sessionId != sessionSeq.get()) return@launch
            transcribeJob = null
            when (outcome) {
                is TranscriptionOutcome.Success -> {
                    val text = outcome.text.trim()
                    _partialTranscript.value = text
                    _state.value = VoiceInputState(
                        isListening = false,
                        isTranscribing = false,
                        partialText = text,
                        finalText = text,
                        activeBackend = outcome.backend,
                    )
                    if (text.isNotEmpty()) {
                        callback?.invoke(text, null)
                    }
                }
                is TranscriptionOutcome.FallbackToSystem -> {
                    Log.i(TAG, "Falling back to system speech recognizer: ${outcome.reason}")
                    onFinalCallback = callback
                    _state.value = VoiceInputState(
                        isListening = true,
                        isTranscribing = false,
                        activeBackend = "system",
                    )
                    startSystemRecognitionFlow(sessionId)
                }
                is TranscriptionOutcome.Failure -> {
                    _state.value = VoiceInputState(
                        isListening = false,
                        isTranscribing = false,
                        errorMessage = outcome.message,
                    )
                }
            }
        }
    }

    private fun startElapsedTicker(sessionId: Int) {
        elapsedTickerJob?.cancel()
        elapsedTickerJob = mainScope.launch {
            while (isActive && sessionId == sessionSeq.get() && localPcmSessionActive) {
                val elapsed = (SystemClock.elapsedRealtime() - sessionStartElapsedMs).coerceAtLeast(0L)
                _state.value = _state.value.copy(elapsedMs = elapsed)
                delay(100L)
            }
        }
    }

    private fun startSystemRecognitionFlow(sessionId: Int) {
        mainScope.launch {
            if (sessionId != sessionSeq.get()) return@launch
            val candidates = resolveRecognitionServiceCandidates()
            candidateQueue = ArrayDeque(candidates)
            if (candidateQueue.isEmpty()) {
                if (launchSpeechActivityFallback(sessionId)) {
                    return@launch
                }
                if (blockedServiceComponents.isEmpty() && SpeechRecognizer.isRecognitionAvailable(appContext)) {
                    startRecognizerWithCandidate(sessionId, null)
                    return@launch
                }
                abandonDuckingFocus()
                _state.value = VoiceInputState(
                    isListening = false,
                    errorMessage = AppLocaleManager.string(appContext, R.string.rt_voice_no_service_available),
                )
                stopInternal(deliverResult = false)
                return@launch
            }
            val firstCandidate = candidateQueue.removeFirst()
            startRecognizerWithCandidate(sessionId, firstCandidate)
        }
    }

    private fun startRecognizerWithCandidate(
        sessionId: Int,
        candidate: RecognitionCandidate?,
    ) {
        if (sessionId != sessionSeq.get()) return
        startupWatchdogJob?.cancel()
        startupWatchdogJob = null
        val old = speechRecognizer
        speechRecognizer = null
        destroyRecognizer(old)

        activeServiceComponent = candidate?.component
        activeServicePackage = candidate?.component?.packageName
        activeServiceLabel = candidate?.label
        serviceReady = false
        heardSpeech = false
        sessionStartElapsedMs = SystemClock.elapsedRealtime()

        Log.i(
            TAG,
            "startRecognizer: pkg=${activeServicePackage ?: "default"} label=${activeServiceLabel ?: "default"}",
        )

        val recognizer = try {
            if (candidate != null) {
                SpeechRecognizer.createSpeechRecognizer(appContext, candidate.component)
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }
        } catch (error: Throwable) {
            Log.w(TAG, "createSpeechRecognizer failed: pkg=$activeServicePackage", error)
            handleServiceFailureAndFallback(
                sessionId = sessionId,
                error = SpeechRecognizer.ERROR_CLIENT,
                markBlocked = candidate != null,
            )
            return
        }

        speechRecognizer = recognizer
        recognizer.setRecognitionListener(createRecognitionListener(sessionId))
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, AppLocaleManager.effectiveLocale(appContext).toLanguageTag())
        }
        try {
            recognizer.startListening(intent)
            startupWatchdogJob = mainScope.launch {
                delay(START_WATCHDOG_MS)
                if (sessionId != sessionSeq.get() || serviceReady || heardSpeech) return@launch
                Log.w(TAG, "RecognitionService watchdog timeout: pkg=$activeServicePackage")
                handleServiceFailureAndFallback(
                    sessionId = sessionId,
                    error = SpeechRecognizer.ERROR_CLIENT,
                    markBlocked = true,
                )
            }
        } catch (error: Throwable) {
            Log.w(TAG, "startListening failed: pkg=$activeServicePackage", error)
            handleServiceFailureAndFallback(
                sessionId = sessionId,
                error = SpeechRecognizer.ERROR_CLIENT,
                markBlocked = candidate != null,
            )
        }
    }

    private fun handleServiceFailureAndFallback(
        sessionId: Int,
        error: Int,
        markBlocked: Boolean,
    ) {
        if (sessionId != sessionSeq.get()) return
        startupWatchdogJob?.cancel()
        startupWatchdogJob = null
        if (markBlocked) {
            activeServiceComponent?.let { comp ->
                if (blockedServiceComponents.add(comp)) {
                    Log.w(TAG, "Marked RecognitionService unavailable in-process: $comp")
                }
            }
        }
        if (tryNextFallbackCandidate(sessionId)) return
        if (launchSpeechActivityFallback(sessionId)) return
        _state.value = _state.value.copy(
            isListening = false,
            isTranscribing = false,
            isRecordingAudio = false,
            errorMessage = formatRecognitionError(
                error = error,
                serviceLabel = activeServiceLabel,
                servicePackage = activeServicePackage,
            ),
        )
        stopInternal(deliverResult = false)
    }

    private fun launchSpeechActivityFallback(sessionId: Int): Boolean {
        if (sessionId != sessionSeq.get()) return false
        val intent = buildRecognizeSpeechActivityIntent()
        if (!canLaunchSpeechActivity(intent)) {
            Log.w(TAG, "No foreground ACTION_RECOGNIZE_SPEECH activity available")
            return false
        }
        val oldRecognizer = speechRecognizer
        speechRecognizer = null
        destroyRecognizer(oldRecognizer)
        abandonDuckingFocus()
        activeServiceComponent = null
        activeServicePackage = null
        activeServiceLabel = null

        val host = resumedHostActivity?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
        if (host != null) {
            return launchSpeechActivityOnHost(sessionId, host, intent)
        }
        val requestHost = onRequestHostActivity ?: return false
        Log.i(TAG, "Deferring ACTION_RECOGNIZE_SPEECH until host Activity resumes")
        pendingActivitySessionId = sessionId
        pendingActivityIntent = intent
        hostWaitTimeoutJob?.cancel()
        hostWaitTimeoutJob = mainScope.launch {
            delay(HOST_ACTIVITY_TIMEOUT_MS)
            if (sessionId != sessionSeq.get() || pendingActivitySessionId != sessionId) return@launch
            pendingActivitySessionId = null
            pendingActivityIntent = null
            Log.w(TAG, "Timed out waiting for host Activity to launch ACTION_RECOGNIZE_SPEECH")
            _state.value = _state.value.copy(
                isListening = false,
                isTranscribing = false,
                isRecordingAudio = false,
                errorMessage = AppLocaleManager.string(appContext, R.string.rt_voice_open_app_first),
            )
            stopInternal(deliverResult = false)
        }
        requestHost()
        return true
    }

    private fun launchSpeechActivityOnHost(
        sessionId: Int,
        host: ComponentActivity,
        intent: Intent,
    ): Boolean {
        if (sessionId != sessionSeq.get()) return false
        unregisterActiveLauncher()
        val key = "nekodive_voice_asr_${launcherSeq.incrementAndGet()}"
        val launcher = try {
            host.activityResultRegistry.register(
                key,
                ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                unregisterActiveLauncher()
                handleActivityRecognitionResult(sessionId, result.resultCode, result.data)
            }
        } catch (error: Throwable) {
            Log.w(TAG, "Failed to register ACTION_RECOGNIZE_SPEECH launcher", error)
            return false
        }
        activeLauncherHost = WeakReference(host)
        activeActivityLauncher = launcher
        return try {
            Log.i(TAG, "Launching foreground ACTION_RECOGNIZE_SPEECH activity")
            launcher.launch(intent)
            true
        } catch (error: ActivityNotFoundException) {
            Log.w(TAG, "ACTION_RECOGNIZE_SPEECH activity not found", error)
            unregisterActiveLauncher()
            false
        } catch (error: Throwable) {
            Log.w(TAG, "Failed to launch ACTION_RECOGNIZE_SPEECH activity", error)
            unregisterActiveLauncher()
            false
        }
    }

    private fun handleActivityRecognitionResult(
        sessionId: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        if (sessionId != sessionSeq.get()) return
        if (resultCode != Activity.RESULT_OK) {
            Log.i(TAG, "Foreground speech activity finished without result: resultCode=$resultCode")
            _state.value = _state.value.copy(
                isListening = false,
                isTranscribing = false,
                isRecordingAudio = false,
                errorMessage = null,
            )
            stopInternal(deliverResult = false)
            return
        }
        val text = data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull { !it.isNullOrBlank() }
            ?.trim()
            .orEmpty()
        Log.i(TAG, "Foreground speech activity result length=${text.length}")
        if (text.isEmpty()) {
            _state.value = _state.value.copy(
                isListening = false,
                isTranscribing = false,
                isRecordingAudio = false,
                errorMessage = AppLocaleManager.string(appContext, R.string.rt_voice_no_speech_recognized),
            )
            stopInternal(deliverResult = false)
            return
        }
        _partialTranscript.value = text
        _state.value = _state.value.copy(
            partialText = text,
            finalText = text,
            errorMessage = null,
        )
        stopInternal(deliverResult = true)
    }

    private fun unregisterActiveLauncher() {
        val launcher = activeActivityLauncher
        activeActivityLauncher = null
        activeLauncherHost = null
        try {
            launcher?.unregister()
        } catch (_: Throwable) {
        }
    }

    private fun buildRecognizeSpeechActivityIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, AppLocaleManager.effectiveLocale(appContext).toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, AppLocaleManager.string(appContext, R.string.rt_voice_speak_prompt))
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

    private fun canLaunchSpeechActivity(intent: Intent): Boolean {
        return try {
            appContext.packageManager.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(0L),
            ).any { it.activityInfo?.enabled == true && it.activityInfo?.exported == true }
        } catch (_: Throwable) {
            false
        }
    }

    private fun tryNextFallbackCandidate(sessionId: Int): Boolean {
        while (candidateQueue.isNotEmpty()) {
            val next = candidateQueue.removeFirst()
            if (blockedServiceComponents.contains(next.component)) continue
            if (next.hasMicPermission || next.isSystem) {
                startRecognizerWithCandidate(sessionId, next)
                return true
            }
        }
        return false
    }

    private fun destroyRecognizer(target: SpeechRecognizer?) {
        if (target == null) return
        try {
            target.stopListening()
            target.cancel()
            target.destroy()
        } catch (_: Throwable) {
        }
    }

    private fun stopInternal(deliverResult: Boolean) {
        val closedSeq = sessionSeq.incrementAndGet()
        startupWatchdogJob?.cancel()
        startupWatchdogJob = null
        transcribeJob?.cancel()
        transcribeJob = null
        elapsedTickerJob?.cancel()
        elapsedTickerJob = null
        hostWaitTimeoutJob?.cancel()
        hostWaitTimeoutJob = null
        pendingActivitySessionId = null
        pendingActivityIntent = null
        unregisterActiveLauncher()

        val wav = if (deliverResult) stopPcmCaptureAndEncodeWav() else {
            stopPcmCaptureOnly()
            null
        }
        val callback = onFinalCallback
        onFinalCallback = null
        captureNativeWavActive = false
        localPcmSessionActive = false
        activeSettings = null

        val oldRecognizer = speechRecognizer
        speechRecognizer = null
        mainScope.launch {
            destroyRecognizer(oldRecognizer)
            if (sessionSeq.get() == closedSeq) {
                candidateQueue.clear()
            }
        }
        abandonDuckingFocus()

        val text = _state.value.finalText.ifBlank { _state.value.partialText }
        _state.value = _state.value.copy(
            isListening = false,
            isTranscribing = false,
            isRecordingAudio = false,
        )
        if (deliverResult && callback != null && (text.isNotBlank() || wav != null)) {
            callback(text, wav)
        }
    }

    private fun createRecognitionListener(sessionId: Int): RecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (sessionId != sessionSeq.get()) return
            serviceReady = true
            startupWatchdogJob?.cancel()
            startupWatchdogJob = null
        }

        override fun onBeginningOfSpeech() {
            if (sessionId != sessionSeq.get()) return
            serviceReady = true
            heardSpeech = true
            startupWatchdogJob?.cancel()
            startupWatchdogJob = null
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (sessionId != sessionSeq.get()) return
            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            pushWaveformLevel(normalized)
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            if (sessionId != sessionSeq.get()) return
            serviceReady = true
            heardSpeech = true
            startupWatchdogJob?.cancel()
            startupWatchdogJob = null
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
            if (text.isNotEmpty()) {
                _partialTranscript.value = text
                _state.value = _state.value.copy(partialText = text)
            }
        }

        override fun onResults(results: Bundle?) {
            if (sessionId != sessionSeq.get()) return
            startupWatchdogJob?.cancel()
            startupWatchdogJob = null
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            val elapsedMs = SystemClock.elapsedRealtime() - sessionStartElapsedMs
            if (text.isEmpty() && !heardSpeech && elapsedMs < EARLY_EMPTY_FAILURE_MS) {
                Log.w(
                    TAG,
                    "onResults empty early: pkg=$activeServicePackage elapsedMs=$elapsedMs",
                )
                handleServiceFailureAndFallback(
                    sessionId = sessionId,
                    error = SpeechRecognizer.ERROR_NO_MATCH,
                    markBlocked = true,
                )
                return
            }
            _partialTranscript.value = text
            _state.value = _state.value.copy(
                partialText = text,
                finalText = text,
                errorMessage = null,
            )
            stopInternal(deliverResult = true)
        }

        override fun onError(error: Int) {
            if (sessionId != sessionSeq.get()) return
            startupWatchdogJob?.cancel()
            startupWatchdogJob = null
            val elapsedMs = SystemClock.elapsedRealtime() - sessionStartElapsedMs
            val isEarlyEmptyError = (
                error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                ) && !heardSpeech && elapsedMs < EARLY_EMPTY_FAILURE_MS
            Log.w(
                TAG,
                "onError: error=$error pkg=$activeServicePackage elapsedMs=$elapsedMs " +
                    "heardSpeech=$heardSpeech earlyEmpty=$isEarlyEmptyError",
            )
            if (localPcmSessionActive && recordJob?.isActive == true) {
                return
            }
            if (isFallbackEligibleError(error) || isEarlyEmptyError) {
                handleServiceFailureAndFallback(
                    sessionId = sessionId,
                    error = error,
                    markBlocked = true,
                )
                return
            }
            _state.value = _state.value.copy(
                isListening = false,
                isTranscribing = false,
                isRecordingAudio = false,
                errorMessage = formatRecognitionError(
                    error = error,
                    serviceLabel = activeServiceLabel,
                    servicePackage = activeServicePackage,
                ),
            )
            stopInternal(deliverResult = false)
        }
    }

    private fun isFallbackEligibleError(error: Int): Boolean = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
        SpeechRecognizer.ERROR_CLIENT,
        SpeechRecognizer.ERROR_AUDIO,
        SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS,
        -> true
        else -> false
    }

    private fun resolveRecognitionServiceCandidates(): List<RecognitionCandidate> {
        val pm = appContext.packageManager
        val seen = LinkedHashSet<ComponentName>()
        val result = ArrayList<RecognitionCandidate>()

        fun serviceLabel(pkg: String, rawLabel: CharSequence?): String =
            rawLabel?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: pkg

        val configured = try {
            Settings.Secure.getString(appContext.contentResolver, "voice_recognition_service")
        } catch (_: Throwable) {
            null
        }?.trim().orEmpty()
        if (configured.isNotEmpty()) {
            ComponentName.unflattenFromString(configured)?.let { comp ->
                if (blockedServiceComponents.contains(comp)) return@let
                val hasMic = pm.checkPermission(Manifest.permission.RECORD_AUDIO, comp.packageName) ==
                    PackageManager.PERMISSION_GRANTED
                val appLabel = try {
                    val info = pm.getApplicationInfo(comp.packageName, PackageManager.ApplicationInfoFlags.of(0L))
                    serviceLabel(comp.packageName, pm.getApplicationLabel(info))
                } catch (_: Throwable) {
                    comp.packageName
                }
                if (seen.add(comp)) {
                    result.add(
                        RecognitionCandidate(
                            component = comp,
                            label = appLabel,
                            isSystem = false,
                            hasMicPermission = hasMic,
                            isDefault = true,
                        ),
                    )
                }
            }
        }

        val resolved = try {
            pm.queryIntentServices(
                Intent(RecognitionService.SERVICE_INTERFACE),
                PackageManager.ResolveInfoFlags.of(0L),
            )
        } catch (_: Throwable) {
            emptyList()
        }

        val discovered = resolved.mapNotNull { resolve ->
            val info = resolve.serviceInfo ?: return@mapNotNull null
            if (!info.enabled || !info.exported) return@mapNotNull null
            val comp = ComponentName(info.packageName, info.name)
            if (seen.contains(comp) || blockedServiceComponents.contains(comp)) return@mapNotNull null
            val isSystem = (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (!isSystem && !resolve.isDefault) return@mapNotNull null
            val hasMic = pm.checkPermission(Manifest.permission.RECORD_AUDIO, info.packageName) ==
                PackageManager.PERMISSION_GRANTED
            val label = serviceLabel(info.packageName, resolve.loadLabel(pm))
            RecognitionCandidate(
                component = comp,
                label = label,
                isSystem = isSystem,
                hasMicPermission = hasMic,
                isDefault = resolve.isDefault,
            )
        }.sortedWith(
            compareByDescending<RecognitionCandidate> { it.hasMicPermission && it.isSystem }
                .thenByDescending { it.hasMicPermission && it.isDefault }
                .thenByDescending { it.hasMicPermission }
                .thenByDescending { it.isSystem }
                .thenByDescending { it.isDefault },
        )

        for (candidate in discovered) {
            if (seen.add(candidate.component)) {
                result.add(candidate)
            }
        }
        return result
    }

    private fun formatRecognitionError(
        error: Int,
        serviceLabel: String? = null,
        servicePackage: String? = null,
    ): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> AppLocaleManager.string(appContext, R.string.rt_voice_err_audio)
        SpeechRecognizer.ERROR_CLIENT -> {
            val name = formatServiceName(serviceLabel, servicePackage)
            if (name != null) AppLocaleManager.string(appContext, R.string.rt_voice_err_client_named, name)
            else AppLocaleManager.string(appContext, R.string.rt_voice_err_client)
        }
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
            if (!hasRecordAudioPermission()) {
                AppLocaleManager.string(appContext, R.string.rt_voice_mic_permission_required)
            } else {
                val name = formatServiceName(serviceLabel, servicePackage)
                if (name != null) {
                    AppLocaleManager.string(appContext, R.string.rt_voice_err_mic_service_named, name)
                } else {
                    AppLocaleManager.string(appContext, R.string.rt_voice_err_mic_service)
                }
            }
        }
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        -> AppLocaleManager.string(appContext, R.string.rt_voice_err_network)
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
        -> AppLocaleManager.string(appContext, R.string.rt_voice_no_speech_recognized)
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> AppLocaleManager.string(appContext, R.string.rt_voice_err_busy)
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> AppLocaleManager.string(appContext, R.string.rt_voice_err_too_many_requests)
        SpeechRecognizer.ERROR_SERVER -> AppLocaleManager.string(appContext, R.string.rt_voice_err_server)
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> AppLocaleManager.string(appContext, R.string.rt_voice_err_server_disconnected)
        else -> AppLocaleManager.string(appContext, R.string.rt_voice_err_generic, error)
    }

    private fun formatServiceName(label: String?, packageName: String?): String? {
        val cleanLabel = label?.trim()?.takeIf { it.isNotEmpty() }
        val cleanPkg = packageName?.trim()?.takeIf { it.isNotEmpty() }
        return cleanLabel ?: cleanPkg
    }

    private fun requestDuckingFocus() {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener {}
            .build()
        focusRequest = request
        try {
            audioManager.requestAudioFocus(request)
        } catch (_: Throwable) {
        }
    }

    private fun abandonDuckingFocus() {
        focusRequest?.let { req ->
            try {
                audioManager.abandonAudioFocusRequest(req)
            } catch (_: Throwable) {
            }
        }
        focusRequest = null
    }

    private fun pushWaveformLevel(level: Float) {
        System.arraycopy(waveformRing, 1, waveformRing, 0, waveformRing.size - 1)
        waveformRing[waveformRing.size - 1] = level.coerceIn(0f, 1f)
        val snapshot = waveformRing.toList()
        _state.value = _state.value.copy(waveformLevels = snapshot)
    }

    @SuppressLint("MissingPermission")
    private fun startPcmCapture(
        sessionId: Int,
        autoStopOnSilence: Boolean,
    ): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            Log.w(TAG, "AudioRecord.getMinBufferSize failed: $minBuf")
            return false
        }
        val bufferSize = maxOf(minBuf * 2, SAMPLE_RATE_HZ)
        val recorder = createAudioRecord(MediaRecorder.AudioSource.MIC, bufferSize)
            ?: createAudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufferSize)
            ?: return false
        synchronized(pcmLock) { pcmBuffer.reset() }
        try {
            recorder.startRecording()
        } catch (error: Throwable) {
            Log.w(TAG, "AudioRecord.startRecording failed", error)
            recorder.release()
            return false
        }
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            Log.w(TAG, "AudioRecord did not enter RECORDSTATE_RECORDING: ${recorder.recordingState}")
            recorder.release()
            return false
        }
        audioRecord = recorder
        recordJob = ioScope.launch {
            // 1280 bytes = 640 samples = 40ms @ 16kHz mono 16-bit PCM (~25 Hz waveform refresh).
            val chunk = ByteArray(1280)
            var speechMs = 0L
            var silenceMs = 0L
            var diagAccumMs = 0L
            var smoothedLevel = 0f
            var triggeredAutoStop = false
            while (isActive && sessionId == sessionSeq.get()) {
                val read = recorder.read(chunk, 0, chunk.size)
                if (read > 0) {
                    val reachedCap = synchronized(pcmLock) {
                        if (pcmBuffer.size() < MAX_PCM_BYTES) {
                            pcmBuffer.write(chunk, 0, read)
                        }
                        pcmBuffer.size() >= MAX_PCM_BYTES
                    }
                    val rms = computeRawRms(chunk, read)
                    val db = if (rms > 1e-5f) 20f * log10(rms) else -100f
                    val normalizedDb = ((db - WAVEFORM_DB_FLOOR) / (WAVEFORM_DB_CEIL - WAVEFORM_DB_FLOOR))
                        .coerceIn(0f, 1f)
                    val perceptual = normalizedDb.pow(0.7f)
                    val frameMs = (read / 2L) * 1000L / SAMPLE_RATE_HZ
                    // Fast attack, smooth decay so speech bounces crisply and rests cleanly.
                    smoothedLevel = if (perceptual > smoothedLevel) {
                        smoothedLevel * 0.2f + perceptual * 0.8f
                    } else {
                        smoothedLevel * 0.65f + perceptual * 0.35f
                    }
                    val displayLevel = smoothedLevel.coerceIn(0f, 1f)
                    mainScope.launch {
                        if (sessionId == sessionSeq.get() && localPcmSessionActive) {
                            pushWaveformLevel(displayLevel)
                        }
                    }

                    if (db >= SPEECH_DB_THRESHOLD) {
                        speechMs += frameMs
                        silenceMs = 0L
                        if (speechMs >= MIN_SPEECH_MS) {
                            heardSpeech = true
                        }
                    } else if (heardSpeech) {
                        silenceMs += frameMs
                    }

                    diagAccumMs += frameMs
                    if (diagAccumMs >= 1000L) {
                        diagAccumMs = 0L
                        Log.i(
                            TAG,
                            String.format(
                                Locale.US,
                                "pcm rms=%.4f db=%.1f level=%.2f heard=%s source=%d",
                                rms,
                                db,
                                displayLevel,
                                heardSpeech,
                                recorder.audioSource,
                            ),
                        )
                    }

                    if (reachedCap || (autoStopOnSilence && heardSpeech && silenceMs >= AUTO_STOP_SILENCE_MS)) {
                        triggeredAutoStop = true
                        break
                    }
                } else if (read < 0) {
                    Log.w(TAG, "AudioRecord.read returned error=$read")
                    break
                }
            }
            if (triggeredAutoStop && sessionId == sessionSeq.get()) {
                mainScope.launch {
                    if (sessionId == sessionSeq.get() && localPcmSessionActive) {
                        stopListening()
                    }
                }
            }
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(source: Int, bufferSize: Int): AudioRecord? {
        val recorder = try {
            AudioRecord(
                source,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize,
            )
        } catch (error: Throwable) {
            Log.w(TAG, "AudioRecord construction failed for source=$source", error)
            null
        } ?: return null
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            Log.w(TAG, "AudioRecord failed to initialize for source=$source state=${recorder.state}")
            recorder.release()
            return null
        }
        return recorder
    }

    private fun computeRawRms(bytes: ByteArray, length: Int): Float {
        val sampleCount = length / 2
        if (sampleCount <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        return sqrt(sumSq / sampleCount).toFloat()
    }

    private fun stopPcmCaptureOnly() {
        recordJob?.cancel()
        recordJob = null
        audioRecord?.let { rec ->
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                rec.release()
            } catch (_: Throwable) {
            }
        }
        audioRecord = null
    }

    private fun stopPcmCaptureAndEncodeWav(): ByteArray? {
        stopPcmCaptureOnly()
        val pcm = synchronized(pcmLock) {
            val bytes = pcmBuffer.toByteArray()
            pcmBuffer.reset()
            bytes
        }
        if (pcm.isEmpty()) return null
        return encodePcm16MonoToWav(pcm, SAMPLE_RATE_HZ)
    }

    private fun encodePcm16MonoToWav(pcmBytes: ByteArray, sampleRate: Int): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcmBytes.size)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmBytes.size)
        }.array()
        return header + pcmBytes
    }

    private companion object {
        const val TAG = "VoiceInput"
        const val SAMPLE_RATE_HZ = 16_000
        const val WAVEFORM_BAR_COUNT = 80
        // Cap native audio buffer at ~60 seconds of 16kHz 16-bit mono PCM (~1.92 MB).
        const val MAX_PCM_BYTES = SAMPLE_RATE_HZ * 2 * 60
        const val MIN_VALID_WAV_BYTES = 44 + 3840
        // Logarithmic dB scale tuned for arm's-length tablet microphones.
        const val WAVEFORM_DB_FLOOR = -58f
        const val WAVEFORM_DB_CEIL = -18f
        const val SPEECH_DB_THRESHOLD = -46f
        const val MIN_SPEECH_MS = 120L
        const val AUTO_STOP_SILENCE_MS = 1_800L
        const val START_WATCHDOG_MS = 4_000L
        const val EARLY_EMPTY_FAILURE_MS = 2_000L
        const val HOST_ACTIVITY_TIMEOUT_MS = 3_000L
    }
}
