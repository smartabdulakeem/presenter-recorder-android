package com.presentercast.annotation

import com.presentercast.settings.TrailFeel
import kotlin.math.exp

/**
 * Exponential smoothing filter for trailing live pen/finger motion behind the pointer
 * without overshoot, parameterized by [TrailFeel].
 */
class SpringTrailFilter(private val feel: TrailFeel) {
    private var initialized = false
    private var currentX = 0f
    private var currentY = 0f
    private var lastTimeMs = 0L

    private val tauMs: Float
        get() = when (feel) {
            TrailFeel.OFF -> 0f
            TrailFeel.SUBTLE -> 45f
            TrailFeel.SILKY -> 110f
        }

    fun reset(x: Float, y: Float, timeMs: Long) {
        currentX = if (x.isFinite()) x else 0f
        currentY = if (y.isFinite()) y else 0f
        lastTimeMs = timeMs
        initialized = true
    }

    fun advance(targetX: Float, targetY: Float, nowMs: Long): StrokePoint {
        val safeTargetX = if (targetX.isFinite()) targetX else currentX
        val safeTargetY = if (targetY.isFinite()) targetY else currentY

        if (!initialized) {
            reset(safeTargetX, safeTargetY, nowMs)
            return StrokePoint(currentX, currentY, nowMs)
        }

        val tau = tauMs
        if (tau <= 0f) {
            currentX = safeTargetX
            currentY = safeTargetY
            lastTimeMs = nowMs
            return StrokePoint(currentX, currentY, nowMs)
        }

        val dtMs = nowMs - lastTimeMs
        if (dtMs <= 0L) {
            return StrokePoint(currentX, currentY, nowMs)
        }

        val alpha = (1.0 - exp((-dtMs.toDouble()) / tau.toDouble())).toFloat().coerceIn(0f, 1f)
        currentX += (safeTargetX - currentX) * alpha
        currentY += (safeTargetY - currentY) * alpha
        lastTimeMs = nowMs
        return StrokePoint(currentX, currentY, nowMs)
    }
}
