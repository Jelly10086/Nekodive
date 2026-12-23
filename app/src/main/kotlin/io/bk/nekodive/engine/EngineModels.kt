// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Point
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

enum class EngineTier {
    RootDaemon,
    Shizuku,
    Accessibility,
    None,
}

data class UiElementNode(
    val index: Int,
    val className: String,
    val text: String?,
    val contentDesc: String?,
    val viewId: String?,
    val boundsLeft: Int,
    val boundsTop: Int,
    val boundsRight: Int,
    val boundsBottom: Int,
    val clickable: Boolean,
    val editable: Boolean,
    val focused: Boolean,
    val scrollable: Boolean,
    val checked: Boolean,
    val longClickable: Boolean = false,
    val selected: Boolean = false,
    val hint: String? = null,
) {
    val centerX: Int
        get() = (boundsLeft + boundsRight) / 2

    val centerY: Int
        get() = (boundsTop + boundsBottom) / 2

    val width: Int
        get() = (boundsRight - boundsLeft).coerceAtLeast(0)

    val height: Int
        get() = (boundsBottom - boundsTop).coerceAtLeast(0)

    fun compactSummary(): String {
        val shortClass = className.substringAfterLast('.')
        val shortId = viewId?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        val flags = buildList(7) {
            if (clickable) add("click")
            if (longClickable) add("long_click")
            if (editable) add("edit")
            if (focused) add("focus")
            if (scrollable) add("scroll")
            if (checked) add("check")
            if (selected) add("selected")
        }
        return buildString {
            append("[#").append(index).append("] ").append(shortClass)
            if (shortId != null) append(" id=").append(shortId)
            text?.takeIf { it.isNotBlank() }?.let {
                append(" text=\"").append(sanitizeText(it)).append('"')
            } ?: hint?.takeIf { it.isNotBlank() }?.let {
                append(" hint=\"").append(sanitizeText(it)).append('"')
            }
            contentDesc?.takeIf { it.isNotBlank() && it != text }?.let {
                append(" desc=\"").append(sanitizeText(it)).append('"')
            }
            append(" [").append(boundsLeft).append(',').append(boundsTop)
                .append(',').append(boundsRight).append(',').append(boundsBottom).append(']')
            if (flags.isNotEmpty()) {
                append(' ').append(flags.joinToString(","))
            }
        }
    }

    companion object {
        private fun sanitizeText(raw: String): String {
            val collapsed = raw.replace('\n', ' ').replace('\r', ' ').replace('"', '\'').trim()
            return if (collapsed.length > 120) collapsed.take(117) + "..." else collapsed
        }
    }
}

data class ScreenObservation(
    val screenshotId: String,
    val jpegBytes: ByteArray?,
    val imageWidth: Int,
    val imageHeight: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val uiTreeText: String?,
    val elements: List<UiElementNode>,
    val focusedElement: String?,
    val topPackage: String?,
    val sensitiveReason: String?,
    val captureLatencyMs: Long,
    val backendUsed: EngineTier,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScreenObservation) return false
        return screenshotId == other.screenshotId &&
            jpegBytes.contentEquals(other.jpegBytes) &&
            imageWidth == other.imageWidth &&
            imageHeight == other.imageHeight &&
            physicalWidth == other.physicalWidth &&
            physicalHeight == other.physicalHeight &&
            uiTreeText == other.uiTreeText &&
            elements == other.elements &&
            focusedElement == other.focusedElement &&
            topPackage == other.topPackage &&
            sensitiveReason == other.sensitiveReason &&
            captureLatencyMs == other.captureLatencyMs &&
            backendUsed == other.backendUsed
    }

    override fun hashCode(): Int {
        var result = screenshotId.hashCode()
        result = 31 * result + (jpegBytes?.contentHashCode() ?: 0)
        result = 31 * result + imageWidth
        result = 31 * result + imageHeight
        result = 31 * result + physicalWidth
        result = 31 * result + physicalHeight
        result = 31 * result + (uiTreeText?.hashCode() ?: 0)
        result = 31 * result + elements.hashCode()
        result = 31 * result + (focusedElement?.hashCode() ?: 0)
        result = 31 * result + (topPackage?.hashCode() ?: 0)
        result = 31 * result + (sensitiveReason?.hashCode() ?: 0)
        result = 31 * result + captureLatencyMs.hashCode()
        result = 31 * result + backendUsed.hashCode()
        return result
    }
}

data class PermissionHealthState(
    val accessibilityEnabled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuGranted: Boolean = false,
    val shizukuBound: Boolean = false,
    val overlayGranted: Boolean = false,
    val notificationGranted: Boolean = false,
    val microphoneGranted: Boolean = false,
    val rootAvailable: Boolean = false,
    val rootDaemonAlive: Boolean = false,
    val activeTier: EngineTier = EngineTier.None,
    val lastCaptureLatencyMs: Long? = null,
    val virtualDisplaySupported: Boolean = false,
)

data class CapturedFrame(
    val jpegBytes: ByteArray,
    val imageWidth: Int,
    val imageHeight: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CapturedFrame) return false
        return jpegBytes.contentEquals(other.jpegBytes) &&
            imageWidth == other.imageWidth &&
            imageHeight == other.imageHeight &&
            physicalWidth == other.physicalWidth &&
            physicalHeight == other.physicalHeight
    }

    override fun hashCode(): Int {
        var result = jpegBytes.contentHashCode()
        result = 31 * result + imageWidth
        result = 31 * result + imageHeight
        result = 31 * result + physicalWidth
        result = 31 * result + physicalHeight
        return result
    }
}

internal object EngineImageCodec {
    fun encodeBitmapToJpeg(
        source: Bitmap,
        maxLongEdge: Int,
        quality: Int,
        maxBytes: Int = 0,
    ): CapturedFrame {
        val physW = source.width
        val physH = source.height
        val longEdge = max(physW, physH)
        val clampedMaxEdge = maxLongEdge.coerceAtLeast(160)
        val scaled = if (longEdge > clampedMaxEdge) {
            val ratio = clampedMaxEdge.toFloat() / longEdge.toFloat()
            val targetW = (physW * ratio).roundToInt().coerceAtLeast(1)
            val targetH = (physH * ratio).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        } else {
            source
        }

        val imgW = scaled.width
        val imgH = scaled.height
        var currentQuality = quality.coerceIn(30, 95)
        var bytes = compressJpeg(scaled, currentQuality)
        // Binder IPC buffers are limited to 1 MiB across a process; step down quality if capped.
        while (maxBytes > 0 && bytes.size > maxBytes && currentQuality > 35) {
            currentQuality = (currentQuality - 15).coerceAtLeast(35)
            bytes = compressJpeg(scaled, currentQuality)
        }

        if (scaled !== source) {
            scaled.recycle()
        }
        return CapturedFrame(
            jpegBytes = bytes,
            imageWidth = imgW,
            imageHeight = imgH,
            physicalWidth = physW,
            physicalHeight = physH,
        )
    }

    fun decodeJpegBounds(jpegBytes: ByteArray): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
        return opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
    }

    fun physicalDisplaySize(context: Context): Point {
        val wm = context.getSystemService(WindowManager::class.java)
        val bounds = wm.maximumWindowMetrics.bounds
        return Point(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1))
    }

    private fun compressJpeg(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }
}
