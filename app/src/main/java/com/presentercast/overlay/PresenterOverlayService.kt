package com.presentercast.overlay

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.presentercast.annotation.AnnotationTool
import com.presentercast.annotation.RecognizedShape
import com.presentercast.audio.AudioCaptureCoordinator
import com.presentercast.camera.CameraLayoutGeometry
import com.presentercast.camera.CameraOverlayController
import com.presentercast.decks.CalloutCard
import com.presentercast.decks.CalloutDeck
import com.presentercast.decks.DeckRepository
import com.presentercast.decks.toDeckValue
import com.presentercast.recording.ProjectionConsentActivity
import com.presentercast.recording.RecordingService
import com.presentercast.recording.RecordingState
import com.presentercast.security.ProLicenseManager
import com.presentercast.settings.AppSettings
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CameraLayoutMode
import com.presentercast.settings.CardPosition
import com.presentercast.settings.CardTheme
import com.presentercast.settings.EdgeSide
import com.presentercast.settings.SettingsRepository
import com.presentercast.settings.SfxStyle
import com.presentercast.text.CalloutTextAnimator
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Shared dependencies injected by the Application container (or safely constructed standalone
 * when [PresenterOverlayService.coordinatorProvider] is null).
 */
data class OverlayDependencies(
    val settingsRepository: SettingsRepository,
    val deckRepository: DeckRepository,
    val audioCaptureCoordinator: AudioCaptureCoordinator
)

/**
 * Persistent foreground overlay service (`FOREGROUND_SERVICE_TYPE_SPECIAL_USE`) managing the
 * 4 independent `WindowManager` overlay windows:
 * 1. [EdgePillView] (`WRAP_CONTENT`, persistent across recording takes)
 * 2. [AnnotationOverlayView] (`MATCH_PARENT`, attached strictly during Annotate Mode and
 *    detached after fast 200ms fade so Android 12+ never drops touches on underlying apps)
 * 3. [PopUpCalloutView] (`WRAP_CONTENT`, animated multilingual callout cards)
 * 4. [CameraOverlayController] (`WRAP_CONTENT`, lazy-loaded CameraX + MediaPipe bubble)
 */
class PresenterOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private lateinit var dependencies: OverlayDependencies
    private lateinit var cameraOverlayController: CameraOverlayController
    private lateinit var sessionCoordinator: OverlaySessionCoordinator
    private var installedFallbackAudioProvider = false

    private var latestSettings: AppSettings = AppSettings()
    private var latestDecks: List<CalloutDeck> = emptyList()
    private var selectedDeckId: String? = null
    private var previousRecordingState: RecordingState = RecordingState.IDLE
    private var lastAppliedPinDefault: Boolean? = null
    private var foregroundCameraActive: Boolean = false
    private var sessionClosedForShutdown: Boolean = false

    // Window 1: Persistent Edge Pill + Quick Bar / Deck Drawer
    private var edgePillView: EdgePillView? = null
    private var edgePillParams: WindowManager.LayoutParams? = null
    private var rememberedCollapsedY: Int? = null
    private var wasMenuExpanded: Boolean = false

    // Window 2: Annotation Canvas (attached ONLY in Annotate Mode)
    private var annotationOverlayView: AnnotationOverlayView? = null
    private var annotationParams: WindowManager.LayoutParams? = null

    // Window 3: Pop-Up Callout Card
    private var popUpCalloutView: PopUpCalloutView? = null
    private var popUpCalloutParams: WindowManager.LayoutParams? = null
    private var pendingPopRunnable: Runnable? = null
    private var rememberedCalloutX: Int? = null
    private var rememberedCalloutY: Int? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        dependencies = coordinatorProvider?.invoke() ?: createFallbackDependencies()
        cameraOverlayController = CameraOverlayController(this, windowManager).apply {
            onCameraError = { message ->
                mainHandler.post {
                    Toast.makeText(this@PresenterOverlayService, message, Toast.LENGTH_SHORT).show()
                    if (foregroundCameraActive && _isRunning.value) {
                        tryStartForeground(includeCamera = false)
                    }
                    pushEdgePillUiState()
                }
            }
            onSplitFractionChanged = { fraction ->
                val clampedFraction = CameraLayoutGeometry.clampSplitFraction(fraction)
                latestSettings = latestSettings.copy(cameraSplitFraction = clampedFraction)
            }
            onSplitDragFinished = { fraction ->
                val clampedFraction = CameraLayoutGeometry.clampSplitFraction(fraction)
                latestSettings = latestSettings.copy(cameraSplitFraction = clampedFraction)
                updateCameraSetting { it.copy(cameraSplitFraction = clampedFraction) }
            }
            onLayoutModeToggled = { targetMode ->
                applyCameraLayoutSelection(targetMode)
            }
            onWindowZOrderChanged = {
                raiseEdgePillToTop()
            }
        }

        sessionCoordinator = OverlaySessionCoordinator(
            onPauseRecording = {
                if (RecordingService.state.value == RecordingState.RECORDING) {
                    runCatching { startService(RecordingService.pauseIntent(this)) }
                }
            },
            onResumeRecording = {
                val recState = RecordingService.state.value
                if (recState == RecordingState.PAUSED || recState == RecordingState.RECORDING) {
                    runCatching { startService(RecordingService.resumeIntent(this)) }
                }
            },
            onDetachCanvasAfterFade = {
                detachCanvasAfterQuickExitFade()
            }
        )

        observeStreams()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        startForegroundForCurrentState()

        when (intent?.action) {
            ACTION_STOP -> {
                shutdownOverlayAndStopSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_ANNOTATE -> {
                if (!ensureOverlayPermissionOrStop()) return START_NOT_STICKY
                ensureStarted()
                if (sessionCoordinator.state.value.annotateMode) {
                    sessionCoordinator.exitAnnotateMode()
                } else {
                    if (sessionCoordinator.state.value.quickBarOpen) {
                        sessionCoordinator.closeQuickBar()
                    }
                    if (sessionCoordinator.state.value.deckDrawerOpen) {
                        sessionCoordinator.closeDeckDrawer()
                    }
                    attachOrShowCanvasWindow()
                    sessionCoordinator.enterAnnotateMode()
                }
            }

            ACTION_POP_LIVE_CALLOUT -> {
                if (!ensureOverlayPermissionOrStop()) return START_NOT_STICKY
                ensureStarted()
                val text = intent.getStringExtra(EXTRA_CALLOUT_TEXT)?.trim().orEmpty()
                val saveToDeckId = intent.getStringExtra(EXTRA_SAVE_TO_DECK_ID)?.takeIf { it.isNotBlank() }
                val wasAutoPausedForWriter = sessionCoordinator.state.value.autoPausedByUi &&
                    sessionCoordinator.state.value.liveWriterOpen

                sessionCoordinator.closeLiveWriter()

                if (text.isNotEmpty()) {
                    val clamped = latestSettings.clamped()
                    val entitlements = ProLicenseManager.resolveEntitlements(clamped)
                    val requestedAnim = intent.getStringExtra(EXTRA_CALLOUT_ANIMATION)
                        ?.let { name -> runCatching { CalloutAnimation.valueOf(name) }.getOrNull() }
                    val requestedTheme = intent.getStringExtra(EXTRA_CALLOUT_THEME)
                        ?.let { name -> runCatching { CardTheme.valueOf(name) }.getOrNull() }
                    val requestedLoop = intent.getBooleanExtra(EXTRA_CALLOUT_LOOP, clamped.calloutLoopAnimation)
                    val requestedPinned = intent.getBooleanExtra(EXTRA_CALLOUT_PINNED, clamped.calloutManualDismiss)

                    val effectiveTheme = CalloutTextAnimator.resolveEffectiveTheme(
                        card = CalloutCard(
                            id = "",
                            text = text,
                            theme = requestedTheme?.toDeckValue().orEmpty()
                        ),
                        settings = clamped,
                        proUnlocked = entitlements.canUseTajweedGoldTheme
                    )
                    val effectiveAnimation = if (entitlements.canUseAdvancedTextAnimations) {
                        requestedAnim ?: clamped.defaultCalloutAnimation
                    } else {
                        CalloutAnimation.POP
                    }
                    val card = CalloutCard(
                        id = UUID.randomUUID().toString(),
                        text = text,
                        position = clamped.defaultCardPosition.toDeckValue(),
                        theme = effectiveTheme.toDeckValue(),
                        holdSeconds = clamped.calloutHoldSeconds,
                        animation = effectiveAnimation.toDeckValue(),
                        loopAnimation = requestedLoop && entitlements.canUseAdvancedTextAnimations
                    )
                    if (saveToDeckId != null) {
                        persistCardToDeck(saveToDeckId, card)
                    }
                    schedulePopAfterUiResume(
                        card = card,
                        delayMs = if (wasAutoPausedForWriter) 100L else 0L,
                        startPinned = requestedPinned
                    )
                }
            }

            ACTION_LIVE_WRITER_CLOSED -> {
                if (_isRunning.value) {
                    sessionCoordinator.closeLiveWriter()
                } else {
                    shutdownOverlayAndStopSelf()
                }
            }

            ACTION_ENABLE_CAMERA -> {
                if (!ensureOverlayPermissionOrStop()) return START_NOT_STICKY
                ensureStarted()
                enableCameraOverlay()
                pushEdgePillUiState()
            }

            else -> {
                if (!ensureOverlayPermissionOrStop()) return START_NOT_STICKY
                ensureStarted()
            }
        }

        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        reclampEdgePillForCurrentState()
        edgePillView?.post { reclampEdgePillForCurrentState() }
        if (cameraOverlayController.isEnabled.value) {
            cameraOverlayController.onDisplayConfigurationChanged()
        }
    }

    override fun onDestroy() {
        closeOverlaySessionIfNeeded()
        cancelPendingPop()
        detachAllWindows()
        runCatching { cameraOverlayController.disable() }
        foregroundCameraActive = false
        if (installedFallbackAudioProvider) {
            RecordingService.audioCoordinatorProvider = null
            installedFallbackAudioProvider = false
        }
        _isRunning.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureOverlayPermissionOrStop(): Boolean {
        if (!Settings.canDrawOverlays(this)) {
            shutdownOverlayAndStopSelf()
            return false
        }
        return true
    }

    private fun ensureStarted() {
        sessionClosedForShutdown = false
        if (!_isRunning.value) {
            _isRunning.value = true
            sessionCoordinator.startOverlay()
        }
        sessionCoordinator.syncRecordingState(RecordingService.state.value)
        attachEdgePillWindowIfNeeded()
        updateOverlayNotification(sessionCoordinator.state.value)
    }

    private fun observeStreams() {
        serviceScope.launch {
            dependencies.settingsRepository.settings.collect { settings ->
                val clamped = settings.clamped()
                val sideChanged = clamped.edgePillSide != latestSettings.edgePillSide
                latestSettings = clamped

                if (lastAppliedPinDefault != clamped.pinModeEnabled) {
                    lastAppliedPinDefault = clamped.pinModeEnabled
                    sessionCoordinator.setPinnedMode(clamped.pinModeEnabled)
                }

                annotationOverlayView?.updateSettings(clamped)
                annotationOverlayView?.setPinnedMode(sessionCoordinator.state.value.pinnedMode)
                if (cameraOverlayController.isEnabled.value) {
                    cameraOverlayController.updateSettings(resolveEffectiveCameraSettings(clamped))
                }
                if (sideChanged) {
                    snapEdgePillToSide(clamped.edgePillSide)
                }
                pushEdgePillUiState()
            }
        }

        serviceScope.launch {
            dependencies.deckRepository.decks.collect { decks ->
                latestDecks = decks
                if (selectedDeckId == null || decks.none { it.deckId == selectedDeckId }) {
                    selectedDeckId = decks.firstOrNull()?.deckId
                }
                pushEdgePillUiState()
            }
        }

        serviceScope.launch {
            combine(
                RecordingService.state,
                RecordingService.countdownRemaining
            ) { recState, countdown ->
                recState to countdown
            }.collect { (recState, _) ->
                if (recState == RecordingState.RECORDING && previousRecordingState != RecordingState.RECORDING) {
                    cameraOverlayController.hideControlsForRecording()
                    popUpCalloutView?.hideControlsNow()
                }
                if (recState == RecordingState.IDLE && previousRecordingState != RecordingState.IDLE) {
                    sessionCoordinator.onRecordingStopped()
                } else {
                    sessionCoordinator.syncRecordingState(recState)
                }
                previousRecordingState = recState
                pushEdgePillUiState()
            }
        }

        serviceScope.launch {
            combine(
                sessionCoordinator.state,
                cameraOverlayController.isEnabled
            ) { uiState, cameraEnabled ->
                uiState to cameraEnabled
            }.collect { (uiState, cameraEnabled) ->
                if (!cameraEnabled && foregroundCameraActive && _isRunning.value) {
                    tryStartForeground(includeCamera = false)
                }
                if (uiState.annotateMode && uiState.canvasWindowAttached) {
                    if (annotationOverlayView == null || annotationOverlayView?.isQuickExiting == true) {
                        attachOrShowCanvasWindow()
                    }
                }
                annotationOverlayView?.setActiveTool(uiState.activeTool)
                annotationOverlayView?.setPinnedMode(uiState.pinnedMode)
                pushEdgePillUiState()
                if (_isRunning.value) {
                    updateOverlayNotification(uiState)
                }
            }
        }
    }

    private fun attachEdgePillWindowIfNeeded() {
        if (edgePillView != null) {
            pushEdgePillUiState()
            return
        }

        val view = EdgePillView(this).apply {
            onPillTapped = {
                if (sessionCoordinator.state.value.quickBarOpen) {
                    sessionCoordinator.closeQuickBar()
                } else {
                    sessionCoordinator.openQuickBar(latestSettings)
                }
            }

            onPillLongPressed = {
                toggleAnnotateModeFromOverlay()
            }

            onQuickDrawTapped = {
                toggleAnnotateModeFromOverlay()
            }

            onQuickWriteTapped = {
                launchLiveWriter()
            }

            onQuickCameraTapped = {
                if (cameraOverlayController.isEnabled.value) {
                    disableCameraOverlay()
                } else {
                    enableCameraOverlay()
                }
                pushEdgePillUiState()
            }

            onDragDelta = { dx, dy ->
                shiftEdgePill(dx, dy)
            }

            onDragFinished = { rawCenterX ->
                val (screenW, _) = resolveScreenSize()
                val newSide = if (rawCenterX < screenW * 0.5f) EdgeSide.LEFT else EdgeSide.RIGHT
                val sideChanged = newSide != latestSettings.edgePillSide
                if (sideChanged) {
                    latestSettings = latestSettings.copy(edgePillSide = newSide)
                }
                snapEdgePillToSide(newSide)
                pushEdgePillUiState()
                if (sideChanged) {
                    serviceScope.launch(Dispatchers.IO) {
                        dependencies.settingsRepository.update { it.copy(edgePillSide = newSide) }
                    }
                }
            }

            onOutsideTouch = {
                val state = sessionCoordinator.state.value
                if (!state.liveWriterOpen) {
                    if (state.deckDrawerOpen) sessionCoordinator.closeDeckDrawer()
                    if (state.quickBarOpen) sessionCoordinator.closeQuickBar()
                }
            }

            onPanelSizeChanged = {
                if (sessionCoordinator.state.value.quickBarOpen ||
                    sessionCoordinator.state.value.deckDrawerOpen
                ) {
                    alignExpandedPanelOnScreen()
                    edgePillView?.post {
                        if (sessionCoordinator.state.value.quickBarOpen ||
                            sessionCoordinator.state.value.deckDrawerOpen
                        ) {
                            alignExpandedPanelOnScreen()
                        }
                    }
                }
            }

            onRecordClicked = {
                sessionCoordinator.closeQuickBar()
                if (RecordingService.state.value == RecordingState.IDLE) {
                    runCatching { startActivity(ProjectionConsentActivity.createIntent(this@PresenterOverlayService)) }
                }
            }

            onPauseClicked = {
                sessionCoordinator.onManualPause()
            }

            onResumeClicked = {
                sessionCoordinator.onManualResume()
                sessionCoordinator.closeQuickBar()
            }

            onStopClicked = {
                runCatching { startService(RecordingService.stopTakeIntent(this@PresenterOverlayService)) }
                sessionCoordinator.onRecordingStopped()
                sessionCoordinator.closeQuickBar()
            }

            onAnnotateToggleClicked = {
                val wasAnnotate = sessionCoordinator.state.value.annotateMode
                sessionCoordinator.closeQuickBar()
                if (wasAnnotate) {
                    sessionCoordinator.exitAnnotateMode()
                } else {
                    attachOrShowCanvasWindow()
                    sessionCoordinator.enterAnnotateMode()
                }
            }

            onToolSelected = { tool ->
                sessionCoordinator.selectTool(tool)
                if (sessionCoordinator.state.value.quickBarOpen) {
                    sessionCoordinator.closeQuickBar()
                }
                if (!sessionCoordinator.state.value.annotateMode) {
                    attachOrShowCanvasWindow()
                    sessionCoordinator.enterAnnotateMode()
                }
            }

            onPinModeToggled = { pinned ->
                sessionCoordinator.setPinnedMode(pinned)
                serviceScope.launch(Dispatchers.IO) {
                    dependencies.settingsRepository.update { it.copy(pinModeEnabled = pinned) }
                }
            }

            onOpenDeckDrawerClicked = {
                // Open Deck Drawer BEFORE closing Quick Bar so auto-pause remains held continuously.
                sessionCoordinator.openDeckDrawer(latestSettings)
                sessionCoordinator.closeQuickBar()
            }

            onLiveWriteClicked = {
                launchLiveWriter()
            }

            onCloseMenuClicked = {
                val state = sessionCoordinator.state.value
                if (state.deckDrawerOpen) sessionCoordinator.closeDeckDrawer()
                if (state.quickBarOpen) sessionCoordinator.closeQuickBar()
            }

            onCloseOverlayClicked = {
                shutdownOverlayAndStopSelf()
            }

            onDeckSelected = { deckId ->
                selectedDeckId = deckId
                pushEdgePillUiState()
            }

            onCardSelected = { card ->
                val wasAutoPaused = sessionCoordinator.state.value.autoPausedByUi
                sessionCoordinator.closeDeckDrawer()
                schedulePopAfterUiResume(card, delayMs = if (wasAutoPaused) 80L else 0L)
            }

            onCameraToggleClicked = {
                if (cameraOverlayController.isEnabled.value) {
                    disableCameraOverlay()
                } else {
                    enableCameraOverlay()
                }
                pushEdgePillUiState()
            }

            onCameraFacingToggleClicked = {
                updateCameraSetting { it.copy(useFrontCamera = !it.useFrontCamera) }
            }

            onCameraLayoutSelected = { mode ->
                applyCameraLayoutSelection(mode)
            }

            onCameraShapeSelected = { shape ->
                updateCameraSetting { it.copy(cameraShape = shape) }
            }

            onCameraSizeSelected = { size ->
                updateCameraSetting { it.copy(cameraSizePreset = size) }
            }

            onCameraRingSelected = { ring ->
                updateCameraSetting { it.copy(cameraRingStyle = ring) }
            }

            onCameraBackgroundSelected = { mode ->
                val entitlements = ProLicenseManager.resolveEntitlements(latestSettings)
                if (mode != BackgroundMode.ORIGINAL && !entitlements.canUseAiBackgroundRemoval) {
                    showProCameraRequiredToast()
                    if (latestSettings.cameraBackgroundMode != BackgroundMode.ORIGINAL) {
                        updateCameraSetting { it.copy(cameraBackgroundMode = BackgroundMode.ORIGINAL) }
                    } else {
                        pushEdgePillUiState()
                    }
                } else {
                    latestSettings = latestSettings.copy(cameraBackgroundMode = mode)
                    if (cameraOverlayController.isEnabled.value) {
                        cameraOverlayController.updateSettings(resolveEffectiveCameraSettings(latestSettings))
                    }
                    updateCameraSetting { it.copy(cameraBackgroundMode = mode) }
                    pushEdgePillUiState()
                }
            }
        }

        val (screenW, screenH) = resolveScreenSize()
        val initialY = rememberedCollapsedY ?: (screenH * 0.34f).roundToInt()
        rememberedCollapsedY = initialY
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (latestSettings.edgePillSide == EdgeSide.RIGHT) {
                (screenW - dpToPx(44)).coerceAtLeast(0)
            } else {
                0
            }
            y = initialY.coerceIn(dpToPx(48), (screenH - dpToPx(96)).coerceAtLeast(dpToPx(48)))
        }

        val added = runCatching { windowManager.addView(view, params) }.isSuccess
        if (!added) {
            shutdownOverlayAndStopSelf()
            return
        }
        edgePillView = view
        edgePillParams = params
        pushEdgePillUiState()
        view.post { snapEdgePillToSide(latestSettings.edgePillSide) }
    }

    private fun pushEdgePillUiState() {
        val view = edgePillView ?: return
        val uiState = sessionCoordinator.state.value
        val expanded = uiState.quickBarOpen || uiState.deckDrawerOpen

        view.updateState(
            uiState = uiState,
            settings = resolveEffectiveCameraSettings(latestSettings),
            countdownRemaining = RecordingService.countdownRemaining.value,
            cameraEnabled = cameraOverlayController.isEnabled.value,
            decks = latestDecks,
            activeDeckId = selectedDeckId
        )

        if (expanded != wasMenuExpanded) {
            wasMenuExpanded = expanded
            view.post {
                if (expanded) {
                    alignExpandedPanelOnScreen()
                } else {
                    snapEdgePillToSide(latestSettings.edgePillSide)
                }
            }
        } else if (expanded) {
            view.post { alignExpandedPanelOnScreen() }
        }
    }

    private fun shiftEdgePill(dx: Int, dy: Int) {
        val view = edgePillView ?: return
        val params = edgePillParams ?: return
        val (screenW, screenH) = resolveScreenSize()
        val viewW = if (view.width > 0) view.width else dpToPx(40)
        val viewH = if (view.height > 0) view.height else dpToPx(64)
        val topPad = dpToPx(32)
        val bottomPad = dpToPx(32)
        val maxX = (screenW - viewW).coerceAtLeast(0)
        val maxY = (screenH - viewH - bottomPad).coerceAtLeast(topPad)

        params.x = (params.x + dx).coerceIn(0, maxX)
        params.y = (params.y + dy).coerceIn(topPad, maxY)
        rememberedCollapsedY = params.y
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun reclampEdgePillForCurrentState() {
        val uiState = sessionCoordinator.state.value
        if (uiState.quickBarOpen || uiState.deckDrawerOpen) {
            alignExpandedPanelOnScreen()
        } else {
            snapEdgePillToSide(latestSettings.edgePillSide)
        }
    }

    private fun measureEdgePillDimensions(
        view: EdgePillView,
        screenW: Int,
        screenH: Int,
        fallbackWidthDp: Int,
        fallbackHeightDp: Int
    ): Pair<Int, Int> {
        val needsMeasure = view.isLayoutRequested || view.width == 0 || view.height == 0
        if (needsMeasure) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.AT_MOST)
            )
        }
        val viewW = when {
            needsMeasure && view.measuredWidth > 0 -> view.measuredWidth
            view.width > 0 -> view.width
            view.measuredWidth > 0 -> view.measuredWidth
            else -> dpToPx(fallbackWidthDp)
        }
        val viewH = when {
            needsMeasure && view.measuredHeight > 0 -> view.measuredHeight
            view.height > 0 -> view.height
            view.measuredHeight > 0 -> view.measuredHeight
            else -> dpToPx(fallbackHeightDp)
        }
        return viewW to viewH
    }

    private fun snapEdgePillToSide(side: EdgeSide) {
        val view = edgePillView ?: return
        val params = edgePillParams ?: return
        val (screenW, screenH) = resolveScreenSize()
        val (viewW, viewH) = measureEdgePillDimensions(
            view = view,
            screenW = screenW,
            screenH = screenH,
            fallbackWidthDp = 40,
            fallbackHeightDp = 64
        )
        val clamped = OverlayWindowBounds.clampCollapsedPillPosition(
            screenW = screenW,
            screenH = screenH,
            viewW = viewW,
            viewH = viewH,
            side = side,
            desiredY = rememberedCollapsedY ?: params.y,
            topPad = dpToPx(32),
            bottomPad = dpToPx(32)
        )
        params.x = clamped.x
        params.y = clamped.y
        rememberedCollapsedY = params.y
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun alignExpandedPanelOnScreen() {
        val view = edgePillView ?: return
        val params = edgePillParams ?: return
        val (screenW, screenH) = resolveScreenSize()
        val (viewW, viewH) = measureEdgePillDimensions(
            view = view,
            screenW = screenW,
            screenH = screenH,
            fallbackWidthDp = 308,
            fallbackHeightDp = 320
        )
        val clamped = OverlayWindowBounds.clampExpandedPanelPosition(
            screenW = screenW,
            screenH = screenH,
            viewW = viewW,
            viewH = viewH,
            side = latestSettings.edgePillSide,
            desiredY = rememberedCollapsedY ?: params.y,
            margin = dpToPx(12),
            topPad = dpToPx(36),
            bottomPad = dpToPx(24)
        )
        params.x = clamped.x
        params.y = clamped.y
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun toggleAnnotateModeFromOverlay() {
        val state = sessionCoordinator.state.value
        if (state.quickBarOpen) sessionCoordinator.closeQuickBar()
        if (state.deckDrawerOpen) sessionCoordinator.closeDeckDrawer()
        if (state.annotateMode) {
            sessionCoordinator.exitAnnotateMode()
        } else {
            attachOrShowCanvasWindow()
            sessionCoordinator.enterAnnotateMode()
        }
    }

    private fun attachOrShowCanvasWindow() {
        val existing = annotationOverlayView
        val existingParams = annotationParams
        if (existing != null && existingParams != null) {
            if (existing.isQuickExiting) {
                existing.cancelQuickExit()
                existingParams.alpha = 1.0f
                existingParams.flags = existingParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                runCatching { windowManager.updateViewLayout(existing, existingParams) }
                existing.showDrawModeHint()
                cameraOverlayController.raiseWindowToTop()
                raiseEdgePillToTop()
            }
            return
        }

        val canvasView = AnnotationOverlayView(this).apply {
            updateSettings(latestSettings)
            setActiveTool(sessionCoordinator.state.value.activeTool)
            setPinnedMode(sessionCoordinator.state.value.pinnedMode)
            onExitRequested = {
                sessionCoordinator.exitAnnotateMode()
            }
            onPinModeToggled = { pinned ->
                sessionCoordinator.setPinnedMode(pinned)
                serviceScope.launch(Dispatchers.IO) {
                    dependencies.settingsRepository.update { it.copy(pinModeEnabled = pinned) }
                }
            }
            onToolSelected = { tool ->
                sessionCoordinator.selectTool(tool)
                if (sessionCoordinator.state.value.quickBarOpen) {
                    sessionCoordinator.closeQuickBar()
                }
                if (!sessionCoordinator.state.value.annotateMode) {
                    attachOrShowCanvasWindow()
                    sessionCoordinator.enterAnnotateMode()
                }
            }
            onShapeCommitted = { shape, _ ->
                if (latestSettings.gestureSnapSfxEnabled && shape !is RecognizedShape.FreehandStroke) {
                    val style = if (latestSettings.popSfxStyle != SfxStyle.OFF) {
                        latestSettings.popSfxStyle
                    } else {
                        SfxStyle.CRISP_POP
                    }
                    dependencies.audioCaptureCoordinator.triggerSfx(
                        style = style,
                        volume = latestSettings.popSfxVolume,
                        playLocally = true,
                        mixIntoRecording = latestSettings.includeAppSfxInRecording
                    )
                }
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )

        val added = runCatching { windowManager.addView(canvasView, params) }.isSuccess
        if (added) {
            annotationOverlayView = canvasView
            annotationParams = params
            canvasView.showDrawModeHint()
            cameraOverlayController.raiseWindowToTop()
            raiseEdgePillToTop()
        }
    }

    private fun raiseEdgePillToTop() {
        val pill = edgePillView ?: return
        val params = edgePillParams ?: return
        if (!pill.isAttachedToWindow) return
        try {
            windowManager.removeViewImmediate(pill)
        } catch (_: Throwable) {
            runCatching { windowManager.removeView(pill) }
        }
        val reAdded = runCatching { windowManager.addView(pill, params) }.isSuccess
        if (!reAdded) {
            edgePillView = null
            edgePillParams = null
        }
    }

    private fun detachCanvasAfterQuickExitFade() {
        val view = annotationOverlayView ?: return
        val params = annotationParams
        if (params != null) {
            // Immediately stop intercepting touches and keep window alpha <= 0.8f so Android 12+
            // allows touches through to underlying apps throughout the 200ms fade.
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            params.alpha = 0.75f
            runCatching { windowManager.updateViewLayout(view, params) }
        }
        view.beginQuickExitFade {
            if (annotationOverlayView === view && !sessionCoordinator.state.value.canvasWindowAttached) {
                detachCanvasWindowImmediate()
            }
        }
    }

    private fun detachCanvasWindowImmediate() {
        val view = annotationOverlayView ?: return
        annotationOverlayView = null
        annotationParams = null
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: Throwable) {
            runCatching { windowManager.removeView(view) }
        }
    }

    private fun launchLiveWriter(
        initialCard: CalloutCard? = null,
        initialPinned: Boolean = false
    ) {
        val state = sessionCoordinator.state.value
        val activeDeck = latestDecks.firstOrNull { it.deckId == selectedDeckId } ?: latestDecks.firstOrNull()
        // Open Live Writer BEFORE closing Quick Bar / Deck Drawer so auto-pause holds seamlessly.
        sessionCoordinator.openLiveWriter(latestSettings)
        if (state.quickBarOpen) sessionCoordinator.closeQuickBar()
        if (state.deckDrawerOpen) sessionCoordinator.closeDeckDrawer()

        val intent = LiveWriterActivity.createIntent(
            context = this,
            currentDeckId = activeDeck?.deckId,
            currentDeckTitle = activeDeck?.title,
            autoPauseWhileTyping = latestSettings.autoPauseWhileTyping,
            initialText = initialCard?.text,
            initialAnimation = initialCard?.calloutAnimation,
            initialTheme = initialCard?.cardTheme,
            initialLoop = initialCard?.loopAnimation ?: false,
            initialPinned = initialPinned
        )
        runCatching { startActivity(intent) }
    }

    private fun persistCardToDeck(deckId: String, card: CalloutCard) {
        serviceScope.launch(NonCancellable + Dispatchers.IO) {
            runCatching {
                val existing = dependencies.deckRepository.decks.value.firstOrNull { it.deckId == deckId }
                if (existing != null) {
                    dependencies.deckRepository.appendCard(deckId, card)
                } else if (deckId == QUICK_NOTES_DECK_ID) {
                    dependencies.deckRepository.saveDeck(
                        CalloutDeck(
                            deckId = QUICK_NOTES_DECK_ID,
                            title = "Quick Notes",
                            updatedAt = Instant.now().toString(),
                            cards = listOf(card)
                        )
                    )
                } else {
                    val fallback = dependencies.deckRepository.decks.value.firstOrNull()
                    if (fallback != null) {
                        dependencies.deckRepository.appendCard(fallback.deckId, card)
                    }
                }
            }
        }
    }

    private fun schedulePopAfterUiResume(
        card: CalloutCard,
        delayMs: Long,
        startPinned: Boolean = false
    ) {
        cancelPendingPop()
        if (delayMs <= 0L) {
            popCalloutCard(card, startPinned = startPinned)
        } else {
            val runnable = Runnable {
                pendingPopRunnable = null
                if (_isRunning.value) {
                    popCalloutCard(card, startPinned = startPinned)
                }
            }
            pendingPopRunnable = runnable
            mainHandler.postDelayed(runnable, delayMs)
        }
    }

    private fun cancelPendingPop() {
        pendingPopRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingPopRunnable = null
    }

    private fun popCalloutCard(card: CalloutCard, startPinned: Boolean = false) {
        val clamped = latestSettings.clamped()
        val entitlements = ProLicenseManager.resolveEntitlements(clamped)
        val effectiveAnimation = CalloutTextAnimator.resolveEffectiveAnimation(
            card = card,
            settings = clamped,
            proUnlocked = entitlements.canUseAdvancedTextAnimations
        )
        val effectiveTheme = CalloutTextAnimator.resolveEffectiveTheme(
            card = card,
            settings = clamped,
            proUnlocked = entitlements.canUseTajweedGoldTheme
        )
        val effectiveLoop = (card.loopAnimation || clamped.calloutLoopAnimation) &&
            entitlements.canUseAdvancedTextAnimations
        val effectiveCard = card.copy(
            theme = effectiveTheme.toDeckValue(),
            animation = effectiveAnimation.toDeckValue(),
            loopAnimation = effectiveLoop
        )
        val position = if (effectiveCard.position.isNotBlank()) {
            effectiveCard.cardPosition
        } else {
            clamped.defaultCardPosition
        }
        val (screenW, screenH) = resolveScreenSize()
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        val existing = popUpCalloutView
        val existingParams = popUpCalloutParams
        if (existing != null && existingParams != null) {
            existingParams.flags = flags
            runCatching { windowManager.updateViewLayout(existing, existingParams) }
            existing.showCard(effectiveCard, clamped, entitlements, startPinned = startPinned)
            raiseEdgePillToTop()
        } else {
            val view = PopUpCalloutView(this).apply {
                onDismissed = { detachPopUpCalloutImmediate() }
                onDragBy = { dx, dy -> shiftPopUpCallout(dx, dy) }
                onEditRequested = { activeCard, wasPinned ->
                    launchLiveWriter(initialCard = activeCard, initialPinned = wasPinned)
                }
            }
            val defaultY = when (position) {
                CardPosition.TOP -> dpToPx(64)
                CardPosition.CENTER -> (screenH * 0.42f).roundToInt()
                CardPosition.BOTTOM -> (screenH - dpToPx(200)).coerceAtLeast(dpToPx(64))
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (rememberedCalloutX ?: dpToPx(14)).coerceIn(0, (screenW - dpToPx(220)).coerceAtLeast(0))
                y = (rememberedCalloutY ?: defaultY).coerceIn(dpToPx(36), (screenH - dpToPx(96)).coerceAtLeast(dpToPx(36)))
            }
            val added = runCatching { windowManager.addView(view, params) }.isSuccess
            if (!added) return
            popUpCalloutView = view
            popUpCalloutParams = params
            view.showCard(effectiveCard, clamped, entitlements, startPinned = startPinned)
            view.post { centerCalloutIfFirstShow(view, params) }
            raiseEdgePillToTop()
        }

        dependencies.audioCaptureCoordinator.triggerSfx(
            style = clamped.popSfxStyle,
            volume = clamped.popSfxVolume,
            playLocally = true,
            mixIntoRecording = clamped.includeAppSfxInRecording
        )
    }

    private fun centerCalloutIfFirstShow(view: PopUpCalloutView, params: WindowManager.LayoutParams) {
        if (rememberedCalloutX != null || popUpCalloutView !== view) return
        val (screenW, screenH) = resolveScreenSize()
        val viewW = if (view.width > 0) view.width else dpToPx(260)
        val viewH = if (view.height > 0) view.height else dpToPx(100)
        params.x = ((screenW - viewW) / 2).coerceIn(0, (screenW - viewW).coerceAtLeast(0))
        params.y = params.y.coerceIn(dpToPx(36), (screenH - viewH - dpToPx(28)).coerceAtLeast(dpToPx(36)))
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun shiftPopUpCallout(dx: Int, dy: Int) {
        val view = popUpCalloutView ?: return
        val params = popUpCalloutParams ?: return
        val (screenW, screenH) = resolveScreenSize()
        val viewW = if (view.width > 0) view.width else dpToPx(240)
        val viewH = if (view.height > 0) view.height else dpToPx(90)
        val maxX = (screenW - viewW).coerceAtLeast(0)
        val maxY = (screenH - viewH - dpToPx(12)).coerceAtLeast(dpToPx(24))
        params.x = (params.x + dx).coerceIn(0, maxX)
        params.y = (params.y + dy).coerceIn(dpToPx(24), maxY)
        rememberedCalloutX = params.x
        rememberedCalloutY = params.y
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun detachPopUpCalloutImmediate() {
        val view = popUpCalloutView ?: return
        popUpCalloutView = null
        popUpCalloutParams = null
        view.dismissImmediate()
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: Throwable) {
            runCatching { windowManager.removeView(view) }
        }
    }

    private fun applyCameraLayoutSelection(mode: CameraLayoutMode) {
        val entitlements = ProLicenseManager.resolveEntitlements(latestSettings)
        if (mode != CameraLayoutMode.BUBBLE && !entitlements.canUseReactionCamera) {
            showProCameraRequiredToast()
            if (latestSettings.cameraLayoutMode != CameraLayoutMode.BUBBLE) {
                updateCameraSetting { it.copy(cameraLayoutMode = CameraLayoutMode.BUBBLE) }
            } else {
                pushEdgePillUiState()
            }
            return
        }
        latestSettings = latestSettings.copy(cameraLayoutMode = mode)
        if (cameraOverlayController.isEnabled.value) {
            cameraOverlayController.updateSettings(resolveEffectiveCameraSettings(latestSettings))
        }
        updateCameraSetting { it.copy(cameraLayoutMode = mode) }
        pushEdgePillUiState()
    }

    private fun resolveEffectiveCameraSettings(settings: AppSettings): AppSettings {
        val clamped = settings.clamped()
        val entitlements = ProLicenseManager.resolveEntitlements(clamped)
        return clamped.copy(
            cameraLayoutMode = if (entitlements.canUseReactionCamera) {
                clamped.cameraLayoutMode
            } else {
                CameraLayoutMode.BUBBLE
            },
            cameraBackgroundMode = if (entitlements.canUseAiBackgroundRemoval) {
                clamped.cameraBackgroundMode
            } else {
                BackgroundMode.ORIGINAL
            }
        )
    }

    private fun showProCameraRequiredToast() {
        Toast.makeText(
            this,
            "SmartCast Pro unlocks Reaction Split-Screen & AI Cutout — activate in Home or Settings",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun updateCameraSetting(transform: (AppSettings) -> AppSettings) {
        serviceScope.launch(Dispatchers.IO) {
            dependencies.settingsRepository.update(transform)
        }
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun enableCameraOverlay() {
        if (!hasCameraPermission()) {
            val state = sessionCoordinator.state.value
            if (state.quickBarOpen) sessionCoordinator.closeQuickBar()
            runCatching { startActivity(CameraPermissionActivity.createIntent(this)) }
                .onFailure {
                    Toast.makeText(
                        this,
                        "Grant Camera permission in SmartCast Home first",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!tryStartForeground(includeCamera = true)) {
                Toast.makeText(
                    this,
                    "Could not start camera service — grant Camera permission in App Info",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
        } else {
            foregroundCameraActive = true
        }
        cameraOverlayController.enable(
            settings = resolveEffectiveCameraSettings(latestSettings),
            voiceLevel = dependencies.audioCaptureCoordinator.micVoiceLevel
        )
    }

    private fun disableCameraOverlay() {
        cameraOverlayController.disable()
        if (foregroundCameraActive && _isRunning.value) {
            tryStartForeground(includeCamera = false)
        } else {
            foregroundCameraActive = false
        }
    }

    private fun closeOverlaySessionIfNeeded() {
        if (sessionClosedForShutdown) return
        sessionClosedForShutdown = true
        val currentState = sessionCoordinator.state.value
        val recState = RecordingService.state.value
        if (currentState.autoPausedByUi &&
            !currentState.manualPaused &&
            currentState.recordingState != RecordingState.PAUSED &&
            (recState == RecordingState.PAUSED || recState == RecordingState.RECORDING)
        ) {
            runCatching { startService(RecordingService.resumeIntent(this)) }
        }
        sessionCoordinator.onCloseOverlayRequested()
    }

    private fun shutdownOverlayAndStopSelf() {
        closeOverlaySessionIfNeeded()
        cancelPendingPop()
        detachAllWindows()
        runCatching { cameraOverlayController.disable() }
        foregroundCameraActive = false
        _isRunning.value = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun detachAllWindows() {
        detachCanvasWindowImmediate()
        detachPopUpCalloutImmediate()
        val pill = edgePillView
        edgePillView = null
        edgePillParams = null
        if (pill != null) {
            try {
                windowManager.removeViewImmediate(pill)
            } catch (_: Throwable) {
                runCatching { windowManager.removeView(pill) }
            }
        }
    }

    private fun createFallbackDependencies(): OverlayDependencies {
        val audioCoordinator = AudioCaptureCoordinator()
        if (RecordingService.audioCoordinatorProvider == null) {
            RecordingService.audioCoordinatorProvider = { audioCoordinator }
            installedFallbackAudioProvider = true
        }
        return OverlayDependencies(
            settingsRepository = SettingsRepository.createForContext(applicationContext),
            deckRepository = DeckRepository(File(filesDir, "decks")),
            audioCaptureCoordinator = audioCoordinator
        )
    }

    private fun startForegroundForCurrentState() {
        val wantCamera = foregroundCameraActive && hasCameraPermission()
        if (wantCamera) {
            if (!tryStartForeground(includeCamera = true)) {
                runCatching { cameraOverlayController.disable() }
                tryStartForeground(includeCamera = false)
            }
        } else {
            if (foregroundCameraActive && !hasCameraPermission()) {
                runCatching { cameraOverlayController.disable() }
            }
            tryStartForeground(includeCamera = false)
        }
    }

    private fun tryStartForeground(includeCamera: Boolean): Boolean {
        val fgsType = OverlayFgsTypeResolver.resolve(
            sdkInt = Build.VERSION.SDK_INT,
            includeCamera = includeCamera
        )
        return try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID_OVERLAY,
                buildOverlayNotification(sessionCoordinator.state.value),
                fgsType
            )
            foregroundCameraActive = includeCamera
            true
        } catch (_: SecurityException) {
            if (includeCamera) foregroundCameraActive = false
            false
        } catch (_: IllegalStateException) {
            if (includeCamera) foregroundCameraActive = false
            false
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_OVERLAY,
            "Presenter Overlay",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Persistent floating controls, annotations, and callout cards"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun updateOverlayNotification(uiState: OverlayUiState) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.notify(NOTIFICATION_ID_OVERLAY, buildOverlayNotification(uiState))
        }
    }

    private fun buildOverlayNotification(uiState: OverlayUiState): Notification {
        val subtitle = when {
            uiState.annotateMode -> "Annotate Mode active — tap pill or Done to exit"
            uiState.recordingState == RecordingState.RECORDING -> "Recording active — Edge Pill ready"
            uiState.recordingState == RecordingState.PAUSED -> "Recording paused — Edge Pill ready"
            else -> "Floating Edge Pill ready over any app"
        }
        val annotateLabel = if (uiState.annotateMode) "Exit Draw" else "Annotate"

        val builder = NotificationCompat.Builder(this, CHANNEL_OVERLAY)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("SmartCast Overlay")
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                android.R.drawable.ic_menu_edit,
                annotateLabel,
                servicePendingIntent(REQ_TOGGLE_ANNOTATE, toggleAnnotateIntent(this))
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Close Overlay",
                servicePendingIntent(REQ_CLOSE_OVERLAY, stopIntent(this))
            )

        packageManager.getLaunchIntentForPackage(packageName)?.let { launchIntent ->
            val contentPi = PendingIntent.getActivity(
                this,
                REQ_OPEN_APP,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setContentIntent(contentPi)
        }

        return builder.build()
    }

    private fun servicePendingIntent(requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun resolveScreenSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay?.getRealMetrics(metrics)
        if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
            return metrics.widthPixels to metrics.heightPixels
        }
        val resMetrics = resources.displayMetrics
        return resMetrics.widthPixels.coerceAtLeast(720) to resMetrics.heightPixels.coerceAtLeast(1280)
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).roundToInt()

    companion object {
        internal const val QUICK_NOTES_DECK_ID = "quick-notes"

        private const val ACTION_START = "com.presentercast.overlay.action.START"
        private const val ACTION_STOP = "com.presentercast.overlay.action.STOP"
        private const val ACTION_TOGGLE_ANNOTATE = "com.presentercast.overlay.action.TOGGLE_ANNOTATE"
        private const val ACTION_POP_LIVE_CALLOUT = "com.presentercast.overlay.action.POP_LIVE_CALLOUT"
        private const val ACTION_LIVE_WRITER_CLOSED = "com.presentercast.overlay.action.LIVE_WRITER_CLOSED"
        private const val ACTION_ENABLE_CAMERA = "com.presentercast.overlay.action.ENABLE_CAMERA"

        private const val EXTRA_CALLOUT_TEXT = "extra_callout_text"
        private const val EXTRA_SAVE_TO_DECK_ID = "extra_save_to_deck_id"
        private const val EXTRA_CALLOUT_ANIMATION = "extra_callout_animation"
        private const val EXTRA_CALLOUT_THEME = "extra_callout_theme"
        private const val EXTRA_CALLOUT_LOOP = "extra_callout_loop"
        private const val EXTRA_CALLOUT_PINNED = "extra_callout_pinned"

        private const val CHANNEL_OVERLAY = "presentercast_overlay_active"
        private const val NOTIFICATION_ID_OVERLAY = 2000

        private const val REQ_TOGGLE_ANNOTATE = 201
        private const val REQ_CLOSE_OVERLAY = 202
        private const val REQ_OPEN_APP = 203

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        @Volatile
        var coordinatorProvider: (() -> OverlayDependencies)? = null

        fun startIntent(context: Context): Intent =
            Intent(context, PresenterOverlayService::class.java).apply {
                action = ACTION_START
            }

        fun stopIntent(context: Context): Intent =
            Intent(context, PresenterOverlayService::class.java).apply {
                action = ACTION_STOP
            }

        fun popLiveCalloutIntent(
            context: Context,
            text: String,
            saveToDeckId: String?,
            animation: CalloutAnimation? = null,
            theme: CardTheme? = null,
            loopAnimation: Boolean = false,
            pinned: Boolean = false
        ): Intent = Intent(context, PresenterOverlayService::class.java).apply {
            action = ACTION_POP_LIVE_CALLOUT
            putExtra(EXTRA_CALLOUT_TEXT, text)
            putExtra(EXTRA_SAVE_TO_DECK_ID, saveToDeckId)
            if (animation != null) putExtra(EXTRA_CALLOUT_ANIMATION, animation.name)
            if (theme != null) putExtra(EXTRA_CALLOUT_THEME, theme.name)
            putExtra(EXTRA_CALLOUT_LOOP, loopAnimation)
            putExtra(EXTRA_CALLOUT_PINNED, pinned)
        }

        fun liveWriterClosedIntent(context: Context): Intent =
            Intent(context, PresenterOverlayService::class.java).apply {
                action = ACTION_LIVE_WRITER_CLOSED
            }

        fun enableCameraIntent(context: Context): Intent =
            Intent(context, PresenterOverlayService::class.java).apply {
                action = ACTION_ENABLE_CAMERA
            }

        private fun toggleAnnotateIntent(context: Context): Intent =
            Intent(context, PresenterOverlayService::class.java).apply {
                action = ACTION_TOGGLE_ANNOTATE
            }
    }
}
