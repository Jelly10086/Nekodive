// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.data.provider

import io.bk.nekodive.model.skydive.SkydiveModels
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** 模型请求使用的线协议，与服务商品牌及认证方式解耦。 */
@Serializable
enum class ApiProtocol(
    val displayName: String,
    val listLabel: String,
    val shortLabel: String,
    val placeholderBaseUrl: String,
    val summary: String,
) {
    ANTHROPIC_MESSAGES(
        displayName = "Anthropic Messages",
        listLabel = "Anthropic Messages",
        shortLabel = "Messages",
        placeholderBaseUrl = "https://api.example.com",
        summary = "POST /v1/messages",
    ),
    OPENAI_RESPONSES(
        displayName = "OpenAI Responses",
        listLabel = "OpenAI Responses",
        shortLabel = "Responses",
        placeholderBaseUrl = "https://api.example.com/v1",
        summary = "POST /responses",
    ),
    OPENAI_CHAT_COMPLETIONS(
        displayName = "OpenAI Chat Completions",
        listLabel = "OpenAI Chat",
        shortLabel = "Chat",
        placeholderBaseUrl = "https://api.example.com/v1",
        summary = "POST /chat/completions",
    ),
    GEMINI_GENERATE_CONTENT(
        displayName = "Gemini GenerateContent",
        listLabel = "Gemini",
        shortLabel = "Gemini",
        placeholderBaseUrl = GEMINI_DEFAULT_BASE_URL,
        summary = "Google AI Studio 接口",
    ),
    GEMINI_VERTEX_AI(
        displayName = "Google Cloud Vertex AI",
        listLabel = "Vertex AI",
        shortLabel = "Vertex AI",
        placeholderBaseUrl = VERTEX_DEFAULT_BASE_URL,
        summary = "Vertex AI 快速模式",
    ),
    ;

    val isOpenAi: Boolean get() = this == OPENAI_RESPONSES || this == OPENAI_CHAT_COMPLETIONS
    val isAnthropic: Boolean get() = this == ANTHROPIC_MESSAGES
    val isGemini: Boolean get() = this == GEMINI_GENERATE_CONTENT || this == GEMINI_VERTEX_AI
    val isVertexAi: Boolean get() = this == GEMINI_VERTEX_AI

    companion object {
        val UNIVERSAL: List<ApiProtocol> = listOf(ANTHROPIC_MESSAGES, OPENAI_RESPONSES, OPENAI_CHAT_COMPLETIONS)
        val GEMINI: List<ApiProtocol> = listOf(GEMINI_GENERATE_CONTENT, GEMINI_VERTEX_AI)

        /** 单个模型可覆写的无状态协议，Vertex AI 依赖项目与区域配置，不开放单模型覆写。 */
        val MODEL_OVERRIDABLE: List<ApiProtocol> = UNIVERSAL + GEMINI_GENERATE_CONTENT
    }
}

@Serializable
enum class ProviderAuthMode {
    API_KEY,
    OPENAI_CHATGPT,
    XAI_GROK,
    ;

    val isAccount: Boolean get() = this != API_KEY
}

@Serializable
enum class ProviderBrand {
    CUSTOM,
    OPENAI,
    XAI,
    ANTHROPIC,
    GEMINI,
    BAILIAN,
    DEEPSEEK,
    VOLCENGINE,
    ZHIPU,
    HUNYUAN,
    MOONSHOT,
    MIMO,
    MINIMAX,
    STEPFUN,
    SILICONFLOW,
    OPENROUTER,
    MISTRAL,
}

@Serializable
enum class ReasoningEffort(
    val wireValue: String,
    val label: String,
    val rank: Int,
) {
    OFF("off", "Off", 0),
    DEFAULT("default", "Default", 1),
    MINIMAL("minimal", "Minimal", 2),
    LOW("low", "Low", 3),
    MEDIUM("medium", "Medium", 4),
    HIGH("high", "High", 5),
    XHIGH("xhigh", "XHigh", 6),
    MAX("max", "Max", 7),
    ;

    companion object {
        /** 可在模型编辑页勾选的显式档位。 */
        val CONFIGURABLE: List<ReasoningEffort> = listOf(MINIMAL, LOW, MEDIUM, HIGH, XHIGH, MAX)

        fun fromWire(value: String?): ReasoningEffort? {
            val normalized = value?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireValue == normalized } ?: when (normalized) {
                "none" -> OFF
                "x-high", "extra_high", "extra-high" -> XHIGH
                else -> null
            }
        }
    }
}

@Serializable
enum class SpeedTier(
    val wireValue: String?,
    val label: String,
) {
    STANDARD(null, "标准"),
    FAST("priority", "Fast"),
    ULTRA_FAST("ultrafast", "UltraFast"),
    ;

    fun next(supportsUltraFast: Boolean): SpeedTier = when (this) {
        STANDARD -> FAST
        FAST -> if (supportsUltraFast) ULTRA_FAST else STANDARD
        ULTRA_FAST -> STANDARD
    }
}

@Serializable
data class HttpHeaderEntry(
    val name: String,
    val value: String,
)

@Serializable
enum class ModelOrigin {
    PRESET,
    REMOTE,
    MANUAL,
}

/**
 * 服务商下的单个模型。
 *
 * 带 `Override` 后缀的字段为用户手动覆写值，远端同步只更新自动探测的字段，覆写值始终优先。
 */
@Serializable
data class ProviderModel(
    val id: String,
    val modelId: String,
    val displayName: String,
    val isEnabled: Boolean = true,
    val sortOrder: Int = 0,
    val origin: ModelOrigin = ModelOrigin.MANUAL,
    val contextWindow: Int? = null,
    val contextWindowOverride: Int? = null,
    val maxOutputTokens: Int? = null,
    val maxOutputTokensOverride: Int? = null,
    val vision: Boolean? = null,
    val visionOverride: Boolean? = null,
    val reasoning: Boolean? = null,
    val reasoningEfforts: List<ReasoningEffort> = emptyList(),
    val reasoningCanDisable: Boolean = false,
    val supportsUltraFast: Boolean = false,
    val reasoningOverride: Boolean? = null,
    val reasoningEffortsOverride: List<ReasoningEffort>? = null,
    val protocolOverride: ApiProtocol? = null,
    val baseUrlOverride: String? = null,
    val customHeaders: List<HttpHeaderEntry> = emptyList(),
    val customBody: JsonObject = JsonObject(emptyMap()),
    val createdAt: Long = System.currentTimeMillis(),
) {
    val effectiveContextWindow: Int? get() = contextWindowOverride ?: contextWindow
    val effectiveMaxOutputTokens: Int? get() = maxOutputTokensOverride ?: maxOutputTokens

    /** 未知视觉能力时默认允许附带截图，只有明确声明不支持时才降级为纯文本。 */
    val supportsVision: Boolean get() = visionOverride ?: vision ?: true

    val supportsReasoning: Boolean get() = reasoningOverride ?: reasoning ?: false

    /** 推理强度选择器可用的档位；不支持推理时返回空列表。 */
    val selectableEfforts: List<ReasoningEffort>
        get() {
            if (!supportsReasoning) return emptyList()
            val explicit = (reasoningEffortsOverride ?: reasoningEfforts)
                .filter { it != ReasoningEffort.OFF && it != ReasoningEffort.DEFAULT }
                .distinct()
                .sortedBy(ReasoningEffort::rank)
            return buildList {
                if (reasoningCanDisable || ReasoningEffort.OFF in (reasoningEffortsOverride ?: reasoningEfforts)) {
                    add(ReasoningEffort.OFF)
                }
                add(ReasoningEffort.DEFAULT)
                addAll(explicit)
            }
        }

    /** 将请求的档位就近降级为模型实际支持的档位。 */
    fun normalizeEffort(requested: ReasoningEffort): ReasoningEffort {
        val selectable = selectableEfforts
        if (selectable.isEmpty()) return ReasoningEffort.DEFAULT
        if (requested in selectable) return requested
        if (requested == ReasoningEffort.OFF) return ReasoningEffort.DEFAULT
        return selectable
            .filter { it != ReasoningEffort.OFF && it.rank <= requested.rank }
            .maxByOrNull(ReasoningEffort::rank)
            ?: ReasoningEffort.DEFAULT
    }

    val normalizedBaseUrlOverride: String? get() = baseUrlOverride?.trim()?.takeIf(String::isNotEmpty)
}

@Serializable
data class ProviderSetting(
    val id: String,
    val name: String,
    val protocol: ApiProtocol,
    val baseUrl: String,
    val brand: ProviderBrand = ProviderBrand.CUSTOM,
    val authMode: ProviderAuthMode = ProviderAuthMode.API_KEY,
    val isEnabled: Boolean = true,
    val isBuiltIn: Boolean = false,
    val systemPrompt: String = "",
    val models: List<ProviderModel> = emptyList(),
    val customHeaders: List<HttpHeaderEntry> = emptyList(),
    val customBody: JsonObject = JsonObject(emptyMap()),
    val anthropicVersion: String = DEFAULT_ANTHROPIC_VERSION,
    val vertexProject: String = "",
    val vertexLocation: String = DEFAULT_VERTEX_LOCATION,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val accountProfile: AccountProfile? get() = AccountProfile.forAuthMode(authMode)

    /** 订阅账号连接绑定官方服务地址与协议，用户配置不能改变其发送目标。 */
    val effectiveProtocol: ApiProtocol get() = accountProfile?.protocol ?: protocol

    val effectiveBaseUrl: String get() = accountProfile?.baseUrl ?: baseUrl.trim()

    val supportsModelProtocolOverride: Boolean
        get() = accountProfile == null &&
            !(isBuiltIn && id == BuiltinProviders.GEMINI_ID) &&
            effectiveProtocol in ApiProtocol.MODEL_OVERRIDABLE

    fun protocolFor(model: ProviderModel): ApiProtocol {
        if (!supportsModelProtocolOverride) return effectiveProtocol
        return model.protocolOverride?.takeIf { it in ApiProtocol.MODEL_OVERRIDABLE } ?: effectiveProtocol
    }

    fun baseUrlFor(model: ProviderModel): String {
        accountProfile?.let { return it.baseUrl }
        if (!supportsModelProtocolOverride) return baseUrl.trim()
        return model.normalizedBaseUrlOverride ?: baseUrl.trim()
    }

    val hasModelProtocolOverrides: Boolean
        get() = supportsModelProtocolOverride && models.any { model ->
            (model.protocolOverride != null && model.protocolOverride != effectiveProtocol) ||
                (model.normalizedBaseUrlOverride != null && model.normalizedBaseUrlOverride != baseUrl.trim())
        }

    fun allowedProtocols(isNew: Boolean): List<ApiProtocol> = when {
        isNew || !isBuiltIn -> ApiProtocol.entries
        id == BuiltinProviders.GEMINI_ID -> ApiProtocol.GEMINI
        else -> ApiProtocol.UNIVERSAL
    }

    fun enabledModel(modelEntryId: String?): ProviderModel? =
        models.firstOrNull { it.id == modelEntryId && it.isEnabled }

    fun firstEnabledModel(): ProviderModel? =
        models.filter(ProviderModel::isEnabled).minByOrNull(ProviderModel::sortOrder)

    companion object {
        const val DEFAULT_ANTHROPIC_VERSION = "2023-06-01"
        const val DEFAULT_VERTEX_LOCATION = "global"
    }
}

/** 订阅账号连接的固定服务端点。 */
enum class AccountProfile(
    val authMode: ProviderAuthMode,
    val baseUrl: String,
    val protocol: ApiProtocol,
    val brand: ProviderBrand,
    val label: String,
) {
    OPENAI_CODEX(
        authMode = ProviderAuthMode.OPENAI_CHATGPT,
        baseUrl = "https://chatgpt.com/backend-api/codex",
        protocol = ApiProtocol.OPENAI_RESPONSES,
        brand = ProviderBrand.OPENAI,
        label = "ChatGPT",
    ),
    XAI_GROK(
        authMode = ProviderAuthMode.XAI_GROK,
        baseUrl = "https://cli-chat-proxy.grok.com/v1",
        protocol = ApiProtocol.OPENAI_RESPONSES,
        brand = ProviderBrand.XAI,
        label = "Grok",
    ),
    ;

    companion object {
        fun forAuthMode(mode: ProviderAuthMode): AccountProfile? = entries.firstOrNull { it.authMode == mode }
    }
}

/** 当前连接可切换到的账号登录方式；只有 OpenAI 与 xAI 的官方连接提供账号登录。 */
fun ProviderSetting.availableAccountMode(): ProviderAuthMode? {
    if (authMode.isAccount) return authMode
    if (isBuiltIn) {
        return when (id) {
            BuiltinProviders.OPENAI_ID -> ProviderAuthMode.OPENAI_CHATGPT
            BuiltinProviders.XAI_ID -> ProviderAuthMode.XAI_GROK
            else -> null
        }
    }
    if (!protocol.isOpenAi) return null
    return when (ProviderBrands.resolveExplicit(this)) {
        ProviderBrand.OPENAI -> ProviderAuthMode.OPENAI_CHATGPT
        ProviderBrand.XAI -> ProviderAuthMode.XAI_GROK
        else -> null
    }
}

/** 解析后的请求目标，服务商与模型均已启用。 */
data class ProviderModelTarget(
    val provider: ProviderSetting,
    val model: ProviderModel,
) {
    val protocol: ApiProtocol get() = provider.protocolFor(model)
    val baseUrl: String get() = provider.baseUrlFor(model)
    val isSkydiveModel: Boolean
        get() = provider.accountProfile == AccountProfile.OPENAI_CODEX &&
            SkydiveModels.isSkydiveModelId(model.modelId)
    val isOpenAiModel: Boolean
        get() = provider.brand == ProviderBrand.OPENAI ||
            provider.accountProfile == AccountProfile.OPENAI_CODEX ||
            provider.id == BuiltinProviders.OPENAI_ID ||
            model.modelId.lowercase().let { it.startsWith("gpt-") || it.startsWith("openai/") }
}

const val GEMINI_DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
const val VERTEX_DEFAULT_BASE_URL = "https://aiplatform.googleapis.com/v1beta1"
