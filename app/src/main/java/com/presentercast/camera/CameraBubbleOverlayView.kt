package com.presentercast.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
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
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.CameraResolution
import com.presentercast.settings.CameraRingStyle
import com.presentercast.settings.CameraShape
import com.presentercast.settings.CameraSizePreset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Hardware-accelerated floating camera bubble supporting clipped shapes (`CIRCLE`, `BOX`,
 * `PORTRAIT_CAPSULE`, `BORDERLESS_CUTOUT`), accent/voice-reactive rings, multilingual BiDi/RTL
 * presenter label pill (`StaticLayout` + `FIRSTSTRONG_LTR`), touch drag, and pinch-to-resize.
 */
class CameraBubbleOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onDragBy: ((dx: Int, dy: Int) -> Unit)? = null
    var onScaleChanged: ((scale: Float) -> Unit)? = null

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
        fpsCap = 30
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
    private val frameRect = RectF()
    private val ringRect = RectF()
    private val labelPillRect = RectF()
    private val srcRect = Rect()
    private val dstRect = RectF()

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

    private var cachedGradientColor: Int = 0
    private var cachedGradientCx: Float = -1f
    private var cachedGradientCy: Float = -1f
    private var cachedSweepShader: SweepGradient? = null
    private val shaderMatrix = Matrix()

    private var cachedLabelText: String = ""
    private var cachedLabelMaxWidth: Int = -1
    private var labelLayout: StaticLayout? = null

    private var desiredWidthPx: Int = 0
    private var desiredHeightPx: Int = 0
    private var bubbleWidthPx: Float = 0f
    private var bubbleHeightPx: Float = 0f
    private var horizontalPaddingPx: Float = 0f
    private var topPaddingPx: Float = 0f

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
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
                isPinching = true
                isDragging = false
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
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
        recomputeMetricsAndLayout()
    }

    fun updateState(newState: CameraBubbleState) {
        val sizeChanged = newState.shape != state.shape ||
            newState.sizePreset != state.sizePreset ||
            abs(newState.customScale - state.customScale) > 0.001f ||
            abs(newState.ringWidthDp - state.ringWidthDp) > 0.01f ||
            newState.ringStyle != state.ringStyle ||
            hasLabel(newState) != hasLabel(state)

        val labelChanged = newState.presenterLabel != state.presenterLabel ||
            newState.presenterLabelEnabled != state.presenterLabelEnabled

        state = newState
        if (sizeChanged || labelChanged) {
            recomputeMetricsAndLayout()
        } else {
            rebuildRingShaderIfNeeded()
            invalidate()
        }
    }

    fun setVoiceLevel(level: Float) {
        val clamped = if (level.isFinite()) level.coerceIn(0f, 1f) else 0f
        if (abs(clamped - targetVoiceLevel) > 0.005f || (clamped == 0f && targetVoiceLevel != 0f)) {
            targetVoiceLevel = clamped
            if (state.ringStyle == CameraRingStyle.VOICE_REACTIVE) {
                postInvalidateOnAnimation()
            }
        }
    }

    /**
     * Thread-safe, allocation-free frame submission from the camera worker executor.
     */
    fun updateFramePixels(argb: IntArray, width: Int, height: Int) {
        if (isDisposed || width <= 0 || height <= 0 || argb.size < width * height) return

        synchronized(writeLock) {
            if (isDisposed) return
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
                if (isDisposed) return
                val previousFront = frontBitmap
                frontBitmap = writeBmp
                backBitmap = previousFront
            }
        }
        postInvalidateOnAnimation()
    }

    fun clearFrame() {
        isDisposed = true
        synchronized(writeLock) {
            synchronized(frameLock) {
                frontBitmap?.recycle()
                frontBitmap = null
            }
            backBitmap?.recycle()
            backBitmap = null
        }
        postInvalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(desiredWidthPx, widthMeasureSpec)
        val h = resolveSize(desiredHeightPx, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGeometry(w.toFloat(), h.toFloat())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isDisposed = false
    }

    override fun onDetachedFromWindow() {
        clearFrame()
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleGestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                isDragging = false
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                isDragging = false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isPinching && event.pointerCount == 1) {
                    val rawX = event.rawX
                    val rawY = event.rawY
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
                isDragging = false
            }

            MotionEvent.ACTION_UP -> {
                if (!isDragging && !isPinching) {
                    performClick()
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isDragging = false
            }

            MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isDragging = false
                isPinching = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (state.ringStyle == CameraRingStyle.VOICE_REACTIVE) {
            val delta = targetVoiceLevel - smoothedVoiceLevel
            if (abs(delta) > 0.005f) {
                smoothedVoiceLevel += delta * 0.32f
                postInvalidateOnAnimation()
            } else {
                smoothedVoiceLevel = targetVoiceLevel
            }
        } else {
            smoothedVoiceLevel = 0f
        }

        val isTrueCutout = state.shape == CameraShape.BORDERLESS_CUTOUT &&
            state.backgroundMode == BackgroundMode.CUTOUT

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
            } else if (isTrueCutout) {
                placeholderPaint.color = 0x88111827.toInt()
                val radius = minOf(frameRect.width(), frameRect.height()) * 0.18f
                canvas.drawRoundRect(frameRect, radius, radius, placeholderPaint)
            }
        }
        canvas.restoreToCount(saveCount)

        if (isTrueCutout) {
            drawBorderlessVoiceBarIfNeeded(canvas)
        } else {
            drawFrameRing(canvas)
        }

        drawPresenterLabelPill(canvas)
    }

    private fun drawFrameRing(canvas: Canvas) {
        val style = state.ringStyle
        if (style == CameraRingStyle.NONE) return

        val baseWidth = dpToPx(state.ringWidthDp)
        val color = state.ringColorArgb
        val halfW = baseWidth * 0.5f

        when (style) {
            CameraRingStyle.NONE -> Unit

            CameraRingStyle.SOLID -> {
                ringRect.set(frameRect)
                ringRect.inset(-halfW * 0.4f, -halfW * 0.4f)
                ringPaint.shader = null
                ringPaint.color = color
                ringPaint.strokeWidth = baseWidth
                drawRingGeometry(canvas, ringRect, ringPaint)
            }

            CameraRingStyle.GRADIENT_GLOW -> {
                glowPaint.color = withAlpha(color, 72)
                glowPaint.strokeWidth = baseWidth * 2.5f
                ringRect.set(frameRect)
                ringRect.inset(-baseWidth * 0.35f, -baseWidth * 0.35f)
                drawRingGeometry(canvas, ringRect, glowPaint)

                rebuildRingShaderIfNeeded()
                ringPaint.shader = cachedSweepShader
                ringPaint.color = color
                ringPaint.strokeWidth = baseWidth
                ringRect.set(frameRect)
                ringRect.inset(-halfW * 0.3f, -halfW * 0.3f)
                drawRingGeometry(canvas, ringRect, ringPaint)
            }

            CameraRingStyle.VOICE_REACTIVE -> {
                val level = smoothedVoiceLevel.coerceIn(0f, 1f)
                if (level > 0.02f) {
                    val pulseExpand = baseWidth * (0.8f + level * 2.1f)
                    glowPaint.color = withAlpha(color, (40 + level * 145).roundToInt().coerceIn(0, 220))
                    glowPaint.strokeWidth = baseWidth * (1.4f + level * 2.0f)
                    ringRect.set(frameRect)
                    ringRect.inset(-pulseExpand, -pulseExpand)
                    drawRingGeometry(canvas, ringRect, glowPaint)
                }

                rebuildRingShaderIfNeeded()
                ringPaint.shader = cachedSweepShader
                ringPaint.color = color
                ringPaint.strokeWidth = baseWidth * (1f + level * 0.45f)
                ringRect.set(frameRect)
                ringRect.inset(-halfW * 0.35f, -halfW * 0.35f)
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
        val cy = frameRect.bottom - dpToPx(6f)
        voiceBarPaint.color = withAlpha(state.ringColorArgb, (140 + level * 115).roundToInt().coerceIn(0, 255))
        ringRect.set(cx - barWidth * 0.5f, cy - barHeight * 0.5f, cx + barWidth * 0.5f, cy + barHeight * 0.5f)
        canvas.drawRoundRect(ringRect, barHeight * 0.5f, barHeight * 0.5f, voiceBarPaint)
    }

    private fun drawRingGeometry(canvas: Canvas, bounds: RectF, paint: Paint) {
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

    private fun drawPresenterLabelPill(canvas: Canvas) {
        val layout = labelLayout ?: return
        if (!hasLabel(state)) return

        val lineWidth = if (layout.lineCount > 0) layout.getLineWidth(0) else 0f
        val padH = dpToPx(10f)
        val padV = dpToPx(4f)
        val maxPillWidth = frameRect.width() + dpToPx(8f)
        val pillWidth = minOf(maxPillWidth, lineWidth + padH * 2f).coerceAtLeast(dpToPx(44f))
        val pillHeight = layout.height + padV * 2f

        val cx = frameRect.centerX()
        val bottomY = minOf(height.toFloat() - dpToPx(2f), frameRect.bottom + pillHeight * 0.42f)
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

    private fun recomputeMetricsAndLayout() {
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

        val nextW = (bubbleWidthPx + outerPad * 2f).roundToInt().coerceAtLeast(1)
        val nextH = (bubbleHeightPx + outerPad * 2f + labelExtraBottom).roundToInt().coerceAtLeast(1)

        if (nextW != desiredWidthPx || nextH != desiredHeightPx) {
            desiredWidthPx = nextW
            desiredHeightPx = nextH
            requestLayout()
        }
        if (width > 0 && height > 0) {
            rebuildGeometry(width.toFloat(), height.toFloat())
        }
        invalidate()
    }

    private fun rebuildGeometry(viewW: Float, viewH: Float) {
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

        rebuildRingShaderIfNeeded()
        rebuildLabelLayoutIfNeeded()
    }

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
    }
}
