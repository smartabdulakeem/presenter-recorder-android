package com.presentercast.annotation

/**
 * A single filtered or raw pointer sample in screen coordinates.
 */
data class StrokePoint(
    val x: Float,
    val y: Float,
    val timeMs: Long
)

/**
 * Pure-JVM axis-aligned bounding box (avoids android.graphics.RectF for JVM unit tests).
 */
data class BoundsF(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/**
 * All 13 annotation tools supported by the presenter overlay toolbar.
 */
enum class AnnotationTool {
    SMART_AUTO,
    STRAIGHT_ARROW,
    CURVED_ARROW,
    CIRCLE_ARROW,
    CIRCLE_OVAL,
    UNDERLINE,
    HIGHLIGHTER,
    BOX,
    DOUBLE_ARROW,
    SPOTLIGHT,
    STEP_BADGE,
    CHECK_STAMP,
    CROSS_STAMP
}

/**
 * Geometric primitives produced by Smart Auto-Gesture or explicit tool selection.
 */
sealed class RecognizedShape {
    data class PulseRing(val cx: Float, val cy: Float, val radius: Float) : RecognizedShape()
    data class CircleOval(val bounds: BoundsF) : RecognizedShape()
    data class CircleWithArrow(
        val bounds: BoundsF,
        val arrowStartX: Float,
        val arrowStartY: Float,
        val arrowTipX: Float,
        val arrowTipY: Float
    ) : RecognizedShape()
    data class HighlightBox(val bounds: BoundsF) : RecognizedShape()
    data class Underline(val startX: Float, val endX: Float, val y: Float) : RecognizedShape()
    data class StraightArrow(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float
    ) : RecognizedShape()
    data class CurvedArrow(
        val startX: Float,
        val startY: Float,
        val controlX: Float,
        val controlY: Float,
        val endX: Float,
        val endY: Float
    ) : RecognizedShape()
    data class DoubleArrow(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float
    ) : RecognizedShape()
    data class HighlighterStroke(val points: List<StrokePoint>) : RecognizedShape()
    data class Spotlight(val cx: Float, val cy: Float, val radius: Float) : RecognizedShape()
    data class StepBadge(val x: Float, val y: Float, val stepNumber: Int) : RecognizedShape()
    data class CheckStamp(val x: Float, val y: Float, val size: Float) : RecognizedShape()
    data class CrossStamp(val x: Float, val y: Float, val size: Float) : RecognizedShape()
    data class FreehandStroke(val points: List<StrokePoint>) : RecognizedShape()
}

/**
 * Snapshot of an active annotation ready for overlay Canvas rendering.
 */
data class RenderableAnnotation(
    val id: Long,
    val shape: RecognizedShape,
    val colorArgb: Int,
    val strokeWidthPx: Float,
    val alpha: Float,
    val pinned: Boolean,
    val createdAtMs: Long
)
