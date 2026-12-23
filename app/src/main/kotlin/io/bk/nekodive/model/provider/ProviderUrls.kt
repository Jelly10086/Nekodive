// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.model.provider

import io.bk.nekodive.data.provider.ApiProtocol
import io.bk.nekodive.data.provider.VERTEX_DEFAULT_BASE_URL
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ProviderUrls {
    private val vertexScopedPath = Regex("/projects/[^/]+/locations/[^/]+", RegexOption.IGNORE_CASE)
    private val vertexLocationPattern = Regex("[a-z0-9-]{1,64}")
    private val vertexProjectPattern = Regex("[A-Za-z0-9_-]{1,128}")

    fun normalize(baseUrl: String): String = baseUrl.trim().trimEnd('/')

    fun isValidHttpBaseUrl(baseUrl: String): Boolean {
        val url = normalize(baseUrl).toHttpUrlOrNull() ?: return false
        return url.scheme == "https" || url.scheme == "http"
    }

    fun hostOf(baseUrl: String): String? = normalize(baseUrl).toHttpUrlOrNull()?.host?.lowercase()

    fun isOfficialAnthropic(baseUrl: String): Boolean = hostOf(baseUrl) == "api.anthropic.com"

    fun openAiResponsesUrl(baseUrl: String) = "${normalize(baseUrl)}/responses"

    fun openAiChatCompletionsUrl(baseUrl: String) = "${normalize(baseUrl)}/chat/completions"

    fun openAiModelsUrl(baseUrl: String) = "${normalize(baseUrl)}/models"

    /** Anthropic 根地址自动补 `/v1`，已以 `/v1` 结尾时直接追加端点。 */
    fun anthropicMessagesUrl(baseUrl: String) = appendAnthropicPath(baseUrl, "messages")

    fun anthropicModelsUrl(baseUrl: String) = appendAnthropicPath(baseUrl, "models")

    fun geminiStreamUrl(baseUrl: String, model: String) =
        "${geminiVersionBase(baseUrl)}/models/${model.removePrefix("models/")}:streamGenerateContent?alt=sse"

    fun geminiModelsUrl(baseUrl: String) = "${geminiVersionBase(baseUrl)}/models?pageSize=1000"

    fun vertexStreamUrl(baseUrl: String, project: String, location: String, model: String) =
        "${vertexModelBase(baseUrl, project, location, model)}:streamGenerateContent?alt=sse"

    fun vertexCountTokensUrl(baseUrl: String, project: String, location: String, model: String) =
        "${vertexModelBase(baseUrl, project, location, model)}:countTokens"

    fun validateVertex(baseUrl: String, project: String, location: String): String? {
        val url = normalize(baseUrl.ifBlank { VERTEX_DEFAULT_BASE_URL }).toHttpUrlOrNull()
            ?: return "Base URL 必须是有效的 HTTP(S) 地址"
        if (url.scheme != "https" && url.host != "127.0.0.1" && url.host != "localhost") {
            return "Vertex AI 接口必须使用 HTTPS"
        }
        if (vertexScopedPath.containsMatchIn(url.encodedPath)) return null
        if (!vertexProjectPattern.matches(project.trim())) return "请填写有效的 Vertex AI 项目 ID"
        if (!vertexLocationPattern.matches(location.trim())) return "请填写有效的 Vertex AI 区域"
        return null
    }

    /** 配置页展示的推理端点预览。 */
    fun previewInferenceUrl(
        protocol: ApiProtocol,
        baseUrl: String,
        model: String = "{model}",
        vertexProject: String = "",
        vertexLocation: String = "",
    ): String? {
        if (!isValidHttpBaseUrl(baseUrl)) return null
        return when (protocol) {
            ApiProtocol.OPENAI_RESPONSES -> openAiResponsesUrl(baseUrl)
            ApiProtocol.OPENAI_CHAT_COMPLETIONS -> openAiChatCompletionsUrl(baseUrl)
            ApiProtocol.ANTHROPIC_MESSAGES -> anthropicMessagesUrl(baseUrl)
            ApiProtocol.GEMINI_GENERATE_CONTENT -> geminiStreamUrl(baseUrl, model).substringBefore('?')
            ApiProtocol.GEMINI_VERTEX_AI -> vertexStreamUrl(
                baseUrl,
                vertexProject.ifBlank { "{project}" },
                vertexLocation.ifBlank { "global" },
                model,
            ).substringBefore('?')
        }
    }

    private fun appendAnthropicPath(baseUrl: String, endpoint: String): String {
        val normalized = normalize(baseUrl)
        val path = normalized.toHttpUrlOrNull()?.encodedPath.orEmpty().trimEnd('/')
        return if (path.endsWith("/v1", ignoreCase = true)) "$normalized/$endpoint" else "$normalized/v1/$endpoint"
    }

    private fun geminiVersionBase(baseUrl: String): String {
        val normalized = normalize(baseUrl)
        val path = normalized.toHttpUrlOrNull()?.encodedPath.orEmpty().trimEnd('/')
        return if (path.isEmpty()) "$normalized/v1beta" else normalized
    }

    private fun vertexModelBase(baseUrl: String, project: String, location: String, model: String): String {
        val normalized = normalize(baseUrl.ifBlank { VERTEX_DEFAULT_BASE_URL })
        val url = normalized.toHttpUrlOrNull()
        val path = url?.encodedPath.orEmpty().trimEnd('/')
        val modelPath = "publishers/google/models/${model.substringAfterLast('/')}"
        if (vertexScopedPath.containsMatchIn(path)) return "$normalized/$modelPath"
        val versioned = if (path.isEmpty()) "$normalized/v1beta1" else normalized
        val loc = location.trim().ifBlank { "global" }
        val host = url?.host.orEmpty()
        // 官方全局域名按区域切换到区域端点，global 与自定义域名保持不变。
        val base = if (host == "aiplatform.googleapis.com" && loc != "global") {
            versioned.replaceFirst("://aiplatform.googleapis.com", "://$loc-aiplatform.googleapis.com")
        } else {
            versioned
        }
        return "$base/projects/${project.trim()}/locations/$loc/$modelPath"
    }
}
