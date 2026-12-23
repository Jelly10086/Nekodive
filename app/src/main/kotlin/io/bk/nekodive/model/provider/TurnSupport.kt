// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.model.provider

import android.util.Base64
import io.bk.nekodive.data.provider.ProviderModelTarget
import io.bk.nekodive.model.AgentAction
import io.bk.nekodive.model.AgentActionParser
import io.bk.nekodive.model.ModelTurnRequest
import io.bk.nekodive.model.ModelTurnResult
import io.bk.nekodive.model.TokenUsage
import io.bk.nekodive.model.buildObservationContextText
import kotlinx.serialization.json.JsonObject

/** 单一线协议的模型客户端。 */
internal interface ProtocolClient {
    suspend fun runTurn(
        request: ModelTurnRequest,
        systemPrompt: String,
        onTextDelta: (String) -> Unit,
    ): ModelTurnResult
}

/** 汇总流式输出的文本、工具调用与用量。 */
internal class TurnAccumulator(private val request: ModelTurnRequest) {
    private val reply = StringBuilder()
    private val actions = mutableListOf<AgentAction>()
    var inputTokens = 0
    var cachedTokens = 0
    var outputTokens = 0

    val screenshotId: String? get() = request.observation?.screenshotId

    fun appendText(delta: String, onTextDelta: (String) -> Unit) {
        if (delta.isEmpty()) return
        reply.append(delta)
        onTextDelta(delta)
    }

    fun addToolCall(name: String, rawArguments: String) {
        addToolCall(name, AgentActionParser.parseToolArgumentsJson(rawArguments))
    }

    fun addToolCall(name: String, arguments: JsonObject) {
        AgentActionParser.parseToolCall(name, arguments, screenshotId)?.let(actions::add)
    }

    fun result(): ModelTurnResult {
        val text = reply.toString().trim()
        val finalActions = if (actions.isEmpty() && text.isNotEmpty()) {
            AgentActionParser.parseActionsFromTextFallback(text, screenshotId)
        } else {
            actions.toList()
        }
        return ModelTurnResult(
            replyText = text,
            actions = finalActions,
            usage = TokenUsage(
                inputTokens = inputTokens,
                cachedTokens = cachedTokens,
                outputTokens = outputTokens,
                contextLimit = request.contextLimit,
            ),
        )
    }
}

internal val ModelTurnRequest.targetModelId: String get() = target.model.modelId

internal val ModelTurnRequest.mergedCustomBody: JsonObject
    get() = CustomBody.merge(target.provider.customBody, target.model.customBody)

/** 用户指令与屏幕观测文本合并后的用户消息正文。 */
internal fun ModelTurnRequest.userText(): String = buildString {
    if (userPrompt.isNotBlank()) appendLine(userPrompt)
    observation?.let { append(buildObservationContextText(it)) }
}.trim()

internal fun ModelTurnRequest.screenshotBase64(): String? =
    observation?.jpegBytes
        ?.takeIf { includeScreenshot }
        ?.let { Base64.encodeToString(it, Base64.NO_WRAP) }

internal fun ModelTurnRequest.encodedAttachedImages(): List<Pair<String, String>> =
    if (!includeScreenshot) emptyList()
    else attachedImages.map { it.mimeType to Base64.encodeToString(it.bytes, Base64.NO_WRAP) }
