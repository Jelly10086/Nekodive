// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.accessibility

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/** Semantic fingerprint used to validate cached accessibility nodes before acting. */
internal data class AccessibilityNodeIdentity(
    val uniqueId: String,
    val windowId: Int,
    val packageName: String,
    val className: String,
    val viewId: String,
    val text: String,
    val description: String,
    val password: Boolean,
) {
    val strong: Boolean
        get() = uniqueId.isNotBlank() || text.isNotBlank() || description.isNotBlank()

    fun matches(refreshed: AccessibilityNodeIdentity): Boolean {
        if (windowId != refreshed.windowId) return false
        if (packageName != refreshed.packageName) return false
        if (className != refreshed.className) return false
        if (password != refreshed.password) return false
        if (uniqueId != refreshed.uniqueId) return false
        if (viewId.isNotBlank() && viewId != refreshed.viewId) return false
        if (text != refreshed.text) return false
        if (description != refreshed.description) return false
        return true
    }

    companion object {
        fun from(node: AccessibilityNodeInfo): AccessibilityNodeIdentity = AccessibilityNodeIdentity(
            uniqueId = node.uniqueId.orEmpty(),
            windowId = node.windowId,
            packageName = node.packageName?.toString().orEmpty(),
            className = node.className?.toString().orEmpty(),
            viewId = node.viewIdResourceName.orEmpty(),
            text = node.realText().take(120),
            description = node.contentDescription?.toString().orEmpty().take(120),
            password = node.isPassword,
        )
    }
}

internal object AccessibilityIdentityFreshnessPolicy {
    fun canBypassContentChange(
        hasUniqueId: Boolean,
        snapshotTruncated: Boolean,
        identityMatchCount: Int,
    ): Boolean = identityMatchCount == 1 && (hasUniqueId || !snapshotTruncated)
}

/** Captures an actionable node (self or ancestor) and verifies its ancestry before dispatch. */
internal data class NodeActionTarget(
    val node: AccessibilityNodeInfo,
    val identity: AccessibilityNodeIdentity,
) {
    fun resolveFor(descendant: AccessibilityNodeInfo, maxDepth: Int = MAX_ANCESTRY_DEPTH): AccessibilityNodeInfo? {
        if (!runCatching { node.refresh() }.getOrDefault(false)) return null
        if (!node.isVisibleToUser || !node.isEnabled) return null
        if (!identity.matches(AccessibilityNodeIdentity.from(node))) return null
        var current: AccessibilityNodeInfo? = descendant
        var depth = 0
        while (current != null && depth <= maxDepth) {
            if (current == node) return node
            current = runCatching { current.parent }.getOrNull()
            depth++
        }
        return null
    }

    companion object {
        private const val MAX_ANCESTRY_DEPTH = 36

        fun capture(node: AccessibilityNodeInfo): NodeActionTarget = NodeActionTarget(
            node = node,
            identity = AccessibilityNodeIdentity.from(node),
        )
    }
}

/** Plans UTF-16 selection-aware text insertion without corrupting existing field contents. */
internal object TextEditPlanner {
    data class Plan(
        val text: String,
        val cursor: Int,
    )

    fun canSafelyReconstruct(
        password: Boolean,
        textAvailable: Boolean,
        textLength: Int,
        selectionStart: Int,
        selectionEnd: Int,
    ): Boolean {
        if (password || !textAvailable || textLength < 0) return false
        if (selectionStart in 0..textLength && selectionEnd in 0..textLength) return true
        return textLength == 0 && selectionStart <= 0 && selectionEnd <= 0
    }

    fun insertAtSelection(
        currentText: String,
        insertedText: String,
        selectionStart: Int,
        selectionEnd: Int,
    ): Plan? {
        val selectionIsValid =
            selectionStart in 0..currentText.length && selectionEnd in 0..currentText.length
        if (!selectionIsValid && currentText.isNotEmpty()) return null
        val start = if (selectionIsValid) selectionStart else 0
        val end = if (selectionIsValid) selectionEnd else 0
        val lower = minOf(start, end)
        val upper = maxOf(start, end)
        return Plan(
            text = currentText.substring(0, lower) + insertedText + currentText.substring(upper),
            cursor = lower + insertedText.length,
        )
    }
}

internal fun AccessibilityNodeInfo.boundsInScreenRect(): Rect =
    Rect().also { getBoundsInScreen(it) }

/** Returns actual field contents, hiding placeholder hint text reported via [AccessibilityNodeInfo.getText]. */
internal fun AccessibilityNodeInfo.realText(): String =
    if (isShowingHintText) "" else text?.toString().orEmpty()

internal fun AccessibilityNodeInfo.isUsableInputTarget(): Boolean =
    isEditable && isEnabled && isVisibleToUser
