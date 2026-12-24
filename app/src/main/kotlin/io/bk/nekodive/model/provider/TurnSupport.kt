// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.provider

import android.util.Base64
import io.bk.nekodive.data.provider.ProviderModelTarget
import io.bk.nekodive.model.AgentAction
import io.bk.nekodive.model.AgentActionParser
import io.bk.nekodive.model.ConversationMessage
import io.bk.nekodive.model.ModelTurnRequest
import io.bk.nekodive.model.ModelTurnResult
import io.bk.nekodive.model.TokenUsage
import io.bk.nekodive.model.buildObservationContextText
import kotlinx.serialization.json.JsonObject

/** Model client for a single wire protocol. */
internal interface ProtocolClient {
    suspend fun runTurn(
        request: ModelTurnRequest,
        systemPrompt: String,
        onTextDelta: (String) -> Unit,
    ): ModelTurnResult
}

/** Accumulates streamed text, tool calls, and token usage for a turn. */
internal class TurnAccumulator(private val request: ModelTurnRequest) {
    private val reply = StringBuilder()
    private val actions = mutableListOf<AgentAction>()
    var inputTokens = 0
    var cachedTokens = 0
    var outputTokens = 0
    var truncated = false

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
        val finalActions = when {
            !request.includeTools -> emptyList()
            actions.isEmpty() && text.isNotEmpty() -> AgentActionParser.parseActionsFromTextFallback(text, screenshotId)
            else -> actions.toList()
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
            truncated = truncated,
        )
    }
}

internal val ModelTurnRequest.targetModelId: String get() = target.model.modelId

internal val ModelTurnRequest.mergedCustomBody: JsonObject
    get() = CustomBody.merge(target.provider.customBody, target.model.customBody)

internal data class NormalizedTurnMessages(
    val history: List<ConversationMessage>,
    val currentUserText: String,
)

/**
 * Normalizes multi-turn conversation history sent to the model:
 * - skips blank messages;
 * - merges consecutive messages with the same role;
 * - drops orphan leading assistant messages for strict-alternation protocols;
 * - folds a trailing user message ahead of the current user turn to avoid back-to-back user messages.
 */
internal fun ModelTurnRequest.normalizedMessages(strictAlternation: Boolean): NormalizedTurnMessages {
    val merged = mutableListOf<ConversationMessage>()
    for (raw in history) {
        val text = raw.text.trim()
        if (text.isEmpty()) continue
        val role = if (raw.role.equals("assistant", ignoreCase = true) ||
            raw.role.equals("model", ignoreCase = true)
        ) {
            "assistant"
        } else {
            "user"
        }
        val last = merged.lastOrNull()
        if (last != null && last.role == role) {
            merged[merged.lastIndex] = last.copy(text = "${last.text}\n\n$text")
        } else {
            merged += ConversationMessage(role = role, text = text)
        }
    }

    if (strictAlternation) {
        while (merged.isNotEmpty() && merged.first().role != "user") {
            merged.removeAt(0)
        }
    }

    val baseUserText = userText()
    val foldedUserText = if (merged.lastOrNull()?.role == "user") {
        val trailingUser = merged.removeAt(merged.lastIndex).text
        if (baseUserText.isNotEmpty()) "$trailingUser\n\n$baseUserText" else trailingUser
    } else {
        baseUserText
    }

    return NormalizedTurnMessages(
        history = merged,
        currentUserText = foldedUserText,
    )
}

/** Combined user message body containing the user prompt and screen observation text. */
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
