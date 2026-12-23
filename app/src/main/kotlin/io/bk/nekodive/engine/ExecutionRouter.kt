// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import io.bk.nekodive.data.DisplayTarget
import io.bk.nekodive.engine.accessibility.NekoDiveAccessibilityService
import io.bk.nekodive.engine.accessibility.ScrollAmount
import io.bk.nekodive.engine.accessibility.ScrollDirection
import io.bk.nekodive.engine.accessibility.UiTreeDiffEngine
import io.bk.nekodive.engine.root.RootDaemonBackend
import io.bk.nekodive.engine.shizuku.ShizukuBackend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

internal object EngineBackendRegistry {
    @Volatile
    private var shizukuInstance: ShizukuBackend? = null

    @Volatile
    private var rootDaemonInstance: RootDaemonBackend? = null

    @Volatile
    var lastCaptureLatencyMs: Long? = null

    @Synchronized
    fun shizuku(context: Context): ShizukuBackend {
        return shizukuInstance ?: ShizukuBackend(context.applicationContext).also {
            shizukuInstance = it
        }
    }

    @Synchronized
    fun rootDaemon(context: Context): RootDaemonBackend {
        return rootDaemonInstance ?: RootDaemonBackend(context.applicationContext).also {
            rootDaemonInstance = it
        }
    }
}

class ExecutionRouter(
    context: Context,
    val shizukuBackend: ShizukuBackend = EngineBackendRegistry.shizuku(context),
    val rootDaemonBackend: RootDaemonBackend = EngineBackendRegistry.rootDaemon(context),
) {
    private data class ScreenshotGeometry(
        val imageWidth: Int,
        val imageHeight: Int,
        val physicalWidth: Int,
        val physicalHeight: Int,
    )

    private data class InstalledAppEntry(
        val label: String,
        val packageName: String,
        val normalizedLabel: String,
        val normalizedPackage: String,
        val packageSegments: Set<String>,
    )

    private val appContext = context.applicationContext
    private val actionMutex = Mutex()
    private val diffEngine = UiTreeDiffEngine()
    // Dedicated scope so a slow Binder IPC call in accessibility capture cannot stall coroutineScope exit.
    private val a11yScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val a11yInFlight = AtomicBoolean(false)
    private val visualScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val geometryCache = HashMap<String, ScreenshotGeometry>()
    private var lastObservedElements: List<UiElementNode> = emptyList()

    @Volatile
    private var lastKnownTopPackage: String? = null

    private val installedAppsLock = Any()

    @Volatile
    private var installedAppsCache: List<InstalledAppEntry> = emptyList()

    @Volatile
    private var installedAppsCacheTimeMs: Long = 0L

    private val cancelledTurns: MutableSet<String> =
        Collections.synchronizedSet(LinkedHashSet())

    @Volatile
    var rootAccelerationEnabled: Boolean = true

    @Volatile
    var uiTreeDiffEnabled: Boolean = true

    @Volatile
    var displayTarget: DisplayTarget = DisplayTarget.MainScreen

    @Volatile
    var activeDisplayId: Int = Display.DEFAULT_DISPLAY
        private set

    @Volatile
    private var virtualDisplayWidth: Int = 0

    @Volatile
    private var virtualDisplayHeight: Int = 0

    @Volatile
    var onActionVisual: ((x: Float, y: Float, isClick: Boolean) -> Unit)? = null

    fun activeTier(): EngineTier {
        if (rootAccelerationEnabled && rootDaemonBackend.isAlive) {
            return EngineTier.RootDaemon
        }
        if (shizukuBackend.isBound || shizukuBackend.isPermissionGranted()) {
            return EngineTier.Shizuku
        }
        if (NekoDiveAccessibilityService.isRunning) {
            return EngineTier.Accessibility
        }
        return EngineTier.None
    }

    fun resetUiTreeDiff() {
        diffEngine.reset()
    }

    suspend fun ensureVirtualDisplay(): Int? {
        if (!rootAccelerationEnabled) return null
        if (!rootDaemonBackend.ensureConnected(allowSpawn = true)) return null
        val phys = EngineImageCodec.physicalDisplaySize(appContext)
        val width = phys.x.coerceAtLeast(720).coerceAtMost(1440)
        val height = phys.y.coerceAtLeast(1080).coerceAtMost(2400)
        val dpi = appContext.resources.displayMetrics.densityDpi.coerceIn(160, 560)
        val id = rootDaemonBackend.createVirtualDisplay(width, height, dpi) ?: return null
        activeDisplayId = id
        virtualDisplayWidth = width
        virtualDisplayHeight = height
        return id
    }

    suspend fun releaseVirtualDisplay() {
        activeDisplayId = Display.DEFAULT_DISPLAY
        virtualDisplayWidth = 0
        virtualDisplayHeight = 0
        rootDaemonBackend.releaseVirtualDisplay()
    }

    private suspend fun resolveTargetDisplayIdLocked(): Int {
        if (displayTarget != DisplayTarget.VirtualDisplay) {
            if (activeDisplayId != Display.DEFAULT_DISPLAY) {
                releaseVirtualDisplay()
            }
            return Display.DEFAULT_DISPLAY
        }
        val existing = activeDisplayId
        if (existing != Display.DEFAULT_DISPLAY && rootDaemonBackend.isAlive) {
            return existing
        }
        return ensureVirtualDisplay() ?: Display.DEFAULT_DISPLAY
    }

    suspend fun observe(
        includeScreenshot: Boolean = true,
        useUiTreeDiff: Boolean = uiTreeDiffEnabled,
        maxLongEdge: Int = DEFAULT_MAX_LONG_EDGE,
        jpegQuality: Int = DEFAULT_JPEG_QUALITY,
        turnId: Long? = null,
        includeUiTree: Boolean = true,
        uiTreeTimeoutMs: Long = DEFAULT_UI_TREE_TIMEOUT_MS,
    ): ScreenObservation = actionMutex.withLock {
        val startMs = SystemClock.elapsedRealtime()
        val targetDisplayId = resolveTargetDisplayIdLocked()
        val isVirtual = targetDisplayId != Display.DEFAULT_DISPLAY
        val displaySize = if (isVirtual && virtualDisplayWidth > 0 && virtualDisplayHeight > 0) {
            android.graphics.Point(virtualDisplayWidth, virtualDisplayHeight)
        } else {
            EngineImageCodec.physicalDisplaySize(appContext)
        }

        val shouldCapture = includeScreenshot && !isTurnCancelled(turnId)
        val shouldA11y = includeUiTree &&
            NekoDiveAccessibilityService.isRunning && !isTurnCancelled(turnId)
        // Reserve headroom so captureUiSnapshot() exits and delivers partial elements before timeout fires.
        val a11yBudgetMs = if (uiTreeTimeoutMs > 0L) {
            val headroom = minOf(A11Y_INTERNAL_HEADROOM_MS, uiTreeTimeoutMs / 4L)
            (uiTreeTimeoutMs - headroom).coerceAtLeast(1L)
        } else {
            DEFAULT_MAX_A11Y_BUDGET_MS
        }
        var a11yStartMs = 0L
        var a11yState = if (!includeUiTree) "skip" else "none"
        val a11yDeferred: CompletableDeferred<Pair<io.bk.nekodive.engine.accessibility.AccessibilityUiSnapshot?, Long>>? =
            if (shouldA11y) {
                if (a11yInFlight.compareAndSet(false, true)) {
                    a11yStartMs = SystemClock.elapsedRealtime()
                    CompletableDeferred<Pair<io.bk.nekodive.engine.accessibility.AccessibilityUiSnapshot?, Long>>().also { deferred ->
                        a11yScope.launch {
                            val t0 = SystemClock.elapsedRealtime()
                            var result: Pair<io.bk.nekodive.engine.accessibility.AccessibilityUiSnapshot?, Long> =
                                null to 0L
                            try {
                                val snap = NekoDiveAccessibilityService.instance?.captureUiSnapshot(
                                    maxDurationMs = a11yBudgetMs,
                                    displayId = targetDisplayId,
                                )
                                result = snap to (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
                            } catch (_: Throwable) {
                                result = null to (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
                            } finally {
                                a11yInFlight.set(false)
                                deferred.complete(result)
                            }
                        }
                    }
                } else {
                    a11yState = "busy"
                    null
                }
            } else {
                null
            }

        val primaryResult = if (shouldCapture) {
            withContext(Dispatchers.IO) {
                val t0 = SystemClock.elapsedRealtime()
                var captured: CapturedFrame? = null
                var used = EngineTier.None
                if (rootAccelerationEnabled && rootDaemonBackend.ensureConnected(allowSpawn = false)) {
                    captured = rootDaemonBackend.captureScreenJpeg(maxLongEdge, jpegQuality, targetDisplayId)
                    if (captured != null) used = EngineTier.RootDaemon
                }
                if (!isVirtual && captured == null && shizukuBackend.isPermissionGranted()) {
                    captured = shizukuBackend.captureScreenJpeg(maxLongEdge, jpegQuality)
                    if (captured != null) used = EngineTier.Shizuku
                }
                Triple(captured, used, (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L))
            }
        } else {
            Triple(null, EngineTier.None, 0L)
        }

        var frame = primaryResult.first
        var backendUsed = primaryResult.second
        var captureMs = primaryResult.third
        var a11ySnapshot: io.bk.nekodive.engine.accessibility.AccessibilityUiSnapshot? = null
        var a11yMs = 0L

        if (a11yDeferred != null) {
            if (frame != null && uiTreeTimeoutMs > 0L) {
                val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
                val remainingMs = (uiTreeTimeoutMs - elapsedMs).coerceAtLeast(0L)
                val settled = when {
                    a11yDeferred.isCompleted -> a11yDeferred.await()
                    remainingMs > 0L -> withTimeoutOrNull(remainingMs) { a11yDeferred.await() }
                    else -> null
                }
                if (settled != null) {
                    a11ySnapshot = settled.first
                    a11yMs = settled.second
                    a11yState = if (a11ySnapshot != null) "ok" else "empty"
                } else {
                    a11yMs = (SystemClock.elapsedRealtime() - a11yStartMs).coerceAtLeast(0L)
                    a11yState = "timeout"
                }
            } else {
                val settled = a11yDeferred.await()
                a11ySnapshot = settled.first
                a11yMs = settled.second
                a11yState = if (a11ySnapshot != null) "ok" else "empty"
            }
        }

        if (shouldCapture && frame == null && !isTurnCancelled(turnId)) {
            val a11y = NekoDiveAccessibilityService.instance
            if (a11y != null) {
                val t0 = SystemClock.elapsedRealtime()
                frame = withContext(Dispatchers.IO) {
                    a11y.captureScreenshotJpeg(
                        maxLongEdge = maxLongEdge,
                        quality = jpegQuality,
                        displayId = targetDisplayId,
                        excludeOwnOverlays = !isVirtual,
                    )
                }
                captureMs += (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
                if (frame != null) backendUsed = EngineTier.Accessibility
            }
        }
        if (backendUsed == EngineTier.None && a11ySnapshot != null) {
            backendUsed = EngineTier.Accessibility
        }

        val cachedA11yPkg = if (!isVirtual) NekoDiveAccessibilityService.instance?.cachedTopPackage else null
        val topPackage = a11ySnapshot?.topPackage
            ?: cachedA11yPkg
            ?: lastKnownTopPackage
            ?: resolveTopPackageFallback()
        if (!topPackage.isNullOrBlank()) {
            lastKnownTopPackage = topPackage
        }
        val elements = a11ySnapshot?.elements ?: emptyList()
        val uiTreeText = if (a11ySnapshot != null) {
            diffEngine.format(elements, topPackage, useUiTreeDiff)
        } else {
            null
        }
        val sensitiveReason = a11ySnapshot?.sensitiveReason
            ?: NekoDiveAccessibilityService.resolveSensitivePackageReason(appContext, topPackage)

        val physW = frame?.physicalWidth?.takeIf { it > 0 } ?: displaySize.x
        val physH = frame?.physicalHeight?.takeIf { it > 0 } ?: displaySize.y
        val imgW = frame?.imageWidth?.takeIf { it > 0 } ?: physW
        val imgH = frame?.imageHeight?.takeIf { it > 0 } ?: physH
        val screenshotId = UUID.randomUUID().toString()

        geometryCache.clear()
        geometryCache[screenshotId] = ScreenshotGeometry(
            imageWidth = imgW,
            imageHeight = imgH,
            physicalWidth = physW,
            physicalHeight = physH,
        )
        lastObservedElements = elements

        val latencyMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
        if (frame != null) {
            EngineBackendRegistry.lastCaptureLatencyMs = latencyMs
        }
        Log.i(
            "ObserveTiming",
            "captureMs=$captureMs a11yMs=$a11yMs a11y=$a11yState totalMs=$latencyMs backend=$backendUsed bytes=${frame?.jpegBytes?.size ?: 0} elements=${elements.size}",
        )

        ScreenObservation(
            screenshotId = screenshotId,
            jpegBytes = frame?.jpegBytes,
            imageWidth = imgW,
            imageHeight = imgH,
            physicalWidth = physW,
            physicalHeight = physH,
            uiTreeText = uiTreeText,
            elements = elements,
            focusedElement = a11ySnapshot?.focusedElement,
            topPackage = topPackage,
            sensitiveReason = sensitiveReason,
            captureLatencyMs = latencyMs,
            backendUsed = backendUsed,
        )
    }

    fun isLikelyBrowserOrGamePackage(pkg: String?): Boolean {
        val raw = pkg?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val lower = raw.lowercase(Locale.ROOT)
        if (lower in KNOWN_BROWSER_PACKAGES) return true
        return BROWSER_OR_GAME_TOKENS.any { lower.contains(it) }
    }

    suspend fun tap(
        x: Float,
        y: Float,
        screenshotId: String? = null,
        turnId: Long? = null,
    ): Boolean {
        if (isTurnCancelled(turnId)) return false
        return actionMutex.withLock {
            if (isTurnCancelled(turnId)) return@withLock false
            val target = resolvePhysicalPoint(x, y, screenshotId)
            if (target == null) {
                invalidateObservationCacheLocked()
                return@withLock false
            }
            val (px, py) = target
            try {
                val targetDisplayId = resolveTargetDisplayIdLocked()
                if (targetDisplayId == Display.DEFAULT_DISPLAY) {
                    emitActionVisual(px, py, true)
                }
                executeTapLocked(px, py, targetDisplayId)
            } finally {
                invalidateObservationCacheLocked()
            }
        }
    }

    suspend fun tap(
        x: Int,
        y: Int,
        screenshotId: String? = null,
        turnId: Long? = null,
    ): Boolean = tap(x.toFloat(), y.toFloat(), screenshotId, turnId)

    suspend fun tapElement(
        index: Int,
        turnId: Long? = null,
    ): Boolean {
        if (isTurnCancelled(turnId)) return false
        return actionMutex.withLock {
            if (isTurnCancelled(turnId)) return@withLock false
            val node = lastObservedElements.firstOrNull { it.index == index }
                ?: lastObservedElements.getOrNull(index)
            if (node == null) {
                invalidateObservationCacheLocked()
                return@withLock false
            }
            val px = node.centerX.toFloat()
            val py = node.centerY.toFloat()
            try {
                val targetDisplayId = resolveTargetDisplayIdLocked()
                if (targetDisplayId == Display.DEFAULT_DISPLAY) {
                    emitActionVisual(px, py, true)
                }
                // Prefer direct semantic ACTION_CLICK when a verified accessibility snapshot node exists.
                val a11y = NekoDiveAccessibilityService.instance
                if (a11y != null) {
                    val result = withContext(Dispatchers.IO) { a11y.clickSnapshotNode(index) }
                    if (result.ok) return@withLock true
                    if (result.outcomeUnknown) return@withLock false
                }
                executeTapLocked(px, py, targetDisplayId)
            } finally {
                invalidateObservationCacheLocked()
            }
        }
    }

    suspend fun longPress(
        x: Float,
        y: Float,
        durationMs: Long = 600L,
        screenshotId: String? = null,
        turnId: Long? = null,
    ): Boolean {
        if (isTurnCancelled(turnId)) return false
        val clamped = durationMs.coerceIn(300L, 3_000L)
        return actionMutex.withLock {
            if (isTurnCancelled(turnId)) return@withLock false
            val target = resolvePhysicalPoint(x, y, screenshotId)
            if (target == null) {
                invalidateObservationCacheLocked()
                return@withLock false
            }
            val (px, py) = target
            try {
                val targetDisplayId = resolveTargetDisplayIdLocked()
                if (targetDisplayId == Display.DEFAULT_DISPLAY) {
                    emitActionVisual(px, py, true)
                }
                val a11y = NekoDiveAccessibilityService.instance
                if (a11y != null &&
                    withContext(Dispatchers.IO) { a11y.longPress(px, py, clamped, targetDisplayId) }
                ) {
                    return@withLock true
                }
                executeSwipeLocked(px, py, px, py, clamped, targetDisplayId)
            } finally {
                invalidateObservationCacheLocked()
            }
        }
    }

    suspend fun longPressElement(
        index: Int,
        durationMs: Long = 600L,
        turnId: Long? = null,
    ): Boolean {
        if (isTurnCancelled(turnId)) return false
        val clamped = durationMs.coerceIn(300L, 3_000L)
        return actionMutex.withLock {
            if (isTurnCancelled(turnId)) return@withLock false
            val node = lastObservedElements.firstOrNull { it.index == index }
                ?: lastObservedElements.getOrNull(index)
            if (node == null) {
                invalidateObservationCacheLocked()
                return@withLock false
            }
            val px = node.centerX.toFloat()
            val py = node.centerY.toFloat()
            try {
                val targetDisplayId = resolveTargetDisplayIdLocked()
                if (targetDisplayId == Display.DEFAULT_DISPLAY) {
                    emitActionVisual(px, py, true)
                }
                val a11y = NekoDiveAccessibilityService.instance
                if (a11y != null) {
                    val result = withContext(Dispatchers.IO) { a11y.longClickSnapshotNode(index, clamped) }
                    if (result.ok) return@withLock true
                    if (result.outcomeUnknown) return@withLock false
                }
                executeSwipeLocked(px, py, px, py, clamped, targetDisplayId)
            } finally {
                invalidateObservationCacheLocked()
            }
        }
    }

    suspend fun scroll(
        direction: String,
        index: Int? = null,
        amount: String = "page",
        turnId: Long? = null,
    ): Boolean {
        if (isTurnCancelled(turnId)) return false
        val parsedDirection = ScrollDirection.parse(direction) ?: return false
        val parsedAmount = ScrollAmount.parse(amount) ?: ScrollAmount.PAGE
        return actionMutex.withLock {
            if (isTurnCancelled(turnId)) return@withLock false
            try {
                val targetDisplayId = resolveTargetDisplayIdLocked()
                val a11y = NekoDiveAccessibilityService.instance
                if (a11y != null) {
                    val result = withContext(Dispatchers.IO) {
                        if (index != null) {
                            a11y.scrollSnapshotNode(index, parsedDirection, parsedAmount)
                        } else {
                            a11y.scrollCurrent(parsedDirection, parsedAmount, targetDisplayId)
                        }
                    }
                    if (result.ok) return@withLock true
                    if (result.code == io.bk.nekodive.engine.accessibility.NodeActionResult.CODE_OUTCOME_UNKNOWN) {
                        return@withLock false
                    }
                    // Never fall back to gesture swipe when a node only supports the opposite axis.
                    if (result.code == "AXIS_MISMATCH") return@withLock false
                }
                val phys = if (targetDisplayId != Display.DEFAULT_DISPLAY &&
                    virtualDisplayWidth > 0 && virtualDisplayHeight > 0
                ) {
                    android.graphics.Rect(0, 0, virtualDisplayWidth, virtualDisplayHeight)
                } else {
                    val p = EngineImageCodec.physicalDisplaySize(appContext)
                    android.graphics.Rect(0, 0, p.x, p.y)
                }
                val bounds = index?.let { idx ->
                    lastObservedElements.firstOrNull { it.index == idx }?.let {
                        android.graphics.Rect(it.boundsLeft, it.boundsTop, it.boundsRight, it.boundsBottom)
                    }
                } ?: phys
                val gesture = parsedDirection.gestureWithin(bounds, parsedAmount) ?: return@withLock false
                executeSwipeLocked(
                    gesture.start.x.toFloat(),
                    gesture.start.y.toFloat(),
                    gesture.end.x.toFloat(),
                    gesture.end.y.toFloat(),
                    280L,
                    targetDisplayId,
                )
            } finally {
                invalidateObservationCacheLocked()
            }
        }
    }

    fun currentUiActivitySequence(): Long =
        NekoDiveAccessibilityService.instance?.currentUiActivitySequence() ?: 0L

    suspend fun awaitUiSettle(sinceSequence: Long, tool: String): Long? {
        val a11y = NekoDiveAccessibilityService.instance ?: return null
        return withContext(Dispatchers.IO) {
            a11y.awaitUiSettle(sinceSequence, tool)
        }
    }

    suspend fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 320L,
        screenshotId: String? = null,
        turnId: Long? = null,
    ): Boolean {
        if (isTurnCancelled(turnId)) return false
        return actionMutex.withLock {
            if (isTurnCancelled(turnId)) return@withLock false
            val start = resolvePhysicalPoint(x1, y1, screenshotId)
            val end = resolvePhysicalPoint(x2, y2, screenshotId)
            if (start == null || end == null) {
                invalidateObservationCacheLocked()
                return@withLock false
            }
            val (px1, py1) = start
            val (px2, py2) = end
            try {
                val targetDisplayId = resolveTargetDisplayIdLocked()
                if (targetDisplayId == Display.DEFAULT_DISPLAY) {
                    emitActionVisual(px1, py1, false)
                }
                val ok = executeSwipeLocked(px1, py1, px2, py2, durationMs, targetDisplayId)
                if (targetDisplayId == Display.DEFAULT_DISPLAY) {
                    emitActionVisual(px2, py2, false)
                }
                ok
            } finally {
                invalidateObservationCacheLocked()
            }
        }
    }

    suspend fun swipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long = 320L,
        screenshotId: String? = null,
        turnId: Long? = null,
    ): Boolean = swipe(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), durationMs, screenshotId, turnId)

    suspend fun pressKey(
        key: String,
        turnId: Long? = null,
    ): Boolean {
        val normalized = key.trim().uppercase(Locale.ROOT)
        if (normalized == "QUICK_SETTINGS" ||
            normalized == "DISMISS_NOTIFICATIONS" ||
            normalized == "DISMISS_NOTIFICATION_SHADE" ||
            normalized == "CLOSE_NOTIFICATIONS"
        ) {
            if (isTurnCancelled(turnId)) return false
            return actionMutex.withLock {
                if (isTurnCancelled(turnId)) return@withLock false
                try {
                    val a11y = NekoDiveAccessibilityService.instance ?: return@withLock false
                    withContext(Dispatchers.IO) { a11y.performGlobalActionByName(normalized).ok }
                } finally {
                    invalidateObservationCacheLocked()
                }
            }
        }
        val code = resolveKeyCode(key) ?: return false
        return pressKey(code, turnId)
    }

    suspend fun pressKey(
        keyCode: Int,
        turnId: Long? = null,
    ): Boolean {
        if (isTurnCancelled(turnId)) return false
        return actionMutex.withLock {
            if (isTurnCancelled(turnId)) return@withLock false
            try {
                val targetDisplayId = resolveTargetDisplayIdLocked()
                if (rootAccelerationEnabled && rootDaemonBackend.ensureConnected(allowSpawn = false)) {
                    if (rootDaemonBackend.pressKey(keyCode, targetDisplayId)) return@withLock true
                }
                if (targetDisplayId == Display.DEFAULT_DISPLAY && shizukuBackend.isPermissionGranted() && shizukuBackend.pressKey(keyCode)) {
                    return@withLock true
                }
                if (targetDisplayId == Display.DEFAULT_DISPLAY) {
                    val a11y = NekoDiveAccessibilityService.instance
                    if (a11y != null) {
                        if (keyCode == KeyEvent.KEYCODE_ENTER &&
                            withContext(Dispatchers.IO) { a11y.imeEnter(targetDisplayId).ok }
                        ) {
                            return@withLock true
                        }
                        if (withContext(Dispatchers.IO) { a11y.performKeyAction(keyCode) }) {
                            return@withLock true
                        }
                    }
                    false
                } else {
                    false
                }
            } finally {
                invalidateObservationCacheLocked()
            }
        }
    }

    suspend fun typeText(
        text: String,
        turnId: Long? = null,
    ): Boolean {
        if (isTurnCancelled(turnId)) return false
        return actionMutex.withLock {
            if (isTurnCancelled(turnId)) return@withLock false
            try {
                val targetDisplayId = resolveTargetDisplayIdLocked()
                val hasNonAscii = text.any { it.code < 32 || it.code > 126 }
                val a11y = NekoDiveAccessibilityService.instance
                // Non-ASCII text requires Accessibility ACTION_SET_TEXT / ACTION_PASTE since `input text` drops Unicode.
                if (hasNonAscii && a11y != null &&
                    withContext(Dispatchers.IO) { a11y.inputTextOrPaste(text, targetDisplayId) }
                ) {
                    return@withLock true
                }
                if (!hasNonAscii) {
                    if (rootAccelerationEnabled && rootDaemonBackend.ensureConnected(allowSpawn = false)) {
                        if (rootDaemonBackend.inputText(text, targetDisplayId)) return@withLock true
                    }
                    if (targetDisplayId == Display.DEFAULT_DISPLAY && shizukuBackend.isPermissionGranted() && shizukuBackend.inputText(text)) {
                        return@withLock true
                    }
                }
                if (a11y != null) {
                    withContext(Dispatchers.IO) { a11y.inputTextOrPaste(text, targetDisplayId) }
                } else {
                    false
                }
            } finally {
                invalidateObservationCacheLocked()
            }
        }
    }

    suspend fun resolveAppCandidates(query: String, limit: Int = 5): List<Pair<String, String>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) return emptyList()

        val normalizedQuery = trimmed.lowercase(Locale.ROOT)
        val expandedTerms = expandAliasTerms(normalizedQuery)

        val cached = getInstalledApps(forceRefresh = false)
        var matches = rankAppCandidates(cached, normalizedQuery, expandedTerms, limit)
        if (matches.isEmpty()) {
            val cacheAgeMs = SystemClock.elapsedRealtime() - installedAppsCacheTimeMs
            if (cached.isEmpty() || cacheAgeMs >= APP_CACHE_MISS_REFRESH_MIN_MS) {
                val refreshed = getInstalledApps(forceRefresh = true)
                matches = rankAppCandidates(refreshed, normalizedQuery, expandedTerms, limit)
            }
        }
        return matches
    }

    suspend fun launchApp(
        packageName: String,
        turnId: Long? = null,
    ): Boolean {
        val trimmed = packageName.trim()
        if (trimmed.isEmpty() || isTurnCancelled(turnId)) return false
        return actionMutex.withLock {
            if (isTurnCancelled(turnId)) return@withLock false
            try {
                val targetDisplayId = resolveTargetDisplayIdLocked()
                val isPackageSyntax = PACKAGE_NAME_REGEX.matches(trimmed)

                val knownApps = getInstalledApps(forceRefresh = false)
                val exactKnown = isPackageSyntax && knownApps.any { it.packageName == trimmed }
                if (exactKnown) {
                    if (launchDirectLocked(trimmed, targetDisplayId)) return@withLock true
                }

                // Skip slow shell launch attempts for app labels, aliases, or non-installed guesses
                // by resolving directly against cached launchable apps.
                val candidates = resolveAppCandidates(trimmed, limit = 5)
                var failedCandidateLaunches = 0
                for ((_, candidatePkg) in candidates) {
                    if (isTurnCancelled(turnId)) return@withLock false
                    if (exactKnown && candidatePkg == trimmed) continue
                    if (launchDirectLocked(candidatePkg, targetDisplayId)) return@withLock true
                    failedCandidateLaunches++
                    if (failedCandidateLaunches >= MAX_FAILED_CANDIDATE_LAUNCHES) break
                }

                // Only fall through to a direct shell launch for dotted package names that
                // PackageManager actually resolves as launchable, so uninstalled guesses fail fast.
                if (!exactKnown && isPackageSyntax && trimmed.contains('.') &&
                    candidates.none { it.second == trimmed } &&
                    hasLaunchableActivity(trimmed)
                ) {
                    return@withLock launchDirectLocked(trimmed, targetDisplayId)
                }
                false
            } catch (_: Throwable) {
                false
            } finally {
                invalidateObservationCacheLocked()
            }
        }
    }

    suspend fun cancelTurn(turnId: Long? = null) {
        if (turnId != null) {
            recordCancelledTurn(turnId.toString())
        }
        if (rootDaemonBackend.isAlive) {
            rootDaemonBackend.endTurn()
        }
        actionMutex.withLock {
            invalidateObservationCacheLocked()
        }
    }

    suspend fun cancelTurn(turnId: String) {
        recordCancelledTurn(turnId)
        if (rootDaemonBackend.isAlive) {
            rootDaemonBackend.endTurn()
        }
        actionMutex.withLock {
            invalidateObservationCacheLocked()
        }
    }

    suspend fun benchmarkCapture(
        maxLongEdge: Int = DEFAULT_MAX_LONG_EDGE,
        jpegQuality: Int = DEFAULT_JPEG_QUALITY,
    ): Pair<EngineTier, Long>? = actionMutex.withLock {
        val startMs = SystemClock.elapsedRealtime()

        if (rootAccelerationEnabled && rootDaemonBackend.ensureConnected(allowSpawn = false)) {
            val frame = rootDaemonBackend.captureScreenJpeg(maxLongEdge, jpegQuality)
            if (frame != null) {
                val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                EngineBackendRegistry.lastCaptureLatencyMs = elapsed
                return@withLock EngineTier.RootDaemon to elapsed
            }
        }

        if (shizukuBackend.isPermissionGranted()) {
            val t0 = SystemClock.elapsedRealtime()
            val frame = shizukuBackend.captureScreenJpeg(maxLongEdge, jpegQuality)
            if (frame != null) {
                val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                EngineBackendRegistry.lastCaptureLatencyMs = elapsed
                return@withLock EngineTier.Shizuku to elapsed
            }
        }

        val a11y = NekoDiveAccessibilityService.instance
        if (a11y != null) {
            val t0 = SystemClock.elapsedRealtime()
            val frame = a11y.captureScreenshotJpeg(maxLongEdge, jpegQuality)
            if (frame != null) {
                val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                EngineBackendRegistry.lastCaptureLatencyMs = elapsed
                return@withLock EngineTier.Accessibility to elapsed
            }
        }

        null
    }

    fun close() {
        a11yScope.coroutineContext.cancelChildren()
        visualScope.coroutineContext.cancelChildren()
        geometryCache.clear()
        lastObservedElements = emptyList()
        lastKnownTopPackage = null
        diffEngine.reset()
    }

    private fun emitActionVisual(x: Float, y: Float, isClick: Boolean) {
        val listener = onActionVisual ?: return
        visualScope.launch {
            try {
                listener(x, y, isClick)
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun executeTapLocked(px: Float, py: Float, displayId: Int = Display.DEFAULT_DISPLAY): Boolean {
        val ix = px.roundToInt()
        val iy = py.roundToInt()
        if (rootAccelerationEnabled && rootDaemonBackend.ensureConnected(allowSpawn = false)) {
            if (rootDaemonBackend.tap(ix, iy, displayId)) return true
        }
        if (displayId == Display.DEFAULT_DISPLAY && shizukuBackend.isPermissionGranted() && shizukuBackend.tap(ix, iy)) {
            return true
        }
        return if (displayId == Display.DEFAULT_DISPLAY) {
            NekoDiveAccessibilityService.instance?.tap(px, py) ?: false
        } else {
            false
        }
    }

    private suspend fun executeSwipeLocked(
        px1: Float,
        py1: Float,
        px2: Float,
        py2: Float,
        durationMs: Long,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): Boolean {
        val ix1 = px1.roundToInt()
        val iy1 = py1.roundToInt()
        val ix2 = px2.roundToInt()
        val iy2 = py2.roundToInt()
        if (rootAccelerationEnabled && rootDaemonBackend.ensureConnected(allowSpawn = false)) {
            if (rootDaemonBackend.swipe(ix1, iy1, ix2, iy2, durationMs, displayId)) return true
        }
        if (displayId == Display.DEFAULT_DISPLAY && shizukuBackend.isPermissionGranted() && shizukuBackend.swipe(ix1, iy1, ix2, iy2, durationMs)) {
            return true
        }
        return if (displayId == Display.DEFAULT_DISPLAY) {
            NekoDiveAccessibilityService.instance?.swipe(px1, py1, px2, py2, durationMs) ?: false
        } else {
            false
        }
    }

    private fun resolvePhysicalPoint(
        x: Float,
        y: Float,
        screenshotId: String?,
    ): Pair<Float, Float>? {
        if (screenshotId != null) {
            val geom = geometryCache[screenshotId] ?: return null
            if (geom.imageWidth <= 0 || geom.imageHeight <= 0) return null
            val mappedX = (x * geom.physicalWidth.toFloat() / geom.imageWidth.toFloat())
                .coerceIn(0f, (geom.physicalWidth - 1).coerceAtLeast(0).toFloat())
            val mappedY = (y * geom.physicalHeight.toFloat() / geom.imageHeight.toFloat())
                .coerceIn(0f, (geom.physicalHeight - 1).coerceAtLeast(0).toFloat())
            return mappedX to mappedY
        }

        val phys = EngineImageCodec.physicalDisplaySize(appContext)
        val clampedX = x.coerceIn(0f, (phys.x - 1).coerceAtLeast(0).toFloat())
        val clampedY = y.coerceIn(0f, (phys.y - 1).coerceAtLeast(0).toFloat())
        return clampedX to clampedY
    }

    private fun hasLaunchableActivity(packageName: String): Boolean = try {
        appContext.packageManager.getLaunchIntentForPackage(packageName) != null
    } catch (_: Throwable) {
        false
    }

    private suspend fun launchDirectLocked(packageName: String, targetDisplayId: Int): Boolean {
        var launched = false
        if (rootAccelerationEnabled && rootDaemonBackend.ensureConnected(allowSpawn = false)) {
            if (rootDaemonBackend.launchPackage(packageName, targetDisplayId)) launched = true
        }
        if (!launched && targetDisplayId == Display.DEFAULT_DISPLAY &&
            shizukuBackend.isPermissionGranted() && shizukuBackend.launchPackage(packageName)
        ) {
            launched = true
        }
        if (!launched && targetDisplayId == Display.DEFAULT_DISPLAY) {
            val launchIntent = appContext.packageManager.getLaunchIntentForPackage(packageName)
                ?: return false
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            appContext.startActivity(launchIntent)
            launched = true
        }
        if (launched && targetDisplayId == Display.DEFAULT_DISPLAY) {
            lastKnownTopPackage = packageName
        }
        return launched
    }

    private suspend fun getInstalledApps(forceRefresh: Boolean): List<InstalledAppEntry> {
        val now = SystemClock.elapsedRealtime()
        val cached = installedAppsCache
        val cachedAt = installedAppsCacheTimeMs
        if (!forceRefresh && cached.isNotEmpty() && (now - cachedAt) < APP_CACHE_TTL_MS) {
            return cached
        }
        return withContext(Dispatchers.IO) {
            synchronized(installedAppsLock) {
                val recheckNow = SystemClock.elapsedRealtime()
                val recheck = installedAppsCache
                if (!forceRefresh && recheck.isNotEmpty() && (recheckNow - installedAppsCacheTimeMs) < APP_CACHE_TTL_MS) {
                    return@synchronized recheck
                }
                val loaded = loadLaunchableApps()
                installedAppsCache = loaded
                installedAppsCacheTimeMs = recheckNow
                loaded
            }
        }
    }

    private fun loadLaunchableApps(): List<InstalledAppEntry> {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val seen = HashSet<String>(resolved.size)
        val entries = ArrayList<InstalledAppEntry>(resolved.size)
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName?.takeIf { it.isNotBlank() } ?: continue
            if (!seen.add(pkg)) continue
            val label = try {
                info.loadLabel(pm).toString().trim().takeIf { it.isNotEmpty() } ?: pkg
            } catch (_: Throwable) {
                pkg
            }
            val normalizedPkg = pkg.lowercase(Locale.ROOT)
            entries.add(
                InstalledAppEntry(
                    label = label,
                    packageName = pkg,
                    normalizedLabel = label.lowercase(Locale.ROOT),
                    normalizedPackage = normalizedPkg,
                    packageSegments = normalizedPkg.split('.', '_').filter { it.isNotEmpty() }.toSet(),
                ),
            )
        }
        return entries
    }

    private fun rankAppCandidates(
        apps: List<InstalledAppEntry>,
        normalizedQuery: String,
        aliasTerms: Set<String>,
        limit: Int,
    ): List<Pair<String, String>> {
        if (apps.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<InstalledAppEntry, Int>>()
        for (entry in apps) {
            val score = scoreAppCandidate(entry, normalizedQuery, aliasTerms)
            if (score > 0) {
                scored.add(entry to score)
            }
        }
        if (scored.isEmpty()) return emptyList()
        scored.sortWith(
            compareByDescending<Pair<InstalledAppEntry, Int>> { it.second }
                .thenBy { it.first.normalizedLabel.length }
                .thenBy { it.first.normalizedPackage.length }
                .thenBy { it.first.normalizedPackage },
        )
        val count = limit.coerceAtMost(scored.size)
        val result = ArrayList<Pair<String, String>>(count)
        for (i in 0 until count) {
            val entry = scored[i].first
            result.add(entry.label to entry.packageName)
        }
        return result
    }

    private fun expandAliasTerms(normalizedQuery: String): Set<String> {
        val exactTerms = LinkedHashSet<String>()
        for (group in APP_ALIAS_GROUPS) {
            if (normalizedQuery in group) {
                exactTerms.addAll(group)
            }
        }
        if (exactTerms.isNotEmpty()) {
            exactTerms.remove(normalizedQuery)
            return exactTerms
        }

        val partialTerms = LinkedHashSet<String>()
        for (group in APP_ALIAS_GROUPS) {
            val matched = group.any { term ->
                val hasNonAscii = term.any { it.code > 127 }
                val minLen = if (hasNonAscii) 2 else 4
                term.length >= minLen && normalizedQuery.contains(term)
            }
            if (matched) {
                partialTerms.addAll(group)
            }
        }
        partialTerms.remove(normalizedQuery)
        return partialTerms
    }

    private fun scoreAppCandidate(
        entry: InstalledAppEntry,
        normalizedQuery: String,
        aliasTerms: Set<String>,
    ): Int {
        val pkg = entry.normalizedPackage
        val label = entry.normalizedLabel
        if (pkg == normalizedQuery) return 1000
        if (label == normalizedQuery) return 950

        if (normalizedQuery.contains('.') && normalizedQuery.length >= 6 && pkg.startsWith(normalizedQuery)) {
            return 880 - (pkg.length - normalizedQuery.length).coerceAtMost(80)
        }
        if (label.startsWith(normalizedQuery)) {
            return 800 - (label.length - normalizedQuery.length).coerceAtMost(80)
        }

        var best = 0
        for (term in aliasTerms) {
            if (label == term || pkg == term) {
                if (780 > best) best = 780
            }
        }
        if (best >= 780) return best

        if (normalizedQuery.length >= 2 && normalizedQuery in entry.packageSegments) {
            return 720
        }
        for (term in aliasTerms) {
            if (term.length >= 2 && term in entry.packageSegments) {
                return 720
            }
        }

        if (normalizedQuery.length >= 3 && pkg.contains(normalizedQuery)) {
            best = maxOf(best, 620 - (pkg.length - normalizedQuery.length).coerceAtMost(80))
        }
        val queryHasNonAscii = normalizedQuery.any { it.code > 127 }
        if ((queryHasNonAscii || normalizedQuery.length >= 2) && label.contains(normalizedQuery)) {
            best = maxOf(best, 600 - (label.length - normalizedQuery.length).coerceAtMost(80))
        }

        if (best == 0) {
            for (term in aliasTerms) {
                val hasNonAscii = term.any { it.code > 127 }
                val canMatchPkg = (term.contains('.') && term.length >= 5) || (!hasNonAscii && term.length >= 4)
                if (canMatchPkg && pkg.contains(term)) {
                    val score = 520 - (pkg.length - term.length).coerceAtMost(80)
                    if (score > best) best = score
                }
                val canMatchLabel = (hasNonAscii && term.length >= 2) || (!hasNonAscii && term.length >= 4)
                if (canMatchLabel && label.contains(term)) {
                    val score = 520 - (label.length - term.length).coerceAtMost(80)
                    if (score > best) best = score
                }
            }
        }
        return best
    }

    private suspend fun resolveTopPackageFallback(): String? {
        val comp = when {
            rootAccelerationEnabled && rootDaemonBackend.isAlive -> rootDaemonBackend.getTopComponent()
            shizukuBackend.isBound -> shizukuBackend.getTopComponent()
            else -> null
        }
        return comp?.substringBefore('/')?.takeIf { it.isNotBlank() }
    }

    private fun invalidateObservationCacheLocked() {
        geometryCache.clear()
        lastObservedElements = emptyList()
        NekoDiveAccessibilityService.instance?.invalidateSnapshot()
    }

    private fun isTurnCancelled(turnId: Long?): Boolean {
        if (turnId == null) return false
        return cancelledTurns.contains(turnId.toString())
    }

    private fun recordCancelledTurn(key: String) {
        synchronized(cancelledTurns) {
            if (cancelledTurns.size >= 64) {
                cancelledTurns.firstOrNull()?.let { oldest ->
                    cancelledTurns.remove(oldest)
                }
            }
            cancelledTurns.add(key)
        }
    }

    companion object {
        private const val DEFAULT_MAX_LONG_EDGE = 840
        private const val DEFAULT_JPEG_QUALITY = 55
        private const val DEFAULT_UI_TREE_TIMEOUT_MS = 220L
        private const val DEFAULT_MAX_A11Y_BUDGET_MS = 200L
        private const val A11Y_INTERNAL_HEADROOM_MS = 30L
        private const val MAX_FAILED_CANDIDATE_LAUNCHES = 2
        private const val APP_CACHE_TTL_MS = 60_000L
        private const val APP_CACHE_MISS_REFRESH_MIN_MS = 3_000L
        private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9_.]+$")

        private val KNOWN_BROWSER_PACKAGES: Set<String> = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary",
            "org.chromium.chrome",
            "com.android.browser",
            "com.microsoft.emmx",
            "org.mozilla.firefox",
            "org.mozilla.fenix",
            "com.brave.browser",
            "com.opera.browser",
            "com.opera.mini.native",
            "com.kiwibrowser.browser",
            "mark.via",
            "mark.via.gp",
            "com.quark.browser",
            "com.ucmobile",
            "com.tencent.mtt",
            "com.heytap.browser",
            "com.vivo.browser",
            "com.miui.browser",
            "com.sec.android.app.sbrowser",
            "com.duckduckgo.mobile.android",
            "com.google.android.webview",
        )

        private val BROWSER_OR_GAME_TOKENS: Array<String> = arrayOf(
            "browser",
            "chrome",
            "chromium",
            "firefox",
            "webview",
            "game",
            "unity",
            "unreal",
            "cocos",
            "godot",
            "mihoyo",
            "hypergryph",
            "supercell",
            "minecraft",
            "roblox",
        )

        private val APP_ALIAS_GROUPS: List<Set<String>> = listOf(
            setOf("b站", "bilibili", "bili", "哔哩哔哩", "tv.danmaku.bili"),
            setOf("微信", "wechat", "weixin", "tencent.mm"),
            setOf("浏览器", "browser", "chrome", "via", "mark.via", "quark", "firefox", "edge", "emmx", "ucmobile"),
            setOf("设置", "settings", "系统设置"),
            setOf("酷安", "coolapk", "coolapk.market"),
            setOf("qq", "mobileqq", "tencent.mobileqq"),
            setOf("抖音", "douyin", "tiktok", "aweme", "ugc.aweme"),
            setOf("淘宝", "taobao"),
            setOf("支付宝", "alipay", "alipaygphone"),
            setOf("京东", "jd", "jingdong"),
            setOf("美团", "meituan", "sankuai"),
            setOf("高德", "高德地图", "amap", "autonavi"),
            setOf("百度地图", "baidumap", "baidumaps"),
            setOf("网易云", "网易云音乐", "cloudmusic"),
            setOf("qq音乐", "qqmusic"),
            setOf("小红书", "xiaohongshu", "xhs", "xingin.xhs"),
            setOf("知乎", "zhihu"),
            setOf("微博", "weibo"),
            setOf("拼多多", "pinduoduo", "pdd", "xunmeng.pinduoduo"),
            setOf("百度", "baidu", "searchbox"),
            setOf("相机", "camera"),
            setOf("相册", "图库", "gallery", "photos"),
            setOf("时钟", "闹钟", "clock", "alarm", "deskclock"),
            setOf("计算器", "calculator"),
            setOf("文件", "文件管理", "files", "filemanager", "documentsui"),
            setOf("日历", "calendar"),
            setOf("短信", "信息", "sms", "messages", "messaging"),
            setOf("电话", "拨号", "phone", "dialer"),
            setOf("联系人", "通讯录", "contacts"),
            setOf("邮件", "邮箱", "mail", "email", "gmail"),
            setOf("应用商店", "play", "play商店", "appstore", "vending", "market"),
            setOf("youtube", "油管"),
            setOf("telegram", "tg", "电报"),
            setOf("twitter", "x"),
        )

        fun resolveKeyCode(rawKey: String): Int? {
            val normalized = rawKey.trim().uppercase(Locale.ROOT)
            if (normalized.isEmpty()) return null
            normalized.toIntOrNull()?.let { if (it > 0) return it }

            return when (normalized) {
                "BACK" -> KeyEvent.KEYCODE_BACK
                "HOME" -> KeyEvent.KEYCODE_HOME
                "RECENTS", "OVERVIEW", "APP_SWITCH" -> KeyEvent.KEYCODE_APP_SWITCH
                "ENTER", "RETURN" -> KeyEvent.KEYCODE_ENTER
                "DELETE", "BACKSPACE", "DEL" -> KeyEvent.KEYCODE_DEL
                "FORWARD_DEL" -> KeyEvent.KEYCODE_FORWARD_DEL
                "POWER" -> KeyEvent.KEYCODE_POWER
                "VOLUME_UP", "VOL_UP" -> KeyEvent.KEYCODE_VOLUME_UP
                "VOLUME_DOWN", "VOL_DOWN" -> KeyEvent.KEYCODE_VOLUME_DOWN
                "TAB" -> KeyEvent.KEYCODE_TAB
                "ESC", "ESCAPE" -> KeyEvent.KEYCODE_ESCAPE
                "SPACE" -> KeyEvent.KEYCODE_SPACE
                "UP", "DPAD_UP" -> KeyEvent.KEYCODE_DPAD_UP
                "DOWN", "DPAD_DOWN" -> KeyEvent.KEYCODE_DPAD_DOWN
                "LEFT", "DPAD_LEFT" -> KeyEvent.KEYCODE_DPAD_LEFT
                "RIGHT", "DPAD_RIGHT" -> KeyEvent.KEYCODE_DPAD_RIGHT
                "MENU" -> KeyEvent.KEYCODE_MENU
                "SEARCH" -> KeyEvent.KEYCODE_SEARCH
                "NOTIFICATION", "NOTIFICATIONS" -> KeyEvent.KEYCODE_NOTIFICATION
                "SCREENSHOT", "SYSRQ" -> KeyEvent.KEYCODE_SYSRQ
                else -> {
                    val keyName = if (normalized.startsWith("KEYCODE_")) normalized else "KEYCODE_$normalized"
                    val parsed = KeyEvent.keyCodeFromString(keyName)
                    parsed.takeIf { it != KeyEvent.KEYCODE_UNKNOWN }
                }
            }
        }
    }
}
