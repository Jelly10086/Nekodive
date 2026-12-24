// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data.provider

/** Official model presets for built-in providers, also used to enrich missing remote metadata. */
object ModelPresets {
    private data class Preset(
        val modelId: String,
        val displayName: String,
        val contextWindow: Int,
        val vision: Boolean = true,
        val reasoning: Boolean = true,
    )

    private data class ReasoningProfile(
        val efforts: List<ReasoningEffort>,
        val canDisable: Boolean,
    )

    private val PRESETS: Map<ProviderBrand, List<Preset>> = mapOf(
        ProviderBrand.OPENAI to listOf(
            Preset("gpt-6.1-sol", "GPT-6.1 Sol", 1_050_000),
            Preset("gpt-6-luna", "GPT-6 Luna", 1_050_000),
            Preset("gpt-6-astra", "GPT-6 Astra", 1_050_000),
        ),
        ProviderBrand.ANTHROPIC to listOf(
            Preset("claude-fable-5-1", "Claude Fable 5.1", 1_000_000),
            Preset("claude-opus-5-5", "Claude Opus 5.5", 1_000_000),
            Preset("claude-fable-5", "Claude Fable 5", 1_000_000),
            Preset("claude-opus-4-8", "Claude Opus 4.8", 1_000_000),
            Preset("claude-sonnet-5", "Claude Sonnet 5", 1_000_000),
        ),
        ProviderBrand.GEMINI to listOf(
            Preset("gemini-helium", "Gemini Helium", 1_048_576),
            Preset("gemini-4-neon", "Gemini 4 Neon", 1_048_576),
            Preset("gemini-4-hydrogen", "Gemini 4 Hydrogen", 1_048_576),
            Preset("gemini-4-carbon", "Gemini 4 Carbon", 1_048_576),
            Preset("gemini-3.8-flash", "Gemini 3.8 Flash", 1_048_576),
        ),
        ProviderBrand.BAILIAN to listOf(
            Preset("qwen3.8-max", "Qwen3.8 Max", 1_000_000),
            Preset("qwen3.8-flash", "Qwen3.8 Flash", 1_000_000),
            Preset("qwen3.7-plus", "Qwen3.7 Plus", 1_000_000),
            Preset("deepseek-v4.1-flash", "DeepSeek V4.1 Flash", 1_000_000),
            Preset("kimi-k3", "Kimi K3", 1_000_000),
        ),
        ProviderBrand.DEEPSEEK to listOf(
            Preset("deepseek-v4-pro", "DeepSeek V4 Pro", 1_048_576),
            Preset("deepseek-flash", "DeepSeek Flash", 1_048_576),
        ),
        ProviderBrand.MOONSHOT to listOf(
            Preset("kimi-k3", "Kimi K3", 1_048_576),
            Preset("kimi-k2.7-code", "Kimi K2.7 Code", 256_000),
            Preset("kimi-k2.7-code-highspeed", "Kimi K2.7 Code HighSpeed", 256_000),
            Preset("kimi-k2.6", "Kimi K2.6", 256_000),
        ),
        ProviderBrand.MIMO to listOf(
            Preset("mimo-v2.6-pro", "MiMo V2.6 Pro", 1_000_000),
            Preset("mimo-v2.6-flash", "MiMo V2.6 Flash", 1_000_000),
            Preset("mimo-v2.5-pro", "MiMo V2.5 Pro", 1_000_000),
            Preset("mimo-v2.5", "MiMo V2.5", 1_000_000),
        ),
        ProviderBrand.MINIMAX to listOf(
            Preset("MiniMax-M3", "MiniMax M3", 1_000_000),
        ),
        ProviderBrand.STEPFUN to listOf(
            Preset("step-5-preview", "Step 5 Preview", 1_000_000),
            Preset("step-3.7-flash", "Step 3.7 Flash", 256_000),
        ),
        ProviderBrand.VOLCENGINE to listOf(
            Preset("doubao-seed-evolving", "Doubao Seed Evolving", 1_000_000),
            Preset("doubao-seed-2-1-pro-260915", "Doubao Seed 2.1 Pro", 1_000_000),
            Preset("doubao-seed-2-1-turbo-260628", "Doubao Seed 2.1 Turbo", 256_000),
            Preset("doubao-seed-2-1-lite-260915", "Doubao Seed 2.1 Lite", 1_000_000),
        ),
        ProviderBrand.ZHIPU to listOf(
            Preset("glm-5.4", "GLM-5.4", 1_000_000),
            Preset("glm-5.3", "GLM-5.3", 1_000_000),
            Preset("glm-5.3-flash", "GLM-5.3 Flash", 1_000_000),
            Preset("glm-5.3-flashx", "GLM-5.3 FlashX", 1_000_000),
        ),
        ProviderBrand.HUNYUAN to listOf(
            Preset("hy4", "Hunyuan 4", 1_000_000),
            Preset("hy4-flash", "Hunyuan 4 Flash", 1_000_000),
        ),
    )

    private fun reasoningProfile(brand: ProviderBrand): ReasoningProfile = when (brand) {
        ProviderBrand.OPENAI -> ReasoningProfile(
            efforts = listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH, ReasoningEffort.XHIGH),
            canDisable = true,
        )
        ProviderBrand.ANTHROPIC -> ReasoningProfile(
            efforts = listOf(
                ReasoningEffort.LOW,
                ReasoningEffort.MEDIUM,
                ReasoningEffort.HIGH,
                ReasoningEffort.XHIGH,
                ReasoningEffort.MAX,
            ),
            canDisable = true,
        )
        ProviderBrand.GEMINI -> ReasoningProfile(
            efforts = listOf(ReasoningEffort.MINIMAL, ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
            canDisable = false,
        )
        else -> ReasoningProfile(efforts = emptyList(), canDisable = false)
    }

    fun modelsFor(brand: ProviderBrand): List<ProviderModel> {
        val profile = reasoningProfile(brand)
        return PRESETS[brand].orEmpty().mapIndexed { index, preset ->
            ProviderModel(
                id = "preset-${brand.name.lowercase()}-${preset.modelId.lowercase()}",
                modelId = preset.modelId,
                displayName = preset.displayName,
                sortOrder = index,
                origin = ModelOrigin.PRESET,
                contextWindow = preset.contextWindow,
                vision = preset.vision,
                reasoning = preset.reasoning,
                reasoningEfforts = if (preset.reasoning) profile.efforts else emptyList(),
                reasoningCanDisable = preset.reasoning && profile.canDisable,
                createdAt = 0L,
            )
        }
    }

    /** Fills missing fields in a remote catalog from official presets without overwriting remote values. */
    fun enrich(brand: ProviderBrand, models: List<ProviderModel>): List<ProviderModel> {
        val presets = modelsFor(brand).associateBy { it.modelId.lowercase() }
        if (presets.isEmpty()) return models
        return models.map { model ->
            val preset = presets[model.modelId.lowercase()] ?: return@map model
            model.copy(
                displayName = model.displayName.takeUnless { it.isBlank() || it == model.modelId }
                    ?: preset.displayName,
                contextWindow = model.contextWindow ?: preset.contextWindow,
                maxOutputTokens = model.maxOutputTokens ?: preset.maxOutputTokens,
                vision = model.vision ?: preset.vision,
                reasoning = model.reasoning ?: preset.reasoning,
                reasoningEfforts = model.reasoningEfforts.ifEmpty { preset.reasoningEfforts },
                reasoningCanDisable = model.reasoningCanDisable || preset.reasoningCanDisable,
            )
        }
    }
}
