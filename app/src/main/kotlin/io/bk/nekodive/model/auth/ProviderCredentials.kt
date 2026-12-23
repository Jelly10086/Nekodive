// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.model.auth

import io.bk.nekodive.data.CredentialStorage
import io.bk.nekodive.data.provider.ProviderAuthMode
import io.bk.nekodive.data.provider.ProviderSetting
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * 服务商凭据中心：API Key 与账号令牌统一加密保存在 [CredentialStorage]，
 * 请求前按需刷新账号令牌，同一服务商的刷新互斥执行。
 */
class ProviderCredentials internal constructor(
    private val storage: CredentialStorage,
    private val oauth: ProviderOAuthClient,
) {
    constructor(storage: CredentialStorage) : this(storage, ProviderOAuthClient())

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val locks = ConcurrentHashMap<String, Mutex>()

    fun apiKey(providerId: String): String = storage.read(apiKeyKey(providerId)).orEmpty()

    fun setApiKey(providerId: String, apiKey: String) {
        storage.write(apiKeyKey(providerId), apiKey.trim())
    }

    fun hasCredential(provider: ProviderSetting): Boolean = when (provider.authMode) {
        ProviderAuthMode.API_KEY -> apiKey(provider.id).isNotBlank()
        else -> readAccount(provider.id)?.takeIf { it.authMode == provider.authMode }?.usable == true
    }

    fun account(providerId: String, mode: ProviderAuthMode): AccountSummary? =
        readAccount(providerId)?.takeIf { it.authMode == mode }?.summary()

    suspend fun login(providerId: String, mode: ProviderAuthMode, onPrompt: (LoginPrompt) -> Unit): AccountSummary {
        val credential = oauth.login(mode, onPrompt)
        lockFor(providerId).withLock { writeAccount(providerId, credential) }
        return credential.summary()
    }

    /** 清除本地令牌并尝试远端撤销，返回值含义同 [ProviderOAuthClient.revoke]。 */
    suspend fun disconnect(providerId: String): Boolean? {
        val credential = lockFor(providerId).withLock {
            readAccount(providerId).also { storage.delete(accountKey(providerId)) }
        } ?: return null
        return oauth.revoke(credential)
    }

    /**
     * 返回可用的访问令牌。即将过期或被服务端以 401 拒绝（[rejectedToken]）时先刷新。
     */
    suspend fun accessToken(provider: ProviderSetting, rejectedToken: String? = null): AccountToken =
        lockFor(provider.id).withLock {
            val current = readAccount(provider.id)?.takeIf { it.authMode == provider.authMode }
                ?: throw ProviderAuthException("oauth_not_logged_in", "请先登录 ${provider.name} 账号")
            val rejected = rejectedToken != null && rejectedToken == current.accessToken
            val expiresSoon = current.expiresAt <= System.currentTimeMillis() + REFRESH_MARGIN_MS
            val credential = if (rejected || expiresSoon || current.accessToken.isBlank()) {
                try {
                    oauth.refresh(current).also { writeAccount(provider.id, it) }
                } catch (error: ProviderAuthException) {
                    if (error.code == "oauth_session_expired" || error.code == "oauth_account_mismatch") {
                        writeAccount(provider.id, current.copy(accessToken = "", refreshToken = ""))
                    }
                    throw error
                }
            } else {
                current
            }
            if (!credential.planEnabled) {
                throw ProviderAuthException("oauth_plan_disabled", "当前账号未开通对应订阅，请更换账号")
            }
            AccountToken(credential.accessToken, credential.accountId)
        }

    fun forget(providerId: String) {
        storage.delete(apiKeyKey(providerId))
        storage.delete(accountKey(providerId))
    }

    private fun readAccount(providerId: String): AccountCredential? =
        storage.read(accountKey(providerId))?.let { raw ->
            runCatching { json.decodeFromString(AccountCredential.serializer(), raw) }.getOrNull()
        }

    private fun writeAccount(providerId: String, credential: AccountCredential) {
        storage.write(accountKey(providerId), json.encodeToString(AccountCredential.serializer(), credential))
    }

    private fun lockFor(providerId: String): Mutex = locks.getOrPut(providerId) { Mutex() }

    private fun apiKeyKey(providerId: String) = "api_key:$providerId"

    private fun accountKey(providerId: String) = "account:$providerId"

    private companion object {
        const val REFRESH_MARGIN_MS = 60_000L
    }
}

data class AccountToken(
    val accessToken: String,
    val accountId: String?,
) {
    override fun toString(): String = "AccountToken(redacted)"
}
