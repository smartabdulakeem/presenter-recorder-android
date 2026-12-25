package com.presentercast.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.presentercast.PresenterCastApp
import com.presentercast.R
import com.presentercast.overlay.PresenterOverlayService
import com.presentercast.pccam.PcCameraActivity
import com.presentercast.recording.RecordingService
import com.presentercast.security.ApkIntegrityChecker
import com.presentercast.security.CloudLicenseResult
import com.presentercast.security.LegalPolicyContent
import com.presentercast.security.LicenseVerificationResult
import com.presentercast.security.ProLicenseManager
import com.presentercast.security.SmartSystemLicenseClient
import com.presentercast.settings.AppSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class MainTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME(R.string.nav_home, Icons.Rounded.Home, Icons.Outlined.Home),
    DECKS(R.string.nav_decks, Icons.Rounded.Layers, Icons.Outlined.Layers),
    SETTINGS(R.string.nav_settings, Icons.Rounded.Tune, Icons.Outlined.Tune)
}

data class PermissionStatus(
    val canDrawOverlays: Boolean,
    val hasRecordAudio: Boolean,
    val hasNotifications: Boolean,
    val hasCamera: Boolean
) {
    companion object {
        fun read(context: Context): PermissionStatus {
            val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            return PermissionStatus(
                canDrawOverlays = Settings.canDrawOverlays(context),
                hasRecordAudio = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED,
                hasNotifications = notificationsGranted,
                hasCamera = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            )
        }
    }
}

class MainActivity : FragmentActivity() {

    private var activeBiometricPrompt: BiometricPrompt? = null
    private var activeBiometricOnSuccess: (() -> Unit)? = null
    private var activeBiometricOnFailure: ((String) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Always construct BiometricPrompt unconditionally in onCreate so screen rotation
        // while the system biometric/PIN dialog is visible rebinds safely to the new Activity.
        activeBiometricPrompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    activeBiometricOnSuccess?.invoke()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    val message = if (cancelled) {
                        "Authentication cancelled. Tap Unlock to try again."
                    } else {
                        errString.toString()
                    }
                    activeBiometricOnFailure?.invoke(message)
                }

                override fun onAuthenticationFailed() {
                    activeBiometricOnFailure?.invoke("Biometric not recognized. Try again.")
                }
            }
        )

        val container = (applicationContext as PresenterCastApp).container

        setContent {
            PresenterCastTheme {
                val context = LocalContext.current
                val coroutineScope = rememberCoroutineScope()
                val snackbarHostState = remember { SnackbarHostState() }

                var currentTab by rememberSaveable { mutableStateOf(MainTab.HOME) }
                var permissions by remember { mutableStateOf(PermissionStatus.read(context)) }
                var deviceSupportsLock by remember { mutableStateOf(canAuthenticateDeviceLock(context)) }
                var promptedLaunchPermissions by rememberSaveable { mutableStateOf(false) }
                var pendingSinglePermission by remember { mutableStateOf<String?>(null) }

                var splashDone by rememberSaveable { mutableStateOf(false) }
                var isUnlockedThisSession by rememberSaveable { mutableStateOf(false) }
                var autoPromptedAppLock by rememberSaveable { mutableStateOf(false) }
                var appLockError by remember { mutableStateOf<String?>(null) }
                var showProDialog by remember { mutableStateOf(false) }
                var legalDialogDoc by remember { mutableStateOf<Pair<String, String>?>(null) }

                LaunchedEffect(Unit) {
                    if (!splashDone) {
                        delay(950L)
                        splashDone = true
                    }
                }

                val loadedSettings by produceState<AppSettings?>(
                    initialValue = null,
                    key1 = container.settingsRepository
                ) {
                    container.settingsRepository.settings.collect { loaded ->
                        value = loaded
                    }
                }
                val settings = loadedSettings ?: AppSettings()
                // Stamp firstLaunchEpochMs once on first launch so the 3-day free trial starts cleanly
                LaunchedEffect(loadedSettings) {
                    val current = loadedSettings
                    if (current != null && current.firstLaunchEpochMs == 0L) {
                        val nowMs = System.currentTimeMillis()
                        container.settingsRepository.update {
                            if (it.firstLaunchEpochMs == 0L) it.copy(firstLaunchEpochMs = nowMs) else it
                        }
                    }
                }
                val entitlements = remember(
                    settings.proLicenseKey,
                    settings.cachedCloudLicenseKey,
                    settings.cachedCloudExpiresAtEpochMs,
                    settings.firstLaunchEpochMs
                ) {
                    ProLicenseManager.resolveEntitlements(settings)
                }
                val integrityStatus = remember {
                    ApkIntegrityChecker.checkInstalledApk(context)
                }
                val decks by container.deckRepository.decks.collectAsState()
                val isOverlayRunning by PresenterOverlayService.isRunning.collectAsState()
                val recordingState by RecordingService.state.collectAsState()
                val countdownRemaining by RecordingService.countdownRemaining.collectAsState()
                val lastSavedUri by RecordingService.lastSavedUri.collectAsState()

                val gateStage = LaunchGateResolver.resolve(
                    splashDone = splashDone && loadedSettings != null,
                    settings = settings,
                    isUnlockedThisSession = isUnlockedThisSession,
                    deviceSupportsLock = deviceSupportsLock
                )

                DisposableEffect(this@MainActivity) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            permissions = PermissionStatus.read(context)
                            deviceSupportsLock = canAuthenticateDeviceLock(context)
                        }
                    }
                    lifecycle.addObserver(observer)
                    onDispose {
                        lifecycle.removeObserver(observer)
                    }
                }

                fun showSnackbar(message: String) {
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(message)
                    }
                }

                fun triggerSessionUnlockPrompt() {
                    promptBiometricUnlock(
                        title = "Unlock SmartCast",
                        subtitle = "Confirm your fingerprint, face, or device PIN",
                        onSuccess = {
                            appLockError = null
                            isUnlockedThisSession = true
                        },
                        onFailureMessage = { message ->
                            appLockError = message
                        }
                    )
                }

                // Rebind latest biometric callbacks on every recomposition/rotation so in-flight prompts succeed cleanly
                DisposableEffect(gateStage) {
                    if (gateStage == LaunchGateStage.APP_LOCK) {
                        activeBiometricOnSuccess = {
                            appLockError = null
                            isUnlockedThisSession = true
                        }
                        activeBiometricOnFailure = { message ->
                            appLockError = message
                        }
                    }
                    onDispose { }
                }

                LaunchedEffect(gateStage) {
                    if (gateStage == LaunchGateStage.APP_LOCK && !autoPromptedAppLock) {
                        autoPromptedAppLock = true
                        triggerSessionUnlockPrompt()
                    } else if (gateStage != LaunchGateStage.APP_LOCK) {
                        autoPromptedAppLock = false
                    }
                }

                val singlePermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    permissions = PermissionStatus.read(context)
                    val requested = pendingSinglePermission
                    pendingSinglePermission = null
                    if (!granted && requested != null) {
                        val canPromptAgain = ActivityCompat.shouldShowRequestPermissionRationale(
                            this@MainActivity,
                            requested
                        )
                        if (!canPromptAgain) {
                            coroutineScope.launch {
                                val result = snackbarHostState.showSnackbar(
                                    message = "Permission disabled in Android settings. Open App Info to allow it.",
                                    actionLabel = "App Info",
                                    duration = SnackbarDuration.Long
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    openAppInfoSettings(context) { showSnackbar(it) }
                                }
                            }
                        }
                    }
                }

                val launchPermissionsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    permissions = PermissionStatus.read(context)
                    if (Settings.canDrawOverlays(context)) {
                        runCatching {
                            ContextCompat.startForegroundService(
                                context,
                                PresenterOverlayService.startIntent(context)
                            )
                        }.onFailure {
                            showSnackbar("Could not start Presenter Overlay service: ${it.message ?: "unknown error"}")
                        }
                    }
                }

                fun requestSinglePermission(permission: String) {
                    pendingSinglePermission = permission
                    singlePermissionLauncher.launch(permission)
                }

                fun launchOverlayPill() {
                    val refreshed = PermissionStatus.read(context)
                    permissions = refreshed
                    if (!refreshed.canDrawOverlays) {
                        showSnackbar("Complete Step 1 & Step 2 above to allow Display over other apps first.")
                        return
                    }

                    val missingRuntime = buildList {
                        if (!refreshed.hasRecordAudio) add(Manifest.permission.RECORD_AUDIO)
                        if (!refreshed.hasCamera) add(Manifest.permission.CAMERA)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !refreshed.hasNotifications) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }

                    if (missingRuntime.isNotEmpty() && !promptedLaunchPermissions) {
                        promptedLaunchPermissions = true
                        launchPermissionsLauncher.launch(missingRuntime.toTypedArray())
                        return
                    }

                    runCatching {
                        ContextCompat.startForegroundService(
                            context,
                            PresenterOverlayService.startIntent(context)
                        )
                    }.onFailure {
                        showSnackbar("Could not start Presenter Overlay service: ${it.message ?: "unknown error"}")
                    }
                }

                fun stopOverlayPill() {
                    runCatching {
                        context.startService(PresenterOverlayService.stopIntent(context))
                    }.recoverCatching {
                        context.stopService(PresenterOverlayService.stopIntent(context))
                    }.onFailure {
                        showSnackbar("Failed to stop overlay service.")
                    }
                }

                when (gateStage) {
                    LaunchGateStage.SPLASH -> SmartCastLaunchSplash()

                    LaunchGateStage.TERMS_CONSENT -> TermsAndPolicyConsentScreen(
                        onAccepted = {
                            coroutineScope.launch {
                                container.settingsRepository.update {
                                    it.copy(termsAcceptedVersion = LegalPolicyContent.CURRENT_POLICY_VERSION)
                                }
                            }
                        }
                    )

                    LaunchGateStage.APP_LOCK -> AppLockScreen(
                        onUnlockClicked = ::triggerSessionUnlockPrompt,
                        statusMessage = appLockError
                    )

                    LaunchGateStage.READY -> {
                        Scaffold(
                            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                            bottomBar = {
                                NavigationBar {
                                    MainTab.entries.forEach { tab ->
                                        val selected = tab == currentTab
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { currentTab = tab },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = stringResource(tab.labelRes)
                                                )
                                            },
                                            label = { Text(stringResource(tab.labelRes)) }
                                        )
                                    }
                                }
                            }
                        ) { innerPadding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            ) {
                                when (currentTab) {
                                    MainTab.HOME -> HomeScreen(
                                        permissions = permissions,
                                        isOverlayRunning = isOverlayRunning,
                                        recordingState = recordingState,
                                        countdownRemaining = countdownRemaining,
                                        settings = settings,
                                        decks = decks,
                                        lastSavedUri = lastSavedUri,
                                        entitlements = entitlements,
                                        integrityStatus = integrityStatus,
                                        onOpenProActivation = { showProDialog = true },
                                        onOpenPcCamera = {
                                            startActivity(PcCameraActivity.createIntent(context))
                                        },
                                        onLaunchOverlay = ::launchOverlayPill,
                                        onStopOverlay = ::stopOverlayPill,
                                        onStopRecording = {
                                            runCatching {
                                                context.startService(RecordingService.stopTakeIntent(context))
                                            }.onFailure {
                                                showSnackbar("Could not stop active recording.")
                                            }
                                        },
                                        onOpenAppInfo = {
                                            openAppInfoSettings(context) { showSnackbar(it) }
                                        },
                                        onOpenOverlayPermission = {
                                            openOverlayPermissionSettings(context) { showSnackbar(it) }
                                        },
                                        onRequestMicrophone = {
                                            if (permissions.hasRecordAudio) {
                                                showSnackbar("Microphone permission is granted.")
                                            } else {
                                                requestSinglePermission(Manifest.permission.RECORD_AUDIO)
                                            }
                                        },
                                        onRequestNotifications = {
                                            if (permissions.hasNotifications) {
                                                showSnackbar("Notifications permission is granted.")
                                            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                requestSinglePermission(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        },
                                        onRequestCamera = {
                                            if (permissions.hasCamera) {
                                                showSnackbar("Camera permission is granted.")
                                            } else {
                                                requestSinglePermission(Manifest.permission.CAMERA)
                                            }
                                        },
                                        onOpenRecording = { uri ->
                                            openVideoUri(context, uri) { showSnackbar(it) }
                                        },
                                        onShareRecording = { uri ->
                                            shareVideoUri(context, uri) { showSnackbar(it) }
                                        },
                                        onNavigateToDecks = { currentTab = MainTab.DECKS },
                                        onNavigateToSettings = { currentTab = MainTab.SETTINGS }
                                    )

                                    MainTab.DECKS -> DecksScreen(
                                        deckRepository = container.deckRepository,
                                        defaultCardTheme = settings.defaultCardTheme,
                                        defaultCardPosition = settings.defaultCardPosition,
                                        arabicFontStyle = settings.arabicFontStyle,
                                        defaultCalloutAnimation = settings.defaultCalloutAnimation,
                                        defaultLoopAnimation = settings.calloutLoopAnimation,
                                        entitlements = entitlements,
                                        onOpenProActivation = { showProDialog = true },
                                        onShowMessage = ::showSnackbar
                                    )

                                    MainTab.SETTINGS -> SettingsScreen(
                                        settings = settings,
                                        entitlements = entitlements,
                                        integrityStatus = integrityStatus,
                                        deviceSupportsLock = deviceSupportsLock,
                                        onUpdateSettings = { transform ->
                                            coroutineScope.launch {
                                                container.settingsRepository.update(transform)
                                            }
                                        },
                                        onPreviewSfx = { style, volume ->
                                            container.audioCaptureCoordinator.triggerSfx(
                                                style = style,
                                                volume = volume,
                                                playLocally = true,
                                                mixIntoRecording = false
                                            )
                                        },
                                        onOpenProActivation = { showProDialog = true },
                                        onToggleAppLock = { wantEnable ->
                                            if (!entitlements.canUseAppLock) {
                                                showProDialog = true
                                            } else if (wantEnable) {
                                                val supported = canAuthenticateDeviceLock(context)
                                                deviceSupportsLock = supported
                                                if (!supported) {
                                                    showSnackbar("No screen lock or biometric enrolled. Set a PIN or fingerprint in Android Settings first.")
                                                } else {
                                                    promptBiometricUnlock(
                                                        title = "Enable SmartCast App Lock",
                                                        subtitle = "Verify your identity to protect SmartCast on launch",
                                                        onSuccess = {
                                                            isUnlockedThisSession = true
                                                            coroutineScope.launch {
                                                                container.settingsRepository.update {
                                                                    it.copy(appLockEnabled = true)
                                                                }
                                                            }
                                                            showSnackbar("Biometric / PIN App Lock enabled.")
                                                        },
                                                        onFailureMessage = { message ->
                                                            showSnackbar(message)
                                                        }
                                                    )
                                                }
                                            } else {
                                                coroutineScope.launch {
                                                    container.settingsRepository.update {
                                                        it.copy(appLockEnabled = false)
                                                    }
                                                }
                                                showSnackbar("App Lock disabled.")
                                            }
                                        },
                                        onViewTerms = {
                                            legalDialogDoc = LegalPolicyContent.termsTitle to LegalPolicyContent.termsBody
                                        },
                                        onViewPrivacy = {
                                            legalDialogDoc = LegalPolicyContent.privacyTitle to LegalPolicyContent.privacyBody
                                        }
                                    )
                                }
                            }
                        }

                        if (showProDialog) {
                            val activeDisplayKey = settings.cachedCloudLicenseKey.ifBlank { settings.proLicenseKey }
                            ProActivationDialog(
                                currentKey = activeDisplayKey,
                                entitlements = entitlements,
                                onActivate = { rawKey ->
                                    // 1. Check offline SMARTCAST-PRO-... HMAC key first (instant)
                                    val offlineResult = ProLicenseManager.verifyKey(rawKey)
                                    if (offlineResult is LicenseVerificationResult.Valid) {
                                        container.settingsRepository.update {
                                            it.copy(
                                                proLicenseKey = offlineResult.normalizedKey,
                                                cachedCloudLicenseKey = "",
                                                cachedCloudExpiresAtEpochMs = 0L
                                            )
                                        }
                                        offlineResult
                                    } else if (SmartSystemLicenseClient.looksLikeSmartSystemKey(rawKey)) {
                                        // 2. Verify Smart System / Paystack key (SC-PRO-... or SS-... master pass)
                                        when (val cloud = SmartSystemLicenseClient.verifyCloudKey(rawKey)) {
                                            is CloudLicenseResult.Valid -> {
                                                container.settingsRepository.update {
                                                    it.copy(
                                                        proLicenseKey = cloud.normalizedKey,
                                                        cachedCloudLicenseKey = cloud.normalizedKey,
                                                        cachedCloudExpiresAtEpochMs = cloud.expiresAtEpochMs
                                                    )
                                                }
                                                LicenseVerificationResult.Valid(
                                                    normalizedKey = cloud.normalizedKey,
                                                    payload = cloud.tier,
                                                    isCloudKey = true,
                                                    expiresAtEpochMs = cloud.expiresAtEpochMs
                                                )
                                            }
                                            is CloudLicenseResult.Invalid -> {
                                                LicenseVerificationResult.Invalid(cloud.reason)
                                            }
                                        }
                                    } else {
                                        LicenseVerificationResult.Invalid(
                                            "Enter a valid Smart System key (SC-PRO-3650D-XXXXXX) or offline Pro key (SMARTCAST-PRO-...)."
                                        )
                                    }
                                },
                                onBuyViaPaystack = {
                                    openExternalUrl(context, ProLicenseManager.PAYSTACK_PURCHASE_URL) {
                                        showSnackbar(it)
                                    }
                                },
                                onClearKey = {
                                    coroutineScope.launch {
                                        container.settingsRepository.update { it.resetProOnlyFields() }
                                    }
                                    showSnackbar("Pro license key cleared.")
                                },
                                onDismiss = { showProDialog = false }
                            )
                        }

                        legalDialogDoc?.let { (docTitle, docBody) ->
                            LegalDocumentDialog(
                                title = docTitle,
                                body = docBody,
                                onDismiss = { legalDialogDoc = null }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun promptBiometricUnlock(
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailureMessage: (String) -> Unit
    ) {
        if (!canAuthenticateDeviceLock(this)) {
            onFailureMessage("No device biometric or screen lock configured.")
            return
        }
        activeBiometricOnSuccess = onSuccess
        activeBiometricOnFailure = onFailureMessage
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        activeBiometricPrompt?.authenticate(promptInfo)
    }
}

private fun openExternalUrl(context: Context, url: String, onError: (String) -> Unit) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        onError("Unable to open browser for checkout.")
    }
}

private fun canAuthenticateDeviceLock(context: Context): Boolean {
    val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL
    return BiometricManager.from(context).canAuthenticate(authenticators) ==
        BiometricManager.BIOMETRIC_SUCCESS
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFF0D9488),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCCFBF1),
    onTertiaryContainer = Color(0xFF134E4A),
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0A1D4D),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFF2DD4BF),
    onTertiary = Color(0xFF042F2E),
    tertiaryContainer = Color(0xFF115E59),
    onTertiaryContainer = Color(0xFFCCFBF1),
    background = Color(0xFF0B1120),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF111827),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFCBD5E1),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFEE2E2)
)

@Composable
fun PresenterCastTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}

private fun openAppInfoSettings(context: Context, onError: (String) -> Unit) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null)
    ).apply {
        if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        onError("Unable to open Android App Info screen.")
    }
}

private fun openOverlayPermissionSettings(context: Context, onError: (String) -> Unit) {
    val scopedIntent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    ).apply {
        if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val startedScoped = runCatching { context.startActivity(scopedIntent) }.isSuccess
    if (!startedScoped) {
        val fallbackIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallbackIntent) }.onFailure {
            onError("Unable to open Display over other apps settings.")
        }
    }
}

private fun openVideoUri(context: Context, uri: Uri, onError: (String) -> Unit) {
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "video/mp4")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(viewIntent) }.onFailure {
        onError("No video player found to open MP4.")
    }
}

private fun shareVideoUri(context: Context, uri: Uri, onError: (String) -> Unit) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(shareIntent, "Share recording").apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(chooser) }.onFailure {
        onError("Unable to open share sheet.")
    }
}
