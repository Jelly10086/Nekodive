// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.auth

import io.bk.nekodive.R
import io.bk.nekodive.data.CredentialStorage
import io.bk.nekodive.data.provider.ProviderAuthMode
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.i18n.AppLocaleManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * Provider credential store: encrypts API keys and account tokens in [CredentialStorage]
 * and refreshes account tokens on demand with per-provider mutual exclusion.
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

    /** Clears local tokens and attempts remote revocation; return value matches [ProviderOAuthClient.revoke]. */
    suspend fun disconnect(providerId: String): Boolean? {
        val credential = lockFor(providerId).withLock {
            readAccount(providerId).also { storage.delete(accountKey(providerId)) }
        } ?: return null
        return oauth.revoke(credential)
    }

    /**
     * Returns a usable access token, refreshing first if it is expiring soon or was rejected with 401 ([rejectedToken]).
     */
    suspend fun accessToken(provider: ProviderSetting, rejectedToken: String? = null): AccountToken =
        lockFor(provider.id).withLock {
            val current = readAccount(provider.id)?.takeIf { it.authMode == provider.authMode }
                ?: throw ProviderAuthException(
                    "oauth_not_logged_in",
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_model_err_sign_in_required,
                        "Please sign in to your %1\$s account first",
                        provider.name,
                    ),
                )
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
                throw ProviderAuthException(
                    "oauth_plan_disabled",
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_oauth_plan_disabled,
                        "This account does not have the required subscription plan. Please switch accounts.",
                    ),
                )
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
