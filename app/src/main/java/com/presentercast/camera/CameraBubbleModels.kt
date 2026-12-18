package com.presentercast.camera

import com.presentercast.security.ProLicenseManager
import com.presentercast.settings.AppSettings
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.CameraLayoutMode
import com.presentercast.settings.CameraResolution
import com.presentercast.settings.CameraRingStyle
import com.presentercast.settings.CameraShape
import com.presentercast.settings.CameraSizePreset

/**
 * Immutable presentation and camera configuration state for the floating camera bubble overlay.
 */
data class CameraBubbleState(
    val shape: CameraShape,
    val sizePreset: CameraSizePreset,
    val customScale: Float = 1f,
    val ringStyle: CameraRingStyle,
    val ringColorArgb: Int,
    val ringWidthDp: Float,
    val presenterLabelEnabled: Boolean,
    val presenterLabel: String,
    val backgroundMode: BackgroundMode,
    val solidBgColorArgb: Int,
    val useFrontCamera: Boolean,
    val mirror: Boolean,
    val zoomRatio: Float = 1f,
    val exposureCompensation: Int = 0,
    val resolution: CameraResolution,
    val fpsCap: Int,
    val layoutMode: CameraLayoutMode = CameraLayoutMode.BUBBLE,
    val splitFraction: Float = CameraLayoutGeometry.DEFAULT_SPLIT_FRACTION,
    val reactionLayoutUnlocked: Boolean = false
) {
    companion object {
        const val MIN_CUSTOM_SCALE = 0.6f
        const val MAX_CUSTOM_SCALE = 1.8f

        fun fromSettings(settings: AppSettings): CameraBubbleState {
            val clamped = settings.clamped()
            val entitlements = ProLicenseManager.resolveEntitlements(clamped)
            return CameraBubbleState(
                shape = clamped.cameraShape,
                sizePreset = clamped.cameraSizePreset,
                customScale = 1f,
                ringStyle = clamped.cameraRingStyle,
                ringColorArgb = clamped.cameraRingColorArgb,
                ringWidthDp = clamped.cameraRingWidthDp,
                presenterLabelEnabled = clamped.presenterLabelEnabled,
                presenterLabel = clamped.presenterLabel,
                backgroundMode = clamped.cameraBackgroundMode,
                solidBgColorArgb = clamped.cameraSolidBgColorArgb,
                useFrontCamera = clamped.useFrontCamera,
                mirror = clamped.cameraMirror,
                zoomRatio = 1f,
                exposureCompensation = 0,
                resolution = clamped.cameraResolution,
                fpsCap = clamped.cameraFpsCap,
                layoutMode = clamped.cameraLayoutMode,
                splitFraction = CameraLayoutGeometry.clampSplitFraction(clamped.cameraSplitFraction),
                reactionLayoutUnlocked = entitlements.canUseReactionCamera
            )
        }
    }
}
