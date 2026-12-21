package com.presentercast.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SweepGradient
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.camera.view.PreviewView
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.CameraLayoutMode
import com.presentercast.settings.CameraResolution
import com.presentercast.settings.CameraRingStyle
import com.presentercast.settings.CameraShape
import com.presentercast.settings.CameraSizePreset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Dual-mode floating camera overlay container:
 * 1. **Direct Camera Lens Mode (`BackgroundMode.ORIGINAL`)**: Hosts a hardware-accelerated
 *    CameraX [PreviewView] (`TextureView` GPU surface, zero-CPU pixel copies, zero MediaPipe)
 *    clipped cleanly via GPU [ViewOutlineProvider] so the phone stays cool like the stock camera.
 * 2. **AI Background Mode (`CUTOUT`, `SOLID_COLOR`, `BLUR`)**: Hides [previewView] and renders
 *    throttled segmented ARGB bitmaps on the lightweight chrome overlay canvas.
 */
class CameraBubbleOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private enum class TouchMode {
        NONE,
        WINDOW_DRAG,
        SPLIT_HANDLE,
        EXPAND_SHRINK_BUTTON,
        CORNER_RESIZE,
        PINCH
    }

    var onDragBy: ((dx: Int, dy: Int) -> Unit)? = null
    var onScaleChanged: ((scale: Float) -> Unit)? = null
    var onSplitDragBy: ((dyPx: Int) -> Unit)? = null
    var onSplitDragFinished: (() -> Unit)? = null
    var onExpandShrinkTapped: (() -> Unit)? = null

    val previewView: PreviewView = PreviewView(context).apply {
        // COMPATIBLE uses TextureView under the hood so it works seamlessly inside WindowManager
        // TYPE_APPLICATION_OVERLAY windows, clips cleanly with ViewOutlineProvider, and is captured
        // cleanly by MediaProjection screen recordings with zero CPU pixel processing.
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
        clipToOutline = true
        isClickable = false
        isFocusable = false
        visibility = View.VISIBLE
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val w = view.width
                val h = view.height
                if (w <= 0 || h <= 0) return
                when (state.layoutMode) {
                    CameraLayoutMode.BUBBLE -> {
                        when (state.shape) {
                            CameraShape.CIRCLE -> outline.setOval(0, 0, w, h)
                            CameraShape.BOX -> {
                                val r = minOf(w, h) * BOX_CORNER_RATIO
                                outline.setRoundRect(0, 0, w, h, r)
                            }
                            CameraShape.PORTRAIT_CAPSULE -> {
                                val r = minOf(w, h) * 0.5f
                                outline.setRoundRect(0, 0, w, h, r)
                            }
                            CameraShape.BORDERLESS_CUTOUT -> {
                                val r = minOf(w, h) * 0.16f
                                outline.setRoundRect(0, 0, w, h, r)
                            }
                        }
                    }

                    CameraLayoutMode.HALF_TOP -> {
                        val r = minOf(dpToPx(REACTION_CORNER_DP), w * 0.12f, h * 0.25f)
                        outline.setRoundRect(0, -r.roundToInt(), w, h, r)
                    }

                    CameraLayoutMode.HALF_BOTTOM -> {
                        val r = minOf(dpToPx(REACTION_CORNER_DP), w * 0.12f, h * 0.25f)
                        outline.setRoundRect(0, 0, w, h + r.roundToInt(), r)
                    }

                    CameraLayoutMode.CORNER_LARGE -> {
                        val r = minOf(dpToPx(REACTION_CORNER_DP), w * 0.18f, h * 0.18f)
                        outline.setRoundRect(0, 0, w, h, r)
                    }
                }
            }
        }
    }

    private val chromeView: View = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            drawChromeOverlay(canvas)
        }
    }.apply {
        isClickable = false
        isFocusable = false
    }

    private var directLensActive: Boolean = true
    private var controlsVisible: Boolean = true
    private var resizeStartScale: Float = 1f
    private var resizeStartDistance: Float = 1f

    private val hideControlsRunnable = Runnable {
        if (controlsVisible) {
            controlsVisible = false
            chromeView.invalidate()
        }
    }

    private var state: CameraBubbleState = CameraBubbleState(
        shape = CameraShape.CIRCLE,
        sizePreset = CameraSizePreset.MEDIUM,
        customScale = 1f,
        ringStyle = CameraRingStyle.GRADIENT_GLOW,
        ringColorArgb = 0xFF00D4FF.toInt(),
        ringWidthDp = 3f,
        presenterLabelEnabled = false,
        presenterLabel = "",
        backgroundMode = BackgroundMode.ORIGINAL,
        solidBgColorArgb = 0xFF1A1A2E.toInt(),
        useFrontCamera = true,
        mirror = true,
        zoomRatio = 1f,
        exposureCompensation = 0,
        resolution = CameraResolution.P480,
        fpsCap = 24,
        layoutMode = CameraLayoutMode.BUBBLE,
        splitFraction = CameraLayoutGeometry.DEFAULT_SPLIT_FRACTION,
        reactionLayoutUnlocked = false
    )

    private val writeLock = Any()
    private val frameLock = Any()
    @Volatile
    private var isDisposed = false
    private var frontBitmap: Bitmap? = null
    private var backBitmap: Bitmap? = null

    private var targetVoiceLevel: Float = 0f
    private var smoothedVoiceLevel: Float = 0f

    private val clipPath = Path()
    private val reactionRingPath = Path()
    private val frameRect = RectF()
    private val ringRect = RectF()
    private val labelPillRect = RectF()
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val splitHandleTouchRect = RectF()
    private val splitHandleVisualRect = RectF()
    private val expandShrinkVisualRect = RectF()
    private val expandShrinkTouchRect = RectF()

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xDD111827.toInt()
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val voiceBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val labelPillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xCC0F172A.toInt()
    }
    private val labelPillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1f)
        color = 0x44FFFFFF
    }
    private val labelTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = spToPx(12f)
        isFakeBoldText = true
    }
    private val splitDividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.5f)
        color = 0x55FFFFFF
    }
    private val splitHandleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.5f)
        color = 0x770F172A
    }
    private val splitHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xD9FFFFFF.toInt()
    }
    private val expandButtonFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xB80F172A.toInt()
    }
    private val expandButtonRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1f)
        color = 0x66FFFFFF
    }
    private val expandButtonIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.75f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }

    private var cachedGradientColor: Int = 0
    private var cachedGradientCx: Float = -1f
    private var cachedGradientCy: Float = -1f
    private var cachedSweepShader: SweepGradient? = null
    private val shaderMatrix = Matrix()

    private var cachedLabelText: String = ""
    private var cachedLabelMaxWidth: Int = -1
    private var labelLayout: StaticLayout? = null

    private var explicitWidthPx: Int = 0
    private var explicitHeightPx: Int = 0
    private var desiredWidthPx: Int = 0
    private var desiredHeightPx: Int = 0
    private var bubbleWidthPx: Float = 0f
    private var bubbleHeightPx: Float = 0f
    private var horizontalPaddingPx: Float = 0f
    private var topPaddingPx: Float = 0f

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var touchMode: TouchMode = TouchMode.NONE
    private var isPinching = false
    private var isDragging = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f

    private val scaleGestureDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (isReactionMode()) return false
                isPinching = true
                isDragging = false
                touchMode = TouchMode.PINCH
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (isReactionMode()) return false
                val factor = detector.scaleFactor
                if (!factor.isFinite() || factor <= 0f) return false
                val nextScale = (state.customScale * factor)
                    .coerceIn(CameraBubbleState.MIN_CUSTOM_SCALE, CameraBubbleState.MAX_CUSTOM_SCALE)
                if (abs(nextScale - state.customScale) > 0.002f) {
                    state = state.copy(customScale = nextScale)
                    recomputeMetricsAndLayout()
                    onScaleChanged?.invoke(nextScale)
                }
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isPinching = false
            }
        }
    )

    init {
        isClickable = true
        isFocusable = false
        clipChildren = false
        clipToPadding = false
        setWillNotDraw(true)

        addView(previewView, LayoutParams(1, 1))
        addView(chromeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        recomputeMetricsAndLayout()
        showControlsTemporarily(INITIAL_CONTROLS_VISIBLE_MS)
    }

    fun showControlsTemporarily(durationMs: Long = AUTO_HIDE_CONTROLS_MS) {
        removeCallbacks(hideControlsRunnable)
        if (!controlsVisible) {
            controlsVisible = true
            chromeView.invalidate()
        }
        postDelayed(hideControlsRunnable, durationMs)
    }

    fun hideControlsNow() {
        removeCallbacks(hideControlsRunnable)
        if (controlsVisible) {
            controlsVisible = false
            chromeView.invalidate()
        }
    }

    fun setDirectLensActive(active: Boolean) {
        if (directLensActive == active) return
        directLensActive = active
        previewView.visibility = if (active) View.VISIBLE else View.GONE
        if (active) {
            releaseBitmapsOnly()
            applyPreviewMirrorTransform()
            previewView.invalidateOutline()
        }
        chromeView.invalidate()
    }

    fun setExplicitDimensions(widthPx: Int, heightPx: Int) {
        val nextW = widthPx.coerceAtLeast(0)
        val nextH = heightPx.coerceAtLeast(0)
        if (explicitWidthPx == nextW && explicitHeightPx == nextH) return
        explicitWidthPx = nextW
        explicitHeightPx = nextH
        recomputeMetricsAndLayout()
    }

    fun updateState(newState: CameraBubbleState) {
        val layoutChanged = newState.layoutMode != state.layoutMode ||
            abs(newState.splitFraction - state.splitFraction) > 0.0001f ||
            newState.reactionLayoutUnlocked != state.reactionLayoutUnlocked

        val sizeChanged = layoutChanged ||
            newState.shape != state.shape ||
            newState.sizePreset != state.sizePreset ||
            abs(newState.customScale - state.customScale) > 0.001f ||
            abs(newState.ringWidthDp - state.ringWidthDp) > 0.01f ||
            newState.ringStyle != state.ringStyle ||
            hasLabel(newState) != hasLabel(state)

        val labelChanged = newState.presenterLabel != state.presenterLabel ||
            newState.presenterLabelEnabled != state.presenterLabelEnabled

        state = newState
        applyPreviewMirrorTransform()
        previewView.invalidateOutline()

        if (sizeChanged || labelChanged) {
            recomputeMetricsAndLayout()
        } else {
            rebuildRingShaderIfNeeded()
            chromeView.invalidate()
        }
    }

    fun setVoiceLevel(level: Float) {
        val clamped = if (level.isFinite()) level.coerceIn(0f, 1f) else 0f
        if (abs(clamped - targetVoiceLevel) > 0.01f || (clamped == 0f && targetVoiceLevel != 0f)) {
            targetVoiceLevel = clamped
            if (state.ringStyle == CameraRingStyle.VOICE_REACTIVE) {
                chromeView.postInvalidateOnAnimation()
            }
        }
    }

    /**
     * Thread-safe, allocation-free frame submission used ONLY in AI Background modes.
     */
    fun updateFramePixels(argb: IntArray, width: Int, height: Int) {
        if (isDisposed || directLensActive || width <= 0 || height <= 0 || argb.size < width * height) return

        synchronized(writeLock) {
            if (isDisposed || directLensActive) return
            var writeBmp = backBitmap
            if (writeBmp == null || writeBmp.isRecycled || writeBmp.width != width || writeBmp.height != height) {
                writeBmp?.recycle()
                writeBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                    setHasAlpha(true)
                }
                backBitmap = writeBmp
            }

            writeBmp.setPixels(argb, 0, width, 0, 0, width, height)

            synchronized(frameLock) {
                if (isDisposed || directLensActive) return
                val previousFront = frontBitmap
                frontBitmap = writeBmp
                backBitmap = previousFront
            }
        }
        chromeView.postInvalidateOnAnimation()
    }

    fun clearFrame() {
        isDisposed = true
        releaseBitmapsOnly()
        chromeView.postInvalidate()
    }

    private fun releaseBitmapsOnly() {
        synchronized(writeLock) {
            synchronized(frameLock) {
                frontBitmap?.recycle()
                frontBitmap = null
            }
            backBitmap?.recycle()
            backBitmap = null
        }
    }

    private fun applyPreviewMirrorTransform() {
        // CameraX PreviewView already mirrors front cameras automatically; adjust only when
        // the user flips the mirror preference relative to the lens default.
        val needsFlipX = if (state.useFrontCamera) !state.mirror else state.mirror
        previewView.scaleX = if (needsFlipX) -1f else 1f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(desiredWidthPx, widthMeasureSpec)
        val h = resolveSize(desiredHeightPx, heightMeasureSpec)
        setMeasuredDimension(w, h)
        // Always compute exact frameRect for measured (w, h) BEFORE measuring previewView
        // so TextureView/PreviewView matches the ring bounds with zero offset.
        rebuildGeometry(w.toFloat(), h.toFloat())

        val pvW = frameRect.width().roundToInt().coerceAtLeast(1)
        val pvH = frameRect.height().roundToInt().coerceAtLeast(1)
        previewView.measure(
            MeasureSpec.makeMeasureSpec(pvW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(pvH, MeasureSpec.EXACTLY)
        )
        chromeView.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = right - left
        val h = bottom - top
        rebuildGeometry(w.toFloat(), h.toFloat())
        val fl = frameRect.left.roundToInt()
        val ft = frameRect.top.roundToInt()
        val fr = frameRect.right.roundToInt().coerceAtLeast(fl + 1)
        val fb = frameRect.bottom.roundToInt().coerceAtLeast(ft + 1)
        previewView.layout(fl, ft, fr, fb)
        previewView.pivotX = (fr - fl) * 0.5f
        previewView.pivotY = (fb - ft) * 0.5f
        applyPreviewMirrorTransform()
        previewView.invalidateOutline()
        chromeView.layout(0, 0, w, h)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isDisposed = false
        showControlsTemporarily(INITIAL_CONTROLS_VISIBLE_MS)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideControlsRunnable)
        clearFrame()
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isReactionMode() &&
            touchMode != TouchMode.SPLIT_HANDLE &&
            touchMode != TouchMode.EXPAND_SHRINK_BUTTON
        ) {
            scaleGestureDetector.onTouchEvent(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(hideControlsRunnable)
                val wasControlsVisible = controlsVisible
                if (!controlsVisible) {
                    controlsVisible = true
                    chromeView.invalidate()
                }
                activePointerId = event.getPointerId(0)
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                isDragging = false

                val localX = event.x
                val localY = event.y
                touchMode = when {
                    wasControlsVisible && shouldShowExpandShrinkButton() && expandShrinkTouchRect.contains(localX, localY) -> {
                        resizeStartScale = state.customScale
                        resizeStartDistance = dpToPx(144f).coerceAtLeast(1f)
                        TouchMode.EXPAND_SHRINK_BUTTON
                    }
                    isHalfScreenMode() && splitHandleTouchRect.contains(localX, localY) ->
                        TouchMode.SPLIT_HANDLE
                    state.layoutMode == CameraLayoutMode.BUBBLE ||
                        state.layoutMode == CameraLayoutMode.CORNER_LARGE ->
                        TouchMode.WINDOW_DRAG
                    else -> TouchMode.NONE
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (touchMode == TouchMode.WINDOW_DRAG) {
                    isDragging = false
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (isPinching) {
                    touchMode = TouchMode.PINCH
                    return true
                }
                if (event.pointerCount == 1) {
                    val rawX = event.rawX
                    val rawY = event.rawY
                    when (touchMode) {
                        TouchMode.SPLIT_HANDLE -> {
                            if (!isDragging && abs(rawY - downRawY) >= touchSlop) {
                                isDragging = true
                                lastRawY = rawY
                            } else if (isDragging) {
                                val dy = (rawY - lastRawY).roundToInt()
                                if (dy != 0) {
                                    lastRawY += dy
                                    onSplitDragBy?.invoke(dy)
                                }
                            }
                        }

                        TouchMode.WINDOW_DRAG -> {
                            if (!isDragging && hypot(rawX - downRawX, rawY - downRawY) >= touchSlop) {
                                isDragging = true
                                lastRawX = rawX
                                lastRawY = rawY
                            } else if (isDragging) {
                                val dx = (rawX - lastRawX).roundToInt()
                                val dy = (rawY - lastRawY).roundToInt()
                                if (dx != 0 || dy != 0) {
                                    lastRawX += dx
                                    lastRawY += dy
                                    onDragBy?.invoke(dx, dy)
                                }
                            }
                        }

                        TouchMode.EXPAND_SHRINK_BUTTON -> {
                            if (hypot(rawX - downRawX, rawY - downRawY) >= touchSlop) {
                                if (state.layoutMode == CameraLayoutMode.BUBBLE) {
                                    // Dragging the ⤢ arrow resizes the camera bubble smoothly in real time!
                                    touchMode = TouchMode.CORNER_RESIZE
                                    isDragging = true
                                } else {
                                    touchMode = TouchMode.NONE
                                }
                            }
                        }

                        TouchMode.CORNER_RESIZE -> {
                            // Top-right corner handle: dragging right (+dx) or up (-dy) enlarges;
                            // dragging left (-dx) or down (+dy) shrinks smoothly.
                            val diagDelta = ((rawX - downRawX) - (rawY - downRawY)) * 0.65f
                            val scaleDelta = diagDelta / resizeStartDistance
                            val nextScale = (resizeStartScale + scaleDelta)
                                .coerceIn(CameraBubbleState.MIN_CUSTOM_SCALE, CameraBubbleState.MAX_CUSTOM_SCALE)
                            if (abs(nextScale - state.customScale) > 0.004f) {
                                state = state.copy(customScale = nextScale)
                                recomputeMetricsAndLayout()
                                onScaleChanged?.invoke(nextScale)
                            }
                        }

                        TouchMode.NONE, TouchMode.PINCH -> Unit
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                    }
                }
                lastRawX = event.rawX
                lastRawY = event.rawY
                downRawX = event.rawX
                downRawY = event.rawY
                if (touchMode != TouchMode.SPLIT_HANDLE) {
                    isDragging = false
                }
            }

            MotionEvent.ACTION_UP -> {
                when (touchMode) {
                    TouchMode.EXPAND_SHRINK_BUTTON -> {
                        if (!isDragging) {
                            onExpandShrinkTapped?.invoke()
                            performClick()
                        }
                    }

                    TouchMode.CORNER_RESIZE -> {
                        // Resize already committed smoothly on move
                    }

                    TouchMode.SPLIT_HANDLE -> {
                        if (isDragging) {
                            onSplitDragFinished?.invoke()
                        } else {
                            performClick()
                        }
                    }

                    else -> {
                        if (!isDragging && !isPinching) {
                            performClick()
                        }
                    }
                }
                val hideDelay = if (!isDragging && !isPinching) TAP_CONTROLS_VISIBLE_MS else AUTO_HIDE_CONTROLS_MS
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isDragging = false
                touchMode = TouchMode.NONE
                showControlsTemporarily(hideDelay)
            }

            MotionEvent.ACTION_CANCEL -> {
                if (touchMode == TouchMode.SPLIT_HANDLE && isDragging) {
                    onSplitDragFinished?.invoke()
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isDragging = false
                isPinching = false
                touchMode = TouchMode.NONE
                showControlsTemporarily(AUTO_HIDE_CONTROLS_MS)
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun drawChromeOverlay(canvas: Canvas) {
        if (state.ringStyle == CameraRingStyle.VOICE_REACTIVE) {
            val delta = targetVoiceLevel - smoothedVoiceLevel
            if (abs(delta) > 0.01f) {
                smoothedVoiceLevel += delta * 0.32f
                chromeView.postInvalidateOnAnimation()
            } else {
                smoothedVoiceLevel = targetVoiceLevel
            }
        } else {
            smoothedVoiceLevel = 0f
        }

        val isTrueCutout = !directLensActive &&
            state.shape == CameraShape.BORDERLESS_CUTOUT &&
            state.backgroundMode == BackgroundMode.CUTOUT

        // When using Direct Lens Mode (ORIGINAL), TextureView renders the hardware camera frame directly!
        if (!directLensActive) {
            val saveCount = canvas.save()
            if (!isTrueCutout) {
                canvas.clipPath(clipPath)
                if (state.backgroundMode != BackgroundMode.CUTOUT) {
                    placeholderPaint.color = if (state.backgroundMode == BackgroundMode.SOLID_COLOR) {
                        state.solidBgColorArgb
                    } else {
                        0xDD111827.toInt()
                    }
                    canvas.drawRect(frameRect, placeholderPaint)
                }
            }

            synchronized(frameLock) {
                val bmp = frontBitmap
                if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                    computeCenterCropSrcRect(bmp.width, bmp.height, frameRect, srcRect)
                    dstRect.set(frameRect)
                    canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
                } else if (isTrueCutout || (isReactionMode() && state.backgroundMode == BackgroundMode.CUTOUT)) {
                    placeholderPaint.color = 0x77111827
                    if (isReactionMode()) {
                        canvas.drawRect(frameRect, placeholderPaint)
                    } else {
                        val radius = minOf(frameRect.width(), frameRect.height()) * 0.18f
                        canvas.drawRoundRect(frameRect, radius, radius, placeholderPaint)
                    }
                }
            }
            canvas.restoreToCount(saveCount)
        }

        if (isTrueCutout) {
            drawBorderlessVoiceBarIfNeeded(canvas)
        } else {
            drawFrameRing(canvas)
        }

        drawPresenterLabelPill(canvas)
        drawSplitHandleIfNeeded(canvas)
        drawExpandShrinkButtonIfNeeded(canvas)
    }

    private fun drawFrameRing(canvas: Canvas) {
        val style = state.ringStyle
        if (style == CameraRingStyle.NONE) return
        if (frameRect.width() <= 0f || frameRect.height() <= 0f) return

        val baseWidth = dpToPx(state.ringWidthDp)
        val color = state.ringColorArgb
        val halfW = baseWidth * 0.5f
        val reaction = isReactionMode()

        when (style) {
            CameraRingStyle.NONE -> Unit

            CameraRingStyle.SOLID -> {
                ringRect.set(frameRect)
                if (reaction) {
                    ringRect.inset(halfW, halfW)
                } else {
                    ringRect.inset(-halfW * 0.4f, -halfW * 0.4f)
                }
                ringPaint.shader = null
                ringPaint.color = color
                ringPaint.strokeWidth = baseWidth
                drawRingGeometry(canvas, ringRect, ringPaint)
            }

            CameraRingStyle.GRADIENT_GLOW -> {
                glowPaint.color = withAlpha(color, 72)
                glowPaint.strokeWidth = if (reaction) baseWidth * 2.0f else baseWidth * 2.5f
                ringRect.set(frameRect)
                if (reaction) {
                    ringRect.inset(glowPaint.strokeWidth * 0.5f, glowPaint.strokeWidth * 0.5f)
                } else {
                    ringRect.inset(-baseWidth * 0.35f, -baseWidth * 0.35f)
                }
                drawRingGeometry(canvas, ringRect, glowPaint)

                rebuildRingShaderIfNeeded()
                ringPaint.shader = cachedSweepShader
                ringPaint.color = color
                ringPaint.strokeWidth = baseWidth
                ringRect.set(frameRect)
                if (reaction) {
                    ringRect.inset(halfW, halfW)
                } else {
                    ringRect.inset(-halfW * 0.3f, -halfW * 0.3f)
                }
                drawRingGeometry(canvas, ringRect, ringPaint)
            }

            CameraRingStyle.VOICE_REACTIVE -> {
                val level = smoothedVoiceLevel.coerceIn(0f, 1f)
                if (level > 0.02f) {
                    val pulseExpand = baseWidth * (0.8f + level * 2.1f)
                    glowPaint.color = withAlpha(color, (40 + level * 145).roundToInt().coerceIn(0, 220))
                    glowPaint.strokeWidth = if (reaction) {
                        baseWidth * (1.2f + level * 1.4f)
                    } else {
                        baseWidth * (1.4f + level * 2.0f)
                    }
                    ringRect.set(frameRect)
                    if (reaction) {
                        ringRect.inset(glowPaint.strokeWidth * 0.5f, glowPaint.strokeWidth * 0.5f)
                    } else {
                        ringRect.inset(-pulseExpand, -pulseExpand)
                    }
                    drawRingGeometry(canvas, ringRect, glowPaint)
                }

                rebuildRingShaderIfNeeded()
                ringPaint.shader = cachedSweepShader
                ringPaint.color = color
                ringPaint.strokeWidth = baseWidth * (1f + level * 0.45f)
                ringRect.set(frameRect)
                if (reaction) {
                    ringRect.inset(ringPaint.strokeWidth * 0.5f, ringPaint.strokeWidth * 0.5f)
                } else {
                    ringRect.inset(-halfW * 0.35f, -halfW * 0.35f)
                }
                drawRingGeometry(canvas, ringRect, ringPaint)
            }
        }
    }

    private fun drawBorderlessVoiceBarIfNeeded(canvas: Canvas) {
        if (state.ringStyle != CameraRingStyle.VOICE_REACTIVE) return
        val level = smoothedVoiceLevel.coerceIn(0f, 1f)
        if (level <= 0.02f) return

        val barWidth = dpToPx(24f + level * 28f)
        val barHeight = dpToPx(4f)
        val cx = frameRect.centerX()
        val cy = if (state.layoutMode == CameraLayoutMode.HALF_TOP) {
            frameRect.bottom - dpToPx(22f)
        } else {
            frameRect.bottom - dpToPx(6f)
        }
        voiceBarPaint.color = withAlpha(state.ringColorArgb, (140 + level * 115).roundToInt().coerceIn(0, 255))
        ringRect.set(cx - barWidth * 0.5f, cy - barHeight * 0.5f, cx + barWidth * 0.5f, cy + barHeight * 0.5f)
        canvas.drawRoundRect(ringRect, barHeight * 0.5f, barHeight * 0.5f, voiceBarPaint)
    }

    private fun drawRingGeometry(canvas: Canvas, bounds: RectF, paint: Paint) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) return
        when (state.layoutMode) {
            CameraLayoutMode.BUBBLE -> {
                when (state.shape) {
                    CameraShape.CIRCLE -> canvas.drawOval(bounds, paint)
                    CameraShape.BOX -> {
                        val r = minOf(bounds.width(), bounds.height()) * BOX_CORNER_RATIO
                        canvas.drawRoundRect(bounds, r, r, paint)
                    }
                    CameraShape.PORTRAIT_CAPSULE -> {
                        val r = minOf(bounds.width(), bounds.height()) * 0.5f
                        canvas.drawRoundRect(bounds, r, r, paint)
                    }
                    CameraShape.BORDERLESS_CUTOUT -> {
                        val r = minOf(bounds.width(), bounds.height()) * 0.16f
                        canvas.drawRoundRect(bounds, r, r, paint)
                    }
                }
            }

            CameraLayoutMode.HALF_TOP -> {
                val r = minOf(dpToPx(REACTION_CORNER_DP), bounds.width() * 0.12f, bounds.height() * 0.25f)
                reactionRingPath.reset()
                reactionRingPath.addRoundRect(
                    bounds,
                    floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r),
                    Path.Direction.CW
                )
                canvas.drawPath(reactionRingPath, paint)
            }

            CameraLayoutMode.HALF_BOTTOM -> {
                val r = minOf(dpToPx(REACTION_CORNER_DP), bounds.width() * 0.12f, bounds.height() * 0.25f)
                reactionRingPath.reset()
                reactionRingPath.addRoundRect(
                    bounds,
                    floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f),
                    Path.Direction.CW
                )
                canvas.drawPath(reactionRingPath, paint)
            }

            CameraLayoutMode.CORNER_LARGE -> {
                val r = minOf(dpToPx(REACTION_CORNER_DP), bounds.width() * 0.18f, bounds.height() * 0.18f)
                canvas.drawRoundRect(bounds, r, r, paint)
            }
        }
    }

    private fun drawPresenterLabelPill(canvas: Canvas) {
        val layout = labelLayout ?: return
        if (!hasLabel(state)) return

        val lineWidth = if (layout.lineCount > 0) layout.getLineWidth(0) else 0f
        val padH = dpToPx(10f)
        val padV = dpToPx(4f)
        val maxPillWidth = (frameRect.width() - dpToPx(16f)).coerceAtLeast(dpToPx(44f))
        val pillWidth = minOf(maxPillWidth, lineWidth + padH * 2f).coerceAtLeast(dpToPx(44f))
        val pillHeight = layout.height + padV * 2f

        val cx = frameRect.centerX()
        val bottomY = when (state.layoutMode) {
            CameraLayoutMode.BUBBLE ->
                minOf(height.toFloat() - dpToPx(2f), frameRect.bottom + pillHeight * 0.42f)
            CameraLayoutMode.HALF_TOP ->
                (frameRect.bottom - dpToPx(24f)).coerceAtLeast(pillHeight + dpToPx(4f))
            CameraLayoutMode.HALF_BOTTOM,
            CameraLayoutMode.CORNER_LARGE ->
                (frameRect.bottom - dpToPx(10f)).coerceAtLeast(pillHeight + dpToPx(4f))
        }
        val topY = bottomY - pillHeight

        labelPillRect.set(cx - pillWidth * 0.5f, topY, cx + pillWidth * 0.5f, bottomY)
        val cornerRadius = pillHeight * 0.5f
        canvas.drawRoundRect(labelPillRect, cornerRadius, cornerRadius, labelPillPaint)
        canvas.drawRoundRect(labelPillRect, cornerRadius, cornerRadius, labelPillBorderPaint)

        val save = canvas.save()
        val textLeft = labelPillRect.centerX() - layout.width * 0.5f
        val textTop = labelPillRect.centerY() - layout.height * 0.5f
        canvas.translate(textLeft, textTop)
        layout.draw(canvas)
        canvas.restoreToCount(save)
    }

    private fun drawSplitHandleIfNeeded(canvas: Canvas) {
        if (!isHalfScreenMode()) return
        if (frameRect.width() <= 0f || frameRect.height() <= 0f) return

        val dividerY = if (state.layoutMode == CameraLayoutMode.HALF_TOP) {
            frameRect.bottom - dpToPx(1f)
        } else {
            frameRect.top + dpToPx(1f)
        }
        canvas.drawLine(frameRect.left, dividerY, frameRect.right, dividerY, splitDividerPaint)

        val barW = minOf(dpToPx(56f), frameRect.width() * 0.32f)
        val barH = dpToPx(5f)
        val cx = frameRect.centerX()
        val cy = if (state.layoutMode == CameraLayoutMode.HALF_TOP) {
            frameRect.bottom - dpToPx(10f)
        } else {
            frameRect.top + dpToPx(10f)
        }
        splitHandleVisualRect.set(cx - barW * 0.5f, cy - barH * 0.5f, cx + barW * 0.5f, cy + barH * 0.5f)
        val radius = barH * 0.5f
        canvas.drawRoundRect(splitHandleVisualRect, radius, radius, splitHandleFillPaint)
        canvas.drawRoundRect(splitHandleVisualRect, radius, radius, splitHandleStrokePaint)
    }

    private fun drawExpandShrinkButtonIfNeeded(canvas: Canvas) {
        if (!controlsVisible || !shouldShowExpandShrinkButton()) return
        if (expandShrinkVisualRect.width() <= 0f || expandShrinkVisualRect.height() <= 0f) return

        val cx = expandShrinkVisualRect.centerX()
        val cy = expandShrinkVisualRect.centerY()
        val radius = expandShrinkVisualRect.width() * 0.5f
        canvas.drawCircle(cx, cy, radius, expandButtonFillPaint)
        canvas.drawCircle(cx, cy, radius, expandButtonRimPaint)

        val arm = expandShrinkVisualRect.width() * 0.24f
        val head = dpToPx(3.6f)
        if (state.layoutMode == CameraLayoutMode.BUBBLE) {
            canvas.drawLine(cx - arm, cy + arm, cx + arm, cy - arm, expandButtonIconPaint)
            canvas.drawLine(cx + arm, cy - arm, cx + arm - head, cy - arm, expandButtonIconPaint)
            canvas.drawLine(cx + arm, cy - arm, cx + arm, cy - arm + head, expandButtonIconPaint)
            canvas.drawLine(cx - arm, cy + arm, cx - arm + head, cy + arm, expandButtonIconPaint)
            canvas.drawLine(cx - arm, cy + arm, cx - arm, cy + arm - head, expandButtonIconPaint)
        } else {
            val gap = dpToPx(1.6f)
            canvas.drawLine(cx + arm, cy - arm, cx + gap, cy - gap, expandButtonIconPaint)
            canvas.drawLine(cx + gap, cy - gap, cx + gap + head, cy - gap, expandButtonIconPaint)
            canvas.drawLine(cx + gap, cy - gap, cx + gap, cy - gap - head, expandButtonIconPaint)

            canvas.drawLine(cx - arm, cy + arm, cx - gap, cy + gap, expandButtonIconPaint)
            canvas.drawLine(cx - gap, cy + gap, cx - gap - head, cy + gap, expandButtonIconPaint)
            canvas.drawLine(cx - gap, cy + gap, cx - gap, cy + gap + head, expandButtonIconPaint)
        }
    }

    private fun recomputeMetricsAndLayout() {
        if (isReactionMode() && explicitWidthPx > 0 && explicitHeightPx > 0) {
            bubbleWidthPx = explicitWidthPx.toFloat()
            bubbleHeightPx = explicitHeightPx.toFloat()
            horizontalPaddingPx = 0f
            topPaddingPx = 0f
            rebuildLabelLayoutIfNeeded()
            desiredWidthPx = explicitWidthPx
            desiredHeightPx = explicitHeightPx
            rebuildGeometry(desiredWidthPx.toFloat(), desiredHeightPx.toFloat())
            requestLayout()
            chromeView.invalidate()
            return
        }

        val baseDp = when (state.sizePreset) {
            CameraSizePreset.SMALL -> 104f
            CameraSizePreset.MEDIUM -> 144f
            CameraSizePreset.LARGE -> 192f
        }
        val scale = state.customScale.coerceIn(
            CameraBubbleState.MIN_CUSTOM_SCALE,
            CameraBubbleState.MAX_CUSTOM_SCALE
        )
        val basePx = dpToPx(baseDp * scale)

        when (state.shape) {
            CameraShape.CIRCLE, CameraShape.BOX -> {
                bubbleWidthPx = basePx
                bubbleHeightPx = basePx
            }
            CameraShape.PORTRAIT_CAPSULE -> {
                bubbleWidthPx = basePx * 0.82f
                bubbleHeightPx = basePx * 1.18f
            }
            CameraShape.BORDERLESS_CUTOUT -> {
                bubbleWidthPx = basePx * 1.05f
                bubbleHeightPx = basePx * 1.20f
            }
        }

        val ringPx = dpToPx(state.ringWidthDp)
        val outerPad = maxOf(dpToPx(10f), ringPx * 3.0f)
        horizontalPaddingPx = outerPad
        topPaddingPx = outerPad

        rebuildLabelLayoutIfNeeded()
        val labelExtraBottom = if (labelLayout != null && hasLabel(state)) {
            (labelLayout!!.height + dpToPx(8f)) * 0.55f + dpToPx(4f)
        } else {
            0f
        }

        desiredWidthPx = (bubbleWidthPx + outerPad * 2f).roundToInt().coerceAtLeast(1)
        desiredHeightPx = (bubbleHeightPx + outerPad * 2f + labelExtraBottom).roundToInt().coerceAtLeast(1)
        rebuildGeometry(desiredWidthPx.toFloat(), desiredHeightPx.toFloat())
        requestLayout()
        chromeView.invalidate()
    }

    private fun rebuildGeometry(viewW: Float, viewH: Float) {
        if (isReactionMode()) {
            frameRect.set(0f, 0f, viewW, viewH)
            clipPath.reset()
            when (state.layoutMode) {
                CameraLayoutMode.HALF_TOP -> {
                    val r = minOf(dpToPx(REACTION_CORNER_DP), viewW * 0.12f, viewH * 0.25f)
                    clipPath.addRoundRect(
                        frameRect,
                        floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r),
                        Path.Direction.CW
                    )
                    val handleZoneH = minOf(dpToPx(SPLIT_HANDLE_TOUCH_HEIGHT_DP), viewH * 0.35f)
                    splitHandleTouchRect.set(0f, (viewH - handleZoneH).coerceAtLeast(0f), viewW, viewH)
                }

                CameraLayoutMode.HALF_BOTTOM -> {
                    val r = minOf(dpToPx(REACTION_CORNER_DP), viewW * 0.12f, viewH * 0.25f)
                    clipPath.addRoundRect(
                        frameRect,
                        floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f),
                        Path.Direction.CW
                    )
                    val handleZoneH = minOf(dpToPx(SPLIT_HANDLE_TOUCH_HEIGHT_DP), viewH * 0.35f)
                    splitHandleTouchRect.set(0f, 0f, viewW, handleZoneH)
                }

                CameraLayoutMode.CORNER_LARGE -> {
                    val r = minOf(dpToPx(REACTION_CORNER_DP), viewW * 0.18f, viewH * 0.18f)
                    clipPath.addRoundRect(frameRect, r, r, Path.Direction.CW)
                    splitHandleTouchRect.setEmpty()
                }

                CameraLayoutMode.BUBBLE -> splitHandleTouchRect.setEmpty()
            }
        } else {
            val left = ((viewW - bubbleWidthPx) * 0.5f).coerceAtLeast(horizontalPaddingPx * 0.5f)
            val top = topPaddingPx.coerceAtMost((viewH - bubbleHeightPx).coerceAtLeast(0f))
            frameRect.set(left, top, left + bubbleWidthPx, top + bubbleHeightPx)

            clipPath.reset()
            when (state.shape) {
                CameraShape.CIRCLE -> clipPath.addOval(frameRect, Path.Direction.CW)
                CameraShape.BOX -> {
                    val r = minOf(frameRect.width(), frameRect.height()) * BOX_CORNER_RATIO
                    clipPath.addRoundRect(frameRect, r, r, Path.Direction.CW)
                }
                CameraShape.PORTRAIT_CAPSULE -> {
                    val r = minOf(frameRect.width(), frameRect.height()) * 0.5f
                    clipPath.addRoundRect(frameRect, r, r, Path.Direction.CW)
                }
                CameraShape.BORDERLESS_CUTOUT -> {
                    val r = minOf(frameRect.width(), frameRect.height()) * 0.16f
                    clipPath.addRoundRect(frameRect, r, r, Path.Direction.CW)
                }
            }
            splitHandleTouchRect.setEmpty()
        }

        rebuildExpandShrinkRects(viewW, viewH)
        rebuildRingShaderIfNeeded()
        rebuildLabelLayoutIfNeeded()
    }

    private fun rebuildExpandShrinkRects(viewW: Float, viewH: Float) {
        val badgeSize = dpToPx(26f)
        val halfBadge = badgeSize * 0.5f
        val touchSize = dpToPx(40f)
        val halfTouch = touchSize * 0.5f

        val minCenterX = halfBadge + dpToPx(2f)
        val maxCenterX = (viewW - halfBadge - dpToPx(2f)).coerceAtLeast(minCenterX)
        val minCenterY = halfBadge + dpToPx(2f)
        val maxCenterY = (viewH - halfBadge - dpToPx(2f)).coerceAtLeast(minCenterY)

        val (rawCx, rawCy) = when (state.layoutMode) {
            CameraLayoutMode.BUBBLE -> {
                val inset = dpToPx(6f)
                (frameRect.right - inset) to (frameRect.top + inset)
            }
            CameraLayoutMode.HALF_TOP -> {
                (frameRect.right - dpToPx(22f)) to dpToPx(48f).coerceAtMost(
                    (viewH - dpToPx(36f)).coerceAtLeast(minCenterY)
                )
            }
            CameraLayoutMode.HALF_BOTTOM -> {
                (frameRect.right - dpToPx(22f)) to dpToPx(48f)
            }
            CameraLayoutMode.CORNER_LARGE -> {
                (frameRect.right - dpToPx(20f)) to (frameRect.top + dpToPx(20f))
            }
        }

        val cx = rawCx.coerceIn(minCenterX, maxCenterX)
        val cy = rawCy.coerceIn(minCenterY, maxCenterY)
        expandShrinkVisualRect.set(cx - halfBadge, cy - halfBadge, cx + halfBadge, cy + halfBadge)
        expandShrinkTouchRect.set(
            (cx - halfTouch).coerceAtLeast(0f),
            (cy - halfTouch).coerceAtLeast(0f),
            (cx + halfTouch).coerceAtMost(viewW.coerceAtLeast(touchSize)),
            (cy + halfTouch).coerceAtMost(viewH.coerceAtLeast(touchSize))
        )
    }

    private fun isReactionMode(): Boolean = state.layoutMode != CameraLayoutMode.BUBBLE

    private fun isHalfScreenMode(): Boolean =
        state.layoutMode == CameraLayoutMode.HALF_TOP || state.layoutMode == CameraLayoutMode.HALF_BOTTOM

    private fun shouldShowExpandShrinkButton(): Boolean = true

    private fun rebuildRingShaderIfNeeded() {
        val cx = frameRect.centerX()
        val cy = frameRect.centerY()
        val color = state.ringColorArgb
        if (cachedSweepShader != null &&
            cachedGradientColor == color &&
            abs(cachedGradientCx - cx) < 0.5f &&
            abs(cachedGradientCy - cy) < 0.5f
        ) {
            return
        }
        cachedGradientColor = color
        cachedGradientCx = cx
        cachedGradientCy = cy

        val highlight = blendColors(color, Color.WHITE, 0.55f)
        val deeper = blendColors(color, 0xFF3B82F6.toInt(), 0.35f)
        cachedSweepShader = SweepGradient(
            cx,
            cy,
            intArrayOf(color, highlight, deeper, color),
            floatArrayOf(0f, 0.33f, 0.68f, 1f)
        ).also {
            shaderMatrix.setRotate(-45f, cx, cy)
            it.setLocalMatrix(shaderMatrix)
        }
    }

    private fun rebuildLabelLayoutIfNeeded() {
        if (!hasLabel(state)) {
            cachedLabelText = ""
            cachedLabelMaxWidth = -1
            labelLayout = null
            return
        }
        val text = state.presenterLabel.trim()
        val maxWidth = (bubbleWidthPx - dpToPx(12f)).roundToInt().coerceAtLeast(dpToPx(44f).roundToInt())
        if (labelLayout != null && cachedLabelText == text && cachedLabelMaxWidth == maxWidth) {
            return
        }
        cachedLabelText = text
        cachedLabelMaxWidth = maxWidth
        labelLayout = StaticLayout.Builder
            .obtain(text, 0, text.length, labelTextPaint, maxWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(false)
            .setMaxLines(1)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    private fun computeCenterCropSrcRect(bmpW: Int, bmpH: Int, dst: RectF, outSrc: Rect) {
        val dstW = dst.width().coerceAtLeast(1f)
        val dstH = dst.height().coerceAtLeast(1f)
        val bmpAspect = bmpW.toFloat() / bmpH.toFloat()
        val dstAspect = dstW / dstH

        if (bmpAspect > dstAspect) {
            val cropW = (bmpH * dstAspect).roundToInt().coerceIn(1, bmpW)
            val left = (bmpW - cropW) / 2
            outSrc.set(left, 0, left + cropW, bmpH)
        } else {
            val cropH = (bmpW / dstAspect).roundToInt().coerceIn(1, bmpH)
            val top = (bmpH - cropH) / 2
            outSrc.set(0, top, bmpW, top + cropH)
        }
    }

    private fun hasLabel(s: CameraBubbleState): Boolean =
        s.presenterLabelEnabled && s.presenterLabel.isNotBlank()

    private fun dpToPx(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)

    private fun spToPx(sp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    private fun withAlpha(color: Int, alpha: Int): Int =
        (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

    private fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val a = ((Color.alpha(c1) * inv) + (Color.alpha(c2) * ratio)).roundToInt().coerceIn(0, 255)
        val r = ((Color.red(c1) * inv) + (Color.red(c2) * ratio)).roundToInt().coerceIn(0, 255)
        val g = ((Color.green(c1) * inv) + (Color.green(c2) * ratio)).roundToInt().coerceIn(0, 255)
        val b = ((Color.blue(c1) * inv) + (Color.blue(c2) * ratio)).roundToInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    private companion object {
        const val BOX_CORNER_RATIO = 0.18f
        const val REACTION_CORNER_DP = 20f
        const val SPLIT_HANDLE_TOUCH_HEIGHT_DP = 30f
        const val INITIAL_CONTROLS_VISIBLE_MS = 2_400L
        const val TAP_CONTROLS_VISIBLE_MS = 2_600L
        const val AUTO_HIDE_CONTROLS_MS = 1_500L
    }
}
