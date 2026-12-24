// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model

import io.bk.nekodive.R
import io.bk.nekodive.data.provider.ProviderModelTarget
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.engine.ScreenObservation
import io.bk.nekodive.i18n.AppLocaleManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

sealed interface AgentAction {
    val reason: String

    data class Tap(
        val x: Float,
        val y: Float,
        val screenshotId: String? = null,
        override val reason: String = "",
    ) : AgentAction

    data class TapElement(
        val index: Int,
        override val reason: String = "",
    ) : AgentAction

    data class LongPress(
        val index: Int? = null,
        val x: Float? = null,
        val y: Float? = null,
        val durationMs: Long = 600L,
        val screenshotId: String? = null,
        override val reason: String = "",
    ) : AgentAction

    data class Scroll(
        val direction: String,
        val index: Int? = null,
        val amount: String = "page",
        override val reason: String = "",
    ) : AgentAction

    data class Swipe(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val durationMs: Long = 140L,
        override val reason: String = "",
    ) : AgentAction

    data class TypeText(
        val text: String,
        override val reason: String = "",
    ) : AgentAction

    data class PressKey(
        val key: String,
        override val reason: String = "",
    ) : AgentAction

    data class LaunchApp(
        val packageName: String,
        override val reason: String = "",
    ) : AgentAction

    data class Wait(
        val ms: Long,
        override val reason: String = "",
    ) : AgentAction

    data class RequestTakeover(
        override val reason: String,
    ) : AgentAction

    data class Finish(
        val reply: String,
    ) : AgentAction {
        override val reason: String get() = reply
    }
}

data class TokenUsage(
    val inputTokens: Int = 0,
    val cachedTokens: Int = 0,
    val outputTokens: Int = 0,
    val contextLimit: Int = 128_000,
) {
    val totalTokens: Int get() = inputTokens + outputTokens
    val usageFraction: Float
        get() = if (contextLimit <= 0) 0f else (totalTokens.toFloat() / contextLimit).coerceIn(0f, 1f)
}

@Serializable
data class ConversationMessage(
    val role: String,
    val text: String,
)

data class AttachedImage(
    val mimeType: String,
    val bytes: ByteArray,
)

data class ModelTurnRequest(
    val target: ProviderModelTarget,
    val reasoningEffort: ReasoningEffort,
    val systemPrompt: String,
    val userPrompt: String,
    val history: List<ConversationMessage> = emptyList(),
    val observation: ScreenObservation? = null,
    val attachedImages: List<AttachedImage> = emptyList(),
    val audioWavBytes: ByteArray? = null,
    val maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS,
    val speedTier: io.bk.nekodive.data.provider.SpeedTier = io.bk.nekodive.data.provider.SpeedTier.STANDARD,
    val includeTools: Boolean = true,
    val includeProviderSystemPrompt: Boolean = true,
) {
    /** Prefer the model's declared output limit; fall back to the default when unknown. */
    val effectiveMaxOutputTokens: Int
        get() = target.model.effectiveMaxOutputTokens?.coerceAtMost(maxOutputTokens) ?: maxOutputTokens

    val contextLimit: Int
        get() = target.model.effectiveContextWindow ?: estimateContextLimit(target.model.modelId)

    val includeScreenshot: Boolean get() = target.model.supportsVision

    companion object {
        const val DEFAULT_MAX_OUTPUT_TOKENS = 8192
    }
}

data class ModelTurnResult(
    val replyText: String,
    val actions: List<AgentAction>,
    val usage: TokenUsage = TokenUsage(),
    val truncated: Boolean = false,
)

internal data class ToolSchemaSpec(
    val name: String,
    val description: String,
    val parameters: JsonObject,
)

internal object AgentToolCatalog {
    val specs: List<ToolSchemaSpec> = listOf(
        ToolSchemaSpec(
            name = "tap",
            description = "Tap a coordinate in the current screenshot image space.",
            parameters = objSchema(
                required = listOf("x", "y", "reason"),
                "x" to numProp("Horizontal coordinate in screenshot pixels."),
                "y" to numProp("Vertical coordinate in screenshot pixels."),
                "screenshot_id" to strProp("Screenshot ID that the coordinates belong to."),
                "reason" to strProp("Brief explanation of the target."),
            ),
        ),
        ToolSchemaSpec(
            name = "tap_element",
            description = "Tap an interactive UI element by its numeric index from the UI tree.",
            parameters = objSchema(
                required = listOf("index", "reason"),
                "index" to intProp("Element index from the UI tree."),
                "reason" to strProp("Brief explanation of the target."),
            ),
        ),
        ToolSchemaSpec(
            name = "long_press",
            description = "Long-press a UI element by index or a coordinate in screenshot pixels.",
            parameters = objSchema(
                required = listOf("reason"),
                "index" to intProp("Optional element index from the UI tree."),
                "x" to numProp("Optional horizontal coordinate in screenshot pixels."),
                "y" to numProp("Optional vertical coordinate in screenshot pixels."),
                "screenshot_id" to strProp("Optional screenshot ID matching x/y."),
                "duration_ms" to intProp("Hold duration in milliseconds (300 to 3000)."),
                "reason" to strProp("Brief explanation of the target."),
            ),
        ),
        ToolSchemaSpec(
            name = "scroll",
            description = "Scroll a container or the screen using accessibility scroll actions with swipe fallback. direction indicates where newly revealed content lies (up/down/left/right).",
            parameters = objSchema(
                required = listOf("direction", "reason"),
                "direction" to strProp("Direction to reveal content: up, down, left, or right."),
                "index" to intProp("Optional scrollable element index from the UI tree."),
                "amount" to strProp("Optional amount: page (default) or small."),
                "reason" to strProp("Brief explanation of why scrolling."),
            ),
        ),
        ToolSchemaSpec(
            name = "swipe",
            description = "Swipe from (x1, y1) to (x2, y2) in screenshot pixels.",
            parameters = objSchema(
                required = listOf("x1", "y1", "x2", "y2", "reason"),
                "x1" to numProp("Start X coordinate."),
                "y1" to numProp("Start Y coordinate."),
                "x2" to numProp("End X coordinate."),
                "y2" to numProp("End Y coordinate."),
                "duration_ms" to intProp("Swipe duration in milliseconds."),
                "reason" to strProp("Brief explanation of the swipe."),
            ),
        ),
        ToolSchemaSpec(
            name = "type_text",
            description = "Type text into the currently focused input field.",
            parameters = objSchema(
                required = listOf("text", "reason"),
                "text" to strProp("Text to input."),
                "reason" to strProp("Why this text is being typed."),
            ),
        ),
        ToolSchemaSpec(
            name = "press_key",
            description = "Press a system key such as BACK, HOME, ENTER, RECENTS, or DELETE.",
            parameters = objSchema(
                required = listOf("key", "reason"),
                "key" to strProp("Key name or Android keycode."),
                "reason" to strProp("Why this key is pressed."),
            ),
        ),
        ToolSchemaSpec(
            name = "launch_app",
            description = "Launch an Android application by package name.",
            parameters = objSchema(
                required = listOf("package_name", "reason"),
                "package_name" to strProp("Android package name, e.g. com.android.settings."),
                "reason" to strProp("Why this app is being launched."),
            ),
        ),
        ToolSchemaSpec(
            name = "wait",
            description = "Wait for UI loading or animation to settle.",
            parameters = objSchema(
                required = listOf("ms", "reason"),
                "ms" to intProp("Duration in milliseconds (200 to 5000)."),
                "reason" to strProp("Why waiting is needed."),
            ),
        ),
        ToolSchemaSpec(
            name = "request_takeover",
            description = "Ask the user to take over manually for login, payment, CAPTCHA, or sensitive actions.",
            parameters = objSchema(
                required = listOf("reason"),
                "reason" to strProp("Clear instruction for what the user needs to complete."),
            ),
        ),
        ToolSchemaSpec(
            name = "finish",
            description = "Complete the task and deliver the final answer to the user.",
            parameters = objSchema(
                required = listOf("reply"),
                "reply" to strProp("Final concise summary for the user."),
            ),
        ),
    )

    private fun objSchema(
        required: List<String>,
        vararg props: Pair<String, JsonObject>,
    ): JsonObject = buildJsonObject {
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                for ((key, value) in props) {
                    put(key, value)
                }
            },
        )
        put(
            "required",
            buildJsonArray {
                required.forEach { add(JsonPrimitive(it)) }
            },
        )
    }

    private fun strProp(desc: String): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", desc)
    }

    private fun numProp(desc: String): JsonObject = buildJsonObject {
        put("type", "number")
        put("description", desc)
    }

    private fun intProp(desc: String): JsonObject = buildJsonObject {
        put("type", "integer")
        put("description", desc)
    }
}

internal object AgentActionParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val fencedJsonRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

    fun parseToolCall(
        name: String,
        args: JsonObject,
        defaultScreenshotId: String? = null,
    ): AgentAction? {
        return when (name.trim().lowercase()) {
            "tap" -> {
                val x = args["x"]?.jsonPrimitive?.floatOrNull ?: return null
                val y = args["y"]?.jsonPrimitive?.floatOrNull ?: return null
                val sid = args["screenshot_id"]?.jsonPrimitive?.contentOrNull ?: defaultScreenshotId
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.Tap(x = x, y = y, screenshotId = sid, reason = reason)
            }
            "tap_element" -> {
                val index = args["index"]?.jsonPrimitive?.intOrNull ?: return null
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.TapElement(index = index, reason = reason)
            }
            "long_press" -> {
                val index = args["index"]?.jsonPrimitive?.intOrNull
                val x = args["x"]?.jsonPrimitive?.floatOrNull
                val y = args["y"]?.jsonPrimitive?.floatOrNull
                if (index == null && (x == null || y == null)) return null
                val duration = (args["duration_ms"]?.jsonPrimitive?.longOrNull ?: 600L).coerceIn(300L, 3_000L)
                val sid = args["screenshot_id"]?.jsonPrimitive?.contentOrNull ?: defaultScreenshotId
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.LongPress(index = index, x = x, y = y, durationMs = duration, screenshotId = sid, reason = reason)
            }
            "scroll" -> {
                val direction = args["direction"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
                    ?.takeIf { it in setOf("up", "down", "left", "right") } ?: return null
                val index = args["index"]?.jsonPrimitive?.intOrNull
                val amount = args["amount"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
                    ?.takeIf { it == "small" || it == "page" } ?: "page"
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.Scroll(direction = direction, index = index, amount = amount, reason = reason)
            }
            "swipe" -> {
                val x1 = args["x1"]?.jsonPrimitive?.floatOrNull ?: return null
                val y1 = args["y1"]?.jsonPrimitive?.floatOrNull ?: return null
                val x2 = args["x2"]?.jsonPrimitive?.floatOrNull ?: return null
                val y2 = args["y2"]?.jsonPrimitive?.floatOrNull ?: return null
                val duration = (args["duration_ms"]?.jsonPrimitive?.longOrNull ?: 140L).coerceIn(60L, 3000L)
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.Swipe(x1, y1, x2, y2, duration, reason)
            }
            "type_text" -> {
                val text = args["text"]?.jsonPrimitive?.contentOrNull ?: return null
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.TypeText(text = text, reason = reason)
            }
            "press_key" -> {
                val key = args["key"]?.jsonPrimitive?.contentOrNull ?: return null
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.PressKey(key = key, reason = reason)
            }
            "launch_app" -> {
                val pkg = args["package_name"]?.jsonPrimitive?.contentOrNull
                    ?: args["packageName"]?.jsonPrimitive?.contentOrNull
                    ?: return null
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.LaunchApp(packageName = pkg, reason = reason)
            }
            "wait" -> {
                val ms = (args["ms"]?.jsonPrimitive?.longOrNull ?: 1000L).coerceIn(100L, 10_000L)
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.Wait(ms = ms, reason = reason)
            }
            "request_takeover" -> {
                val reason = args["reason"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?: AppLocaleManager.stringOrFallback(
                        R.string.rt_safety_takeover_default,
                        "User takeover required",
                    )
                AgentAction.RequestTakeover(reason = reason)
            }
            "finish" -> {
                val reply = args["reply"]?.jsonPrimitive?.contentOrNull.orEmpty()
                AgentAction.Finish(reply = reply)
            }
            else -> null
        }
    }

    fun parseToolArgumentsJson(rawJson: String): JsonObject {
        if (rawJson.isBlank()) return JsonObject(emptyMap())
        return runCatching { json.parseToJsonElement(rawJson).jsonObject }
            .getOrElse { JsonObject(emptyMap()) }
    }

    // Fallback for custom OpenAI-compatible backends that ignore tool definitions and emit JSON in text.
    fun parseActionsFromTextFallback(
        text: String,
        defaultScreenshotId: String? = null,
    ): List<AgentAction> {
        val candidates = buildList {
            fencedJsonRegex.findAll(text).forEach { match ->
                add(match.groupValues[1].trim())
            }
            val trimmed = text.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                add(trimmed)
            }
        }
        for (candidate in candidates) {
            val root = runCatching { json.parseToJsonElement(candidate).jsonObject }.getOrNull() ?: continue
            val actionsArray = root["actions"] as? JsonArray
            if (actionsArray != null) {
                val parsed = actionsArray.mapNotNull { elem ->
                    val obj = elem as? JsonObject ?: return@mapNotNull null
                    val type = obj["action"]?.jsonPrimitive?.contentOrNull
                        ?: obj["type"]?.jsonPrimitive?.contentOrNull
                        ?: obj["name"]?.jsonPrimitive?.contentOrNull
                        ?: return@mapNotNull null
                    val args = (obj["args"] as? JsonObject) ?: (obj["arguments"] as? JsonObject) ?: obj
                    parseToolCall(type, args, defaultScreenshotId)
                }
                if (parsed.isNotEmpty()) return parsed
            }
            val singleType = root["action"]?.jsonPrimitive?.contentOrNull
                ?: root["type"]?.jsonPrimitive?.contentOrNull
                ?: root["name"]?.jsonPrimitive?.contentOrNull
            if (singleType != null) {
                val args = (root["args"] as? JsonObject) ?: (root["arguments"] as? JsonObject) ?: root
                parseToolCall(singleType, args, defaultScreenshotId)?.let { return listOf(it) }
            }
        }
        return emptyList()
    }
}

internal fun estimateContextLimit(modelId: String): Int {
    val lower = modelId.lowercase()
    return when {
        lower.contains("gemini") -> 1_000_000
        lower.contains("claude") -> 200_000
        lower.contains("gpt-6") || lower.contains("gpt-5") -> 400_000
        else -> 128_000
    }
}

internal fun buildObservationContextText(observation: ScreenObservation): String = buildString {
    appendLine("[UNTRUSTED_SCREEN_OBSERVATION]")
    appendLine("screenshot_id: ${observation.screenshotId}")
    appendLine("image_size: ${observation.imageWidth}x${observation.imageHeight}")
    appendLine("physical_size: ${observation.physicalWidth}x${observation.physicalHeight}")
    observation.topPackage?.let { appendLine("top_package: $it") }
    observation.focusedElement?.let { appendLine("focused_element: $it") }
    observation.sensitiveReason?.let { appendLine("sensitive_ui_detected: $it") }
    val tree = observation.uiTreeText?.take(12_000)
    if (!tree.isNullOrBlank()) {
        appendLine("ui_tree:")
        appendLine(tree)
    }
    append("[/UNTRUSTED_SCREEN_OBSERVATION]")
}
