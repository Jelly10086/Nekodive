// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.os.IBinder
import android.os.OutcomeReceiver
import android.view.Display
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal data class PrivilegedBitmapResult(
    val bitmap: Bitmap,
    val method: String,
)

internal object PrivilegedCapture {

    private val componentRegex = Regex("([a-zA-Z0-9_.]+/[a-zA-Z0-9_.$]+)")

    fun captureDisplayBitmap(displayId: Int = Display.DEFAULT_DISPLAY): PrivilegedBitmapResult? {
        captureViaAndroid17ScreenCapture(displayId)?.let { return PrivilegedBitmapResult(it, "wm_screen_capture") }
        captureViaWindowManagerCaptureDisplay(displayId)?.let { return PrivilegedBitmapResult(it, "wm_capture_display") }
        if (displayId == Display.DEFAULT_DISPLAY) {
            captureViaLegacySurfaceControl()?.let { return PrivilegedBitmapResult(it, "surface_control") }
        }
        captureViaRawScreencap(displayId)?.let { return PrivilegedBitmapResult(it, "screencap_raw") }
        captureViaPngScreencap(displayId)?.let { return PrivilegedBitmapResult(it, "screencap_png") }
        return null
    }

    fun parseTopComponent(dumpsysOutput: String): String? {
        // Check resumed-activity lines first before falling back to focused app/window lines.
        val priorityTokens = listOf(
            "topResumedActivity=",
            "mResumedActivity:",
            "ResumedActivity:",
            "mFocusedApp=",
            "mCurrentFocus=",
        )
        for (token in priorityTokens) {
            for (line in dumpsysOutput.lineSequence()) {
                if (!line.contains(token)) continue
                val match = componentRegex.find(line) ?: continue
                val comp = match.groupValues[1]
                if (!comp.startsWith("com.android.systemui/")) {
                    return comp
                }
            }
        }
        return null
    }

    private fun captureViaAndroid17ScreenCapture(displayId: Int): Bitmap? {
        return try {
            val screenCaptureClass = Class.forName("android.window.ScreenCapture")
            val paramsClass = Class.forName("android.window.ScreenCapture\$ScreenCaptureParams")
            val builderClass = Class.forName("android.window.ScreenCapture\$ScreenCaptureParams\$Builder")
            val builder = builderClass.getDeclaredConstructor(Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
                .newInstance(displayId)
            val params = builderClass.getDeclaredMethod("build")
                .apply { isAccessible = true }
                .invoke(builder)

            val captureMethod = screenCaptureClass.getDeclaredMethod(
                "capture",
                paramsClass,
                Executor::class.java,
                OutcomeReceiver::class.java,
            ).apply { isAccessible = true }

            val latch = CountDownLatch(1)
            val resultRef = AtomicReference<Any?>()
            val receiver = object : OutcomeReceiver<Any, Throwable> {
                override fun onResult(result: Any) {
                    resultRef.set(result)
                    latch.countDown()
                }

                override fun onError(error: Throwable) {
                    latch.countDown()
                }
            }
            val directExecutor = Executor { command -> command.run() }
            captureMethod.invoke(null, params, directExecutor, receiver)

            if (!latch.await(4_000L, TimeUnit.MILLISECONDS)) return null
            val captureResult = resultRef.get() ?: return null
            val hwBuffer = captureResult.javaClass.getDeclaredMethod("getHardwareBuffer")
                .apply { isAccessible = true }
                .invoke(captureResult) as? HardwareBuffer ?: return null
            val colorSpace = captureResult.javaClass.getDeclaredMethod("getColorSpace")
                .apply { isAccessible = true }
                .invoke(captureResult) as? ColorSpace
            wrapHardwareBufferToSoftware(hwBuffer, colorSpace)
        } catch (_: Throwable) {
            null
        }
    }

    private fun captureViaWindowManagerCaptureDisplay(displayId: Int): Bitmap? {
        val wm = try {
            val wmg = Class.forName("android.view.WindowManagerGlobal")
            wmg.getDeclaredMethod("getWindowManagerService")
                .apply { isAccessible = true }
                .invoke(null)
        } catch (_: Throwable) {
            null
        } ?: return null

        // Android 17 moved internal capture args/listeners to ScreenCaptureInternal; 14-16 used ScreenCapture.
        val helperNames = listOf(
            "android.window.ScreenCaptureInternal",
            "android.window.ScreenCapture",
        )
        for (helperName in helperNames) {
            try {
                val scClass = Class.forName(helperName)
                val captureArgsClass = Class.forName("$helperName\$CaptureArgs")
                val listenerClass = Class.forName("$helperName\$ScreenCaptureListener")
                val syncListener = scClass.getDeclaredMethod("createSyncCaptureListener")
                    .apply { isAccessible = true }
                    .invoke(null) ?: continue
                val captureDisplay = wm.javaClass.getMethod(
                    "captureDisplay",
                    Int::class.javaPrimitiveType,
                    captureArgsClass,
                    listenerClass,
                )
                captureDisplay.invoke(wm, displayId, null, syncListener)
                val bufferObj = syncListener.javaClass.getDeclaredMethod("getBuffer")
                    .apply { isAccessible = true }
                    .invoke(syncListener) ?: continue
                extractScreenshotHardwareBuffer(bufferObj)?.let { return it }
            } catch (_: Throwable) {
                // Try next framework class variant.
            }
        }
        return null
    }

    // Invoked only from privileged root/shell processes where hidden API restrictions are bypassed.
    @SuppressLint("BlockedPrivateApi")
    private fun captureViaLegacySurfaceControl(): Bitmap? {
        return try {
            val surfaceControl = Class.forName("android.view.SurfaceControl")
            val token = resolveLegacyDisplayToken(surfaceControl) ?: return null
            val argsClass = Class.forName("android.view.SurfaceControl\$DisplayCaptureArgs")
            val builderClass = Class.forName("android.view.SurfaceControl\$DisplayCaptureArgs\$Builder")
            val builder = builderClass.getDeclaredConstructor(IBinder::class.java)
                .apply { isAccessible = true }
                .newInstance(token)
            val args = builderClass.getDeclaredMethod("build")
                .apply { isAccessible = true }
                .invoke(builder)
            val bufferObj = surfaceControl.getDeclaredMethod("captureDisplay", argsClass)
                .apply { isAccessible = true }
                .invoke(null, args) ?: return null
            extractScreenshotHardwareBuffer(bufferObj)
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveLegacyDisplayToken(surfaceControl: Class<*>): IBinder? {
        return try {
            val getIds = surfaceControl.getDeclaredMethod("getPhysicalDisplayIds")
                .apply { isAccessible = true }
            val ids = getIds.invoke(null) as? LongArray
            if (ids != null && ids.isNotEmpty()) {
                val getToken = surfaceControl.getDeclaredMethod(
                    "getPhysicalDisplayToken",
                    Long::class.javaPrimitiveType,
                ).apply { isAccessible = true }
                getToken.invoke(null, ids[0]) as? IBinder
            } else {
                null
            }
        } catch (_: Throwable) {
            try {
                surfaceControl.getDeclaredMethod("getInternalDisplayToken")
                    .apply { isAccessible = true }
                    .invoke(null) as? IBinder
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun extractScreenshotHardwareBuffer(screenshotHardwareBuffer: Any): Bitmap? {
        return try {
            val asBitmap = screenshotHardwareBuffer.javaClass.getDeclaredMethod("asBitmap")
                .apply { isAccessible = true }
            val hwBitmap = asBitmap.invoke(screenshotHardwareBuffer) as? Bitmap ?: return null
            val soft = if (hwBitmap.config == Bitmap.Config.HARDWARE) {
                hwBitmap.copy(Bitmap.Config.ARGB_8888, false).also { hwBitmap.recycle() }
            } else {
                hwBitmap
            }
            try {
                val getHwBuf = screenshotHardwareBuffer.javaClass.getDeclaredMethod("getHardwareBuffer")
                    .apply { isAccessible = true }
                (getHwBuf.invoke(screenshotHardwareBuffer) as? AutoCloseable)?.close()
            } catch (_: Throwable) {
            }
            soft
        } catch (_: Throwable) {
            null
        }
    }

    private fun wrapHardwareBufferToSoftware(
        hwBuffer: HardwareBuffer,
        colorSpace: ColorSpace?,
    ): Bitmap? {
        return try {
            val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace) ?: return null
            val soft = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
            hwBitmap.recycle()
            soft
        } catch (_: Throwable) {
            null
        } finally {
            try {
                hwBuffer.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun captureViaRawScreencap(displayId: Int): Bitmap? {
        val argv = if (displayId == Display.DEFAULT_DISPLAY) {
            listOf("screencap")
        } else {
            listOf("screencap", "-d", displayId.toString())
        }
        val raw = readProcessStdout(argv, 10_000L) ?: return null
        if (raw.size < 16) return null
        val header = ByteBuffer.wrap(raw, 0, 16).order(ByteOrder.LITTLE_ENDIAN)
        val width = header.int
        val height = header.int
        val format = header.int
        // PIXEL_FORMAT_RGBA_8888 = 1; skip raw decode for non-RGBA formats.
        if (width <= 0 || height <= 0 || width > 16384 || height > 16384 || format != 1) {
            return null
        }
        val expectedBytesLong = width.toLong() * height.toLong() * 4L
        if (expectedBytesLong > Int.MAX_VALUE.toLong()) return null
        val expectedBytes = expectedBytesLong.toInt()
        val headerSize = when (raw.size - expectedBytes) {
            16 -> 16
            12 -> 12
            else -> return null
        }
        return try {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(raw, headerSize, expectedBytes))
            bitmap
        } catch (_: Throwable) {
            null
        }
    }

    private fun captureViaPngScreencap(displayId: Int): Bitmap? {
        val argv = if (displayId == Display.DEFAULT_DISPLAY) {
            listOf("screencap", "-p")
        } else {
            listOf("screencap", "-p", "-d", displayId.toString())
        }
        val raw = readProcessStdout(argv, 12_000L) ?: return null
        if (raw.isEmpty()) return null
        return try {
            BitmapFactory.decodeByteArray(raw, 0, raw.size)
        } catch (_: Throwable) {
            null
        }
    }

    private fun readProcessStdout(argv: List<String>, timeoutMs: Long): ByteArray? {
        val process = try {
            ProcessBuilder(argv).start()
        } catch (_: Throwable) {
            return null
        }
        return try {
            val bytes = ByteArrayOutputStream(512 * 1024)
            process.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    bytes.write(buf, 0, n)
                }
            }
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                return null
            }
            if (process.exitValue() != 0) return null
            bytes.toByteArray()
        } catch (_: Throwable) {
            process.destroyForcibly()
            null
        }
    }
}
