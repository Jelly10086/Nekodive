// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Resolves a provider's brand from account binding, built-in identity, or endpoint host. */
object ProviderBrands {
    fun resolve(provider: ProviderSetting): ProviderBrand =
        resolveExplicit(provider) ?: when {
            provider.effectiveProtocol.isGemini -> ProviderBrand.GEMINI
            provider.effectiveProtocol.isAnthropic -> ProviderBrand.ANTHROPIC
            else -> ProviderBrand.CUSTOM
        }

    /** Avoids inferring brand from wire protocol so third-party gateways keep generic branding. */
    fun resolveExplicit(provider: ProviderSetting): ProviderBrand? {
        provider.accountProfile?.let { return it.brand }
        if (provider.isBuiltIn && provider.brand != ProviderBrand.CUSTOM) return provider.brand
        return fromBaseUrl(provider.baseUrl)
    }

    fun fromBaseUrl(baseUrl: String?): ProviderBrand? {
        val host = baseUrl?.trim()?.toHttpUrlOrNull()?.host?.lowercase() ?: return null
        return when {
            host == "api.openai.com" -> ProviderBrand.OPENAI
            host == "api.x.ai" || host == "cli-chat-proxy.grok.com" -> ProviderBrand.XAI
            host == "api.anthropic.com" -> ProviderBrand.ANTHROPIC
            host == "generativelanguage.googleapis.com" ||
                host == "aiplatform.googleapis.com" ||
                host.endsWith("-aiplatform.googleapis.com") -> ProviderBrand.GEMINI
            host == "api.deepseek.com" -> ProviderBrand.DEEPSEEK
            host.startsWith("ark.") && host.endsWith(".volces.com") -> ProviderBrand.VOLCENGINE
            host == "open.bigmodel.cn" || host == "api.z.ai" -> ProviderBrand.ZHIPU
            host == "tokenhub.tencentmaas.com" ||
                host == "tokenhub-intl.tencentmaas.com" ||
                host == "api.hunyuan.cloud.tencent.com" -> ProviderBrand.HUNYUAN
            host == "api.moonshot.cn" || host == "api.moonshot.ai" ||
                host == "api.kimi.com" || host == "api.kimi.ai" -> ProviderBrand.MOONSHOT
            host == "api.xiaomimimo.com" -> ProviderBrand.MIMO
            host == "api.minimax.io" || host == "api.minimax.cn" || host == "api.minimaxi.com" -> ProviderBrand.MINIMAX
            host == "api.stepfun.com" -> ProviderBrand.STEPFUN
            host == "dashscope.aliyuncs.com" || host.endsWith(".maas.aliyuncs.com") -> ProviderBrand.BAILIAN
            host == "api.siliconflow.cn" -> ProviderBrand.SILICONFLOW
            host == "openrouter.ai" -> ProviderBrand.OPENROUTER
            host == "api.mistral.ai" -> ProviderBrand.MISTRAL
            else -> null
        }
    }
}
