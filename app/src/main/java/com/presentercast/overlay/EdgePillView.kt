package com.presentercast.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.presentercast.annotation.AnnotationTool
import com.presentercast.decks.CalloutCard
import com.presentercast.decks.CalloutDeck
import com.presentercast.recording.RecordingState
import com.presentercast.settings.AppSettings
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.CameraLayoutMode
import com.presentercast.settings.CameraRingStyle
import com.presentercast.settings.CameraShape
import com.presentercast.settings.CameraSizePreset
import com.presentercast.settings.EdgeSide
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Persistent tiny `WRAP_CONTENT` floating Edge Pill (Window 1) with configurable idle opacity,
 * vertical drag + left/right edge snap, single-tap Quick Bar, long-press Annotate Mode toggle,
 * inline 13-tool picker, Quick Camera Menu, Saved Notes drawer, and countdown badge.
 */
class EdgePillView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onPillTapped: (() -> Unit)? = null
    var onPillLongPressed: (() -> Unit)? = null
    var onQuickDrawTapped: (() -> Unit)? = null
    var onQuickWriteTapped: (() -> Unit)? = null
    var onQuickCameraTapped: (() -> Unit)? = null
    var onDragDelta: ((dx: Int, dy: Int) -> Unit)? = null
    var onDragFinished: ((rawCenterX: Float) -> Unit)? = null
    var onOutsideTouch: (() -> Unit)? = null
    var onPanelSizeChanged: (() -> Unit)? = null

    var onRecordClicked: (() -> Unit)? = null
    var onPauseClicked: (() -> Unit)? = null
    var onResumeClicked: (() -> Unit)? = null
    var onStopClicked: (() -> Unit)? = null
    var onAnnotateToggleClicked: (() -> Unit)? = null
    var onToolSelected: ((AnnotationTool) -> Unit)? = null
    var onPinModeToggled: ((Boolean) -> Unit)? = null
    var onOpenDeckDrawerClicked: (() -> Unit)? = null
    var onLiveWriteClicked: (() -> Unit)? = null
    var onCloseMenuClicked: (() -> Unit)? = null
    var onCloseOverlayClicked: (() -> Unit)? = null

    var onDeckSelected: ((String) -> Unit)? = null
    var onCardSelected: ((CalloutCard) -> Unit)? = null

    var onCameraToggleClicked: (() -> Unit)? = null
    var onCameraFacingToggleClicked: (() -> Unit)? = null
    var onCameraLayoutSelected: ((CameraLayoutMode) -> Unit)? = null
    var onCameraShapeSelected: ((CameraShape) -> Unit)? = null
    var onCameraSizeSelected: ((CameraSizePreset) -> Unit)? = null
    var onCameraRingSelected: ((CameraRingStyle) -> Unit)? = null
    var onCameraBackgroundSelected: ((BackgroundMode) -> Unit)? = null

    private var currentState: OverlayUiState = OverlayUiState()
    private var currentSettings: AppSettings = AppSettings()
    private var currentCountdown: Int = 0
    private var currentCameraEnabled: Boolean = false
    private var currentDecks: List<CalloutDeck> = emptyList()
    private var selectedDeckId: String? = null

    private var toolsSectionExpanded: Boolean = false
    private var cameraSectionExpanded: Boolean = false

    // Collapsed pill views
    private val collapsedPillContainer: LinearLayout
    private val pillStatusDot: View
    private val pillLabelText: TextView
    private val pillDrawBtn: TextView
    private val pillWriteBtn: TextView
    private val pillCameraBtn: TextView

    // Quick Bar panel views
    private val quickBarContainer: LinearLayout
    private val quickBarStatusChip: TextView
    private val recordBtn: TextView
    private val pauseResumeBtn: TextView
    private val stopBtn: TextView
    private val annotateBtn: TextView
    private val notesBtn: TextView
    private val liveWriteBtn: TextView
    private val toolsHeaderBtn: TextView
    private val pinChipBtn: TextView
    private val toolsGridContainer: LinearLayout
    private val toolChips = LinkedHashMap<AnnotationTool, TextView>()
    private val cameraHeaderBtn: TextView
    private val cameraToggleChip: TextView
    private val cameraMenuContainer: LinearLayout
    private val cameraFacingChip: TextView
    private val layoutChips = LinkedHashMap<CameraLayoutMode, TextView>()
    private val shapeChips = LinkedHashMap<CameraShape, TextView>()
    private val sizeChips = LinkedHashMap<CameraSizePreset, TextView>()
    private val ringChips = LinkedHashMap<CameraRingStyle, TextView>()
    private val bgChips = LinkedHashMap<BackgroundMode, TextView>()

    // Saved Notes drawer views
    private val deckDrawerContainer: LinearLayout
    private val deckTabsRow: LinearLayout
    private val deckCardsColumn: LinearLayout

    init {
        clipChildren = false
        clipToPadding = false

        collapsedPillContainer = buildCollapsedPill()
        val dotAndLabel = collapsedPillContainer.getChildAt(0) as LinearLayout
        pillStatusDot = dotAndLabel.getChildAt(0)
        pillLabelText = dotAndLabel.getChildAt(1) as TextView
        pillDrawBtn = collapsedPillContainer.getChildAt(1) as TextView
        pillWriteBtn = collapsedPillContainer.getChildAt(2) as TextView
        pillCameraBtn = collapsedPillContainer.getChildAt(3) as TextView

        quickBarContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
            elevation = dpToPx(10).toFloat()
            background = cardBackground(0xF00F172A.toInt(), 0x3DFFFFFF, 20f)
        }
        val quickBarScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
        }
        val quickBarInner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Quick Bar Header (pinned above ScrollView so Close remains visible when expanded)
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(context).apply {
            text = "SmartCast"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        quickBarStatusChip = createPillChip("Ready", 0x26FFFFFF, 0xFFCBD5E1.toInt()) {}
        quickBarStatusChip.isClickable = false
        val closeBarBtn = createPillChip("✕", 0x26FFFFFF, Color.WHITE) {
            onCloseMenuClicked?.invoke()
        }
        headerRow.addView(titleView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(quickBarStatusChip, wrapWithEndMargin(dpToPx(6)))
        headerRow.addView(closeBarBtn, wrapWithEndMargin(0))
        quickBarContainer.addView(
            headerRow,
            LinearLayout.LayoutParams(dpToPx(308), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpToPx(8)
            }
        )

        // Transport + Annotate Row
        val transportRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        recordBtn = createActionButton("● Record", 0xFFDC2626.toInt(), Color.WHITE) {
            onRecordClicked?.invoke()
        }
        pauseResumeBtn = createActionButton("⏸ Pause", 0xFFD97706.toInt(), Color.WHITE) {
            if (currentState.recordingState == RecordingState.PAUSED) {
                onResumeClicked?.invoke()
            } else {
                onPauseClicked?.invoke()
            }
        }
        stopBtn = createActionButton("■ Stop", 0xFF334155.toInt(), Color.WHITE) {
            onStopClicked?.invoke()
        }
        annotateBtn = createActionButton("Annotate", 0xFF2563EB.toInt(), Color.WHITE) {
            onAnnotateToggleClicked?.invoke()
        }
        transportRow.addView(recordBtn, weightWrapWithEndMargin(dpToPx(6)))
        transportRow.addView(pauseResumeBtn, weightWrapWithEndMargin(dpToPx(6)))
        transportRow.addView(stopBtn, weightWrapWithEndMargin(dpToPx(6)))
        transportRow.addView(annotateBtn, weightWrapWithEndMargin(0))
        quickBarInner.addView(transportRow, matchWrapWithBottomMargin(dpToPx(8)))

        // Notes + Live Write Row
        val calloutsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        notesBtn = createActionButton("Saved Notes", 0x26FFFFFF, Color.WHITE) {
            onOpenDeckDrawerClicked?.invoke()
        }
        liveWriteBtn = createActionButton("✎ Live Write", 0x3338BDF8, 0xFFE0F2FE.toInt()) {
            onLiveWriteClicked?.invoke()
        }
        calloutsRow.addView(notesBtn, weightWrapWithEndMargin(dpToPx(6)))
        calloutsRow.addView(liveWriteBtn, weightWrapWithEndMargin(0))
        quickBarInner.addView(calloutsRow, matchWrapWithBottomMargin(dpToPx(8)))

        // Tool Picker Header Row (all 13 tools + Pin)
        val toolsHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolsHeaderBtn = createActionButton("Tools: Smart ▾", 0x1FFFFFFF, 0xFFE2E8F0.toInt()) {
            toolsSectionExpanded = !toolsSectionExpanded
            renderVisibilityAndState()
            onPanelSizeChanged?.invoke()
        }
        pinChipBtn = createPillChip("Pin: Off", 0x22FFFFFF, Color.WHITE) {
            onPinModeToggled?.invoke(!currentState.pinnedMode)
        }
        toolsHeaderRow.addView(toolsHeaderBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpToPx(6)
        })
        toolsHeaderRow.addView(pinChipBtn, wrapWithEndMargin(0))
        quickBarInner.addView(toolsHeaderRow, matchWrapWithBottomMargin(dpToPx(6)))

        toolsGridContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dpToPx(6), dpToPx(6), dpToPx(6), dpToPx(2))
            background = cardBackground(0x99020617.toInt(), 0x22FFFFFF, 14f)
        }
        buildToolsGrid(toolsGridContainer)
        quickBarInner.addView(toolsGridContainer, matchWrapWithBottomMargin(dpToPx(8)))

        // Camera Quick Menu Header Row
        val cameraHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cameraHeaderBtn = createActionButton("Camera Frame ▾", 0x1FFFFFFF, 0xFFE2E8F0.toInt()) {
            cameraSectionExpanded = !cameraSectionExpanded
            renderVisibilityAndState()
            onPanelSizeChanged?.invoke()
        }
        cameraToggleChip = createPillChip("Cam: Off", 0x26FFFFFF, Color.WHITE) {
            onCameraToggleClicked?.invoke()
        }
        cameraHeaderRow.addView(cameraHeaderBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpToPx(6)
        })
        cameraHeaderRow.addView(cameraToggleChip, wrapWithEndMargin(0))
        quickBarInner.addView(cameraHeaderRow, matchWrapWithBottomMargin(dpToPx(6)))

        cameraMenuContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dpToPx(8), dpToPx(8), dpToPx(8), dpToPx(6))
            background = cardBackground(0x99020617.toInt(), 0x22FFFFFF, 14f)
        }
        cameraFacingChip = createPillChip("Facing: Front", 0x26FFFFFF, Color.WHITE) {
            onCameraFacingToggleClicked?.invoke()
        }
        buildCameraQuickMenu(cameraMenuContainer)
        quickBarInner.addView(cameraMenuContainer, matchWrapWithBottomMargin(dpToPx(8)))

        // Close Overlay Footer
        val closeOverlayBtn = createActionButton("Close Overlay", 0x33EF4444, 0xFFFCA5A5.toInt()) {
            onCloseOverlayClicked?.invoke()
        }
        quickBarInner.addView(
            closeOverlayBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        quickBarScroll.addView(quickBarInner)
        quickBarContainer.addView(
            quickBarScroll,
            LinearLayout.LayoutParams(dpToPx(308), LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        // Saved Notes Drawer
        deckDrawerContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
            elevation = dpToPx(10).toFloat()
            background = cardBackground(0xF20F172A.toInt(), 0x3DFFFFFF, 20f)
        }
        val drawerHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val drawerTitle = TextView(context).apply {
            text = "Saved Notes"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val drawerWriteBtn = createPillChip("+ Live", 0x3338BDF8, 0xFFE0F2FE.toInt()) {
            onLiveWriteClicked?.invoke()
        }
        val drawerCloseBtn = createPillChip("✕", 0x26FFFFFF, Color.WHITE) {
            onCloseMenuClicked?.invoke()
        }
        drawerHeader.addView(drawerTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        drawerHeader.addView(drawerWriteBtn, wrapWithEndMargin(dpToPx(6)))
        drawerHeader.addView(drawerCloseBtn, wrapWithEndMargin(0))
        deckDrawerContainer.addView(drawerHeader, matchWrapWithBottomMargin(dpToPx(8)))

        deckTabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val deckTabsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(deckTabsRow)
        }
        deckDrawerContainer.addView(deckTabsScroll, matchWrapWithBottomMargin(dpToPx(8)))

        deckCardsColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val deckCardsScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            addView(deckCardsColumn)
        }
        deckDrawerContainer.addView(
            deckCardsScroll,
            LinearLayout.LayoutParams(dpToPx(308), LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        addView(collapsedPillContainer, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(quickBarContainer, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(deckDrawerContainer, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        renderVisibilityAndState()
    }

    fun updateState(
        uiState: OverlayUiState,
        settings: AppSettings,
        countdownRemaining: Int,
        cameraEnabled: Boolean,
        decks: List<CalloutDeck>,
        activeDeckId: String?
    ) {
        currentState = uiState
        currentSettings = settings.clamped()
        currentCountdown = countdownRemaining.coerceAtLeast(0)
        currentCameraEnabled = cameraEnabled
        currentDecks = decks
        selectedDeckId = activeDeckId
        renderVisibilityAndState()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE &&
            (currentState.quickBarOpen || currentState.deckDrawerOpen)
        ) {
            onOutsideTouch?.invoke()
            return true
        }
        return super.onTouchEvent(event)
    }

    private fun renderVisibilityAndState() {
        val showDrawer = currentState.deckDrawerOpen
        val showQuickBar = currentState.quickBarOpen && !showDrawer
        val showPill = !showDrawer && !showQuickBar

        collapsedPillContainer.visibility = if (showPill) View.VISIBLE else View.GONE
        quickBarContainer.visibility = if (showQuickBar) View.VISIBLE else View.GONE
        deckDrawerContainer.visibility = if (showDrawer) View.VISIBLE else View.GONE

        renderCollapsedPill()
        if (showQuickBar) {
            renderQuickBar()
        }
        if (showDrawer) {
            renderDeckDrawer()
        }
    }

    private fun renderCollapsedPill() {
        val isCountdown = currentState.recordingState == RecordingState.COUNTDOWN && currentCountdown > 0
        val idleOpacity = if (isCountdown || currentState.recordingState == RecordingState.RECORDING) {
            maxOf(currentSettings.edgePillOpacity, 0.85f)
        } else {
            currentSettings.edgePillOpacity
        }
        collapsedPillContainer.alpha = idleOpacity.coerceIn(0.2f, 1.0f)

        val dotColor: Int
        val pillBgColor: Int
        val label: String

        when {
            isCountdown -> {
                dotColor = 0xFFFACC15.toInt()
                pillBgColor = 0xF2DC2626.toInt()
                label = "$currentCountdown"
            }

            currentState.recordingState == RecordingState.RECORDING -> {
                dotColor = 0xFFEF4444.toInt()
                pillBgColor = 0xE60F172A.toInt()
                label = if (currentState.annotateMode) "✎" else "REC"
            }

            currentState.recordingState == RecordingState.PAUSED -> {
                dotColor = 0xFFF59E0B.toInt()
                pillBgColor = 0xE60F172A.toInt()
                label = "II"
            }

            currentState.annotateMode -> {
                dotColor = 0xFF38BDF8.toInt()
                pillBgColor = 0xE61E3A8A.toInt()
                label = "✎"
            }

            else -> {
                dotColor = 0xFF38BDF8.toInt()
                pillBgColor = 0xE60F172A.toInt()
                label = "●"
            }
        }

        pillStatusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
        pillLabelText.text = label
        pillLabelText.visibility = if (label == "●") View.GONE else View.VISIBLE

        pillDrawBtn.text = if (currentState.annotateMode) "✓" else "✎"
        pillDrawBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (currentState.annotateMode) 0xFF2563EB.toInt() else 0x33FFFFFF)
        }
        pillDrawBtn.setTextColor(Color.WHITE)

        pillWriteBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x3338BDF8)
        }
        pillWriteBtn.setTextColor(0xFFE0F2FE.toInt())

        pillCameraBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (currentCameraEnabled) 0xFF059669.toInt() else 0x26FFFFFF)
        }
        pillCameraBtn.setTextColor(Color.WHITE)

        val cornerRadii = if (currentSettings.edgePillSide == EdgeSide.RIGHT) {
            floatArrayOf(dpToPxF(16f), dpToPxF(16f), 0f, 0f, 0f, 0f, dpToPxF(16f), dpToPxF(16f))
        } else {
            floatArrayOf(0f, 0f, dpToPxF(16f), dpToPxF(16f), dpToPxF(16f), dpToPxF(16f), 0f, 0f)
        }
        collapsedPillContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            this.cornerRadii = cornerRadii
            setColor(pillBgColor)
            setStroke(dpToPx(1), 0x44FFFFFF)
        }
    }

    private fun renderQuickBar() {
        val recState = currentState.recordingState
        quickBarStatusChip.text = when (recState) {
            RecordingState.IDLE -> "Ready"
            RecordingState.COUNTDOWN -> if (currentCountdown > 0) "Starting $currentCountdown" else "Starting"
            RecordingState.RECORDING -> "Recording"
            RecordingState.PAUSED -> if (currentState.manualPaused) "Paused (Manual)" else "Paused"
        }

        when (recState) {
            RecordingState.IDLE -> {
                recordBtn.visibility = View.VISIBLE
                pauseResumeBtn.visibility = View.GONE
                stopBtn.visibility = View.GONE
            }

            RecordingState.COUNTDOWN -> {
                recordBtn.visibility = View.GONE
                pauseResumeBtn.visibility = View.GONE
                stopBtn.visibility = View.VISIBLE
                stopBtn.text = "Cancel"
            }

            RecordingState.RECORDING -> {
                recordBtn.visibility = View.GONE
                pauseResumeBtn.visibility = View.VISIBLE
                pauseResumeBtn.text = "⏸ Pause"
                stopBtn.visibility = View.VISIBLE
                stopBtn.text = "■ Stop"
            }

            RecordingState.PAUSED -> {
                recordBtn.visibility = View.GONE
                pauseResumeBtn.visibility = View.VISIBLE
                pauseResumeBtn.text = "▶ Resume"
                stopBtn.visibility = View.VISIBLE
                stopBtn.text = "■ Stop"
            }
        }

        annotateBtn.text = if (currentState.annotateMode) "Exit Draw" else "Annotate"
        annotateBtn.background = pillDrawable(if (currentState.annotateMode) 0xFF0284C7.toInt() else 0xFF2563EB.toInt(), 12f)

        toolsHeaderBtn.text = "Tools: ${currentState.activeTool.shortLabel()} ${if (toolsSectionExpanded) "▴" else "▾"}"
        pinChipBtn.text = if (currentState.pinnedMode) "Pin: On" else "Pin: Off"
        pinChipBtn.background = pillDrawable(if (currentState.pinnedMode) 0xFF0284C7.toInt() else 0x22FFFFFF, 999f)
        toolsGridContainer.visibility = if (toolsSectionExpanded) View.VISIBLE else View.GONE

        for ((tool, chip) in toolChips) {
            val selected = tool == currentState.activeTool
            chip.background = pillDrawable(if (selected) 0xFF2563EB.toInt() else 0x1FFFFFFF, 10f)
            chip.setTextColor(if (selected) Color.WHITE else 0xFFCBD5E1.toInt())
        }

        cameraToggleChip.text = if (currentCameraEnabled) "Cam: On" else "Cam: Off"
        cameraToggleChip.background = pillDrawable(
            if (currentCameraEnabled) 0xFF059669.toInt() else 0x26FFFFFF,
            999f
        )
        cameraHeaderBtn.text = "Camera Frame ${if (cameraSectionExpanded) "▴" else "▾"}"
        cameraMenuContainer.visibility = if (cameraSectionExpanded) View.VISIBLE else View.GONE
        cameraFacingChip.text = if (currentSettings.useFrontCamera) "Facing: Front" else "Facing: Back"

        highlightSelection(layoutChips, currentSettings.cameraLayoutMode)
        highlightSelection(shapeChips, currentSettings.cameraShape)
        highlightSelection(sizeChips, currentSettings.cameraSizePreset)
        highlightSelection(ringChips, currentSettings.cameraRingStyle)
        highlightSelection(bgChips, currentSettings.cameraBackgroundMode)
    }

    private fun renderDeckDrawer() {
        deckTabsRow.removeAllViews()
        deckCardsColumn.removeAllViews()

        if (currentDecks.isEmpty()) {
            val emptyView = TextView(context).apply {
                text = "No saved note decks yet.\nCreate decks in SmartCast or tap + Live above."
                setTextColor(0xFFCBD5E1.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dpToPx(8), dpToPx(16), dpToPx(8), dpToPx(16))
            }
            deckCardsColumn.addView(emptyView)
            return
        }

        val activeDeck = currentDecks.firstOrNull { it.deckId == selectedDeckId } ?: currentDecks.first()

        for (deck in currentDecks) {
            val selected = deck.deckId == activeDeck.deckId
            val tab = createPillChip(
                label = deck.title,
                bgColor = if (selected) 0xFF2563EB.toInt() else 0x1FFFFFFF,
                textColor = if (selected) Color.WHITE else 0xFFCBD5E1.toInt()
            ) {
                onDeckSelected?.invoke(deck.deckId)
            }.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dpToPx(140)
            }
            deckTabsRow.addView(tab, wrapWithEndMargin(dpToPx(6)))
        }

        if (activeDeck.cards.isEmpty()) {
            val emptyCards = TextView(context).apply {
                text = "This deck has no cards yet."
                setTextColor(0xFF94A3B8.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dpToPx(8), dpToPx(12), dpToPx(8), dpToPx(12))
            }
            deckCardsColumn.addView(emptyCards)
            return
        }

        activeDeck.cards.forEachIndexed { idx, card ->
            val cardRow = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
                background = cardBackground(0x26FFFFFF, 0x2EFFFFFF, 14f)
                setOnClickListener { onCardSelected?.invoke(card) }
            }
            if (!card.badge.isNullOrBlank()) {
                val badgeView = TextView(context).apply {
                    text = card.badge
                    setTextColor(0xFFBAE6FD.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
                    textAlignment = View.TEXT_ALIGNMENT_TEXT_START
                }
                cardRow.addView(badgeView, matchWrapWithBottomMargin(dpToPx(3)))
            }
            val textView = TextView(context).apply {
                text = card.text
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setLineSpacing(0f, 1.15f)
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
                textAlignment = View.TEXT_ALIGNMENT_TEXT_START
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            }
            cardRow.addView(
                textView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            deckCardsColumn.addView(
                cardRow,
                matchWrapWithBottomMargin(if (idx == activeDeck.cards.lastIndex) 0 else dpToPx(8))
            )
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildCollapsedPill(): LinearLayout {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpToPx(7), dpToPx(9), dpToPx(7), dpToPx(9))
            elevation = dpToPx(8).toFloat()
            minimumWidth = dpToPx(38)
            minimumHeight = dpToPx(76)
        }

        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpToPx(2), dpToPx(2), dpToPx(2), dpToPx(6))
        }
        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpToPx(10), dpToPx(10))
        }
        val label = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        inner.addView(dot)
        inner.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dpToPx(3)
        })
        container.addView(inner)

        val quickDrawButton = TextView(context).apply {
            text = "✎"
            contentDescription = "Toggle Draw Mode"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(dpToPx(28), dpToPx(28)).apply {
                topMargin = dpToPx(3)
            }
        }
        container.addView(quickDrawButton)

        val quickWriteButton = TextView(context).apply {
            text = "T"
            contentDescription = "Pop Live Text"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(dpToPx(28), dpToPx(28)).apply {
                topMargin = dpToPx(4)
            }
        }
        container.addView(quickWriteButton)

        val quickCameraButton = TextView(context).apply {
            text = "📷"
            contentDescription = "Toggle Camera"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(dpToPx(28), dpToPx(28)).apply {
                topMargin = dpToPx(4)
            }
        }
        container.addView(quickCameraButton)

        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false
        var longPressed = false

        val longPressRunnable = Runnable {
            if (!dragging) {
                longPressed = true
                onPillLongPressed?.invoke()
            }
        }

        fun attachPillTouch(target: View, onTap: () -> Unit) {
            target.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        dragging = false
                        longPressed = false
                        removeCallbacks(longPressRunnable)
                        postDelayed(longPressRunnable, longPressTimeout)
                        true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val rawX = event.rawX
                        val rawY = event.rawY
                        if (!dragging && hypot(rawX - downRawX, rawY - downRawY) >= touchSlop) {
                            dragging = true
                            removeCallbacks(longPressRunnable)
                            lastRawX = rawX
                            lastRawY = rawY
                        } else if (dragging) {
                            val dx = (rawX - lastRawX).roundToInt()
                            val dy = (rawY - lastRawY).roundToInt()
                            if (dx != 0 || dy != 0) {
                                lastRawX += dx
                                lastRawY += dy
                                onDragDelta?.invoke(dx, dy)
                            }
                        }
                        true
                    }

                    MotionEvent.ACTION_UP -> {
                        removeCallbacks(longPressRunnable)
                        if (dragging) {
                            onDragFinished?.invoke(event.rawX)
                        } else if (!longPressed) {
                            onTap()
                        }
                        dragging = false
                        true
                    }

                    MotionEvent.ACTION_CANCEL -> {
                        removeCallbacks(longPressRunnable)
                        dragging = false
                        true
                    }

                    else -> false
                }
            }
        }

        attachPillTouch(container) { onPillTapped?.invoke() }
        attachPillTouch(inner) { onPillTapped?.invoke() }
        attachPillTouch(quickDrawButton) { onQuickDrawTapped?.invoke() }
        attachPillTouch(quickWriteButton) { onQuickWriteTapped?.invoke() }
        attachPillTouch(quickCameraButton) { onQuickCameraTapped?.invoke() }

        return container
    }

    private fun buildToolsGrid(parent: LinearLayout) {
        val tools = AnnotationTool.entries
        val columns = 3
        for (start in tools.indices step columns) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (offset in 0 until columns) {
                val idx = start + offset
                if (idx < tools.size) {
                    val tool = tools[idx]
                    val chip = createActionButton(tool.shortLabel(), 0x1FFFFFFF, 0xFFCBD5E1.toInt()) {
                        onToolSelected?.invoke(tool)
                    }.apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setPadding(dpToPx(6), dpToPx(6), dpToPx(6), dpToPx(6))
                    }
                    toolChips[tool] = chip
                    row.addView(chip, weightWrapWithEndMargin(if (offset == columns - 1) 0 else dpToPx(4)))
                } else {
                    row.addView(View(context), weightWrapWithEndMargin(0))
                }
            }
            parent.addView(row, matchWrapWithBottomMargin(dpToPx(4)))
        }
    }

    private fun buildCameraQuickMenu(parent: LinearLayout) {
        addCameraOptionRow(
            parent = parent,
            title = "Layout (Split-Screen)",
            options = listOf(
                CameraLayoutMode.BUBBLE to "● Bubble",
                CameraLayoutMode.HALF_TOP to "▀ Top",
                CameraLayoutMode.HALF_BOTTOM to "▄ Bot",
                CameraLayoutMode.CORNER_LARGE to "◳ 1/3"
            ),
            store = layoutChips
        ) { onCameraLayoutSelected?.invoke(it) }

        parent.addView(cameraFacingChip, wrapWithBottomMargin(dpToPx(6)))

        addCameraOptionRow(
            parent = parent,
            title = "Shape",
            options = listOf(
                CameraShape.CIRCLE to "◯ Circle",
                CameraShape.BOX to "▢ Box",
                CameraShape.PORTRAIT_CAPSULE to "▯ Tall",
                CameraShape.BORDERLESS_CUTOUT to "👤 Cut"
            ),
            store = shapeChips
        ) { onCameraShapeSelected?.invoke(it) }

        addCameraOptionRow(
            parent = parent,
            title = "Size",
            options = listOf(
                CameraSizePreset.SMALL to "S",
                CameraSizePreset.MEDIUM to "M",
                CameraSizePreset.LARGE to "L"
            ),
            store = sizeChips
        ) { onCameraSizeSelected?.invoke(it) }

        addCameraOptionRow(
            parent = parent,
            title = "Ring",
            options = listOf(
                CameraRingStyle.NONE to "⊘ Off",
                CameraRingStyle.SOLID to "○ Solid",
                CameraRingStyle.GRADIENT_GLOW to "✦ Glow",
                CameraRingStyle.VOICE_REACTIVE to "🎙 Voice"
            ),
            store = ringChips
        ) { onCameraRingSelected?.invoke(it) }

        addCameraOptionRow(
            parent = parent,
            title = "Lens / BG (Direct Lens = Coolest)",
            options = listOf(
                BackgroundMode.ORIGINAL to "📷 Lens",
                BackgroundMode.CUTOUT to "✂ Cut",
                BackgroundMode.SOLID_COLOR to "■ Solid",
                BackgroundMode.BLUR to "≋ Blur"
            ),
            store = bgChips
        ) { onCameraBackgroundSelected?.invoke(it) }
    }

    private fun <T> addCameraOptionRow(
        parent: LinearLayout,
        title: String,
        options: List<Pair<T, String>>,
        store: MutableMap<T, TextView>,
        onPick: (T) -> Unit
    ) {
        val label = TextView(context).apply {
            text = title
            setTextColor(0xFF94A3B8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        parent.addView(label, matchWrapWithBottomMargin(dpToPx(3)))

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        options.forEachIndexed { idx, (value, text) ->
            val chip = createActionButton(text, 0x1FFFFFFF, 0xFFCBD5E1.toInt()) {
                onPick(value)
            }.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dpToPx(4), dpToPx(5), dpToPx(4), dpToPx(5))
            }
            store[value] = chip
            row.addView(chip, weightWrapWithEndMargin(if (idx == options.lastIndex) 0 else dpToPx(4)))
        }
        parent.addView(row, matchWrapWithBottomMargin(dpToPx(6)))
    }

    private fun <T> highlightSelection(chips: Map<T, TextView>, active: T) {
        for ((key, chip) in chips) {
            val selected = key == active
            chip.background = pillDrawable(if (selected) 0xFF2563EB.toInt() else 0x1FFFFFFF, 10f)
            chip.setTextColor(if (selected) Color.WHITE else 0xFFCBD5E1.toInt())
        }
    }

    private fun createActionButton(
        label: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8))
        background = pillDrawable(bgColor, 12f)
        setOnClickListener { onClick() }
    }

    private fun createPillChip(
        label: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dpToPx(10), dpToPx(5), dpToPx(10), dpToPx(5))
        background = pillDrawable(bgColor, 999f)
        setOnClickListener { onClick() }
    }

    private fun pillDrawable(color: Int, cornerDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(cornerDp)
            setColor(color)
        }

    private fun cardBackground(fillColor: Int, strokeColor: Int, cornerDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(cornerDp)
            setColor(fillColor)
            setStroke(dpToPx(1), strokeColor)
        }

    private fun wrapWithEndMargin(endMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = endMargin
        }

    private fun wrapWithBottomMargin(bottomMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            this.bottomMargin = bottomMargin
        }

    private fun weightWrapWithEndMargin(endMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = endMargin
        }

    private fun matchWrapWithBottomMargin(bottomMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            this.bottomMargin = bottomMargin
        }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).roundToInt()

    private fun dpToPxF(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
}
