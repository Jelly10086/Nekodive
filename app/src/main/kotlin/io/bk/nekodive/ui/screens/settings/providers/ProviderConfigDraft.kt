// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.screens.settings.providers

import io.bk.nekodive.data.provider.AccountProfile
import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.BuiltinProviders
import io.bk.nekodive.data.provider.HttpHeaderEntry
import io.bk.nekodive.data.provider.ProviderAuthMode
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.model.provider.CustomBody
import io.bk.nekodive.model.provider.CustomHeaders
import io.bk.nekodive.model.provider.ProviderUrls

/** 配置页的可编辑草稿；保存前不会影响已生效的服务商配置。 */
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

    /** 切回 API Key 时恢复该服务商原本的地址与协议，账号登录则使用绑定的官方地址。 */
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

    fun validate(): String? {
        if (name.isBlank()) return "名称不能为空"
        if (!isAccount) {
            if (!ProviderUrls.isValidHttpBaseUrl(baseUrl)) return "Base URL 必须是有效的 HTTP(S) 地址"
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

        /** 新建自定义服务商的初始草稿。 */
        fun blank(): ProviderSetting = ProviderSetting(
            id = "",
            name = "",
            protocol = ApiProtocol.ANTHROPIC_MESSAGES,
            baseUrl = "",
        )
    }
}
