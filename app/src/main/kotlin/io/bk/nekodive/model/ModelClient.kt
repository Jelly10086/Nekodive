// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model

import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.ProviderModel
import io.bk.nekodive.data.provider.ProviderSetting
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

/** 模型调用入口：按协议分发对话请求，并提供连接测试与远端模型目录。 */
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
                if (provider.authMode.isAccount) "请先登录 ${provider.name} 账号" else "请先为 ${provider.name} 填写 API Key",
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
     * 返回面向用户的测试结果描述，失败时抛出 [ProviderRequestException]。
     * [apiKeyOverride] 用于测试尚未保存的草稿 API Key。
     */
    suspend fun testConnection(provider: ProviderSetting, apiKeyOverride: String? = null): String {
        if (provider.effectiveProtocol == ApiProtocol.GEMINI_VERTEX_AI) {
            val model = provider.firstEnabledModel()
                ?: throw ProviderRequestException("请先在模型页添加至少一个 Vertex AI 模型")
            modelFetcher.testVertex(provider, model, apiKeyOverride)
            return "连接成功，${model.modelId} 可用"
        }
        val models = modelFetcher.fetch(provider, apiKeyOverride)
        return "连接成功，获取到 ${models.size} 个模型"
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
