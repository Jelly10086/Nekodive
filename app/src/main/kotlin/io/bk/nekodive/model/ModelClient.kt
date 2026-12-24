// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model

import io.bk.nekodive.R
import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.ProviderModel
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.auth.ProviderCredentials
import io.bk.nekodive.model.provider.AnthropicMessagesClient
import io.bk.nekodive.model.provider.GeminiGenerateContentClient
import io.bk.nekodive.model.provider.OpenAiChatCompletionsClient
import io.bk.nekodive.model.provider.OpenAiResponsesClient
import io.bk.nekodive.model.provider.ProtocolClient
import io.bk.nekodive.model.provider.ProviderRequestException
import io.bk.nekodive.model.provider.ProviderTransport
import io.bk.nekodive.model.provider.RemoteModelFetcher
import io.bk.nekodive.model.provider.defaultProviderHttpClient
import okhttp3.OkHttpClient

/** Model entry point: dispatches turns by protocol, tests connections, and fetches remote model catalogs. */
class ModelClient(
    val credentials: ProviderCredentials,
    val httpClient: OkHttpClient = defaultProviderHttpClient(),
) {
    internal val transport = ProviderTransport(httpClient, credentials)
    private val responsesClient = OpenAiResponsesClient(transport)
    private val chatClient = OpenAiChatCompletionsClient(transport)
    private val anthropicClient = AnthropicMessagesClient(transport)
    private val geminiClient = GeminiGenerateContentClient(transport)
    val modelFetcher = RemoteModelFetcher(transport)

    suspend fun runTurn(
        request: ModelTurnRequest,
        onTextDelta: (String) -> Unit = {},
    ): ModelTurnResult {
        val provider = request.target.provider
        if (!credentials.hasCredential(provider)) {
            throw ProviderRequestException(
                if (provider.authMode.isAccount) {
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_model_err_sign_in_required,
                        "Please sign in to your %1\$s account first",
                        provider.name,
                    )
                } else {
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_model_err_api_key_required,
                        "Please enter an API key for %1\$s first",
                        provider.name,
                    )
                },
            )
        }
        val systemPrompt = listOfNotNull(
            request.systemPrompt.takeIf(String::isNotBlank),
            provider.systemPrompt.takeIf { request.includeProviderSystemPrompt && it.isNotBlank() },
        ).joinToString("\n\n")
        return clientFor(request.target.protocol).runTurn(request, systemPrompt, onTextDelta)
    }

    suspend fun fetchModels(provider: ProviderSetting): List<ProviderModel> = modelFetcher.fetch(provider)

    /**
     * Returns a user-facing connection test summary, or throws [ProviderRequestException] on failure.
     * [apiKeyOverride] tests an unsaved draft API key.
     */
    suspend fun testConnection(provider: ProviderSetting, apiKeyOverride: String? = null): String {
        if (provider.effectiveProtocol == ApiProtocol.GEMINI_VERTEX_AI) {
            val model = provider.firstEnabledModel()
                ?: throw ProviderRequestException(
                    AppLocaleManager.stringOrFallback(
                        R.string.rt_model_err_vertex_add_model,
                        "Please add at least one Vertex AI model on the Models tab first",
                    ),
                )
            modelFetcher.testVertex(provider, model, apiKeyOverride)
            return AppLocaleManager.stringOrFallback(
                R.string.rt_model_test_vertex_ok,
                "Connected; %1\$s is available",
                model.modelId,
            )
        }
        val models = modelFetcher.fetch(provider, apiKeyOverride)
        return AppLocaleManager.stringOrFallback(
            R.string.rt_model_test_models_ok,
            "Connected; fetched %1\$d models",
            models.size,
        )
    }

    private fun clientFor(protocol: ApiProtocol): ProtocolClient = when (protocol) {
        ApiProtocol.OPENAI_RESPONSES -> responsesClient
        ApiProtocol.OPENAI_CHAT_COMPLETIONS -> chatClient
        ApiProtocol.ANTHROPIC_MESSAGES -> anthropicClient
        ApiProtocol.GEMINI_GENERATE_CONTENT,
        ApiProtocol.GEMINI_VERTEX_AI,
        -> geminiClient
    }
}
