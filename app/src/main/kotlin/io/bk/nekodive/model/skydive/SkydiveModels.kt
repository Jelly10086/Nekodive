// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.model.skydive

import io.bk.nekodive.data.provider.ModelOrigin
import io.bk.nekodive.data.provider.ProviderModel
import io.bk.nekodive.data.provider.ReasoningEffort

object SkydiveModels {
    const val ENDPOINT_URL = "https://chatgpt.com/realtime/sd"
    const val DATA_CHANNEL_LABEL = "skydive_v1"

    const val MODEL_FAST_ID = "sd-fast"
    const val MODEL_ULTRAFAST_ID = "sd-ultrafast"

    const val MODEL_FAST_DISPLAY_NAME = "GPT-Skydive Fast"
    const val MODEL_ULTRAFAST_DISPLAY_NAME = "GPT-Skydive UltraFast"

    const val MODEL_ENTRY_FAST_ID = "preset-openai-sd-fast"
    const val MODEL_ENTRY_ULTRAFAST_ID = "preset-openai-sd-ultrafast"

    private val EFFORTS = listOf(
        ReasoningEffort.LOW,
        ReasoningEffort.MEDIUM,
        ReasoningEffort.HIGH,
    )

    fun isSkydiveModelId(modelId: String): Boolean {
        val normalized = modelId.trim().lowercase()
        return normalized == MODEL_FAST_ID ||
            normalized == MODEL_ULTRAFAST_ID ||
            normalized.startsWith("sd-")
    }

    fun oauthModels(): List<ProviderModel> = listOf(
        ProviderModel(
            id = MODEL_ENTRY_FAST_ID,
            modelId = MODEL_FAST_ID,
            displayName = MODEL_FAST_DISPLAY_NAME,
            isEnabled = true,
            sortOrder = 1000,
            origin = ModelOrigin.PRESET,
            vision = true,
            reasoning = true,
            reasoningEfforts = EFFORTS,
            reasoningCanDisable = false,
            createdAt = 0L,
        ),
        ProviderModel(
            id = MODEL_ENTRY_ULTRAFAST_ID,
            modelId = MODEL_ULTRAFAST_ID,
            displayName = MODEL_ULTRAFAST_DISPLAY_NAME,
            isEnabled = true,
            sortOrder = 1001,
            origin = ModelOrigin.PRESET,
            vision = true,
            reasoning = true,
            reasoningEfforts = EFFORTS,
            reasoningCanDisable = false,
            createdAt = 0L,
        ),
    )

    fun appendMissing(models: List<ProviderModel>): List<ProviderModel> {
        val existing = models.mapTo(HashSet()) { it.modelId.trim().lowercase() }
        var nextOrder = (models.maxOfOrNull(ProviderModel::sortOrder) ?: -1) + 1
        val additions = oauthModels()
            .filter { it.modelId.lowercase() !in existing }
            .map { it.copy(sortOrder = nextOrder++) }
        return if (additions.isEmpty()) models else models + additions
    }

    // /realtime/sd accepts low/medium/high; map off/default/minimal to low for lowest valid latency.
    fun resolveReasoningWire(effort: ReasoningEffort): String = when (effort) {
        ReasoningEffort.OFF,
        ReasoningEffort.DEFAULT,
        ReasoningEffort.MINIMAL,
        ReasoningEffort.LOW,
        -> "low"
        ReasoningEffort.MEDIUM -> "medium"
        ReasoningEffort.HIGH,
        ReasoningEffort.XHIGH,
        ReasoningEffort.MAX,
        -> "high"
    }
}
