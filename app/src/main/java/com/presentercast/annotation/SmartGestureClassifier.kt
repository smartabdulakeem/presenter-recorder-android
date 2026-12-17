package com.presentercast.annotation

import kotlin.math.acos
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin geometric Smart Auto-Gesture recognizer and explicit tool shape builder.
 * Runs in sub-millisecond time with zero ML/AI dependencies.
 */
object SmartGestureClassifier {

    private const val DEFAULT_SCREEN_WIDTH = 1080f
    private const val DEFAULT_SCREEN_HEIGHT = 2400f
    private const val TAP_MOVEMENT_DP = 18f
    private const val DEFAULT_RADIUS_DP = 24f
    private const val DEFAULT_STAMP_SIZE_DP = 28f
    private const val SCREEN_PADDING_DP = 16f
    private const val ARROW_BASE_LENGTH_DP = 72f
    private const val ARROW_MAX_LENGTH_DP = 120f

    fun classify(
        points: List<StrokePoint>,
        screenWidth: Float,
        screenHeight: Float,
        density: Float,
        autoAttachArrowToCircle: Boolean
    ): RecognizedShape {
        val safeW = sanitizePositive(screenWidth, DEFAULT_SCREEN_WIDTH)
        val safeH = sanitizePositive(screenHeight, DEFAULT_SCREEN_HEIGHT)
        val safeDensity = sanitizePositive(density, 1f)
        val clean = sanitizePoints(points, safeW, safeH)

        if (clean.size < 2) {
            val p = clean.first()
            return RecognizedShape.PulseRing(p.x, p.y, DEFAULT_RADIUS_DP * safeDensity)
        }

        val bounds = computeBounds(clean)
        val diag = hypot(bounds.width, bounds.height)
        val pathLength = computePathLength(clean)
        val tapThresholdPx = TAP_MOVEMENT_DP * safeDensity

        if (pathLength < tapThresholdPx || diag < 2f) {
            return RecognizedShape.PulseRing(
                cx = bounds.centerX,
                cy = bounds.centerY,
                radius = DEFAULT_RADIUS_DP * safeDensity
            )
        }

        val start = clean.first()
        val end = clean.last()
        val closureDist = hypot(end.x - start.x, end.y - start.y)
        val minDim = min(bounds.width, bounds.height)
        val maxDim = max(bounds.width, bounds.height)
        val aspectRatio = if (maxDim > 0f) minDim / maxDim else 0f

        val isClosed = closureDist <= max(0.46f * diag, 42f * safeDensity) &&
            aspectRatio >= 0.25f &&
            pathLength >= 1.75f * diag

        if (isClosed) {
            if (isFourCornerBox(clean, diag, safeDensity)) {
                return RecognizedShape.HighlightBox(bounds)
            }
            return if (autoAttachArrowToCircle) {
                buildCircleWithArrow(bounds, safeW, safeH, safeDensity)
            } else {
                RecognizedShape.CircleOval(bounds)
            }
        }

        val chord = hypot(end.x - start.x, end.y - start.y)
        if (chord < tapThresholdPx) {
            return RecognizedShape.PulseRing(
                cx = bounds.centerX,
                cy = bounds.centerY,
                radius = DEFAULT_RADIUS_DP * safeDensity
            )
        }

        if (pathLength > 2.6f * chord) {
            return RecognizedShape.FreehandStroke(clean)
        }

        val deviation = maxPerpendicularDeviation(clean, start, end)
        val curvatureRatio = deviation.distance / chord

        val dx = abs(end.x - start.x)
        val dy = abs(end.y - start.y)
        val isHorizontal = dy <= 0.25f * dx &&
            bounds.height <= max(20f * safeDensity, 0.22f * bounds.width) &&
            curvatureRatio < 0.16f

        if (isHorizontal) {
            val meanY = clean.map { it.y }.average().toFloat()
            return RecognizedShape.Underline(
                startX = bounds.left,
                endX = bounds.right,
                y = meanY
            )
        }

        if (curvatureRatio >= 0.16f) {
            val controlX = 2f * deviation.point.x - 0.5f * (start.x + end.x)
            val controlY = 2f * deviation.point.y - 0.5f * (start.y + end.y)
            return RecognizedShape.CurvedArrow(
                startX = start.x,
                startY = start.y,
                controlX = controlX,
                controlY = controlY,
                endX = end.x,
                endY = end.y
            )
        }

        return RecognizedShape.StraightArrow(
            startX = start.x,
            startY = start.y,
            endX = end.x,
            endY = end.y
        )
    }

    fun buildExplicitShape(
        tool: AnnotationTool,
        points: List<StrokePoint>,
        screenWidth: Float,
        screenHeight: Float,
        density: Float,
        stepNumber: Int = 1,
        autoAttachArrowToCircle: Boolean = true
    ): RecognizedShape {
        val safeW = sanitizePositive(screenWidth, DEFAULT_SCREEN_WIDTH)
        val safeH = sanitizePositive(screenHeight, DEFAULT_SCREEN_HEIGHT)
        val safeDensity = sanitizePositive(density, 1f)
        val clean = sanitizePoints(points, safeW, safeH)
        val bounds = ensureMinBounds(computeBounds(clean), DEFAULT_RADIUS_DP * safeDensity)
        val start = clean.first()
        val end = clean.last()

        return when (tool) {
            AnnotationTool.SMART_AUTO -> classify(
                points = clean,
                screenWidth = safeW,
                screenHeight = safeH,
                density = safeDensity,
                autoAttachArrowToCircle = autoAttachArrowToCircle
            )
            AnnotationTool.STRAIGHT_ARROW -> {
                val (sx, sy, ex, ey) = ensureNonZeroSegment(start, end, DEFAULT_RADIUS_DP * 2f * safeDensity)
                RecognizedShape.StraightArrow(sx, sy, ex, ey)
            }
            AnnotationTool.DOUBLE_ARROW -> {
                val (sx, sy, ex, ey) = ensureNonZeroSegment(start, end, DEFAULT_RADIUS_DP * 2f * safeDensity)
                RecognizedShape.DoubleArrow(sx, sy, ex, ey)
            }
            AnnotationTool.CURVED_ARROW -> {
                val (sx, sy, ex, ey) = ensureNonZeroSegment(start, end, DEFAULT_RADIUS_DP * 2f * safeDensity)
                val segStart = StrokePoint(sx, sy, start.timeMs)
                val segEnd = StrokePoint(ex, ey, end.timeMs)
                val chord = hypot(ex - sx, ey - sy)
                val deviation = maxPerpendicularDeviation(clean, segStart, segEnd)
                if (deviation.distance >= 4f * safeDensity) {
                    RecognizedShape.CurvedArrow(
                        startX = sx,
                        startY = sy,
                        controlX = 2f * deviation.point.x - 0.5f * (sx + ex),
                        controlY = 2f * deviation.point.y - 0.5f * (sy + ey),
                        endX = ex,
                        endY = ey
                    )
                } else {
                    val nx = -(ey - sy) / chord
                    val ny = (ex - sx) / chord
                    val bow = 0.25f * chord
                    RecognizedShape.CurvedArrow(
                        startX = sx,
                        startY = sy,
                        controlX = (sx + ex) / 2f + nx * bow,
                        controlY = (sy + ey) / 2f + ny * bow,
                        endX = ex,
                        endY = ey
                    )
                }
            }
            AnnotationTool.CIRCLE_ARROW -> buildCircleWithArrow(bounds, safeW, safeH, safeDensity)
            AnnotationTool.CIRCLE_OVAL -> RecognizedShape.CircleOval(bounds)
            AnnotationTool.UNDERLINE -> {
                val halfMin = DEFAULT_RADIUS_DP * safeDensity
                val rawBounds = computeBounds(clean)
                val sx = if (rawBounds.width >= 4f) rawBounds.left else rawBounds.centerX - halfMin
                val ex = if (rawBounds.width >= 4f) rawBounds.right else rawBounds.centerX + halfMin
                val meanY = clean.map { it.y }.average().toFloat()
                RecognizedShape.Underline(startX = sx, endX = ex, y = meanY)
            }
            AnnotationTool.HIGHLIGHTER -> RecognizedShape.HighlighterStroke(clean)
            AnnotationTool.BOX -> RecognizedShape.HighlightBox(bounds)
            AnnotationTool.SPOTLIGHT -> RecognizedShape.Spotlight(
                cx = bounds.centerX,
                cy = bounds.centerY,
                radius = max(DEFAULT_RADIUS_DP * safeDensity, max(bounds.width, bounds.height) / 2f)
            )
            AnnotationTool.STEP_BADGE -> RecognizedShape.StepBadge(
                x = end.x,
                y = end.y,
                stepNumber = max(1, stepNumber)
            )
            AnnotationTool.CHECK_STAMP -> RecognizedShape.CheckStamp(
                x = bounds.centerX,
                y = bounds.centerY,
                size = max(DEFAULT_STAMP_SIZE_DP * safeDensity, max(bounds.width, bounds.height))
            )
            AnnotationTool.CROSS_STAMP -> RecognizedShape.CrossStamp(
                x = bounds.centerX,
                y = bounds.centerY,
                size = max(DEFAULT_STAMP_SIZE_DP * safeDensity, max(bounds.width, bounds.height))
            )
        }
    }

    private fun buildCircleWithArrow(
        bounds: BoundsF,
        screenWidth: Float,
        screenHeight: Float,
        density: Float
    ): RecognizedShape.CircleWithArrow {
        val cx = bounds.centerX
        val cy = bounds.centerY
        val rx = max(bounds.width / 2f, 1f)
        val ry = max(bounds.height / 2f, 1f)

        val leftMargin = bounds.left.coerceAtLeast(0f)
        val rightMargin = (screenWidth - bounds.right).coerceAtLeast(0f)
        val topMargin = bounds.top.coerceAtLeast(0f)
        val bottomMargin = (screenHeight - bounds.bottom).coerceAtLeast(0f)

        // Normalize margins by screen axis so tall portrait screens do not unfairly
        // overshadow horizontal edge proximity.
        val leftScore = leftMargin / screenWidth
        val rightScore = rightMargin / screenWidth
        val topScore = topMargin / screenHeight
        val bottomScore = bottomMargin / screenHeight

        var dirX = 0f
        var dirY = 0f
        val maxScore = maxOf(leftScore, rightScore, topScore, bottomScore)
        when (maxScore) {
            leftScore -> dirX = -1f
            rightScore -> dirX = 1f
            topScore -> {
                dirY = -1f
                if (abs(leftScore - rightScore) > 0.35f) {
                    dirX = if (leftScore > rightScore) -0.5f else 0.5f
                }
            }
            else -> {
                dirY = 1f
                if (abs(leftScore - rightScore) > 0.35f) {
                    dirX = if (leftScore > rightScore) -0.5f else 0.5f
                }
            }
        }

        val norm = hypot(dirX, dirY).coerceAtLeast(1f)
        val ux = dirX / norm
        val uy = dirY / norm

        // Ray-ellipse intersection from center along (ux, uy)
        val tEdge = 1f / hypot(ux / rx, uy / ry)
        val tipX = cx + ux * tEdge
        val tipY = cy + uy * tEdge

        val arrowLen = max(
            ARROW_BASE_LENGTH_DP * density,
            min(ARROW_MAX_LENGTH_DP * density, max(rx, ry) * 1.1f)
        )
        val padX = min(SCREEN_PADDING_DP * density, screenWidth * 0.25f)
        val padY = min(SCREEN_PADDING_DP * density, screenHeight * 0.25f)

        val startX = (tipX + ux * arrowLen).coerceIn(padX, screenWidth - padX)
        val startY = (tipY + uy * arrowLen).coerceIn(padY, screenHeight - padY)

        return RecognizedShape.CircleWithArrow(
            bounds = bounds,
            arrowStartX = startX,
            arrowStartY = startY,
            arrowTipX = tipX,
            arrowTipY = tipY
        )
    }

    private fun isFourCornerBox(points: List<StrokePoint>, diag: Float, density: Float): Boolean {
        val epsilon = max(0.035f * diag, 1.5f * density)
        val simplified = douglasPeucker(points, epsilon).toMutableList()
        if (simplified.size >= 2) {
            val first = simplified.first()
            val last = simplified.last()
            if (hypot(last.x - first.x, last.y - first.y) <= epsilon * 1.5f) {
                simplified.removeAt(simplified.lastIndex)
            }
        }
        if (simplified.size < 4) return false

        val sharpCorners = countSharpCorners(simplified)
        return sharpCorners in 4..5
    }

    private fun countSharpCorners(polygon: List<StrokePoint>): Int {
        val n = polygon.size
        if (n < 3) return 0
        var sharp = 0
        var hasCollinearStart = false
        for (i in 0 until n) {
            val prev = polygon[(i - 1 + n) % n]
            val curr = polygon[i]
            val next = polygon[(i + 1) % n]
            val v1x = curr.x - prev.x
            val v1y = curr.y - prev.y
            val v2x = next.x - curr.x
            val v2y = next.y - curr.y
            val l1 = hypot(v1x, v1y)
            val l2 = hypot(v2x, v2y)
            if (l1 < 1e-3f || l2 < 1e-3f) continue
            val cosAngle = ((v1x * v2x + v1y * v2y) / (l1 * l2)).coerceIn(-1f, 1f)
            val turnDeg = Math.toDegrees(acos(cosAngle.toDouble())).toFloat()
            if (turnDeg >= 55f) {
                sharp++
            } else if (turnDeg < 25f) {
                hasCollinearStart = true
            }
        }
        val effectiveVertices = if (hasCollinearStart) n - 1 else n
        return if (effectiveVertices in 4..5 && sharp in 4..5) sharp else -1
    }

    private fun douglasPeucker(points: List<StrokePoint>, epsilon: Float): List<StrokePoint> {
        if (points.size <= 2) return points
        val start = points.first()
        val end = points.last()
        var maxDist = -1f
        var index = 0
        for (i in 1 until points.lastIndex) {
            val d = perpendicularDistance(points[i], start, end)
            if (d > maxDist) {
                maxDist = d
                index = i
            }
        }
        return if (maxDist > epsilon && index in 1 until points.lastIndex) {
            val left = douglasPeucker(points.subList(0, index + 1), epsilon)
            val right = douglasPeucker(points.subList(index, points.size), epsilon)
            left.dropLast(1) + right
        } else {
            listOf(start, end)
        }
    }

    private data class DeviationResult(val point: StrokePoint, val distance: Float)

    private fun maxPerpendicularDeviation(
        points: List<StrokePoint>,
        start: StrokePoint,
        end: StrokePoint
    ): DeviationResult {
        var bestPoint = points[points.size / 2]
        var maxDist = 0f
        for (p in points) {
            val d = perpendicularDistance(p, start, end)
            if (d > maxDist) {
                maxDist = d
                bestPoint = p
            }
        }
        return DeviationResult(bestPoint, maxDist)
    }

    private fun perpendicularDistance(p: StrokePoint, a: StrokePoint, b: StrokePoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len = hypot(dx, dy)
        if (len < 1e-4f) return hypot(p.x - a.x, p.y - a.y)
        return abs(dx * (a.y - p.y) - (a.x - p.x) * dy) / len
    }

    private fun computePathLength(points: List<StrokePoint>): Float {
        var total = 0f
        for (i in 1 until points.size) {
            total += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        return total
    }

    private fun computeBounds(points: List<StrokePoint>): BoundsF {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        return BoundsF(minX, minY, maxX, maxY)
    }

    private fun ensureMinBounds(bounds: BoundsF, minHalfExtent: Float): BoundsF {
        val cx = bounds.centerX
        val cy = bounds.centerY
        val halfW = max(bounds.width / 2f, minHalfExtent)
        val halfH = max(bounds.height / 2f, minHalfExtent)
        return BoundsF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
    }

    private data class Segment4(val sx: Float, val sy: Float, val ex: Float, val ey: Float)

    private fun ensureNonZeroSegment(
        start: StrokePoint,
        end: StrokePoint,
        fallbackLen: Float
    ): Segment4 {
        return if (hypot(end.x - start.x, end.y - start.y) >= 1f) {
            Segment4(start.x, start.y, end.x, end.y)
        } else {
            Segment4(start.x, start.y, start.x + fallbackLen, start.y)
        }
    }

    private fun sanitizePoints(
        points: List<StrokePoint>,
        screenWidth: Float,
        screenHeight: Float
    ): List<StrokePoint> {
        val finite = points.filter { it.x.isFinite() && it.y.isFinite() }
        return finite.ifEmpty {
            listOf(StrokePoint(screenWidth / 2f, screenHeight / 2f, 0L))
        }
    }

    private fun sanitizePositive(value: Float, fallback: Float): Float =
        if (value.isFinite() && value > 0f) value else fallback
}
