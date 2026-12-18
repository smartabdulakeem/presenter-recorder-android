package com.presentercast.camera

import com.presentercast.security.ProLicenseManager
import com.presentercast.settings.AppSettings
import com.presentercast.settings.CameraLayoutMode
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraLayoutGeometryTest {

    @Test
    fun halfTopAndHalfBottomRespectSplitBoundsInPortraitAndLandscape() {
        assertNull(
            CameraLayoutGeometry.computeRect(
                mode = CameraLayoutMode.BUBBLE,
                splitFraction = 0.45f,
                screenW = 1080,
                screenH = 2400,
                density = 3.0f
            )
        )

        assertEquals(0.30f, CameraLayoutGeometry.MIN_SPLIT_FRACTION, 0.0001f)
        assertEquals(0.65f, CameraLayoutGeometry.MAX_SPLIT_FRACTION, 0.0001f)
        assertEquals(0.30f, CameraLayoutGeometry.clampSplitFraction(0.05f), 0.0001f)
        assertEquals(0.65f, CameraLayoutGeometry.clampSplitFraction(0.95f), 0.0001f)
        val nanClamped = CameraLayoutGeometry.clampSplitFraction(Float.NaN)
        assertTrue(nanClamped.isFinite())
        assertTrue(nanClamped in 0.30f..0.65f)
        assertEquals(0.45f, nanClamped, 0.0001f)

        val screens = listOf(1080 to 2400, 2400 to 1080)
        val testFractions = listOf(0.05f, 0.30f, 0.45f, 0.65f, 0.95f, Float.NaN)

        for ((screenW, screenH) in screens) {
            for (rawFraction in testFractions) {
                val expectedFraction = CameraLayoutGeometry.clampSplitFraction(rawFraction)
                val expectedHeight = (screenH * expectedFraction).roundToInt()

                val topRect = CameraLayoutGeometry.computeRect(
                    mode = CameraLayoutMode.HALF_TOP,
                    splitFraction = rawFraction,
                    screenW = screenW,
                    screenH = screenH,
                    density = 3.0f
                )
                assertNotNull(topRect)
                assertEquals(0, topRect!!.x)
                assertEquals(0, topRect.y)
                assertEquals(screenW, topRect.width)
                assertEquals(expectedHeight, topRect.height)
                assertTrue(topRect.height in (screenH * 0.30f).roundToInt()..(screenH * 0.65f).roundToInt())

                val bottomRect = CameraLayoutGeometry.computeRect(
                    mode = CameraLayoutMode.HALF_BOTTOM,
                    splitFraction = rawFraction,
                    screenW = screenW,
                    screenH = screenH,
                    density = 3.0f
                )
                assertNotNull(bottomRect)
                assertEquals(0, bottomRect!!.x)
                assertEquals(screenW, bottomRect.width)
                assertEquals(expectedHeight, bottomRect.height)
                assertEquals(screenH, bottomRect.y + bottomRect.height)
                assertTrue(bottomRect.y >= 0)
                assertTrue(bottomRect.height in (screenH * 0.30f).roundToInt()..(screenH * 0.65f).roundToInt())
            }
        }
    }

    @Test
    fun splitDragMovesTopAndBottomInOppositeDirectionsWithinBounds() {
        val screenH = 2000

        // Dragging handle down (+200px = +0.10) grows HALF_TOP and shrinks HALF_BOTTOM
        val topAfterDown = CameraLayoutGeometry.adjustSplitFractionByDrag(
            mode = CameraLayoutMode.HALF_TOP,
            currentFraction = 0.45f,
            dyPx = 200,
            screenH = screenH
        )
        assertEquals(0.55f, topAfterDown, 0.0001f)

        val bottomAfterDown = CameraLayoutGeometry.adjustSplitFractionByDrag(
            mode = CameraLayoutMode.HALF_BOTTOM,
            currentFraction = 0.45f,
            dyPx = 200,
            screenH = screenH
        )
        assertEquals(0.35f, bottomAfterDown, 0.0001f)

        // Dragging handle up (-200px) shrinks HALF_TOP and grows HALF_BOTTOM
        val topAfterUp = CameraLayoutGeometry.adjustSplitFractionByDrag(
            mode = CameraLayoutMode.HALF_TOP,
            currentFraction = 0.45f,
            dyPx = -200,
            screenH = screenH
        )
        assertEquals(0.35f, topAfterUp, 0.0001f)

        val bottomAfterUp = CameraLayoutGeometry.adjustSplitFractionByDrag(
            mode = CameraLayoutMode.HALF_BOTTOM,
            currentFraction = 0.45f,
            dyPx = -200,
            screenH = screenH
        )
        assertEquals(0.55f, bottomAfterUp, 0.0001f)

        // Extreme drags clamp strictly to 0.30f..0.65f
        assertEquals(
            0.65f,
            CameraLayoutGeometry.adjustSplitFractionByDrag(CameraLayoutMode.HALF_TOP, 0.50f, 1500, screenH),
            0.0001f
        )
        assertEquals(
            0.30f,
            CameraLayoutGeometry.adjustSplitFractionByDrag(CameraLayoutMode.HALF_TOP, 0.50f, -1500, screenH),
            0.0001f
        )
        assertEquals(
            0.30f,
            CameraLayoutGeometry.adjustSplitFractionByDrag(CameraLayoutMode.HALF_BOTTOM, 0.50f, 1500, screenH),
            0.0001f
        )
        assertEquals(
            0.65f,
            CameraLayoutGeometry.adjustSplitFractionByDrag(CameraLayoutMode.HALF_BOTTOM, 0.50f, -1500, screenH),
            0.0001f
        )

        // Non-half layouts ignore split drag while remaining clamped
        assertEquals(
            0.45f,
            CameraLayoutGeometry.adjustSplitFractionByDrag(CameraLayoutMode.BUBBLE, 0.45f, 300, screenH),
            0.0001f
        )
        assertEquals(
            0.65f,
            CameraLayoutGeometry.adjustSplitFractionByDrag(CameraLayoutMode.CORNER_LARGE, 0.90f, -300, screenH),
            0.0001f
        )
    }

    @Test
    fun cornerLargeFitsSafelyInsideScreenBounds() {
        val portrait = CameraLayoutGeometry.computeRect(
            mode = CameraLayoutMode.CORNER_LARGE,
            splitFraction = 0.45f,
            screenW = 1080,
            screenH = 2400,
            density = 3.0f
        )
        assertNotNull(portrait)
        assertTrue(portrait!!.x >= 0)
        assertTrue(portrait.y >= 0)
        assertTrue(portrait.x + portrait.width <= 1080)
        assertTrue(portrait.y + portrait.height <= 2400)
        assertTrue(portrait.width in (160 * 3.0f).roundToInt()..(340 * 3.0f).roundToInt())
        assertTrue(portrait.height in (200 * 3.0f).roundToInt()..(420 * 3.0f).roundToInt())

        val landscape = CameraLayoutGeometry.computeRect(
            mode = CameraLayoutMode.CORNER_LARGE,
            splitFraction = 0.45f,
            screenW = 2400,
            screenH = 1080,
            density = 3.0f
        )
        assertNotNull(landscape)
        assertTrue(landscape!!.x >= 0)
        assertTrue(landscape.y >= 0)
        assertTrue(landscape.x + landscape.width <= 2400)
        assertTrue(landscape.y + landscape.height <= 1080)
        assertTrue(landscape.width in (160 * 3.0f).roundToInt()..(340 * 3.0f).roundToInt())
        assertTrue(landscape.height in (200 * 3.0f).roundToInt()..(420 * 3.0f).roundToInt())

        // Very compact screen fallback still fits strictly inside bounds
        val compact = CameraLayoutGeometry.computeRect(
            mode = CameraLayoutMode.CORNER_LARGE,
            splitFraction = 0.45f,
            screenW = 400,
            screenH = 500,
            density = 3.0f
        )
        assertNotNull(compact)
        assertTrue(compact!!.x >= 0)
        assertTrue(compact.y >= 0)
        assertTrue(compact.width > 0)
        assertTrue(compact.height > 0)
        assertTrue(compact.x + compact.width <= 400)
        assertTrue(compact.y + compact.height <= 500)
    }

    @Test
    fun nextToggleLayoutSwapsBetweenBubbleAndLastReactionLayout() {
        assertEquals(
            CameraLayoutMode.HALF_TOP,
            CameraLayoutGeometry.nextToggleLayout(CameraLayoutMode.BUBBLE, CameraLayoutMode.BUBBLE)
        )
        assertEquals(
            CameraLayoutMode.HALF_BOTTOM,
            CameraLayoutGeometry.nextToggleLayout(CameraLayoutMode.BUBBLE, CameraLayoutMode.HALF_BOTTOM)
        )
        assertEquals(
            CameraLayoutMode.CORNER_LARGE,
            CameraLayoutGeometry.nextToggleLayout(CameraLayoutMode.BUBBLE, CameraLayoutMode.CORNER_LARGE)
        )
        assertEquals(
            CameraLayoutMode.BUBBLE,
            CameraLayoutGeometry.nextToggleLayout(CameraLayoutMode.HALF_TOP, CameraLayoutMode.HALF_TOP)
        )
        assertEquals(
            CameraLayoutMode.BUBBLE,
            CameraLayoutGeometry.nextToggleLayout(CameraLayoutMode.HALF_BOTTOM, CameraLayoutMode.HALF_BOTTOM)
        )
        assertEquals(
            CameraLayoutMode.BUBBLE,
            CameraLayoutGeometry.nextToggleLayout(CameraLayoutMode.CORNER_LARGE, CameraLayoutMode.CORNER_LARGE)
        )
    }

    @Test
    fun cameraBubbleStatePopulatesAndClampsLayoutModeSplitAndProFlag() {
        val freeState = CameraBubbleState.fromSettings(
            AppSettings(
                cameraLayoutMode = CameraLayoutMode.HALF_TOP,
                cameraSplitFraction = 0.05f
            )
        )
        assertEquals(CameraLayoutMode.HALF_TOP, freeState.layoutMode)
        assertEquals(0.30f, freeState.splitFraction, 0.0001f)
        assertFalse(freeState.reactionLayoutUnlocked)

        val proKey = ProLicenseManager.generateKey("TESTUSER")
        val proState = CameraBubbleState.fromSettings(
            AppSettings(
                cameraLayoutMode = CameraLayoutMode.HALF_BOTTOM,
                cameraSplitFraction = 0.95f,
                proLicenseKey = proKey
            )
        )
        assertEquals(CameraLayoutMode.HALF_BOTTOM, proState.layoutMode)
        assertEquals(0.65f, proState.splitFraction, 0.0001f)
        assertTrue(proState.reactionLayoutUnlocked)

        val nanSplitState = CameraBubbleState.fromSettings(
            AppSettings(cameraSplitFraction = Float.NaN)
        )
        assertEquals(0.45f, nanSplitState.splitFraction, 0.0001f)
    }
}
