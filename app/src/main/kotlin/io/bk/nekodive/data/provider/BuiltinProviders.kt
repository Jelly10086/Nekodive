// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.data.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object BuiltinProviders {
    const val OPENAI_ID = "builtin-openai"
    const val ANTHROPIC_ID = "builtin-anthropic"
    const val GEMINI_ID = "builtin-gemini"
    const val XAI_ID = "builtin-xai"
    const val DEEPSEEK_ID = "builtin-deepseek"
    const val BAILIAN_ID = "builtin-bailian"
    const val VOLCENGINE_ID = "builtin-volcengine"
    const val ZHIPU_ID = "builtin-zhipu"
    const val HUNYUAN_ID = "builtin-hunyuan"
    const val KIMI_ID = "builtin-kimi"
    const val MINIMAX_ID = "builtin-minimax"
    const val MIMO_ID = "builtin-mimo"
    const val STEPFUN_ID = "builtin-stepfun"
    const val OPENROUTER_ID = "builtin-openrouter"
    const val SILICONFLOW_ID = "builtin-siliconflow"

    private fun builtin(
        id: String,
        name: String,
        brand: ProviderBrand,
        protocol: ApiProtocol,
        baseUrl: String,
    ) = ProviderSetting(
        id = id,
        name = name,
        protocol = protocol,
        baseUrl = baseUrl,
        brand = brand,
        isBuiltIn = true,
        createdAt = 0L,
    )

    private val DEFINITIONS: List<ProviderSetting> = listOf(
        builtin(OPENAI_ID, "OpenAI", ProviderBrand.OPENAI, ApiProtocol.OPENAI_RESPONSES, "https://api.openai.com/v1"),
        builtin(ANTHROPIC_ID, "Anthropic", ProviderBrand.ANTHROPIC, ApiProtocol.ANTHROPIC_MESSAGES, "https://api.anthropic.com"),
        builtin(GEMINI_ID, "Gemini", ProviderBrand.GEMINI, ApiProtocol.GEMINI_GENERATE_CONTENT, GEMINI_DEFAULT_BASE_URL),
        builtin(XAI_ID, "xAI", ProviderBrand.XAI, ApiProtocol.OPENAI_RESPONSES, "https://api.x.ai/v1"),
        builtin(DEEPSEEK_ID, "DeepSeek", ProviderBrand.DEEPSEEK, ApiProtocol.ANTHROPIC_MESSAGES, "https://api.deepseek.com/anthropic"),
        builtin(BAILIAN_ID, "阿里百炼", ProviderBrand.BAILIAN, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://dashscope.aliyuncs.com/compatible-mode/v1"),
        builtin(VOLCENGINE_ID, "火山方舟", ProviderBrand.VOLCENGINE, ApiProtocol.OPENAI_RESPONSES, "https://ark.cn-beijing.volces.com/api/v3"),
        builtin(ZHIPU_ID, "智谱 AI", ProviderBrand.ZHIPU, ApiProtocol.OPENAI_RESPONSES, "https://open.bigmodel.cn/api/v1"),
        builtin(HUNYUAN_ID, "腾讯混元", ProviderBrand.HUNYUAN, ApiProtocol.OPENAI_RESPONSES, "https://tokenhub.tencentmaas.com/v1"),
        builtin(KIMI_ID, "Kimi", ProviderBrand.MOONSHOT, ApiProtocol.ANTHROPIC_MESSAGES, "https://api.moonshot.cn/anthropic"),
        builtin(MINIMAX_ID, "MiniMax", ProviderBrand.MINIMAX, ApiProtocol.ANTHROPIC_MESSAGES, "https://api.minimaxi.com/anthropic"),
        builtin(MIMO_ID, "MiMo", ProviderBrand.MIMO, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://api.xiaomimimo.com/v1"),
        builtin(STEPFUN_ID, "StepFun", ProviderBrand.STEPFUN, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://api.stepfun.com/v1"),
        builtin(OPENROUTER_ID, "OpenRouter", ProviderBrand.OPENROUTER, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://openrouter.ai/api/v1"),
        builtin(SILICONFLOW_ID, "硅基流动", ProviderBrand.SILICONFLOW, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://api.siliconflow.cn/v1"),
    )

    /** 内置服务商在各协议下的官方地址，用于切换协议时同步替换仍为官方默认值的 Base URL。 */
    private val PROTOCOL_BASE_URLS: Map<String, Map<ApiProtocol, String>> = mapOf(
        GEMINI_ID to mapOf(
            ApiProtocol.GEMINI_GENERATE_CONTENT to GEMINI_DEFAULT_BASE_URL,
            ApiProtocol.GEMINI_VERTEX_AI to VERTEX_DEFAULT_BASE_URL,
        ),
        DEEPSEEK_ID to mapOf(
            ApiProtocol.ANTHROPIC_MESSAGES to "https://api.deepseek.com/anthropic",
            ApiProtocol.OPENAI_RESPONSES to "https://api.deepseek.com",
            ApiProtocol.OPENAI_CHAT_COMPLETIONS to "https://api.deepseek.com",
        ),
        BAILIAN_ID to mapOf(
            ApiProtocol.ANTHROPIC_MESSAGES to "https://dashscope.aliyuncs.com/apps/anthropic",
            ApiProtocol.OPENAI_CHAT_COMPLETIONS to "https://dashscope.aliyuncs.com/compatible-mode/v1",
        ),
        ZHIPU_ID to mapOf(
            ApiProtocol.OPENAI_RESPONSES to "https://open.bigmodel.cn/api/v1",
            ApiProtocol.ANTHROPIC_MESSAGES to "https://open.bigmodel.cn/api/anthropic",
        ),
        KIMI_ID to mapOf(
            ApiProtocol.ANTHROPIC_MESSAGES to "https://api.moonshot.cn/anthropic",
            ApiProtocol.OPENAI_CHAT_COMPLETIONS to "https://api.moonshot.cn/v1",
        ),
        MINIMAX_ID to mapOf(
            ApiProtocol.ANTHROPIC_MESSAGES to "https://api.minimaxi.com/anthropic",
            ApiProtocol.OPENAI_CHAT_COMPLETIONS to "https://api.minimaxi.com/v1",
        ),
        MIMO_ID to mapOf(
            ApiProtocol.ANTHROPIC_MESSAGES to "https://api.xiaomimimo.com/anthropic",
            ApiProtocol.OPENAI_CHAT_COMPLETIONS to "https://api.xiaomimimo.com/v1",
        ),
        STEPFUN_ID to mapOf(
            ApiProtocol.ANTHROPIC_MESSAGES to "https://api.stepfun.com",
            ApiProtocol.OPENAI_CHAT_COMPLETIONS to "https://api.stepfun.com/v1",
        ),
        OPENROUTER_ID to mapOf(
            ApiProtocol.ANTHROPIC_MESSAGES to "https://openrouter.ai/api",
            ApiProtocol.OPENAI_CHAT_COMPLETIONS to "https://openrouter.ai/api/v1",
            ApiProtocol.OPENAI_RESPONSES to "https://openrouter.ai/api/v1",
        ),
        SILICONFLOW_ID to mapOf(
            ApiProtocol.ANTHROPIC_MESSAGES to "https://api.siliconflow.cn",
            ApiProtocol.OPENAI_CHAT_COMPLETIONS to "https://api.siliconflow.cn/v1",
        ),
    )

    val PROVIDERS: List<ProviderSetting> = DEFINITIONS.map { definition ->
        definition.copy(models = ModelPresets.modelsFor(definition.brand))
    }

    fun providerById(id: String): ProviderSetting? = PROVIDERS.firstOrNull { it.id == id }

    /**
     * 切换协议时仅当当前地址仍是该服务商的已知官方默认地址才替换为目标协议的官方地址，
     * 自建中转、国际站或专属地址保持不变。
     */
    fun switchBaseUrlForProtocol(
        providerId: String?,
        currentBaseUrl: String,
        target: ApiProtocol,
    ): String {
        val trimmed = currentBaseUrl.trim().trimEnd('/')
        val urls = providerId?.let(PROTOCOL_BASE_URLS::get)
            ?: if (target.isGemini) PROTOCOL_BASE_URLS.getValue(GEMINI_ID) else return currentBaseUrl
        val next = urls[target] ?: return currentBaseUrl
        val isKnownDefault = trimmed.isEmpty() || urls.values.any { it.trimEnd('/').equals(trimmed, ignoreCase = true) }
        return if (isKnownDefault) next else currentBaseUrl
    }

    /**
     * 部分厂商的 Anthropic 兼容路径只实现 `/v1/messages`，拉取模型目录时回退到同主机的 OpenAI 兼容地址。
     */
    fun openAiModelsFallbackBaseUrl(provider: ProviderSetting): String? {
        if (!provider.isBuiltIn) return null
        val urls = PROTOCOL_BASE_URLS[provider.id] ?: return null
        val official = urls[ApiProtocol.ANTHROPIC_MESSAGES]?.trimEnd('/') ?: return null
        val configured = provider.baseUrl.trim().trimEnd('/')
        if (!configured.equals(official, ignoreCase = true)) return null
        val fallback = urls[ApiProtocol.OPENAI_CHAT_COMPLETIONS] ?: urls[ApiProtocol.OPENAI_RESPONSES] ?: return null
        val configuredHost = configured.toHttpUrlOrNull()?.host ?: return null
        val fallbackHost = fallback.toHttpUrlOrNull()?.host ?: return null
        return fallback.takeIf { configuredHost.equals(fallbackHost, ignoreCase = true) }
    }
}
