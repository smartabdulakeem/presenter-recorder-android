package com.presentercast.annotation

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartGestureClassifierTest {

    private val screenW = 1080f
    private val screenH = 2400f
    private val density = 3.0f

    private fun circlePoints(cx: Float, cy: Float, radius: Float, count: Int = 24): List<StrokePoint> {
        return (0..count).map { i ->
            val angle = (2.0 * PI * i / count).toFloat()
            StrokePoint(
                x = cx + radius * cos(angle),
                y = cy + radius * sin(angle),
                timeMs = i * 16L
            )
        }
    }

    @Test
    fun tinyTapRecognizesAsPulseRing() {
        val points = listOf(
            StrokePoint(400f, 800f, 0L),
            StrokePoint(408f, 805f, 16L),
            StrokePoint(412f, 809f, 32L)
        )
        val shape = SmartGestureClassifier.classify(points, screenW, screenH, density, autoAttachArrowToCircle = true)
        assertTrue("Expected PulseRing for tiny tap, got $shape", shape is RecognizedShape.PulseRing)
        val ring = shape as RecognizedShape.PulseRing
        assertTrue(ring.cx.isFinite() && ring.cy.isFinite() && ring.radius > 0f)
    }

    @Test
    fun closedLoopRecognizesAsCircleOvalOrCircleWithArrow() {
        val points = circlePoints(cx = 540f, cy = 1200f, radius = 120f, count = 24)

        val oval = SmartGestureClassifier.classify(points, screenW, screenH, density, autoAttachArrowToCircle = false)
        assertTrue("Expected CircleOval when autoAttachArrowToCircle=false, got $oval", oval is RecognizedShape.CircleOval)

        val withArrow = SmartGestureClassifier.classify(points, screenW, screenH, density, autoAttachArrowToCircle = true)
        assertTrue("Expected CircleWithArrow when autoAttachArrowToCircle=true, got $withArrow", withArrow is RecognizedShape.CircleWithArrow)
    }

    @Test
    fun circleNearRightEdgeAttachesArrowFromLeftOpenSpace() {
        val cx = 1000f
        val cy = 1200f
        val radius = 60f
        val points = circlePoints(cx = cx, cy = cy, radius = radius, count = 24)

        val shape = SmartGestureClassifier.classify(points, screenW, screenH, density, autoAttachArrowToCircle = true)
        assertTrue("Expected CircleWithArrow, got $shape", shape is RecognizedShape.CircleWithArrow)
        val arrowCircle = shape as RecognizedShape.CircleWithArrow

        assertTrue("Expected arrowStartX < centerX ($cx), got ${arrowCircle.arrowStartX}", arrowCircle.arrowStartX < cx)
        assertTrue("Expected arrowStartX within 0..1080, got ${arrowCircle.arrowStartX}", arrowCircle.arrowStartX in 0f..screenW)
        assertTrue("Expected arrowStartY within 0..2400, got ${arrowCircle.arrowStartY}", arrowCircle.arrowStartY in 0f..screenH)

        val tipDistFromCenter = hypot(arrowCircle.arrowTipX - cx, arrowCircle.arrowTipY - cy)
        assertEquals("Expected arrow tip to touch circle edge", radius, tipDistFromCenter, 4f)
    }

    @Test
    fun fourCornerClosedPathRecognizesAsHighlightBox() {
        val corners = listOf(
            StrokePoint(200f, 400f, 0L),
            StrokePoint(700f, 400f, 50L),
            StrokePoint(700f, 700f, 100L),
            StrokePoint(200f, 700f, 150L),
            StrokePoint(200f, 400f, 200L)
        )
        // Sample along edges to mimic realistic touch stream
        val points = buildList {
            for (i in 0 until corners.size - 1) {
                val a = corners[i]
                val b = corners[i + 1]
                for (step in 0..4) {
                    val t = step / 5f
                    add(StrokePoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.timeMs + step * 10L))
                }
            }
            add(corners.last())
        }

        val shape = SmartGestureClassifier.classify(points, screenW, screenH, density, autoAttachArrowToCircle = true)
        assertTrue("Expected HighlightBox for 4-corner closed path, got $shape", shape is RecognizedShape.HighlightBox)
        val box = (shape as RecognizedShape.HighlightBox).bounds
        assertEquals(200f, box.left, 1f)
        assertEquals(400f, box.top, 1f)
        assertEquals(700f, box.right, 1f)
        assertEquals(700f, box.bottom, 1f)
    }

    @Test
    fun horizontalStrokeRecognizesAsUnderline() {
        val points = (0..10).map { i ->
            StrokePoint(x = 200f + i * 45f, y = 900f + (i % 2) * 3f, timeMs = i * 16L)
        }
        val shape = SmartGestureClassifier.classify(points, screenW, screenH, density, autoAttachArrowToCircle = true)
        assertTrue("Expected Underline for horizontal stroke, got $shape", shape is RecognizedShape.Underline)
        val underline = shape as RecognizedShape.Underline
        assertEquals(200f, underline.startX, 1f)
        assertEquals(650f, underline.endX, 1f)
        assertEquals(901.5f, underline.y, 4f)
    }

    @Test
    fun diagonalStrokeRecognizesAsStraightArrow() {
        val points = (0..10).map { i ->
            val t = i / 10f
            StrokePoint(x = 200f + t * 400f, y = 400f + t * 400f, timeMs = i * 16L)
        }
        val shape = SmartGestureClassifier.classify(points, screenW, screenH, density, autoAttachArrowToCircle = true)
        assertTrue("Expected StraightArrow for diagonal stroke, got $shape", shape is RecognizedShape.StraightArrow)
        val arrow = shape as RecognizedShape.StraightArrow
        assertEquals(200f, arrow.startX, 1f)
        assertEquals(400f, arrow.startY, 1f)
        assertEquals(600f, arrow.endX, 1f)
        assertEquals(800f, arrow.endY, 1f)
    }

    @Test
    fun arcedStrokeRecognizesAsCurvedArrow() {
        // Quadratic Bezier arc from (200, 1000) to (700, 1000) bending upward via control (450, 600)
        val points = (0..16).map { i ->
            val t = i / 16f
            val oneMinusT = 1f - t
            val x = oneMinusT * oneMinusT * 200f + 2f * oneMinusT * t * 450f + t * t * 700f
            val y = oneMinusT * oneMinusT * 1000f + 2f * oneMinusT * t * 600f + t * t * 1000f
            StrokePoint(x, y, i * 16L)
        }
        val shape = SmartGestureClassifier.classify(points, screenW, screenH, density, autoAttachArrowToCircle = true)
        assertTrue("Expected CurvedArrow for arced stroke, got $shape", shape is RecognizedShape.CurvedArrow)
        val curved = shape as RecognizedShape.CurvedArrow
        assertEquals(200f, curved.startX, 1f)
        assertEquals(1000f, curved.startY, 1f)
        assertEquals(700f, curved.endX, 1f)
        assertEquals(1000f, curved.endY, 1f)
        assertTrue("Control point should bend upward (y < 850f), got ${curved.controlY}", curved.controlY < 850f)
    }

    @Test
    fun explicitToolsProduceExpectedShapeTypes() {
        val linePoints = listOf(StrokePoint(100f, 200f, 0L), StrokePoint(500f, 600f, 100L))
        val loopPoints = circlePoints(540f, 1200f, 100f, 24)

        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.STRAIGHT_ARROW, linePoints, screenW, screenH, density) is RecognizedShape.StraightArrow)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.CURVED_ARROW, linePoints, screenW, screenH, density) is RecognizedShape.CurvedArrow)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.DOUBLE_ARROW, linePoints, screenW, screenH, density) is RecognizedShape.DoubleArrow)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.CIRCLE_ARROW, loopPoints, screenW, screenH, density) is RecognizedShape.CircleWithArrow)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.CIRCLE_OVAL, loopPoints, screenW, screenH, density) is RecognizedShape.CircleOval)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.UNDERLINE, linePoints, screenW, screenH, density) is RecognizedShape.Underline)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.HIGHLIGHTER, linePoints, screenW, screenH, density) is RecognizedShape.HighlighterStroke)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.BOX, loopPoints, screenW, screenH, density) is RecognizedShape.HighlightBox)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.SPOTLIGHT, loopPoints, screenW, screenH, density) is RecognizedShape.Spotlight)
        val badge = SmartGestureClassifier.buildExplicitShape(AnnotationTool.STEP_BADGE, linePoints, screenW, screenH, density, stepNumber = 3)
        assertTrue(badge is RecognizedShape.StepBadge && badge.stepNumber == 3)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.CHECK_STAMP, linePoints, screenW, screenH, density) is RecognizedShape.CheckStamp)
        assertTrue(SmartGestureClassifier.buildExplicitShape(AnnotationTool.CROSS_STAMP, linePoints, screenW, screenH, density) is RecognizedShape.CrossStamp)
    }

    @Test
    fun degenerateZeroOrSinglePointNeverProducesNaN() {
        val inputs = listOf(
            emptyList(),
            listOf(StrokePoint(300f, 500f, 0L)),
            listOf(StrokePoint(300f, 500f, 0L), StrokePoint(300f, 500f, 16L)),
            listOf(StrokePoint(Float.NaN, Float.POSITIVE_INFINITY, 0L))
        )

        for (pts in inputs) {
            for (tool in AnnotationTool.entries) {
                val shape = SmartGestureClassifier.buildExplicitShape(
                    tool = tool,
                    points = pts,
                    screenWidth = screenW,
                    screenHeight = screenH,
                    density = density,
                    stepNumber = 1,
                    autoAttachArrowToCircle = true
                )
                assertShapeIsFinite(shape)
            }
        }
    }

    private fun assertShapeIsFinite(shape: RecognizedShape) {
        when (shape) {
            is RecognizedShape.PulseRing -> {
                assertTrue(shape.cx.isFinite() && shape.cy.isFinite() && shape.radius.isFinite() && shape.radius > 0f)
            }
            is RecognizedShape.CircleOval -> assertBoundsFinite(shape.bounds)
            is RecognizedShape.CircleWithArrow -> {
                assertBoundsFinite(shape.bounds)
                assertTrue(
                    shape.arrowStartX.isFinite() && shape.arrowStartY.isFinite() &&
                        shape.arrowTipX.isFinite() && shape.arrowTipY.isFinite()
                )
            }
            is RecognizedShape.HighlightBox -> assertBoundsFinite(shape.bounds)
            is RecognizedShape.Underline -> {
                assertTrue(shape.startX.isFinite() && shape.endX.isFinite() && shape.y.isFinite())
            }
            is RecognizedShape.StraightArrow -> {
                assertTrue(
                    shape.startX.isFinite() && shape.startY.isFinite() &&
                        shape.endX.isFinite() && shape.endY.isFinite()
                )
            }
            is RecognizedShape.CurvedArrow -> {
                assertTrue(
                    shape.startX.isFinite() && shape.startY.isFinite() &&
                        shape.controlX.isFinite() && shape.controlY.isFinite() &&
                        shape.endX.isFinite() && shape.endY.isFinite()
                )
            }
            is RecognizedShape.DoubleArrow -> {
                assertTrue(
                    shape.startX.isFinite() && shape.startY.isFinite() &&
                        shape.endX.isFinite() && shape.endY.isFinite()
                )
            }
            is RecognizedShape.HighlighterStroke -> {
                assertTrue(shape.points.isNotEmpty())
                assertTrue(shape.points.all { it.x.isFinite() && it.y.isFinite() })
            }
            is RecognizedShape.Spotlight -> {
                assertTrue(shape.cx.isFinite() && shape.cy.isFinite() && shape.radius.isFinite() && shape.radius > 0f)
            }
            is RecognizedShape.StepBadge -> {
                assertTrue(shape.x.isFinite() && shape.y.isFinite() && shape.stepNumber >= 1)
            }
            is RecognizedShape.CheckStamp -> {
                assertTrue(shape.x.isFinite() && shape.y.isFinite() && shape.size.isFinite() && shape.size > 0f)
            }
            is RecognizedShape.CrossStamp -> {
                assertTrue(shape.x.isFinite() && shape.y.isFinite() && shape.size.isFinite() && shape.size > 0f)
            }
            is RecognizedShape.FreehandStroke -> {
                assertTrue(shape.points.isNotEmpty())
                assertTrue(shape.points.all { it.x.isFinite() && it.y.isFinite() })
            }
        }
    }

    private fun assertBoundsFinite(b: BoundsF) {
        assertTrue(b.left.isFinite() && b.top.isFinite() && b.right.isFinite() && b.bottom.isFinite())
        assertTrue(b.right >= b.left && b.bottom >= b.top)
    }

    @Test
    fun slightlyOpenHandDrawnCircleStillRecognizesAsCircleWithArrow() {
        // Real finger circle covering ~310 degrees (stops slightly before start point)
        val cx = 500f
        val cy = 900f
        val r = 120f
        val pts = (0..22).map { i ->
            val angle = (2.0 * Math.PI * (310.0 / 360.0) * i / 22.0)
            StrokePoint(
                x = cx + (r * kotlin.math.cos(angle)).toFloat(),
                y = cy + (r * kotlin.math.sin(angle)).toFloat(),
                timeMs = i * 16L
            )
        }
        val shape = SmartGestureClassifier.classify(
            points = pts,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            autoAttachArrowToCircle = true
        )
        assertTrue("Expected CircleWithArrow for 310-deg hand circle, got $shape", shape is RecognizedShape.CircleWithArrow)
    }
}
