package com.presentercast.settings

import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable
enum class TrailFeel { OFF, SUBTLE, SILKY }

@Serializable
enum class CardTheme { DARK_GLASS, LIGHT_CARD, ACCENT_PILL, TAJWEED_GOLD }

@Serializable
enum class ArabicFontStyle { AMIRI_QURAN, AMIRI_BOLD, SCHEHERAZADE_NEW, SYSTEM_DEFAULT }

@Serializable
enum class CalloutAnimation {
    POP,
    TYPEWRITER,
    WORD_SPOTLIGHT,
    PULSE_LOOP,
    FLOAT_BOUNCE,
    KINETIC_DROP,
    FOCUS_PART
}

@Serializable
enum class CameraLayoutMode { BUBBLE, HALF_TOP, HALF_BOTTOM, CORNER_LARGE }

@Serializable
enum class CardPosition { TOP, CENTER, BOTTOM }

@Serializable
enum class SfxStyle { CRISP_POP, SOFT_POP, WHOOSH, OFF }

@Serializable
enum class CameraShape { CIRCLE, BOX, PORTRAIT_CAPSULE, BORDERLESS_CUTOUT }

@Serializable
enum class CameraSizePreset { SMALL, MEDIUM, LARGE }

@Serializable
enum class CameraRingStyle { NONE, SOLID, GRADIENT_GLOW, VOICE_REACTIVE }

@Serializable
enum class BackgroundMode { ORIGINAL, CUTOUT, SOLID_COLOR, BLUR }

@Serializable
enum class CameraResolution { P480, P720 }

@Serializable
enum class OrientationMode { LOCK_CURRENT, FORCE_PORTRAIT, FORCE_LANDSCAPE }

@Serializable
enum class VideoResolution { P720, P1080 }

@Serializable
enum class BitratePreset { LIGHT, BALANCED, CRISP }

@Serializable
enum class AudioMode { MIC_INTERNAL_SFX, MIC_SFX, MIC_ONLY, INTERNAL_ONLY, MUTE }

@Serializable
enum class EdgeSide { LEFT, RIGHT }

/**
 * Complete PresenterCast settings model covering all 4 configuration groups
 * from Design Spec Section 5.6.
 */
@Serializable
data class AppSettings(
    // 1. Arrows & Gestures
    val fadeHoldSeconds: Float = 2.0f,
    val trailFeel: TrailFeel = TrailFeel.SILKY,
    val smartAutoGestureEnabled: Boolean = true,
    val autoAttachArrowToSmartCircle: Boolean = true,
    val pinModeEnabled: Boolean = false,
    val defaultStrokeColorArgb: Int = 0xFFFF3B30.toInt(),
    val defaultStrokeWidthDp: Float = 4.0f,
    val gestureSnapSfxEnabled: Boolean = true,

    // 2. Pop-Up Writer & Decks
    val autoPauseWhileTyping: Boolean = true,
    val autoPauseOnMenu: Boolean = false,
    val calloutHoldSeconds: Float = 5.0f,
    val calloutManualDismiss: Boolean = false,
    val defaultCardTheme: CardTheme = CardTheme.DARK_GLASS,
    val defaultCardPosition: CardPosition = CardPosition.BOTTOM,
    val popSfxStyle: SfxStyle = SfxStyle.CRISP_POP,
    val popSfxVolume: Float = 0.8f,

    // 3. Camera & Background
    val useFrontCamera: Boolean = true,
    val cameraMirror: Boolean = true,
    val cameraShape: CameraShape = CameraShape.CIRCLE,
    val cameraSizePreset: CameraSizePreset = CameraSizePreset.MEDIUM,
    val cameraRingStyle: CameraRingStyle = CameraRingStyle.GRADIENT_GLOW,
    val cameraRingColorArgb: Int = 0xFF00D4FF.toInt(),
    val cameraRingWidthDp: Float = 3.0f,
    val presenterLabelEnabled: Boolean = false,
    val presenterLabel: String = "",
    val cameraBackgroundMode: BackgroundMode = BackgroundMode.ORIGINAL,
    val cameraSolidBgColorArgb: Int = 0xFF1A1A2E.toInt(),
    val cameraResolution: CameraResolution = CameraResolution.P480,
    val cameraFpsCap: Int = 30,

    // 4. Recording & Overlay
    val orientationMode: OrientationMode = OrientationMode.LOCK_CURRENT,
    val videoResolution: VideoResolution = VideoResolution.P1080,
    val videoFps: Int = 30,
    val bitratePreset: BitratePreset = BitratePreset.BALANCED,
    val audioMode: AudioMode = AudioMode.MIC_INTERNAL_SFX,
    val includeAppSfxInRecording: Boolean = true,
    val edgePillOpacity: Float = 0.65f,
    val edgePillSide: EdgeSide = EdgeSide.RIGHT,
    val countdownSeconds: Int = 3,

    // 5. SmartCast v1.1 Styling, Animations, Camera Split, Security & Pro
    val arabicFontStyle: ArabicFontStyle = ArabicFontStyle.AMIRI_QURAN,
    val defaultCalloutAnimation: CalloutAnimation = CalloutAnimation.POP,
    val calloutLoopAnimation: Boolean = false,
    val cameraLayoutMode: CameraLayoutMode = CameraLayoutMode.BUBBLE,
    val cameraSplitFraction: Float = 0.45f,
    val termsAcceptedVersion: Int = 0,
    val appLockEnabled: Boolean = false,
    val proLicenseKey: String = "",
    val firstLaunchEpochMs: Long = 0L,
    val cachedCloudLicenseKey: String = "",
    val cachedCloudExpiresAtEpochMs: Long = 0L
) {
    /**
     * Clears any active Pro license (offline or Smart System cloud) and reverts Pro-only
     * persisted preferences back to Free defaults so UI state stays synchronized.
     */
    fun resetProOnlyFields(): AppSettings = copy(
        proLicenseKey = "",
        cachedCloudLicenseKey = "",
        cachedCloudExpiresAtEpochMs = 0L,
        appLockEnabled = false,
        cameraLayoutMode = CameraLayoutMode.BUBBLE,
        cameraBackgroundMode = BackgroundMode.ORIGINAL,
        defaultCardTheme = if (defaultCardTheme == CardTheme.TAJWEED_GOLD) {
            CardTheme.DARK_GLASS
        } else {
            defaultCardTheme
        },
        defaultCalloutAnimation = CalloutAnimation.POP,
        calloutLoopAnimation = false
    )

    /**
     * Returns a copy whose numeric and discrete fields are clamped or snapped to valid spec bounds.
     */
    fun clamped(): AppSettings = copy(
        fadeHoldSeconds = fadeHoldSeconds.clampFinite(1.0f, 10.0f, 2.0f),
        defaultStrokeWidthDp = defaultStrokeWidthDp.clampFinite(1.0f, 24.0f, 4.0f),
        calloutHoldSeconds = calloutHoldSeconds.clampFinite(2.0f, 10.0f, 5.0f),
        popSfxVolume = popSfxVolume.clampFinite(0.0f, 1.0f, 0.8f),
        cameraRingWidthDp = cameraRingWidthDp.clampFinite(0.5f, 16.0f, 3.0f),
        cameraFpsCap = snapToNearest(cameraFpsCap, ALLOWED_CAMERA_FPS),
        videoFps = snapToNearest(videoFps, ALLOWED_VIDEO_FPS),
        edgePillOpacity = edgePillOpacity.clampFinite(0.2f, 1.0f, 0.65f),
        countdownSeconds = snapToNearest(countdownSeconds, ALLOWED_COUNTDOWN_SECONDS),
        cameraSplitFraction = cameraSplitFraction.clampFinite(0.30f, 0.65f, 0.45f),
        termsAcceptedVersion = termsAcceptedVersion.coerceAtLeast(0),
        firstLaunchEpochMs = firstLaunchEpochMs.coerceAtLeast(0L),
        cachedCloudExpiresAtEpochMs = cachedCloudExpiresAtEpochMs.coerceAtLeast(0L)
    )

    companion object {
        private val ALLOWED_CAMERA_FPS = listOf(24, 30)
        private val ALLOWED_VIDEO_FPS = listOf(30, 60)
        private val ALLOWED_COUNTDOWN_SECONDS = listOf(0, 3, 5)

        private fun Float.clampFinite(min: Float, max: Float, fallback: Float): Float =
            if (isFinite()) coerceIn(min, max) else fallback

        private fun snapToNearest(value: Int, allowed: List<Int>): Int =
            allowed.minBy { abs(it - value) }
    }
}
