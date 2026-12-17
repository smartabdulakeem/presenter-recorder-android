package com.presentercast.overlay

import com.presentercast.annotation.AnnotationTool
import com.presentercast.recording.RecordingState
import com.presentercast.settings.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure-Kotlin Android foreground service type resolver for [PresenterOverlayService].
 * Android 11-13 (API 30-33) already require `FOREGROUND_SERVICE_TYPE_CAMERA` for background
 * camera access; Android 14+ (API 34+) additionally requires `FOREGROUND_SERVICE_TYPE_SPECIAL_USE`.
 */
object OverlayFgsTypeResolver {
    const val FGS_TYPE_CAMERA: Int = 64 // ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
    const val FGS_TYPE_SPECIAL_USE: Int = 1073741824 // ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE

    fun resolve(sdkInt: Int, includeCamera: Boolean): Int = when {
        sdkInt >= 34 -> if (includeCamera) FGS_TYPE_SPECIAL_USE or FGS_TYPE_CAMERA else FGS_TYPE_SPECIAL_USE
        sdkInt >= 30 -> if (includeCamera) FGS_TYPE_CAMERA else 0
        else -> 0
    }
}

/**
 * Immutable UI and session state for [PresenterOverlayService] and its multi-window overlays.
 */
data class OverlayUiState(
    val overlayActive: Boolean = false,
    val quickBarOpen: Boolean = false,
    val deckDrawerOpen: Boolean = false,
    val liveWriterOpen: Boolean = false,
    val annotateMode: Boolean = false,
    val canvasWindowAttached: Boolean = false,
    val activeTool: AnnotationTool = AnnotationTool.SMART_AUTO,
    val pinnedMode: Boolean = false,
    val recordingState: RecordingState = RecordingState.IDLE,
    val manualPaused: Boolean = false,
    val autoPausedByUi: Boolean = false
)

/**
 * Pure-Kotlin state machine coordinating floating overlay windows, Android 12+ canvas detach
 * guarantees, and auto-pause vs manual-pause safety across menus and the live writer.
 */
class OverlaySessionCoordinator(
    private val onPauseRecording: () -> Unit,
    private val onResumeRecording: () -> Unit,
    private val onDetachCanvasAfterFade: () -> Unit
) {

    private enum class AutoPauseSurface {
        QUICK_BAR,
        DECK_DRAWER,
        LIVE_WRITER
    }

    private val lock = Any()
    private val activeAutoPauseHolds = mutableSetOf<AutoPauseSurface>()
    private var unackedPauseCount = 0
    private var stalePauseIgnoreCount = 0

    private val _state = MutableStateFlow(OverlayUiState())
    val state: StateFlow<OverlayUiState> = _state.asStateFlow()

    fun startOverlay() {
        synchronized(lock) {
            val current = _state.value
            if (current.overlayActive) return
            activeAutoPauseHolds.clear()
            unackedPauseCount = 0
            stalePauseIgnoreCount = 0
            _state.value = current.copy(
                overlayActive = true,
                quickBarOpen = false,
                deckDrawerOpen = false,
                liveWriterOpen = false,
                annotateMode = false,
                canvasWindowAttached = false,
                autoPausedByUi = false
            )
        }
    }

    fun syncRecordingState(recordingState: RecordingState) {
        synchronized(lock) {
            val current = _state.value
            when (recordingState) {
                RecordingState.IDLE,
                RecordingState.COUNTDOWN,
                RecordingState.RECORDING -> {
                    activeAutoPauseHolds.clear()
                    unackedPauseCount = 0
                    stalePauseIgnoreCount = 0
                    _state.value = current.copy(
                        recordingState = recordingState,
                        manualPaused = false,
                        autoPausedByUi = false
                    )
                }

                RecordingState.PAUSED -> {
                    when {
                        current.autoPausedByUi -> {
                            if (unackedPauseCount > 0) unackedPauseCount--
                            _state.value = current.copy(
                                recordingState = RecordingState.PAUSED,
                                manualPaused = false
                            )
                        }

                        current.manualPaused -> {
                            if (unackedPauseCount > 0) unackedPauseCount--
                            _state.value = current.copy(
                                recordingState = RecordingState.PAUSED
                            )
                        }

                        stalePauseIgnoreCount > 0 -> {
                            // Ignore stale PAUSED from an earlier pauseIntent already superseded by an
                            // in-flight resumeIntent so recording does not get latched into manualPaused.
                            stalePauseIgnoreCount--
                        }

                        else -> {
                            activeAutoPauseHolds.clear()
                            _state.value = current.copy(
                                recordingState = RecordingState.PAUSED,
                                manualPaused = true,
                                autoPausedByUi = false
                            )
                        }
                    }
                }
            }
        }
    }

    fun enterAnnotateMode() {
        synchronized(lock) {
            val current = _state.value
            if (current.annotateMode && current.canvasWindowAttached) return
            _state.value = current.copy(
                annotateMode = true,
                canvasWindowAttached = true
            )
        }
    }

    fun exitAnnotateMode() {
        val shouldDetach = synchronized(lock) {
            val current = _state.value
            if (!current.annotateMode && !current.canvasWindowAttached) {
                false
            } else {
                _state.value = current.copy(
                    annotateMode = false,
                    canvasWindowAttached = false
                )
                true
            }
        }
        if (shouldDetach) {
            onDetachCanvasAfterFade()
        }
    }

    fun selectTool(tool: AnnotationTool) {
        synchronized(lock) {
            _state.value = _state.value.copy(activeTool = tool)
        }
    }

    fun setPinnedMode(pinned: Boolean) {
        synchronized(lock) {
            _state.value = _state.value.copy(pinnedMode = pinned)
        }
    }

    fun openQuickBar(settings: AppSettings) {
        openAutoPauseSurface(
            surface = AutoPauseSurface.QUICK_BAR,
            shouldAutoPause = settings.autoPauseOnMenu
        ) { it.copy(quickBarOpen = true) }
    }

    fun closeQuickBar() {
        closeAutoPauseSurface(AutoPauseSurface.QUICK_BAR) { it.copy(quickBarOpen = false) }
    }

    fun openDeckDrawer(settings: AppSettings) {
        openAutoPauseSurface(
            surface = AutoPauseSurface.DECK_DRAWER,
            shouldAutoPause = settings.autoPauseOnMenu
        ) { it.copy(deckDrawerOpen = true) }
    }

    fun closeDeckDrawer() {
        closeAutoPauseSurface(AutoPauseSurface.DECK_DRAWER) { it.copy(deckDrawerOpen = false) }
    }

    fun openLiveWriter(settings: AppSettings) {
        openAutoPauseSurface(
            surface = AutoPauseSurface.LIVE_WRITER,
            shouldAutoPause = settings.autoPauseWhileTyping
        ) { it.copy(liveWriterOpen = true) }
    }

    fun closeLiveWriter() {
        closeAutoPauseSurface(AutoPauseSurface.LIVE_WRITER) { it.copy(liveWriterOpen = false) }
    }

    fun onManualPause() {
        val shouldInvokePause = synchronized(lock) {
            val current = _state.value
            when {
                current.recordingState == RecordingState.RECORDING -> {
                    activeAutoPauseHolds.clear()
                    unackedPauseCount++
                    _state.value = current.copy(
                        recordingState = RecordingState.PAUSED,
                        manualPaused = true,
                        autoPausedByUi = false
                    )
                    true
                }

                current.recordingState == RecordingState.PAUSED && current.autoPausedByUi -> {
                    // Upgrade an existing UI auto-pause to an explicit manual pause so closing menus
                    // never overrides the user's decision to stay paused.
                    activeAutoPauseHolds.clear()
                    _state.value = current.copy(
                        manualPaused = true,
                        autoPausedByUi = false
                    )
                    false
                }

                else -> false
            }
        }
        if (shouldInvokePause) {
            onPauseRecording()
        }
    }

    fun onManualResume() {
        val shouldInvokeResume = synchronized(lock) {
            val current = _state.value
            if (current.recordingState == RecordingState.PAUSED) {
                activeAutoPauseHolds.clear()
                stalePauseIgnoreCount += unackedPauseCount
                unackedPauseCount = 0
                _state.value = current.copy(
                    recordingState = RecordingState.RECORDING,
                    manualPaused = false,
                    autoPausedByUi = false
                )
                true
            } else {
                false
            }
        }
        if (shouldInvokeResume) {
            onResumeRecording()
        }
    }

    fun onRecordingStopped() {
        synchronized(lock) {
            activeAutoPauseHolds.clear()
            unackedPauseCount = 0
            stalePauseIgnoreCount = 0
            _state.value = _state.value.copy(
                recordingState = RecordingState.IDLE,
                manualPaused = false,
                autoPausedByUi = false
            )
        }
    }

    fun onCloseOverlayRequested() {
        var shouldResume = false
        val shouldDetach = synchronized(lock) {
            val current = _state.value
            val detach = current.annotateMode || current.canvasWindowAttached
            shouldResume = current.autoPausedByUi &&
                !current.manualPaused &&
                current.recordingState == RecordingState.PAUSED
            activeAutoPauseHolds.clear()
            if (shouldResume) {
                stalePauseIgnoreCount += unackedPauseCount
            } else {
                stalePauseIgnoreCount = 0
            }
            unackedPauseCount = 0
            _state.value = current.copy(
                overlayActive = false,
                quickBarOpen = false,
                deckDrawerOpen = false,
                liveWriterOpen = false,
                annotateMode = false,
                canvasWindowAttached = false,
                recordingState = if (shouldResume) RecordingState.RECORDING else current.recordingState,
                autoPausedByUi = false
            )
            detach
        }
        if (shouldResume) {
            onResumeRecording()
        }
        if (shouldDetach) {
            onDetachCanvasAfterFade()
        }
    }

    private fun openAutoPauseSurface(
        surface: AutoPauseSurface,
        shouldAutoPause: Boolean,
        markOpen: (OverlayUiState) -> OverlayUiState
    ) {
        val shouldInvokePause = synchronized(lock) {
            val current = _state.value
            var next = markOpen(current)
            var triggerPause = false

            if (shouldAutoPause && !current.manualPaused) {
                val canHoldAutoPause = current.recordingState == RecordingState.RECORDING ||
                    (current.recordingState == RecordingState.PAUSED && current.autoPausedByUi)
                if (canHoldAutoPause) {
                    activeAutoPauseHolds.add(surface)
                    if (!current.autoPausedByUi && current.recordingState == RecordingState.RECORDING) {
                        triggerPause = true
                        unackedPauseCount++
                    }
                    next = next.copy(
                        recordingState = RecordingState.PAUSED,
                        autoPausedByUi = true
                    )
                }
            }
            _state.value = next
            triggerPause
        }
        if (shouldInvokePause) {
            onPauseRecording()
        }
    }

    private fun closeAutoPauseSurface(
        surface: AutoPauseSurface,
        markClosed: (OverlayUiState) -> OverlayUiState
    ) {
        val shouldInvokeResume = synchronized(lock) {
            val current = _state.value
            val wasHeld = activeAutoPauseHolds.remove(surface)
            var next = markClosed(current)
            val triggerResume = wasHeld &&
                current.autoPausedByUi &&
                activeAutoPauseHolds.isEmpty() &&
                !current.manualPaused &&
                current.recordingState == RecordingState.PAUSED

            if (triggerResume) {
                stalePauseIgnoreCount += unackedPauseCount
                unackedPauseCount = 0
                next = next.copy(
                    recordingState = RecordingState.RECORDING,
                    autoPausedByUi = false
                )
            }
            _state.value = next
            triggerResume
        }
        if (shouldInvokeResume) {
            onResumeRecording()
        }
    }
}
