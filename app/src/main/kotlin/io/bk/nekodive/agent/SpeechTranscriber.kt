// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.agent

import android.util.Log
import io.bk.nekodive.R
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.CredentialStorage
import io.bk.nekodive.data.VoiceEngineMode
import io.bk.nekodive.data.provider.AccountProfile
import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.provider.ProviderRequestException
import io.bk.nekodive.model.provider.ProviderTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext

sealed interface TranscriptionOutcome {
    data class Success(val text: String, val backend: String) : TranscriptionOutcome
    data class FallbackToSystem(val reason: String) : TranscriptionOutcome
    data class Failure(val message: String) : TranscriptionOutcome
}

class SpeechTranscriber(
    private val http: OkHttpClient,
    private val transport: ProviderTransport,
    private val credentialStorage: CredentialStorage,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun hasCustomApiKey(): Boolean = !credentialStorage.read(ASR_API_KEY_ID).isNullOrBlank()

    fun saveCustomApiKey(apiKey: String) {
        credentialStorage.write(ASR_API_KEY_ID, apiKey.trim())
    }

    fun readCustomApiKey(): String = credentialStorage.read(ASR_API_KEY_ID).orEmpty()

    /** Returns true when voice input should record PCM directly instead of delegating to system ASR. */
    fun shouldRecordLocally(settings: AppSettings): Boolean =
        when (settings.overlayVoice.voiceEngineMode) {
            VoiceEngineMode.System -> false
            VoiceEngineMode.GeminiNative -> true
            VoiceEngineMode.OpenAiCompatible -> true
            VoiceEngineMode.Auto -> true
        }

    /** Returns true when captured WAV bytes should be sent directly to a Gemini turn instead of pre-transcribing. */
    fun shouldAttachNativeWav(settings: AppSettings): Boolean {
        val isGemini = settings.selectedTarget()?.protocol?.isGemini == true
        return when (settings.overlayVoice.voiceEngineMode) {
            VoiceEngineMode.GeminiNative -> isGemini
            VoiceEngineMode.Auto -> isGemini
            VoiceEngineMode.OpenAiCompatible,
            VoiceEngineMode.System,
            -> false
        }
    }

    suspend fun transcribe(
        wavBytes: ByteArray,
        settings: AppSettings,
    ): TranscriptionOutcome = withContext(Dispatchers.IO) {
        if (wavBytes.size <= MIN_VALID_WAV_BYTES) {
            return@withContext TranscriptionOutcome.Failure(
                AppLocaleManager.stringOrFallback(
                    R.string.rt_voice_recording_too_short,
                    "Recording too short, please try again",
                ),
            )
        }
        val voice = settings.overlayVoice
        val language = normalizeLanguage(voice.voiceLanguage)
        val startedMs = System.currentTimeMillis()

        when (voice.voiceEngineMode) {
            VoiceEngineMode.System -> {
                TranscriptionOutcome.FallbackToSystem(
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_voice_fallback_system_selected,
                        "System speech recognition selected",
                    ),
                )
            }
            VoiceEngineMode.GeminiNative -> {
                TranscriptionOutcome.Failure(
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_voice_gemini_native_unsupported,
                        "Current model does not support native audio input. Switch to Gemini or change the speech engine.",
                    ),
                )
            }
            VoiceEngineMode.OpenAiCompatible -> {
                val endpoint = resolveOpenAiCompatibleEndpoint(settings)
                    ?: return@withContext TranscriptionOutcome.Failure(
                        AppLocaleManager.stringOrFallback(
                            R.string.rt_voice_configure_endpoint_first,
                            "Please configure the endpoint URL and API key in Overlay & voice first",
                        ),
                    )
                runOpenAiCompatible(wavBytes, endpoint, language, startedMs)
            }
            VoiceEngineMode.Auto -> {
                // 1) Prefer user-configured custom OpenAI-compatible transcription endpoint.
                val customEndpoint = resolveCustomEndpointOnly(settings)
                if (customEndpoint != null) {
                    val result = runOpenAiCompatible(wavBytes, customEndpoint, language, startedMs)
                    if (result is TranscriptionOutcome.Success) return@withContext result
                    Log.w(TAG, "Custom transcription endpoint failed, trying fallback: $result")
                }

                // 2) Try signed-in OpenAI account transcription endpoint when available.
                val accountProvider = findSignedInOpenAiAccountProvider(settings)
                if (accountProvider != null) {
                    val result = runOpenAiAccountTranscribe(wavBytes, accountProvider, language, startedMs)
                    if (result is TranscriptionOutcome.Success) return@withContext result
                    if (result is TranscriptionOutcome.Failure) {
                        Log.w(TAG, "Account transcription unavailable: ${result.message}")
                    }
                }

                // 3) Fall back to any configured OpenAI API-key provider.
                val fallbackEndpoint = resolveProviderApiKeyEndpoint(settings)
                if (fallbackEndpoint != null) {
                    val result = runOpenAiCompatible(wavBytes, fallbackEndpoint, language, startedMs)
                    if (result is TranscriptionOutcome.Success) return@withContext result
                    return@withContext result
                }

                TranscriptionOutcome.FallbackToSystem(
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_voice_no_cloud_endpoint,
                        "No cloud transcription endpoint configured",
                    ),
                )
            }
        }
    }

    private data class OpenAiEndpoint(
        val url: String,
        val apiKey: String,
        val model: String,
        val label: String,
    )

    private fun resolveCustomEndpointOnly(settings: AppSettings): OpenAiEndpoint? {
        val voice = settings.overlayVoice
        val rawBase = voice.voiceBaseUrl.trim().trimEnd('/')
        val key = credentialStorage.read(ASR_API_KEY_ID)?.trim().orEmpty()
        if (rawBase.isEmpty() || key.isEmpty()) return null
        val url = normalizeTranscriptionsUrl(rawBase)
        val model = voice.voiceModel.trim().ifEmpty { DEFAULT_MODEL }
        return OpenAiEndpoint(url = url, apiKey = key, model = model, label = "custom")
    }

    private fun resolveProviderApiKeyEndpoint(settings: AppSettings): OpenAiEndpoint? {
        val candidates = settings.providers
            .filter { it.isEnabled && !it.authMode.isAccount }
            .sortedByDescending { it.id == settings.selectedProviderId }
        for (provider in candidates) {
            val host = provider.baseUrl.trim().lowercase(Locale.ROOT)
            val isSupportedHost = host.contains("api.openai.com") ||
                host.contains("api.groq.com") ||
                host.contains("api.siliconflow.")
            if (!isSupportedHost) continue
            val key = credentialStorage.read(provider.id)?.trim().orEmpty()
            if (key.isEmpty()) continue
            val model = when {
                host.contains("api.groq.com") -> "whisper-large-v3-turbo"
                host.contains("api.siliconflow.") -> "FunAudioLLM/SenseVoiceSmall"
                else -> settings.overlayVoice.voiceModel.trim().ifEmpty { DEFAULT_MODEL }
            }
            return OpenAiEndpoint(
                url = normalizeTranscriptionsUrl(provider.baseUrl),
                apiKey = key,
                model = model,
                label = provider.name,
            )
        }
        return null
    }

    private fun resolveOpenAiCompatibleEndpoint(settings: AppSettings): OpenAiEndpoint? =
        resolveCustomEndpointOnly(settings) ?: resolveProviderApiKeyEndpoint(settings)

    private fun findSignedInOpenAiAccountProvider(settings: AppSettings): ProviderSetting? =
        settings.providers.firstOrNull { provider ->
            provider.isEnabled &&
                provider.accountProfile == AccountProfile.OPENAI_CODEX &&
                transportHasAccountCredential(provider)
        }

    private fun transportHasAccountCredential(provider: ProviderSetting): Boolean =
        credentialStorage.hasCredential("account:${provider.id}")

    private suspend fun runOpenAiAccountTranscribe(
        wavBytes: ByteArray,
        provider: ProviderSetting,
        language: String?,
        startedMs: Long,
    ): TranscriptionOutcome {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "file",
                filename = "speech.wav",
                body = wavBytes.toRequestBody(WAV_MEDIA_TYPE),
            )
            .apply {
                if (!language.isNullOrBlank()) {
                    addFormDataPart("language", language)
                }
            }
            .build()
        val request = Request.Builder()
            .url(CHATGPT_TRANSCRIBE_URL)
            .header("Accept", "application/json")
            .post(body)
            .build()
        return try {
            val text = transport.execute(
                provider = provider,
                protocol = ApiProtocol.OPENAI_RESPONSES,
                baseUrl = CHATGPT_TRANSCRIBE_URL,
                modelId = null,
                modelHeaders = emptyList(),
                request = request,
            ) { response ->
                val raw = response.body.string()
                if (!response.isSuccessful) {
                    val msg = extractErrorMessage(raw) ?: "HTTP ${response.code}"
                    throw ProviderRequestException(msg, response.code)
                }
                extractTranscript(raw)
            }
            val elapsedMs = System.currentTimeMillis() - startedMs
            Log.i(TAG, "transcribe ok backend=account bytes=${wavBytes.size} chars=${text.length} ms=$elapsedMs")
            if (text.isBlank()) {
                TranscriptionOutcome.Failure(
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_voice_no_speech_recognized,
                        "No speech recognized",
                    ),
                )
            } else {
                TranscriptionOutcome.Success(text = text, backend = "account")
            }
        } catch (error: ProviderRequestException) {
            val status = error.status
            Log.w(TAG, "account transcribe failed status=$status msg=${error.message}")
            TranscriptionOutcome.Failure(
                error.message ?: AppLocaleManager.stringOrFallback(
                    R.string.rt_voice_transcribe_failed,
                    "Speech transcription failed",
                ),
            )
        } catch (error: Throwable) {
            coroutineContext.ensureActive()
            Log.w(TAG, "account transcribe error", error)
            TranscriptionOutcome.Failure(
                AppLocaleManager.stringOrFallback(
                    R.string.rt_voice_transcribe_failed_detail,
                    "Speech transcription failed: %1\$s",
                    error.message ?: error.javaClass.simpleName,
                ),
            )
        }
    }

    private suspend fun runOpenAiCompatible(
        wavBytes: ByteArray,
        endpoint: OpenAiEndpoint,
        language: String?,
        startedMs: Long,
    ): TranscriptionOutcome = coroutineScope {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "file",
                filename = "speech.wav",
                body = wavBytes.toRequestBody(WAV_MEDIA_TYPE),
            )
            .addFormDataPart("model", endpoint.model)
            .apply {
                if (!language.isNullOrBlank()) {
                    addFormDataPart("language", language)
                }
            }
            .build()
        val request = Request.Builder()
            .url(endpoint.url)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer ${endpoint.apiKey}")
            .post(body)
            .build()

        val call = http.newCall(request)
        val watcher = launch {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { response ->
                val raw = response.body.string()
                if (!response.isSuccessful) {
                    val detail = extractErrorMessage(raw)
                    val message = when (response.code) {
                        401 -> AppLocaleManager.stringOrFallback(
                            R.string.rt_voice_auth_failed,
                            "Speech API authentication failed. Check your API key.",
                        )
                        404 -> AppLocaleManager.stringOrFallback(
                            R.string.rt_voice_endpoint_not_found,
                            "Invalid speech API endpoint (HTTP 404)",
                        )
                        429 -> AppLocaleManager.stringOrFallback(
                            R.string.rt_voice_rate_limited,
                            "Too many speech transcription requests",
                        )
                        else -> if (detail != null) {
                            AppLocaleManager.stringOrFallback(
                                R.string.rt_voice_http_failed_detail,
                                "Speech transcription failed (HTTP %1\$d): %2\$s",
                                response.code,
                                detail,
                            )
                        } else {
                            AppLocaleManager.stringOrFallback(
                                R.string.rt_voice_http_failed,
                                "Speech transcription failed (HTTP %1\$d)",
                                response.code,
                            )
                        }
                    }
                    return@coroutineScope TranscriptionOutcome.Failure(message)
                }
                val text = extractTranscript(raw)
                val elapsedMs = System.currentTimeMillis() - startedMs
                Log.i(TAG, "transcribe ok backend=${endpoint.label} model=${endpoint.model} bytes=${wavBytes.size} chars=${text.length} ms=$elapsedMs")
                if (text.isBlank()) {
                    TranscriptionOutcome.Failure(
                        AppLocaleManager.stringOrFallback(
                            R.string.rt_voice_no_speech_recognized,
                            "No speech recognized",
                        ),
                    )
                } else {
                    TranscriptionOutcome.Success(text = text, backend = endpoint.label)
                }
            }
        } catch (error: IOException) {
            coroutineContext.ensureActive()
            TranscriptionOutcome.Failure(
                AppLocaleManager.stringOrFallback(
                    R.string.rt_voice_network_failed,
                    "Network request failed: %1\$s",
                    error.message ?: error.javaClass.simpleName,
                ),
            )
        } finally {
            watcher.cancel()
        }
    }

    private fun extractTranscript(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
        val text = (parsed?.get("text") as? JsonPrimitive)?.contentOrNull
        return (text ?: trimmed).trim()
    }

    private fun extractErrorMessage(raw: String): String? {
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return raw.take(160).ifBlank { null }
        val err = obj["error"]
        val msg = when (err) {
            is JsonObject -> (err["message"] as? JsonPrimitive)?.contentOrNull
            is JsonPrimitive -> err.contentOrNull
            else -> null
        } ?: (obj["detail"] as? JsonPrimitive)?.contentOrNull
            ?: (obj["detail"] as? JsonObject)?.get("message")?.let { (it as? JsonPrimitive)?.contentOrNull }
            ?: (obj["message"] as? JsonPrimitive)?.contentOrNull
        return msg?.take(160)?.takeIf(String::isNotBlank)
    }

    private fun normalizeTranscriptionsUrl(rawBase: String): String {
        val clean = rawBase.trim().trimEnd('/')
        return when {
            clean.endsWith("/audio/transcriptions") -> clean
            clean.endsWith("/v1") -> "$clean/audio/transcriptions"
            else -> "$clean/v1/audio/transcriptions"
        }
    }

    private fun normalizeLanguage(raw: String): String? {
        val clean = raw.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty() || clean == "auto") return null
        return clean.substringBefore('-').substringBefore('_').takeIf(String::isNotBlank)
    }

    companion object {
        const val CHATGPT_TRANSCRIBE_URL = "https://chatgpt.com/backend-api/transcribe"
        const val ASR_API_KEY_ID = "voice:asr_api_key"
        const val DEFAULT_MODEL = "whisper-1"
        private const val TAG = "SpeechTranscriber"
        // Require at least ~0.12s of 16kHz 16-bit mono PCM beyond the 44-byte WAV header.
        private const val MIN_VALID_WAV_BYTES = 44 + 3840
        private val WAV_MEDIA_TYPE = "audio/wav".toMediaType()
    }
}
