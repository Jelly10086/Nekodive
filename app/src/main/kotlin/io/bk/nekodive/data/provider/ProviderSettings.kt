// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data.provider

import android.content.Context
import io.bk.nekodive.R
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.skydive.SkydiveModels
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Wire protocol used for model requests, decoupled from provider brand and auth mode. */
@Serializable
enum class ApiProtocol(
    val displayName: String,
    val listLabel: String,
    val shortLabel: String,
    val placeholderBaseUrl: String,
    private val defaultSummary: String,
    private val summaryResId: Int? = null,
) {
    ANTHROPIC_MESSAGES(
        displayName = "Anthropic Messages",
        listLabel = "Anthropic Messages",
        shortLabel = "Messages",
        placeholderBaseUrl = "https://api.example.com",
        defaultSummary = "POST /v1/messages",
    ),
    OPENAI_RESPONSES(
        displayName = "OpenAI Responses",
        listLabel = "OpenAI Responses",
        shortLabel = "Responses",
        placeholderBaseUrl = "https://api.example.com/v1",
        defaultSummary = "POST /responses",
    ),
    OPENAI_CHAT_COMPLETIONS(
        displayName = "OpenAI Chat Completions",
        listLabel = "OpenAI Chat",
        shortLabel = "Chat",
        placeholderBaseUrl = "https://api.example.com/v1",
        defaultSummary = "POST /chat/completions",
    ),
    GEMINI_GENERATE_CONTENT(
        displayName = "Gemini GenerateContent",
        listLabel = "Gemini",
        shortLabel = "Gemini",
        placeholderBaseUrl = GEMINI_DEFAULT_BASE_URL,
        defaultSummary = "Google AI Studio API",
        summaryResId = R.string.protocol_summary_gemini_ai_studio,
    ),
    GEMINI_VERTEX_AI(
        displayName = "Google Cloud Vertex AI",
        listLabel = "Vertex AI",
        shortLabel = "Vertex AI",
        placeholderBaseUrl = VERTEX_DEFAULT_BASE_URL,
        defaultSummary = "Vertex AI Express Mode",
        summaryResId = R.string.protocol_summary_vertex_express,
    ),
    ;

    val summary: String
        get() = summaryResId?.let { AppLocaleManager.stringOrFallback(it, defaultSummary) } ?: defaultSummary

    fun localizedSummary(context: Context): String =
        summaryResId?.let { AppLocaleManager.string(context, it) } ?: defaultSummary

    val isOpenAi: Boolean get() = this == OPENAI_RESPONSES || this == OPENAI_CHAT_COMPLETIONS
    val isAnthropic: Boolean get() = this == ANTHROPIC_MESSAGES
    val isGemini: Boolean get() = this == GEMINI_GENERATE_CONTENT || this == GEMINI_VERTEX_AI
    val isVertexAi: Boolean get() = this == GEMINI_VERTEX_AI

    companion object {
        val UNIVERSAL: List<ApiProtocol> = listOf(ANTHROPIC_MESSAGES, OPENAI_RESPONSES, OPENAI_CHAT_COMPLETIONS)
        val GEMINI: List<ApiProtocol> = listOf(GEMINI_GENERATE_CONTENT, GEMINI_VERTEX_AI)

        /** Stateless protocols allowed as per-model overrides; Vertex AI requires project/location config. */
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
        /** Explicit effort levels selectable in the model editor. */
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
    private val defaultLabel: String,
    private val labelResId: Int? = null,
) {
    STANDARD(null, "Standard", R.string.speed_tier_standard),
    FAST("priority", "Fast"),
    ULTRA_FAST("ultrafast", "UltraFast"),
    ;

    val label: String
        get() = labelResId?.let { AppLocaleManager.stringOrFallback(it, defaultLabel) } ?: defaultLabel

    fun localizedLabel(context: Context): String =
        labelResId?.let { AppLocaleManager.string(context, it) } ?: defaultLabel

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
 * A single model under a provider.
 *
 * Fields ending with `Override` store user-defined overrides that take precedence over
 * auto-detected metadata during remote catalog synchronization.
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

    /** Allows attaching screenshots unless vision support is explicitly disabled. */
    val supportsVision: Boolean get() = visionOverride ?: vision ?: true

    val supportsReasoning: Boolean get() = reasoningOverride ?: reasoning ?: false

    /** Effort options exposed by the reasoning picker; empty when reasoning is unsupported. */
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

    /** Downgrades a requested effort to the nearest level supported by this model. */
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

    /** Subscription account connections pin their official endpoint and protocol. */
    val effectiveProtocol: ApiProtocol get() = accountProfile?.protocol ?: protocol

    val effectiveBaseUrl: String get() = accountProfile?.baseUrl ?: baseUrl.trim()

    fun displayName(context: Context): String = BuiltinProviders.localizedName(this, context)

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

/** Fixed official endpoints for subscription account sign-in connections. */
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

/** Account sign-in mode supported by this connection; only official OpenAI and xAI connections support it. */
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

/** Resolved request target where both provider and model are enabled. */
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
