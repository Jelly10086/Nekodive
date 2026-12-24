// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data.provider

import android.content.Context
import io.bk.nekodive.R
import io.bk.nekodive.i18n.AppLocaleManager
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
        builtin(BAILIAN_ID, "Alibaba Bailian", ProviderBrand.BAILIAN, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://dashscope.aliyuncs.com/compatible-mode/v1"),
        builtin(VOLCENGINE_ID, "Volcengine Ark", ProviderBrand.VOLCENGINE, ApiProtocol.OPENAI_RESPONSES, "https://ark.cn-beijing.volces.com/api/v3"),
        builtin(ZHIPU_ID, "Zhipu AI", ProviderBrand.ZHIPU, ApiProtocol.OPENAI_RESPONSES, "https://open.bigmodel.cn/api/v1"),
        builtin(HUNYUAN_ID, "Tencent Hunyuan", ProviderBrand.HUNYUAN, ApiProtocol.OPENAI_RESPONSES, "https://tokenhub.tencentmaas.com/v1"),
        builtin(KIMI_ID, "Kimi", ProviderBrand.MOONSHOT, ApiProtocol.ANTHROPIC_MESSAGES, "https://api.moonshot.cn/anthropic"),
        builtin(MINIMAX_ID, "MiniMax", ProviderBrand.MINIMAX, ApiProtocol.ANTHROPIC_MESSAGES, "https://api.minimaxi.com/anthropic"),
        builtin(MIMO_ID, "MiMo", ProviderBrand.MIMO, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://api.xiaomimimo.com/v1"),
        builtin(STEPFUN_ID, "StepFun", ProviderBrand.STEPFUN, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://api.stepfun.com/v1"),
        builtin(OPENROUTER_ID, "OpenRouter", ProviderBrand.OPENROUTER, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://openrouter.ai/api/v1"),
        builtin(SILICONFLOW_ID, "SiliconFlow", ProviderBrand.SILICONFLOW, ApiProtocol.OPENAI_CHAT_COMPLETIONS, "https://api.siliconflow.cn/v1"),
    )

    private val LOCALIZED_NAME_RES: Map<String, Int> = mapOf(
        BAILIAN_ID to R.string.provider_name_bailian,
        VOLCENGINE_ID to R.string.provider_name_volcengine,
        ZHIPU_ID to R.string.provider_name_zhipu,
        HUNYUAN_ID to R.string.provider_name_hunyuan,
        SILICONFLOW_ID to R.string.provider_name_siliconflow,
    )

    /** Known default names (English and legacy Chinese) treated as unedited built-in labels. */
    private val KNOWN_DEFAULT_NAMES: Map<String, Set<String>> = mapOf(
        BAILIAN_ID to setOf("Alibaba Bailian", "\u963f\u91cc\u767e\u70bc"),
        VOLCENGINE_ID to setOf("Volcengine Ark", "\u706b\u5c71\u65b9\u821f"),
        ZHIPU_ID to setOf("Zhipu AI", "\u667a\u8c31 AI"),
        HUNYUAN_ID to setOf("Tencent Hunyuan", "\u817e\u8baf\u6df7\u5143"),
        SILICONFLOW_ID to setOf("SiliconFlow", "\u7845\u57fa\u6d41\u52a8"),
    )

    /** Official protocol base URLs for built-in providers, used to swap unmodified defaults on protocol change. */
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

    /** Returns the localized display name for unmodified built-in providers, preserving user-renamed titles. */
    fun localizedName(provider: ProviderSetting, context: Context): String {
        if (!provider.isBuiltIn) return provider.name
        val resId = LOCALIZED_NAME_RES[provider.id] ?: return provider.name
        val trimmed = provider.name.trim()
        val defaults = KNOWN_DEFAULT_NAMES[provider.id].orEmpty()
        return if (trimmed.isEmpty() || trimmed in defaults) {
            AppLocaleManager.string(context, resId)
        } else {
            provider.name
        }
    }

    /**
     * Replaces the base URL with the target protocol's official endpoint only when the current URL
     * is still empty or matches a known official default for this provider. Custom relays and
     * dedicated endpoints are preserved untouched.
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
     * Some vendors only expose `/v1/messages` on their Anthropic-compatible endpoint; fall back to
     * their same-host OpenAI-compatible base URL when listing remote models.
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
