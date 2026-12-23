// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.model.auth

import android.util.Base64
import io.bk.nekodive.data.provider.ProviderAuthMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** OpenAI Codex（授权码 + PKCE + 本机回调）与 xAI Grok（设备码）账号登录。 */
internal class ProviderOAuthClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun login(mode: ProviderAuthMode, onPrompt: (LoginPrompt) -> Unit): AccountCredential = when (mode) {
        ProviderAuthMode.OPENAI_CHATGPT -> loginCodex(onPrompt)
        ProviderAuthMode.XAI_GROK -> loginXai(onPrompt)
        ProviderAuthMode.API_KEY -> throw ProviderAuthException("unsupported_auth_mode", "当前连接不支持账号登录")
    }

    suspend fun refresh(credential: AccountCredential): AccountCredential {
        if (credential.refreshToken.isBlank()) {
            throw ProviderAuthException("oauth_session_expired", "登录已失效，请重新登录")
        }
        val endpoint = when (credential.authMode) {
            ProviderAuthMode.OPENAI_CHATGPT -> OAuthEndpoints.CODEX_TOKEN_URL
            ProviderAuthMode.XAI_GROK -> OAuthEndpoints.XAI_TOKEN_URL
            ProviderAuthMode.API_KEY -> throw ProviderAuthException("unsupported_auth_mode", "当前连接不支持账号登录")
        }
        val response = post(
            endpoint,
            mapOf(
                "grant_type" to "refresh_token",
                "client_id" to credential.clientId,
                "refresh_token" to credential.refreshToken,
            ),
        )
        requireSuccess(response)
        return buildCredential(response.body, credential.authMode, credential.clientId, previous = credential)
    }

    /** 仅 xAI 提供撤销端点；返回 `null` 表示服务商不支持远端撤销。 */
    suspend fun revoke(credential: AccountCredential): Boolean? {
        if (credential.authMode != ProviderAuthMode.XAI_GROK || credential.refreshToken.isBlank()) return null
        return runCatching {
            post(
                OAuthEndpoints.XAI_REVOKE_URL,
                mapOf(
                    "token" to credential.refreshToken,
                    "token_type_hint" to "refresh_token",
                    "client_id" to credential.clientId,
                ),
            ).successful
        }.getOrDefault(false)
    }

    private suspend fun loginCodex(onPrompt: (LoginPrompt) -> Unit): AccountCredential {
        val state = randomToken()
        val verifier = randomToken()
        val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val server = try {
            LoopbackCallbackServer(OAuthEndpoints.CODEX_CALLBACK_PORT)
        } catch (_: IOException) {
            throw ProviderAuthException("oauth_callback_unavailable", "无法启动登录回调，请结束其他登录后重试")
        }
        return server.use {
            val url = OAuthEndpoints.CODEX_AUTHORIZE_URL.toHttpUrl().newBuilder()
                .addQueryParameter("response_type", "code")
                .addQueryParameter("client_id", OAuthEndpoints.CODEX_CLIENT_ID)
                .addQueryParameter("redirect_uri", server.redirectUri)
                .addQueryParameter("scope", OAuthEndpoints.CODEX_SCOPE)
                .addQueryParameter("code_challenge", challenge)
                .addQueryParameter("code_challenge_method", "S256")
                .addQueryParameter("id_token_add_organizations", "true")
                .addQueryParameter("codex_cli_simplified_flow", "true")
                .addQueryParameter("state", state)
                .addQueryParameter("originator", OAuthEndpoints.CODEX_ORIGINATOR)
                .build()
            onPrompt(LoginPrompt(url.toString()))
            val code = server.awaitCode(state)
            val response = post(
                OAuthEndpoints.CODEX_TOKEN_URL,
                mapOf(
                    "grant_type" to "authorization_code",
                    "client_id" to OAuthEndpoints.CODEX_CLIENT_ID,
                    "code" to code,
                    "code_verifier" to verifier,
                    "redirect_uri" to server.redirectUri,
                ),
            )
            requireSuccess(response)
            buildCredential(
                response.body,
                ProviderAuthMode.OPENAI_CHATGPT,
                OAuthEndpoints.CODEX_CLIENT_ID,
                previous = null,
                defaultScopes = OAuthEndpoints.CODEX_SCOPE.split(' ').toSet(),
            )
        }
    }

    private suspend fun loginXai(onPrompt: (LoginPrompt) -> Unit): AccountCredential {
        val authorization = post(
            OAuthEndpoints.XAI_DEVICE_CODE_URL,
            mapOf(
                "client_id" to OAuthEndpoints.XAI_CLIENT_ID,
                "scope" to OAuthEndpoints.XAI_SCOPES.joinToString(" "),
            ),
        )
        requireSuccess(authorization)
        val body = authorization.body
        val deviceCode = body.requireString("device_code")
        val userCode = body.requireString("user_code").also { requireValid(it.length <= 128) }
        val verificationUri = body.string("verification_uri_complete") ?: body.requireString("verification_uri")
        val verificationUrl = verificationUri.toHttpUrlOrNull()
        requireValid(
            verificationUrl != null && verificationUrl.isHttps &&
                verificationUrl.host in OAuthEndpoints.XAI_VERIFICATION_HOSTS,
        )
        val expiresAt = System.currentTimeMillis() + body.positiveSeconds("expires_in") * 1_000
        var intervalSeconds = body.long("interval")?.takeIf { it in 1..60 } ?: 5L
        onPrompt(LoginPrompt(verificationUri, userCode))
        while (true) {
            val remaining = expiresAt - System.currentTimeMillis()
            if (remaining <= 0) throw ProviderAuthException("oauth_login_expired", "验证码已过期，请重新登录")
            delay(minOf(intervalSeconds * 1_000, remaining))
            val response = try {
                post(
                    OAuthEndpoints.XAI_TOKEN_URL,
                    mapOf(
                        "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                        "client_id" to OAuthEndpoints.XAI_CLIENT_ID,
                        "device_code" to deviceCode,
                    ),
                )
            } catch (error: ProviderAuthException) {
                if (error.code != "oauth_network_error") throw error
                intervalSeconds = (intervalSeconds * 2).coerceAtMost(60)
                continue
            }
            if (response.successful) {
                return buildCredential(
                    response.body,
                    ProviderAuthMode.XAI_GROK,
                    OAuthEndpoints.XAI_CLIENT_ID,
                    previous = null,
                    defaultScopes = OAuthEndpoints.XAI_SCOPES,
                )
            }
            when (response.errorCode) {
                "authorization_pending" -> Unit
                "slow_down" -> intervalSeconds += 5
                "access_denied" -> throw ProviderAuthException("oauth_access_denied", "登录未获授权")
                "expired_token" -> throw ProviderAuthException("oauth_login_expired", "验证码已过期，请重新登录")
                else -> requireSuccess(response)
            }
        }
    }

    private fun buildCredential(
        body: JsonObject,
        mode: ProviderAuthMode,
        clientId: String,
        previous: AccountCredential?,
        defaultScopes: Set<String> = emptySet(),
    ): AccountCredential {
        val accessToken = body.requireString("access_token")
        requireValid(body.string("token_type")?.equals("Bearer", ignoreCase = true) != false)
        val expiresIn = body.positiveSeconds("expires_in")
        val idToken = body.string("id_token")
        val idClaims = idToken?.let(JwtClaims::decode)
        val subject = idClaims?.string("sub") ?: previous?.subject
        requireValid(subject != null)
        if (previous?.subject != null && previous.subject != subject) {
            throw ProviderAuthException("oauth_account_mismatch", "登录账号与原账号不一致，请新建服务商连接")
        }
        val accountId = if (mode == ProviderAuthMode.OPENAI_CHATGPT) codexAccountId(accessToken) else null
        if (previous != null && mode == ProviderAuthMode.OPENAI_CHATGPT && previous.accountId != accountId) {
            throw ProviderAuthException("oauth_account_mismatch", "刷新后的账号上下文不一致，请重新登录")
        }
        val scopes = body.string("scope")
            ?.split(' ')
            ?.filter(String::isNotBlank)
            ?.toSet()
            ?: previous?.scopes
            ?: defaultScopes
        return AccountCredential(
            authMode = mode,
            clientId = clientId,
            subject = subject,
            email = idClaims?.string("email") ?: previous?.email,
            displayName = idClaims?.string("name") ?: previous?.displayName,
            accessToken = accessToken,
            refreshToken = body.string("refresh_token") ?: previous?.refreshToken.orEmpty(),
            idToken = idToken ?: previous?.idToken.orEmpty(),
            accountId = accountId,
            expiresAt = System.currentTimeMillis() + expiresIn * 1_000,
            scopes = scopes,
        )
    }

    private suspend fun post(url: String, form: Map<String, String>): TokenResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build())
            .build()
        val call = http.newCall(request)
        try {
            call.execute().use { response ->
                val text = response.body.string().take(MAX_RESPONSE_CHARS)
                val parsed = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                TokenResponse(
                    status = response.code,
                    successful = response.isSuccessful,
                    body = parsed,
                    errorCode = parsed.string("error"),
                )
            }
        } catch (error: IOException) {
            call.cancel()
            throw ProviderAuthException("oauth_network_error", "无法连接授权服务，请检查网络后重试")
        }
    }

    private fun requireSuccess(response: TokenResponse) {
        if (response.successful) return
        when (response.errorCode) {
            in TERMINAL_REFRESH_ERRORS -> throw ProviderAuthException("oauth_session_expired", "登录已失效，请重新登录")
            "invalid_client" -> throw ProviderAuthException("oauth_client_rejected", "授权服务未接受此客户端")
        }
        throw ProviderAuthException("oauth_request_failed", "授权请求失败（HTTP ${response.status}），请稍后重试")
    }

    private fun codexAccountId(accessToken: String): String =
        JwtClaims.decode(accessToken)
            ?.get(CODEX_AUTH_CLAIM)
            ?.let { it as? JsonObject }
            ?.string("chatgpt_account_id")
            ?.takeIf { it.isNotBlank() && it.length <= 512 }
            ?: throw ProviderAuthException("codex_account_missing", "ChatGPT 凭据缺少工作区信息，请重新登录")

    private fun randomToken(): String = base64Url(ByteArray(32).also(SecureRandom()::nextBytes))

    private fun base64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun requireValid(condition: Boolean) {
        if (!condition) throw ProviderAuthException("oauth_invalid_response", "授权服务返回的数据无效")
    }

    private fun JsonObject.requireString(key: String): String =
        string(key)?.takeIf { it.length <= 65_536 }
            ?: throw ProviderAuthException("oauth_invalid_response", "授权服务返回的数据不完整")

    private fun JsonObject.positiveSeconds(key: String): Long =
        long(key)?.takeIf { it in 1..31_536_000 }
            ?: throw ProviderAuthException("oauth_invalid_response", "授权服务返回的数据无效")

    private class TokenResponse(
        val status: Int,
        val successful: Boolean,
        val body: JsonObject,
        val errorCode: String?,
    )

    private companion object {
        const val MAX_RESPONSE_CHARS = 262_144
        const val CODEX_AUTH_CLAIM = "https://api.openai.com/auth"
        val TERMINAL_REFRESH_ERRORS = setOf(
            "invalid_grant",
            "invalid_refresh_token",
            "token_expired",
            "refresh_token_expired",
            "refresh_token_invalidated",
            "refresh_token_reused",
        )
    }
}

/** 解析 JWT 载荷用于读取账号标识；令牌直接来自 HTTPS 令牌端点。 */
internal object JwtClaims {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(token: String): JsonObject? {
        if (token.length > 65_536) return null
        val payload = token.split('.').getOrNull(1) ?: return null
        return runCatching {
            val bytes = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            json.parseToJsonElement(String(bytes, Charsets.UTF_8)).jsonObject
        }.getOrNull()
    }
}

internal fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
