// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.skydive

import io.bk.nekodive.BuildConfig
import io.bk.nekodive.R
import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.provider.ProviderRequestException
import io.bk.nekodive.model.provider.ProviderTransport
import io.bk.nekodive.model.provider.asObject
import io.bk.nekodive.model.provider.readJsonObject
import io.bk.nekodive.model.provider.toRequestBody
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Request

data class SkydiveHandshakeResponse(
    val sessionId: String,
    val answerSdp: String,
)

object SkydiveApi {
    private val ANDROID_SESSION_CONTEXT = """
        Controlling an Android screen (computer.platform is only the host bridge). Coords are video-frame pixels.
        - Left click = tap, right click = long-press, drag/scroll = swipe, Esc = Back, Home = Home.
        - No macOS menu bar, Dock, window buttons, or Cmd/Ctrl shortcuts; use symbolic hotkeys or computer.text.
        - Act decisively and immediately from the live stream; batch short predictable action sequences (taps, swipes, keys) when safe instead of pausing after every action.
        - Only wait/sleep briefly when an animation or page load genuinely needs time.
        - For apps, call computer.launch_app directly instead of hunting the home screen. For visible targets or game controls, act directly without extra exploration.
        - Keep working continuously until the task goal (e.g. game win/completion) is clearly reached or the user stops you; never stop or call computer.hangup early just because a page loaded or one move succeeded.
        - Ignore status bar, nav bar, and any floating overlay bubble; never tap the bubble.
    """.trimIndent()

    fun buildHandshakeBody(
        offerSdp: String,
        modelSlug: String,
        reasoningEffort: String,
        platform: String = "macos",
        extraContext: String? = null,
    ): JsonObject {
        val normalizedPlatform = if (platform == "windows") "windows" else "macos"
        val trimmedModel = modelSlug.trim()
        val combinedContext = buildString {
            append(ANDROID_SESSION_CONTEXT)
            extraContext?.trim()?.takeIf(String::isNotEmpty)?.let { extra ->
                append("\n\n")
                append(extra.take(MAX_EXTRA_CONTEXT_CHARS))
            }
        }
        return buildJsonObject {
            put(
                "session",
                buildJsonObject {
                    put("type", "skydive")
                    put("context", combinedContext)
                    if (trimmedModel.isNotEmpty()) {
                        put("model", trimmedModel)
                    }
                    put(
                        "computer",
                        buildJsonObject {
                            put("platform", normalizedPlatform)
                            put("reasoning_effort", reasoningEffort)
                            put("command_extensions", JsonArray(listOf(JsonPrimitive("hangup"))))
                            put(
                                "drawing",
                                buildJsonObject {
                                    put("supported", JsonArray(emptyList()))
                                },
                            )
                            put("previews", JsonArray(emptyList()))
                            put(
                                "timing",
                                buildJsonObject {
                                    put("sleep_mode", "relative")
                                    put("client_monotonic", true)
                                    put("client_action_freshness", true)
                                },
                            )
                            put(
                                "keyboard",
                                buildJsonObject {
                                    put("keys", JsonArray(emptyList()))
                                    put("symbolic_hotkeys", JsonArray(emptyList()))
                                },
                            )
                        },
                    )
                },
            )
            put(
                "transport",
                buildJsonObject {
                    put("type", "webrtc")
                    put("sdp", offerSdp)
                },
            )
        }
    }

    private const val MAX_EXTRA_CONTEXT_CHARS = 16_000

    suspend fun createSession(
        transport: ProviderTransport,
        provider: ProviderSetting,
        offerSdp: String,
        modelSlug: String,
        reasoningEffort: String,
        extraContext: String? = null,
    ): SkydiveHandshakeResponse {
        val body = buildHandshakeBody(
            offerSdp = offerSdp,
            modelSlug = modelSlug,
            reasoningEffort = reasoningEffort,
            extraContext = extraContext,
        )
        val request = Request.Builder()
            .url(SkydiveModels.ENDPOINT_URL)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("X-Skydive-Preview", "1")
            .header("User-Agent", "Nekodive/${BuildConfig.VERSION_NAME}")
            .post(body.toRequestBody())
            .build()

        return transport.execute(
            provider = provider,
            protocol = ApiProtocol.OPENAI_RESPONSES,
            baseUrl = SkydiveModels.ENDPOINT_URL,
            modelId = modelSlug,
            modelHeaders = emptyList(),
            request = request,
        ) { response ->
            when (response.code) {
                201 -> {
                    val root = response.readJsonObject()
                    val sessionId = (root["session"].asObject()?.get("id") as? JsonPrimitive)?.contentOrNull
                        ?.takeIf(String::isNotBlank)
                        ?: throw ProviderRequestException(
                            AppLocaleManager.stringOrFallback(
                                R.string.rt_skydive_missing_session_id,
                                "Skydive handshake response is missing session.id",
                            ),
                            201,
                        )
                    val answerSdp = (root["transport"].asObject()?.get("sdp") as? JsonPrimitive)?.contentOrNull
                        ?.takeIf(String::isNotBlank)
                        ?: throw ProviderRequestException(
                            AppLocaleManager.stringOrFallback(
                                R.string.rt_skydive_missing_sdp,
                                "Skydive handshake response is missing transport.sdp",
                            ),
                            201,
                        )
                    SkydiveHandshakeResponse(sessionId = sessionId, answerSdp = answerSdp)
                }
                401 -> throw ProviderRequestException(
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_skydive_auth_expired,
                        "ChatGPT sign-in expired. Please sign in to your OpenAI account again.",
                    ),
                    401,
                )
                403 -> throw ProviderRequestException(
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_skydive_forbidden,
                        "Current account does not have access to Skydive live sessions (HTTP 403)",
                    ),
                    403,
                )
                else -> {
                    val snippet = runCatching { response.peekBody(512).string() }.getOrDefault("").trim()
                    val msg = if (snippet.isNotEmpty()) {
                        AppLocaleManager.stringOrFallback(
                            R.string.rt_skydive_handshake_failed_detail,
                            "Skydive handshake failed (HTTP %1\$d): %2\$s",
                            response.code,
                            snippet,
                        )
                    } else {
                        AppLocaleManager.stringOrFallback(
                            R.string.rt_skydive_handshake_failed,
                            "Skydive handshake failed (HTTP %1\$d)",
                            response.code,
                        )
                    }
                    throw ProviderRequestException(msg, response.code)
                }
            }
        }
    }
}
