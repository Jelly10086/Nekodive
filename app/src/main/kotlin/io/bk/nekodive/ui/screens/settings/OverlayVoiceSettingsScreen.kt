// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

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
import androidx.compose.ui.unit.dp
import io.bk.nekodive.NekoDiveApp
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

private val CONFIRMATION_LABELS = listOf("按需询问", "自动执行", "仅观察")
private val VOICE_ENGINE_LABELS = listOf("自动", "自定义接口", "Gemini 原生", "系统识别")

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

    NekoScaffoldPage(
        title = "悬浮窗与语音",
        onBack = onBack,
        overlay = { backdrop ->
            val dialogMeta = when (activeDialog) {
                VoiceFieldDialog.None -> null
                VoiceFieldDialog.BaseUrl -> Triple(
                    "语音接口地址",
                    "兼容 POST /audio/transcriptions，如 https://api.openai.com/v1",
                    "https://api.openai.com/v1",
                )
                VoiceFieldDialog.ApiKey -> Triple(
                    "语音 API Key",
                    "留空可清除已保存密钥",
                    "sk-...",
                )
                VoiceFieldDialog.Model -> Triple(
                    "识别模型",
                    "如 whisper-1、whisper-large-v3-turbo 或 FunAudioLLM/SenseVoiceSmall",
                    SpeechTranscriber.DEFAULT_MODEL,
                )
                VoiceFieldDialog.Language -> Triple(
                    "识别语言",
                    "使用 ISO 语言码（如 zh、en），填 auto 自动检测",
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
                    confirmText = "保存",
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
                        Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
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
                    title = "预览执行",
                    summary = "演示胶囊、光标与字幕效果",
                    onClick = onStartPreviewExecution,
                )
            }
        }

        item(key = "overlay_card") {
            SmallTitle(text = "悬浮窗")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = "悬浮胶囊",
                    checked = overlayState.capsuleVisible,
                    onCheckedChange = onToggleOverlayCapsule,
                )
                SwitchPreference(
                    title = "光标光晕",
                    checked = voice.orangeGlowEnabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateOverlayVoice {
                            it.copy(orangeGlowEnabled = enabled)
                        }
                        OverlayStateBus.setOrangeGlow(enabled)
                    },
                )
                SwitchPreference(
                    title = "回复字幕窗",
                    checked = voice.replyWindowEnabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateOverlayVoice {
                            it.copy(replyWindowEnabled = enabled)
                        }
                        OverlayStateBus.setReplyWindowEnabled(enabled)
                    },
                )
                ArrowPreference(
                    title = "重置胶囊位置",
                    summary = "恢复默认位置",
                    onClick = {
                        settingsRepository.resetCapsulePosition()
                        OverlayStateBus.resetCapsulePosition()
                        Toast.makeText(context, "已重置", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }

        item(key = "voice_card") {
            SmallTitle(text = "语音识别")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                GlassDropdownPreference(
                    title = "识别引擎",
                    items = VOICE_ENGINE_LABELS,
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
                    title = "静音自动停止",
                    summary = "检测到停顿后自动结束并转写",
                    checked = voice.voiceAutoStopOnSilence,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateOverlayVoice {
                            it.copy(voiceAutoStopOnSilence = enabled)
                        }
                    },
                )
                SwitchPreference(
                    title = "音频闪避",
                    summary = "语音输入时降低媒体音量",
                    checked = voice.audioDuckingEnabled,
                    onCheckedChange = { enabled ->
                        settingsRepository.updateOverlayVoice {
                            it.copy(audioDuckingEnabled = enabled)
                        }
                    },
                )
                if (showCustomFields) {
                    ArrowPreference(
                        title = "接口地址",
                        summary = voice.voiceBaseUrl.ifBlank { "未填写（自动使用已登录账号或内置厂商）" },
                        onClick = { openFieldDialog(VoiceFieldDialog.BaseUrl, voice.voiceBaseUrl) },
                    )
                    ArrowPreference(
                        title = "API Key",
                        summary = if (hasCustomKey) "已配置" else "未配置",
                        onClick = { openFieldDialog(VoiceFieldDialog.ApiKey, transcriber.readCustomApiKey()) },
                    )
                    ArrowPreference(
                        title = "识别模型",
                        summary = voice.voiceModel.ifBlank { SpeechTranscriber.DEFAULT_MODEL },
                        onClick = { openFieldDialog(VoiceFieldDialog.Model, voice.voiceModel) },
                    )
                    ArrowPreference(
                        title = "识别语言",
                        summary = voice.voiceLanguage.ifBlank { "zh" },
                        onClick = { openFieldDialog(VoiceFieldDialog.Language, voice.voiceLanguage) },
                    )
                }
            }
        }

        item(key = "policy_card") {
            SmallTitle(text = "执行策略")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                GlassDropdownPreference(
                    title = "确认策略",
                    items = CONFIRMATION_LABELS,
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
