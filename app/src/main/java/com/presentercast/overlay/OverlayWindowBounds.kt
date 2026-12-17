package com.presentercast.overlay

import com.presentercast.settings.EdgeSide

internal data class WindowPosition(
    val x: Int,
    val y: Int
)

/**
 * Pure screen-bounds clamping calculations for floating overlay windows across display
 * rotations and panel submenu expansions.
 */
internal object OverlayWindowBounds {

    fun clampCollapsedPillPosition(
        screenW: Int,
        screenH: Int,
        viewW: Int,
        viewH: Int,
        side: EdgeSide,
        desiredY: Int,
        topPad: Int,
        bottomPad: Int
    ): WindowPosition {
        val safeW = screenW.coerceAtLeast(1)
        val safeH = screenH.coerceAtLeast(1)
        val maxX = (safeW - viewW.coerceAtLeast(0)).coerceAtLeast(0)
        val minY = topPad.coerceAtLeast(0)
        val maxY = (safeH - viewH.coerceAtLeast(0) - bottomPad.coerceAtLeast(0)).coerceAtLeast(minY)
        return WindowPosition(
            x = if (side == EdgeSide.RIGHT) maxX else 0,
            y = desiredY.coerceIn(minY, maxY)
        )
    }

    fun clampExpandedPanelPosition(
        screenW: Int,
        screenH: Int,
        viewW: Int,
        viewH: Int,
        side: EdgeSide,
        desiredY: Int,
        margin: Int,
        topPad: Int,
        bottomPad: Int
    ): WindowPosition {
        val safeW = screenW.coerceAtLeast(1)
        val safeH = screenH.coerceAtLeast(1)
        val safeViewW = viewW.coerceAtLeast(0)
        val safeViewH = viewH.coerceAtLeast(0)
        val safeMargin = margin.coerceAtLeast(0)
        val maxXForRight = (safeW - safeViewW - safeMargin).coerceAtLeast(safeMargin)
        val targetX = if (side == EdgeSide.RIGHT) maxXForRight else safeMargin
        val clampedX = targetX.coerceIn(0, (safeW - safeViewW).coerceAtLeast(0))
        val minY = topPad.coerceAtLeast(0)
        val maxY = (safeH - safeViewH - bottomPad.coerceAtLeast(0)).coerceAtLeast(minY)
        return WindowPosition(
            x = clampedX,
            y = desiredY.coerceIn(minY, maxY)
        )
    }

    fun clampCameraBubblePosition(
        screenW: Int,
        screenH: Int,
        viewW: Int,
        viewH: Int,
        desiredX: Int,
        desiredY: Int
    ): WindowPosition {
        val safeW = screenW.coerceAtLeast(1)
        val safeH = screenH.coerceAtLeast(1)
        val maxX = (safeW - viewW.coerceAtLeast(0)).coerceAtLeast(0)
        val maxY = (safeH - viewH.coerceAtLeast(0)).coerceAtLeast(0)
        return WindowPosition(
            x = desiredX.coerceIn(0, maxX),
            y = desiredY.coerceIn(0, maxY)
        )
    }
}
