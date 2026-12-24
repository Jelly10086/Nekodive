// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings.providers

import android.content.Context
import io.bk.nekodive.R
import io.bk.nekodive.data.provider.AccountProfile
import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.BuiltinProviders
import io.bk.nekodive.data.provider.HttpHeaderEntry
import io.bk.nekodive.data.provider.ProviderAuthMode
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.model.provider.CustomBody
import io.bk.nekodive.model.provider.CustomHeaders
import io.bk.nekodive.model.provider.ProviderUrls

/** Editable draft on the provider config tab; does not affect active settings until saved. */
internal data class ProviderConfigDraft(
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val systemPrompt: String,
    val isEnabled: Boolean,
    val protocol: ApiProtocol,
    val authMode: ProviderAuthMode,
    val vertexProject: String,
    val vertexLocation: String,
    val headers: List<HttpHeaderEntry>,
    val customBodyJson: String,
) {
    val isAccount: Boolean get() = authMode.isAccount

    fun toProvider(source: ProviderSetting): ProviderSetting {
        val parsedBody = (CustomBody.parse(customBodyJson) as? CustomBody.ParseResult.Valid)?.body ?: source.customBody
        val profile = AccountProfile.forAuthMode(authMode)
        return source.copy(
            name = name.trim(),
            baseUrl = profile?.baseUrl ?: baseUrl.trim(),
            protocol = profile?.protocol ?: protocol,
            authMode = authMode,
            isEnabled = isEnabled,
            systemPrompt = systemPrompt.trim(),
            vertexProject = vertexProject.trim(),
            vertexLocation = vertexLocation.trim().ifEmpty { ProviderSetting.DEFAULT_VERTEX_LOCATION },
            customHeaders = headers.filter { it.name.isNotBlank() || it.value.isNotBlank() },
            customBody = parsedBody,
        )
    }

    fun withProtocol(next: ApiProtocol, builtinId: String?): ProviderConfigDraft = copy(
        protocol = next,
        baseUrl = BuiltinProviders.switchBaseUrlForProtocol(builtinId, baseUrl, next),
    )

    /** Restores the provider's original endpoint and protocol when switching back to API key auth, or uses the official profile for account auth. */
    fun withAuthMode(mode: ProviderAuthMode, provider: ProviderSetting): ProviderConfigDraft {
        val profile = AccountProfile.forAuthMode(mode)
        if (profile != null) return copy(authMode = mode, baseUrl = profile.baseUrl, protocol = profile.protocol)
        val original = if (provider.authMode == ProviderAuthMode.API_KEY) {
            provider
        } else {
            BuiltinProviders.providerById(provider.id) ?: provider.copy(
                baseUrl = if (provider.authMode == ProviderAuthMode.XAI_GROK) "https://api.x.ai/v1" else "https://api.openai.com/v1",
                protocol = ApiProtocol.OPENAI_RESPONSES,
            )
        }
        return copy(authMode = mode, baseUrl = original.baseUrl, protocol = original.protocol)
    }

    fun validate(context: Context): String? {
        if (name.isBlank()) return context.getString(R.string.st_prov_error_name_empty)
        if (!isAccount) {
            if (!ProviderUrls.isValidHttpBaseUrl(baseUrl)) {
                return context.getString(R.string.st_prov_error_invalid_base_url)
            }
            if (protocol.isVertexAi) ProviderUrls.validateVertex(baseUrl, vertexProject, vertexLocation)?.let { return it }
        }
        CustomHeaders.validationError(headers)?.let { return it }
        return (CustomBody.parse(customBodyJson) as? CustomBody.ParseResult.Invalid)?.message
    }

    companion object {
        fun from(provider: ProviderSetting, apiKey: String) = ProviderConfigDraft(
            name = provider.name,
            baseUrl = provider.effectiveBaseUrl,
            apiKey = apiKey,
            systemPrompt = provider.systemPrompt,
            isEnabled = provider.isEnabled,
            protocol = provider.effectiveProtocol,
            authMode = provider.authMode,
            vertexProject = provider.vertexProject,
            vertexLocation = provider.vertexLocation,
            headers = provider.customHeaders,
            customBodyJson = CustomBody.format(provider.customBody),
        )

        /** Initial blank template for creating a custom provider. */
        fun blank(): ProviderSetting = ProviderSetting(
            id = "",
            name = "",
            protocol = ApiProtocol.ANTHROPIC_MESSAGES,
            baseUrl = "",
        )
    }
}
