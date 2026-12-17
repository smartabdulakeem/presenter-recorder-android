package com.presentercast.overlay

import com.presentercast.annotation.AnnotationTool
import com.presentercast.recording.RecordingState
import com.presentercast.settings.AppSettings
import com.presentercast.settings.EdgeSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlaySessionCoordinatorTest {

    private class Harness {
        var pauseCalls = 0
        var resumeCalls = 0
        var detachCanvasCalls = 0

        val coordinator = OverlaySessionCoordinator(
            onPauseRecording = { pauseCalls++ },
            onResumeRecording = { resumeCalls++ },
            onDetachCanvasAfterFade = { detachCanvasCalls++ }
        )
    }

    @Test
    fun exitingAnnotateModeAlwaysDetachesCanvasWindow() {
        val h = Harness()
        h.coordinator.startOverlay()

        h.coordinator.enterAnnotateMode()
        assertTrue(h.coordinator.state.value.annotateMode)
        assertTrue(h.coordinator.state.value.canvasWindowAttached)
        assertEquals(0, h.detachCanvasCalls)

        h.coordinator.exitAnnotateMode()
        assertFalse(h.coordinator.state.value.annotateMode)
        assertFalse(h.coordinator.state.value.canvasWindowAttached)
        assertEquals(1, h.detachCanvasCalls)

        // Idempotent second exit should not emit a duplicate detach
        h.coordinator.exitAnnotateMode()
        assertEquals(1, h.detachCanvasCalls)
    }

    @Test
    fun autoPauseOnMenuPausesRecordingAndResumesOnClose() {
        val h = Harness()
        val settings = AppSettings(autoPauseOnMenu = true)
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)

        // Deck Drawer
        h.coordinator.openDeckDrawer(settings)
        assertTrue(h.coordinator.state.value.deckDrawerOpen)
        assertTrue(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.PAUSED, h.coordinator.state.value.recordingState)
        assertEquals(1, h.pauseCalls)
        assertEquals(0, h.resumeCalls)

        h.coordinator.closeDeckDrawer()
        assertFalse(h.coordinator.state.value.deckDrawerOpen)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)
        assertEquals(1, h.resumeCalls)

        // Quick Bar
        h.coordinator.openQuickBar(settings)
        assertTrue(h.coordinator.state.value.quickBarOpen)
        assertTrue(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.PAUSED, h.coordinator.state.value.recordingState)
        assertEquals(2, h.pauseCalls)

        h.coordinator.closeQuickBar()
        assertFalse(h.coordinator.state.value.quickBarOpen)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)
        assertEquals(2, h.resumeCalls)
    }

    @Test
    fun closingMenuDoesNotResumeManualPause() {
        val h = Harness()
        val settings = AppSettings(autoPauseOnMenu = true, autoPauseWhileTyping = true)
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)

        h.coordinator.onManualPause()
        assertTrue(h.coordinator.state.value.manualPaused)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.PAUSED, h.coordinator.state.value.recordingState)
        assertEquals(1, h.pauseCalls)

        h.coordinator.openDeckDrawer(settings)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(1, h.pauseCalls)

        h.coordinator.closeDeckDrawer()
        assertEquals(0, h.resumeCalls)
        assertTrue(h.coordinator.state.value.manualPaused)
        assertEquals(RecordingState.PAUSED, h.coordinator.state.value.recordingState)

        h.coordinator.openQuickBar(settings)
        h.coordinator.closeQuickBar()
        assertEquals(0, h.resumeCalls)
        assertTrue(h.coordinator.state.value.manualPaused)

        h.coordinator.openLiveWriter(settings)
        h.coordinator.closeLiveWriter()
        assertEquals(0, h.resumeCalls)
        assertTrue(h.coordinator.state.value.manualPaused)

        // Only explicit manual resume resumes recording
        h.coordinator.onManualResume()
        assertEquals(1, h.resumeCalls)
        assertFalse(h.coordinator.state.value.manualPaused)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)
    }

    @Test
    fun autoPauseWhileTypingRespectsSettingToggle() {
        val h = Harness()
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)

        // Live-Type Mode (autoPauseWhileTyping = false)
        val liveTypeSettings = AppSettings(autoPauseWhileTyping = false)
        h.coordinator.openLiveWriter(liveTypeSettings)
        assertTrue(h.coordinator.state.value.liveWriterOpen)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)
        assertEquals(0, h.pauseCalls)

        h.coordinator.closeLiveWriter()
        assertFalse(h.coordinator.state.value.liveWriterOpen)
        assertEquals(0, h.resumeCalls)

        // Auto-Pause While Typing (autoPauseWhileTyping = true)
        val autoPauseSettings = AppSettings(autoPauseWhileTyping = true)
        h.coordinator.openLiveWriter(autoPauseSettings)
        assertTrue(h.coordinator.state.value.liveWriterOpen)
        assertTrue(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.PAUSED, h.coordinator.state.value.recordingState)
        assertEquals(1, h.pauseCalls)

        h.coordinator.closeLiveWriter()
        assertFalse(h.coordinator.state.value.liveWriterOpen)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)
        assertEquals(1, h.resumeCalls)
    }

    @Test
    fun stopRecordingKeepsOverlayActiveWhileCloseOverlayShutsDownAll() {
        val h = Harness()
        val settings = AppSettings(autoPauseOnMenu = true)
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)
        h.coordinator.openQuickBar(settings)
        h.coordinator.enterAnnotateMode()

        h.coordinator.onRecordingStopped()
        assertTrue(h.coordinator.state.value.overlayActive)
        assertEquals(RecordingState.IDLE, h.coordinator.state.value.recordingState)
        assertFalse(h.coordinator.state.value.manualPaused)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertTrue(h.coordinator.state.value.canvasWindowAttached)
        assertEquals(0, h.detachCanvasCalls)

        h.coordinator.onCloseOverlayRequested()
        assertFalse(h.coordinator.state.value.overlayActive)
        assertFalse(h.coordinator.state.value.quickBarOpen)
        assertFalse(h.coordinator.state.value.deckDrawerOpen)
        assertFalse(h.coordinator.state.value.liveWriterOpen)
        assertFalse(h.coordinator.state.value.annotateMode)
        assertFalse(h.coordinator.state.value.canvasWindowAttached)
        assertEquals(1, h.detachCanvasCalls)
    }

    @Test
    fun switchingFromQuickBarToDeckDrawerKeepsSingleAutoPauseUntilAllMenusClosed() {
        val h = Harness()
        val settings = AppSettings(autoPauseOnMenu = true)
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)

        h.coordinator.openQuickBar(settings)
        assertEquals(1, h.pauseCalls)
        assertEquals(0, h.resumeCalls)
        assertTrue(h.coordinator.state.value.autoPausedByUi)

        h.coordinator.openDeckDrawer(settings)
        assertEquals(1, h.pauseCalls)
        assertEquals(0, h.resumeCalls)
        assertTrue(h.coordinator.state.value.quickBarOpen)
        assertTrue(h.coordinator.state.value.deckDrawerOpen)
        assertTrue(h.coordinator.state.value.autoPausedByUi)

        h.coordinator.closeQuickBar()
        assertFalse(h.coordinator.state.value.quickBarOpen)
        assertTrue(h.coordinator.state.value.deckDrawerOpen)
        assertTrue(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.PAUSED, h.coordinator.state.value.recordingState)
        assertEquals(0, h.resumeCalls)

        h.coordinator.closeDeckDrawer()
        assertFalse(h.coordinator.state.value.deckDrawerOpen)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)
        assertEquals(1, h.resumeCalls)
    }

    @Test
    fun manualPauseWhileAutoPausedPreventsResumeWhenMenuCloses() {
        val h = Harness()
        val settings = AppSettings(autoPauseOnMenu = true)
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)

        h.coordinator.openQuickBar(settings)
        assertTrue(h.coordinator.state.value.autoPausedByUi)
        assertEquals(1, h.pauseCalls)

        h.coordinator.onManualPause()
        assertTrue(h.coordinator.state.value.manualPaused)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(1, h.pauseCalls)

        h.coordinator.closeQuickBar()
        assertEquals(0, h.resumeCalls)
        assertTrue(h.coordinator.state.value.manualPaused)
        assertEquals(RecordingState.PAUSED, h.coordinator.state.value.recordingState)
    }

    @Test
    fun openingMenusWhileIdleNeverInvokesPauseOrResume() {
        val h = Harness()
        val settings = AppSettings(autoPauseOnMenu = true, autoPauseWhileTyping = true)
        h.coordinator.startOverlay()

        h.coordinator.openQuickBar(settings)
        h.coordinator.openDeckDrawer(settings)
        h.coordinator.openLiveWriter(settings)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(0, h.pauseCalls)

        h.coordinator.closeQuickBar()
        h.coordinator.closeDeckDrawer()
        h.coordinator.closeLiveWriter()
        assertEquals(0, h.resumeCalls)
    }

    @Test
    fun toolAndPinStateUpdateCleanly() {
        val h = Harness()
        h.coordinator.selectTool(AnnotationTool.CIRCLE_ARROW)
        h.coordinator.setPinnedMode(true)
        assertEquals(AnnotationTool.CIRCLE_ARROW, h.coordinator.state.value.activeTool)
        assertTrue(h.coordinator.state.value.pinnedMode)
    }

    @Test
    fun stoppingRecordingWhileMenuIsAutoPausedNeverResumesOnMenuClose() {
        val h = Harness()
        val settings = AppSettings(autoPauseOnMenu = true)
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)

        h.coordinator.openQuickBar(settings)
        assertTrue(h.coordinator.state.value.autoPausedByUi)
        assertEquals(1, h.pauseCalls)

        h.coordinator.onRecordingStopped()
        h.coordinator.closeQuickBar()
        assertEquals(0, h.resumeCalls)
        assertEquals(RecordingState.IDLE, h.coordinator.state.value.recordingState)
        assertTrue(h.coordinator.state.value.overlayActive)
    }

    @Test
    fun stalePausedAfterMenuCloseWhileResumeInFlightDoesNotLatchManualPause() {
        val h = Harness()
        val settings = AppSettings(autoPauseOnMenu = true)
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)

        // Open and immediately close menu before RecordingService echoes PAUSED.
        h.coordinator.openQuickBar(settings)
        assertEquals(1, h.pauseCalls)
        h.coordinator.closeQuickBar()
        assertEquals(1, h.resumeCalls)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)

        // Stale PAUSED from the queued pauseIntent arrives after closeQuickBar().
        h.coordinator.syncRecordingState(RecordingState.PAUSED)
        assertFalse(h.coordinator.state.value.manualPaused)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)

        // Queued resumeIntent completes and emits RECORDING.
        h.coordinator.syncRecordingState(RecordingState.RECORDING)
        assertFalse(h.coordinator.state.value.manualPaused)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)

        // Subsequent external PAUSED (e.g., notification Pause) still latches manualPaused properly.
        h.coordinator.syncRecordingState(RecordingState.PAUSED)
        assertTrue(h.coordinator.state.value.manualPaused)
        assertEquals(RecordingState.PAUSED, h.coordinator.state.value.recordingState)
    }

    @Test
    fun stalePausedAfterManualResumeWhileInFlightDoesNotRelatchManualPause() {
        val h = Harness()
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)

        h.coordinator.onManualPause()
        assertEquals(1, h.pauseCalls)
        h.coordinator.onManualResume()
        assertEquals(1, h.resumeCalls)

        // Stale PAUSED arrives from earlier pauseIntent while manual resume is in flight.
        h.coordinator.syncRecordingState(RecordingState.PAUSED)
        assertFalse(h.coordinator.state.value.manualPaused)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)
    }

    @Test
    fun closingOverlayWhileAutoPausedResumesRecordingAndManualPauseStaysPaused() {
        val h = Harness()
        val settings = AppSettings(autoPauseOnMenu = true)
        h.coordinator.startOverlay()
        h.coordinator.syncRecordingState(RecordingState.RECORDING)

        // Closing overlay while auto-paused (e.g., via MainActivity Stop or Service.onDestroy) must resume.
        h.coordinator.openQuickBar(settings)
        assertTrue(h.coordinator.state.value.autoPausedByUi)
        assertEquals(1, h.pauseCalls)
        assertEquals(0, h.resumeCalls)

        h.coordinator.onCloseOverlayRequested()
        assertFalse(h.coordinator.state.value.overlayActive)
        assertFalse(h.coordinator.state.value.autoPausedByUi)
        assertEquals(RecordingState.RECORDING, h.coordinator.state.value.recordingState)
        assertEquals(1, h.resumeCalls)

        // Idempotent repeat call does not emit duplicate resume.
        h.coordinator.onCloseOverlayRequested()
        assertEquals(1, h.resumeCalls)

        // Closing overlay while manually paused must NOT auto-resume.
        h.coordinator.startOverlay()
        h.coordinator.onManualPause()
        h.coordinator.openQuickBar(settings)
        h.coordinator.onCloseOverlayRequested()
        assertEquals(1, h.resumeCalls)
        assertTrue(h.coordinator.state.value.manualPaused)
        assertEquals(RecordingState.PAUSED, h.coordinator.state.value.recordingState)
    }

    @Test
    fun overlayWindowBoundsClampsAcrossRotationAndSubmenuExpansion() {
        // Portrait (1080x2400) -> Landscape (2400x1080) preserves right edge and clamps Y.
        val landscapeRightPill = OverlayWindowBounds.clampCollapsedPillPosition(
            screenW = 2400,
            screenH = 1080,
            viewW = 120,
            viewH = 192,
            side = EdgeSide.RIGHT,
            desiredY = 2000,
            topPad = 96,
            bottomPad = 96
        )
        assertEquals(2400 - 120, landscapeRightPill.x)
        assertEquals(1080 - 192 - 96, landscapeRightPill.y)

        // Left edge stays at x=0 and clamps Y above minimum topPad.
        val portraitLeftPill = OverlayWindowBounds.clampCollapsedPillPosition(
            screenW = 1080,
            screenH = 2400,
            viewW = 120,
            viewH = 192,
            side = EdgeSide.LEFT,
            desiredY = 12,
            topPad = 96,
            bottomPad = 96
        )
        assertEquals(0, portraitLeftPill.x)
        assertEquals(96, portraitLeftPill.y)

        // Quick Bar near bottom re-clamps Y upward when Tools / Camera submenu expands.
        val collapsedSubmenuPanel = OverlayWindowBounds.clampExpandedPanelPosition(
            screenW = 1080,
            screenH = 2400,
            viewW = 924,
            viewH = 700,
            side = EdgeSide.RIGHT,
            desiredY = 1500,
            margin = 36,
            topPad = 108,
            bottomPad = 72
        )
        assertEquals(1500, collapsedSubmenuPanel.y)

        val expandedSubmenuPanel = OverlayWindowBounds.clampExpandedPanelPosition(
            screenW = 1080,
            screenH = 2400,
            viewW = 924,
            viewH = 1300,
            side = EdgeSide.RIGHT,
            desiredY = 1500,
            margin = 36,
            topPad = 108,
            bottomPad = 72
        )
        assertEquals(2400 - 1300 - 72, expandedSubmenuPanel.y)
        assertEquals(1080 - 924 - 36, expandedSubmenuPanel.x)

        // Camera bubble clamps cleanly on Portrait <-> Landscape rotation.
        val rotatedLandscapeCam = OverlayWindowBounds.clampCameraBubblePosition(
            screenW = 2400,
            screenH = 1080,
            viewW = 360,
            viewH = 360,
            desiredX = 600,
            desiredY = 1900
        )
        assertEquals(600, rotatedLandscapeCam.x)
        assertEquals(1080 - 360, rotatedLandscapeCam.y)

        val rotatedBackPortraitCam = OverlayWindowBounds.clampCameraBubblePosition(
            screenW = 1080,
            screenH = 2400,
            viewW = 360,
            viewH = 360,
            desiredX = 1900,
            desiredY = 400
        )
        assertEquals(1080 - 360, rotatedBackPortraitCam.x)
        assertEquals(400, rotatedBackPortraitCam.y)
    }

    @Test
    fun android11Through13RequiresCameraForegroundServiceTypeWhenCameraEnabled() {
        // API 29: no typed FGS constant required
        assertEquals(0, OverlayFgsTypeResolver.resolve(sdkInt = 29, includeCamera = true))
        // API 30-33 (including Android 13 = API 33): FOREGROUND_SERVICE_TYPE_CAMERA (64) required!
        assertEquals(
            OverlayFgsTypeResolver.FGS_TYPE_CAMERA,
            OverlayFgsTypeResolver.resolve(sdkInt = 33, includeCamera = true)
        )
        assertEquals(0, OverlayFgsTypeResolver.resolve(sdkInt = 33, includeCamera = false))
        // API 34+: SPECIAL_USE alone or SPECIAL_USE | CAMERA
        assertEquals(
            OverlayFgsTypeResolver.FGS_TYPE_SPECIAL_USE,
            OverlayFgsTypeResolver.resolve(sdkInt = 34, includeCamera = false)
        )
        assertEquals(
            OverlayFgsTypeResolver.FGS_TYPE_SPECIAL_USE or OverlayFgsTypeResolver.FGS_TYPE_CAMERA,
            OverlayFgsTypeResolver.resolve(sdkInt = 34, includeCamera = true)
        )
    }
}
