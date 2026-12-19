package com.instinct.bubble.bubble

import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/** Reads only a WhatsApp message's visible line after a two-finger selection. */
internal object WhatsAppMessageLine {
    const val PACKAGE = "com.whatsapp"
    const val CONVERSATION_ROOT = "$PACKAGE:id/conversation_root_layout"
    private const val MESSAGE_ID = "com.whatsapp:id/message_text"
    private const val MAX_CHARACTERS = 1000
    private const val CONVERSATION_LIST = "$PACKAGE:id/conversation_layout"
    private const val COMPOSER = "$PACKAGE:id/entry"

    fun hitRegion(root: AccessibilityNodeInfo): Region {
        val conversation = root.findAccessibilityNodeInfosByViewId(CONVERSATION_ROOT).firstOrNull()
            ?: return Region()
        val layout = root.findAccessibilityNodeInfosByViewId(CONVERSATION_LIST).firstOrNull()
        val viewport = Rect().also((layout ?: conversation)::getBoundsInScreen)
        if (viewport.isEmpty) conversation.getBoundsInScreen(viewport)
        val composer = root.findAccessibilityNodeInfosByViewId(COMPOSER)
            .firstOrNull { it.isVisibleToUser }
        if (composer != null) {
            val top = Rect().also(composer::getBoundsInScreen).top
            if (top > viewport.top) viewport.bottom = minOf(viewport.bottom, top)
        }
        return Region().also { collectMessageBounds(root, viewport, it) }
    }

    private fun collectMessageBounds(node: AccessibilityNodeInfo, viewport: Rect, region: Region) {
        val bounds = Rect().also(node::getBoundsInScreen)
        if (!node.isVisibleToUser || !bounds.intersect(viewport)) return
        if (isMessage(node)) {
            region.op(bounds, Region.Op.UNION)
            return
        }
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { collectMessageBounds(it, viewport, region) }
        }
    }

    fun at(root: AccessibilityNodeInfo?, x: Int, y: Int): AccessibilityNodeInfo? =
        root?.takeIf { it.packageName == PACKAGE }?.let { find(it, x, y) }

    private fun find(node: AccessibilityNodeInfo, x: Int, y: Int): AccessibilityNodeInfo? {
        val bounds = Rect().also(node::getBoundsInScreen)
        if (!node.isVisibleToUser || !bounds.contains(x, y)) return null
        if (isMessage(node)) return node
        for (index in node.childCount - 1 downTo 0) {
            val child = node.getChild(index) ?: continue
            find(child, x, y)?.let { return it }
        }
        return null
    }

    private fun isMessage(node: AccessibilityNodeInfo): Boolean =
        node.viewIdResourceName == MESSAGE_ID && node.isVisibleToUser &&
            !node.isPassword && !node.isEditable && !node.isClickable

    fun selectedLine(node: AccessibilityNodeInfo, y: Float, singleLineHeightPx: Int): String? {
        val text = node.text?.toString()?.takeIf { it.isNotBlank() && it.length <= MAX_CHARACTERS }
            ?: return null

        val positions = characterPositions(node, text.length)
        if (positions != null) {
            val line = matchingLine(positions, y)
            if (line != null) {
                return text.substring(line.first, line.last + 1).trim().takeIf {
                    it.isNotEmpty() && it.none { char -> char == '\n' || char == '\r' }
                }
            }
        }

        // Some message views provide text only. A short, visibly single-height node is safe to use.
        val bounds = Rect().also(node::getBoundsInScreen)
        return text.trim().takeIf {
            bounds.height() <= singleLineHeightPx && it.length <= 64 &&
                it.none { char -> char == '\n' || char == '\r' }
        }
    }

    private fun characterPositions(node: AccessibilityNodeInfo, length: Int): List<RectF?>? {
        val key = AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY
        if (key !in node.availableExtraData) return null
        val arguments = Bundle().apply {
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, 0)
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, length)
        }
        if (!node.refreshWithExtraData(key, arguments)) return null
        return androidx.core.os.BundleCompat.getParcelableArray(node.extras, key, RectF::class.java)
            ?.take(length)?.map { it as? RectF }
    }

    internal fun matchingLine(positions: List<RectF?>, y: Float): IntRange? {
        val row = positions.indexOfFirst { it != null && y >= it.top && y < it.bottom }
        val anchor = positions.getOrNull(row) ?: return null
        val indices = positions.indices.filter { i ->
            positions[i]?.let { bounds ->
                bounds.height() > 0f && kotlin.math.abs(bounds.centerY() - anchor.centerY()) <
                    minOf(bounds.height(), anchor.height()) * 0.45f
            } == true
        }
        if (indices.isEmpty()) return null
        return indices.first()..indices.last()
    }
}
