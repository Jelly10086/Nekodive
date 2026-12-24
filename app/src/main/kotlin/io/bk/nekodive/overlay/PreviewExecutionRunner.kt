// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.overlay

import android.content.Context
import io.bk.nekodive.R
import io.bk.nekodive.i18n.AppLocaleManager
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
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val runSeq = AtomicLong(0L)
    private var previewJob: Job? = null

    fun start(screenWidth: Int, screenHeight: Int) {
        val runId = runSeq.incrementAndGet()
        previewJob?.cancel()

        val previewText = AppLocaleManager.string(context, R.string.rt_overlay_preview_text)
        val labelListening = AppLocaleManager.string(context, R.string.rt_status_listening)
        val labelWorking = AppLocaleManager.string(context, R.string.rt_status_executing)
        val labelTakeover = AppLocaleManager.string(context, R.string.rt_status_takeover_short)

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
                    label = labelListening,
                    visible = true,
                )
                delay(LISTENING_DURATION_MS)

                // Step 2: Working state with concurrent pointer glides/clicks and reply streaming
                OverlayStateBus.updateCapsule(
                    state = AgentCapsuleState.Working,
                    label = labelWorking,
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
                        for (len in 1..previewText.length) {
                            val isStreaming = len < previewText.length
                            OverlayStateBus.updateReply(
                                text = previewText.substring(0, len),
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
                    label = labelTakeover,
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
            label = AppLocaleManager.string(context, R.string.rt_status_idle),
            visible = keepCapsuleVisible,
        )
        OverlayStateBus.setPreviewRunning(false)
    }

    companion object {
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
