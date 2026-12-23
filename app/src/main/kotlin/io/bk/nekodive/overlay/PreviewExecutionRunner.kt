// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.overlay

import io.bk.nekodive.ui.kit.components.AgentCapsuleState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

class PreviewExecutionRunner(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val runSeq = AtomicLong(0L)
    private var previewJob: Job? = null

    fun start(screenWidth: Int, screenHeight: Int) {
        val runId = runSeq.incrementAndGet()
        previewJob?.cancel()

        val safePoints = listOf(
            Pair(screenWidth * 0.26f, screenHeight * 0.56f),
            Pair(screenWidth * 0.74f, screenHeight * 0.64f),
            Pair(screenWidth * 0.48f, screenHeight * 0.78f),
        )

        OverlayStateBus.setPreviewRunning(true)
        previewJob = scope.launch {
            try {
                // Step 1: Listening state
                OverlayStateBus.hidePointer()
                OverlayStateBus.updateReply("", visible = false, streaming = false)
                OverlayStateBus.updateCapsule(
                    state = AgentCapsuleState.Listening,
                    label = LABEL_LISTENING,
                    visible = true,
                )
                delay(LISTENING_DURATION_MS)

                // Step 2: Working state with concurrent pointer glides/clicks and reply streaming
                OverlayStateBus.updateCapsule(
                    state = AgentCapsuleState.Working,
                    label = LABEL_WORKING,
                    visible = true,
                )
                OverlayStateBus.updateReply("", visible = true, streaming = true)

                coroutineScope {
                    launch {
                        safePoints.forEachIndexed { index, (px, py) ->
                            OverlayStateBus.showPointer(px, py, clickPulse = false)
                            delay(if (index == 0) POINTER_INITIAL_SETTLE_MS else POINTER_GLIDE_MS)
                            OverlayStateBus.showPointer(px, py, clickPulse = true)
                            delay(POINTER_PULSE_HOLD_MS)
                        }
                    }

                    launch {
                        delay(STREAM_START_DELAY_MS)
                        for (len in 1..PREVIEW_TEXT.length) {
                            val isStreaming = len < PREVIEW_TEXT.length
                            OverlayStateBus.updateReply(
                                text = PREVIEW_TEXT.substring(0, len),
                                visible = true,
                                streaming = isStreaming,
                            )
                            if (isStreaming) {
                                delay(STREAM_CHAR_DELAY_MS)
                            }
                        }
                    }
                }

                delay(POST_WORKING_HOLD_MS)

                // Step 3: Brief Takeover state
                OverlayStateBus.hidePointer()
                OverlayStateBus.updateCapsule(
                    state = AgentCapsuleState.Takeover,
                    label = LABEL_TAKEOVER,
                    visible = true,
                )
                delay(TAKEOVER_DURATION_MS)
            } finally {
                withContext(NonCancellable) {
                    if (runSeq.get() == runId) {
                        resetToIdle()
                    }
                }
            }
        }
    }

    fun cancel(keepCapsuleVisible: Boolean = true) {
        runSeq.incrementAndGet()
        previewJob?.cancel()
        previewJob = null
        resetToIdle(keepCapsuleVisible = keepCapsuleVisible)
    }

    private fun resetToIdle(keepCapsuleVisible: Boolean = true) {
        OverlayStateBus.hidePointer()
        OverlayStateBus.updateReply("", visible = false, streaming = false)
        OverlayStateBus.updateCapsule(
            state = AgentCapsuleState.Idle,
            label = LABEL_IDLE,
            visible = keepCapsuleVisible,
        )
        OverlayStateBus.setPreviewRunning(false)
    }

    companion object {
        const val PREVIEW_TEXT = "请输入文本"

        private const val LABEL_LISTENING = "聆听中"
        private const val LABEL_WORKING = "执行中"
        private const val LABEL_TAKEOVER = "需接管"
        private const val LABEL_IDLE = "等待中"

        private const val LISTENING_DURATION_MS = 1200L
        private const val POINTER_INITIAL_SETTLE_MS = 380L
        private const val POINTER_GLIDE_MS = 720L
        private const val POINTER_PULSE_HOLD_MS = 480L
        private const val STREAM_START_DELAY_MS = 260L
        private const val STREAM_CHAR_DELAY_MS = 380L
        private const val POST_WORKING_HOLD_MS = 320L
        private const val TAKEOVER_DURATION_MS = 1800L
    }
}
