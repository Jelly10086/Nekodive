// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.overlay

import io.bk.nekodive.ui.kit.components.AgentCapsuleState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PointerState(
    val visible: Boolean = false,
    val x: Float = 0f,
    val y: Float = 0f,
    val clickPulseId: Long = 0L,
    val isDragging: Boolean = false,
)

data class OverlayUiState(
    val serviceRunning: Boolean = false,
    val capsuleVisible: Boolean = false,
    val capsuleState: AgentCapsuleState = AgentCapsuleState.Idle,
    val capsuleLabel: String = "等待中",
    val replyVisible: Boolean = false,
    val replyText: String = "",
    val replyStreaming: Boolean = false,
    val pointerState: PointerState = PointerState(),
    val orangeGlowEnabled: Boolean = true,
    val replyWindowEnabled: Boolean = true,
    val previewRunning: Boolean = false,
    val savedCapsuleOffsetX: Int = 0,
    val savedCapsuleOffsetY: Int = -1,
)

object OverlayStateBus {
    private val _state = MutableStateFlow(OverlayUiState())
    val state: StateFlow<OverlayUiState> = _state.asStateFlow()

    var onCapsuleAction: (() -> Unit)? = null
    var onCapsuleTap: (() -> Unit)? = null
    var onCapsuleSubmitText: ((String) -> Unit)? = null
    var onCapsulePositionSaved: ((Int, Int) -> Unit)? = null

    fun updateCapsule(
        state: AgentCapsuleState,
        label: String,
        visible: Boolean = true,
    ) {
        _state.update {
            it.copy(
                capsuleState = state,
                capsuleLabel = label,
                capsuleVisible = visible,
            )
        }
    }

    fun updateReply(
        text: String,
        visible: Boolean = true,
        streaming: Boolean = false,
    ) {
        _state.update {
            it.copy(
                replyText = text,
                replyVisible = visible,
                replyStreaming = streaming,
            )
        }
    }

    fun showPointer(
        x: Float,
        y: Float,
        clickPulse: Boolean = false,
        isDragging: Boolean = false,
    ) {
        _state.update { current ->
            val prev = current.pointerState
            current.copy(
                pointerState = prev.copy(
                    visible = true,
                    x = x,
                    y = y,
                    clickPulseId = if (clickPulse) prev.clickPulseId + 1L else prev.clickPulseId,
                    isDragging = isDragging,
                ),
            )
        }
    }

    fun hidePointer() {
        _state.update { current ->
            current.copy(
                pointerState = current.pointerState.copy(
                    visible = false,
                    isDragging = false,
                ),
            )
        }
    }

    fun setOrangeGlow(enabled: Boolean) {
        _state.update { it.copy(orangeGlowEnabled = enabled) }
    }

    fun setReplyWindowEnabled(enabled: Boolean) {
        _state.update { it.copy(replyWindowEnabled = enabled) }
    }

    fun setSavedCapsulePosition(x: Int, y: Int) {
        _state.update {
            it.copy(
                savedCapsuleOffsetX = x,
                savedCapsuleOffsetY = y,
            )
        }
    }

    fun resetCapsulePosition() {
        _state.update {
            it.copy(
                savedCapsuleOffsetX = 0,
                savedCapsuleOffsetY = -1,
            )
        }
    }

    fun setServiceRunning(running: Boolean) {
        _state.update { it.copy(serviceRunning = running) }
    }

    fun setPreviewRunning(running: Boolean) {
        _state.update { it.copy(previewRunning = running) }
    }
}
