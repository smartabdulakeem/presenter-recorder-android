package com.presentercast.audio

import com.presentercast.settings.SfxStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure-Kotlin 48kHz mono Int16 PCM sound-effect synthesizer with zero external audio assets.
 */
object SfxSynthesizer {

    const val SAMPLE_RATE = 48_000

    private const val CRISP_POP_MS = 70
    private const val SOFT_POP_MS = 90
    private const val WHOOSH_MS = 140
    private const val WHOOSH_SEED = 0x57484F53L

    fun synthesize(style: SfxStyle): ShortArray = when (style) {
        SfxStyle.CRISP_POP -> synthesizePop(
            durationMs = CRISP_POP_MS,
            startHz = 380.0,
            endHz = 920.0,
            attackMs = 4.0,
            decayRate = 5.5,
            amplitude = 0.72
        )

        SfxStyle.SOFT_POP -> synthesizePop(
            durationMs = SOFT_POP_MS,
            startHz = 260.0,
            endHz = 520.0,
            attackMs = 10.0,
            decayRate = 4.0,
            amplitude = 0.56
        )

        SfxStyle.WHOOSH -> synthesizeWhoosh(
            durationMs = WHOOSH_MS,
            amplitude = 0.65
        )

        SfxStyle.OFF -> ShortArray(0)
    }

    private fun synthesizePop(
        durationMs: Int,
        startHz: Double,
        endHz: Double,
        attackMs: Double,
        decayRate: Double,
        amplitude: Double
    ): ShortArray {
        val totalSamples = (SAMPLE_RATE * durationMs) / 1000
        val attackSamples = (SAMPLE_RATE * attackMs / 1000.0).coerceAtLeast(1.0)
        val out = ShortArray(totalSamples)

        var phase = 0.0
        val twoPi = 2.0 * PI
        val maxSample = Short.MAX_VALUE.toDouble()

        for (i in 0 until totalSamples) {
            val progress = i.toDouble() / (totalSamples - 1).coerceAtLeast(1)
            val freq = startHz + (endHz - startHz) * progress
            phase += twoPi * freq / SAMPLE_RATE

            val attackEnv = (i / attackSamples).coerceAtMost(1.0)
            val decayEnv = exp(-decayRate * progress)
            // Smooth end taper over the last 10% so the tail returns cleanly to zero.
            val endTaper = if (progress > 0.9) {
                0.5 * (1.0 + cos(PI * (progress - 0.9) / 0.1))
            } else {
                1.0
            }

            val sample = sin(phase) * attackEnv * decayEnv * endTaper * amplitude * maxSample
            out[i] = sample.roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }

        return out
    }

    private fun synthesizeWhoosh(durationMs: Int, amplitude: Double): ShortArray {
        val totalSamples = (SAMPLE_RATE * durationMs) / 1000
        val out = ShortArray(totalSamples)
        val rng = Random(WHOOSH_SEED)
        val maxSample = Short.MAX_VALUE.toDouble()

        var lowPass = 0.0
        for (i in 0 until totalSamples) {
            val progress = i.toDouble() / (totalSamples - 1).coerceAtLeast(1)
            // Bell envelope that starts and ends at exact zero.
            val bell = sin(PI * progress).pow(1.4)
            // Sweep low-pass cutoff gently through the swell for an airy whoosh character.
            val alpha = 0.06 + 0.18 * bell
            val whiteNoise = rng.nextDouble(-1.0, 1.0)
            lowPass += alpha * (whiteNoise - lowPass)

            // Normalize filtered noise gain before applying the bell envelope.
            val sample = (lowPass * 2.2) * bell * amplitude * maxSample
            out[i] = sample.roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }

        return out
    }
}
