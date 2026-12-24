// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.provider

import android.util.Base64
import io.bk.nekodive.R
import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.AgentToolCatalog
import io.bk.nekodive.model.ModelTurnRequest
import io.bk.nekodive.model.ModelTurnResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request

/** Streaming Gemini GenerateContent client supporting both Google AI Studio and Vertex AI. */
internal class GeminiGenerateContentClient(
    private val transport: ProviderTransport,
) : ProtocolClient {
    override suspend fun runTurn(
        request: ModelTurnRequest,
        systemPrompt: String,
        onTextDelta: (String) -> Unit,
    ): ModelTurnResult {
        val target = request.target
        val baseUrl = target.baseUrl
        val provider = target.provider
        val url = if (target.protocol == ApiProtocol.GEMINI_VERTEX_AI) {
            ProviderUrls.validateVertex(baseUrl, provider.vertexProject, provider.vertexLocation)
                ?.let { throw ProviderRequestException(it) }
            ProviderUrls.vertexStreamUrl(baseUrl, provider.vertexProject, provider.vertexLocation, request.targetModelId)
        } else {
            ProviderUrls.geminiStreamUrl(baseUrl, request.targetModelId)
        }
        val body = CustomBody.merge(buildBody(request, systemPrompt), request.mergedCustomBody)
        val httpRequest = Request.Builder()
            .url(url)
            .header("Accept", "text/event-stream")
            .post(body.toRequestBody())
            .build()
        val acc = TurnAccumulator(request)
        transport.execute(
            provider = provider,
            protocol = target.protocol,
            baseUrl = baseUrl,
            modelId = request.targetModelId,
            modelHeaders = target.model.customHeaders,
            request = httpRequest,
        ) { response ->
            response.readServerSentEvents { _, payload ->
                val root = runCatching { ProviderJson.parseToJsonElement(payload).jsonObject }.getOrNull()
                    ?: return@readServerSentEvents
                root["error"].asObject()?.let { error ->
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
                root["usageMetadata"].asObject()?.let { usage ->
                    usage.int("promptTokenCount")?.let { acc.inputTokens = it }
                    usage.int("cachedContentTokenCount")?.let { acc.cachedTokens = it }
                    val candidates = usage.int("candidatesTokenCount") ?: 0
                    val thoughts = usage.int("thoughtsTokenCount") ?: 0
                    if (candidates + thoughts > 0) acc.outputTokens = candidates + thoughts
                }
                val candidate = (root["candidates"] as? JsonArray)?.firstOrNull().asObject() ?: return@readServerSentEvents
                if (candidate.str("finishReason") == "MAX_TOKENS") {
                    acc.truncated = true
                }
                val parts = candidate["content"].asObject()?.get("parts") as? JsonArray ?: return@readServerSentEvents
                parts.forEach { element ->
                    val part = element.asObject() ?: return@forEach
                    val isThought = (part["thought"] as? JsonPrimitive)?.booleanOrNull == true
                    if (!isThought) acc.appendText(part.str("text").orEmpty(), onTextDelta)
                    part["functionCall"].asObject()?.let { call ->
                        val name = call.str("name") ?: return@let
                        acc.addToolCall(name, call["args"].asObject() ?: JsonObject(emptyMap()))
                    }
                }
            }
        }
        return acc.result()
    }

    private fun buildBody(request: ModelTurnRequest, systemPrompt: String): JsonObject = buildJsonObject {
        if (systemPrompt.isNotBlank()) {
            put(
                "systemInstruction",
                buildJsonObject {
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", systemPrompt) }) })
                },
            )
        }
        val normalized = request.normalizedMessages(strictAlternation = true)
        put(
            "contents",
            buildJsonArray {
                normalized.history.forEach { message ->
                    add(
                        buildJsonObject {
                            put("role", if (message.role == "assistant" || message.role == "model") "model" else "user")
                            put("parts", buildJsonArray { add(buildJsonObject { put("text", message.text) }) })
                        },
                    )
                }
                add(
                    buildJsonObject {
                        put("role", "user")
                        put(
                            "parts",
                            buildJsonArray {
                                val text = normalized.currentUserText
                                if (text.isNotEmpty()) add(buildJsonObject { put("text", text) })
                                request.screenshotBase64()?.let { image ->
                                    add(inlineData("image/jpeg", image))
                                }
                                request.encodedAttachedImages().forEach { (mime, data) ->
                                    add(inlineData(mime, data))
                                }
                                request.audioWavBytes?.let { wav ->
                                    add(inlineData("audio/wav", Base64.encodeToString(wav, Base64.NO_WRAP)))
                                }
                            },
                        )
                    },
                )
            },
        )
        if (request.includeTools) {
            put(
                "tools",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put(
                                "functionDeclarations",
                                buildJsonArray {
                                    AgentToolCatalog.specs.forEach { spec ->
                                        add(
                                            buildJsonObject {
                                                put("name", spec.name)
                                                put("description", spec.description)
                                                put("parameters", spec.parameters)
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    )
                },
            )
        }
        put(
            "generationConfig",
            buildJsonObject {
                put("maxOutputTokens", request.effectiveMaxOutputTokens)
                thinkingConfig(request)?.let { put("thinkingConfig", it) }
            },
        )
    }

    private fun thinkingConfig(request: ModelTurnRequest): JsonObject? {
        val model = request.target.model
        if (!model.supportsReasoning) return null
        return when (val effort = model.normalizeEffort(request.reasoningEffort)) {
            ReasoningEffort.DEFAULT -> null
            ReasoningEffort.OFF -> buildJsonObject { put("thinkingBudget", 0) }
            ReasoningEffort.XHIGH, ReasoningEffort.MAX -> buildJsonObject { put("thinkingLevel", "high") }
            else -> buildJsonObject { put("thinkingLevel", effort.wireValue) }
        }
    }

    private fun inlineData(mimeType: String, data: String) = buildJsonObject {
        put(
            "inlineData",
            buildJsonObject {
                put("mimeType", mimeType)
                put("data", data)
            },
        )
    }
}
