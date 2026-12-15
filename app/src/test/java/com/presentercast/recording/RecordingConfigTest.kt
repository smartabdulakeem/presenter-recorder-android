package com.presentercast.recording

import com.presentercast.settings.AppSettings
import com.presentercast.settings.BitratePreset
import com.presentercast.settings.OrientationMode
import com.presentercast.settings.VideoResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingConfigTest {

    @Test
    fun locksPortraitOrLandscapeWithEvenH264Dimensions() {
        val portraitCurrent = RecordingConfig.resolve(
            settings = AppSettings(
                videoResolution = VideoResolution.P720,
                orientationMode = OrientationMode.LOCK_CURRENT
            ),
            displayWidth = 1080,
            displayHeight = 2400
        )
        assertEquals(720, portraitCurrent.width)
        assertEquals(1600, portraitCurrent.height)
        assertEquals(0, portraitCurrent.width % 2)
        assertEquals(0, portraitCurrent.height % 2)

        val forcedLandscape = RecordingConfig.resolve(
            settings = AppSettings(
                videoResolution = VideoResolution.P720,
                orientationMode = OrientationMode.FORCE_LANDSCAPE
            ),
            displayWidth = 1080,
            displayHeight = 2400
        )
        assertEquals(1600, forcedLandscape.width)
        assertEquals(720, forcedLandscape.height)
        assertEquals(0, forcedLandscape.width % 2)
        assertEquals(0, forcedLandscape.height % 2)

        val forcedPortrait = RecordingConfig.resolve(
            settings = AppSettings(
                videoResolution = VideoResolution.P720,
                orientationMode = OrientationMode.FORCE_PORTRAIT
            ),
            displayWidth = 2400,
            displayHeight = 1080
        )
        assertEquals(720, forcedPortrait.width)
        assertEquals(1600, forcedPortrait.height)
        assertEquals(0, forcedPortrait.width % 2)
        assertEquals(0, forcedPortrait.height % 2)

        val landscapeCurrent = RecordingConfig.resolve(
            settings = AppSettings(
                videoResolution = VideoResolution.P720,
                orientationMode = OrientationMode.LOCK_CURRENT
            ),
            displayWidth = 2400,
            displayHeight = 1080
        )
        assertEquals(1600, landscapeCurrent.width)
        assertEquals(720, landscapeCurrent.height)
    }

    @Test
    fun oddDisplayAspectRoundsDownToEvenDimensions() {
        val spec720 = RecordingConfig.resolve(
            settings = AppSettings(
                videoResolution = VideoResolution.P720,
                orientationMode = OrientationMode.LOCK_CURRENT
            ),
            displayWidth = 1081,
            displayHeight = 2341
        )
        assertTrue(spec720.width > 0)
        assertTrue(spec720.height > 0)
        assertEquals(0, spec720.width % 2)
        assertEquals(0, spec720.height % 2)
        assertTrue(spec720.height > spec720.width)

        val spec1080 = RecordingConfig.resolve(
            settings = AppSettings(
                videoResolution = VideoResolution.P1080,
                orientationMode = OrientationMode.LOCK_CURRENT
            ),
            displayWidth = 1081,
            displayHeight = 2341
        )
        assertTrue(spec1080.width > 0)
        assertTrue(spec1080.height > 0)
        assertEquals(0, spec1080.width % 2)
        assertEquals(0, spec1080.height % 2)
        assertTrue(spec1080.width <= 1080)

        val smallOdd = RecordingConfig.resolve(
            settings = AppSettings(
                videoResolution = VideoResolution.P1080,
                orientationMode = OrientationMode.LOCK_CURRENT
            ),
            displayWidth = 479,
            displayHeight = 853
        )
        assertEquals(478, smallOdd.width)
        assertTrue(smallOdd.height > 0)
        assertEquals(0, smallOdd.height % 2)
    }

    @Test
    fun bitratePresetsMapAppropriatelyFor720pAnd1080p() {
        for (fps in listOf(30, 60)) {
            val light720 = RecordingConfig.resolve(
                AppSettings(videoResolution = VideoResolution.P720, bitratePreset = BitratePreset.LIGHT, videoFps = fps),
                1080,
                2400
            )
            val balanced720 = RecordingConfig.resolve(
                AppSettings(videoResolution = VideoResolution.P720, bitratePreset = BitratePreset.BALANCED, videoFps = fps),
                1080,
                2400
            )
            val crisp720 = RecordingConfig.resolve(
                AppSettings(videoResolution = VideoResolution.P720, bitratePreset = BitratePreset.CRISP, videoFps = fps),
                1080,
                2400
            )

            assertTrue(light720.bitrateBps < balanced720.bitrateBps)
            assertTrue(balanced720.bitrateBps < crisp720.bitrateBps)

            val light1080 = RecordingConfig.resolve(
                AppSettings(videoResolution = VideoResolution.P1080, bitratePreset = BitratePreset.LIGHT, videoFps = fps),
                1080,
                2400
            )
            val balanced1080 = RecordingConfig.resolve(
                AppSettings(videoResolution = VideoResolution.P1080, bitratePreset = BitratePreset.BALANCED, videoFps = fps),
                1080,
                2400
            )
            val crisp1080 = RecordingConfig.resolve(
                AppSettings(videoResolution = VideoResolution.P1080, bitratePreset = BitratePreset.CRISP, videoFps = fps),
                1080,
                2400
            )

            assertTrue(light1080.bitrateBps < balanced1080.bitrateBps)
            assertTrue(balanced1080.bitrateBps < crisp1080.bitrateBps)

            assertTrue(light1080.bitrateBps >= light720.bitrateBps)
            assertTrue(balanced1080.bitrateBps >= balanced720.bitrateBps)
            assertTrue(crisp1080.bitrateBps >= crisp720.bitrateBps)
            assertEquals(fps, balanced1080.fps)
        }

        val fps30 = RecordingConfig.resolve(
            AppSettings(videoResolution = VideoResolution.P1080, bitratePreset = BitratePreset.BALANCED, videoFps = 30),
            1080,
            2400
        )
        val fps60 = RecordingConfig.resolve(
            AppSettings(videoResolution = VideoResolution.P1080, bitratePreset = BitratePreset.BALANCED, videoFps = 60),
            1080,
            2400
        )
        assertEquals(8_000_000, fps30.bitrateBps)
        assertEquals(10_000_000, fps60.bitrateBps)
    }
}
