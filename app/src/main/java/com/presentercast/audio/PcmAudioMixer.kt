package com.presentercast.audio

import com.presentercast.settings.AudioMode
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Thread-safe saturating Int16 PCM mixer for Mic + Internal Audio + synthesized SFX.
 * Accumulates in Int32 and clamps to Int16 bounds so loud signals saturate without wrap-around.
 */
class PcmAudioMixer(
    @Suppress("unused") private val sampleRate: Int = SfxSynthesizer.SAMPLE_RATE
) {

    private data class QueuedSfx(
        val samples: ShortArray,
        val gain: Float,
        var offset: Int = 0
    )

    private val sfxLock = Any()
    private val sfxQueue = ArrayDeque<QueuedSfx>()
    private var sfxScratch = IntArray(0)

    fun enqueueSfx(samples: ShortArray, gain: Float = 0.8f) {
        if (samples.isEmpty()) return
        val safeGain = if (gain.isFinite()) gain.coerceAtLeast(0f) else 0f
        if (safeGain <= 0f) return

        synchronized(sfxLock) {
            sfxQueue.addLast(QueuedSfx(samples = samples, gain = safeGain))
        }
    }

    fun clearSfx() {
        synchronized(sfxLock) {
            sfxQueue.clear()
        }
    }

    /**
     * Mixes [mic], [internal], and any queued SFX into [out] according to [mode] and [includeSfx].
     * Returns normalized mic RMS in `0f..1f` for driving the Voice-Reactive Camera Ring.
     */
    fun mixFrame(
        mic: ShortArray?,
        internal: ShortArray?,
        out: ShortArray,
        mode: AudioMode,
        includeSfx: Boolean
    ): Float {
        val micRms = computeNormalizedRms(mic)
        val frameSize = out.size
        if (frameSize == 0) {
            return micRms
        }

        val useMic = mode == AudioMode.MIC_ONLY ||
            mode == AudioMode.MIC_SFX ||
            mode == AudioMode.MIC_INTERNAL_SFX
        val useInternal = mode == AudioMode.INTERNAL_ONLY ||
            mode == AudioMode.MIC_INTERNAL_SFX
        val useSfx = includeSfx && (
            mode == AudioMode.MIC_SFX ||
                mode == AudioMode.MIC_INTERNAL_SFX
            )

        val sfxAccum = drainSfxFrame(frameSize, collect = useSfx)

        for (i in 0 until frameSize) {
            var sum = 0
            if (useMic && mic != null && i < mic.size) {
                sum += mic[i].toInt()
            }
            if (useInternal && internal != null && i < internal.size) {
                sum += internal[i].toInt()
            }
            if (useSfx && sfxAccum != null) {
                sum += sfxAccum[i]
            }
            out[i] = sum
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }

        return micRms
    }

    private fun drainSfxFrame(frameSize: Int, collect: Boolean): IntArray? {
        synchronized(sfxLock) {
            if (sfxQueue.isEmpty()) return null

            var accum: IntArray? = null
            if (collect) {
                if (sfxScratch.size < frameSize) {
                    sfxScratch = IntArray(frameSize)
                } else {
                    sfxScratch.fill(0, 0, frameSize)
                }
                accum = sfxScratch
            }

            val iterator = sfxQueue.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val remaining = entry.samples.size - entry.offset
                val count = minOf(frameSize, remaining)
                if (collect && accum != null) {
                    val start = entry.offset
                    val gain = entry.gain
                    val samples = entry.samples
                    for (i in 0 until count) {
                        accum[i] += (samples[start + i] * gain).roundToInt()
                    }
                }
                entry.offset += count
                if (entry.offset >= entry.samples.size) {
                    iterator.remove()
                }
            }

            return accum
        }
    }

    private fun computeNormalizedRms(samples: ShortArray?): Float {
        if (samples == null || samples.isEmpty()) return 0f
        var sumSquares = 0.0
        for (sample in samples) {
            val s = sample.toDouble()
            sumSquares += s * s
        }
        val rms = sqrt(sumSquares / samples.size)
        return (rms / 32768.0).toFloat().coerceIn(0f, 1f)
    }
}
