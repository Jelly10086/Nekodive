// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.accessibility

import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ScrollAxis {
    HORIZONTAL,
    VERTICAL,
}

enum class ScrollAmount(val nearFraction: Float, val farFraction: Float) {
    SMALL(0.38f, 0.62f),
    PAGE(0.2f, 0.8f),
    ;

    companion object {
        fun parse(value: String): ScrollAmount? =
            if (value.isBlank()) PAGE else entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
    }
}

/**
 * Scroll direction indicates where newly revealed content lies, not finger drag direction.
 */
enum class ScrollDirection(
    val axis: ScrollAxis,
    val scrollDeltaSign: Int,
) {
    UP(ScrollAxis.VERTICAL, -1),
    DOWN(ScrollAxis.VERTICAL, 1),
    LEFT(ScrollAxis.HORIZONTAL, -1),
    RIGHT(ScrollAxis.HORIZONTAL, 1),
    ;

    fun gestureWithin(bounds: Rect, amount: ScrollAmount = ScrollAmount.PAGE): ScrollGesture? {
        if (bounds.isEmpty) return null
        val axisStart = if (axis == ScrollAxis.VERTICAL) bounds.top else bounds.left
        val axisEndExclusive = if (axis == ScrollAxis.VERTICAL) bounds.bottom else bounds.right
        if (axisEndExclusive - axisStart < MIN_GESTURE_SPAN_PX) return null

        val near = pointOnAxis(axisStart, axisEndExclusive, amount.nearFraction)
        val far = pointOnAxis(axisStart, axisEndExclusive, amount.farFraction)
        val perpendicular = if (axis == ScrollAxis.VERTICAL) {
            midpoint(bounds.left, bounds.right)
        } else {
            midpoint(bounds.top, bounds.bottom)
        }

        val startAxis = if (scrollDeltaSign > 0) far else near
        val endAxis = if (scrollDeltaSign > 0) near else far
        return if (axis == ScrollAxis.VERTICAL) {
            ScrollGesture(
                start = ScrollPoint(perpendicular, startAxis),
                end = ScrollPoint(perpendicular, endAxis),
            )
        } else {
            ScrollGesture(
                start = ScrollPoint(startAxis, perpendicular),
                end = ScrollPoint(endAxis, perpendicular),
            )
        }
    }

    fun opposite(): ScrollDirection = when (this) {
        UP -> DOWN
        DOWN -> UP
        LEFT -> RIGHT
        RIGHT -> LEFT
    }

    companion object {
        fun parse(value: String): ScrollDirection? =
            entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }

        private const val MIN_GESTURE_SPAN_PX = 2

        private fun pointOnAxis(start: Int, endExclusive: Int, fraction: Float): Int {
            val endInclusive = endExclusive - 1
            return (start + (endInclusive - start) * fraction)
                .roundToInt()
                .coerceIn(start, endInclusive)
        }

        private fun midpoint(start: Int, endExclusive: Int): Int =
            (start + (endExclusive - start) / 2).coerceAtMost(endExclusive - 1)
    }
}

data class ScrollPoint(val x: Int, val y: Int)
data class ScrollGesture(val start: ScrollPoint, val end: ScrollPoint)

internal enum class ScrollEvidence {
    MOVED_BY_EVENT,
    MOVED_BY_ANCHOR_MOTION,
    DIRECTION_MISMATCH,
    AT_BOUNDARY,
    UNVERIFIED,
}

internal enum class ScrollMovementSource {
    EVENT,
    ANCHOR_MOTION,
}

internal data class ScrollCandidate(
    val node: AccessibilityNodeInfo,
    val supportRank: Int,
    val depth: Int,
    val area: Long,
)

internal data class ScrollAnchor(
    val key: String,
    val centerX: Int,
    val centerY: Int,
)

internal data class ScrollMethod(
    val actionId: Int,
    val name: String,
    val args: Bundle? = null,
)

internal data class ScrollTargetIdentity(
    val uniqueId: String,
    val viewId: String,
    val className: String,
    val bounds: Rect,
) {
    companion object {
        fun from(node: AccessibilityNodeInfo): ScrollTargetIdentity = ScrollTargetIdentity(
            uniqueId = node.uniqueId.orEmpty(),
            viewId = node.viewIdResourceName.orEmpty(),
            className = node.className?.toString().orEmpty(),
            bounds = node.boundsInScreenRect(),
        )
    }
}

internal data class ScrollSignal(
    val sequence: Long,
    val packageName: String,
    val windowId: Int,
    val deltaX: Int,
    val deltaY: Int,
    val scrollX: Int,
    val scrollY: Int,
    val maxScrollX: Int,
    val maxScrollY: Int,
    val fromIndex: Int,
    val toIndex: Int,
    val sourceUniqueId: String,
    val sourceViewId: String,
    val sourceClassName: String,
    val sourceBounds: Rect,
) {
    fun axisDelta(axis: ScrollAxis): Int? =
        normalizeAccessibilityDelta(if (axis == ScrollAxis.HORIZONTAL) deltaX else deltaY)

    fun matchesTarget(
        target: ScrollTargetIdentity,
        allowDescendantMatch: Boolean = false,
        axis: ScrollAxis? = null,
    ): Boolean {
        val exact = when {
            target.uniqueId.isNotBlank() && sourceUniqueId.isNotBlank() ->
                target.uniqueId == sourceUniqueId
            target.viewId.isNotBlank() && sourceViewId.isNotBlank() ->
                target.viewId == sourceViewId && target.className == sourceClassName
            else ->
                target.className == sourceClassName && target.bounds == sourceBounds
        }
        if (exact) return true
        if (!allowDescendantMatch) return false
        if (axis != null && (axisDelta(axis) ?: 0) == 0) return false
        return matchesNestedScrollBounds(sourceBounds, target.bounds)
    }

    companion object {
        private const val ACCESSIBILITY_UNDEFINED = -1

        fun normalizeAccessibilityDelta(value: Int): Int? =
            value.takeUnless { it == ACCESSIBILITY_UNDEFINED }

        private fun matchesNestedScrollBounds(source: Rect, target: Rect): Boolean {
            val srcW = source.width().toLong()
            val srcH = source.height().toLong()
            val tgtW = target.width().toLong()
            val tgtH = target.height().toLong()
            if (srcW <= 0L || srcH <= 0L || tgtW <= 0L || tgtH <= 0L) return false
            val overlapW = (minOf(source.right, target.right) - maxOf(source.left, target.left)).toLong()
            val overlapH = (minOf(source.bottom, target.bottom) - maxOf(source.top, target.top)).toLong()
            if (overlapW <= 0L || overlapH <= 0L) return false
            return overlapW * overlapH * 2L >= srcW * srcH
        }
    }
}

/** Bounds scroll-event parsing strictly to active scroll verification windows. */
internal class ScrollEventObservationGate(
    private val uptimeMillis: () -> Long,
) {
    class Observation internal constructor(
        internal val token: Long,
        internal val packageName: String,
        internal val windowId: Int,
        internal val startedAtUptimeMs: Long,
        internal val expiresAtUptimeMs: Long,
    )

    private val nextToken = AtomicLong(0L)
    private val active = AtomicReference<Observation?>(null)

    fun begin(
        packageName: String,
        windowId: Int,
        validForMillis: Long,
    ): Observation {
        val startedAt = uptimeMillis()
        return Observation(
            token = nextToken.incrementAndGet(),
            packageName = packageName,
            windowId = windowId,
            startedAtUptimeMs = startedAt,
            expiresAtUptimeMs = startedAt + validForMillis.coerceAtLeast(1L),
        ).also(active::set)
    }

    fun withMatchingObservation(
        packageName: String,
        windowId: Int,
        eventTimeMillis: Long,
        block: (Observation) -> Unit,
    ): Boolean {
        val observation = active.get() ?: return false
        if (!isActive(observation)) return false
        if (observation.packageName != packageName || observation.windowId != windowId) return false
        if (eventTimeMillis > 0L && eventTimeMillis < observation.startedAtUptimeMs) return false
        block(observation)
        return true
    }

    fun isActive(observation: Observation): Boolean {
        val current = active.get() ?: return false
        if (current.token != observation.token) return false
        if (uptimeMillis() <= current.expiresAtUptimeMs) return true
        active.compareAndSet(current, null)
        return false
    }

    fun end(observation: Observation) {
        val current = active.get() ?: return
        if (current.token == observation.token) active.compareAndSet(current, null)
    }

    fun clear() {
        active.set(null)
    }
}

/**
 * Pure heuristics for scrollable container selection, action precedence,
 * boundary detection, and content-anchor scroll delta verification.
 */
internal object AccessibilityScrollHeuristics {

    private const val MAX_UI_TREE_DEPTH = 24
    private const val MAX_SCROLL_SEARCH_NODES = 512
    private const val SCROLL_ANCHOR_NODE_LIMIT = 48
    private const val MIN_ANCHORS = 2
    private const val MIN_SPREAD_TOLERANCE_PX = 8

    private val SCROLL_ACTION_IDS = setOf(
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_IN_DIRECTION.id,
    )

    private val VERTICAL_DIRECTION_ACTION_IDS = setOf(
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id,
    )

    private val HORIZONTAL_DIRECTION_ACTION_IDS = setOf(
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id,
    )

    fun AccessibilityNodeInfo.hasScrollCapability(): Boolean {
        if (isScrollable) return true
        val actions = supportedActionIds()
        return SCROLL_ACTION_IDS.any(actions::contains)
    }

    fun findBestScrollableNode(
        root: AccessibilityNodeInfo,
        direction: ScrollDirection,
        ensureActive: () -> Unit,
        clippedBounds: (AccessibilityNodeInfo) -> Rect,
    ): AccessibilityNodeInfo {
        val candidates = mutableListOf<ScrollCandidate>()
        val activePath = hashSetOf<AccessibilityNodeInfo>()
        var visitedNodes = 0

        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            ensureActive()
            if (depth > MAX_UI_TREE_DEPTH || visitedNodes >= MAX_SCROLL_SEARCH_NODES || !activePath.add(node)) {
                return
            }
            visitedNodes++
            try {
                if (!node.isVisibleToUser) return
                if (node.isEnabled && node.hasScrollCapability()) {
                    val bounds = clippedBounds(node)
                    val supportRank = node.directionSupportRank(direction)
                    if (!node.exposesOnlyOppositeAxis(direction) &&
                        !bounds.isEmpty &&
                        direction.gestureWithin(bounds) != null
                    ) {
                        candidates += ScrollCandidate(
                            node = node,
                            supportRank = supportRank,
                            depth = depth,
                            area = bounds.width().toLong() * bounds.height().toLong(),
                        )
                    }
                }
                for (childIndex in 0 until node.childCount) {
                    ensureActive()
                    val child = runCatching { node.getChild(childIndex) }.getOrNull() ?: continue
                    visit(child, depth + 1)
                }
            } finally {
                activePath.remove(node)
            }
        }

        visit(root, 0)
        return selectBestCandidate(candidates) ?: root
    }

    private fun selectBestCandidate(candidates: List<ScrollCandidate>): AccessibilityNodeInfo? {
        if (candidates.isEmpty()) return null
        val maxArea = candidates.maxOf(ScrollCandidate::area)
        val areaFloor = (maxArea / 5L).coerceAtLeast(1L)
        val directionalPrimary = candidates.filter { it.area >= areaFloor && it.supportRank > 0 }
        val pool = if (directionalPrimary.isNotEmpty()) directionalPrimary else candidates
        return pool.maxWithOrNull(
            compareBy<ScrollCandidate> { if (directionalPrimary.isNotEmpty()) it.supportRank else 0 }
                .thenBy { it.area }
                .thenBy { it.supportRank }
                .thenBy { -it.depth },
        )?.node
    }

    fun chooseScrollMethod(
        node: AccessibilityNodeInfo,
        direction: ScrollDirection,
    ): ScrollMethod? {
        if (node.exposesOnlyOppositeAxis(direction)) return null
        val actionIds = node.supportedActionIds()
        val hasVertical = VERTICAL_DIRECTION_ACTION_IDS.any(actionIds::contains)
        val hasHorizontal = HORIZONTAL_DIRECTION_ACTION_IDS.any(actionIds::contains)
        val exactAction = direction.exactScrollActionId()
        if (exactAction in actionIds) {
            return ScrollMethod(exactAction, "ACTION_SCROLL_${direction.name}")
        }
        val pageAction = direction.pageActionId()
        if (pageAction in actionIds) {
            return ScrollMethod(pageAction, "ACTION_PAGE_${direction.name}")
        }
        if (direction.axis == ScrollAxis.VERTICAL && hasVertical && !hasHorizontal) {
            val fallback = if (direction == ScrollDirection.DOWN) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (fallback in actionIds) {
                return ScrollMethod(
                    actionId = fallback,
                    name = if (direction == ScrollDirection.DOWN) "ACTION_SCROLL_FORWARD" else "ACTION_SCROLL_BACKWARD",
                )
            }
        }
        val inDirection = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_IN_DIRECTION.id
        if (inDirection in actionIds) {
            val args = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_DIRECTION_INT, direction.focusDirection())
            }
            return ScrollMethod(inDirection, "ACTION_SCROLL_IN_DIRECTION", args)
        }
        return null
    }

    fun isAtScrollBoundary(
        node: AccessibilityNodeInfo,
        direction: ScrollDirection,
        signal: ScrollSignal? = null,
    ): Boolean {
        if (signal != null && signal.axisDelta(direction.axis) != null) {
            when (direction) {
                ScrollDirection.UP -> if (signal.maxScrollY > 0 && signal.scrollY <= 0) return true
                ScrollDirection.DOWN -> if (signal.maxScrollY > 0 && signal.scrollY >= signal.maxScrollY) return true
                ScrollDirection.LEFT -> if (signal.maxScrollX > 0 && signal.scrollX <= 0) return true
                ScrollDirection.RIGHT -> if (signal.maxScrollX > 0 && signal.scrollX >= signal.maxScrollX) return true
            }
        }
        if (chooseScrollMethod(node, direction) != null) return false
        return chooseScrollMethod(node, direction.opposite()) != null
    }

    fun scrollContentAnchors(
        root: AccessibilityNodeInfo,
        ensureActive: () -> Unit,
    ): List<ScrollAnchor> {
        val anchors = ArrayList<ScrollAnchor>(SCROLL_ANCHOR_NODE_LIMIT)
        val activePath = hashSetOf<AccessibilityNodeInfo>()
        val rootBounds = root.boundsInScreenRect()

        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            ensureActive()
            if (depth > MAX_UI_TREE_DEPTH || anchors.size >= SCROLL_ANCHOR_NODE_LIMIT || !activePath.add(node)) {
                return
            }
            try {
                if (!node.isVisibleToUser) return
                val hasKeyPart = node.uniqueId?.isNotBlank() == true ||
                    node.viewIdResourceName?.isNotBlank() == true ||
                    node.text?.isNotBlank() == true ||
                    node.contentDescription?.isNotBlank() == true
                if (hasKeyPart) {
                    val bounds = node.boundsInScreenRect()
                    val key = buildString {
                        append(node.uniqueId.orEmpty()).append('|')
                        append(node.className?.toString().orEmpty()).append('|')
                        append(node.viewIdResourceName.orEmpty()).append('|')
                        append(node.text?.toString().orEmpty().take(80)).append('|')
                        append(node.contentDescription?.toString().orEmpty().take(80))
                    }
                    anchors += ScrollAnchor(
                        key = key,
                        centerX = bounds.centerX() - rootBounds.left,
                        centerY = bounds.centerY() - rootBounds.top,
                    )
                }
                for (childIndex in 0 until node.childCount) {
                    ensureActive()
                    val child = runCatching { node.getChild(childIndex) }.getOrNull() ?: continue
                    visit(child, depth + 1)
                }
            } finally {
                activePath.remove(node)
            }
        }

        visit(root, 0)
        return anchors
    }

    fun inferScrollAnchorDelta(
        before: List<ScrollAnchor>,
        after: List<ScrollAnchor>,
        direction: ScrollDirection,
    ): Int? {
        fun unique(anchors: List<ScrollAnchor>): Map<String, ScrollAnchor> = anchors
            .groupBy(ScrollAnchor::key)
            .mapNotNull { (key, matches) -> matches.singleOrNull()?.let { key to it } }
            .toMap()
        val beforeUnique = unique(before)
        val afterUnique = unique(after)
        val deltas = beforeUnique.mapNotNull { (key, oldAnchor) ->
            val newAnchor = afterUnique[key] ?: return@mapNotNull null
            if (direction.axis == ScrollAxis.VERTICAL) {
                newAnchor.centerY - oldAnchor.centerY
            } else {
                newAnchor.centerX - oldAnchor.centerX
            }
        }
        return inferScrollDelta(deltas)
    }

    fun classifyEvidence(
        direction: ScrollDirection,
        delta: Int?,
        movementSource: ScrollMovementSource?,
        atBoundary: Boolean,
    ): ScrollEvidence {
        if (delta != null && delta != 0) {
            val sign = if (delta > 0) 1 else -1
            if (sign != direction.scrollDeltaSign) {
                return ScrollEvidence.DIRECTION_MISMATCH
            }
            return when (movementSource) {
                ScrollMovementSource.EVENT -> ScrollEvidence.MOVED_BY_EVENT
                ScrollMovementSource.ANCHOR_MOTION -> ScrollEvidence.MOVED_BY_ANCHOR_MOTION
                null -> ScrollEvidence.UNVERIFIED
            }
        }
        return if (atBoundary) ScrollEvidence.AT_BOUNDARY else ScrollEvidence.UNVERIFIED
    }

    private fun inferScrollDelta(contentAxisDeltas: List<Int>, minimumMotionPx: Int = 2): Int? {
        val meaningful = contentAxisDeltas.filter { abs(it) >= minimumMotionPx }
        if (meaningful.size < MIN_ANCHORS) return null
        val positive = meaningful.filter { it > 0 }
        val negative = meaningful.filter { it < 0 }
        val dominant = when {
            positive.size > negative.size -> positive.sorted()
            negative.size > positive.size -> negative.sorted()
            else -> return null
        }
        if (dominant.size < MIN_ANCHORS || dominant.size * 3 < meaningful.size * 2) return null
        val median = dominant[dominant.size / 2]
        val tolerance = maxOf(MIN_SPREAD_TOLERANCE_PX, abs(median) / 2)
        val consistent = dominant.filter { abs(it - median) <= tolerance }.sorted()
        if (consistent.size < MIN_ANCHORS || consistent.size * 3 < meaningful.size * 2) return null
        // Content shifts opposite to the scroll position offset.
        return -consistent[consistent.size / 2]
    }

    private fun AccessibilityNodeInfo.directionSupportRank(direction: ScrollDirection): Int {
        val actions = supportedActionIds()
        val hasVertical = VERTICAL_DIRECTION_ACTION_IDS.any(actions::contains)
        val hasHorizontal = HORIZONTAL_DIRECTION_ACTION_IDS.any(actions::contains)
        return when {
            direction.exactScrollActionId() in actions -> 4
            direction.pageActionId() in actions -> 3
            direction.axis == ScrollAxis.VERTICAL && hasVertical && !hasHorizontal && (
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD in actions ||
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD in actions
                ) -> 2
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_IN_DIRECTION.id in actions -> 1
            else -> 0
        }
    }

    internal fun AccessibilityNodeInfo.exposesOnlyOppositeAxis(direction: ScrollDirection): Boolean {
        val actions = supportedActionIds()
        val hasVertical = VERTICAL_DIRECTION_ACTION_IDS.any(actions::contains)
        val hasHorizontal = HORIZONTAL_DIRECTION_ACTION_IDS.any(actions::contains)
        val oppositeByActions = when (direction.axis) {
            ScrollAxis.VERTICAL -> hasHorizontal && !hasVertical
            ScrollAxis.HORIZONTAL -> hasVertical && !hasHorizontal
        }
        if (oppositeByActions) return true
        val hasMatchingAxis = if (direction.axis == ScrollAxis.VERTICAL) hasVertical else hasHorizontal
        if (hasMatchingAxis) return false
        val simpleName = className?.toString().orEmpty().substringAfterLast('.')
        return when (direction.axis) {
            ScrollAxis.VERTICAL -> simpleName == "ViewPager" || simpleName == "HorizontalScrollView"
            ScrollAxis.HORIZONTAL -> simpleName == "ScrollView" || simpleName == "NestedScrollView"
        }
    }

    private fun AccessibilityNodeInfo.supportedActionIds(): Set<Int> =
        actionList.mapTo(hashSetOf()) { it.id }

    private fun ScrollDirection.exactScrollActionId(): Int = when (this) {
        ScrollDirection.UP -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
        ScrollDirection.DOWN -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
        ScrollDirection.LEFT -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
        ScrollDirection.RIGHT -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
    }

    private fun ScrollDirection.pageActionId(): Int = when (this) {
        ScrollDirection.UP -> AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id
        ScrollDirection.DOWN -> AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id
        ScrollDirection.LEFT -> AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id
        ScrollDirection.RIGHT -> AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id
    }

    private fun ScrollDirection.focusDirection(): Int = when (this) {
        ScrollDirection.UP -> View.FOCUS_UP
        ScrollDirection.DOWN -> View.FOCUS_DOWN
        ScrollDirection.LEFT -> View.FOCUS_LEFT
        ScrollDirection.RIGHT -> View.FOCUS_RIGHT
    }
}
