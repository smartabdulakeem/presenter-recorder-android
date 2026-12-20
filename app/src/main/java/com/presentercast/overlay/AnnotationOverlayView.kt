package com.presentercast.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.presentercast.annotation.AnnotationStateController
import com.presentercast.annotation.AnnotationTool
import com.presentercast.annotation.RecognizedShape
import com.presentercast.annotation.RenderableAnnotation
import com.presentercast.annotation.SmartGestureClassifier
import com.presentercast.annotation.SpringTrailFilter
import com.presentercast.annotation.StrokePoint
import com.presentercast.settings.AppSettings
import com.presentercast.settings.TrailFeel
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-screen (`MATCH_PARENT`) hardware-accelerated 60/120Hz annotation overlay attached ONLY
 * while Annotate Mode is active (Window 2).
 *
 * Renders all 13 [AnnotationTool] types using [SpringTrailFilter], [SmartGestureClassifier], and
 * [AnnotationStateController], paired with a compact floating Exit / Undo / Clear / Pin strip
 * and inline tool selector.
 */
class AnnotationOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onExitRequested: (() -> Unit)? = null
    var onPinModeToggled: ((Boolean) -> Unit)? = null
    var onToolSelected: ((AnnotationTool) -> Unit)? = null
    var onShapeCommitted: ((RecognizedShape, Boolean) -> Unit)? = null

    private val canvasView: AnnotationCanvasView
    private val controlBarContainer: LinearLayout
    private val toolButton: TextView
    private val pinButton: TextView
    private val undoButton: TextView
    private val clearButton: TextView
    private val exitButton: TextView
    private val inlineToolTray: HorizontalScrollView
    private val toolChipViews = LinkedHashMap<AnnotationTool, TextView>()

    private var activeTool: AnnotationTool = AnnotationTool.SMART_AUTO
    private var pinnedMode: Boolean = false
    private var toolTrayExpanded: Boolean = false

    private var quickExitToken = 0
    val isQuickExiting: Boolean
        get() = canvasView.quickExiting

    private val drawHintBanner: TextView

    init {
        setBackgroundColor(Color.TRANSPARENT)

        canvasView = AnnotationCanvasView(context).apply {
            onShapeCompleted = { shape, usedSmartAuto ->
                onShapeCommitted?.invoke(shape, usedSmartAuto)
            }
        }
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        controlBarContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val strip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
            elevation = dpToPx(8).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(999f)
                setColor(0xEB0F172A.toInt())
                setStroke(dpToPx(1), 0x3DFFFFFF)
            }
        }

        toolButton = createActionChip(label = "Smart", bgColor = 0x3338BDF8, textColor = 0xFFE0F2FE.toInt()) {
            toolTrayExpanded = !toolTrayExpanded
            inlineToolTray.visibility = if (toolTrayExpanded) View.VISIBLE else View.GONE
        }

        pinButton = createActionChip(label = "Pin", bgColor = 0x22FFFFFF, textColor = Color.WHITE) {
            setPinnedMode(!pinnedMode)
            onPinModeToggled?.invoke(pinnedMode)
        }

        undoButton = createActionChip(label = "Undo", bgColor = 0x22FFFFFF, textColor = Color.WHITE) {
            undo()
        }

        clearButton = createActionChip(label = "Clear", bgColor = 0x22FFFFFF, textColor = Color.WHITE) {
            clearAll()
        }

        exitButton = createActionChip(label = "Exit", bgColor = 0xFFDC2626.toInt(), textColor = Color.WHITE) {
            onExitRequested?.invoke()
        }

        val gap = dpToPx(6)
        strip.addView(toolButton, chipLayoutParams(endMargin = gap))
        strip.addView(pinButton, chipLayoutParams(endMargin = gap))
        strip.addView(undoButton, chipLayoutParams(endMargin = gap))
        strip.addView(clearButton, chipLayoutParams(endMargin = gap))
        strip.addView(exitButton, chipLayoutParams(endMargin = 0))

        inlineToolTray = HorizontalScrollView(context).apply {
            visibility = View.GONE
            isHorizontalScrollBarEnabled = false
            setPadding(dpToPx(12), dpToPx(6), dpToPx(12), dpToPx(4))
        }

        val trayRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(16f)
                setColor(0xEB0F172A.toInt())
                setStroke(dpToPx(1), 0x33FFFFFF)
            }
        }

        AnnotationTool.entries.forEachIndexed { idx, tool ->
            val chip = createActionChip(
                label = tool.shortLabel(),
                bgColor = 0x22FFFFFF,
                textColor = 0xFFE2E8F0.toInt()
            ) {
                setActiveTool(tool)
                onToolSelected?.invoke(tool)
                toolTrayExpanded = false
                inlineToolTray.visibility = View.GONE
            }
            toolChipViews[tool] = chip
            trayRow.addView(
                chip,
                chipLayoutParams(endMargin = if (idx == AnnotationTool.entries.lastIndex) 0 else dpToPx(6))
            )
        }
        inlineToolTray.addView(trayRow)

        drawHintBanner = TextView(context).apply {
            text = "Draw Mode ON — Circle, Underline, or Arrow"
            setTextColor(0xFFE0F2FE.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(12), dpToPx(5), dpToPx(12), dpToPx(5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(999f)
                setColor(0xCC0369A1.toInt())
            }
            visibility = View.GONE
        }

        controlBarContainer.addView(
            strip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        controlBarContainer.addView(
            drawHintBanner,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(6)
            }
        )
        controlBarContainer.addView(
            inlineToolTray,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        addView(
            controlBarContainer,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = dpToPx(38)
            }
        )

        refreshToolSelectionUi()
        refreshPinUi()
    }

    fun updateSettings(settings: AppSettings) {
        val clamped = settings.clamped()
        canvasView.updateSettings(clamped)
    }

    fun setActiveTool(tool: AnnotationTool) {
        activeTool = tool
        canvasView.activeTool = tool
        refreshToolSelectionUi()
    }

    fun setPinnedMode(pinned: Boolean) {
        pinnedMode = pinned
        canvasView.pinnedMode = pinned
        refreshPinUi()
    }

    fun undo() {
        canvasView.undo()
    }

    fun clearAll() {
        canvasView.clearAll()
    }

    fun beginQuickExitFade(onFadeComplete: () -> Unit) {
        val token = ++quickExitToken
        toolTrayExpanded = false
        inlineToolTray.visibility = View.GONE
        controlBarContainer.animate().cancel()
        controlBarContainer.animate().alpha(0f).setDuration(120L).start()

        val nowMs = SystemClock.uptimeMillis()
        if (!canvasView.hasActiveContent(nowMs)) {
            onFadeComplete()
            return
        }

        canvasView.beginQuickExit(nowMs)
        postDelayed(
            {
                if (token == quickExitToken) {
                    onFadeComplete()
                }
            },
            AnnotationStateController.QUICK_EXIT_FADE_MS + 16L
        )
    }

    fun showDrawModeHint() {
        drawHintBanner.animate().cancel()
        drawHintBanner.alpha = 1f
        drawHintBanner.visibility = View.VISIBLE
        drawHintBanner.animate()
            .alpha(0f)
            .setStartDelay(1400L)
            .setDuration(300L)
            .withEndAction { drawHintBanner.visibility = View.GONE }
            .start()
    }

    fun cancelQuickExit() {
        quickExitToken++
        controlBarContainer.animate().cancel()
        controlBarContainer.alpha = 1f
        canvasView.cancelQuickExitState()
    }

    override fun onDetachedFromWindow() {
        quickExitToken++
        controlBarContainer.animate().cancel()
        drawHintBanner.animate().cancel()
        super.onDetachedFromWindow()
    }

    private fun refreshToolSelectionUi() {
        toolButton.text = activeTool.shortLabel()
        for ((tool, chip) in toolChipViews) {
            val selected = tool == activeTool
            chip.background = pillDrawable(if (selected) 0xFF2563EB.toInt() else 0x22FFFFFF)
            chip.setTextColor(if (selected) Color.WHITE else 0xFFE2E8F0.toInt())
        }
    }

    private fun refreshPinUi() {
        pinButton.text = if (pinnedMode) "Pinned" else "Pin"
        pinButton.background = pillDrawable(if (pinnedMode) 0xFF0284C7.toInt() else 0x22FFFFFF)
        pinButton.setTextColor(Color.WHITE)
    }

    private fun createActionChip(
        label: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textColor)
            setPadding(dpToPx(11), dpToPx(6), dpToPx(11), dpToPx(6))
            background = pillDrawable(bgColor)
            setOnClickListener { onClick() }
        }
    }

    private fun pillDrawable(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(999f)
            setColor(color)
        }

    private fun chipLayoutParams(endMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = endMargin
        }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).roundToInt()

    private fun dpToPxF(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)

    private class AnnotationCanvasView(context: Context) : View(context) {

        var activeTool: AnnotationTool = AnnotationTool.SMART_AUTO
        var pinnedMode: Boolean = false
        var onShapeCompleted: ((RecognizedShape, Boolean) -> Unit)? = null

        private val controller = AnnotationStateController()
        private var currentSettings: AppSettings = AppSettings()
        private var trailFilter = SpringTrailFilter(TrailFeel.SILKY)

        private val livePoints = ArrayList<StrokePoint>(64)
        private var isDrawing = false
        private var rawPointerX = 0f
        private var rawPointerY = 0f
        var quickExiting = false
            private set

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val badgeRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val spotlightClearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }

        private val scratchPath = Path()
        private val scratchRect = RectF()

        init {
            isClickable = true
            isFocusable = false
        }

        fun updateSettings(settings: AppSettings) {
            val prevFeel = currentSettings.trailFeel
            currentSettings = settings
            if (prevFeel != settings.trailFeel) {
                trailFilter = SpringTrailFilter(settings.trailFeel)
            }
            invalidate()
        }

        fun undo() {
            if (controller.undo()) {
                invalidate()
            }
        }

        fun clearAll() {
            livePoints.clear()
            isDrawing = false
            controller.clearAll()
            controller.resetStepCounter()
            invalidate()
        }

        fun hasActiveContent(nowMs: Long): Boolean =
            isDrawing || controller.hasActiveAnnotations(nowMs)

        fun beginQuickExit(nowMs: Long) {
            isDrawing = false
            livePoints.clear()
            quickExiting = true
            controller.beginQuickExit(nowMs)
            postInvalidateOnAnimation()
        }

        fun cancelQuickExitState() {
            quickExiting = false
            controller.cancelQuickExit()
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (quickExiting) return false
            val nowMs = SystemClock.uptimeMillis()

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isDrawing = true
                    rawPointerX = event.x
                    rawPointerY = event.y
                    livePoints.clear()
                    trailFilter = SpringTrailFilter(currentSettings.trailFeel)
                    trailFilter.reset(rawPointerX, rawPointerY, nowMs)
                    livePoints.add(StrokePoint(rawPointerX, rawPointerY, nowMs))
                    postInvalidateOnAnimation()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!isDrawing) return false
                    for (i in 0 until event.historySize) {
                        val hx = event.getHistoricalX(i)
                        val hy = event.getHistoricalY(i)
                        val ht = event.getHistoricalEventTime(i)
                        val pt = trailFilter.advance(hx, hy, ht)
                        appendLivePointIfMoved(pt)
                    }
                    rawPointerX = event.x
                    rawPointerY = event.y
                    val filtered = trailFilter.advance(rawPointerX, rawPointerY, nowMs)
                    appendLivePointIfMoved(filtered)
                    postInvalidateOnAnimation()
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    if (!isDrawing) return false
                    rawPointerX = event.x
                    rawPointerY = event.y
                    val finalPt = trailFilter.advance(rawPointerX, rawPointerY, nowMs)
                    appendLivePointIfMoved(finalPt)
                    // Ensure fast swipes/circles reach the true finger-up coordinate even with silky trail lag.
                    appendLivePointIfMoved(StrokePoint(rawPointerX, rawPointerY, nowMs))
                    isDrawing = false
                    commitStroke(nowMs)
                    livePoints.clear()
                    postInvalidateOnAnimation()
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    isDrawing = false
                    livePoints.clear()
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun appendLivePointIfMoved(pt: StrokePoint) {
            val prev = livePoints.lastOrNull()
            if (prev == null || hypot(pt.x - prev.x, pt.y - prev.y) >= 1.5f) {
                livePoints.add(pt)
            }
        }

        private fun commitStroke(nowMs: Long) {
            val density = resources.displayMetrics.density.coerceAtLeast(1f)
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            val stepNum = if (activeTool == AnnotationTool.STEP_BADGE) controller.nextStepNumber() else 1
            val useSmartAuto = activeTool == AnnotationTool.SMART_AUTO && currentSettings.smartAutoGestureEnabled

            val shape = if (activeTool == AnnotationTool.SMART_AUTO && !currentSettings.smartAutoGestureEnabled) {
                RecognizedShape.FreehandStroke(livePoints.toList())
            } else {
                SmartGestureClassifier.buildExplicitShape(
                    tool = activeTool,
                    points = livePoints,
                    screenWidth = w,
                    screenHeight = h,
                    density = density,
                    stepNumber = stepNum,
                    autoAttachArrowToCircle = currentSettings.autoAttachArrowToSmartCircle
                )
            }

            val strokePx = currentSettings.defaultStrokeWidthDp * density
            controller.addShape(
                shape = shape,
                colorArgb = currentSettings.defaultStrokeColorArgb,
                strokeWidthPx = strokePx,
                nowMs = nowMs,
                pinned = pinnedMode,
                holdSeconds = currentSettings.fadeHoldSeconds
            )
            onShapeCompleted?.invoke(shape, useSmartAuto)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val nowMs = SystemClock.uptimeMillis()

            if (isDrawing && currentSettings.trailFeel != TrailFeel.OFF) {
                val trailing = trailFilter.advance(rawPointerX, rawPointerY, nowMs)
                appendLivePointIfMoved(trailing)
            }

            val activeAnnotations = controller.tick(nowMs)
            for (item in activeAnnotations) {
                drawAnnotation(canvas, item, nowMs)
            }

            if (isDrawing && livePoints.isNotEmpty()) {
                drawLivePreview(canvas)
            }

            val needsNextFrame = isDrawing || quickExiting || activeAnnotations.any {
                !it.pinned || it.shape is RecognizedShape.PulseRing
            }
            if (needsNextFrame) {
                postInvalidateOnAnimation()
            }
        }

        private fun drawLivePreview(canvas: Canvas) {
            val color = currentSettings.defaultStrokeColorArgb
            val density = resources.displayMetrics.density.coerceAtLeast(1f)
            val strokePx = currentSettings.defaultStrokeWidthDp * density

            when (activeTool) {
                AnnotationTool.HIGHLIGHTER -> {
                    strokePaint.color = withAlpha(color, 95)
                    strokePaint.strokeWidth = strokePx * 3.4f
                    buildSmoothPath(livePoints, scratchPath)
                    canvas.drawPath(scratchPath, strokePaint)
                }

                AnnotationTool.SPOTLIGHT -> {
                    val preview = SmartGestureClassifier.buildExplicitShape(
                        tool = AnnotationTool.SPOTLIGHT,
                        points = livePoints,
                        screenWidth = width.toFloat(),
                        screenHeight = height.toFloat(),
                        density = density
                    ) as RecognizedShape.Spotlight
                    drawSpotlight(canvas, preview.cx, preview.cy, preview.radius, color, strokePx, alpha = 0.85f)
                }

                else -> {
                    glowPaint.color = withAlpha(color, 64)
                    glowPaint.strokeWidth = strokePx * 2.1f
                    strokePaint.color = color
                    strokePaint.strokeWidth = strokePx

                    if (livePoints.size == 1) {
                        val p = livePoints.first()
                        fillPaint.color = color
                        canvas.drawCircle(p.x, p.y, strokePx * 0.65f, fillPaint)
                    } else {
                        buildSmoothPath(livePoints, scratchPath)
                        canvas.drawPath(scratchPath, glowPaint)
                        canvas.drawPath(scratchPath, strokePaint)
                        val tip = livePoints.last()
                        fillPaint.color = withAlpha(Color.WHITE, 210)
                        canvas.drawCircle(tip.x, tip.y, strokePx * 0.5f, fillPaint)
                    }
                }
            }
        }

        private fun drawAnnotation(canvas: Canvas, item: RenderableAnnotation, nowMs: Long) {
            val a = item.alpha.coerceIn(0f, 1f)
            if (a <= 0f) return
            val baseColor = item.colorArgb
            val strokePx = item.strokeWidthPx
            val ageMs = (nowMs - item.createdAtMs).coerceAtLeast(0L)

            when (val s = item.shape) {
                is RecognizedShape.PulseRing -> {
                    val phase = ((ageMs % 900L) / 900f)
                    val outerRadius = s.radius * (0.78f + phase * 0.68f)
                    val outerAlpha = ((1f - phase) * a * 180f).roundToInt()
                    strokePaint.color = withAlpha(baseColor, outerAlpha)
                    strokePaint.strokeWidth = strokePx * 0.85f
                    canvas.drawCircle(s.cx, s.cy, outerRadius, strokePaint)

                    strokePaint.color = withAlpha(baseColor, (a * 245f).roundToInt())
                    strokePaint.strokeWidth = strokePx
                    canvas.drawCircle(s.cx, s.cy, s.radius, strokePaint)

                    fillPaint.color = withAlpha(baseColor, (a * 220f).roundToInt())
                    canvas.drawCircle(s.cx, s.cy, strokePx * 0.7f, fillPaint)
                }

                is RecognizedShape.CircleOval -> {
                    scratchRect.set(s.bounds.left, s.bounds.top, s.bounds.right, s.bounds.bottom)
                    fillPaint.color = withAlpha(baseColor, (a * 26f).roundToInt())
                    canvas.drawOval(scratchRect, fillPaint)
                    drawGlowingOval(canvas, scratchRect, baseColor, strokePx, a)
                }

                is RecognizedShape.CircleWithArrow -> {
                    scratchRect.set(s.bounds.left, s.bounds.top, s.bounds.right, s.bounds.bottom)
                    fillPaint.color = withAlpha(baseColor, (a * 26f).roundToInt())
                    canvas.drawOval(scratchRect, fillPaint)
                    drawGlowingOval(canvas, scratchRect, baseColor, strokePx, a)
                    drawArrowSegment(
                        canvas = canvas,
                        sx = s.arrowStartX,
                        sy = s.arrowStartY,
                        ex = s.arrowTipX,
                        ey = s.arrowTipY,
                        colorArgb = baseColor,
                        strokePx = strokePx,
                        alpha = a,
                        doubleHeaded = false
                    )
                }

                is RecognizedShape.HighlightBox -> {
                    scratchRect.set(s.bounds.left, s.bounds.top, s.bounds.right, s.bounds.bottom)
                    val corner = min(dpToPxF(14f), min(scratchRect.width(), scratchRect.height()) * 0.14f)
                    fillPaint.color = withAlpha(baseColor, (a * 32f).roundToInt())
                    canvas.drawRoundRect(scratchRect, corner, corner, fillPaint)

                    glowPaint.color = withAlpha(baseColor, (a * 64f).roundToInt())
                    glowPaint.strokeWidth = strokePx * 2.0f
                    canvas.drawRoundRect(scratchRect, corner, corner, glowPaint)

                    strokePaint.color = withAlpha(baseColor, (a * 255f).roundToInt())
                    strokePaint.strokeWidth = strokePx
                    canvas.drawRoundRect(scratchRect, corner, corner, strokePaint)
                }

                is RecognizedShape.Underline -> {
                    glowPaint.color = withAlpha(baseColor, (a * 72f).roundToInt())
                    glowPaint.strokeWidth = strokePx * 2.2f
                    canvas.drawLine(s.startX, s.y, s.endX, s.y, glowPaint)

                    strokePaint.color = withAlpha(baseColor, (a * 255f).roundToInt())
                    strokePaint.strokeWidth = strokePx
                    canvas.drawLine(s.startX, s.y, s.endX, s.y, strokePaint)
                }

                is RecognizedShape.StraightArrow -> {
                    drawArrowSegment(
                        canvas = canvas,
                        sx = s.startX,
                        sy = s.startY,
                        ex = s.endX,
                        ey = s.endY,
                        colorArgb = baseColor,
                        strokePx = strokePx,
                        alpha = a,
                        doubleHeaded = false
                    )
                }

                is RecognizedShape.DoubleArrow -> {
                    drawArrowSegment(
                        canvas = canvas,
                        sx = s.startX,
                        sy = s.startY,
                        ex = s.endX,
                        ey = s.endY,
                        colorArgb = baseColor,
                        strokePx = strokePx,
                        alpha = a,
                        doubleHeaded = true
                    )
                }

                is RecognizedShape.CurvedArrow -> {
                    scratchPath.reset()
                    scratchPath.moveTo(s.startX, s.startY)
                    scratchPath.quadTo(s.controlX, s.controlY, s.endX, s.endY)

                    glowPaint.color = withAlpha(baseColor, (a * 64f).roundToInt())
                    glowPaint.strokeWidth = strokePx * 2.0f
                    canvas.drawPath(scratchPath, glowPaint)

                    strokePaint.color = withAlpha(baseColor, (a * 255f).roundToInt())
                    strokePaint.strokeWidth = strokePx
                    canvas.drawPath(scratchPath, strokePaint)

                    val tanX = s.endX - s.controlX
                    val tanY = s.endY - s.controlY
                    val dirX = if (hypot(tanX, tanY) >= 1f) tanX else s.endX - s.startX
                    val dirY = if (hypot(tanX, tanY) >= 1f) tanY else s.endY - s.startY
                    drawArrowHead(canvas, s.endX, s.endY, dirX, dirY, baseColor, strokePx, a)
                }

                is RecognizedShape.HighlighterStroke -> {
                    if (s.points.size == 1) {
                        val p = s.points.first()
                        fillPaint.color = withAlpha(baseColor, (a * 96f).roundToInt())
                        canvas.drawCircle(p.x, p.y, strokePx * 1.75f, fillPaint)
                    } else if (s.points.size >= 2) {
                        buildSmoothPath(s.points, scratchPath)
                        strokePaint.color = withAlpha(baseColor, (a * 96f).roundToInt())
                        strokePaint.strokeWidth = strokePx * 3.5f
                        canvas.drawPath(scratchPath, strokePaint)
                    }
                }

                is RecognizedShape.Spotlight -> {
                    drawSpotlight(canvas, s.cx, s.cy, s.radius, baseColor, strokePx, a)
                }

                is RecognizedShape.StepBadge -> {
                    val radius = dpToPxF(17f)
                    fillPaint.color = withAlpha(0x55000000, (a * 90f).roundToInt())
                    canvas.drawCircle(s.x, s.y + dpToPxF(2f), radius + dpToPxF(2f), fillPaint)

                    fillPaint.color = withAlpha(baseColor, (a * 255f).roundToInt())
                    canvas.drawCircle(s.x, s.y, radius, fillPaint)

                    badgeRimPaint.color = withAlpha(Color.WHITE, (a * 235f).roundToInt())
                    badgeRimPaint.strokeWidth = dpToPxF(2f)
                    canvas.drawCircle(s.x, s.y, radius, badgeRimPaint)

                    badgeTextPaint.color = withAlpha(Color.WHITE, (a * 255f).roundToInt())
                    badgeTextPaint.textSize = TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_SP,
                        15f,
                        resources.displayMetrics
                    )
                    val fm = badgeTextPaint.fontMetrics
                    val textY = s.y - (fm.ascent + fm.descent) * 0.5f
                    canvas.drawText(s.stepNumber.toString(), s.x, textY, badgeTextPaint)
                }

                is RecognizedShape.CheckStamp -> {
                    val r = s.size * 0.52f
                    fillPaint.color = withAlpha(baseColor, (a * 38f).roundToInt())
                    canvas.drawCircle(s.x, s.y, r, fillPaint)

                    scratchPath.reset()
                    scratchPath.moveTo(s.x - s.size * 0.28f, s.y + s.size * 0.02f)
                    scratchPath.lineTo(s.x - s.size * 0.06f, s.y + s.size * 0.24f)
                    scratchPath.lineTo(s.x + s.size * 0.30f, s.y - s.size * 0.22f)

                    glowPaint.color = withAlpha(baseColor, (a * 72f).roundToInt())
                    glowPaint.strokeWidth = strokePx * 2.2f
                    canvas.drawPath(scratchPath, glowPaint)

                    strokePaint.color = withAlpha(baseColor, (a * 255f).roundToInt())
                    strokePaint.strokeWidth = strokePx * 1.25f
                    canvas.drawPath(scratchPath, strokePaint)
                }

                is RecognizedShape.CrossStamp -> {
                    val r = s.size * 0.52f
                    fillPaint.color = withAlpha(baseColor, (a * 38f).roundToInt())
                    canvas.drawCircle(s.x, s.y, r, fillPaint)

                    val arm = s.size * 0.26f
                    glowPaint.color = withAlpha(baseColor, (a * 72f).roundToInt())
                    glowPaint.strokeWidth = strokePx * 2.2f
                    canvas.drawLine(s.x - arm, s.y - arm, s.x + arm, s.y + arm, glowPaint)
                    canvas.drawLine(s.x + arm, s.y - arm, s.x - arm, s.y + arm, glowPaint)

                    strokePaint.color = withAlpha(baseColor, (a * 255f).roundToInt())
                    strokePaint.strokeWidth = strokePx * 1.25f
                    canvas.drawLine(s.x - arm, s.y - arm, s.x + arm, s.y + arm, strokePaint)
                    canvas.drawLine(s.x + arm, s.y - arm, s.x - arm, s.y + arm, strokePaint)
                }

                is RecognizedShape.FreehandStroke -> {
                    if (s.points.size == 1) {
                        val p = s.points.first()
                        fillPaint.color = withAlpha(baseColor, (a * 255f).roundToInt())
                        canvas.drawCircle(p.x, p.y, strokePx * 0.6f, fillPaint)
                    } else if (s.points.size >= 2) {
                        buildSmoothPath(s.points, scratchPath)
                        glowPaint.color = withAlpha(baseColor, (a * 64f).roundToInt())
                        glowPaint.strokeWidth = strokePx * 2.0f
                        canvas.drawPath(scratchPath, glowPaint)

                        strokePaint.color = withAlpha(baseColor, (a * 255f).roundToInt())
                        strokePaint.strokeWidth = strokePx
                        canvas.drawPath(scratchPath, strokePaint)
                    }
                }
            }
        }

        private fun drawSpotlight(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            radius: Float,
            ringColor: Int,
            strokePx: Float,
            alpha: Float
        ) {
            val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            canvas.drawColor(Color.argb((155f * alpha).roundToInt().coerceIn(0, 255), 8, 12, 24))
            canvas.drawCircle(cx, cy, radius, spotlightClearPaint)
            canvas.restoreToCount(layer)

            glowPaint.color = withAlpha(ringColor, (alpha * 90f).roundToInt())
            glowPaint.strokeWidth = strokePx * 2.2f
            canvas.drawCircle(cx, cy, radius, glowPaint)

            strokePaint.color = withAlpha(ringColor, (alpha * 255f).roundToInt())
            strokePaint.strokeWidth = strokePx
            canvas.drawCircle(cx, cy, radius, strokePaint)
        }

        private fun drawGlowingOval(
            canvas: Canvas,
            rect: RectF,
            colorArgb: Int,
            strokePx: Float,
            alpha: Float
        ) {
            glowPaint.color = withAlpha(colorArgb, (alpha * 64f).roundToInt())
            glowPaint.strokeWidth = strokePx * 2.0f
            canvas.drawOval(rect, glowPaint)

            strokePaint.color = withAlpha(colorArgb, (alpha * 255f).roundToInt())
            strokePaint.strokeWidth = strokePx
            canvas.drawOval(rect, strokePaint)
        }

        private fun drawArrowSegment(
            canvas: Canvas,
            sx: Float,
            sy: Float,
            ex: Float,
            ey: Float,
            colorArgb: Int,
            strokePx: Float,
            alpha: Float,
            doubleHeaded: Boolean
        ) {
            glowPaint.color = withAlpha(colorArgb, (alpha * 64f).roundToInt())
            glowPaint.strokeWidth = strokePx * 2.0f
            canvas.drawLine(sx, sy, ex, ey, glowPaint)

            strokePaint.color = withAlpha(colorArgb, (alpha * 255f).roundToInt())
            strokePaint.strokeWidth = strokePx
            canvas.drawLine(sx, sy, ex, ey, strokePaint)

            drawArrowHead(canvas, ex, ey, ex - sx, ey - sy, colorArgb, strokePx, alpha)
            if (doubleHeaded) {
                drawArrowHead(canvas, sx, sy, sx - ex, sy - ey, colorArgb, strokePx, alpha)
            }
        }

        private fun drawArrowHead(
            canvas: Canvas,
            tipX: Float,
            tipY: Float,
            dirX: Float,
            dirY: Float,
            colorArgb: Int,
            strokePx: Float,
            alpha: Float
        ) {
            val len = hypot(dirX, dirY)
            if (len < 1e-3f) return
            val ux = dirX / len
            val uy = dirY / len
            val px = -uy
            val py = ux

            val headLen = (strokePx * 3.6f).coerceIn(dpToPxF(13f), dpToPxF(28f))
            val headHalfW = headLen * 0.56f
            val baseX = tipX - ux * headLen
            val baseY = tipY - uy * headLen

            scratchPath.reset()
            scratchPath.moveTo(baseX + px * headHalfW, baseY + py * headHalfW)
            scratchPath.lineTo(tipX, tipY)
            scratchPath.lineTo(baseX - px * headHalfW, baseY - py * headHalfW)

            glowPaint.color = withAlpha(colorArgb, (alpha * 64f).roundToInt())
            glowPaint.strokeWidth = strokePx * 2.0f
            canvas.drawPath(scratchPath, glowPaint)

            strokePaint.color = withAlpha(colorArgb, (alpha * 255f).roundToInt())
            strokePaint.strokeWidth = strokePx
            canvas.drawPath(scratchPath, strokePaint)
        }

        private fun buildSmoothPath(points: List<StrokePoint>, outPath: Path) {
            outPath.reset()
            if (points.isEmpty()) return
            val first = points.first()
            outPath.moveTo(first.x, first.y)
            if (points.size == 1) {
                outPath.lineTo(first.x + 0.1f, first.y)
                return
            }
            for (i in 1 until points.lastIndex) {
                val curr = points[i]
                val next = points[i + 1]
                val midX = (curr.x + next.x) * 0.5f
                val midY = (curr.y + next.y) * 0.5f
                outPath.quadTo(curr.x, curr.y, midX, midY)
            }
            val last = points.last()
            outPath.lineTo(last.x, last.y)
        }

        private fun withAlpha(color: Int, alpha: Int): Int =
            (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

        private fun dpToPxF(dp: Float): Float =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
    }
}

internal fun AnnotationTool.shortLabel(): String = when (this) {
    AnnotationTool.SMART_AUTO -> "✦ Smart"
    AnnotationTool.STRAIGHT_ARROW -> "↗ Arrow"
    AnnotationTool.CURVED_ARROW -> "⤴ Curved"
    AnnotationTool.CIRCLE_ARROW -> "◎→ Circ→"
    AnnotationTool.CIRCLE_OVAL -> "◯ Circle"
    AnnotationTool.UNDERLINE -> "▁ Line"
    AnnotationTool.HIGHLIGHTER -> "▰ Marker"
    AnnotationTool.BOX -> "▢ Box"
    AnnotationTool.DOUBLE_ARROW -> "↔ Double"
    AnnotationTool.SPOTLIGHT -> "◉ Spot"
    AnnotationTool.STEP_BADGE -> "① Steps"
    AnnotationTool.CHECK_STAMP -> "✓ Check"
    AnnotationTool.CROSS_STAMP -> "✕ Cross"
}
