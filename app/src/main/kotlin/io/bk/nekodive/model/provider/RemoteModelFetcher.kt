// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.provider

import android.util.Log
import io.bk.nekodive.R
import io.bk.nekodive.data.provider.AccountProfile
import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.BuiltinProviders
import io.bk.nekodive.data.provider.ModelOrigin
import io.bk.nekodive.data.provider.ModelPresets
import io.bk.nekodive.data.provider.ProviderBrands
import io.bk.nekodive.data.provider.ProviderModel
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.skydive.SkydiveModels
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.util.UUID

/** Fetches remote provider model catalogs and normalizes entries into [ProviderModel]. */
class RemoteModelFetcher internal constructor(
    private val transport: ProviderTransport,
) {
    suspend fun fetch(provider: ProviderSetting, apiKeyOverride: String? = null): List<ProviderModel> {
        val models = when (provider.accountProfile) {
            AccountProfile.OPENAI_CODEX -> fetchCodex(provider)
            AccountProfile.XAI_GROK -> fetchOpenAiStyle(provider, provider.effectiveBaseUrl, null)
            null -> when (provider.protocol) {
                ApiProtocol.OPENAI_RESPONSES,
                ApiProtocol.OPENAI_CHAT_COMPLETIONS,
                -> fetchOpenAiStyle(provider, provider.baseUrl, apiKeyOverride)
                ApiProtocol.ANTHROPIC_MESSAGES -> fetchAnthropic(provider, apiKeyOverride)
                ApiProtocol.GEMINI_GENERATE_CONTENT -> fetchGemini(provider, apiKeyOverride)
                ApiProtocol.GEMINI_VERTEX_AI ->
                    throw ProviderRequestException(
                        AppLocaleManager.stringOrFallback(
                            R.string.rt_provider_vertex_no_catalog,
                            "Vertex AI does not provide a model catalog. Add models manually on the Models tab.",
                        ),
                    )
            }
        }
        return ModelPresets.enrich(ProviderBrands.resolve(provider), models)
            .distinctBy { it.modelId.lowercase() }
    }

    /** Vertex AI does not expose a model catalog; validate project, region, and credentials via countTokens. */
    suspend fun testVertex(provider: ProviderSetting, model: ProviderModel, apiKeyOverride: String? = null): Int {
        ProviderUrls.validateVertex(provider.baseUrl, provider.vertexProject, provider.vertexLocation)
            ?.let { throw ProviderRequestException(it) }
        val body = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray { add(buildJsonObject { put("text", "ping") }) })
                        },
                    )
                },
            )
        }
        val request = Request.Builder()
            .url(ProviderUrls.vertexCountTokensUrl(provider.baseUrl, provider.vertexProject, provider.vertexLocation, model.modelId))
            .header("Accept", "application/json")
            .post(body.toRequestBody())
            .build()
        return execute(provider, ApiProtocol.GEMINI_VERTEX_AI, provider.baseUrl, request, apiKeyOverride).int("totalTokens") ?: 0
    }

    private suspend fun fetchOpenAiStyle(provider: ProviderSetting, baseUrl: String, apiKeyOverride: String?): List<ProviderModel> {
        val request = Request.Builder()
            .url(ProviderUrls.openAiModelsUrl(baseUrl))
            .header("Accept", "application/json")
            .get()
            .build()
        val root = execute(provider, ApiProtocol.OPENAI_CHAT_COMPLETIONS, baseUrl, request, apiKeyOverride)
        val data = root["data"] as? JsonArray ?: throw ProviderRequestException(
            AppLocaleManager.stringOrFallback(
                R.string.rt_provider_catalog_missing_data,
                "Provider model catalog is missing the data list",
            ),
        )
        return data.mapNotNull { it.asObject()?.toOpenAiModel() }.filter(::isChatModel)
    }

    private suspend fun fetchCodex(provider: ProviderSetting): List<ProviderModel> {
        val url = ProviderUrls.openAiModelsUrl(provider.effectiveBaseUrl).toHttpUrl().newBuilder()
            .addQueryParameter("client_version", CODEX_MODELS_CLIENT_VERSION)
            .build()
        val request = Request.Builder().url(url).header("Accept", "application/json").get().build()
        val root = execute(provider, ApiProtocol.OPENAI_RESPONSES, provider.effectiveBaseUrl, request, null)
        val entries = root["models"] as? JsonArray ?: throw ProviderRequestException(
            AppLocaleManager.stringOrFallback(
                R.string.rt_provider_catalog_invalid_chatgpt,
                "Invalid ChatGPT model catalog format",
            ),
        )
        val hiddenSlugs = ArrayList<String>()
        val fetched = entries.mapIndexedNotNull { index, element ->
            val item = element.asObject() ?: return@mapIndexedNotNull null
            val slug = item.str("slug")?.takeIf(String::isNotBlank) ?: return@mapIndexedNotNull null
            val visibility = item.str("visibility")
            if (visibility == "hide" || visibility == "none") {
                hiddenSlugs += slug
                return@mapIndexedNotNull null
            }
            val levels = (item["supported_reasoning_levels"] as? JsonArray)
                ?.mapNotNull { level -> ReasoningEffort.fromWire(level.asObject()?.str("effort")) }
                .orEmpty()
            val modalities = (item["input_modalities"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val hasUltraFast = item.supportsUltraFastTier()
            remoteModel(
                modelId = slug,
                displayName = item.str("display_name") ?: slug,
                sortOrder = item.int("priority") ?: index,
                contextWindow = item.positive("context_window") ?: item.positive("max_context_window"),
                vision = modalities?.any { it.equals("image", ignoreCase = true) } ?: true,
                reasoning = levels.any { it != ReasoningEffort.OFF },
                efforts = levels,
                canDisable = ReasoningEffort.OFF in levels,
                supportsUltraFast = hasUltraFast,
            )
        }.sortedBy(ProviderModel::sortOrder)
        Log.i(
            TAG,
            "fetchCodex raw=${entries.size} visible=${fetched.size} hidden=${hiddenSlugs.size} clientVersion=$CODEX_MODELS_CLIENT_VERSION slugs=${fetched.joinToString(",") { it.modelId }}",
        )
        return SkydiveModels.appendMissing(fetched)
    }

    private suspend fun fetchAnthropic(provider: ProviderSetting, apiKeyOverride: String?): List<ProviderModel> {
        val request = Request.Builder()
            .url(ProviderUrls.anthropicModelsUrl(provider.baseUrl))
            .header("Accept", "application/json")
            .header("anthropic-version", provider.anthropicVersion)
            .get()
            .build()
        val root = try {
            execute(provider, ApiProtocol.ANTHROPIC_MESSAGES, provider.baseUrl, request, apiKeyOverride)
        } catch (failure: ProviderRequestException) {
            val fallback = BuiltinProviders.openAiModelsFallbackBaseUrl(provider)
            if (failure.status != 404 || fallback == null) throw failure
            return fetchOpenAiStyle(provider.copy(protocol = ApiProtocol.OPENAI_CHAT_COMPLETIONS), fallback, apiKeyOverride)
        }
        val data = root["data"] as? JsonArray ?: throw ProviderRequestException(
            AppLocaleManager.stringOrFallback(
                R.string.rt_provider_catalog_missing_anthropic,
                "Anthropic model catalog is missing the data list",
            ),
        )
        return data.mapNotNull { element ->
            val item = element.asObject() ?: return@mapNotNull null
            val id = item.str("id")?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            remoteModel(
                modelId = id,
                displayName = item.str("display_name") ?: id,
                contextWindow = item.positive("max_input_tokens"),
                maxOutputTokens = item.positive("max_tokens"),
            )
        }
    }

    private suspend fun fetchGemini(provider: ProviderSetting, apiKeyOverride: String?): List<ProviderModel> {
        val request = Request.Builder()
            .url(ProviderUrls.geminiModelsUrl(provider.baseUrl))
            .header("Accept", "application/json")
            .get()
            .build()
        val root = execute(provider, ApiProtocol.GEMINI_GENERATE_CONTENT, provider.baseUrl, request, apiKeyOverride)
        val models = root["models"] as? JsonArray ?: throw ProviderRequestException(
            AppLocaleManager.stringOrFallback(
                R.string.rt_provider_catalog_missing_gemini,
                "Gemini model catalog is missing the models list",
            ),
        )
        return models.mapNotNull { element ->
            val item = element.asObject() ?: return@mapNotNull null
            val methods = (item["supportedGenerationMethods"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty()
            if ("generateContent" !in methods) return@mapNotNull null
            val id = item.str("name")?.removePrefix("models/")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val thinking = (item["thinking"] as? JsonPrimitive)?.booleanOrNull
            remoteModel(
                modelId = id,
                displayName = item.str("displayName") ?: id,
                contextWindow = item.positive("inputTokenLimit"),
                maxOutputTokens = item.positive("outputTokenLimit"),
                reasoning = thinking,
            )
        }.filter(::isChatModel)
    }

    private suspend fun execute(
        provider: ProviderSetting,
        protocol: ApiProtocol,
        baseUrl: String,
        request: Request,
        apiKeyOverride: String?,
    ): JsonObject = transport.execute(
        provider = provider,
        protocol = protocol,
        baseUrl = baseUrl,
        modelId = null,
        modelHeaders = emptyList(),
        request = request,
        apiKeyOverride = apiKeyOverride,
    ) { response -> response.readJsonObject() }

    private fun JsonObject.toOpenAiModel(): ProviderModel? {
        val id = str("id")?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val architecture = this["architecture"].asObject()
        val inputModalities = stringList("input_modalities") ?: architecture?.stringList("input_modalities")
        val outputModalities = stringList("output_modalities") ?: architecture?.stringList("output_modalities")
        if (outputModalities != null && outputModalities.none { it.equals("text", ignoreCase = true) }) return null
        val supportedParameters = stringList("supported_parameters").orEmpty()
        val reasoningMeta = this["reasoning"].asObject()
        val efforts = reasoningMeta?.stringList("supported_efforts")
            ?.mapNotNull(ReasoningEffort::fromWire)
            .orEmpty()
        val reasoning = when {
            reasoningMeta != null -> true
            "reasoning" in supportedParameters || "reasoning_effort" in supportedParameters -> true
            else -> (this["reasoning"] as? JsonPrimitive)?.booleanOrNull
        }
        return remoteModel(
            modelId = id,
            displayName = str("display_name") ?: str("name") ?: id,
            contextWindow = positive("context_window") ?: positive("context_length") ?: positive("max_context_tokens")
                ?: positive("max_input_tokens") ?: this["top_provider"].asObject()?.positive("context_length"),
            maxOutputTokens = positive("max_output_tokens") ?: positive("max_completion_tokens")
                ?: this["top_provider"].asObject()?.positive("max_completion_tokens"),
            vision = inputModalities?.any { it.equals("image", ignoreCase = true) },
            reasoning = reasoning,
            efforts = efforts,
            canDisable = ReasoningEffort.OFF in efforts,
        )
    }

    private fun remoteModel(
        modelId: String,
        displayName: String,
        sortOrder: Int = 0,
        contextWindow: Int? = null,
        maxOutputTokens: Int? = null,
        vision: Boolean? = null,
        reasoning: Boolean? = null,
        efforts: List<ReasoningEffort> = emptyList(),
        canDisable: Boolean = false,
        supportsUltraFast: Boolean = false,
    ) = ProviderModel(
        id = "remote-${UUID.randomUUID()}",
        modelId = modelId,
        displayName = displayName.trim().ifEmpty { modelId },
        sortOrder = sortOrder,
        origin = ModelOrigin.REMOTE,
        contextWindow = contextWindow,
        maxOutputTokens = maxOutputTokens,
        vision = vision,
        reasoning = reasoning,
        reasoningEfforts = efforts.filter { it != ReasoningEffort.OFF && it != ReasoningEffort.DEFAULT },
        reasoningCanDisable = canDisable,
        supportsUltraFast = supportsUltraFast,
    )

    private fun JsonObject.supportsUltraFastTier(): Boolean {
        val stringKeys = listOf("additional_speed_tiers", "service_tiers")
        if (stringKeys.any { key -> stringList(key)?.any { it.equals("ultrafast", ignoreCase = true) } == true }) {
            return true
        }
        val options = this["service_tier_options"] as? JsonArray ?: return false
        return options.any { element ->
            val obj = element.asObject() ?: return@any false
            obj.str("service_tier")?.equals("ultrafast", ignoreCase = true) == true ||
                obj.str("id")?.equals("ultrafast", ignoreCase = true) == true
        }
    }

    private fun isChatModel(model: ProviderModel): Boolean {
        val id = model.modelId.lowercase()
        return NON_CHAT_MARKERS.none { it in id }
    }

    private fun JsonObject.positive(key: String): Int? = int(key)?.takeIf { it > 0 }

    private fun JsonObject.stringList(key: String): List<String>? =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    private companion object {
        const val TAG = "RemoteModelFetcher"
        // Use a stable high semver for the catalog query so newer account models are not filtered out by an early 0.x app version.
        const val CODEX_MODELS_CLIENT_VERSION = "4.0.2"

        /** `/models` often includes speech, embedding, image, and video models that cannot participate in tool-calling turns. */
        val NON_CHAT_MARKERS = listOf(
            "asr", "whisper", "paraformer", "sensevoice",
            "tts", "speech", "voice", "cosyvoice", "sambert",
            "embedding", "rerank",
            "dall-e", "image-gen", "imagen", "flux", "stable-diffusion", "wanx",
            "video", "veo-",
            "moderation", "ocr", "music",
        )
    }
}
