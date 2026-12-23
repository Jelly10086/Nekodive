// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures screenshots via AccessibilityService either as a whole display frame or
 * composited per-window (API 34+) while excluding the service's own accessibility overlays.
 */
internal class AccessibilityScreenshotCapturer(
    private val service: AccessibilityService,
    private val screenshotExecutor: ExecutorService,
) {
    private enum class WindowDecision {
        CAPTURE,
        EXCLUDE,
        BLOCK_UNKNOWN,
    }

    private data class ScreenshotWindow(
        val id: Int,
        val layer: Int,
        val type: Int,
        val bounds: Rect,
        val active: Boolean,
        val focused: Boolean,
    )

    fun captureDisplayBitmap(
        displayId: Int = Display.DEFAULT_DISPLAY,
        timeoutMs: Long = DISPLAY_TIMEOUT_MS,
    ): Bitmap? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val latch = CountDownLatch(1)
        var bitmap: Bitmap? = null
        val dispatched = runCatching {
            service.takeScreenshot(
                displayId,
                screenshotExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        try {
                            bitmap = convertToSoftwareBitmap(screenshot)
                        } finally {
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                },
            )
        }.isSuccess
        if (!dispatched) return null
        val completed = try {
            latch.await(timeoutMs.coerceAtLeast(200L), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        return if (completed) bitmap else {
            bitmap?.takeUnless(Bitmap::isRecycled)?.recycle()
            null
        }
    }

    fun captureExcludingOwnOverlays(
        excludedPackages: Set<String> = emptySet(),
        timeoutMs: Long = WINDOW_TIMEOUT_MS,
        onWindowsSubmitted: (() -> Unit)? = null,
    ): Bitmap? {
        val submitted = AtomicBoolean(false)
        fun signalSubmitted() {
            if (submitted.compareAndSet(false, true)) {
                try {
                    onWindowsSubmitted?.invoke()
                } catch (_: Throwable) {
                }
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            Looper.myLooper() == Looper.getMainLooper()
        ) {
            signalSubmitted()
            return null
        }

        val allWindows = try {
            service.windows
        } catch (_: Throwable) {
            null
        } ?: run {
            signalSubmitted()
            return null
        }

        val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val screenBounds = wm?.maximumWindowMetrics?.bounds
            ?: Rect(0, 0, service.resources.displayMetrics.widthPixels, service.resources.displayMetrics.heightPixels)
        if (screenBounds.width() <= 0 || screenBounds.height() <= 0) {
            signalSubmitted()
            return null
        }

        val ownPackage = service.packageName
        val windowDecisions = allWindows.associate { window ->
            val pkg = runCatching { window.root?.packageName?.toString() }.getOrNull()
            window.id to decideWindow(
                isAccessibilityOverlay = window.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
                isApplicationWindow = window.type == AccessibilityWindowInfo.TYPE_APPLICATION,
                active = window.isActive,
                focused = window.isFocused,
                resolvedPackage = pkg,
                ownPackage = ownPackage,
                excludedPackages = excludedPackages,
            )
        }
        if (windowDecisions.values.any { it == WindowDecision.BLOCK_UNKNOWN }) {
            signalSubmitted()
            return null
        }

        val captureWindows = allWindows.mapNotNull { window ->
            if (windowDecisions[window.id] == WindowDecision.EXCLUDE) return@mapNotNull null
            val bounds = Rect().also(window::getBoundsInScreen)
            if (bounds.width() <= 0 || bounds.height() <= 0 || !Rect.intersects(bounds, screenBounds)) {
                return@mapNotNull null
            }
            ScreenshotWindow(
                id = window.id,
                layer = window.layer,
                type = window.type,
                bounds = bounds,
                active = window.isActive,
                focused = window.isFocused,
            )
        }.distinctBy(ScreenshotWindow::id).sortedBy(ScreenshotWindow::layer)

        if (captureWindows.isEmpty()) {
            signalSubmitted()
            return null
        }

        val topAppWindowId = captureWindows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull(ScreenshotWindow::layer)?.id
            ?: captureWindows.maxByOrNull(ScreenshotWindow::layer)?.id
        val criticalIds = captureWindows
            .filter { it.id == topAppWindowId || it.active || it.focused }
            .map(ScreenshotWindow::id)
            .toSet()

        val latch = CountDownLatch(captureWindows.size)
        val screenshots = HashMap<Int, Pair<Bitmap, Rect>>(captureWindows.size)
        val lock = Any()
        val accepting = AtomicBoolean(true)

        for (window in captureWindows) {
            val ok = runCatching {
                service.takeScreenshotOfWindow(
                    window.id,
                    screenshotExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            try {
                                val sw = convertToSoftwareBitmap(screenshot) ?: return
                                var retained = false
                                synchronized(lock) {
                                    if (accepting.get()) {
                                        screenshots[window.id] = sw to Rect(window.bounds)
                                        retained = true
                                    }
                                }
                                if (!retained && !sw.isRecycled) sw.recycle()
                            } finally {
                                latch.countDown()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            latch.countDown()
                        }
                    },
                )
            }.isSuccess
            if (!ok) {
                latch.countDown()
            }
        }
        signalSubmitted()

        val completed = try {
            latch.await(timeoutMs.coerceAtLeast(250L), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        accepting.set(false)

        val captured = synchronized(lock) {
            screenshots.toMap().also { screenshots.clear() }
        }
        val missingCritical = criticalIds.any { !captured.containsKey(it) }
        val merged = if (!completed && captured.isEmpty() || captured.isEmpty() || missingCritical) {
            null
        } else {
            mergeScreenshots(captured, captureWindows, screenBounds.width(), screenBounds.height())
        }
        captured.values.forEach { (bmp, _) ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        return merged
    }

    private fun decideWindow(
        isAccessibilityOverlay: Boolean,
        isApplicationWindow: Boolean,
        active: Boolean,
        focused: Boolean,
        resolvedPackage: String?,
        ownPackage: String,
        excludedPackages: Set<String>,
    ): WindowDecision {
        if (isAccessibilityOverlay && resolvedPackage == ownPackage) return WindowDecision.EXCLUDE
        if (resolvedPackage != null && resolvedPackage in excludedPackages) return WindowDecision.EXCLUDE
        if (excludedPackages.isNotEmpty() &&
            resolvedPackage.isNullOrBlank() &&
            (isApplicationWindow || active || focused)
        ) {
            return WindowDecision.BLOCK_UNKNOWN
        }
        return WindowDecision.CAPTURE
    }

    private fun convertToSoftwareBitmap(screenshot: AccessibilityService.ScreenshotResult): Bitmap? =
        screenshot.hardwareBuffer.use { hardwareBuffer ->
            val wrapped = Bitmap.wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                ?: return@use null
            try {
                if (wrapped.config == Bitmap.Config.HARDWARE) {
                    wrapped.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    wrapped
                }
            } finally {
                if (wrapped.config == Bitmap.Config.HARDWARE && !wrapped.isRecycled) {
                    wrapped.recycle()
                }
            }
        }

    private fun mergeScreenshots(
        screenshots: Map<Int, Pair<Bitmap, Rect>>,
        sortedWindows: List<ScreenshotWindow>,
        screenWidth: Int,
        screenHeight: Int,
    ): Bitmap? {
        var merged: Bitmap? = null
        return try {
            val output = Bitmap.createBitmap(screenWidth, screenHeight, Bitmap.Config.ARGB_8888)
            merged = output
            val canvas = Canvas(output)
            canvas.drawColor(Color.BLACK)
            val occlusionPaint = Paint().apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
            for (window in sortedWindows) {
                val pair = screenshots[window.id]
                if (pair == null) {
                    // Paint over failed upper windows so occluded lower content is never exposed.
                    canvas.drawRect(RectF(window.bounds), occlusionPaint)
                } else {
                    val (bmp, bounds) = pair
                    if (bmp.isRecycled) continue
                    val src = Rect(0, 0, bmp.width, bmp.height)
                    canvas.drawBitmap(bmp, src, RectF(bounds), null)
                }
            }
            output
        } catch (_: Throwable) {
            merged?.takeUnless(Bitmap::isRecycled)?.recycle()
            null
        }
    }

    private companion object {
        const val DISPLAY_TIMEOUT_MS = 2_500L
        const val WINDOW_TIMEOUT_MS = 2_000L
    }
}
