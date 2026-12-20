package com.presentercast.recording

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Transparent no-animation trampoline Activity that requests Android's single-use
 * [android.media.projection.MediaProjection] consent token and forwards it directly to
 * [RecordingService], finishing immediately without disturbing the active foreground app.
 */
class ProjectionConsentActivity : ComponentActivity() {

    private var launchedConsent = false

    private val consentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = RecordingService.startTakeIntent(
                context = this,
                resultCode = result.resultCode,
                data = data
            )
            ContextCompat.startForegroundService(this, serviceIntent)
        }
        finishWithoutAnimation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableTransitionAnimation(isOpen = true)

        launchedConsent = savedInstanceState?.getBoolean(KEY_LAUNCHED_CONSENT) ?: false
        if (RecordingService.state.value != RecordingState.IDLE) {
            finishWithoutAnimation()
            return
        }

        if (!launchedConsent) {
            launchedConsent = true
            val projectionManager = getSystemService(MediaProjectionManager::class.java)
            if (projectionManager == null) {
                finishWithoutAnimation()
                return
            }
            try {
                consentLauncher.launch(projectionManager.createScreenCaptureIntent())
            } catch (_: Throwable) {
                finishWithoutAnimation()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_LAUNCHED_CONSENT, launchedConsent)
    }

    private fun finishWithoutAnimation() {
        finishAndRemoveTask()
        disableTransitionAnimation(isOpen = false)
    }

    private fun disableTransitionAnimation(isOpen: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (isOpen) OVERRIDE_TRANSITION_OPEN else OVERRIDE_TRANSITION_CLOSE
            overrideActivityTransition(type, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        private const val KEY_LAUNCHED_CONSENT = "launched_consent"

        fun createIntent(context: Context): Intent =
            Intent(context, ProjectionConsentActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
    }
}
