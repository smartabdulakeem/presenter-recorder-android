package com.presentercast.camera

import com.presentercast.settings.CameraLayoutMode
import kotlin.math.roundToInt

/**
 * Window bounds in screen pixels for non-bubble camera reaction layouts.
 */
data class CameraWindowRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
)

/**
 * Pure-JVM geometry and split-state calculations for Social-Media Reaction Camera modes
 * (`HALF_TOP`, `HALF_BOTTOM`, `CORNER_LARGE`) and 1-tap expand/shrink toggling.
 */
object CameraLayoutGeometry {
    const val MIN_SPLIT_FRACTION = 0.30f
    const val MAX_SPLIT_FRACTION = 0.65f
    const val DEFAULT_SPLIT_FRACTION = 0.45f

    private const val CORNER_LARGE_WIDTH_FRACTION = 0.46f
    private const val CORNER_LARGE_HEIGHT_FRACTION = 0.36f
    private const val CORNER_LARGE_MIN_WIDTH_DP = 160f
    private const val CORNER_LARGE_MAX_WIDTH_DP = 340f
    private const val CORNER_LARGE_MIN_HEIGHT_DP = 200f
    private const val CORNER_LARGE_MAX_HEIGHT_DP = 420f
    private const val CORNER_LARGE_MARGIN_DP = 16f

    fun clampSplitFraction(fraction: Float): Float =
        if (fraction.isFinite()) {
            fraction.coerceIn(MIN_SPLIT_FRACTION, MAX_SPLIT_FRACTION)
        } else {
            DEFAULT_SPLIT_FRACTION
        }

    fun computeRect(
        mode: CameraLayoutMode,
        splitFraction: Float,
        screenW: Int,
        screenH: Int,
        density: Float
    ): CameraWindowRect? {
        if (mode == CameraLayoutMode.BUBBLE) return null

        val safeW = screenW.coerceAtLeast(1)
        val safeH = screenH.coerceAtLeast(1)
        val safeDensity = if (density.isFinite() && density > 0f) density else 1f
        val clampedFraction = clampSplitFraction(splitFraction)

        return when (mode) {
            CameraLayoutMode.BUBBLE -> null
            CameraLayoutMode.HALF_TOP -> {
                val height = (safeH * clampedFraction).roundToInt().coerceIn(1, safeH)
                CameraWindowRect(
                    x = 0,
                    y = 0,
                    width = safeW,
                    height = height
                )
            }
            CameraLayoutMode.HALF_BOTTOM -> {
                val height = (safeH * clampedFraction).roundToInt().coerceIn(1, safeH)
                CameraWindowRect(
                    x = 0,
                    y = (safeH - height).coerceAtLeast(0),
                    width = safeW,
                    height = height
                )
            }
            CameraLayoutMode.CORNER_LARGE -> {
                val minW = (CORNER_LARGE_MIN_WIDTH_DP * safeDensity).roundToInt().coerceAtMost(safeW)
                val maxW = (CORNER_LARGE_MAX_WIDTH_DP * safeDensity).roundToInt()
                    .coerceAtMost(safeW)
                    .coerceAtLeast(minW)
                val width = (safeW * CORNER_LARGE_WIDTH_FRACTION).roundToInt()
                    .coerceIn(minW, maxW)
                    .coerceIn(1, safeW)

                val minH = (CORNER_LARGE_MIN_HEIGHT_DP * safeDensity).roundToInt().coerceAtMost(safeH)
                val maxH = (CORNER_LARGE_MAX_HEIGHT_DP * safeDensity).roundToInt()
                    .coerceAtMost(safeH)
                    .coerceAtLeast(minH)
                val height = (safeH * CORNER_LARGE_HEIGHT_FRACTION).roundToInt()
                    .coerceIn(minH, maxH)
                    .coerceIn(1, safeH)

                val margin = (CORNER_LARGE_MARGIN_DP * safeDensity).roundToInt().coerceAtLeast(0)
                val maxX = (safeW - width).coerceAtLeast(0)
                val maxY = (safeH - height).coerceAtLeast(0)
                val x = margin.coerceIn(0, maxX)
                val y = (safeH - height - margin).coerceIn(0, maxY)
                CameraWindowRect(
                    x = x,
                    y = y,
                    width = width,
                    height = height
                )
            }
        }
    }

    fun adjustSplitFractionByDrag(
        mode: CameraLayoutMode,
        currentFraction: Float,
        dyPx: Int,
        screenH: Int
    ): Float {
        val clampedCurrent = clampSplitFraction(currentFraction)
        if (screenH <= 0) return clampedCurrent
        val delta = dyPx.toFloat() / screenH.toFloat()
        val updated = when (mode) {
            CameraLayoutMode.HALF_TOP -> clampedCurrent + delta
            CameraLayoutMode.HALF_BOTTOM -> clampedCurrent - delta
            CameraLayoutMode.BUBBLE,
            CameraLayoutMode.CORNER_LARGE -> clampedCurrent
        }
        return clampSplitFraction(updated)
    }

    fun nextToggleLayout(
        current: CameraLayoutMode,
        lastReactionLayout: CameraLayoutMode = CameraLayoutMode.HALF_TOP
    ): CameraLayoutMode = when (current) {
        CameraLayoutMode.BUBBLE -> {
            if (lastReactionLayout == CameraLayoutMode.BUBBLE) {
                CameraLayoutMode.HALF_TOP
            } else {
                lastReactionLayout
            }
        }
        CameraLayoutMode.HALF_TOP,
        CameraLayoutMode.HALF_BOTTOM,
        CameraLayoutMode.CORNER_LARGE -> CameraLayoutMode.BUBBLE
    }
}
