// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.model.auth

import io.bk.nekodive.data.provider.ProviderAuthMode
import kotlinx.serialization.Serializable

/** 登录页展示的账号摘要，不包含任何令牌。 */
data class AccountSummary(
    val email: String?,
    val displayName: String?,
    val needsReauthentication: Boolean,
    val planEnabled: Boolean,
)

/** 授权过程中需要用户在浏览器完成的步骤；设备码流程额外提供验证码。 */
class LoginPrompt(
    val authorizationUrl: String,
    val userCode: String? = null,
) {
    override fun toString(): String = "LoginPrompt(redacted)"
}

class ProviderAuthException(val code: String, message: String) : RuntimeException(message)

@Serializable
internal data class AccountCredential(
    val authMode: ProviderAuthMode,
    val clientId: String,
    val subject: String? = null,
    val email: String? = null,
    val displayName: String? = null,
    val accessToken: String = "",
    val refreshToken: String = "",
    val idToken: String = "",
    val accountId: String? = null,
    val expiresAt: Long = 0,
    val scopes: Set<String> = emptySet(),
) {
    val planEnabled: Boolean
        get() = when (authMode) {
            ProviderAuthMode.OPENAI_CHATGPT -> clientId == OAuthEndpoints.CODEX_CLIENT_ID && !accountId.isNullOrBlank()
            ProviderAuthMode.XAI_GROK -> OAuthEndpoints.XAI_REQUIRED_SCOPE in scopes
            ProviderAuthMode.API_KEY -> false
        }

    val usable: Boolean get() = accessToken.isNotBlank() && planEnabled

    fun summary() = AccountSummary(
        email = email,
        displayName = displayName,
        needsReauthentication = accessToken.isBlank() || !planEnabled,
        planEnabled = planEnabled,
    )

    override fun toString(): String = "AccountCredential(redacted)"
}

internal object OAuthEndpoints {
    const val CODEX_CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann"
    const val CODEX_AUTHORIZE_URL = "https://auth.openai.com/oauth/authorize"
    const val CODEX_TOKEN_URL = "https://auth.openai.com/oauth/token"
    const val CODEX_CALLBACK_PORT = 1455
    const val CODEX_SCOPE = "openid profile email offline_access"
    const val CODEX_ORIGINATOR = "nekodive"
    const val CODEX_USAGE_URL = "https://chatgpt.com/codex/settings/usage"

    const val XAI_CLIENT_ID = "b1a00492-073a-47ea-816f-4c329264a828"
    const val XAI_DEVICE_CODE_URL = "https://auth.x.ai/oauth2/device/code"
    const val XAI_TOKEN_URL = "https://auth.x.ai/oauth2/token"
    const val XAI_REVOKE_URL = "https://auth.x.ai/oauth2/revoke"
    const val XAI_REQUIRED_SCOPE = "grok-cli:access"
    val XAI_SCOPES = linkedSetOf("openid", "profile", "email", "offline_access", XAI_REQUIRED_SCOPE, "api:access")
    val XAI_VERIFICATION_HOSTS = setOf("auth.x.ai", "accounts.x.ai", "grok.com", "www.grok.com")
}
