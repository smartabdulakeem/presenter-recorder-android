package com.presentercast.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {
    private val testJson = Json { ignoreUnknownKeys = true }

    @Test
    fun defaultsMatchApprovedSpec() {
        val s = AppSettings()
        // Section 1: Arrows & Gestures
        assertEquals(2.0f, s.fadeHoldSeconds, 0.001f)
        assertEquals(TrailFeel.SILKY, s.trailFeel)
        assertTrue(s.smartAutoGestureEnabled)
        assertTrue(s.autoAttachArrowToSmartCircle)
        assertFalse(s.pinModeEnabled)
        assertEquals(0xFFFF3B30.toInt(), s.defaultStrokeColorArgb)
        assertEquals(4.0f, s.defaultStrokeWidthDp, 0.001f)
        assertTrue(s.gestureSnapSfxEnabled)

        // Section 2: Pop-Up Writer & Decks
        assertTrue(s.autoPauseWhileTyping)
        assertFalse(s.autoPauseOnMenu)
        assertEquals(5.0f, s.calloutHoldSeconds, 0.001f)
        assertFalse(s.calloutManualDismiss)
        assertEquals(CardTheme.DARK_GLASS, s.defaultCardTheme)
        assertEquals(CardPosition.BOTTOM, s.defaultCardPosition)
        assertEquals(SfxStyle.CRISP_POP, s.popSfxStyle)
        assertEquals(0.8f, s.popSfxVolume, 0.001f)

        // Section 3: Camera & Background
        assertTrue(s.useFrontCamera)
        assertTrue(s.cameraMirror)
        assertEquals(CameraShape.CIRCLE, s.cameraShape)
        assertEquals(CameraSizePreset.MEDIUM, s.cameraSizePreset)
        assertEquals(CameraRingStyle.GRADIENT_GLOW, s.cameraRingStyle)
        assertEquals(0xFF00D4FF.toInt(), s.cameraRingColorArgb)
        assertEquals(3.0f, s.cameraRingWidthDp, 0.001f)
        assertFalse(s.presenterLabelEnabled)
        assertEquals("", s.presenterLabel)
        assertEquals(BackgroundMode.ORIGINAL, s.cameraBackgroundMode)
        assertEquals(0xFF1A1A2E.toInt(), s.cameraSolidBgColorArgb)
        assertEquals(CameraResolution.P480, s.cameraResolution)
        assertEquals(30, s.cameraFpsCap)

        // Section 4: Recording & Overlay
        assertEquals(OrientationMode.LOCK_CURRENT, s.orientationMode)
        assertEquals(VideoResolution.P1080, s.videoResolution)
        assertEquals(30, s.videoFps)
        assertEquals(BitratePreset.BALANCED, s.bitratePreset)
        assertEquals(AudioMode.MIC_INTERNAL_SFX, s.audioMode)
        assertTrue(s.includeAppSfxInRecording)
        assertEquals(0.65f, s.edgePillOpacity, 0.001f)
        assertEquals(EdgeSide.RIGHT, s.edgePillSide)
        assertEquals(3, s.countdownSeconds)

        // v1.1 defaults
        assertEquals(ArabicFontStyle.AMIRI_QURAN, s.arabicFontStyle)
        assertEquals(CalloutAnimation.POP, s.defaultCalloutAnimation)
        assertFalse(s.calloutLoopAnimation)
        assertEquals(CameraLayoutMode.BUBBLE, s.cameraLayoutMode)
        assertEquals(0.45f, s.cameraSplitFraction, 0.001f)
        assertEquals(0, s.termsAcceptedVersion)
        assertFalse(s.appLockEnabled)
        assertEquals("", s.proLicenseKey)
    }

    @Test
    fun v1JsonWithoutV11KeysDecodesWithV11Defaults() {
        val v1Json = """
            {
              "fadeHoldSeconds": 3.0,
              "trailFeel": "SUBTLE",
              "defaultCardTheme": "LIGHT_CARD",
              "presenterLabel": "Ustadha Nadia"
            }
        """.trimIndent()
        val decoded = testJson.decodeFromString<AppSettings>(v1Json).clamped()
        assertEquals(3.0f, decoded.fadeHoldSeconds, 0.001f)
        assertEquals(TrailFeel.SUBTLE, decoded.trailFeel)
        assertEquals(CardTheme.LIGHT_CARD, decoded.defaultCardTheme)
        assertEquals("Ustadha Nadia", decoded.presenterLabel)
        assertEquals(ArabicFontStyle.AMIRI_QURAN, decoded.arabicFontStyle)
        assertEquals(CalloutAnimation.POP, decoded.defaultCalloutAnimation)
        assertFalse(decoded.calloutLoopAnimation)
        assertEquals(CameraLayoutMode.BUBBLE, decoded.cameraLayoutMode)
        assertEquals(0.45f, decoded.cameraSplitFraction, 0.001f)
        assertEquals(0, decoded.termsAcceptedVersion)
        assertFalse(decoded.appLockEnabled)
        assertEquals("", decoded.proLicenseKey)
    }

    @Test
    fun clampedEnforcesSpecBounds() {
        val highAndLow = AppSettings(
            fadeHoldSeconds = 99f,
            calloutHoldSeconds = 0.2f,
            edgePillOpacity = 0.05f,
            cameraFpsCap = 120,
            videoFps = 15,
            countdownSeconds = 9,
            cameraSplitFraction = 0.05f,
            termsAcceptedVersion = -3
        ).clamped()
        assertEquals(10.0f, highAndLow.fadeHoldSeconds, 0.001f)
        assertEquals(2.0f, highAndLow.calloutHoldSeconds, 0.001f)
        assertEquals(0.2f, highAndLow.edgePillOpacity, 0.001f)
        assertEquals(30, highAndLow.cameraFpsCap)
        assertEquals(30, highAndLow.videoFps)
        assertEquals(5, highAndLow.countdownSeconds)
        assertEquals(0.30f, highAndLow.cameraSplitFraction, 0.001f)
        assertEquals(0, highAndLow.termsAcceptedVersion)

        val oppositeBounds = AppSettings(
            fadeHoldSeconds = 0.1f,
            calloutHoldSeconds = 25.0f,
            edgePillOpacity = 2.5f,
            cameraFpsCap = 10,
            videoFps = 90,
            countdownSeconds = -2,
            cameraSplitFraction = 0.95f,
            termsAcceptedVersion = 2
        ).clamped()
        assertEquals(1.0f, oppositeBounds.fadeHoldSeconds, 0.001f)
        assertEquals(10.0f, oppositeBounds.calloutHoldSeconds, 0.001f)
        assertEquals(1.0f, oppositeBounds.edgePillOpacity, 0.001f)
        assertEquals(24, oppositeBounds.cameraFpsCap)
        assertEquals(60, oppositeBounds.videoFps)
        assertEquals(0, oppositeBounds.countdownSeconds)
        assertEquals(0.65f, oppositeBounds.cameraSplitFraction, 0.001f)
        assertEquals(2, oppositeBounds.termsAcceptedVersion)

        val nonFinite = AppSettings(
            fadeHoldSeconds = Float.NaN,
            calloutHoldSeconds = Float.POSITIVE_INFINITY,
            edgePillOpacity = Float.NEGATIVE_INFINITY,
            cameraSplitFraction = Float.NaN
        ).clamped()
        assertEquals(2.0f, nonFinite.fadeHoldSeconds, 0.001f)
        assertEquals(5.0f, nonFinite.calloutHoldSeconds, 0.001f)
        assertEquals(0.65f, nonFinite.edgePillOpacity, 0.001f)
        assertEquals(0.45f, nonFinite.cameraSplitFraction, 0.001f)
    }

    @Test
    fun repositoryPersistsAndReloadsUpdatedSettings() = runTest {
        val tmp = File.createTempFile("settings", ".preferences_pb").apply { delete() }
        try {
            val writeJob = Job()
            val writeRepo = SettingsRepository.createForFile(tmp, backgroundScope + writeJob)
            writeRepo.update {
                it.copy(
                    fadeHoldSeconds = 4.5f,
                    cameraShape = CameraShape.BOX,
                    presenterLabel = "Dr. Ali",
                    edgePillOpacity = 5.0f
                )
            }
            val loaded = writeRepo.settings.first()
            assertEquals(4.5f, loaded.fadeHoldSeconds, 0.001f)
            assertEquals(CameraShape.BOX, loaded.cameraShape)
            assertEquals("Dr. Ali", loaded.presenterLabel)
            assertEquals(1.0f, loaded.edgePillOpacity, 0.001f)
            writeJob.cancelAndJoin()

            val reloadRepo = SettingsRepository.createForFile(tmp, backgroundScope)
            val reloaded = reloadRepo.settings.first()
            assertEquals(4.5f, reloaded.fadeHoldSeconds, 0.001f)
            assertEquals(CameraShape.BOX, reloaded.cameraShape)
            assertEquals("Dr. Ali", reloaded.presenterLabel)
            assertEquals(1.0f, reloaded.edgePillOpacity, 0.001f)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun corruptJsonFallsBackCleanlyToDefaults() = runTest {
        val tmp = File.createTempFile("settings_corrupt", ".preferences_pb").apply { delete() }
        try {
            val store = PreferenceDataStoreFactory.create(
                scope = backgroundScope,
                produceFile = { tmp }
            )
            store.edit { prefs ->
                prefs[stringPreferencesKey("app_settings_json")] = "{not-valid-json"
            }
            val repo = SettingsRepository(store)
            assertEquals(AppSettings(), repo.settings.first())
        } finally {
            tmp.delete()
        }
    }
}
