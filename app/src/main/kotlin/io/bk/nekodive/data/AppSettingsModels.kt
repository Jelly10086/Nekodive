// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data

import androidx.annotation.StringRes
import io.bk.nekodive.R
import io.bk.nekodive.data.provider.BuiltinProviders
import io.bk.nekodive.data.provider.ProviderModelTarget
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.data.provider.SpeedTier
import io.bk.nekodive.i18n.AppLanguage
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
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val keepScreenOnWhileRunning: Boolean = true,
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
    val liuliumeiEasterEggEnabled: Boolean = false,
) {
    /** Returns the string resource ID for the live-control status label. */
    @StringRes
    fun liveControlStatusRes(): Int =
        if (liuliumeiEasterEggEnabled) {
            R.string.rt_status_live_control_easter_egg
        } else {
            R.string.rt_status_live_control
        }
    fun selectedProvider(): ProviderSetting? = providers.firstOrNull { it.id == selectedProviderId }

    /** Target is usable only when both provider and model are enabled; shared by send, picker, and status UI. */
    fun selectedTarget(): ProviderModelTarget? {
        val provider = selectedProvider()?.takeIf(ProviderSetting::isEnabled) ?: return null
        val model = provider.enabledModel(selectedModelId) ?: return null
        return ProviderModelTarget(provider, model)
    }

    /** Effective reasoning effort normalized for the active model. */
    fun effectiveReasoningEffort(): ReasoningEffort =
        selectedTarget()?.model?.normalizeEffort(reasoningEffort) ?: ReasoningEffort.DEFAULT

    /** Effective speed tier for the active model; applies only to OpenAI models. */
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
