package com.presentercast.recording

import com.presentercast.settings.AppSettings
import com.presentercast.settings.BitratePreset
import com.presentercast.settings.OrientationMode
import com.presentercast.settings.VideoResolution
import kotlin.math.roundToInt

data class ResolvedVideoSpec(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Int
)

object RecordingConfig {

    /**
     * Resolves an H.264-compatible capture specification locked to the configured orientation,
     * capped at the display's shorter edge to avoid upscaling, and aligned down to even pixel dimensions.
     */
    fun resolve(settings: AppSettings, displayWidth: Int, displayHeight: Int): ResolvedVideoSpec {
        val clampedSettings = settings.clamped()
        val safeW = displayWidth.coerceAtLeast(2)
        val safeH = displayHeight.coerceAtLeast(2)

        val shortDisplay = minOf(safeW, safeH)
        val longDisplay = maxOf(safeW, safeH)

        val targetShort = when (clampedSettings.videoResolution) {
            VideoResolution.P720 -> 720
            VideoResolution.P1080 -> 1080
        }

        val resolvedShort = minOf(shortDisplay, targetShort)
        val scaledLong = (resolvedShort.toDouble() * longDisplay.toDouble() / shortDisplay.toDouble()).roundToInt()

        val evenShort = (resolvedShort and 1.inv()).coerceAtLeast(2)
        val evenLong = (scaledLong and 1.inv()).coerceAtLeast(2)

        val (width, height) = when (clampedSettings.orientationMode) {
            OrientationMode.LOCK_CURRENT -> {
                if (safeW > safeH) evenLong to evenShort else evenShort to evenLong
            }
            OrientationMode.FORCE_PORTRAIT -> evenShort to evenLong
            OrientationMode.FORCE_LANDSCAPE -> evenLong to evenShort
        }

        val baseBitrateBps = when (clampedSettings.videoResolution) {
            VideoResolution.P720 -> when (clampedSettings.bitratePreset) {
                BitratePreset.LIGHT -> 3_000_000
                BitratePreset.BALANCED -> 5_000_000
                BitratePreset.CRISP -> 8_000_000
            }
            VideoResolution.P1080 -> when (clampedSettings.bitratePreset) {
                BitratePreset.LIGHT -> 5_000_000
                BitratePreset.BALANCED -> 8_000_000
                BitratePreset.CRISP -> 12_000_000
            }
        }

        val fps = clampedSettings.videoFps
        val bitrateBps = if (fps >= 60) {
            baseBitrateBps + baseBitrateBps / 4
        } else {
            baseBitrateBps
        }

        return ResolvedVideoSpec(
            width = width,
            height = height,
            fps = fps,
            bitrateBps = bitrateBps
        )
    }
}
