// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.skydive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

sealed interface SkydiveCoord {
    data class Absolute(val value: Float) : SkydiveCoord
    data class Relative(val value: Float) : SkydiveCoord
    data class Scalar(val value: Float) : SkydiveCoord

    fun resolve(current: Float, max: Float, isDelta: Boolean = false): Float = when (this) {
        is Absolute -> value.coerceIn(0f, max)
        is Relative -> (current + value).coerceIn(0f, max)
        is Scalar -> if (isDelta) value else value.coerceIn(0f, max)
    }

    fun resolveDelta(fallback: Float = 0f): Float = when (this) {
        is Absolute -> value
        is Relative -> value
        is Scalar -> value
    }
}

sealed interface SkydiveCommand {
    data class Move(val x: SkydiveCoord, val y: SkydiveCoord) : SkydiveCommand
    data class Click(val button: String, val x: SkydiveCoord?, val y: SkydiveCoord?) : SkydiveCommand
    data class Drag(
        val x: SkydiveCoord?,
        val y: SkydiveCoord?,
        val startX: SkydiveCoord? = null,
        val startY: SkydiveCoord? = null,
        val durationMs: Long? = null,
    ) : SkydiveCommand
    data class Hold(val key: String?, val button: String?, val x: SkydiveCoord?, val y: SkydiveCoord?) : SkydiveCommand
    data class Release(val key: String?, val button: String?) : SkydiveCommand
    data class Hotkey(val name: String) : SkydiveCommand
    data class Scroll(val dx: SkydiveCoord?, val dy: SkydiveCoord?, val x: SkydiveCoord?, val y: SkydiveCoord?) : SkydiveCommand
    data class Fling(val x: SkydiveCoord?, val y: SkydiveCoord?, val dx: SkydiveCoord?, val dy: SkydiveCoord?, val durationMs: Long?) : SkydiveCommand
    data class LongPress(val x: SkydiveCoord?, val y: SkydiveCoord?, val durationMs: Long?) : SkydiveCommand
    data class Sleep(val ms: Long) : SkydiveCommand
    data class Press(val key: String?, val name: String?, val character: String?) : SkydiveCommand
    data class Text(val text: String) : SkydiveCommand
    data class Gesture(val name: String) : SkydiveCommand
    data class LaunchApp(val app: String) : SkydiveCommand
    data object Stop : SkydiveCommand
    data object Hangup : SkydiveCommand
    data object Wait : SkydiveCommand
    data class Label(val text: String?, val rawJson: String) : SkydiveCommand
    data class NoOp(val type: String) : SkydiveCommand
    data class Invalid(val type: String, val reason: String) : SkydiveCommand
    data class Unknown(val type: String) : SkydiveCommand
}

data class SkydiveCommandUpdate(
    val op: String,
    val commandId: String,
    val command: SkydiveCommand,
)

data class SkydiveCommandResult(
    val commandId: String,
    val succeeded: Boolean,
    val timestampMs: Double = System.currentTimeMillis().toDouble(),
    val code: String? = null,
)

sealed interface SkydiveServerEvent {
    data class SessionCreated(val raw: JsonObject) : SkydiveServerEvent
    data class InputAccepted(val raw: JsonObject) : SkydiveServerEvent
    data class ComputerCommands(val batchSeq: Long?, val updates: List<SkydiveCommandUpdate>) : SkydiveServerEvent
    data class ReplyText(val text: String, val isDelta: Boolean) : SkydiveServerEvent
    data class SafetyStarted(val raw: JsonObject) : SkydiveServerEvent
    data class SafetyFinished(val raw: JsonObject) : SkydiveServerEvent
    data class Error(val code: String?, val message: String?) : SkydiveServerEvent
    data object Closed : SkydiveServerEvent
    data class Other(val type: String) : SkydiveServerEvent
}

object SkydiveEvents {
    private val json = Json { ignoreUnknownKeys = true }
    private val PREVIEW_OPS = setOf("begin", "delta", "cancelled", "cancel")

    fun parseServerEvent(rawText: String): SkydiveServerEvent {
        val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull()
            ?: return SkydiveServerEvent.Other("invalid_json")
        val type = root.optString("type").orEmpty()
        return when (type) {
            "session.created" -> SkydiveServerEvent.SessionCreated(root)
            "input.accepted" -> SkydiveServerEvent.InputAccepted(root)
            "computer.commands" -> {
                val batchSeq = root["batch_seq"]?.asPrimitive()?.longOrNull
                val arr = root["updates"] as? JsonArray
                val updates = arr.orEmpty().mapNotNull { element ->
                    val item = element as? JsonObject ?: return@mapNotNull null
                    val op = item.optString("op").orEmpty()
                    if (op in PREVIEW_OPS || (op.isNotEmpty() && op != "ready")) return@mapNotNull null
                    val commandId = item.optString("command_id").orEmpty()
                    val commandObj = item["command"] as? JsonObject ?: return@mapNotNull null
                    SkydiveCommandUpdate(
                        op = op,
                        commandId = commandId,
                        command = parseCommand(commandObj),
                    )
                }
                SkydiveServerEvent.ComputerCommands(batchSeq = batchSeq, updates = updates)
            }
            "response.output_text.delta",
            "response.audio_transcript.delta",
            -> {
                val delta = root.optString("delta").orEmpty()
                if (delta.isNotEmpty()) SkydiveServerEvent.ReplyText(delta, isDelta = true)
                else SkydiveServerEvent.Other(type)
            }
            "response.output_text.done",
            "response.audio_transcript.done",
            -> {
                val text = root.optString("text") ?: root.optString("transcript").orEmpty()
                if (text.isNotEmpty()) SkydiveServerEvent.ReplyText(text, isDelta = false)
                else SkydiveServerEvent.Other(type)
            }
            "assistant.message",
            "assistant.text",
            -> {
                val text = root.optString("text") ?: root.optString("content").orEmpty()
                if (text.isNotEmpty()) SkydiveServerEvent.ReplyText(text, isDelta = false)
                else SkydiveServerEvent.Other(type)
            }
            "computer.safety.started" -> SkydiveServerEvent.SafetyStarted(root)
            "computer.safety.finished" -> SkydiveServerEvent.SafetyFinished(root)
            "error" -> {
                val err = (root["error"] as? JsonObject) ?: root
                SkydiveServerEvent.Error(
                    code = err.optString("code"),
                    message = err.optString("message"),
                )
            }
            "closed" -> SkydiveServerEvent.Closed
            else -> SkydiveServerEvent.Other(type)
        }
    }

    private fun parseCommand(v: JsonObject): SkydiveCommand {
        val type = v.optString("type").orEmpty()
        return when (type) {
            "computer.move" -> SkydiveCommand.Move(
                x = parseCoord(v["x"]) ?: SkydiveCoord.Scalar(0f),
                y = parseCoord(v["y"]) ?: SkydiveCoord.Scalar(0f),
            )
            "computer.click" -> SkydiveCommand.Click(
                button = v.optString("button")?.lowercase() ?: "left",
                x = parseCoord(v["x"]),
                y = parseCoord(v["y"]),
            )
            "computer.drag" -> SkydiveCommand.Drag(
                x = parseCoord(v["x"]),
                y = parseCoord(v["y"]),
                startX = parseCoord(v["start_x"] ?: v["from_x"]),
                startY = parseCoord(v["start_y"] ?: v["from_y"]),
                durationMs = v["duration_ms"]?.asPrimitive()?.longOrNull,
            )
            "computer.hold" -> SkydiveCommand.Hold(
                key = v.optString("key"),
                button = v.optString("button"),
                x = parseCoord(v["x"]),
                y = parseCoord(v["y"]),
            )
            "computer.release" -> SkydiveCommand.Release(
                key = v.optString("key"),
                button = v.optString("button"),
            )
            "computer.hotkey" -> {
                val name = v.optString("name")
                    ?: (v["keys"] as? JsonArray)?.singleOrNull()?.asPrimitive()?.contentOrNull
                if (name.isNullOrBlank()) {
                    SkydiveCommand.Invalid(type, "unsupported_hotkey")
                } else {
                    SkydiveCommand.Hotkey(name.trim().lowercase())
                }
            }
            "computer.scroll" -> SkydiveCommand.Scroll(
                dx = parseCoord(v["dx"]),
                dy = parseCoord(v["dy"]),
                x = parseCoord(v["x"]),
                y = parseCoord(v["y"]),
            )
            "computer.fling" -> SkydiveCommand.Fling(
                x = parseCoord(v["x"]),
                y = parseCoord(v["y"]),
                dx = parseCoord(v["dx"]),
                dy = parseCoord(v["dy"]),
                durationMs = v["duration_ms"]?.asPrimitive()?.longOrNull,
            )
            "computer.long_press" -> SkydiveCommand.LongPress(
                x = parseCoord(v["x"]),
                y = parseCoord(v["y"]),
                durationMs = v["ms"]?.asPrimitive()?.longOrNull,
            )
            "computer.sleep" -> {
                val ms = v["ms"]?.asPrimitive()?.doubleOrNull?.toLong() ?: 0L
                SkydiveCommand.Sleep(ms.coerceIn(0L, 10_000L))
            }
            "computer.press", "computer.key" -> SkydiveCommand.Press(
                key = v.optString("key"),
                name = v.optString("name"),
                character = v.optString("character"),
            )
            "computer.text", "computer.type" -> SkydiveCommand.Text(
                text = v.optString("text").orEmpty(),
            )
            "computer.gesture" -> SkydiveCommand.Gesture(
                name = v.optString("name") ?: v.optString("gesture").orEmpty(),
            )
            "computer.back" -> SkydiveCommand.Gesture("back")
            "computer.home" -> SkydiveCommand.Gesture("home")
            "computer.recents" -> SkydiveCommand.Gesture("recents")
            "computer.notifications" -> SkydiveCommand.Gesture("notifications")
            "computer.launch_app", "computer.open_app" -> SkydiveCommand.LaunchApp(
                app = v.optString("app") ?: v.optString("package") ?: v.optString("name").orEmpty(),
            )
            "computer.stop" -> SkydiveCommand.Stop
            "computer.hangup" -> SkydiveCommand.Hangup
            "computer.wait" -> SkydiveCommand.Wait
            "computer.label" -> {
                val text = v.optString("label")
                    ?: v.optString("text")
                    ?: v.optString("message")
                    ?: v.optString("caption")
                    ?: v.optString("description")
                    ?: v.optString("name")
                SkydiveCommand.Label(text = text?.trim()?.takeIf(String::isNotEmpty), rawJson = v.toString().take(240))
            }
            "computer.clear" -> SkydiveCommand.NoOp(type)
            else -> SkydiveCommand.Unknown(type)
        }
    }

    fun buildInputTextAppend(text: String): String {
        val payload = buildJsonObject {
            put("type", "input.text.append")
            put("event_id", "event_${UUID.randomUUID().toString().replace("-", "")}")
            put("submission_id", UUID.randomUUID().toString())
            put("text", text)
            put("source", "typed")
        }
        return payload.toString()
    }

    fun buildCommandResults(
        results: List<SkydiveCommandResult>,
        heldModifiers: List<String> = emptyList(),
    ): String {
        val payload = buildJsonObject {
            put("type", "computer.command.results")
            put("event_id", UUID.randomUUID().toString())
            put(
                "results",
                buildJsonArray {
                    for (r in results) {
                        add(
                            buildJsonObject {
                                put("command_id", r.commandId)
                                put("status", if (r.succeeded) "succeeded" else "failed")
                                put("timestamp", r.timestampMs)
                                if (!r.succeeded && !r.code.isNullOrBlank()) {
                                    put("code", r.code)
                                }
                            },
                        )
                    }
                },
            )
            put(
                "held_modifiers",
                buildJsonArray {
                    heldModifiers.forEach { add(JsonPrimitive(it)) }
                },
            )
        }
        return payload.toString()
    }

    fun buildSessionClose(): String = buildJsonObject {
        put("type", "session.close")
        put("event_id", UUID.randomUUID().toString())
    }.toString()

    private fun parseCoord(element: JsonElement?): SkydiveCoord? {
        if (element == null || element is JsonNull) return null
        if (element is JsonPrimitive) {
            return element.doubleOrNull?.let { SkydiveCoord.Scalar(it.toFloat()) }
        }
        if (element is JsonObject) {
            element["absolute"]?.asPrimitive()?.doubleOrNull?.let {
                return SkydiveCoord.Absolute(it.toFloat())
            }
            element["relative"]?.asPrimitive()?.doubleOrNull?.let {
                return SkydiveCoord.Relative(it.toFloat())
            }
        }
        return null
    }

    private fun JsonElement.asPrimitive(): JsonPrimitive? = this as? JsonPrimitive

    private fun JsonObject.optString(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull
}
