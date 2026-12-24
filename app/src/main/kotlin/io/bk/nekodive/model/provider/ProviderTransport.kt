// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.provider

import io.bk.nekodive.R
import io.bk.nekodive.data.provider.AccountProfile
import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.HttpHeaderEntry
import io.bk.nekodive.data.provider.ProviderAuthMode
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.auth.OAuthEndpoints
import io.bk.nekodive.model.auth.ProviderAuthException
import io.bk.nekodive.model.auth.ProviderCredentials
import io.bk.nekodive.model.skydive.SkydiveModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.ConnectionPool
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class ProviderRequestException(
    message: String,
    val status: Int? = null,
) : IOException(message)

internal val ProviderJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
}

internal val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

internal fun JsonObject.toRequestBody() = ProviderJson.encodeToString(JsonObject.serializer(), this).toRequestBody(JSON_MEDIA_TYPE)

fun defaultProviderHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(180, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .pingInterval(30, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .build()

/**
 * Attaches authentication and provider-specific headers and executes HTTP requests.
 *
 * Account connections may only target their bound official endpoints; when a token is rejected
 * with 401, it is refreshed once and retried before reading the response body so an active
 * model stream is never replayed.
 */
class ProviderTransport(
    private val http: OkHttpClient,
    private val credentials: ProviderCredentials,
) {
    private val accountHttp: OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun <T> execute(
        provider: ProviderSetting,
        protocol: ApiProtocol,
        baseUrl: String,
        modelId: String?,
        modelHeaders: List<HttpHeaderEntry>,
        request: Request,
        apiKeyOverride: String? = null,
        consume: suspend (Response) -> T,
    ): T = withContext(Dispatchers.IO) {
        val profile = provider.accountProfile
        if (profile != null) requireAccountTarget(profile, request)
        val client = if (profile == null) http else accountHttp
        var rejected: String? = null
        repeat(2) { attempt ->
            val authorized = request.newBuilder()
                .headers(
                    buildHeaders(
                        provider = provider,
                        protocol = protocol,
                        baseUrl = baseUrl,
                        modelId = modelId,
                        modelHeaders = modelHeaders,
                        base = request.headers,
                        rejectedToken = rejected,
                        apiKeyOverride = apiKeyOverride,
                    ),
                )
                .build()
            val outcome: CallOutcome<T> = callWithCancellation(client, authorized) { response ->
                if (profile != null && response.code == 401) {
                    if (attempt > 0) {
                        throw ProviderRequestException(
                            AppLocaleManager.stringOrFallback(
                                R.string.rt_provider_session_expired,
                                "Account sign-in expired. Please sign in to the provider account again.",
                            ),
                            401,
                        )
                    }
                    CallOutcome.Retry(authorized.header("Authorization")?.removePrefix("Bearer "))
                } else {
                    CallOutcome.Done(consume(response))
                }
            }
            when (outcome) {
                is CallOutcome.Done -> return@withContext outcome.value
                is CallOutcome.Retry -> rejected = outcome.rejectedToken
            }
        }
        throw ProviderRequestException(
            AppLocaleManager.stringOrFallback(
                R.string.rt_provider_session_expired,
                "Account sign-in expired. Please sign in to the provider account again.",
            ),
            401,
        )
    }

    private sealed interface CallOutcome<out T> {
        data class Done<T>(val value: T) : CallOutcome<T>
        data class Retry(val rejectedToken: String?) : CallOutcome<Nothing>
    }

    private suspend fun <R> callWithCancellation(
        client: OkHttpClient,
        request: Request,
        block: suspend (Response) -> R,
    ): R = coroutineScope {
        val call = client.newCall(request)
        val watcher = launch {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { response -> block(response) }
        } catch (error: IOException) {
            coroutineContext.ensureActive()
            throw if (error is ProviderRequestException) error else ProviderRequestException(
                AppLocaleManager.stringOrFallback(
                    R.string.rt_provider_network_failed,
                    "Network request failed: %1\$s",
                    error.message ?: error.javaClass.simpleName,
                ),
            )
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun buildHeaders(
        provider: ProviderSetting,
        protocol: ApiProtocol,
        baseUrl: String,
        modelId: String?,
        modelHeaders: List<HttpHeaderEntry>,
        base: Headers,
        rejectedToken: String?,
        apiKeyOverride: String?,
    ): Headers {
        val builder = base.newBuilder()
        val isSkydiveRequest = baseUrl == SkydiveModels.ENDPOINT_URL
        val isTranscribeRequest = baseUrl == io.bk.nekodive.agent.SpeechTranscriber.CHATGPT_TRANSCRIBE_URL
        if (!isSkydiveRequest && !isTranscribeRequest) {
            builder.set("User-Agent", USER_AGENT)
        }
        val profile = provider.accountProfile
        val customHeaders = provider.customHeaders + modelHeaders
        if (profile != null) {
            require(customHeaders.none { CustomHeaders.isAccountManaged(it.name) }) {
                AppLocaleManager.stringOrFallback(
                    R.string.rt_provider_account_headers_managed,
                    "Authentication and routing headers for account connections are managed by Nekodive and cannot be overridden",
                )
            }
        }
        CustomHeaders.mergeInto(builder, customHeaders)
        when (provider.authMode) {
            ProviderAuthMode.API_KEY -> applyApiKey(builder, protocol, apiKeyOverride ?: credentials.apiKey(provider.id), provider)
            else -> {
                val token = try {
                    credentials.accessToken(provider, rejectedToken)
                } catch (error: ProviderAuthException) {
                    throw ProviderRequestException(
                        error.message ?: AppLocaleManager.stringOrFallback(
                            R.string.rt_provider_account_cred_unavailable,
                            "Account credentials unavailable",
                        ),
                        401,
                    )
                }
                builder.set("Authorization", "Bearer ${token.accessToken}")
                if (profile == AccountProfile.OPENAI_CODEX) {
                    if (isSkydiveRequest || isTranscribeRequest) {
                        token.accountId?.let { builder.set("ChatGPT-Account-ID", it) }
                    } else {
                        token.accountId?.let { builder.set("ChatGPT-Account-Id", it) }
                        builder.set("originator", OAuthEndpoints.CODEX_ORIGINATOR)
                        builder.set("OpenAI-Beta", "responses=experimental")
                        builder.set("session-id", sessionId)
                    }
                }
                if (profile == AccountProfile.XAI_GROK) {
                    builder.set("X-XAI-Token-Auth", "xai-grok-cli")
                    builder.set("x-grok-client-version", GROK_PROTOCOL_VERSION)
                    modelId?.let { builder.set("x-grok-model-override", it) }
                }
            }
        }
        if (ProviderUrls.hostOf(baseUrl) == "openrouter.ai" && builder["x-session-id"] == null) {
            builder.set("x-session-id", sessionId)
        }
        return builder.build()
    }

    private fun applyApiKey(builder: Headers.Builder, protocol: ApiProtocol, apiKey: String, provider: ProviderSetting) {
        if (apiKey.isBlank()) return
        when (protocol) {
            ApiProtocol.ANTHROPIC_MESSAGES -> {
                builder.set("x-api-key", apiKey)
                builder.set("anthropic-version", provider.anthropicVersion)
            }
            ApiProtocol.GEMINI_GENERATE_CONTENT,
            ApiProtocol.GEMINI_VERTEX_AI,
            -> builder.set("x-goog-api-key", apiKey)
            ApiProtocol.OPENAI_RESPONSES,
            ApiProtocol.OPENAI_CHAT_COMPLETIONS,
            -> builder.set("Authorization", "Bearer $apiKey")
        }
    }

    private fun requireAccountTarget(profile: AccountProfile, request: Request) {
        val url = request.url.toString().substringBefore('?')
        val allowed = buildSet {
            add("${profile.baseUrl}/models")
            add("${profile.baseUrl}/responses")
            if (profile == AccountProfile.OPENAI_CODEX) {
                add(SkydiveModels.ENDPOINT_URL)
                add(io.bk.nekodive.agent.SpeechTranscriber.CHATGPT_TRANSCRIBE_URL)
            }
        }
        if (url !in allowed) {
            throw ProviderRequestException(
                AppLocaleManager.stringOrFallback(
                    R.string.rt_provider_account_official_only,
                    "Account credentials can only be used with the provider's official model endpoints",
                ),
            )
        }
    }

    private companion object {
        const val USER_AGENT = "Nekodive"

        /** Subscription proxy checks protocol compatibility against this version. */
        const val GROK_PROTOCOL_VERSION = "1.0.77"

        val sessionId: String = UUID.randomUUID().toString()
    }
}

internal object CustomHeaders {
    private val FORBIDDEN = setOf(
        "host",
        "content-length",
        "connection",
        "transfer-encoding",
        "keep-alive",
        "upgrade",
        "te",
        "trailer",
        "proxy-connection",
        "content-encoding",
        "accept-encoding",
    )

    fun isForbidden(name: String): Boolean = name.trim().lowercase() in FORBIDDEN

    fun isAccountManaged(name: String): Boolean {
        val normalized = name.trim().lowercase()
        return isForbidden(normalized) ||
            normalized in setOf("authorization", "cookie", "proxy-authorization", "api-key", "user-agent", "originator", "session-id") ||
            normalized.startsWith("x-grok-") || normalized.startsWith("x-xai-") ||
            normalized.startsWith("openai-") || normalized.startsWith("chatgpt-")
    }

    fun mergeInto(builder: Headers.Builder, headers: List<HttpHeaderEntry>) {
        headers.forEach { header ->
            val name = header.name.trim()
            if (name.isEmpty() || isForbidden(name)) return@forEach
            try {
                builder.set(name, header.value.trim())
            } catch (_: IllegalArgumentException) {
                // Invalid headers are validated before saving; skip here to avoid aborting the request.
            }
        }
    }

    fun validationError(headers: List<HttpHeaderEntry>): String? {
        headers.forEach { header ->
            val name = header.name.trim()
            if (name.isEmpty()) {
                if (header.value.isNotBlank()) {
                    return AppLocaleManager.stringOrFallback(
                        R.string.rt_provider_header_name_empty,
                        "Header name cannot be empty",
                    )
                }
                return@forEach
            }
            if (isForbidden(name)) {
                return AppLocaleManager.stringOrFallback(
                    R.string.rt_provider_header_forbidden,
                    "Custom header %1\$s is not allowed",
                    name,
                )
            }
            val valid = runCatching { Headers.Builder().set(name, header.value.trim()) }.isSuccess
            if (!valid) {
                return AppLocaleManager.stringOrFallback(
                    R.string.rt_provider_header_invalid_chars,
                    "Header %1\$s contains invalid characters",
                    name,
                )
            }
        }
        return null
    }
}

internal object CustomBody {
    /** Structural request fields that cannot be overridden via custom JSON body. */
    private val PROTECTED_KEYS = setOf("model", "stream", "messages", "input", "contents", "tools")

    sealed interface ParseResult {
        data class Valid(val body: JsonObject) : ParseResult
        data class Invalid(val message: String) : ParseResult
    }

    fun parse(text: String): ParseResult {
        if (text.isBlank()) return ParseResult.Valid(JsonObject(emptyMap()))
        val element = runCatching { ProviderJson.parseToJsonElement(text) }.getOrElse {
            return ParseResult.Invalid(
                AppLocaleManager.stringOrFallback(
                    R.string.rt_provider_body_invalid_json,
                    "Custom request body is not valid JSON",
                ),
            )
        }
        val obj = element as? JsonObject ?: return ParseResult.Invalid(
            AppLocaleManager.stringOrFallback(
                R.string.rt_provider_body_must_be_object,
                "Custom request body must be a JSON object",
            ),
        )
        PROTECTED_KEYS.firstOrNull { it in obj }?.let {
            return ParseResult.Invalid(
                AppLocaleManager.stringOrFallback(
                    R.string.rt_provider_body_protected_key,
                    "Custom request body cannot override the %1\$s field",
                    it,
                ),
            )
        }
        return ParseResult.Valid(obj)
    }

    fun format(body: JsonObject): String =
        if (body.isEmpty()) "" else PrettyJson.encodeToString(JsonObject.serializer(), body)

    /** Recursively merges JSON objects; later overrides win. */
    fun merge(base: JsonObject, vararg overrides: JsonObject): JsonObject =
        overrides.fold(base) { acc, override -> deepMerge(acc, override) }

    private fun deepMerge(base: JsonObject, override: JsonObject): JsonObject {
        if (override.isEmpty()) return base
        val result = base.toMutableMap()
        override.forEach { (key, value) ->
            if (key in PROTECTED_KEYS) return@forEach
            val existing = result[key]
            result[key] = if (existing is JsonObject && value is JsonObject) deepMerge(existing, value) else value
        }
        return JsonObject(result)
    }

    private val PrettyJson = Json { prettyPrint = true }
}

/** Parses SSE events line by line, ignoring `[DONE]` and heartbeat comments. */
internal suspend fun Response.readServerSentEvents(onEvent: (eventType: String?, data: String) -> Unit) {
    if (!isSuccessful) throw providerFailure(this)
    val source = body.source()
    var eventType: String? = null
    var firstData: String? = null
    var extraData: StringBuilder? = null

    fun flush() {
        val extra = extraData
        val first = firstData
        val payload = when {
            extra != null -> {
                val combined = extra.toString().trim()
                extra.setLength(0)
                extraData = null
                firstData = null
                combined
            }
            first != null -> {
                firstData = null
                first.trim()
            }
            else -> ""
        }
        if (payload.isNotEmpty() && payload != "[DONE]") onEvent(eventType, payload)
        eventType = null
    }

    while (true) {
        coroutineContext.ensureActive()
        val line = source.readUtf8Line() ?: break
        when {
            line.isEmpty() -> flush()
            line[0] == ':' -> Unit
            line.startsWith("data:") -> {
                val chunk = if (line.length > 5 && line[5] == ' ') line.substring(6) else line.substring(5).trimStart()
                val extra = extraData
                val first = firstData
                when {
                    extra != null -> extra.append('\n').append(chunk)
                    first == null -> firstData = chunk
                    else -> extraData = StringBuilder(first.length + chunk.length + 1)
                        .append(first)
                        .append('\n')
                        .append(chunk)
                }
            }
            line.startsWith("event:") -> {
                eventType = if (line.length > 6 && line[6] == ' ') line.substring(7).trim() else line.substring(6).trim()
            }
        }
    }
    flush()
}

internal fun Response.readJsonObject(maxBytes: Long = 8L * 1024 * 1024): JsonObject {
    if (!isSuccessful) throw providerFailure(this)
    val bytes = peekBody(maxBytes + 1).bytes()
    if (bytes.size > maxBytes) {
        throw ProviderRequestException(
            AppLocaleManager.stringOrFallback(
                R.string.rt_provider_response_too_large,
                "Provider response exceeded the size limit",
            ),
        )
    }
    return runCatching { ProviderJson.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject }
        .getOrElse {
            throw ProviderRequestException(
                AppLocaleManager.stringOrFallback(
                    R.string.rt_provider_response_invalid_json,
                    "Provider did not return valid JSON",
                ),
            )
        }
}

internal fun providerFailure(response: Response): ProviderRequestException {
    val raw = runCatching { response.peekBody(16_384).string() }.getOrDefault("")
    val detail = runCatching {
        val root = ProviderJson.parseToJsonElement(raw) as? JsonObject
        val error = root?.get("error")
        when (error) {
            is JsonObject -> (error["message"] as? JsonPrimitive)?.contentOrNull
            is JsonPrimitive -> error.contentOrNull
            else -> null
        } ?: (root?.get("message") as? JsonPrimitive)?.contentOrNull
    }.getOrNull() ?: raw.take(300).ifBlank { null }
    val prefix = when (response.code) {
        401 -> AppLocaleManager.stringOrFallback(R.string.rt_provider_http_401, "Authentication failed")
        403 -> AppLocaleManager.stringOrFallback(R.string.rt_provider_http_403, "Access denied")
        404 -> AppLocaleManager.stringOrFallback(R.string.rt_provider_http_404, "Endpoint or model not found")
        429 -> AppLocaleManager.stringOrFallback(R.string.rt_provider_http_429, "Rate limited or insufficient quota")
        in 500..599 -> AppLocaleManager.stringOrFallback(R.string.rt_provider_http_5xx, "Provider temporarily unavailable")
        else -> AppLocaleManager.stringOrFallback(R.string.rt_provider_http_other, "Request failed")
    }
    val message = if (detail != null) {
        AppLocaleManager.stringOrFallback(
            R.string.rt_provider_http_error_detail,
            "%1\$s (HTTP %2\$d): %3\$s",
            prefix,
            response.code,
            detail,
        )
    } else {
        AppLocaleManager.stringOrFallback(
            R.string.rt_provider_http_error,
            "%1\$s (HTTP %2\$d)",
            prefix,
            response.code,
        )
    }
    return ProviderRequestException(message, response.code)
}

internal fun JsonElement?.asObject(): JsonObject? = this as? JsonObject
