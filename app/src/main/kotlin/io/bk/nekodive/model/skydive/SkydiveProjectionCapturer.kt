// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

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
    private var disposed = false
    private val rawFrameIntervalNs: Long = 1_000_000_000L / targetFps.coerceIn(1, 60)
    // Subtract a small vsync jitter margin so 60/120Hz displays hit steady 30fps instead of dropping to 20/24fps.
    private val minFrameIntervalNs: Long = (rawFrameIntervalNs - (rawFrameIntervalNs / 15L).coerceAtMost(2_000_000L))
        .coerceAtLeast(1L)

    @Volatile
    private var lastFrameSentNs: Long = 0L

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
    }

    private val videoSink = VideoSink { frame: VideoFrame ->
        val nowNs = SystemClock.elapsedRealtimeNanos()
        val prevNs = lastFrameSentNs
        if (prevNs != 0L && nowNs - prevNs < minFrameIntervalNs) {
            throttledFrames++
            return@VideoSink
        }
        lastFrameSentNs = nowNs
        forwardedFrames++
        observer?.onFrameCaptured(frame)
    }

    fun start(capturerObserver: CapturerObserver) {
        if (started || disposed) return
        lastFrameSentNs = 0L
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
            "NekoDiveSkydive",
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

    fun captureStatsSummary(): String = "cap=$forwardedFrames/${forwardedFrames + throttledFrames}"

    fun dispose() {
        if (disposed) return
        disposed = true
        started = false
        lastFrameSentNs = 0L
        runCatching { observer?.onCapturerStopped() }.onFailure { }
        observer = null
        runCatching { mediaProjection.unregisterCallback(projectionCallback) }.onFailure { }
        runCatching { virtualDisplay?.release() }.onFailure { }
        virtualDisplay = null
        runCatching { surfaceTextureHelper?.stopListening() }.onFailure { }
        runCatching { surface?.release() }.onFailure { }
        surface = null
        runCatching { surfaceTextureHelper?.dispose() }.onFailure { }
        surfaceTextureHelper = null
        runCatching { mediaProjection.stop() }.onFailure { }
    }

    companion object {
        const val DEFAULT_TARGET_FPS = 30
    }
}
