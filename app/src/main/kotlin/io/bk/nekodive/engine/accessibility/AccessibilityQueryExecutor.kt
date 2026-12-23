// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.accessibility

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs read-only accessibility Binder queries on a single bounded daemon worker.
 * Timed-out IPC cannot be interrupted at the kernel layer, so new queries fail fast
 * with [Result.Busy] until the previous query finishes and observes cancellation.
 */
internal class AccessibilityQueryExecutor : AutoCloseable {
    sealed interface Result<out T> {
        data class Completed<T>(val value: T) : Result<T>
        data class Failed(val error: Throwable) : Result<Nothing>
        data object Busy : Result<Nothing>
        data object TimedOut : Result<Nothing>
        data object Closed : Result<Nothing>
    }

    private class QueryContext(
        val isActive: () -> Boolean,
        val deadlineNanos: Long,
    ) {
        val cancelled = AtomicBoolean(false)
    }

    private val busy = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val currentQuery = ThreadLocal<QueryContext>()
    private val executor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(1),
        { runnable -> Thread(runnable, "nekodive-a11y-query").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )

    fun <T> query(
        timeoutMillis: Long,
        isActive: () -> Boolean = { true },
        block: () -> T,
    ): Result<T> {
        if (closed.get()) return Result.Closed
        if (Thread.currentThread().isInterrupted) return Result.TimedOut
        if (!busy.compareAndSet(false, true)) return Result.Busy
        val timeout = timeoutMillis.coerceAtLeast(1L)
        val context = QueryContext(
            isActive = isActive,
            deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout),
        )
        val task = FutureTask {
            currentQuery.set(context)
            try {
                ensureActive()
                block().also { ensureActive() }
            } finally {
                currentQuery.remove()
                busy.set(false)
            }
        }
        try {
            executor.execute(task)
        } catch (_: RejectedExecutionException) {
            busy.set(false)
            return if (closed.get()) Result.Closed else Result.Busy
        }
        return try {
            val result = task.get(timeout, TimeUnit.MILLISECONDS)
            if (closed.get()) Result.Closed else Result.Completed(result)
        } catch (_: TimeoutException) {
            context.cancelled.set(true)
            Result.TimedOut
        } catch (_: InterruptedException) {
            context.cancelled.set(true)
            Thread.currentThread().interrupt()
            Result.TimedOut
        } catch (error: ExecutionException) {
            if (error.cause is CancellationException) {
                Result.TimedOut
            } else {
                Result.Failed(error.cause ?: error)
            }
        }
    }

    /** Cooperative cancellation check invoked between remote node reads. */
    fun ensureActive() {
        val context = currentQuery.get() ?: return
        if (closed.get() ||
            context.cancelled.get() ||
            !context.isActive() ||
            System.nanoTime() >= context.deadlineNanos ||
            Thread.currentThread().isInterrupted
        ) {
            throw CancellationException("Accessibility query expired")
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            executor.shutdownNow()
        }
    }
}
