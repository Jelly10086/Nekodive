// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.bk.nekodive.engine.CapturedFrame
import io.bk.nekodive.engine.EngineImageCodec
import io.bk.nekodive.engine.UiElementNode
import io.bk.nekodive.engine.accessibility.AccessibilityScrollHeuristics.exposesOnlyOppositeAxis
import io.bk.nekodive.engine.accessibility.AccessibilityScrollHeuristics.hasScrollCapability
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class AccessibilityUiSnapshot(
    val elements: List<UiElementNode>,
    val focusedElement: String?,
    val topPackage: String?,
    val sensitiveReason: String?,
    val displayId: Int = Display.DEFAULT_DISPLAY,
)

enum class PackageWindowVisibility {
    VISIBLE,
    GONE,
    UNKNOWN,
}

data class NodeActionResult(
    val ok: Boolean,
    val code: String = "",
    val message: String = "",
    val method: String = "",
    val verified: Boolean? = null,
    val clipboardWritten: Boolean = false,
) {
    val outcomeUnknown: Boolean get() = code == CODE_OUTCOME_UNKNOWN

    companion object {
        const val CODE_OUTCOME_UNKNOWN = "ACTION_OUTCOME_UNKNOWN"

        fun success(method: String, verified: Boolean? = null): NodeActionResult =
            NodeActionResult(ok = true, method = method, verified = verified)

        fun failure(code: String, message: String): NodeActionResult =
            NodeActionResult(ok = false, code = code, message = message)

        fun outcomeUnknown(): NodeActionResult = failure(
            code = CODE_OUTCOME_UNKNOWN,
            message = "Action may have executed but did not return in time",
        )
    }
}

data class ScrollActionResult(
    val ok: Boolean,
    val direction: ScrollDirection,
    val moved: Boolean,
    val atBoundary: Boolean?,
    val code: String = "",
    val message: String = "",
    val method: String = "",
    val deltaX: Int? = null,
    val deltaY: Int? = null,
    val verifiedBy: String = "",
    val elapsedMs: Long = 0L,
    val targetIndex: Int? = null,
) {
    companion object {
        fun boundary(
            direction: ScrollDirection,
            method: String,
            targetIndex: Int?,
            elapsedMs: Long,
        ): ScrollActionResult = ScrollActionResult(
            ok = true,
            direction = direction,
            moved = false,
            atBoundary = true,
            method = method,
            verifiedBy = "action_list",
            elapsedMs = elapsedMs,
            targetIndex = targetIndex,
        )

        fun failure(
            direction: ScrollDirection,
            code: String,
            message: String,
            method: String = "",
            targetIndex: Int? = null,
            elapsedMs: Long = 0L,
        ): ScrollActionResult = ScrollActionResult(
            ok = false,
            direction = direction,
            moved = false,
            atBoundary = null,
            code = code,
            message = message,
            method = method,
            targetIndex = targetIndex,
            elapsedMs = elapsedMs,
        )
    }
}

data class ClipboardReadResult(
    val ok: Boolean,
    val text: String = "",
    val code: String = "",
) {
    companion object {
        fun failure(code: String = "CLIPBOARD_UNAVAILABLE_OR_EMPTY"): ClipboardReadResult =
            ClipboardReadResult(ok = false, code = code)
    }
}

class NekoDiveAccessibilityService : AccessibilityService() {

    private class MainThreadCallGate {
        private val state = AtomicInteger(STATE_PENDING)

        fun tryStart(): Boolean = state.compareAndSet(STATE_PENDING, STATE_RUNNING)
        fun cancelIfPending(): Boolean = state.compareAndSet(STATE_PENDING, STATE_CANCELLED)
        fun finish() {
            state.set(STATE_FINISHED)
        }

        private companion object {
            const val STATE_PENDING = 0
            const val STATE_RUNNING = 1
            const val STATE_CANCELLED = 2
            const val STATE_FINISHED = 3
        }
    }

    private enum class ActionDispatch {
        NOT_DISPATCHED,
        ACCEPTED,
        REJECTED,
        OUTCOME_UNKNOWN,
    }

    private enum class GestureDispatch {
        COMPLETED,
        CANCELLED,
        NOT_DISPATCHED,
        OUTCOME_UNKNOWN,
    }

    private sealed interface MainThreadCallResult<out T> {
        data class Completed<T>(val value: T?) : MainThreadCallResult<T>
        data object NOT_STARTED : MainThreadCallResult<Nothing>
        data object OUTCOME_UNKNOWN : MainThreadCallResult<Nothing>
    }

    internal data class IndexedNode(
        val index: Int,
        val node: AccessibilityNodeInfo,
        val identity: AccessibilityNodeIdentity,
        val clickTarget: NodeActionTarget?,
        val longClickTarget: NodeActionTarget?,
        val scrollTarget: NodeActionTarget?,
    ) {
        fun hasStrongIdentity(): Boolean = identity.strong

        fun sameSemanticIdentity(other: IndexedNode): Boolean =
            identity.windowId == other.identity.windowId &&
                identity.packageName == other.identity.packageName &&
                identity.className == other.identity.className &&
                identity.viewId == other.identity.viewId &&
                identity.text == other.identity.text &&
                identity.description == other.identity.description

        fun identityMatches(refreshed: AccessibilityNodeInfo): Boolean =
            identity.matches(AccessibilityNodeIdentity.from(refreshed))
    }

    internal class NodeSnapshot(
        val serviceToken: Long,
        val packageName: String,
        val windowId: Int,
        val contentGeneration: Long,
        val truncated: Boolean,
        val displayId: Int,
        val indexedNodes: List<IndexedNode>,
    ) {
        private val byIndex: Map<Int, IndexedNode> = indexedNodes.associateBy(IndexedNode::index)

        fun find(index: Int): IndexedNode? = byIndex[index]

        fun hasUnambiguousIdentity(target: IndexedNode): Boolean {
            if (!target.hasStrongIdentity()) return false
            val hasUniqueId = target.identity.uniqueId.isNotBlank()
            val matches = if (hasUniqueId) {
                indexedNodes.count { it.identity.uniqueId == target.identity.uniqueId }
            } else {
                indexedNodes.count(target::sameSemanticIdentity)
            }
            return AccessibilityIdentityFreshnessPolicy.canBypassContentChange(
                hasUniqueId = hasUniqueId,
                snapshotTruncated = truncated,
                identityMatchCount = matches,
            )
        }
    }

    private sealed interface NodeValidation {
        data class Valid(val indexed: IndexedNode) : NodeValidation
        data class Invalid(val result: NodeActionResult) : NodeValidation
    }

    @Volatile
    private var latestTopPackage: String? = null

    @Volatile
    private var serviceToken: Long = SERVICE_TOKENS.incrementAndGet()

    @Volatile
    private var lastNodeSnapshot: NodeSnapshot? = null

    val cachedTopPackage: String?
        get() = latestTopPackage

    private val mainHandler = Handler(Looper.getMainLooper())
    private val screenshotCapturer by lazy {
        AccessibilityScreenshotCapturer(this, SCREENSHOT_EXECUTOR)
    }
    private val windowChangeLock = ReentrantLock()
    private val windowChanged = windowChangeLock.newCondition()
    private val scrollEventLock = ReentrantLock()
    private val scrollEventArrived = scrollEventLock.newCondition()
    private val scrollActionLock = ReentrantLock()
    private var scrollEventSequence = 0L
    private val recentScrollSignals = ArrayDeque<ScrollSignal>()
    private val scrollEventObservationGate = ScrollEventObservationGate(SystemClock::uptimeMillis)
    private val scrollEventExecutor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(1),
        { runnable -> Thread(runnable, "nekodive-a11y-scroll").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy(),
    )
    private val windowContentGenerations = WindowContentGenerations()
    private val uiSettleGate = UiSettleGate()
    private val queryExecutor = AccessibilityQueryExecutor()

    private val keyguardManager: KeyguardManager? by lazy {
        getSystemService(KeyguardManager::class.java)
    }

    private val windowManager: WindowManager? by lazy {
        getSystemService(WindowManager::class.java)
    }

    private val displayManager: DisplayManager? by lazy {
        getSystemService(DisplayManager::class.java)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceToken = SERVICE_TOKENS.incrementAndGet()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (event.windowChanges and AccessibilityEvent.WINDOWS_CHANGE_REMOVED != 0) {
                    windowContentGenerations.remove(event.windowId)
                } else {
                    windowContentGenerations.advance(event.windowId)
                }
                uiSettleGate.recordActivity()
                signalWindowChanged()
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString()?.takeIf { it.isNotBlank() }
                if (pkg != null && pkg != packageName && pkg != SYSTEM_UI_PACKAGE) {
                    latestTopPackage = pkg
                }
                windowContentGenerations.advance(event.windowId)
                uiSettleGate.recordActivity()
                signalWindowChanged()
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                windowContentGenerations.advance(event.windowId)
                uiSettleGate.recordActivity()
                observeScrollEvent(event)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            -> {
                windowContentGenerations.advance(event.windowId)
                uiSettleGate.recordActivity()
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        clearCurrentInstance()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearCurrentInstance()
        scrollEventExecutor.shutdownNow()
        queryExecutor.close()
        super.onDestroy()
    }

    private fun clearCurrentInstance() {
        if (instance === this) {
            instance = null
        }
        serviceToken = SERVICE_TOKENS.incrementAndGet()
        lastNodeSnapshot = null
        scrollEventObservationGate.clear()
        windowContentGenerations.clear()
        signalWindowChanged()
    }

    fun invalidateSnapshot() {
        lastNodeSnapshot = null
    }

    fun currentUiActivitySequence(): Long = uiSettleGate.currentSequence()

    fun awaitUiSettle(sinceSequence: Long, tool: String): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) return 0L
        return uiSettleGate.awaitSettled(sinceSequence, UiSettleProfile.forTool(tool))
    }

    fun packageWindowVisibility(
        packageName: String,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): PackageWindowVisibility = runAccessibilityQuery {
        var inspectedRoot = false
        var hasUnknownRelevantWindow = false
        val displayWindows = windowsOnDisplay(displayId)
        for (window in displayWindows) {
            queryExecutor.ensureActive()
            val root = runCatching { window.root }.getOrNull()
            if (root == null) {
                if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION || window.isActive || window.isFocused) {
                    hasUnknownRelevantWindow = true
                }
                continue
            }
            inspectedRoot = true
            if (root.packageName?.toString() == packageName) {
                return@runAccessibilityQuery PackageWindowVisibility.VISIBLE
            }
        }
        if (inspectedRoot && !hasUnknownRelevantWindow) PackageWindowVisibility.GONE else PackageWindowVisibility.UNKNOWN
    } ?: PackageWindowVisibility.UNKNOWN

    fun awaitPackageWindowGone(
        packageName: String,
        displayId: Int = Display.DEFAULT_DISPLAY,
        timeoutMillis: Long = 1_000L,
        minimumWaitMillis: Long = 140L,
        stableMillis: Long = 70L,
    ): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) return false
        val startedAt = SystemClock.elapsedRealtime()
        val deadline = startedAt + timeoutMillis.coerceIn(200L, 2_000L)
        var absentSince = 0L
        do {
            val now = SystemClock.elapsedRealtime()
            when (packageWindowVisibility(packageName, displayId)) {
                PackageWindowVisibility.VISIBLE,
                PackageWindowVisibility.UNKNOWN -> absentSince = 0L
                PackageWindowVisibility.GONE -> {
                    if (absentSince == 0L) absentSince = now
                    if (now - startedAt >= minimumWaitMillis && now - absentSince >= stableMillis) {
                        return true
                    }
                }
            }
            val remainingMillis = deadline - SystemClock.elapsedRealtime()
            if (remainingMillis > 0L) {
                awaitWindowChanged(remainingMillis.coerceAtMost(WINDOW_POLL_FALLBACK_MS))
            }
        } while (SystemClock.elapsedRealtime() < deadline)
        return false
    }

    fun captureUiSnapshot(
        maxDurationMs: Long = DEFAULT_MAX_SNAPSHOT_DURATION_MS,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): AccessibilityUiSnapshot {
        val connectionToken = serviceToken
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return captureUiSnapshotInternal(maxDurationMs, displayId, connectionToken, cooperativeCancel = false)
        }
        val queryTimeout = if (maxDurationMs > 0L) (maxDurationMs + 120L).coerceAtLeast(200L) else 3_000L
        return when (val result = queryExecutor.query(
            timeoutMillis = queryTimeout,
            isActive = { instance === this && connectionToken == serviceToken },
        ) {
            captureUiSnapshotInternal(maxDurationMs, displayId, connectionToken, cooperativeCancel = true)
        }) {
            is AccessibilityQueryExecutor.Result.Completed -> result.value
            else -> AccessibilityUiSnapshot(
                elements = emptyList(),
                focusedElement = null,
                topPackage = if (displayId == Display.DEFAULT_DISPLAY) latestTopPackage else null,
                sensitiveReason = resolveSensitiveReason(
                    topPackage = if (displayId == Display.DEFAULT_DISPLAY) latestTopPackage else null,
                    hasPasswordField = false,
                    hasBiometricCue = false,
                    hasKeyguardCue = false,
                    hasPaymentCue = false,
                ),
                displayId = displayId,
            )
        }
    }

    private fun captureUiSnapshotInternal(
        maxDurationMs: Long,
        displayId: Int,
        connectionToken: Long,
        cooperativeCancel: Boolean,
    ): AccessibilityUiSnapshot {
        val totalStartMs = SystemClock.elapsedRealtime()
        val deadlineMs = if (maxDurationMs > 0L) totalStartMs + maxDurationMs else Long.MAX_VALUE
        var truncated = false
        fun isBudgetExceeded(): Boolean {
            if (truncated) return true
            if (SystemClock.elapsedRealtime() >= deadlineMs) {
                truncated = true
                return true
            }
            return false
        }

        val elements = ArrayList<UiElementNode>(64)
        val indexedNodes = ArrayList<IndexedNode>(64)
        var focusedSummary: String? = null
        var activePackage: String? = null
        var primaryWindowId = -1
        var hasPasswordField = false
        var hasBiometricCue = false
        var hasKeyguardCue = false
        var hasPaymentCue = false

        val screenBounds = resolveScreenBounds(displayId)
        val screenW = screenBounds.width()
        val screenH = screenBounds.height()
        val screenArea = (screenW.toLong() * screenH.toLong()).coerceAtLeast(1L)
        val isLocked = keyguardManager?.isKeyguardLocked == true

        val candidateRoots = ArrayList<AccessibilityNodeInfo>(4)
        val winRect = Rect()
        val interactiveWindows = windowsOnDisplay(displayId)
        if (interactiveWindows.isNotEmpty()) {
            val validWindows = ArrayList<AccessibilityWindowInfo>(interactiveWindows.size)
            var hasActiveOrFocusedWindow = false
            var hasFullActiveAppWindow = false

            for (win in interactiveWindows) {
                val type = win.type
                if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
                    type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY ||
                    type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER
                ) {
                    continue
                }
                win.getBoundsInScreen(winRect)
                if (winRect.width() <= 0 || winRect.height() <= 0) continue
                val activeOrFocused = win.isActive || win.isFocused
                if (activeOrFocused) {
                    hasActiveOrFocusedWindow = true
                    if (type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                        winRect.width().toLong() * winRect.height().toLong() * 100L >= screenArea * 85L
                    ) {
                        hasFullActiveAppWindow = true
                    }
                }
                validWindows.add(win)
            }

            // Secondary displays do not hold global focus, so layer order dominates there.
            if (displayId == Display.DEFAULT_DISPLAY) {
                validWindows.sortWith(
                    compareByDescending<AccessibilityWindowInfo> { it.isActive || it.isFocused }
                        .thenByDescending { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                        .thenByDescending { it.layer },
                )
            } else {
                validWindows.sortWith(
                    compareByDescending<AccessibilityWindowInfo> { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                        .thenByDescending { it.layer }
                        .thenByDescending { it.isActive || it.isFocused },
                )
            }

            for (win in validWindows) {
                if (candidateRoots.isNotEmpty() && isBudgetExceeded()) break
                if (cooperativeCancel) queryExecutor.ensureActive()
                val type = win.type
                val activeOrFocused = win.isActive || win.isFocused
                if (displayId == Display.DEFAULT_DISPLAY && !isLocked && hasActiveOrFocusedWindow && !activeOrFocused) {
                    if (type == AccessibilityWindowInfo.TYPE_SYSTEM || hasFullActiveAppWindow) continue
                }
                val root = try {
                    win.getRoot(PREFETCH_STRATEGY)
                } catch (_: IllegalStateException) {
                    null
                } ?: continue
                val pkg = root.packageName?.toString()
                if (pkg == packageName && type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                if (primaryWindowId < 0 && (type == AccessibilityWindowInfo.TYPE_APPLICATION || win.isFocused || win.isActive)) {
                    primaryWindowId = root.windowId
                }
                if (activePackage == null && pkg != null &&
                    (type == AccessibilityWindowInfo.TYPE_APPLICATION || win.isFocused || win.isActive)
                ) {
                    activePackage = pkg
                }
                candidateRoots.add(root)
            }
        }
        if (candidateRoots.isEmpty() && displayId == Display.DEFAULT_DISPLAY) {
            val activeRoot = safeRootInActiveWindow()
            if (activeRoot != null) {
                candidateRoots.add(activeRoot)
                activePackage = activeRoot.packageName?.toString()
                primaryWindowId = activeRoot.windowId
            }
        }
        if (activePackage == null && displayId == Display.DEFAULT_DISPLAY) {
            activePackage = latestTopPackage
        }
        val windowsMs = SystemClock.elapsedRealtime() - totalStartMs

        val focusStartMs = SystemClock.elapsedRealtime()
        if (displayId == Display.DEFAULT_DISPLAY && windowsMs < FOCUS_SKIP_WINDOWS_MS && !isBudgetExceeded()) {
            val focusedInput = try {
                findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            } catch (_: Throwable) {
                null
            }
            if (focusedInput != null) {
                focusedSummary = buildFocusedSummary(focusedInput)
                if (focusedInput.isPassword) hasPasswordField = true
            }
        }
        val focusMs = SystemClock.elapsedRealtime() - focusStartMs

        val visitStartMs = SystemClock.elapsedRealtime()
        val rect = Rect()
        val activePath = HashSet<AccessibilityNodeInfo>(64)
        var visited = 0
        var webViewVisited = 0

        fun visit(
            node: AccessibilityNodeInfo,
            depth: Int,
            labelCollector: ArrayList<String>?,
            collectorMaxDepth: Int,
            webViewRootDepth: Int,
            clickableAncestor: NodeActionTarget?,
            longClickableAncestor: NodeActionTarget?,
            scrollableAncestor: NodeActionTarget?,
        ) {
            if (depth > MAX_TREE_DEPTH || visited >= MAX_VISITED_NODES || elements.size >= MAX_ELEMENTS) {
                truncated = true
                return
            }
            if (webViewRootDepth >= 0 &&
                (depth - webViewRootDepth > MAX_WEBVIEW_RELATIVE_DEPTH || webViewVisited >= MAX_WEBVIEW_NODES)
            ) {
                truncated = true
                return
            }
            if (visited > 0 && isBudgetExceeded()) return
            if (!activePath.add(node)) {
                truncated = true
                return
            }
            visited++
            if (webViewRootDepth >= 0) webViewVisited++

            try {
                if (cooperativeCancel) queryExecutor.ensureActive()
                val visible = try {
                    node.isVisibleToUser
                } catch (_: IllegalStateException) {
                    false
                }
                if (!visible) return

                val className = node.className?.toString().orEmpty()
                val realText = node.realText().takeIf { it.isNotBlank() }
                val hintText = node.hintText?.toString()?.takeIf { it.isNotBlank() }?.take(60)
                val contentDesc = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                val viewId = node.viewIdResourceName?.takeIf { it.isNotBlank() }
                val isPassword = node.isPassword
                val isEnabled = node.isEnabled

                if (isPassword) hasPasswordField = true
                if (!hasBiometricCue || !hasKeyguardCue || !hasPaymentCue) {
                    val idLower = viewId?.lowercase(Locale.ROOT)
                    val classLower = if (className.isNotEmpty()) className.lowercase(Locale.ROOT) else null
                    val textLower = realText?.lowercase(Locale.ROOT)
                    val descLower = contentDesc?.lowercase(Locale.ROOT)
                    if (!hasBiometricCue && anyLowerContainsCue(idLower, classLower, textLower, descLower, BIOMETRIC_CUES)) {
                        hasBiometricCue = true
                    }
                    if (!hasKeyguardCue && anyLowerContainsCue(idLower, classLower, null, null, KEYGUARD_CUES)) {
                        hasKeyguardCue = true
                    }
                    if (!hasPaymentCue && anyLowerContainsCue(idLower, null, textLower, descLower, PAYMENT_CUES)) {
                        hasPaymentCue = true
                    }
                }

                node.getBoundsInScreen(rect)
                val clipped = if (screenW > 0 && screenH > 0) {
                    rect.intersect(0, 0, screenW, screenH)
                } else {
                    rect.width() > 0 && rect.height() > 0 && rect.right > 0 && rect.bottom > 0
                }
                val isClickable = node.isClickable
                val isLongClickable = node.isLongClickable
                val isEditable = node.isEditable
                val isCheckable = node.isCheckable
                val isScrollable = isEnabled && node.hasScrollCapability()
                val isFocused = node.isFocused
                val isSelected = node.isSelected
                val isInteractive = isClickable || isLongClickable || isEditable || isCheckable || isScrollable || isFocused

                val clickTarget = if (isClickable && isEnabled) {
                    NodeActionTarget.capture(node)
                } else {
                    clickableAncestor
                }
                val longClickTarget = if (isLongClickable && isEnabled) {
                    NodeActionTarget.capture(node)
                } else {
                    longClickableAncestor
                }
                val scrollTarget = if (isScrollable) {
                    NodeActionTarget.capture(node)
                } else {
                    scrollableAncestor
                }

                val meetsSize = isEditable || isFocused ||
                    (rect.width() >= MIN_NODE_SIZE_PX && rect.height() >= MIN_NODE_SIZE_PX)
                val nodeArea = if (clipped) rect.width().toLong() * rect.height().toLong() else 0L
                val isNearFullScreen = nodeArea * 100L >= screenArea * 90L
                val isEmptyFullScreenWrapper = isNearFullScreen &&
                    !isEditable && !isCheckable && !isScrollable &&
                    realText == null && contentDesc == null && viewId == null

                if (!isInteractive && labelCollector != null && depth <= collectorMaxDepth &&
                    labelCollector.size < MAX_AGGREGATED_LABELS
                ) {
                    val leafLabel = when {
                        isPassword -> "[PASSWORD]"
                        realText != null -> realText.trim()
                        contentDesc != null -> contentDesc.trim()
                        else -> null
                    }
                    if (!leafLabel.isNullOrEmpty() && !labelCollector.contains(leafLabel)) {
                        labelCollector.add(leafLabel)
                    }
                }

                val childCount = node.childCount
                val canAggregate = clipped && meetsSize && !isPassword &&
                    realText == null && contentDesc == null &&
                    (isClickable || isCheckable) && !isScrollable &&
                    nodeArea * 100L < screenArea * 45L && childCount > 0
                val ownCollector = if (canAggregate) ArrayList<String>(MAX_AGGREGATED_LABELS) else null
                val childCollector = when {
                    ownCollector != null -> ownCollector
                    isInteractive -> null
                    labelCollector != null && depth < collectorMaxDepth &&
                        labelCollector.size < MAX_AGGREGATED_LABELS -> labelCollector
                    else -> null
                }
                val nextCollectorMaxDepth = if (ownCollector != null) {
                    depth + MAX_LABEL_AGGREGATION_DEPTH
                } else {
                    collectorMaxDepth
                }
                val childWebViewRootDepth = when {
                    webViewRootDepth >= 0 -> webViewRootDepth
                    className.endsWith("WebView") -> depth
                    else -> -1
                }
                val effectiveMaxDepth = if (childWebViewRootDepth >= 0) {
                    minOf(MAX_TREE_DEPTH, childWebViewRootDepth + MAX_WEBVIEW_RELATIVE_DEPTH)
                } else {
                    MAX_TREE_DEPTH
                }

                val meaningful = !isEmptyFullScreenWrapper &&
                    (isInteractive || realText != null || contentDesc != null || hintText != null)
                val insertIdx = if (clipped && meetsSize && meaningful) {
                    val idx = elements.size
                    elements.add(
                        UiElementNode(
                            index = idx,
                            className = className.ifBlank { "View" },
                            text = if (isPassword) "[PASSWORD]" else realText,
                            contentDesc = contentDesc,
                            viewId = viewId,
                            boundsLeft = rect.left,
                            boundsTop = rect.top,
                            boundsRight = rect.right,
                            boundsBottom = rect.bottom,
                            clickable = isClickable,
                            editable = isEditable,
                            focused = isFocused,
                            scrollable = isScrollable,
                            checked = isNodeChecked(node),
                            longClickable = isLongClickable,
                            selected = isSelected,
                            hint = if (isPassword) null else hintText,
                        ),
                    )
                    indexedNodes.add(
                        IndexedNode(
                            index = idx,
                            node = node,
                            identity = AccessibilityNodeIdentity(
                                uniqueId = node.uniqueId.orEmpty(),
                                windowId = node.windowId,
                                packageName = node.packageName?.toString().orEmpty(),
                                className = className,
                                viewId = viewId.orEmpty(),
                                text = realText.orEmpty().take(120),
                                description = contentDesc.orEmpty().take(120),
                                password = isPassword,
                            ),
                            clickTarget = clickTarget,
                            longClickTarget = longClickTarget,
                            scrollTarget = scrollTarget,
                        ),
                    )
                    idx
                } else {
                    -1
                }

                if (depth < effectiveMaxDepth && childCount > 0 &&
                    visited < MAX_VISITED_NODES && elements.size < MAX_ELEMENTS &&
                    (childWebViewRootDepth < 0 || webViewVisited < MAX_WEBVIEW_NODES) &&
                    !isBudgetExceeded()
                ) {
                    for (i in 0 until childCount) {
                        if (visited >= MAX_VISITED_NODES || elements.size >= MAX_ELEMENTS || isBudgetExceeded()) break
                        if (childWebViewRootDepth >= 0 && webViewVisited >= MAX_WEBVIEW_NODES) break
                        val child = try {
                            node.getChild(i, PREFETCH_STRATEGY)
                        } catch (_: IllegalStateException) {
                            null
                        } ?: continue
                        visit(
                            node = child,
                            depth = depth + 1,
                            labelCollector = childCollector,
                            collectorMaxDepth = nextCollectorMaxDepth,
                            webViewRootDepth = childWebViewRootDepth,
                            clickableAncestor = clickTarget,
                            longClickableAncestor = longClickTarget,
                            scrollableAncestor = scrollTarget,
                        )
                    }
                }

                if (insertIdx >= 0 && insertIdx < elements.size) {
                    if (ownCollector != null && ownCollector.isNotEmpty()) {
                        elements[insertIdx] = elements[insertIdx].copy(
                            text = joinAggregatedLabels(ownCollector),
                        )
                        if (nodeArea * 100L < screenArea * 15L && ownCollector.size <= 2) {
                            var removed = false
                            for (j in elements.lastIndex downTo (insertIdx + 1)) {
                                val childEl = elements[j]
                                val childInteractive = childEl.clickable || childEl.longClickable ||
                                    childEl.editable || childEl.focused || childEl.scrollable
                                if (!childInteractive &&
                                    (childEl.text != null || childEl.contentDesc != null) &&
                                    (childEl.text == null || ownCollector.contains(childEl.text.trim())) &&
                                    (childEl.contentDesc == null || ownCollector.contains(childEl.contentDesc.trim()))
                                ) {
                                    elements.removeAt(j)
                                    indexedNodes.removeAt(j)
                                    removed = true
                                }
                            }
                            if (removed) {
                                for (j in (insertIdx + 1) until elements.size) {
                                    if (elements[j].index != j) {
                                        elements[j] = elements[j].copy(index = j)
                                        indexedNodes[j] = indexedNodes[j].copy(index = j)
                                    }
                                }
                            }
                        }
                    }
                    if (focusedSummary == null && isFocused) {
                        focusedSummary = elements[insertIdx].compactSummary()
                    }
                }
            } finally {
                activePath.remove(node)
            }
        }

        for (root in candidateRoots) {
            if (visited > 0 && isBudgetExceeded()) break
            visit(root, 0, null, 0, -1, null, null, null)
        }
        val visitMs = SystemClock.elapsedRealtime() - visitStartMs

        if (primaryWindowId >= 0) {
            lastNodeSnapshot = NodeSnapshot(
                serviceToken = connectionToken,
                packageName = activePackage.orEmpty(),
                windowId = primaryWindowId,
                contentGeneration = windowContentGenerations.current(primaryWindowId),
                truncated = truncated,
                displayId = displayId,
                indexedNodes = indexedNodes.toList(),
            )
        } else {
            lastNodeSnapshot = null
        }

        val sensitiveReason = resolveSensitiveReason(
            topPackage = activePackage,
            hasPasswordField = hasPasswordField,
            hasBiometricCue = hasBiometricCue,
            hasKeyguardCue = hasKeyguardCue,
            hasPaymentCue = hasPaymentCue,
        )
        val totalMs = SystemClock.elapsedRealtime() - totalStartMs
        Log.i(
            TIMING_TAG,
            "d=$displayId winMs=$windowsMs focusMs=$focusMs visitMs=$visitMs roots=${candidateRoots.size} visited=$visited web=$webViewVisited el=${elements.size} trunc=$truncated totalMs=$totalMs",
        )

        return AccessibilityUiSnapshot(
            elements = elements,
            focusedElement = focusedSummary,
            topPackage = activePackage,
            sensitiveReason = sensitiveReason,
            displayId = displayId,
        )
    }

    /** Attempts semantic ACTION_CLICK on a previously snapshotted element or its clickable ancestor. */
    fun clickSnapshotNode(index: Int): NodeActionResult {
        val snapshot = lastNodeSnapshot
            ?: return NodeActionResult.failure("NO_SNAPSHOT", "No accessibility snapshot available")
        return clickNode(snapshot, index)
    }

    internal fun clickNode(snapshot: NodeSnapshot, index: Int): NodeActionResult =
        withValidatedIndexedNode(snapshot, index) { indexed ->
            val node = indexed.node
            val actionable = indexed.clickTarget?.resolveFor(node)
            if (indexed.clickTarget != null && actionable == null) {
                NodeActionResult.failure("STALE_ACTION_TARGET", "Clickable target changed")
            } else if (actionable != null) {
                when (performNodeAction(actionable, AccessibilityNodeInfo.ACTION_CLICK, connectionToken = snapshot.serviceToken)) {
                    ActionDispatch.ACCEPTED -> NodeActionResult.success("ACTION_CLICK")
                    ActionDispatch.REJECTED -> NodeActionResult.failure("ACTION_FAILED", "Node rejected click action")
                    ActionDispatch.NOT_DISPATCHED -> NodeActionResult.failure("SERVICE_TIMEOUT", "Click action not dispatched")
                    ActionDispatch.OUTCOME_UNKNOWN -> NodeActionResult.outcomeUnknown()
                }
            } else {
                val bounds = clippedNodeBounds(node, snapshot.displayId)
                if (bounds.isEmpty) {
                    NodeActionResult.failure("INVALID_NODE_BOUNDS", "Node has no clickable bounds")
                } else {
                    gestureTapOnConnection(
                        x = bounds.centerX().toFloat(),
                        y = bounds.centerY().toFloat(),
                        durationMs = DEFAULT_TAP_DURATION_MS,
                        displayId = snapshot.displayId,
                        connectionToken = snapshot.serviceToken,
                    )
                }
            }
        }

    fun longClickSnapshotNode(index: Int, durationMs: Long = DEFAULT_LONG_PRESS_MS): NodeActionResult {
        val snapshot = lastNodeSnapshot
            ?: return NodeActionResult.failure("NO_SNAPSHOT", "No accessibility snapshot available")
        return longClickNode(snapshot, index, durationMs)
    }

    internal fun longClickNode(
        snapshot: NodeSnapshot,
        index: Int,
        durationMs: Long = DEFAULT_LONG_PRESS_MS,
    ): NodeActionResult = withValidatedIndexedNode(snapshot, index) { indexed ->
        val node = indexed.node
        val actionable = indexed.longClickTarget?.resolveFor(node)
        if (indexed.longClickTarget != null && actionable == null) {
            NodeActionResult.failure("STALE_ACTION_TARGET", "Long-clickable target changed")
        } else if (actionable != null) {
            when (performNodeAction(actionable, AccessibilityNodeInfo.ACTION_LONG_CLICK, connectionToken = snapshot.serviceToken)) {
                ActionDispatch.ACCEPTED -> NodeActionResult.success("ACTION_LONG_CLICK")
                ActionDispatch.REJECTED -> NodeActionResult.failure("ACTION_FAILED", "Node rejected long click")
                ActionDispatch.NOT_DISPATCHED -> NodeActionResult.failure("SERVICE_TIMEOUT", "Long click not dispatched")
                ActionDispatch.OUTCOME_UNKNOWN -> NodeActionResult.outcomeUnknown()
            }
        } else {
            val bounds = clippedNodeBounds(node, snapshot.displayId)
            if (bounds.isEmpty) {
                NodeActionResult.failure("INVALID_NODE_BOUNDS", "Node has no bounds")
            } else {
                gestureTapOnConnection(
                    x = bounds.centerX().toFloat(),
                    y = bounds.centerY().toFloat(),
                    durationMs = durationMs.coerceIn(300L, 3_000L),
                    displayId = snapshot.displayId,
                    connectionToken = snapshot.serviceToken,
                ).let { if (it.ok) it.copy(method = "GESTURE_LONG_PRESS") else it }
            }
        }
    }

    fun scrollSnapshotNode(
        index: Int,
        direction: ScrollDirection,
        amount: ScrollAmount = ScrollAmount.PAGE,
    ): ScrollActionResult {
        val snapshot = lastNodeSnapshot
            ?: return ScrollActionResult.failure(direction, "NO_SNAPSHOT", "No accessibility snapshot available", targetIndex = index)
        val validation = runAccessibilityQuery { validateNode(snapshot, index, forScrollContainer = true) }
            ?: return ScrollActionResult.failure(direction, "SERVICE_TIMEOUT", "Scroll query timed out", targetIndex = index)
        val indexed = when (validation) {
            is NodeValidation.Invalid -> return ScrollActionResult.failure(
                direction = direction,
                code = validation.result.code,
                message = validation.result.message,
                targetIndex = index,
            )
            is NodeValidation.Valid -> validation.indexed
        }
        val scrollable = indexed.scrollTarget?.resolveFor(indexed.node)
            ?: return ScrollActionResult.failure(direction, "NOT_SCROLLABLE", "Node is not scrollable", targetIndex = index)
        return executeScroll(scrollable, direction, index, amount, snapshot.displayId, snapshot.serviceToken)
    }

    fun scrollCurrent(
        direction: ScrollDirection,
        amount: ScrollAmount = ScrollAmount.PAGE,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): ScrollActionResult {
        val connectionToken = serviceToken
        val target = runAccessibilityQuery {
            activeRootOnDisplay(displayId)?.let { root ->
                AccessibilityScrollHeuristics.findBestScrollableNode(
                    root = root,
                    direction = direction,
                    ensureActive = queryExecutor::ensureActive,
                    clippedBounds = { node -> clippedNodeBounds(node, displayId) },
                )
            }
        } ?: return ScrollActionResult.failure(direction, "NO_ACTIVE_WINDOW", "No active window for scroll")
        return executeScroll(target, direction, null, amount, displayId, connectionToken)
    }

    private fun executeScroll(
        target: AccessibilityNodeInfo,
        direction: ScrollDirection,
        targetIndex: Int?,
        amount: ScrollAmount,
        displayId: Int,
        connectionToken: Long,
    ): ScrollActionResult = scrollActionLock.withLock {
        if (instance !== this || connectionToken != serviceToken) {
            return ScrollActionResult.failure(direction, "SERVICE_RECONNECTED", "Service reconnected", targetIndex = targetIndex)
        }
        val startedAt = SystemClock.elapsedRealtime()
        val refreshed = runAccessibilityQuery { target.refresh() } == true
        if (!refreshed || !target.isVisibleToUser || !target.isEnabled) {
            return ScrollActionResult.failure(direction, "STALE_NODE", "Scroll target became stale", targetIndex = targetIndex)
        }
        if (target.exposesOnlyOppositeAxis(direction)) {
            return ScrollActionResult.failure(
                direction = direction,
                code = "AXIS_MISMATCH",
                message = "Target only supports the opposite scroll axis",
                targetIndex = targetIndex,
                elapsedMs = SystemClock.elapsedRealtime() - startedAt,
            )
        }
        val pkg = target.packageName?.toString().orEmpty()
        val windowId = target.windowId
        val beforeAnchors = runAccessibilityQuery {
            AccessibilityScrollHeuristics.scrollContentAnchors(target, queryExecutor::ensureActive)
        }.orEmpty()
        val targetIdentity = ScrollTargetIdentity.from(target)
        val beforeSeq = currentScrollEventSequence()
        val method = if (amount == ScrollAmount.PAGE) {
            AccessibilityScrollHeuristics.chooseScrollMethod(target, direction)
        } else {
            null
        }
        var methodName = method?.name.orEmpty()

        return withScrollEventObservation(pkg, windowId) {
            val dispatch = method?.let { performNodeAction(target, it.actionId, it.args, connectionToken) }
            if (dispatch == ActionDispatch.NOT_DISPATCHED) {
                return ScrollActionResult.failure(direction, "SERVICE_TIMEOUT", "Scroll action not dispatched", targetIndex = targetIndex)
            }
            if (dispatch == ActionDispatch.OUTCOME_UNKNOWN) {
                return ScrollActionResult.failure(
                    direction = direction,
                    code = NodeActionResult.CODE_OUTCOME_UNKNOWN,
                    message = "Scroll outcome unknown",
                    method = methodName,
                    targetIndex = targetIndex,
                    elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                )
            }
            var accepted = dispatch == ActionDispatch.ACCEPTED
            if (!accepted) {
                val atBoundaryBeforeGesture = runAccessibilityQuery {
                    target.refresh() && AccessibilityScrollHeuristics.isAtScrollBoundary(target, direction)
                } == true
                if (atBoundaryBeforeGesture) {
                    return ScrollActionResult.boundary(
                        direction = direction,
                        method = methodName,
                        targetIndex = targetIndex,
                        elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                    )
                }
                val bounds = clippedNodeBounds(target, displayId)
                val gesture = direction.gestureWithin(bounds, amount)
                    ?: return ScrollActionResult.failure(direction, "INVALID_NODE_BOUNDS", "Empty scroll bounds", targetIndex = targetIndex)
                methodName = "GESTURE_SWIPE"
                val gestureResult = gestureSwipeOnConnection(
                    x1 = gesture.start.x.toFloat(),
                    y1 = gesture.start.y.toFloat(),
                    x2 = gesture.end.x.toFloat(),
                    y2 = gesture.end.y.toFloat(),
                    durationMs = SCROLL_GESTURE_DURATION_MS,
                    displayId = displayId,
                    connectionToken = connectionToken,
                )
                if (!gestureResult.ok) {
                    return ScrollActionResult.failure(
                        direction = direction,
                        code = gestureResult.code,
                        message = gestureResult.message,
                        method = methodName,
                        targetIndex = targetIndex,
                        elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                    )
                }
                accepted = true
            }
            if (!accepted) {
                return ScrollActionResult.failure(direction, "ACTION_FAILED", "Scroll rejected", methodName, targetIndex)
            }

            val signal = awaitScrollSignal(
                afterSequence = beforeSeq,
                packageName = pkg,
                windowId = windowId,
                targetIdentity = targetIdentity,
                timeoutMillis = SCROLL_VERIFY_TIMEOUT_MS,
                allowDescendantMatch = methodName == "GESTURE_SWIPE",
                axis = direction.axis,
            )
            val afterAnchors = runAccessibilityQuery {
                if (target.refresh()) {
                    AccessibilityScrollHeuristics.scrollContentAnchors(target, queryExecutor::ensureActive)
                } else {
                    emptyList()
                }
            }.orEmpty()
            val eventDelta = signal?.axisDelta(direction.axis)?.takeIf { it != 0 }
            val anchorDelta = AccessibilityScrollHeuristics.inferScrollAnchorDelta(beforeAnchors, afterAnchors, direction)
            val delta = eventDelta ?: anchorDelta
            val source = when {
                eventDelta != null -> ScrollMovementSource.EVENT
                anchorDelta != null -> ScrollMovementSource.ANCHOR_MOTION
                else -> null
            }
            val boundary = runAccessibilityQuery {
                target.refresh() && AccessibilityScrollHeuristics.isAtScrollBoundary(target, direction, signal)
            } == true
            val evidence = AccessibilityScrollHeuristics.classifyEvidence(direction, delta, source, boundary)
            val elapsedMs = SystemClock.elapsedRealtime() - startedAt

            when (evidence) {
                ScrollEvidence.DIRECTION_MISMATCH -> ScrollActionResult.failure(
                    direction = direction,
                    code = "DIRECTION_MISMATCH",
                    message = "Content scrolled opposite to requested direction",
                    method = methodName,
                    targetIndex = targetIndex,
                    elapsedMs = elapsedMs,
                )
                ScrollEvidence.MOVED_BY_EVENT,
                ScrollEvidence.MOVED_BY_ANCHOR_MOTION,
                -> ScrollActionResult(
                    ok = true,
                    direction = direction,
                    moved = true,
                    atBoundary = boundary,
                    method = methodName,
                    deltaX = delta.takeIf { direction.axis == ScrollAxis.HORIZONTAL },
                    deltaY = delta.takeIf { direction.axis == ScrollAxis.VERTICAL },
                    verifiedBy = if (evidence == ScrollEvidence.MOVED_BY_EVENT) "scroll_event" else "anchor_motion",
                    elapsedMs = elapsedMs,
                    targetIndex = targetIndex,
                )
                ScrollEvidence.AT_BOUNDARY -> ScrollActionResult.boundary(direction, methodName, targetIndex, elapsedMs)
                ScrollEvidence.UNVERIFIED -> ScrollActionResult(
                    ok = true,
                    direction = direction,
                    moved = false,
                    atBoundary = null,
                    method = methodName,
                    verifiedBy = "dispatched",
                    elapsedMs = elapsedMs,
                    targetIndex = targetIndex,
                )
            }
        }
    }

    fun tap(
        x: Float,
        y: Float,
        durationMs: Long = DEFAULT_TAP_DURATION_MS,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): Boolean {
        if (!x.isFinite() || !y.isFinite() || x < 0f || y < 0f) return false
        return gestureTapOnConnection(x, y, durationMs.coerceIn(20L, 400L), displayId, serviceToken).ok
    }

    fun longPress(
        x: Float,
        y: Float,
        durationMs: Long = DEFAULT_LONG_PRESS_MS,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): Boolean {
        if (!x.isFinite() || !y.isFinite() || x < 0f || y < 0f) return false
        return gestureTapOnConnection(x, y, durationMs.coerceIn(300L, 3_000L), displayId, serviceToken).ok
    }

    fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 320L,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): Boolean {
        if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite() ||
            x1 < 0f || y1 < 0f || x2 < 0f || y2 < 0f
        ) {
            return false
        }
        return gestureSwipeOnConnection(x1, y1, x2, y2, durationMs.coerceIn(50L, 4_000L), displayId, serviceToken).ok
    }

    fun performKeyAction(keyCode: Int): Boolean {
        val action = when (keyCode) {
            KeyEvent.KEYCODE_BACK -> GLOBAL_ACTION_BACK
            KeyEvent.KEYCODE_HOME -> GLOBAL_ACTION_HOME
            KeyEvent.KEYCODE_APP_SWITCH -> GLOBAL_ACTION_RECENTS
            KeyEvent.KEYCODE_NOTIFICATION -> GLOBAL_ACTION_NOTIFICATIONS
            KeyEvent.KEYCODE_POWER -> GLOBAL_ACTION_LOCK_SCREEN
            KeyEvent.KEYCODE_SYSRQ -> GLOBAL_ACTION_TAKE_SCREENSHOT
            else -> return false
        }
        return runNodeActionOnMainSync {
            if (performGlobalAction(action)) {
                NodeActionResult.success("GLOBAL_ACTION")
            } else {
                NodeActionResult.failure("ACTION_FAILED", "Global action rejected")
            }
        }.ok
    }

    fun performGlobalActionByName(name: String): NodeActionResult {
        val normalized = name.trim().uppercase(Locale.ROOT)
        val action = when (normalized) {
            "BACK" -> GLOBAL_ACTION_BACK
            "HOME" -> GLOBAL_ACTION_HOME
            "RECENTS", "OVERVIEW", "APP_SWITCH" -> GLOBAL_ACTION_RECENTS
            "NOTIFICATIONS", "NOTIFICATION" -> GLOBAL_ACTION_NOTIFICATIONS
            "QUICK_SETTINGS" -> GLOBAL_ACTION_QUICK_SETTINGS
            "TAKE_SCREENSHOT", "SCREENSHOT" -> GLOBAL_ACTION_TAKE_SCREENSHOT
            "LOCK_SCREEN", "LOCK" -> GLOBAL_ACTION_LOCK_SCREEN
            "DISMISS_NOTIFICATION_SHADE", "CLOSE_NOTIFICATIONS" -> GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE
            else -> return NodeActionResult.failure("INVALID_ARGUMENT", "Unsupported global action: $name")
        }
        return runNodeActionOnMainSync {
            if (performGlobalAction(action)) {
                NodeActionResult.success("GLOBAL_ACTION_$normalized")
            } else {
                NodeActionResult.failure("ACTION_FAILED", "System rejected global action $normalized")
            }
        }
    }

    fun imeEnter(displayId: Int = Display.DEFAULT_DISPLAY): NodeActionResult {
        val connectionToken = serviceToken
        val node = runAccessibilityQuery { findFocusedEditableNode(displayId) }
            ?: return NodeActionResult.failure("NO_FOCUSED_EDITABLE", "No focused editable node")
        return when (performNodeAction(
            node = node,
            action = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id,
            connectionToken = connectionToken,
        )) {
            ActionDispatch.ACCEPTED -> NodeActionResult.success("ACTION_IME_ENTER")
            ActionDispatch.REJECTED -> NodeActionResult.failure("ACTION_FAILED", "Node rejected IME enter")
            ActionDispatch.NOT_DISPATCHED -> NodeActionResult.failure("SERVICE_TIMEOUT", "IME enter not dispatched")
            ActionDispatch.OUTCOME_UNKNOWN -> NodeActionResult.outcomeUnknown()
        }
    }

    /**
     * Replaces text on the focused editable field (falling back to the first visible editable node)
     * via ACTION_SET_TEXT, and falls back to temporary sensitive clipboard ACTION_PASTE when rejected.
     */
    fun inputTextOrPaste(
        text: String,
        displayId: Int = Display.DEFAULT_DISPLAY,
        replaceExisting: Boolean = true,
    ): Boolean {
        val connectionToken = serviceToken
        val target = runAccessibilityQuery {
            findFocusedEditableNode(displayId)
                ?: activeRootOnDisplay(displayId)?.let { findEditableNode(it) }
                ?: findEditableNodeInWindows(displayId)
        } ?: return false

        val plan = if (replaceExisting) {
            TextEditPlanner.Plan(text = text, cursor = text.length)
        } else {
            runAccessibilityQuery {
                if (TextEditPlanner.canSafelyReconstruct(
                        password = target.isPassword,
                        textAvailable = target.text != null,
                        textLength = target.realText().length,
                        selectionStart = target.textSelectionStart,
                        selectionEnd = target.textSelectionEnd,
                    )
                ) {
                    TextEditPlanner.insertAtSelection(
                        currentText = target.realText(),
                        insertedText = text,
                        selectionStart = target.textSelectionStart,
                        selectionEnd = target.textSelectionEnd,
                    )
                } else {
                    null
                }
            } ?: TextEditPlanner.Plan(text = text, cursor = text.length)
        }

        if (!target.isFocused) {
            performNodeAction(target, AccessibilityNodeInfo.ACTION_FOCUS, connectionToken = connectionToken)
        }
        val direct = setNodeText(target, plan.text, plan.cursor, connectionToken)
        if (direct.ok || direct.outcomeUnknown) return direct.ok
        if (direct.code != "ACTION_FAILED") return false

        val pasted = when (val result = callOnMainSync(connectionToken) {
            pasteWithTemporaryClipboard(target, text)
        }) {
            is MainThreadCallResult.Completed -> result.value ?: NodeActionResult.outcomeUnknown()
            MainThreadCallResult.NOT_STARTED -> NodeActionResult.failure("SERVICE_TIMEOUT", "Paste not dispatched")
            MainThreadCallResult.OUTCOME_UNKNOWN -> NodeActionResult.outcomeUnknown().copy(clipboardWritten = true)
        }
        return pasted.ok
    }

    fun inputTextToFocused(text: String): Boolean = inputTextOrPaste(text, Display.DEFAULT_DISPLAY, replaceExisting = true)

    fun copyToClipboard(text: String): NodeActionResult = runNodeActionOnMainSync {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return@runNodeActionOnMainSync NodeActionResult.failure("CLIPBOARD_UNAVAILABLE", "Clipboard unavailable")
        clipboard.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, text))
        NodeActionResult.success("CLIPBOARD_SET")
    }

    fun readClipboard(): ClipboardReadResult = runOnMainSync {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return@runOnMainSync ClipboardReadResult.failure()
        val clip = runCatching { clipboard.primaryClip }.getOrNull()
            ?: return@runOnMainSync ClipboardReadResult.failure()
        if (clip.itemCount <= 0) return@runOnMainSync ClipboardReadResult.failure()
        ClipboardReadResult(
            ok = true,
            text = clip.getItemAt(0).coerceToText(this)?.toString().orEmpty(),
        )
    } ?: ClipboardReadResult.failure(code = "SERVICE_TIMEOUT")

    fun captureScreenshotJpeg(
        maxLongEdge: Int = 1280,
        quality: Int = 78,
        displayId: Int = Display.DEFAULT_DISPLAY,
        excludeOwnOverlays: Boolean = true,
    ): CapturedFrame? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val bitmap = if (excludeOwnOverlays &&
            displayId == Display.DEFAULT_DISPLAY &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        ) {
            screenshotCapturer.captureExcludingOwnOverlays()
                ?: screenshotCapturer.captureDisplayBitmap(displayId)
        } else {
            screenshotCapturer.captureDisplayBitmap(displayId)
        } ?: return null

        return try {
            EngineImageCodec.encodeBitmapToJpeg(
                source = bitmap,
                maxLongEdge = maxLongEdge,
                quality = quality,
            )
        } catch (_: Throwable) {
            null
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun setNodeText(
        node: AccessibilityNodeInfo,
        text: String,
        cursor: Int,
        connectionToken: Long,
    ): NodeActionResult {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        when (performNodeAction(node, AccessibilityNodeInfo.ACTION_SET_TEXT, args, connectionToken)) {
            ActionDispatch.REJECTED -> return NodeActionResult.failure("ACTION_FAILED", "Node rejected ACTION_SET_TEXT")
            ActionDispatch.NOT_DISPATCHED -> return NodeActionResult.failure("SERVICE_TIMEOUT", "ACTION_SET_TEXT not dispatched")
            ActionDispatch.OUTCOME_UNKNOWN -> return NodeActionResult.outcomeUnknown()
            ActionDispatch.ACCEPTED -> Unit
        }
        val safeCursor = cursor.coerceIn(0, text.length)
        val refreshed = runAccessibilityQuery { node.refresh() } == true
        if (refreshed) {
            val selectionArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, safeCursor)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, safeCursor)
            }
            performNodeAction(node, AccessibilityNodeInfo.ACTION_SET_SELECTION, selectionArgs, connectionToken)
        }
        val verified = if (node.isPassword) null else (refreshed && node.realText() == text)
        return NodeActionResult.success("ACTION_SET_TEXT", verified = verified)
    }

    private fun pasteWithTemporaryClipboard(node: AccessibilityNodeInfo, text: String): NodeActionResult {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return NodeActionResult.failure("CLIPBOARD_UNAVAILABLE", "Clipboard unavailable")
        val originalClip = runCatching { clipboard.primaryClip }.getOrNull()
        val tempLabel = "$CLIP_LABEL:${CLIP_IDS.incrementAndGet()}"
        val tempClip = ClipData.newPlainText(tempLabel, text).apply {
            description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        if (runCatching { clipboard.setPrimaryClip(tempClip) }.isFailure) {
            return NodeActionResult.failure("CLIPBOARD_WRITE_FAILED", "Failed to write temporary clip")
        }
        val result = try {
            if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                NodeActionResult.success("ACTION_PASTE")
            } else {
                NodeActionResult.failure("ACTION_FAILED", "Node rejected ACTION_PASTE")
            }
        } catch (_: Throwable) {
            NodeActionResult.outcomeUnknown()
        } finally {
            restoreClipboardIfStillOwned(clipboard, tempLabel, originalClip)
        }
        return result.copy(clipboardWritten = true)
    }

    private fun restoreClipboardIfStillOwned(
        clipboard: ClipboardManager,
        tempLabel: String,
        originalClip: ClipData?,
    ) {
        val currentClip = runCatching { clipboard.primaryClip }.getOrNull() ?: return
        if (currentClip.description?.label?.toString() != tempLabel) return
        try {
            if (originalClip != null) {
                clipboard.setPrimaryClip(originalClip)
            } else {
                clipboard.clearPrimaryClip()
            }
        } catch (_: Throwable) {
        }
    }

    private fun observeScrollEvent(event: AccessibilityEvent) {
        scrollEventObservationGate.withMatchingObservation(
            packageName = event.packageName?.toString().orEmpty(),
            windowId = event.windowId,
            eventTimeMillis = event.eventTime,
        ) { observation ->
            val eventCopy = try {
                AccessibilityEvent(event)
            } catch (_: RuntimeException) {
                return@withMatchingObservation
            }
            scrollEventExecutor.execute {
                if (!scrollEventObservationGate.isActive(observation)) return@execute
                val signal = resolveScrollSignal(eventCopy) ?: return@execute
                if (scrollEventObservationGate.isActive(observation)) {
                    recordScrollSignal(signal)
                }
            }
        }
    }

    private fun resolveScrollSignal(event: AccessibilityEvent): ScrollSignal? {
        val source = runCatching { event.getSource(0) }.getOrNull() ?: return null
        return ScrollSignal(
            sequence = 0L,
            packageName = event.packageName?.toString().orEmpty(),
            windowId = event.windowId,
            deltaX = event.scrollDeltaX,
            deltaY = event.scrollDeltaY,
            scrollX = event.scrollX,
            scrollY = event.scrollY,
            maxScrollX = event.maxScrollX,
            maxScrollY = event.maxScrollY,
            fromIndex = event.fromIndex,
            toIndex = event.toIndex,
            sourceUniqueId = source.uniqueId.orEmpty(),
            sourceViewId = source.viewIdResourceName.orEmpty(),
            sourceClassName = source.className?.toString().orEmpty(),
            sourceBounds = source.boundsInScreenRect(),
        )
    }

    private fun recordScrollSignal(signal: ScrollSignal) {
        scrollEventLock.withLock {
            scrollEventSequence++
            recentScrollSignals.addLast(signal.copy(sequence = scrollEventSequence))
            while (recentScrollSignals.size > MAX_SCROLL_SIGNALS) {
                recentScrollSignals.removeFirst()
            }
            scrollEventArrived.signalAll()
        }
    }

    private fun currentScrollEventSequence(): Long = scrollEventLock.withLock { scrollEventSequence }

    private fun awaitScrollSignal(
        afterSequence: Long,
        packageName: String,
        windowId: Int,
        targetIdentity: ScrollTargetIdentity,
        timeoutMillis: Long,
        allowDescendantMatch: Boolean,
        axis: ScrollAxis,
    ): ScrollSignal? {
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        scrollEventLock.withLock {
            while (true) {
                val match = recentScrollSignals.firstOrNull { candidate ->
                    candidate.sequence > afterSequence &&
                        candidate.windowId == windowId &&
                        candidate.packageName == packageName &&
                        candidate.matchesTarget(targetIdentity, allowDescendantMatch, axis)
                }
                if (match != null) return match
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) return null
                try {
                    scrollEventArrived.await(remaining, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
            }
        }
    }

    private inline fun <T> withScrollEventObservation(
        packageName: String,
        windowId: Int,
        block: () -> T,
    ): T {
        val observation = scrollEventObservationGate.begin(
            packageName = packageName,
            windowId = windowId,
            validForMillis = SCROLL_EVENT_OBSERVATION_TIMEOUT_MS,
        )
        return try {
            block()
        } finally {
            scrollEventObservationGate.end(observation)
        }
    }

    private fun withValidatedIndexedNode(
        snapshot: NodeSnapshot,
        index: Int,
        block: (IndexedNode) -> NodeActionResult,
    ): NodeActionResult {
        val validation = runAccessibilityQuery { validateNode(snapshot, index) }
            ?: return NodeActionResult.failure("SERVICE_TIMEOUT", "Node validation timed out")
        return when (validation) {
            is NodeValidation.Invalid -> validation.result
            is NodeValidation.Valid -> block(validation.indexed)
        }
    }

    private fun validateNode(
        snapshot: NodeSnapshot,
        index: Int,
        forScrollContainer: Boolean = false,
    ): NodeValidation {
        if (snapshot.serviceToken != serviceToken) {
            return NodeValidation.Invalid(NodeActionResult.failure("SERVICE_RECONNECTED", "Service reconnected"))
        }
        val indexed = snapshot.find(index)
            ?: return NodeValidation.Invalid(NodeActionResult.failure("INVALID_NODE_INDEX", "Element #$index not found"))
        val activeRoot = activeRootOnDisplay(snapshot.displayId)
            ?: return NodeValidation.Invalid(NodeActionResult.failure("STALE_WINDOW", "Active window unavailable"))
        if (activeRoot.windowId != snapshot.windowId ||
            activeRoot.packageName?.toString().orEmpty() != snapshot.packageName
        ) {
            return NodeValidation.Invalid(NodeActionResult.failure("STALE_WINDOW", "Active window changed"))
        }
        val allowDynamicScroll = forScrollContainer && indexed.scrollTarget != null
        if (!allowDynamicScroll &&
            windowContentGenerations.current(snapshot.windowId) != snapshot.contentGeneration &&
            !snapshot.hasUnambiguousIdentity(indexed)
        ) {
            return NodeValidation.Invalid(NodeActionResult.failure("STALE_CONTENT", "Window content changed"))
        }
        val node = indexed.node
        queryExecutor.ensureActive()
        if (!runCatching { node.refresh() }.getOrDefault(false)) {
            return NodeValidation.Invalid(NodeActionResult.failure("STALE_NODE", "Node no longer valid"))
        }
        if (!indexed.identityMatches(node)) {
            return NodeValidation.Invalid(NodeActionResult.failure("IDENTITY_CHANGED", "Node identity changed"))
        }
        if (!node.isVisibleToUser || !node.isEnabled) {
            return NodeValidation.Invalid(NodeActionResult.failure("NODE_NOT_ACTIONABLE", "Node invisible or disabled"))
        }
        return NodeValidation.Valid(indexed)
    }

    private fun gestureTapOnConnection(
        x: Float,
        y: Float,
        durationMs: Long,
        displayId: Int,
        connectionToken: Long,
    ): NodeActionResult = dispatchGestureResult(
        path = Path().apply {
            moveTo(x, y)
            lineTo(x, y)
        },
        durationMs = durationMs.coerceIn(1L, 3_000L),
        successMethod = "GESTURE_TAP",
        displayId = displayId,
        connectionToken = connectionToken,
    )

    private fun gestureSwipeOnConnection(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
        displayId: Int,
        connectionToken: Long,
    ): NodeActionResult = dispatchGestureResult(
        path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        },
        durationMs = durationMs.coerceIn(50L, 4_000L),
        successMethod = "GESTURE_SWIPE",
        displayId = displayId,
        connectionToken = connectionToken,
    )

    private fun dispatchGestureResult(
        path: Path,
        durationMs: Long,
        successMethod: String,
        displayId: Int,
        connectionToken: Long,
    ): NodeActionResult {
        if (instance !== this || connectionToken != serviceToken || Thread.currentThread().isInterrupted) {
            return NodeActionResult.failure("SERVICE_RECONNECTED", "Service connection invalidated")
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return NodeActionResult.failure("GESTURE_NOT_DISPATCHED", "Cannot wait for gesture on main thread")
        }
        val latch = CountDownLatch(1)
        val gate = MainThreadCallGate()
        val outcome = AtomicReference<GestureDispatch>()
        val posted = mainHandler.post {
            if (!gate.tryStart()) {
                latch.countDown()
                return@post
            }
            if (instance !== this || connectionToken != serviceToken) {
                outcome.set(GestureDispatch.NOT_DISPATCHED)
                gate.finish()
                latch.countDown()
                return@post
            }
            val gesture = runCatching {
                GestureDescription.Builder().apply {
                    if (displayId != Display.DEFAULT_DISPLAY) {
                        setDisplayId(displayId)
                    }
                    addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
                }.build()
            }.getOrElse {
                outcome.set(GestureDispatch.NOT_DISPATCHED)
                gate.finish()
                latch.countDown()
                return@post
            }
            val dispatched = try {
                dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            outcome.set(GestureDispatch.COMPLETED)
                            gate.finish()
                            latch.countDown()
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            outcome.set(GestureDispatch.CANCELLED)
                            gate.finish()
                            latch.countDown()
                        }
                    },
                    GESTURE_CALLBACK_HANDLER,
                )
            } catch (_: Throwable) {
                outcome.set(GestureDispatch.OUTCOME_UNKNOWN)
                gate.finish()
                latch.countDown()
                return@post
            }
            if (!dispatched) {
                outcome.set(GestureDispatch.NOT_DISPATCHED)
                gate.finish()
                latch.countDown()
            }
        }
        if (!posted) {
            return NodeActionResult.failure("GESTURE_NOT_DISPATCHED", "Main handler rejected gesture")
        }
        val completed = try {
            latch.await(durationMs + GESTURE_CALLBACK_GRACE_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!completed) {
            return if (gate.cancelIfPending()) {
                NodeActionResult.failure("GESTURE_NOT_DISPATCHED", "Gesture cancelled before dispatch")
            } else {
                NodeActionResult.outcomeUnknown()
            }
        }
        return when (outcome.get()) {
            GestureDispatch.COMPLETED -> NodeActionResult.success(successMethod)
            GestureDispatch.CANCELLED,
            GestureDispatch.OUTCOME_UNKNOWN,
            -> NodeActionResult.outcomeUnknown()
            GestureDispatch.NOT_DISPATCHED,
            null,
            -> NodeActionResult.failure("GESTURE_NOT_DISPATCHED", "System rejected gesture")
        }
    }

    private fun performNodeAction(
        node: AccessibilityNodeInfo,
        action: Int,
        args: Bundle? = null,
        connectionToken: Long = serviceToken,
    ): ActionDispatch = when (val result = callOnMainSync(connectionToken) {
        if (args == null) node.performAction(action) else node.performAction(action, args)
    }) {
        is MainThreadCallResult.Completed -> if (result.value == true) ActionDispatch.ACCEPTED else ActionDispatch.REJECTED
        MainThreadCallResult.NOT_STARTED -> ActionDispatch.NOT_DISPATCHED
        MainThreadCallResult.OUTCOME_UNKNOWN -> ActionDispatch.OUTCOME_UNKNOWN
    }

    private fun runNodeActionOnMainSync(block: () -> NodeActionResult): NodeActionResult =
        when (val result = callOnMainSync(block = block)) {
            is MainThreadCallResult.Completed -> result.value
                ?: NodeActionResult.failure("ACTION_FAILED", "Accessibility action failed")
            MainThreadCallResult.NOT_STARTED -> NodeActionResult.failure("SERVICE_TIMEOUT", "Main thread unresponsive")
            MainThreadCallResult.OUTCOME_UNKNOWN -> NodeActionResult.outcomeUnknown()
        }

    private fun <T> runOnMainSync(block: () -> T): T? =
        when (val result = callOnMainSync(block = block)) {
            is MainThreadCallResult.Completed -> result.value
            MainThreadCallResult.NOT_STARTED,
            MainThreadCallResult.OUTCOME_UNKNOWN,
            -> null
        }

    private fun <T> callOnMainSync(
        connectionToken: Long = serviceToken,
        block: () -> T,
    ): MainThreadCallResult<T> {
        if (instance !== this || connectionToken != serviceToken || Thread.currentThread().isInterrupted) {
            return MainThreadCallResult.NOT_STARTED
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return try {
                MainThreadCallResult.Completed(block())
            } catch (_: Throwable) {
                MainThreadCallResult.OUTCOME_UNKNOWN
            }
        }
        val latch = CountDownLatch(1)
        val gate = MainThreadCallGate()
        var value: T? = null
        var failed = false
        var invalidated = false
        val posted = mainHandler.post {
            if (gate.tryStart()) {
                try {
                    if (instance === this && connectionToken == serviceToken) {
                        value = block()
                    } else {
                        invalidated = true
                    }
                } catch (_: Throwable) {
                    failed = true
                } finally {
                    gate.finish()
                }
            }
            latch.countDown()
        }
        if (!posted) return MainThreadCallResult.NOT_STARTED
        val completed = try {
            latch.await(MAIN_SYNC_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!completed) {
            return if (gate.cancelIfPending()) {
                MainThreadCallResult.NOT_STARTED
            } else {
                MainThreadCallResult.OUTCOME_UNKNOWN
            }
        }
        if (invalidated) return MainThreadCallResult.NOT_STARTED
        if (failed) return MainThreadCallResult.OUTCOME_UNKNOWN
        return MainThreadCallResult.Completed(value)
    }

    private fun <T> runAccessibilityQuery(block: () -> T): T? {
        if (instance !== this || Looper.myLooper() == Looper.getMainLooper()) return null
        val connectionToken = serviceToken
        return when (val result = queryExecutor.query(
            timeoutMillis = MAIN_SYNC_TIMEOUT_SECONDS * 1_000L,
            isActive = { instance === this && connectionToken == serviceToken },
            block = block,
        )) {
            is AccessibilityQueryExecutor.Result.Completed ->
                result.value.takeIf { instance === this && connectionToken == serviceToken && !Thread.currentThread().isInterrupted }
            else -> null
        }
    }

    private fun signalWindowChanged() {
        windowChangeLock.withLock {
            windowChanged.signalAll()
        }
    }

    private fun awaitWindowChanged(timeoutMillis: Long) {
        windowChangeLock.withLock {
            try {
                windowChanged.await(timeoutMillis, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun windowsOnDisplay(displayId: Int): List<AccessibilityWindowInfo> = try {
        val multi = windowsOnAllDisplays.get(displayId)
        if (!multi.isNullOrEmpty()) {
            multi
        } else if (displayId == Display.DEFAULT_DISPLAY) {
            windows.orEmpty()
        } else {
            emptyList()
        }
    } catch (_: Throwable) {
        if (displayId == Display.DEFAULT_DISPLAY) {
            runCatching { windows.orEmpty() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    private fun activeRootOnDisplay(displayId: Int): AccessibilityNodeInfo? {
        val win = windowsOnDisplay(displayId)
            .asSequence()
            .filter {
                it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
                    it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                    (it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.isFocused || it.isActive)
            }
            .sortedWith(
                if (displayId == Display.DEFAULT_DISPLAY) {
                    compareByDescending<AccessibilityWindowInfo> { it.isActive || it.isFocused }
                        .thenByDescending { it.layer }
                } else {
                    compareByDescending<AccessibilityWindowInfo> { it.layer }
                        .thenByDescending { it.isFocused || it.isActive }
                },
            )
            .firstOrNull()
        if (win != null) {
            return runCatching { win.getRoot(PREFETCH_STRATEGY) }.getOrNull()
        }
        return if (displayId == Display.DEFAULT_DISPLAY) safeRootInActiveWindow() else null
    }

    private fun clippedNodeBounds(node: AccessibilityNodeInfo, displayId: Int): Rect {
        val bounds = node.boundsInScreenRect()
        val screen = resolveScreenBounds(displayId)
        if (screen.width() > 0 && screen.height() > 0) {
            if (!bounds.intersect(0, 0, screen.width(), screen.height())) {
                bounds.setEmpty()
            }
        }
        return bounds
    }

    private fun resolveScreenBounds(displayId: Int = Display.DEFAULT_DISPLAY): Rect {
        if (displayId != Display.DEFAULT_DISPLAY) {
            val mode = runCatching { displayManager?.getDisplay(displayId)?.mode }.getOrNull()
            if (mode != null && mode.physicalWidth > 0 && mode.physicalHeight > 0) {
                return Rect(0, 0, mode.physicalWidth, mode.physicalHeight)
            }
        }
        return try {
            windowManager?.maximumWindowMetrics?.bounds ?: Rect(
                0,
                0,
                resources.displayMetrics.widthPixels,
                resources.displayMetrics.heightPixels,
            )
        } catch (_: Throwable) {
            Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        }
    }

    private fun safeRootInActiveWindow(): AccessibilityNodeInfo? = try {
        rootInActiveWindow
    } catch (_: Throwable) {
        null
    }

    private fun isNodeChecked(node: AccessibilityNodeInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 36) {
            node.checked == AccessibilityNodeInfo.CHECKED_STATE_TRUE
        } else {
            @Suppress("DEPRECATION")
            node.isChecked
        }

    private fun findFocusedEditableNode(displayId: Int = Display.DEFAULT_DISPLAY): AccessibilityNodeInfo? {
        val root = activeRootOnDisplay(displayId) ?: return null
        val inputFocus = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (inputFocus?.isUsableInputTarget() == true) return inputFocus
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        val visited = HashSet<AccessibilityNodeInfo>()
        queue.addLast(root to 0)
        while (queue.isNotEmpty() && visited.size < 300) {
            val (current, depth) = queue.removeFirst()
            if (!visited.add(current)) continue
            if (current.isFocused && current.isUsableInputTarget()) return current
            if (depth >= MAX_TREE_DEPTH) continue
            for (i in 0 until current.childCount) {
                val child = runCatching { current.getChild(i, PREFETCH_STRATEGY) }.getOrNull() ?: continue
                queue.addLast(child to depth + 1)
            }
        }
        return null
    }

    private fun supportsSetText(node: AccessibilityNodeInfo): Boolean {
        if (node.isEditable) return true
        return node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
    }

    private fun findEditableNodeInWindows(displayId: Int): AccessibilityNodeInfo? {
        val ordered = windowsOnDisplay(displayId)
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedWith(compareByDescending<AccessibilityWindowInfo> { it.isFocused || it.isActive }.thenByDescending { it.layer })
        for (win in ordered) {
            val root = runCatching { win.getRoot(PREFETCH_STRATEGY) }.getOrNull() ?: continue
            findEditableNode(root)?.let { return it }
        }
        return null
    }

    private fun findEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 200) {
            val cur = queue.removeFirst()
            visited++
            val visible = runCatching { cur.isVisibleToUser }.getOrDefault(false)
            if (!visible) continue
            if (supportsSetText(cur)) return cur
            for (i in 0 until cur.childCount) {
                val child = runCatching { cur.getChild(i, PREFETCH_STRATEGY) }.getOrNull()
                if (child != null) queue.add(child)
            }
        }
        return null
    }

    private fun joinAggregatedLabels(labels: List<String>): String {
        val joined = labels.joinToString(" | ")
        return if (joined.length > MAX_AGGREGATED_LABEL_CHARS) {
            joined.take(MAX_AGGREGATED_LABEL_CHARS - 3) + "..."
        } else {
            joined
        }
    }

    private fun buildFocusedSummary(node: AccessibilityNodeInfo): String {
        val shortClass = node.className?.toString()?.substringAfterLast('.').orEmpty().ifBlank { "View" }
        val shortId = node.viewIdResourceName?.substringAfterLast('/')
        val text = if (node.isPassword) "[PASSWORD]" else node.realText().take(60)
        return buildString {
            append(shortClass)
            if (!shortId.isNullOrBlank()) append(" id=").append(shortId)
            if (text.isNotBlank()) append(" text=\"").append(text).append('"')
            if (node.isEditable) append(" editable")
        }
    }

    private fun resolveSensitiveReason(
        topPackage: String?,
        hasPasswordField: Boolean,
        hasBiometricCue: Boolean,
        hasKeyguardCue: Boolean,
        hasPaymentCue: Boolean,
    ): String? {
        if (keyguardManager?.isKeyguardLocked == true || (topPackage == SYSTEM_UI_PACKAGE && hasKeyguardCue)) {
            return "lockscreen"
        }
        if (hasBiometricCue) return "biometric_auth"
        if (hasPasswordField) return "password_field"
        if (topPackage != null && PERMISSION_PACKAGES.contains(topPackage)) return "system_permission_dialog"
        if (topPackage != null && PAYMENT_PACKAGES.contains(topPackage)) return "payment_app"
        if (hasPaymentCue) return "payment_or_checkout"
        return null
    }

    private fun anyLowerContainsCue(
        a: String?,
        b: String?,
        c: String?,
        d: String?,
        cues: Array<String>,
    ): Boolean {
        for (cue in cues) {
            if (a != null && a.contains(cue)) return true
            if (b != null && b.contains(cue)) return true
            if (c != null && c.contains(cue)) return true
            if (d != null && d.contains(cue)) return true
        }
        return false
    }

    companion object {
        @Volatile
        var instance: NekoDiveAccessibilityService? = null
            private set

        val isRunning: Boolean
            get() = instance != null

        fun componentName(context: Context): ComponentName =
            ComponentName(context.packageName, NekoDiveAccessibilityService::class.java.name)

        fun flattenedComponentName(context: Context): String =
            componentName(context).flattenToShortString()

        fun resolveSensitivePackageReason(context: Context, topPackage: String?): String? {
            val km = context.getSystemService(KeyguardManager::class.java)
            if (km?.isKeyguardLocked == true) return "lockscreen"
            if (topPackage != null && PERMISSION_PACKAGES.contains(topPackage)) return "system_permission_dialog"
            if (topPackage != null && PAYMENT_PACKAGES.contains(topPackage)) return "payment_app"
            return null
        }

        private val GESTURE_CALLBACK_THREAD = HandlerThread("nekodive-a11y-gesture").apply {
            isDaemon = true
            start()
        }
        private val GESTURE_CALLBACK_HANDLER = Handler(GESTURE_CALLBACK_THREAD.looper)

        // Process-scoped so late ScreenshotResult callbacks always release HardwareBuffers across reconnects.
        private val SCREENSHOT_EXECUTOR: ExecutorService = Executors.newFixedThreadPool(2) { runnable ->
            Thread(runnable, "nekodive-a11y-screenshot").apply { isDaemon = true }
        }

        private val SERVICE_TOKENS = AtomicLong(0L)
        private val CLIP_IDS = AtomicLong(0L)

        private const val TIMING_TAG = "A11yTiming"
        private const val CLIP_LABEL = "nekodive_agent"
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val PREFETCH_STRATEGY = AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID
        private const val DEFAULT_TAP_DURATION_MS = 40L
        private const val DEFAULT_LONG_PRESS_MS = 600L
        private const val DEFAULT_MAX_SNAPSHOT_DURATION_MS = 200L
        private const val FOCUS_SKIP_WINDOWS_MS = 50L
        private const val WINDOW_POLL_FALLBACK_MS = 70L
        private const val SCROLL_GESTURE_DURATION_MS = 280L
        private const val SCROLL_VERIFY_TIMEOUT_MS = 420L
        private const val GESTURE_CALLBACK_GRACE_MS = 1_500L
        private const val MAIN_SYNC_TIMEOUT_SECONDS = 2L
        private const val SCROLL_EVENT_OBSERVATION_TIMEOUT_MS =
            MAIN_SYNC_TIMEOUT_SECONDS * 1_000L + SCROLL_GESTURE_DURATION_MS + GESTURE_CALLBACK_GRACE_MS + SCROLL_VERIFY_TIMEOUT_MS
        private const val MAX_SCROLL_SIGNALS = 64
        private const val MIN_NODE_SIZE_PX = 2
        private const val MAX_TREE_DEPTH = 36
        private const val MAX_WEBVIEW_RELATIVE_DEPTH = 10
        private const val MAX_WEBVIEW_NODES = 200
        private const val MAX_VISITED_NODES = 800
        private const val MAX_ELEMENTS = 150
        private const val MAX_LABEL_AGGREGATION_DEPTH = 3
        private const val MAX_AGGREGATED_LABELS = 3
        private const val MAX_AGGREGATED_LABEL_CHARS = 80

        private val PERMISSION_PACKAGES = setOf(
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.lbe.security.miui",
        )

        private val PAYMENT_PACKAGES = setOf(
            "com.eg.android.AlipayGphone",
            "com.google.android.gms.wallet",
            "com.google.android.apps.walletnfcrel",
            "com.paypal.android.p2pmobile",
            "com.unionpay",
        )

        private val BIOMETRIC_CUES = arrayOf(
            "biometric",
            "fingerprint_icon",
            "biometricprompt",
            "face_auth",
            "指纹验证",
            "面容验证",
        )

        private val KEYGUARD_CUES = arrayOf(
            "keyguard",
            "lockpatternview",
            "pinentry",
            "bouncer",
        )

        private val PAYMENT_CUES = arrayOf(
            "确认支付",
            "立即支付",
            "指纹支付",
            "支付密码",
            "确认付款",
            "立即付款",
            "confirm payment",
            "pay now",
            "complete purchase",
            "enter cvv",
            "card number",
        )
    }
}
