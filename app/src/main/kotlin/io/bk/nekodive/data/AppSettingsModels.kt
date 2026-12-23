// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.data

import io.bk.nekodive.data.provider.BuiltinProviders
import io.bk.nekodive.data.provider.ProviderModelTarget
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.data.provider.SpeedTier
import io.bk.nekodive.ui.kit.theme.AppearanceSettings
import kotlinx.serialization.Serializable

@Serializable
enum class ConfirmationMode {
    AskWhenNeeded,
    AutoExecute,
    ObserveOnly,
}

@Serializable
enum class DisplayTarget {
    MainScreen,
    VirtualDisplay,
}

@Serializable
data class McpSettings(
    val enabled: Boolean = false,
    val port: Int = 8765,
    val bearerToken: String = "",
)

@Serializable
enum class VoiceEngineMode {
    Auto,
    OpenAiCompatible,
    GeminiNative,
    System,
}

@Serializable
data class OverlayVoiceSettings(
    val capsuleVisible: Boolean = true,
    val orangeGlowEnabled: Boolean = true,
    val replyWindowEnabled: Boolean = true,
    val audioDuckingEnabled: Boolean = true,
    val capsuleOffsetX: Int = 0,
    val capsuleOffsetY: Int = -1,
    val voiceEngineMode: VoiceEngineMode = VoiceEngineMode.Auto,
    val voiceAutoStopOnSilence: Boolean = true,
    val voiceBaseUrl: String = "",
    val voiceModel: String = "whisper-1",
    val voiceLanguage: String = "zh",
)

@Serializable
data class EngineSettings(
    val rootAccelerationEnabled: Boolean = true,
    val uiTreeDiffEnabled: Boolean = true,
    val displayTarget: DisplayTarget = DisplayTarget.MainScreen,
    val confirmationMode: ConfirmationMode = ConfirmationMode.AskWhenNeeded,
)

data class AppSettings(
    val appearance: AppearanceSettings = AppearanceSettings(),
    val engine: EngineSettings = EngineSettings(),
    val overlayVoice: OverlayVoiceSettings = OverlayVoiceSettings(),
    val mcp: McpSettings = McpSettings(),
    val providers: List<ProviderSetting> = BuiltinProviders.PROVIDERS,
    val selectedProviderId: String = BuiltinProviders.GEMINI_ID,
    val selectedModelId: String? = null,
    val reasoningEffort: ReasoningEffort = ReasoningEffort.DEFAULT,
    val adaptiveThinking: Boolean = true,
    val speedTier: SpeedTier = SpeedTier.STANDARD,
) {
    fun selectedProvider(): ProviderSetting? = providers.firstOrNull { it.id == selectedProviderId }

    /** 服务商与模型都启用时才视为可用；发送、选择器与状态展示共用这一判定。 */
    fun selectedTarget(): ProviderModelTarget? {
        val provider = selectedProvider()?.takeIf(ProviderSetting::isEnabled) ?: return null
        val model = provider.enabledModel(selectedModelId) ?: return null
        return ProviderModelTarget(provider, model)
    }

    /** 当前模型实际生效的推理档位。 */
    fun effectiveReasoningEffort(): ReasoningEffort =
        selectedTarget()?.model?.normalizeEffort(reasoningEffort) ?: ReasoningEffort.DEFAULT

    /** 当前模型实际生效的加速档位，仅 OpenAI 模型生效。 */
    fun effectiveSpeedTier(): SpeedTier {
        val target = selectedTarget() ?: return SpeedTier.STANDARD
        if (!target.isOpenAiModel) return SpeedTier.STANDARD
        return if (speedTier == SpeedTier.ULTRA_FAST && !target.model.supportsUltraFast) {
            SpeedTier.FAST
        } else {
            speedTier
        }
    }
}
