package com.presentercast.audio

import com.presentercast.settings.SfxStyle
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SfxSynthesizerTest {

    @Test
    fun synthesizesNonEmptyBoundedPcmForEachActiveStyle() {
        val minSamples = (SfxSynthesizer.SAMPLE_RATE * 0.040).toInt() // 1920 (40ms)
        val maxSamples = (SfxSynthesizer.SAMPLE_RATE * 0.180).toInt() // 8640 (180ms)

        val activeStyles = listOf(SfxStyle.CRISP_POP, SfxStyle.SOFT_POP, SfxStyle.WHOOSH)
        for (style in activeStyles) {
            val samples = SfxSynthesizer.synthesize(style)
            assertTrue(
                "Expected $style length ${samples.size} in $minSamples..$maxSamples",
                samples.size in minSamples..maxSamples
            )
            val peak = samples.maxOf { abs(it.toInt()) }
            assertTrue("Expected audible peak for $style, was $peak", peak > 1000)
            assertTrue(
                "Expected peak well inside Int16 bounds for $style, was $peak",
                peak < Short.MAX_VALUE.toInt()
            )
        }

        val offSamples = SfxSynthesizer.synthesize(SfxStyle.OFF)
        assertEquals(0, offSamples.size)
    }

    @Test
    fun synthesisIsDeterministicAndEnveloped() {
        val activeStyles = listOf(SfxStyle.CRISP_POP, SfxStyle.SOFT_POP, SfxStyle.WHOOSH)
        for (style in activeStyles) {
            val first = SfxSynthesizer.synthesize(style)
            val second = SfxSynthesizer.synthesize(style)
            assertArrayEquals("Expected deterministic output for $style", first, second)
            assertTrue(
                "Expected fade-in start near zero for $style",
                abs(first.first().toInt()) < 500
            )
            assertTrue(
                "Expected fade-out tail near zero for $style",
                abs(first.last().toInt()) < 500
            )
        }
    }
}
