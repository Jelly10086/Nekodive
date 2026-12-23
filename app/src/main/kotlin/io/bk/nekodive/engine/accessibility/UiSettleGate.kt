// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.accessibility

import android.os.SystemClock
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Adaptive wait parameters driven by accessibility UI change events.
 * Fast transitions return as soon as the screen goes quiet while active animations
 * or continuously ticking views remain bounded by [maxWaitMs].
 */
data class UiSettleProfile(
    val minWaitMs: Long,
    val firstEventWaitMs: Long,
    val quietWindowMs: Long,
    val maxWaitMs: Long,
) {
    companion object {
        val TAP = UiSettleProfile(
            minWaitMs = 28L,
            firstEventWaitMs = 100L,
            quietWindowMs = 65L,
            maxWaitMs = 260L,
        )
        val SWIPE = UiSettleProfile(
            minWaitMs = 70L,
            firstEventWaitMs = 160L,
            quietWindowMs = 90L,
            maxWaitMs = 360L,
        )
        val INPUT = UiSettleProfile(
            minWaitMs = 45L,
            firstEventWaitMs = 140L,
            quietWindowMs = 75L,
            maxWaitMs = 280L,
        )
        val LAUNCH = UiSettleProfile(
            minWaitMs = 90L,
            firstEventWaitMs = 220L,
            quietWindowMs = 100L,
            maxWaitMs = 460L,
        )
        val DEFAULT = UiSettleProfile(
            minWaitMs = 28L,
            firstEventWaitMs = 95L,
            quietWindowMs = 60L,
            maxWaitMs = 220L,
        )

        fun forTool(tool: String): UiSettleProfile = when (tool) {
            "tap", "tap_element", "long_press", "press_key" -> TAP
            "swipe", "scroll" -> SWIPE
            "type_text", "input_text", "replace_text" -> INPUT
            "launch_app" -> LAUNCH
            else -> DEFAULT
        }
    }
}

/** Tracks UI event sequences and blocks until the interface settles after an action. */
internal class UiSettleGate(
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var sequence = 0L
    private var lastEventAtMs = 0L

    fun currentSequence(): Long = lock.withLock { sequence }

    fun recordActivity(nowMs: Long = clockMs()) {
        lock.withLock {
            sequence++
            lastEventAtMs = nowMs
            changed.signalAll()
        }
    }

    fun awaitSettled(
        sinceSequence: Long,
        profile: UiSettleProfile,
    ): Long {
        val startedAt = clockMs()
        val recentThreshold = startedAt - RECENT_EVENT_WINDOW_MS
        val minDeadline = startedAt + profile.minWaitMs
        val firstEventDeadline = startedAt + profile.firstEventWaitMs
        val maxDeadline = startedAt + profile.maxWaitMs

        lock.withLock {
            while (true) {
                if (Thread.currentThread().isInterrupted) {
                    return (clockMs() - startedAt).coerceAtLeast(0L)
                }
                val now = clockMs()
                if (now >= maxDeadline) {
                    return (now - startedAt).coerceAtLeast(0L)
                }
                val hasFreshActivity = sequence > sinceSequence && lastEventAtMs >= recentThreshold
                val target = if (!hasFreshActivity) {
                    maxOf(minDeadline, firstEventDeadline)
                } else {
                    maxOf(minDeadline, lastEventAtMs + profile.quietWindowMs)
                }
                if (now >= target) {
                    return (now - startedAt).coerceAtLeast(0L)
                }
                val waitMs = minOf(target - now, maxDeadline - now)
                if (waitMs <= 0L) {
                    return (clockMs() - startedAt).coerceAtLeast(0L)
                }
                try {
                    changed.await(waitMs, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return (clockMs() - startedAt).coerceAtLeast(0L)
                }
            }
        }
    }

    companion object {
        private const val RECENT_EVENT_WINDOW_MS = 80L
    }
}

/** Tracks monotonic per-window content generations for staleness checks. */
internal class WindowContentGenerations {
    private val generations = HashMap<Int, Long>()

    @Synchronized
    fun advance(windowId: Int) {
        if (windowId < 0) return
        generations[windowId] = (generations[windowId] ?: 0L) + 1L
    }

    @Synchronized
    fun current(windowId: Int): Long = generations[windowId] ?: 0L

    @Synchronized
    fun remove(windowId: Int) {
        generations.remove(windowId)
    }

    @Synchronized
    fun clear() {
        generations.clear()
    }
}
