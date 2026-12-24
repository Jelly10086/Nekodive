// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.skydive

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import org.webrtc.CapturerObserver
import org.webrtc.EglBase
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

internal class SkydiveProjectionCapturer(
    private val context: Context,
    private val eglContext: EglBase.Context,
    private val mediaProjection: MediaProjection,
    initialGeometry: SkydiveGeometry,
    private val targetFps: Int = DEFAULT_TARGET_FPS,
    private val onProjectionStopped: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var surface: Surface? = null
    private var observer: CapturerObserver? = null
    private var geometry: SkydiveGeometry = initialGeometry
    private var started = false

    @Volatile
    private var disposed = false
    private val rawFrameIntervalNs: Long = 1_000_000_000L / targetFps.coerceIn(1, 60)
    // Allow a vsync jitter margin so 60/90/120/144Hz panels stay locked near target FPS instead of dropping a cycle.
    private val minFrameIntervalNs: Long = (rawFrameIntervalNs - (rawFrameIntervalNs / 7L).coerceAtMost(4_500_000L))
        .coerceAtLeast(1L)

    @Volatile
    private var lastFrameSentNs: Long = 0L

    @Volatile
    private var lastRawFrameMs: Long = 0L

    @Volatile
    private var capturedContentVisible: Boolean = true

    @Volatile
    private var forwardedFrames: Long = 0L

    @Volatile
    private var throttledFrames: Long = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post {
                if (!disposed) {
                    onProjectionStopped()
                }
            }
        }

        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            capturedContentVisible = isVisible
        }
    }

    private val videoSink = VideoSink { frame: VideoFrame ->
        if (disposed) return@VideoSink
        lastRawFrameMs = SystemClock.elapsedRealtime()
        capturedContentVisible = true
        val nowNs = SystemClock.elapsedRealtimeNanos()
        val prevNs = lastFrameSentNs
        if (prevNs != 0L && nowNs - prevNs < minFrameIntervalNs) {
            throttledFrames++
            return@VideoSink
        }
        val targetObserver = observer ?: return@VideoSink
        if (disposed) return@VideoSink
        lastFrameSentNs = nowNs
        forwardedFrames++
        targetObserver.onFrameCaptured(frame)
    }

    fun start(capturerObserver: CapturerObserver) {
        if (started || disposed) return
        lastFrameSentNs = 0L
        lastRawFrameMs = 0L
        capturedContentVisible = true
        forwardedFrames = 0L
        throttledFrames = 0L
        observer = capturerObserver
        val helper = SurfaceTextureHelper.create("SkydiveCaptureThread", eglContext)
        surfaceTextureHelper = helper
        val densityDpi = context.resources.displayMetrics.densityDpi.coerceIn(160, 560)
        val width = geometry.videoWidth
        val height = geometry.videoHeight
        helper.setTextureSize(width, height)
        helper.setFrameRotation(0)
        helper.startListening(videoSink)
        val outputSurface = Surface(helper.surfaceTexture)
        surface = outputSurface
        mediaProjection.registerCallback(projectionCallback, mainHandler)
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "NekodiveSkydive",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            outputSurface,
            null,
            mainHandler,
        )
        capturerObserver.onCapturerStarted(true)
        started = true
    }

    fun updateGeometry(next: SkydiveGeometry) {
        if (geometry == next) return
        val sizeChanged = geometry.videoWidth != next.videoWidth || geometry.videoHeight != next.videoHeight
        geometry = next
        if (!started || disposed || !sizeChanged) return
        val width = next.videoWidth
        val height = next.videoHeight
        val densityDpi = context.resources.displayMetrics.densityDpi.coerceIn(160, 560)
        runCatching {
            surfaceTextureHelper?.setTextureSize(width, height)
            virtualDisplay?.resize(width, height, densityDpi)
        }.onFailure { }
    }

    fun currentGeometry(): SkydiveGeometry = geometry

    fun totalRawFrames(): Long = forwardedFrames + throttledFrames

    fun lastRawFrameElapsedMs(): Long = lastRawFrameMs

    fun isCapturedContentVisible(): Boolean = capturedContentVisible

    fun captureStatsSummary(): String = "cap=$forwardedFrames/${forwardedFrames + throttledFrames}"

    fun dispose() {
        if (disposed) return
        disposed = true
        started = false
        lastFrameSentNs = 0L
        // Stop listening synchronously first so SkydiveCaptureThread cannot deliver frames after WebRTC teardown.
        runCatching { surfaceTextureHelper?.stopListening() }.onFailure { }
        runCatching { mediaProjection.unregisterCallback(projectionCallback) }.onFailure { }
        runCatching { virtualDisplay?.release() }.onFailure { }
        virtualDisplay = null
        runCatching { surface?.release() }.onFailure { }
        surface = null
        val targetObserver = observer
        observer = null
        runCatching { targetObserver?.onCapturerStopped() }.onFailure { }
        runCatching { surfaceTextureHelper?.dispose() }.onFailure { }
        surfaceTextureHelper = null
        runCatching { mediaProjection.stop() }.onFailure { }
    }

    companion object {
        const val DEFAULT_TARGET_FPS = 30
    }
}
