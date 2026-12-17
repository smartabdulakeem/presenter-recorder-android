package com.presentercast.annotation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationStateControllerTest {

    private val red = 0xFFFF3B30.toInt()
    private val sampleShape = RecognizedShape.PulseRing(500f, 500f, 60f)

    @Test
    fun autoFadeHoldsThenFadesOver350MsAndRemoves() {
        val controller = AnnotationStateController()
        val id = controller.addShape(
            shape = sampleShape,
            colorArgb = red,
            strokeWidthPx = 12f,
            nowMs = 1000L,
            pinned = false,
            holdSeconds = 2.0f
        )

        val duringHoldStart = controller.tick(1000L)
        assertEquals(1, duringHoldStart.size)
        assertEquals(id, duringHoldStart.first().id)
        assertEquals(1f, duringHoldStart.first().alpha, 0.001f)

        val duringHoldEnd = controller.tick(3000L)
        assertEquals(1, duringHoldEnd.size)
        assertEquals(1f, duringHoldEnd.first().alpha, 0.001f)

        val midFade = controller.tick(3175L)
        assertEquals(1, midFade.size)
        assertEquals(0.5f, midFade.first().alpha, 0.01f)

        assertFalse(controller.hasActiveAnnotations(3350L))
        assertTrue(controller.tick(3350L).isEmpty())
    }

    @Test
    fun pinnedAnnotationPersistsUntilUndoOrClear() {
        val controller = AnnotationStateController()
        controller.addShape(
            shape = sampleShape,
            colorArgb = red,
            strokeWidthPx = 12f,
            nowMs = 0L,
            pinned = true,
            holdSeconds = 1.0f
        )

        val longLater = controller.tick(60_000L)
        assertEquals(1, longLater.size)
        assertEquals(1f, longLater.first().alpha, 0.001f)
        assertTrue(longLater.first().pinned)

        assertTrue(controller.undo())
        assertFalse(controller.undo())
        assertFalse(controller.hasActiveAnnotations(60_000L))

        controller.addShape(sampleShape, red, 12f, nowMs = 60_000L, pinned = true, holdSeconds = 1.0f)
        controller.addShape(sampleShape, red, 12f, nowMs = 60_100L, pinned = false, holdSeconds = 2.0f)
        assertEquals(2, controller.tick(60_200L).size)

        controller.clearAll()
        assertFalse(controller.hasActiveAnnotations(60_200L))
    }

    @Test
    fun quickExitFadesAllAnnotationsWithin200Ms() {
        val controller = AnnotationStateController()
        controller.addShape(sampleShape, red, 12f, nowMs = 0L, pinned = true, holdSeconds = 2.0f)
        controller.addShape(
            RecognizedShape.Underline(100f, 400f, 500f),
            red,
            12f,
            nowMs = 100L,
            pinned = false,
            holdSeconds = 5.0f
        )

        controller.beginQuickExit(nowMs = 1000L)

        val midQuickExit = controller.tick(1100L)
        assertEquals(2, midQuickExit.size)
        midQuickExit.forEach { item ->
            assertEquals(0.5f, item.alpha, 0.01f)
        }

        assertFalse(controller.hasActiveAnnotations(1200L))
        assertTrue(controller.tick(1200L).isEmpty())
    }

    @Test
    fun stepCounterIncrementsAndResets() {
        val controller = AnnotationStateController()
        assertEquals(1, controller.nextStepNumber())
        assertEquals(2, controller.nextStepNumber())
        assertEquals(3, controller.nextStepNumber())

        controller.resetStepCounter()
        assertEquals(1, controller.nextStepNumber())
        assertEquals(2, controller.nextStepNumber())
    }

    @Test
    fun cancelQuickExitPreservesExistingAnnotationsInsteadOfWipingThem() {
        val controller = AnnotationStateController()
        controller.addShape(
            shape = RecognizedShape.Underline(10f, 300f, 200f),
            colorArgb = 0xFFFF3B30.toInt(),
            strokeWidthPx = 8f,
            nowMs = 1000L,
            pinned = true,
            holdSeconds = 2.0f
        )

        controller.beginQuickExit(nowMs = 1200L)
        assertEquals(0.5f, controller.tick(1300L).single().alpha, 0.01f)

        controller.cancelQuickExit()
        val afterCancel = controller.tick(2000L)
        assertEquals(1, afterCancel.size)
        assertEquals(1.0f, afterCancel.single().alpha, 0.001f)
    }
}
