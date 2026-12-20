package com.presentercast.overlay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Lightweight transparent trampoline Activity launched when the user taps `Cam: Off` in the
 * floating Quick Bar without having granted `CAMERA` yet. Immediately prompts Android's runtime
 * dialog over the current app and tells [PresenterOverlayService] to enable the camera bubble.
 */
class CameraPermissionActivity : ComponentActivity() {

    private var launched = false

    private val requestCameraLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runCatching {
                ContextCompat.startForegroundService(
                    this,
                    PresenterOverlayService.enableCameraIntent(this)
                )
            }
        } else {
            Toast.makeText(
                this,
                "Camera permission denied — enable it in SmartCast Home or App Info",
                Toast.LENGTH_SHORT
            ).show()
        }
        finishNoAnim()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launched = savedInstanceState?.getBoolean(KEY_LAUNCHED, false) ?: false

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                ContextCompat.startForegroundService(
                    this,
                    PresenterOverlayService.enableCameraIntent(this)
                )
            }
            finishNoAnim()
            return
        }

        if (!launched) {
            launched = true
            requestCameraLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_LAUNCHED, launched)
    }

    private fun finishNoAnim() {
        finishAndRemoveTask()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        private const val KEY_LAUNCHED = "camera_perm_launched"

        fun createIntent(context: Context): Intent =
            Intent(context, CameraPermissionActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
    }
}
