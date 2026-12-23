// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.accessibility

import io.bk.nekodive.engine.UiElementNode

class UiTreeDiffEngine {

    private data class KeyedNode(
        val key: String,
        val node: UiElementNode,
    )

    private var previousSnapshot: List<KeyedNode>? = null
    private var previousPackage: String? = null

    @Synchronized
    fun reset() {
        previousSnapshot = null
        previousPackage = null
    }

    @Synchronized
    fun format(
        nodes: List<UiElementNode>,
        topPackage: String?,
        diffEnabled: Boolean,
    ): String {
        val current = assignStableKeys(nodes)
        val prev = previousSnapshot
        val samePackage = topPackage != null && topPackage == previousPackage

        previousSnapshot = current
        previousPackage = topPackage

        if (nodes.isEmpty()) {
            return "(empty ui tree)"
        }

        if (!diffEnabled || prev == null || !samePackage) {
            return formatFullTree(nodes)
        }

        val prevByKey = prev.associateBy { it.key }
        val currentByKey = current.associateBy { it.key }

        val added = ArrayList<UiElementNode>()
        val changed = ArrayList<UiElementNode>()
        val removed = ArrayList<UiElementNode>()

        for (entry in current) {
            val old = prevByKey[entry.key]?.node
            when {
                old == null -> added.add(entry.node)
                hasSemanticDelta(old, entry.node) -> changed.add(entry.node)
            }
        }
        for (oldEntry in prev) {
            if (!currentByKey.containsKey(oldEntry.key)) {
                removed.add(oldEntry.node)
            }
        }

        val totalDelta = added.size + changed.size + removed.size
        // Fall back to full tree when the majority of the screen changed.
        if (totalDelta > (nodes.size * 0.65f).toInt().coerceAtLeast(12)) {
            return formatFullTree(nodes)
        }

        if (totalDelta == 0) {
            return "[diff: unchanged (${nodes.size} elements)]"
        }

        return buildString {
            append("[diff: +").append(added.size)
                .append(" ~").append(changed.size)
                .append(" -").append(removed.size)
                .append(" / total ").append(nodes.size).append("]\n")
            for (node in added) {
                append("[+] ").append(node.compactSummary()).append('\n')
            }
            for (node in changed) {
                append("[~] ").append(node.compactSummary()).append('\n')
            }
            for (node in removed) {
                append("[-] ").append(node.compactSummary()).append('\n')
            }
        }.trimEnd()
    }

    private fun formatFullTree(nodes: List<UiElementNode>): String {
        return buildString {
            append("[full: ").append(nodes.size).append(" elements]\n")
            for (node in nodes) {
                append(node.compactSummary()).append('\n')
            }
        }.trimEnd()
    }

    private fun assignStableKeys(nodes: List<UiElementNode>): List<KeyedNode> {
        val seenCounts = HashMap<String, Int>(nodes.size)
        return nodes.map { node ->
            val baseKey = buildString {
                append(node.className.substringAfterLast('.'))
                append('|')
                if (!node.viewId.isNullOrBlank()) {
                    append(node.viewId)
                } else {
                    // Quantize coordinates into 48px buckets to resist minor scroll/layout jitter.
                    append(node.boundsLeft / 48).append(',').append(node.boundsTop / 48)
                }
            }
            val occurrence = seenCounts.getOrDefault(baseKey, 0)
            seenCounts[baseKey] = occurrence + 1
            KeyedNode("$baseKey#$occurrence", node)
        }
    }

    private fun hasSemanticDelta(old: UiElementNode, cur: UiElementNode): Boolean {
        return old.text != cur.text ||
            old.contentDesc != cur.contentDesc ||
            old.hint != cur.hint ||
            old.focused != cur.focused ||
            old.checked != cur.checked ||
            old.selected != cur.selected ||
            old.clickable != cur.clickable ||
            old.editable != cur.editable ||
            kotlin.math.abs(old.boundsLeft - cur.boundsLeft) > 24 ||
            kotlin.math.abs(old.boundsTop - cur.boundsTop) > 24 ||
            kotlin.math.abs(old.boundsRight - cur.boundsRight) > 24 ||
            kotlin.math.abs(old.boundsBottom - cur.boundsBottom) > 24
    }
}
