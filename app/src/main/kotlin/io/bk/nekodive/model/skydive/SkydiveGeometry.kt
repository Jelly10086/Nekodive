// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.skydive

import kotlin.math.max
import kotlin.math.roundToInt

data class SkydiveGeometry(
    val physicalWidth: Int,
    val physicalHeight: Int,
    val videoWidth: Int,
    val videoHeight: Int,
) {
    fun videoToPhysical(vx: Float, vy: Float): Pair<Float, Float> {
        val safeVw = videoWidth.coerceAtLeast(1).toFloat()
        val safeVh = videoHeight.coerceAtLeast(1).toFloat()
        val px = (vx.coerceIn(0f, safeVw) / safeVw) * physicalWidth.coerceAtLeast(1)
        val py = (vy.coerceIn(0f, safeVh) / safeVh) * physicalHeight.coerceAtLeast(1)
        return px to py
    }

    fun clampVideoPoint(vx: Float, vy: Float): Pair<Float, Float> =
        vx.coerceIn(0f, videoWidth.coerceAtLeast(1).toFloat()) to
            vy.coerceIn(0f, videoHeight.coerceAtLeast(1).toFloat())

    companion object {
        // 1536 long edge maps cleanly to 1536x1024 on 3:2 tablets, 1536x960 on 16:10, and 1536x864 on 16:9.
        const val DEFAULT_MAX_LONG_EDGE = 1536

        fun create(
            physicalWidth: Int,
            physicalHeight: Int,
            maxLongEdge: Int = DEFAULT_MAX_LONG_EDGE,
        ): SkydiveGeometry {
            val pw = physicalWidth.coerceAtLeast(16)
            val ph = physicalHeight.coerceAtLeast(16)
            val (vw, vh) = computeStreamSize(pw, ph, maxLongEdge)
            return SkydiveGeometry(
                physicalWidth = pw,
                physicalHeight = ph,
                videoWidth = vw,
                videoHeight = vh,
            )
        }

        fun computeStreamSize(
            physicalWidth: Int,
            physicalHeight: Int,
            maxLongEdge: Int = DEFAULT_MAX_LONG_EDGE,
        ): Pair<Int, Int> {
            val pw = physicalWidth.coerceAtLeast(16)
            val ph = physicalHeight.coerceAtLeast(16)
            val longEdge = max(pw, ph)
            val scale = if (longEdge > maxLongEdge) maxLongEdge.toDouble() / longEdge.toDouble() else 1.0
            val rawW = (pw * scale).roundToInt().coerceAtLeast(16)
            val rawH = (ph * scale).roundToInt().coerceAtLeast(16)
            return align16(rawW) to align16(rawH)
        }

        private fun align16(value: Int): Int =
            ((value + 8) / 16 * 16).coerceAtLeast(16)
    }
}
