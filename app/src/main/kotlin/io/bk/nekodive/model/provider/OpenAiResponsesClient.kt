// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.provider

import android.util.Log
import io.bk.nekodive.R
import io.bk.nekodive.data.provider.AccountProfile
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.AgentToolCatalog
import io.bk.nekodive.model.ModelTurnRequest
import io.bk.nekodive.model.ModelTurnResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest

internal class OpenAiResponsesClient(
    private val transport: ProviderTransport,
) : ProtocolClient {
    override suspend fun runTurn(
        request: ModelTurnRequest,
        systemPrompt: String,
        onTextDelta: (String) -> Unit,
    ): ModelTurnResult {
        val target = request.target
        val baseUrl = target.baseUrl
        val official = isOfficialOpenAi(request)
        val reasoningObj = reasoning(request, official)
        val tierWire = if (target.isOpenAiModel) request.speedTier.wireValue else null
        val sentCacheKey = if (official) promptCacheKey(systemPrompt) else null
        val body = CustomBody.merge(
            buildBody(request, systemPrompt, reasoningObj, tierWire, official, sentCacheKey),
            request.mergedCustomBody,
        )
        val bodyBytes = ProviderJson.encodeToString(JsonObject.serializer(), body).encodeToByteArray()
        val httpRequest = Request.Builder()
            .url(ProviderUrls.openAiResponsesUrl(baseUrl))
            .header("Accept", "text/event-stream")
            .post(bodyBytes.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val acc = TurnAccumulator(request)
        val seenCalls = HashSet<String>()
        val startNanos = System.nanoTime()
        var firstEventMs = -1L
        var firstDeltaMs = -1L
        var firstCallMs = -1L
        var eventCount = 0
        var skippedCount = 0
        var status = "err"
        try {
            transport.execute(
                provider = target.provider,
                protocol = target.protocol,
                baseUrl = baseUrl,
                modelId = request.targetModelId,
                modelHeaders = target.model.customHeaders,
                request = httpRequest,
            ) { response ->
                response.readServerSentEvents { eventType, payload ->
                    eventCount++
                    if (firstEventMs < 0L) firstEventMs = elapsedMs(startNanos)
                    // Skip events not consumed by this client (reasoning summaries, argument deltas, lifecycle) to reduce JSON parsing overhead.
                    if (eventType != null && eventType !in HANDLED_EVENTS) {
                        skippedCount++
                        return@readServerSentEvents
                    }
                    val root = runCatching { ProviderJson.parseToJsonElement(payload).jsonObject }.getOrNull()
                        ?: return@readServerSentEvents
                    when (root.str("type") ?: eventType) {
                        "response.output_text.delta" -> {
                            val delta = root.str("delta").orEmpty()
                            if (delta.isNotEmpty() && firstDeltaMs < 0L) firstDeltaMs = elapsedMs(startNanos)
                            acc.appendText(delta, onTextDelta)
                        }
                        "response.output_item.done" -> {
                            val item = root["item"].asObject() ?: return@readServerSentEvents
                            if (item.str("type") != "function_call") return@readServerSentEvents
                            val name = item.str("name") ?: return@readServerSentEvents
                            val callId = item.str("call_id") ?: item.str("id") ?: "$name-${seenCalls.size}"
                            if (seenCalls.add(callId)) {
                                if (firstCallMs < 0L) firstCallMs = elapsedMs(startNanos)
                                acc.addToolCall(name, item.str("arguments").orEmpty())
                            }
                        }
                        "response.completed", "response.incomplete" -> {
                            val responseObj = root["response"].asObject()
                            val usage = responseObj?.get("usage").asObject()
                            usage?.int("input_tokens")?.let { acc.inputTokens = it }
                            usage?.get("input_tokens_details").asObject()?.int("cached_tokens")?.let { acc.cachedTokens = it }
                            usage?.int("output_tokens")?.let { acc.outputTokens = it }
                            if ((root.str("type") ?: eventType) == "response.incomplete") {
                                val reason = responseObj?.get("incomplete_details").asObject()?.str("reason")
                                if (reason == null || reason == "max_output_tokens") {
                                    acc.truncated = true
                                }
                            }
                        }
                        "response.failed", "error" -> {
                            val error = root["response"].asObject()?.get("error").asObject() ?: root["error"].asObject() ?: root
                            val detail = error.str("message") ?: AppLocaleManager.stringOrFallback(
                                R.string.rt_model_err_unknown,
                                "Unknown error",
                            )
                            throw ProviderRequestException(
                                AppLocaleManager.stringOrFallback(
                                    R.string.rt_model_err_stream,
                                    "Model returned an error: %1\$s",
                                    detail,
                                ),
                            )
                        }
                    }
                }
            }
            status = "ok"
            return acc.result()
        } finally {
            val totalMs = elapsedMs(startNanos)
            val sentEffort = reasoningObj?.str("effort") ?: if (!target.model.supportsReasoning) "unsupported" else "default"
            val sentTier = tierWire ?: if (target.isOpenAiModel) "standard" else "n/a"
            Log.i(
                TIMING_TAG,
                "model=${request.targetModelId} effort=$sentEffort tier=$sentTier reqBytes=${bodyBytes.size} " +
                    "firstEventMs=$firstEventMs firstDeltaMs=$firstDeltaMs firstCallMs=$firstCallMs totalMs=$totalMs " +
                    "in=${acc.inputTokens} cached=${acc.cachedTokens} out=${acc.outputTokens} " +
                    "events=$eventCount skipped=$skippedCount detail=$SCREENSHOT_DETAIL cacheKey=${sentCacheKey ?: "-"} status=$status",
            )
        }
    }

    private fun buildBody(
        request: ModelTurnRequest,
        systemPrompt: String,
        reasoningObj: JsonObject?,
        tierWire: String?,
        official: Boolean,
        promptCacheKey: String?,
    ): JsonObject = buildJsonObject {
        val target = request.target
        val profile = target.provider.accountProfile
        put("model", request.targetModelId)
        put("stream", true)
        if (systemPrompt.isNotBlank()) put("instructions", systemPrompt)
        if (profile == null) {
            put("max_output_tokens", request.effectiveMaxOutputTokens)
        } else {
            // Subscription endpoints do not persist sessions or accept max_output_tokens; omit encrypted_content since reasoning items are not replayed.
            put("store", false)
        }
        if (request.includeTools && (profile != null || official)) {
            put("parallel_tool_calls", true)
        }
        if (official) {
            promptCacheKey?.let { put("prompt_cache_key", it) }
        }
        reasoningObj?.let { put("reasoning", it) }
        tierWire?.let { put("service_tier", it) }
        val normalized = request.normalizedMessages(strictAlternation = false)
        put(
            "input",
            buildJsonArray {
                normalized.history.forEach { message ->
                    add(
                        buildJsonObject {
                            put("role", if (message.role == "assistant") "assistant" else "user")
                            put("content", message.text)
                        },
                    )
                }
                add(
                    buildJsonObject {
                        put("role", "user")
                        put(
                            "content",
                            buildJsonArray {
                                val text = normalized.currentUserText
                                if (text.isNotEmpty()) {
                                    add(
                                        buildJsonObject {
                                            put("type", "input_text")
                                            put("text", text)
                                        },
                                    )
                                }
                                request.screenshotBase64()?.let { image ->
                                    add(
                                        buildJsonObject {
                                            put("type", "input_image")
                                            put("image_url", "data:image/jpeg;base64,$image")
                                            put("detail", SCREENSHOT_DETAIL)
                                        },
                                    )
                                }
                                request.encodedAttachedImages().forEach { (mime, data) ->
                                    add(
                                        buildJsonObject {
                                            put("type", "input_image")
                                            put("image_url", "data:$mime;base64,$data")
                                            put("detail", "auto")
                                        },
                                    )
                                }
                            },
                        )
                    },
                )
            },
        )
        if (request.includeTools) {
            put("tools", toolSpecsJson)
            put("tool_choice", "auto")
        }
    }

    private fun isOfficialOpenAi(request: ModelTurnRequest): Boolean {
        val target = request.target
        return target.provider.accountProfile == AccountProfile.OPENAI_CODEX ||
            ProviderUrls.hostOf(target.baseUrl) == "api.openai.com"
    }

    private fun reasoning(request: ModelTurnRequest, official: Boolean): JsonObject? {
        val model = request.target.model
        if (!model.supportsReasoning) return null
        val effort = model.normalizeEffort(request.reasoningEffort)
        // Only official OpenAI and subscription connections support the none tier; omit summary to save output tokens.
        return when (effort) {
            ReasoningEffort.OFF -> if (official) buildJsonObject { put("effort", "none") } else null
            ReasoningEffort.DEFAULT -> null
            else -> buildJsonObject { put("effort", effort.wireValue) }
        }
    }

    @Volatile
    private var cachedPromptKeySource: String? = null

    @Volatile
    private var cachedPromptKeyValue: String = DEFAULT_PROMPT_CACHE_KEY

    private fun promptCacheKey(systemPrompt: String): String {
        if (systemPrompt.isBlank()) return DEFAULT_PROMPT_CACHE_KEY
        if (systemPrompt == cachedPromptKeySource) return cachedPromptKeyValue
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(systemPrompt.toByteArray(Charsets.UTF_8))
        val hex = buildString(16) {
            for (i in 0 until 8) {
                val value = digest[i].toInt() and 0xFF
                append(HEX_CHARS[value ushr 4])
                append(HEX_CHARS[value and 0x0F])
            }
        }
        val key = "nekodive-$hex"
        cachedPromptKeySource = systemPrompt
        cachedPromptKeyValue = key
        return key
    }

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000L

    private companion object {
        const val TIMING_TAG = "ResponsesTiming"
        const val DEFAULT_PROMPT_CACHE_KEY = "nekodive-default"
        const val HEX_CHARS = "0123456789abcdef"

        // Use "auto" on 960px screenshots to balance latency and small-target tap precision ("low" often misses small browser buttons).
        const val SCREENSHOT_DETAIL = "auto"

        val HANDLED_EVENTS = setOf(
            "response.output_text.delta",
            "response.output_item.done",
            "response.completed",
            "response.incomplete",
            "response.failed",
            "error",
        )

        val toolSpecsJson: JsonArray = buildJsonArray {
            AgentToolCatalog.specs.forEach { spec ->
                add(
                    buildJsonObject {
                        put("type", "function")
                        put("name", spec.name)
                        put("description", spec.description)
                        put("parameters", spec.parameters)
                    },
                )
            }
        }
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
