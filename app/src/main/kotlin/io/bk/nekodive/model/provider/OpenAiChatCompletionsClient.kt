// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.provider

import io.bk.nekodive.R
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.AgentToolCatalog
import io.bk.nekodive.model.ModelTurnRequest
import io.bk.nekodive.model.ModelTurnResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request

internal class OpenAiChatCompletionsClient(
    private val transport: ProviderTransport,
) : ProtocolClient {
    override suspend fun runTurn(
        request: ModelTurnRequest,
        systemPrompt: String,
        onTextDelta: (String) -> Unit,
    ): ModelTurnResult {
        val target = request.target
        val baseUrl = target.baseUrl
        val body = CustomBody.merge(buildBody(request, systemPrompt, baseUrl), request.mergedCustomBody)
        val httpRequest = Request.Builder()
            .url(ProviderUrls.openAiChatCompletionsUrl(baseUrl))
            .header("Accept", "text/event-stream")
            .post(body.toRequestBody())
            .build()
        val acc = TurnAccumulator(request)
        val toolCalls = linkedMapOf<Int, Pair<StringBuilder, StringBuilder>>()
        transport.execute(
            provider = target.provider,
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
                root["usage"].asObject()?.let { usage ->
                    usage.int("prompt_tokens")?.let { acc.inputTokens = it }
                    usage["prompt_tokens_details"].asObject()?.int("cached_tokens")?.let { acc.cachedTokens = it }
                    usage.int("completion_tokens")?.let { acc.outputTokens = it }
                }
                val choice = (root["choices"] as? JsonArray)?.firstOrNull().asObject()
                    ?: return@readServerSentEvents
                if (choice.str("finish_reason") == "length") {
                    acc.truncated = true
                }
                val delta = choice["delta"].asObject()
                    ?: return@readServerSentEvents
                acc.appendText(delta.str("content").orEmpty(), onTextDelta)
                (delta["tool_calls"] as? JsonArray)?.forEach { element ->
                    val call = element.asObject() ?: return@forEach
                    val index = call.int("index") ?: 0
                    val buffers = toolCalls.getOrPut(index) { StringBuilder() to StringBuilder() }
                    val function = call["function"].asObject() ?: return@forEach
                    function.str("name")?.let(buffers.first::append)
                    function.str("arguments")?.let(buffers.second::append)
                }
            }
        }
        toolCalls.values.forEach { (name, arguments) ->
            val toolName = name.toString().trim()
            if (toolName.isNotEmpty()) acc.addToolCall(toolName, arguments.toString())
        }
        return acc.result()
    }

    private fun buildBody(request: ModelTurnRequest, systemPrompt: String, baseUrl: String): JsonObject = buildJsonObject {
        put("model", request.targetModelId)
        put("stream", true)
        put("max_tokens", request.effectiveMaxOutputTokens)
        put("stream_options", buildJsonObject { put("include_usage", true) })
        applyReasoning(request, baseUrl)
        if (request.target.isOpenAiModel) {
            request.speedTier.wireValue?.let { put("service_tier", it) }
        }
        val normalized = request.normalizedMessages(strictAlternation = false)
        put(
            "messages",
            buildJsonArray {
                if (systemPrompt.isNotBlank()) {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", systemPrompt)
                        },
                    )
                }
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
                                            put("type", "text")
                                            put("text", text)
                                        },
                                    )
                                }
                                request.screenshotBase64()?.let { image ->
                                    add(
                                        buildJsonObject {
                                            put("type", "image_url")
                                            put("image_url", buildJsonObject { put("url", "data:image/jpeg;base64,$image") })
                                        },
                                    )
                                }
                                request.encodedAttachedImages().forEach { (mime, data) ->
                                    add(
                                        buildJsonObject {
                                            put("type", "image_url")
                                            put("image_url", buildJsonObject { put("url", "data:$mime;base64,$data") })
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
            put(
                "tools",
                buildJsonArray {
                    AgentToolCatalog.specs.forEach { spec ->
                        add(
                            buildJsonObject {
                                put("type", "function")
                                put(
                                    "function",
                                    buildJsonObject {
                                        put("name", spec.name)
                                        put("description", spec.description)
                                        put("parameters", spec.parameters)
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
    }

    /** Omits reasoning parameters on default tier; uses object syntax for OpenRouter and `reasoning_effort` elsewhere. */
    private fun kotlinx.serialization.json.JsonObjectBuilder.applyReasoning(request: ModelTurnRequest, baseUrl: String) {
        val model = request.target.model
        if (!model.supportsReasoning) return
        val effort = model.normalizeEffort(request.reasoningEffort)
        if (effort == ReasoningEffort.DEFAULT) return
        val wire = if (effort == ReasoningEffort.OFF) "none" else effort.wireValue
        if (ProviderUrls.hostOf(baseUrl) == "openrouter.ai") {
            put("reasoning", buildJsonObject { put("effort", wire) })
        } else {
            put("reasoning_effort", wire)
        }
    }
}
