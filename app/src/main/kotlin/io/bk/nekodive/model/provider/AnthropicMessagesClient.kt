// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.provider

import io.bk.nekodive.R
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.AgentToolCatalog
import io.bk.nekodive.model.ModelTurnRequest
import io.bk.nekodive.model.ModelTurnResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request

internal class AnthropicMessagesClient(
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
            .url(ProviderUrls.anthropicMessagesUrl(baseUrl))
            .header("Accept", "text/event-stream")
            .header("anthropic-version", target.provider.anthropicVersion)
            .post(body.toRequestBody())
            .build()
        val acc = TurnAccumulator(request)
        var toolName: String? = null
        val toolInput = StringBuilder()
        transport.execute(
            provider = target.provider,
            protocol = target.protocol,
            baseUrl = baseUrl,
            modelId = request.targetModelId,
            modelHeaders = target.model.customHeaders,
            request = httpRequest,
        ) { response ->
            response.readServerSentEvents { eventType, payload ->
                val root = runCatching { ProviderJson.parseToJsonElement(payload).jsonObject }.getOrNull()
                    ?: return@readServerSentEvents
                when (root.str("type") ?: eventType) {
                    "message_start" -> {
                        val usage = root["message"].asObject()?.get("usage").asObject()
                        usage?.int("input_tokens")?.let { acc.inputTokens = it }
                        usage?.int("cache_read_input_tokens")?.let { acc.cachedTokens = it }
                    }
                    "content_block_start" -> {
                        val block = root["content_block"].asObject()
                        if (block?.str("type") == "tool_use") {
                            toolName = block.str("name")
                            toolInput.clear()
                        }
                    }
                    "content_block_delta" -> {
                        val delta = root["delta"].asObject() ?: return@readServerSentEvents
                        when (delta.str("type")) {
                            "text_delta" -> acc.appendText(delta.str("text").orEmpty(), onTextDelta)
                            "input_json_delta" -> toolInput.append(delta.str("partial_json").orEmpty())
                        }
                    }
                    "content_block_stop" -> {
                        toolName?.let { acc.addToolCall(it, toolInput.toString()) }
                        toolName = null
                        toolInput.clear()
                    }
                    "message_delta" -> {
                        root["usage"].asObject()?.int("output_tokens")?.let { acc.outputTokens = it }
                        if (root["delta"].asObject()?.str("stop_reason") == "max_tokens") {
                            acc.truncated = true
                        }
                    }
                    "error" -> {
                        val error = root["error"].asObject() ?: root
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
        return acc.result()
    }

    private fun buildBody(request: ModelTurnRequest, systemPrompt: String, baseUrl: String): JsonObject = buildJsonObject {
        put("model", request.targetModelId)
        put("stream", true)
        put("max_tokens", request.effectiveMaxOutputTokens)
        if (systemPrompt.isNotBlank()) put("system", systemPrompt)
        applyThinking(request, baseUrl)
        val normalized = request.normalizedMessages(strictAlternation = true)
        put(
            "messages",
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
                                request.screenshotBase64()?.let { image ->
                                    add(
                                        buildJsonObject {
                                            put("type", "image")
                                            put(
                                                "source",
                                                buildJsonObject {
                                                    put("type", "base64")
                                                    put("media_type", "image/jpeg")
                                                    put("data", image)
                                                },
                                            )
                                        },
                                    )
                                }
                                request.encodedAttachedImages().forEach { (mime, data) ->
                                    add(
                                        buildJsonObject {
                                            put("type", "image")
                                            put(
                                                "source",
                                                buildJsonObject {
                                                    put("type", "base64")
                                                    put("media_type", mime)
                                                    put("data", data)
                                                },
                                            )
                                        },
                                    )
                                }
                                val text = normalized.currentUserText
                                if (text.isNotEmpty()) {
                                    add(
                                        buildJsonObject {
                                            put("type", "text")
                                            put("text", text)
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
                                put("name", spec.name)
                                put("description", spec.description)
                                put("input_schema", spec.parameters)
                            },
                        )
                    }
                },
            )
        }
    }

    /**
     * Leaves the default tier to the server; explicitly disables thinking when off; passes explicit tiers via
     * `output_config.effort`, using adaptive thinking on the official endpoint or enabled thinking with a raised
     * output ceiling on compatible gateways.
     */
    private fun JsonObjectBuilder.applyThinking(request: ModelTurnRequest, baseUrl: String) {
        val model = request.target.model
        if (!model.supportsReasoning) return
        when (val effort = model.normalizeEffort(request.reasoningEffort)) {
            ReasoningEffort.DEFAULT -> Unit
            ReasoningEffort.OFF -> put("thinking", buildJsonObject { put("type", "disabled") })
            else -> {
                val wire = if (effort == ReasoningEffort.MINIMAL) ReasoningEffort.LOW else effort
                val adaptive = ProviderUrls.isOfficialAnthropic(baseUrl)
                put("thinking", buildJsonObject { put("type", if (adaptive) "adaptive" else "enabled") })
                put("output_config", buildJsonObject { put("effort", wire.wireValue) })
                val floor = if (wire == ReasoningEffort.XHIGH || wire == ReasoningEffort.MAX) 32_000 else 16_000
                val ceiling = model.effectiveMaxOutputTokens ?: Int.MAX_VALUE
                put("max_tokens", maxOf(request.effectiveMaxOutputTokens, floor.coerceAtMost(ceiling)))
            }
        }
    }
}
