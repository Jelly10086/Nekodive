// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.data.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 依据账号绑定、内置身份与服务域名识别服务商品牌。 */
object ProviderBrands {
    fun resolve(provider: ProviderSetting): ProviderBrand =
        resolveExplicit(provider) ?: when {
            provider.effectiveProtocol.isGemini -> ProviderBrand.GEMINI
            provider.effectiveProtocol.isAnthropic -> ProviderBrand.ANTHROPIC
            else -> ProviderBrand.CUSTOM
        }

    /** 不按协议推断品牌，避免第三方兼容网关套用原厂标识。 */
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
