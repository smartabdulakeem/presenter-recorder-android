package com.presentercast.audio

import com.presentercast.settings.AudioMode
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmAudioMixerTest {

    @Test
    fun saturatesLoudSignalsWithoutInt16WrapAround() {
        val mixer = PcmAudioMixer()
        val frameSize = 256

        val maxMic = ShortArray(frameSize) { Short.MAX_VALUE }
        val maxInternal = ShortArray(frameSize) { Short.MAX_VALUE }
        val maxSfx = ShortArray(frameSize) { Short.MAX_VALUE }
        val maxOut = ShortArray(frameSize)

        mixer.enqueueSfx(maxSfx, gain = 1.0f)
        mixer.mixFrame(
            mic = maxMic,
            internal = maxInternal,
            out = maxOut,
            mode = AudioMode.MIC_INTERNAL_SFX,
            includeSfx = true
        )
        for (sample in maxOut) {
            assertEquals(Short.MAX_VALUE, sample)
        }

        val minMic = ShortArray(frameSize) { Short.MIN_VALUE }
        val minInternal = ShortArray(frameSize) { Short.MIN_VALUE }
        val minSfx = ShortArray(frameSize) { Short.MIN_VALUE }
        val minOut = ShortArray(frameSize)

        mixer.enqueueSfx(minSfx, gain = 1.0f)
        mixer.mixFrame(
            mic = minMic,
            internal = minInternal,
            out = minOut,
            mode = AudioMode.MIC_INTERNAL_SFX,
            includeSfx = true
        )
        for (sample in minOut) {
            assertEquals(Short.MIN_VALUE, sample)
        }
    }

    @Test
    fun respectsAllFiveAudioModesAndIncludeSfxFlag() {
        val frameSize = 64
        val mic = ShortArray(frameSize) { 1000 }
        val internal = ShortArray(frameSize) { 2000 }
        val sfx = ShortArray(frameSize) { 4000 }
        val out = ShortArray(frameSize)

        // MIC_ONLY excludes internal and SFX
        run {
            val mixer = PcmAudioMixer()
            mixer.enqueueSfx(sfx, gain = 1.0f)
            mixer.mixFrame(mic, internal, out, AudioMode.MIC_ONLY, includeSfx = true)
            assertArrayEquals(ShortArray(frameSize) { 1000 }, out)
        }

        // INTERNAL_ONLY excludes mic and SFX
        run {
            val mixer = PcmAudioMixer()
            mixer.enqueueSfx(sfx, gain = 1.0f)
            mixer.mixFrame(mic, internal, out, AudioMode.INTERNAL_ONLY, includeSfx = true)
            assertArrayEquals(ShortArray(frameSize) { 2000 }, out)
        }

        // MUTE zeros output
        run {
            val mixer = PcmAudioMixer()
            mixer.enqueueSfx(sfx, gain = 1.0f)
            out.fill(999)
            mixer.mixFrame(mic, internal, out, AudioMode.MUTE, includeSfx = true)
            assertArrayEquals(ShortArray(frameSize) { 0 }, out)
        }

        // MIC_SFX mixes mic + queued SFX even when mic is silent, and ignores internal
        run {
            val mixer = PcmAudioMixer()
            val silentMic = ShortArray(frameSize) { 0 }
            mixer.enqueueSfx(sfx, gain = 0.5f)
            mixer.mixFrame(silentMic, internal, out, AudioMode.MIC_SFX, includeSfx = true)
            assertArrayEquals(ShortArray(frameSize) { 2000 }, out)
        }

        // MIC_INTERNAL_SFX mixes all three when includeSfx = true
        run {
            val mixer = PcmAudioMixer()
            mixer.enqueueSfx(sfx, gain = 1.0f)
            mixer.mixFrame(mic, internal, out, AudioMode.MIC_INTERNAL_SFX, includeSfx = true)
            assertArrayEquals(ShortArray(frameSize) { 7000 }, out)
        }

        // MIC_INTERNAL_SFX skips SFX when includeSfx = false
        run {
            val mixer = PcmAudioMixer()
            mixer.enqueueSfx(sfx, gain = 1.0f)
            mixer.mixFrame(mic, internal, out, AudioMode.MIC_INTERNAL_SFX, includeSfx = false)
            assertArrayEquals(ShortArray(frameSize) { 3000 }, out)
        }
    }

    @Test
    fun returnsNormalizedMicRmsLevelForVoiceRing() {
        val mixer = PcmAudioMixer()
        val frameSize = 480
        val out = ShortArray(frameSize)

        val silentMic = ShortArray(frameSize) { 0 }
        val silentRms = mixer.mixFrame(silentMic, null, out, AudioMode.MIC_ONLY, includeSfx = false)
        assertEquals(0f, silentRms, 0.0001f)

        val nullRms = mixer.mixFrame(null, null, out, AudioMode.MIC_ONLY, includeSfx = false)
        assertEquals(0f, nullRms, 0.0001f)

        val sineMic = ShortArray(frameSize) { i ->
            (sin(2.0 * PI * i / 48.0) * 24_000.0).toInt().toShort()
        }
        val sineRms = mixer.mixFrame(sineMic, null, out, AudioMode.MIC_ONLY, includeSfx = false)
        assertTrue("Expected sine RMS > 0.3f, was $sineRms", sineRms > 0.3f)
        assertTrue("Expected sine RMS <= 1.0f, was $sineRms", sineRms <= 1.0f)

        val maxMic = ShortArray(frameSize) { Short.MIN_VALUE }
        val maxRms = mixer.mixFrame(maxMic, null, out, AudioMode.MIC_ONLY, includeSfx = false)
        assertEquals(1.0f, maxRms, 0.0001f)
    }

    @Test
    fun multiFrameSfxDrainsCleanlyAcrossCalls() {
        val mixer = PcmAudioMixer()
        val frameSize = 128
        val sfxLength = 300 // 2 full frames (256) + 44 samples in 3rd frame
        val sfx = ShortArray(sfxLength) { 1000 }
        val out = ShortArray(frameSize)

        mixer.enqueueSfx(sfx, gain = 1.0f)

        // Frame 1: all 128 samples have SFX = 1000
        mixer.mixFrame(null, null, out, AudioMode.MIC_SFX, includeSfx = true)
        assertArrayEquals(ShortArray(frameSize) { 1000 }, out)

        // Frame 2: next 128 samples have SFX = 1000
        mixer.mixFrame(null, null, out, AudioMode.MIC_SFX, includeSfx = true)
        assertArrayEquals(ShortArray(frameSize) { 1000 }, out)

        // Frame 3: first 44 samples have SFX = 1000, remaining 84 samples are 0
        mixer.mixFrame(null, null, out, AudioMode.MIC_SFX, includeSfx = true)
        val expectedFrame3 = ShortArray(frameSize) { i -> if (i < 44) 1000 else 0 }
        assertArrayEquals(expectedFrame3, out)

        // Frame 4: completely drained -> all zeros
        mixer.mixFrame(null, null, out, AudioMode.MIC_SFX, includeSfx = true)
        assertArrayEquals(ShortArray(frameSize) { 0 }, out)
    }

    @Test
    fun clearSfxStopsQueuedPlayback() {
        val mixer = PcmAudioMixer()
        val frameSize = 128
        val sfx = ShortArray(512) { 2500 }
        val out = ShortArray(frameSize)

        mixer.enqueueSfx(sfx, gain = 1.0f)
        mixer.mixFrame(null, null, out, AudioMode.MIC_SFX, includeSfx = true)
        assertEquals(2500.toShort(), out[0])

        mixer.clearSfx()
        mixer.mixFrame(null, null, out, AudioMode.MIC_SFX, includeSfx = true)
        assertArrayEquals(ShortArray(frameSize) { 0 }, out)
    }
}
