package com.presentercast.annotation

import com.presentercast.settings.TrailFeel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpringTrailFilterTest {

    @Test
    fun offModeMatchesTargetImmediately() {
        val filter = SpringTrailFilter(TrailFeel.OFF)
        filter.reset(10f, 20f, 0L)

        val p1 = filter.advance(150f, 240f, 16L)
        assertEquals(150f, p1.x, 0.0001f)
        assertEquals(240f, p1.y, 0.0001f)
        assertEquals(16L, p1.timeMs)

        val p2 = filter.advance(300f, 80f, 16L)
        assertEquals(300f, p2.x, 0.0001f)
        assertEquals(80f, p2.y, 0.0001f)
    }

    @Test
    fun silkyModeTrailsBehindTargetAndConvergesSmoothly() {
        val filter = SpringTrailFilter(TrailFeel.SILKY)
        filter.reset(0f, 50f, 0L)

        val first = filter.advance(100f, 50f, 16L)
        assertTrue("Expected filtered x to lag behind 100f initially, got ${first.x}", first.x > 0f && first.x < 30f)
        assertEquals(50f, first.y, 0.001f)

        var previousX = first.x
        var current = first
        var nowMs = 16L
        while (nowMs < 250L) {
            nowMs += 16L
            current = filter.advance(100f, 50f, nowMs)
            assertTrue("Expected monotonic convergence without reversal", current.x >= previousX)
            assertTrue("Expected no overshoot past 100f, got ${current.x}", current.x <= 100f)
            previousX = current.x
        }

        // At ~256ms with tau=110ms, 1 - exp(-256/110) ~= 0.902 -> >= 88f
        assertTrue("Expected convergence near 100f within ~250ms, got ${current.x}", current.x >= 88f)
    }

    @Test
    fun subtleModeConvergesFasterThanSilkyAndHandlesNonPositiveDtAndNaN() {
        val subtle = SpringTrailFilter(TrailFeel.SUBTLE)
        val silky = SpringTrailFilter(TrailFeel.SILKY)
        subtle.reset(0f, 0f, 100L)
        silky.reset(0f, 0f, 100L)

        val subtleStep = subtle.advance(100f, 0f, 116L)
        val silkyStep = silky.advance(100f, 0f, 116L)
        assertTrue("SUBTLE should respond faster than SILKY", subtleStep.x > silkyStep.x)

        // Non-positive dtMs should not jump or produce NaN
        val sameDt = subtle.advance(500f, 500f, 116L)
        assertEquals(subtleStep.x, sameDt.x, 0.0001f)
        assertEquals(subtleStep.y, sameDt.y, 0.0001f)

        // Non-finite target should remain finite
        val afterNaN = subtle.advance(Float.NaN, Float.POSITIVE_INFINITY, 132L)
        assertTrue(afterNaN.x.isFinite())
        assertTrue(afterNaN.y.isFinite())
    }
}
