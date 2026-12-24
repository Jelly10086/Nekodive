// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.bk.nekodive.NekoDiveApp
import io.bk.nekodive.R
import io.bk.nekodive.agent.SpeechTranscriber
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.ConfirmationMode
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.VoiceEngineMode
import io.bk.nekodive.overlay.OverlayStateBus
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import io.bk.nekodive.ui.kit.layout.NekoScaffoldPage
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private val CONFIRMATION_LABEL_RES = listOf(
    R.string.st_ov_confirm_ask,
    R.string.st_ov_confirm_auto,
    R.string.st_ov_confirm_observe,
)
private val VOICE_ENGINE_LABEL_RES = listOf(
    R.string.st_ov_voice_engine_auto,
    R.string.st_ov_voice_engine_custom,
    R.string.st_ov_voice_engine_gemini,
    R.string.st_ov_voice_engine_system,
)

private enum class VoiceFieldDialog {
    None,
    BaseUrl,
    ApiKey,
    Model,
    Language,
}

@Composable
fun OverlayVoiceSettingsScreen(
    settings: AppSettings,
    settingsRepository: SettingsRepository,
    onStartPreviewExecution: () -> Unit,
    onToggleOverlayCapsule: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val transcriber = remember(context) { NekoDiveApp.from(context).speechTranscriber }
    val overlayState by OverlayStateBus.state.collectAsState()
    var activeDialog by remember { mutableStateOf(VoiceFieldDialog.None) }
    var hasCustomKey by remember { mutableStateOf(transcriber.hasCustomApiKey()) }
    val fieldState = rememberTextFieldState()

    val voice = settings.overlayVoice
    val showCustomFields = voice.voiceEngineMode == VoiceEngineMode.OpenAiCompatible ||
        voice.voiceEngineMode == VoiceEngineMode.Auto

    fun openFieldDialog(dialog: VoiceFieldDialog, initialValue: String) {
        fieldState.setTextAndPlaceCursorAtEnd(initialValue)
        activeDialog = dialog
    }

    val confirmationLabels = CONFIRMATION_LABEL_RES.map { stringResource(it) }
    val voiceEngineLabels = VOICE_ENGINE_LABEL_RES.map { stringResource(it) }

    NekoScaffoldPage(
        title = stringResource(R.string.st_item_overlay_voice),
        onBack = onBack,
        overlay = { backdrop ->
            val dialogMeta = when (activeDialog) {
                VoiceFieldDialog.None -> null
                VoiceFieldDialog.BaseUrl -> Triple(
                    stringResource(R.string.st_ov_dialog_endpoint_title),
                    stringResource(R.string.st_ov_dialog_endpoint_summary),
                    "https://api.openai.com/v1",
                )
                VoiceFieldDialog.ApiKey -> Triple(
                    stringResource(R.string.st_ov_dialog_api_key_title),
                    stringResource(R.string.st_ov_dialog_api_key_summary),
                    "sk-...",
                )
                VoiceFieldDialog.Model -> Triple(
                    stringResource(R.string.st_ov_model_title),
                    stringResource(R.string.st_ov_dialog_model_summary),
                    SpeechTranscriber.DEFAULT_MODEL,
                )
                VoiceFieldDialog.Language -> Triple(
                    stringResource(R.string.st_ov_language_title),
                    stringResource(R.string.st_ov_dialog_language_summary),
                    "zh",
                )
            }
            GlassDialog(
                show = dialogMeta != null,
                backdrop = backdrop,
                title = dialogMeta?.first.orEmpty(),
                summary = dialogMeta?.second.orEmpty(),
                onDismissRequest = { activeDialog = VoiceFieldDialog.None },
            ) {
                GlassTextField(
                    state = fieldState,
                    modifier = Modifier.fillMaxWidth(),
                    label = dialogMeta?.third.orEmpty(),
                )
                Spacer(Modifier.height(12.dp))
                NekoGlassDialogActions(
                    cancelText = stringResource(R.string.st_cancel),
                    confirmText = stringResource(R.string.st_save),
                    onCancel = { activeDialog = VoiceFieldDialog.None },
                    onConfirm = {
                        val value = fieldState.text.toString().trim()
                        when (activeDialog) {
                            VoiceFieldDialog.BaseUrl -> settingsRepository.updateOverlayVoice {
                                it.copy(voiceBaseUrl = value.trimEnd('/'))
                            }
                            VoiceFieldDialog.ApiKey -> {
                                transcriber.saveCustomApiKey(value)
                                hasCustomKey = transcriber.hasCustomApiKey()
                            }
                            VoiceFieldDialog.Model -> settingsRepository.updateOverlayVoice {
                                it.copy(voiceModel = value.ifEmpty { SpeechTranscriber.DEFAULT_MODEL })
                            }
                            VoiceFieldDialog.Language -> settingsRepository.updateOverlayVoice {
                                it.copy(voiceLanguage = value.ifEmpty { "zh" })
                            }
                            VoiceFieldDialog.None -> Unit
                        }
                        activeDialog = VoiceFieldDialog.None
                        Toast.makeText(context, context.getString(R.string.st_saved), Toast.LENGTH_SHORT).show()
                    },
                )
            }
        },
    ) {
        item(key = "preview_card") {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.st_ov_preview_title),
                    summary = stringResource(R.string.st_ov_preview_summary),
                    onClick = onStartPreviewExecution,
                )
            }
        }

        item(key = "overlay_card") {
            SmallTitle(text = stringResource(R.string.st_ov_group_overlay))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = stringResource(R.string.st_ov_floating_capsule),
                    checked = overlayState.capsuleVisible,
                    onCheckedChange = onToggleOverlayCapsule,
                )
                SwitchPreference(
                    title = stringResource(R.string.st_ov_cursor_glow),
                    checked = voice.orangeGlowEnabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateOverlayVoice {
                            it.copy(orangeGlowEnabled = enabled)
                        }
                        OverlayStateBus.setOrangeGlow(enabled)
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.st_ov_reply_subtitles),
                    checked = voice.replyWindowEnabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateOverlayVoice {
                            it.copy(replyWindowEnabled = enabled)
                        }
                        OverlayStateBus.setReplyWindowEnabled(enabled)
                    },
                )
                ArrowPreference(
                    title = stringResource(R.string.st_ov_reset_capsule_pos),
                    summary = stringResource(R.string.st_ov_reset_capsule_pos_summary),
                    onClick = {
                        settingsRepository.resetCapsulePosition()
                        OverlayStateBus.resetCapsulePosition()
                        Toast.makeText(context, context.getString(R.string.st_reset_done), Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }

        item(key = "voice_card") {
            SmallTitle(text = stringResource(R.string.st_ov_group_voice))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                GlassDropdownPreference(
                    title = stringResource(R.string.st_ov_voice_engine),
                    items = voiceEngineLabels,
                    selectedIndex = voice.voiceEngineMode.ordinal,
                    backdrop = null,
                    onSelectedIndexChange = { index ->
                        VoiceEngineMode.entries.getOrNull(index)?.let { mode ->
                            settingsRepository.updateOverlayVoice {
                                it.copy(voiceEngineMode = mode)
                            }
                        }
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.st_ov_auto_stop_silence),
                    summary = stringResource(R.string.st_ov_auto_stop_silence_summary),
                    checked = voice.voiceAutoStopOnSilence,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateOverlayVoice {
                            it.copy(voiceAutoStopOnSilence = enabled)
                        }
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.st_ov_audio_ducking),
                    summary = stringResource(R.string.st_ov_audio_ducking_summary),
                    checked = voice.audioDuckingEnabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateOverlayVoice {
                            it.copy(audioDuckingEnabled = enabled)
                        }
                    },
                )
                if (showCustomFields) {
                    ArrowPreference(
                        title = stringResource(R.string.st_ov_endpoint_title),
                        summary = voice.voiceBaseUrl.ifBlank { stringResource(R.string.st_ov_endpoint_empty_summary) },
                        onClick = { openFieldDialog(VoiceFieldDialog.BaseUrl, voice.voiceBaseUrl) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.st_ov_api_key_title),
                        summary = stringResource(
                            if (hasCustomKey) R.string.st_ov_api_key_configured else R.string.st_ov_api_key_not_configured,
                        ),
                        onClick = { openFieldDialog(VoiceFieldDialog.ApiKey, transcriber.readCustomApiKey()) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.st_ov_model_title),
                        summary = voice.voiceModel.ifBlank { SpeechTranscriber.DEFAULT_MODEL },
                        onClick = { openFieldDialog(VoiceFieldDialog.Model, voice.voiceModel) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.st_ov_language_title),
                        summary = voice.voiceLanguage.ifBlank { "zh" },
                        onClick = { openFieldDialog(VoiceFieldDialog.Language, voice.voiceLanguage) },
                    )
                }
            }
        }

        item(key = "policy_card") {
            SmallTitle(text = stringResource(R.string.st_ov_group_policy))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                GlassDropdownPreference(
                    title = stringResource(R.string.st_ov_confirmation_policy),
                    items = confirmationLabels,
                    selectedIndex = settings.engine.confirmationMode.ordinal,
                    backdrop = null,
                    onSelectedIndexChange = { index ->
                        ConfirmationMode.entries.getOrNull(index)?.let { mode ->
                            settingsRepository.updateEngine {
                                it.copy(confirmationMode = mode)
                            }
                        }
                    },
                )
            }
        }
    }
}
