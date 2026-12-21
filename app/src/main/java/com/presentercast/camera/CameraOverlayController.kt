package com.presentercast.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Gravity
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import com.presentercast.overlay.OverlayWindowBounds
import com.presentercast.settings.AppSettings
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.CameraLayoutMode
import com.presentercast.settings.CameraResolution
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * MediaPipe Tasks Vision [ImageSegmenter] implementation wrapped behind [MaskSegmenter].
 *
 * Uses `selfie_segmenter.tflite` (`< 1 MB` Apache-2.0 landscape model) with [Delegate.GPU] or
 * [Delegate.CPU], reusing input/output buffers across frames and resizing confidence/category
 * masks cleanly to `(width, height)`.
 */
class MediaPipeMaskSegmenter(
    context: Context,
    modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
    useGpu: Boolean
) : MaskSegmenter {

    private val lock = Any()
    private val imageSegmenter: ImageSegmenter
    private var closed = false
    private var lastTimestampMs = 0L

    private var inputBitmap: Bitmap? = null
    private var rawMaskBuffer: FloatArray = FloatArray(0)
    private var rawByteMaskBuffer: ByteArray = ByteArray(0)
    private var outputMask: FloatArray = FloatArray(0)

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(modelAssetPath)
            .setDelegate(if (useGpu) Delegate.GPU else Delegate.CPU)
            .build()

        val options = ImageSegmenter.ImageSegmenterOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.VIDEO)
            .setOutputConfidenceMasks(true)
            .setOutputCategoryMask(false)
            .build()

        imageSegmenter = ImageSegmenter.createFromOptions(context.applicationContext, options)
    }

    override fun segmentMask(argbPixels: IntArray, width: Int, height: Int): FloatArray {
        if (width <= 0 || height <= 0 || argbPixels.size < width * height) {
            return FloatArray(0)
        }

        synchronized(lock) {
            if (closed) return FloatArray(0)

            val targetCount = width * height
            if (outputMask.size != targetCount) {
                outputMask = FloatArray(targetCount)
            }

            var bmp = inputBitmap
            if (bmp == null || bmp.isRecycled || bmp.width != width || bmp.height != height) {
                bmp?.recycle()
                bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                inputBitmap = bmp
            }
            bmp.setPixels(argbPixels, 0, width, 0, 0, width, height)

            // Do not call mpImage.close() here: BitmapImageContainer.close() recycles inputBitmap.
            val mpImage = BitmapImageBuilder(bmp).build()
            val timestampMs = maxOf(lastTimestampMs + 1L, SystemClock.uptimeMillis())
            lastTimestampMs = timestampMs

            val result = imageSegmenter.segmentForVideo(mpImage, timestampMs)

            val confidenceMasks = result.confidenceMasks().orElse(null)
            if (!confidenceMasks.isNullOrEmpty()) {
                return try {
                    val fgIdx = resolveForegroundMaskIndex(confidenceMasks.size)
                    val maskImg = confidenceMasks[fgIdx]
                    val maskW = maskImg.width
                    val maskH = maskImg.height
                    if (maskW <= 0 || maskH <= 0) {
                        outputMask.fill(1f)
                        return outputMask
                    }
                    val buffer = ByteBufferExtractor.extract(maskImg)
                    buffer.order(ByteOrder.nativeOrder())
                    buffer.rewind()
                    val floatBuf = buffer.asFloatBuffer()
                    val maskCount = maskW * maskH
                    if (floatBuf.remaining() < maskCount) {
                        outputMask.fill(1f)
                        return outputMask
                    }
                    if (rawMaskBuffer.size < maskCount) {
                        rawMaskBuffer = FloatArray(maskCount)
                    }
                    floatBuf.get(rawMaskBuffer, 0, maskCount)
                    resizeMaskBilinear(rawMaskBuffer, maskW, maskH, outputMask, width, height)
                    outputMask
                } catch (_: Throwable) {
                    outputMask.fill(1f)
                    outputMask
                } finally {
                    for (mask in confidenceMasks) {
                        runCatching { mask.close() }
                    }
                }
            }

            val categoryMask = result.categoryMask().orElse(null)
            if (categoryMask != null) {
                return try {
                    val maskW = categoryMask.width
                    val maskH = categoryMask.height
                    if (maskW <= 0 || maskH <= 0) {
                        outputMask.fill(1f)
                        return outputMask
                    }
                    val buffer = ByteBufferExtractor.extract(categoryMask)
                    buffer.rewind()
                    val maskCount = maskW * maskH
                    if (buffer.remaining() < maskCount) {
                        outputMask.fill(1f)
                        return outputMask
                    }
                    if (rawByteMaskBuffer.size < maskCount) {
                        rawByteMaskBuffer = ByteArray(maskCount)
                    }
                    if (rawMaskBuffer.size < maskCount) {
                        rawMaskBuffer = FloatArray(maskCount)
                    }
                    buffer.get(rawByteMaskBuffer, 0, maskCount)
                    for (i in 0 until maskCount) {
                        val category = rawByteMaskBuffer[i].toInt() and 0xFF
                        rawMaskBuffer[i] = when {
                            category == 0 -> 0f
                            category == 1 -> 1f
                            else -> (category / 255f).coerceIn(0f, 1f)
                        }
                    }
                    resizeMaskBilinear(rawMaskBuffer, maskW, maskH, outputMask, width, height)
                    outputMask
                } catch (_: Throwable) {
                    outputMask.fill(1f)
                    outputMask
                } finally {
                    runCatching { categoryMask.close() }
                }
            }

            outputMask.fill(1f)
            return outputMask
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            runCatching { imageSegmenter.close() }
            inputBitmap?.recycle()
            inputBitmap = null
        }
    }

    private fun resolveForegroundMaskIndex(maskCount: Int): Int {
        if (maskCount <= 1) return 0
        val labels = imageSegmenter.labels
        if (labels.size == maskCount) {
            val match = labels.indexOfFirst { label ->
                val lower = label.lowercase()
                lower.contains("selfie") || lower.contains("person") || lower.contains("foreground")
            }
            if (match >= 0) return match
            if (labels[0].equals("background", ignoreCase = true)) return 1
        }
        return 1.coerceAtMost(maskCount - 1)
    }

    private fun resizeMaskBilinear(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dst: FloatArray,
        dstW: Int,
        dstH: Int
    ) {
        if (srcW == dstW && srcH == dstH) {
            val count = dstW * dstH
            for (i in 0 until count) {
                val v = src[i]
                dst[i] = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
            }
            return
        }

        val scaleX = if (dstW > 1) (srcW - 1).toFloat() / (dstW - 1).toFloat() else 0f
        val scaleY = if (dstH > 1) (srcH - 1).toFloat() / (dstH - 1).toFloat() else 0f

        for (y in 0 until dstH) {
            val sy = y * scaleY
            val y0 = sy.toInt().coerceIn(0, srcH - 1)
            val y1 = (y0 + 1).coerceAtMost(srcH - 1)
            val fy = sy - y0
            val row0 = y0 * srcW
            val row1 = y1 * srcW
            val dstRow = y * dstW

            for (x in 0 until dstW) {
                val sx = x * scaleX
                val x0 = sx.toInt().coerceIn(0, srcW - 1)
                val x1 = (x0 + 1).coerceAtMost(srcW - 1)
                val fx = sx - x0

                val v00 = src[row0 + x0].sanitizeUnit()
                val v10 = src[row0 + x1].sanitizeUnit()
                val v01 = src[row1 + x0].sanitizeUnit()
                val v11 = src[row1 + x1].sanitizeUnit()

                val top = v00 + (v10 - v00) * fx
                val bottom = v01 + (v11 - v01) * fx
                dst[dstRow + x] = (top + (bottom - top) * fy).coerceIn(0f, 1f)
            }
        }
    }

    private fun Float.sanitizeUnit(): Float = if (isFinite()) coerceIn(0f, 1f) else 0f

    companion object {
        const val DEFAULT_MODEL_ASSET_PATH = "selfie_segmenter.tflite"
    }
}

/**
 * Custom [LifecycleOwner] so CameraX [ProcessCameraProvider] can bind cleanly inside a foreground
 * [android.app.Service] without requiring an `Activity`.
 */
internal class ServiceLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this)

    override val lifecycle: Lifecycle
        get() = registry

    fun start() {
        if (registry.currentState == Lifecycle.State.INITIALIZED) {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }
        if (registry.currentState == Lifecycle.State.CREATED) {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }
        if (registry.currentState == Lifecycle.State.STARTED) {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
    }

    fun destroy() {
        when (registry.currentState) {
            Lifecycle.State.RESUMED -> {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
            Lifecycle.State.STARTED -> {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
            Lifecycle.State.CREATED -> {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
            else -> Unit
        }
    }
}

/**
 * Coordinates the optional floating camera bubble overlay (`WindowManager`), CameraX `ImageAnalysis`
 * stream, and strictly lazy-loaded [SegmentationPipeline].
 *
 * Neither CameraX nor MediaPipe initializes until [enable] is called, and [disable] immediately
 * unbinds CameraX, removes the overlay window, and calls [SegmentationPipeline.release].
 */
class CameraOverlayController(
    private val context: Context,
    private val windowManager: WindowManager
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _isEnabled = MutableStateFlow(false)
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    var onCameraError: ((String) -> Unit)? = null
    var onSplitFractionChanged: ((Float) -> Unit)? = null
    var onSplitDragFinished: ((Float) -> Unit)? = null
    var onLayoutModeToggled: ((CameraLayoutMode) -> Unit)? = null
    var onWindowZOrderChanged: (() -> Unit)? = null

    private val pipeline = SegmentationPipeline(
        gpuFactory = { MediaPipeMaskSegmenter(appContext, MediaPipeMaskSegmenter.DEFAULT_MODEL_ASSET_PATH, useGpu = true) },
        cpuFactory = { MediaPipeMaskSegmenter(appContext, MediaPipeMaskSegmenter.DEFAULT_MODEL_ASSET_PATH, useGpu = false) }
    )

    private val commandLock = Any()
    private val sessionGeneration = AtomicLong(0L)
    @Volatile
    private var currentState: CameraBubbleState = CameraBubbleState.fromSettings(AppSettings())
    @Volatile
    private var overlayView: CameraBubbleOverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var rememberedX: Int? = null
    private var rememberedY: Int? = null
    private var rememberedCornerX: Int? = null
    private var rememberedCornerY: Int? = null
    private var lastReactionLayout: CameraLayoutMode = CameraLayoutMode.HALF_TOP
    private var lastAppliedLayoutMode: CameraLayoutMode = CameraLayoutMode.BUBBLE
    private var isSplitDragging: Boolean = false

    private var lifecycleOwner: ServiceLifecycleOwner? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var boundCamera: Camera? = null
    private var analysisExecutor: ExecutorService? = null
    @Volatile
    private var lastAiFrameMs: Long = 0L

    private var voiceScope: CoroutineScope? = null
    private var voiceJob: Job? = null

    // Reusable per-frame worker buffers (accessed exclusively on analysisExecutor).
    private var rgbaScratchBuffer: ByteArray = ByteArray(0)
    private var rotatedArgbBuffer: IntArray = IntArray(0)
    private var compositedArgbBuffer: IntArray = IntArray(0)

    fun enable(settings: AppSettings, voiceLevel: StateFlow<Float>) {
        if (!hasCameraPermission()) {
            return
        }
        val nextState = CameraBubbleState.fromSettings(settings)
        synchronized(commandLock) {
            _isEnabled.value = true
            val gen = sessionGeneration.incrementAndGet()
            runOnMain {
                enableOnMain(nextState, voiceLevel, gen)
            }
        }
    }

    fun updateSettings(settings: AppSettings) {
        runOnMain {
            val previous = currentState
            val base = CameraBubbleState.fromSettings(settings)
            val merged = base.copy(
                customScale = if (base.sizePreset == previous.sizePreset) previous.customScale else 1f,
                zoomRatio = if (base.useFrontCamera == previous.useFrontCamera) previous.zoomRatio else 1f,
                exposureCompensation = if (base.useFrontCamera == previous.useFrontCamera) {
                    previous.exposureCompensation
                } else {
                    0
                },
                splitFraction = if (isSplitDragging) previous.splitFraction else base.splitFraction
            )
            if (merged.layoutMode != CameraLayoutMode.BUBBLE) {
                lastReactionLayout = merged.layoutMode
            }
            currentState = merged
            if (!_isEnabled.value) return@runOnMain

            pipeline.setBackgroundMode(merged.backgroundMode)
            overlayView?.updateState(merged)

            val layoutChanged = merged.layoutMode != previous.layoutMode ||
                (!isSplitDragging && abs(merged.splitFraction - previous.splitFraction) > 0.0001f)
            if (layoutChanged) {
                applyLayoutForCurrentState()
            }

            val prevWasDirect = previous.backgroundMode == BackgroundMode.ORIGINAL
            val nextIsDirect = merged.backgroundMode == BackgroundMode.ORIGINAL
            val needsRebind = prevWasDirect != nextIsDirect ||
                merged.useFrontCamera != previous.useFrontCamera ||
                merged.resolution != previous.resolution ||
                merged.fpsCap != previous.fpsCap
            if (needsRebind) {
                bindCameraIfReady(sessionGeneration.get())
            }
        }
    }

    fun updateZoom(zoomRatio: Float) {
        val sanitized = if (zoomRatio.isFinite()) zoomRatio else 1f
        runOnMain {
            val camera = boundCamera
            val clamped = camera?.cameraInfo?.zoomState?.value?.let { zoomState ->
                sanitized.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
            } ?: sanitized.coerceAtLeast(1f)
            currentState = currentState.copy(zoomRatio = clamped)
            camera?.cameraControl?.setZoomRatio(clamped)
        }
    }

    fun updateExposure(exposureIndex: Int) {
        runOnMain {
            val camera = boundCamera
            val clamped = camera?.cameraInfo?.exposureState?.let { expState ->
                if (!expState.isExposureCompensationSupported) {
                    0
                } else {
                    val range = expState.exposureCompensationRange
                    exposureIndex.coerceIn(range.lower, range.upper)
                }
            } ?: exposureIndex
            currentState = currentState.copy(exposureCompensation = clamped)
            camera?.cameraControl?.setExposureCompensationIndex(clamped)
        }
    }

    fun onDisplayConfigurationChanged() {
        runOnMain {
            if (!_isEnabled.value) return@runOnMain
            val view = overlayView ?: return@runOnMain
            if (currentState.layoutMode != CameraLayoutMode.BUBBLE) {
                applyLayoutForCurrentState()
                view.post {
                    if (_isEnabled.value && overlayView === view) {
                        applyLayoutForCurrentState()
                        onWindowZOrderChanged?.invoke()
                    }
                }
            } else {
                clampWindowPositionToScreen()
                view.post { clampWindowPositionToScreen() }
            }
        }
    }

    fun hideControlsForRecording() {
        runOnMain {
            overlayView?.hideControlsNow()
        }
    }

    fun raiseWindowToTop() {
        runOnMain {
            if (!_isEnabled.value) return@runOnMain
            val view = overlayView ?: return@runOnMain
            val params = layoutParams ?: return@runOnMain
            if (!view.isAttachedToWindow) return@runOnMain
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Throwable) {
                runCatching { windowManager.removeView(view) }
            }
            val reAdded = runCatching { windowManager.addView(view, params) }.isSuccess
            if (!reAdded) {
                disable()
            } else {
                onWindowZOrderChanged?.invoke()
            }
        }
    }

    fun disable() {
        synchronized(commandLock) {
            _isEnabled.value = false
            sessionGeneration.incrementAndGet()
            pipeline.release()
            runOnMain {
                disableOnMain()
            }
        }
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

    private fun enableOnMain(
        nextState: CameraBubbleState,
        voiceLevel: StateFlow<Float>,
        gen: Long
    ) {
        if (gen != sessionGeneration.get() || !_isEnabled.value) return
        if (!hasCameraPermission()) {
            synchronized(commandLock) {
                if (gen == sessionGeneration.get()) {
                    _isEnabled.value = false
                    pipeline.release()
                }
            }
            return
        }
        if (overlayView != null) {
            // Already active: update state, voice collector, and camera binding if needed.
            val prev = currentState
            val merged = nextState.copy(
                customScale = prev.customScale,
                zoomRatio = prev.zoomRatio,
                exposureCompensation = prev.exposureCompensation
            )
            if (merged.layoutMode != CameraLayoutMode.BUBBLE) {
                lastReactionLayout = merged.layoutMode
            }
            currentState = merged
            pipeline.setBackgroundMode(currentState.backgroundMode)
            overlayView?.updateState(currentState)
            if (currentState.layoutMode != prev.layoutMode ||
                abs(currentState.splitFraction - prev.splitFraction) > 0.0001f
            ) {
                applyLayoutForCurrentState()
            }
            restartVoiceCollector(voiceLevel)
            if (cameraProvider == null) {
                requestCameraProviderAndBind(gen)
            } else if (
                (currentState.backgroundMode == BackgroundMode.ORIGINAL) != (prev.backgroundMode == BackgroundMode.ORIGINAL) ||
                currentState.useFrontCamera != prev.useFrontCamera ||
                currentState.resolution != prev.resolution ||
                currentState.fpsCap != prev.fpsCap
            ) {
                bindCameraIfReady(gen)
            }
            onWindowZOrderChanged?.invoke()
            return
        }

        if (nextState.layoutMode != CameraLayoutMode.BUBBLE) {
            lastReactionLayout = nextState.layoutMode
        }
        currentState = nextState
        pipeline.setBackgroundMode(nextState.backgroundMode)

        val view = CameraBubbleOverlayView(context).apply {
            updateState(nextState)
            onDragBy = { dx, dy -> shiftWindowPosition(dx, dy) }
            onScaleChanged = { scale ->
                currentState = currentState.copy(customScale = scale)
                layoutParams?.let { params ->
                    runCatching { windowManager.updateViewLayout(this, params) }
                }
                post { clampWindowPositionToScreen() }
            }
            onSplitDragBy = { dyPx -> handleSplitDragBy(dyPx) }
            onSplitDragFinished = {
                isSplitDragging = false
                this@CameraOverlayController.onSplitDragFinished?.invoke(currentState.splitFraction)
            }
            onExpandShrinkTapped = { handleExpandShrinkTapped() }
        }
        val (screenW, screenH) = resolveScreenSize()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        configureLayoutParamsForState(
            view = view,
            params = params,
            state = nextState,
            screenW = screenW,
            screenH = screenH,
            restoreBubblePosition = true
        )

        try {
            windowManager.addView(view, params)
        } catch (_: Throwable) {
            synchronized(commandLock) {
                if (gen == sessionGeneration.get()) {
                    _isEnabled.value = false
                    pipeline.release()
                }
            }
            return
        }

        overlayView = view
        layoutParams = params
        lastAppliedLayoutMode = nextState.layoutMode
        onWindowZOrderChanged?.invoke()
        restartVoiceCollector(voiceLevel)

        val owner = ServiceLifecycleOwner().also { it.start() }
        lifecycleOwner = owner

        if (analysisExecutor == null) {
            analysisExecutor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "PresenterCast-CameraAnalysis").apply { isDaemon = true }
            }
        }

        requestCameraProviderAndBind(gen)
    }

    private fun requestCameraProviderAndBind(gen: Long) {
        val providerFuture = ProcessCameraProvider.getInstance(appContext)
        providerFuture.addListener(
            {
                if (gen != sessionGeneration.get() || !_isEnabled.value) return@addListener
                val provider = try {
                    providerFuture.get()
                } catch (t: Throwable) {
                    Log.e(TAG, "ProcessCameraProvider init failed", t)
                    onCameraError?.invoke("Camera unavailable: ${t.message ?: "init failed"}")
                    disable()
                    null
                } ?: return@addListener
                cameraProvider = provider
                bindCameraIfReady(gen)
            },
            ContextCompat.getMainExecutor(appContext)
        )
    }

    private fun disableOnMain() {
        voiceJob?.cancel()
        voiceJob = null
        voiceScope?.cancel()
        voiceScope = null

        imageAnalysis?.clearAnalyzer()
        imageAnalysis = null
        previewUseCase?.setSurfaceProvider(null)
        previewUseCase = null
        boundCamera = null
        rgbaScratchBuffer = ByteArray(0)
        rotatedArgbBuffer = IntArray(0)
        compositedArgbBuffer = IntArray(0)

        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null

        lifecycleOwner?.destroy()
        lifecycleOwner = null

        val view = overlayView
        overlayView = null
        layoutParams = null
        isSplitDragging = false
        lastAppliedLayoutMode = CameraLayoutMode.BUBBLE
        if (view != null) {
            view.clearFrame()
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Throwable) {
                runCatching { windowManager.removeView(view) }
            }
        }

        analysisExecutor?.shutdown()
        analysisExecutor = null
        pipeline.release()
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bindCameraIfReady(expectedGeneration: Long) {
        if (expectedGeneration != sessionGeneration.get() || !_isEnabled.value) return
        val provider = cameraProvider ?: return
        val owner = lifecycleOwner ?: return
        val view = overlayView ?: return

        val hasPermission = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return

        val desiredSelector = if (currentState.useFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        val selector = resolveAvailableSelector(provider, desiredSelector) ?: return

        val useDirectLens = currentState.backgroundMode == BackgroundMode.ORIGINAL
        if (useDirectLens) {
            // Direct Hardware Camera Lens Path:
            // Zero ImageAnalysis, zero CPU pixel loops, zero MediaPipe -> phone stays ice-cold.
            imageAnalysis?.clearAnalyzer()
            imageAnalysis = null
            rgbaScratchBuffer = ByteArray(0)
            rotatedArgbBuffer = IntArray(0)
            compositedArgbBuffer = IntArray(0)
            pipeline.release()
            view.setDirectLensActive(true)

            val previewTargetSize = when (currentState.resolution) {
                CameraResolution.P480 -> Size(640, 480)
                CameraResolution.P720 -> Size(1280, 720)
            }
            val previewResSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        previewTargetSize,
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    )
                )
                .build()

            fun buildPreview(applyFpsRange: Boolean): Preview {
                val previewBuilder = Preview.Builder()
                    .setResolutionSelector(previewResSelector)
                if (applyFpsRange) {
                    val fpsRange = resolveSupportedFpsRange(provider, selector, currentState.fpsCap)
                    if (fpsRange != null) {
                        Camera2Interop.Extender(previewBuilder)
                            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                    }
                }
                return previewBuilder.build().apply {
                    setSurfaceProvider(view.previewView.surfaceProvider)
                }
            }

            val boundPreview = tryBindPreview(provider, owner, selector, buildPreview(applyFpsRange = true))
                ?: tryBindPreview(provider, owner, selector, buildPreview(applyFpsRange = false))

            if (boundPreview != null) {
                val (camera, preview) = boundPreview
                previewUseCase = preview
                boundCamera = camera
                applyCameraControls(camera)
            } else {
                previewUseCase = null
                boundCamera = null
                onCameraError?.invoke("Could not open camera lens — check Camera permission or close other camera apps")
                disable()
            }
            return
        }

        // AI Background Mode Path (lazy-loaded MediaPipe, throttled to ~15fps to minimize heating)
        val executor = analysisExecutor ?: Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "PresenterCast-CameraAnalysis").apply { isDaemon = true }
        }.also { analysisExecutor = it }

        previewUseCase?.setSurfaceProvider(null)
        previewUseCase = null
        view.setDirectLensActive(false)
        lastAiFrameMs = 0L

        val aiTargetSize = Size(480, 360)
        val resolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(
                    aiTargetSize,
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                )
            )
            .build()

        fun buildAnalysis(applyFpsRange: Boolean): ImageAnalysis {
            val analysisBuilder = ImageAnalysis.Builder()
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(resolutionSelector)

            if (applyFpsRange) {
                val fpsRange = resolveSupportedFpsRange(provider, selector, minOf(currentState.fpsCap, 24))
                if (fpsRange != null) {
                    Camera2Interop.Extender(analysisBuilder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                }
            }
            return analysisBuilder.build().apply {
                setAnalyzer(executor) { imageProxy ->
                    analyzeFrame(imageProxy, expectedGeneration)
                }
            }
        }

        val bound = tryBind(provider, owner, selector, buildAnalysis(applyFpsRange = true))
            ?: tryBind(provider, owner, selector, buildAnalysis(applyFpsRange = false))

        if (bound != null) {
            val (camera, analysis) = bound
            imageAnalysis = analysis
            boundCamera = camera
            applyCameraControls(camera)
        } else {
            imageAnalysis = null
            boundCamera = null
            onCameraError?.invoke("Could not open camera — check Camera permission or close other camera apps")
            disable()
        }
    }

    private fun tryBindPreview(
        provider: ProcessCameraProvider,
        owner: LifecycleOwner,
        selector: CameraSelector,
        preview: Preview
    ): Pair<Camera, Preview>? {
        return try {
            provider.unbindAll()
            val camera = provider.bindToLifecycle(owner, selector, preview)
            camera to preview
        } catch (t: Throwable) {
            Log.e(TAG, "CameraX Preview bindToLifecycle failed", t)
            null
        }
    }

    private fun tryBind(
        provider: ProcessCameraProvider,
        owner: LifecycleOwner,
        selector: CameraSelector,
        analysis: ImageAnalysis
    ): Pair<Camera, ImageAnalysis>? {
        return try {
            provider.unbindAll()
            val camera = provider.bindToLifecycle(owner, selector, analysis)
            camera to analysis
        } catch (t: Throwable) {
            Log.e(TAG, "CameraX bindToLifecycle failed", t)
            null
        }
    }

    private fun resolveAvailableSelector(
        provider: ProcessCameraProvider,
        preferred: CameraSelector
    ): CameraSelector? {
        return try {
            when {
                provider.hasCamera(preferred) -> preferred
                provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveSupportedFpsRange(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
        fpsCap: Int
    ): Range<Int>? {
        val targetCap = fpsCap.coerceIn(15, 30)
        val supported = runCatching {
            provider.getCameraInfo(selector).supportedFrameRateRanges
        }.getOrNull()
        if (supported.isNullOrEmpty()) {
            return Range(targetCap, targetCap)
        }
        val exactUpper = supported.filter { it.upper == targetCap }
        if (exactUpper.isNotEmpty()) {
            return exactUpper.maxByOrNull { it.lower }
        }
        val bounded = supported.filter { it.upper <= targetCap }
        if (bounded.isNotEmpty()) {
            return bounded.maxWithOrNull(compareBy<Range<Int>> { it.upper }.thenBy { it.lower })
        }
        return null
    }

    private fun applyCameraControls(camera: Camera) {
        val desiredZoom = currentState.zoomRatio
        if (desiredZoom > 1.001f) {
            val clampedZoom = camera.cameraInfo.zoomState.value?.let { zs ->
                desiredZoom.coerceIn(zs.minZoomRatio, zs.maxZoomRatio)
            } ?: desiredZoom
            camera.cameraControl.setZoomRatio(clampedZoom)
        }
        val desiredExposure = currentState.exposureCompensation
        if (desiredExposure != 0 && camera.cameraInfo.exposureState.isExposureCompensationSupported) {
            val range = camera.cameraInfo.exposureState.exposureCompensationRange
            camera.cameraControl.setExposureCompensationIndex(desiredExposure.coerceIn(range.lower, range.upper))
        }
    }

    private fun analyzeFrame(imageProxy: ImageProxy, expectedGeneration: Long) {
        try {
            if (expectedGeneration != sessionGeneration.get() || !_isEnabled.value) return
            val nowMs = SystemClock.uptimeMillis()
            // Cap AI background segmentation at ~15fps to dramatically reduce CPU/GPU heating
            if (nowMs - lastAiFrameMs < MIN_AI_FRAME_INTERVAL_MS) return
            lastAiFrameMs = nowMs

            val view = overlayView ?: return
            val plane = imageProxy.planes.firstOrNull() ?: return
            val srcW = imageProxy.width
            val srcH = imageProxy.height
            if (srcW <= 0 || srcH <= 0) return

            val stateSnapshot = currentState
            val rotation = ((imageProxy.imageInfo.rotationDegrees % 360) + 360) % 360
            val outW = if (rotation == 90 || rotation == 270) srcH else srcW
            val outH = if (rotation == 90 || rotation == 270) srcW else srcH
            val pixelCount = outW * outH

            if (rotatedArgbBuffer.size != pixelCount) {
                rotatedArgbBuffer = IntArray(pixelCount)
            }
            if (compositedArgbBuffer.size != pixelCount) {
                compositedArgbBuffer = IntArray(pixelCount)
            }

            unpackRgbaPlaneOriented(
                planeBuffer = plane.buffer,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
                srcW = srcW,
                srcH = srcH,
                rotationDegrees = rotation,
                mirrorHorizontal = stateSnapshot.mirror,
                outArgb = rotatedArgbBuffer
            )

            pipeline.processFrame(
                argb = rotatedArgbBuffer,
                width = outW,
                height = outH,
                solidBgColor = stateSnapshot.solidBgColorArgb,
                outArgb = compositedArgbBuffer
            )

            if (expectedGeneration == sessionGeneration.get() && _isEnabled.value) {
                view.updateFramePixels(compositedArgbBuffer, outW, outH)
            }
        } finally {
            imageProxy.close()
        }
    }

    private fun unpackRgbaPlaneOriented(
        planeBuffer: java.nio.ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        srcW: Int,
        srcH: Int,
        rotationDegrees: Int,
        mirrorHorizontal: Boolean,
        outArgb: IntArray
    ) {
        val dup = planeBuffer.duplicate()
        dup.rewind()
        val remaining = dup.remaining()
        if (rgbaScratchBuffer.size < remaining) {
            rgbaScratchBuffer = ByteArray(remaining)
        }
        dup.get(rgbaScratchBuffer, 0, remaining)

        val outW = if (rotationDegrees == 90 || rotationDegrees == 270) srcH else srcW
        val outH = if (rotationDegrees == 90 || rotationDegrees == 270) srcW else srcH

        for (sy in 0 until srcH) {
            val rowBase = sy * rowStride
            if (rowBase >= remaining) break
            for (sx in 0 until srcW) {
                val p = rowBase + sx * pixelStride
                if (p + 3 >= remaining) break
                val r = rgbaScratchBuffer[p].toInt() and 0xFF
                val g = rgbaScratchBuffer[p + 1].toInt() and 0xFF
                val b = rgbaScratchBuffer[p + 2].toInt() and 0xFF
                val a = rgbaScratchBuffer[p + 3].toInt() and 0xFF
                val argb = (a shl 24) or (r shl 16) or (g shl 8) or b

                val rx: Int
                val ry: Int
                when (rotationDegrees) {
                    90 -> {
                        rx = srcH - 1 - sy
                        ry = sx
                    }
                    180 -> {
                        rx = srcW - 1 - sx
                        ry = srcH - 1 - sy
                    }
                    270 -> {
                        rx = sy
                        ry = srcW - 1 - sx
                    }
                    else -> {
                        rx = sx
                        ry = sy
                    }
                }
                val dx = if (mirrorHorizontal) (outW - 1 - rx) else rx
                if (dx in 0 until outW && ry in 0 until outH) {
                    outArgb[ry * outW + dx] = argb
                }
            }
        }
    }

    private fun restartVoiceCollector(voiceLevel: StateFlow<Float>) {
        voiceJob?.cancel()
        if (voiceScope == null) {
            voiceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }
        voiceJob = voiceScope?.launch {
            voiceLevel.collect { level ->
                overlayView?.setVoiceLevel(level)
            }
        }
    }

    private fun handleSplitDragBy(dyPx: Int) {
        val mode = currentState.layoutMode
        if (mode != CameraLayoutMode.HALF_TOP && mode != CameraLayoutMode.HALF_BOTTOM) return
        isSplitDragging = true
        val (_, screenH) = resolveScreenSize()
        val nextFraction = CameraLayoutGeometry.adjustSplitFractionByDrag(
            mode = mode,
            currentFraction = currentState.splitFraction,
            dyPx = dyPx,
            screenH = screenH
        )
        if (abs(nextFraction - currentState.splitFraction) > 0.0001f) {
            currentState = currentState.copy(splitFraction = nextFraction)
            overlayView?.updateState(currentState)
            applyLayoutForCurrentState()
            onSplitFractionChanged?.invoke(nextFraction)
        }
    }

    private fun handleExpandShrinkTapped() {
        val targetMode = CameraLayoutGeometry.nextToggleLayout(
            current = currentState.layoutMode,
            lastReactionLayout = lastReactionLayout
        )
        val callback = onLayoutModeToggled
        if (callback != null) {
            callback(targetMode)
        } else {
            if (targetMode != CameraLayoutMode.BUBBLE) {
                lastReactionLayout = targetMode
            }
            currentState = currentState.copy(layoutMode = targetMode)
            overlayView?.updateState(currentState)
            applyLayoutForCurrentState()
        }
    }

    private fun applyLayoutForCurrentState() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val (screenW, screenH) = resolveScreenSize()
        val mode = currentState.layoutMode
        configureLayoutParamsForState(
            view = view,
            params = params,
            state = currentState,
            screenW = screenW,
            screenH = screenH,
            restoreBubblePosition = lastAppliedLayoutMode != CameraLayoutMode.BUBBLE
        )
        lastAppliedLayoutMode = mode
        runCatching { windowManager.updateViewLayout(view, params) }
        if (mode == CameraLayoutMode.BUBBLE) {
            clampWindowPositionToScreen()
            view.post { clampWindowPositionToScreen() }
        }
    }

    private fun configureLayoutParamsForState(
        view: CameraBubbleOverlayView,
        params: WindowManager.LayoutParams,
        state: CameraBubbleState,
        screenW: Int,
        screenH: Int,
        restoreBubblePosition: Boolean
    ) {
        val density = appContext.resources.displayMetrics.density
        val mode = state.layoutMode
        if (mode == CameraLayoutMode.BUBBLE) {
            view.setExplicitDimensions(0, 0)
            params.width = WindowManager.LayoutParams.WRAP_CONTENT
            params.height = WindowManager.LayoutParams.WRAP_CONTENT
            if (restoreBubblePosition) {
                params.x = (rememberedX ?: dpToPx(16)).coerceIn(0, (screenW - dpToPx(64)).coerceAtLeast(0))
                params.y = (rememberedY ?: (screenH - dpToPx(240)).coerceAtLeast(dpToPx(48)))
                    .coerceIn(0, (screenH - dpToPx(64)).coerceAtLeast(0))
            }
        } else {
            lastReactionLayout = mode
            val rect = CameraLayoutGeometry.computeRect(
                mode = mode,
                splitFraction = state.splitFraction,
                screenW = screenW,
                screenH = screenH,
                density = density
            ) ?: return
            view.setExplicitDimensions(rect.width, rect.height)
            params.width = rect.width
            params.height = rect.height
            if (mode == CameraLayoutMode.CORNER_LARGE) {
                val targetX = rememberedCornerX ?: rect.x
                val targetY = rememberedCornerY ?: rect.y
                params.x = targetX.coerceIn(0, (screenW - rect.width).coerceAtLeast(0))
                params.y = targetY.coerceIn(0, (screenH - rect.height).coerceAtLeast(0))
                rememberedCornerX = params.x
                rememberedCornerY = params.y
            } else {
                params.x = rect.x
                params.y = rect.y
            }
        }
    }

    private fun shiftWindowPosition(dx: Int, dy: Int) {
        val mode = currentState.layoutMode
        if (mode == CameraLayoutMode.HALF_TOP || mode == CameraLayoutMode.HALF_BOTTOM) return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val (screenW, screenH) = resolveScreenSize()
        val viewW = if (params.width > 0) params.width else if (view.width > 0) view.width else view.measuredWidth
        val viewH = if (params.height > 0) params.height else if (view.height > 0) view.height else view.measuredHeight
        val maxX = (screenW - viewW).coerceAtLeast(0)
        val maxY = (screenH - viewH).coerceAtLeast(0)

        params.x = (params.x + dx).coerceIn(0, maxX)
        params.y = (params.y + dy).coerceIn(0, maxY)
        if (mode == CameraLayoutMode.CORNER_LARGE) {
            rememberedCornerX = params.x
            rememberedCornerY = params.y
        } else {
            rememberedX = params.x
            rememberedY = params.y
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun clampWindowPositionToScreen() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        if (currentState.layoutMode != CameraLayoutMode.BUBBLE) {
            applyLayoutForCurrentState()
            return
        }
        val (screenW, screenH) = resolveScreenSize()
        val viewW = when {
            view.width > 0 -> view.width
            view.measuredWidth > 0 -> view.measuredWidth
            else -> dpToPx(64)
        }
        val viewH = when {
            view.height > 0 -> view.height
            view.measuredHeight > 0 -> view.measuredHeight
            else -> dpToPx(64)
        }
        val clamped = OverlayWindowBounds.clampCameraBubblePosition(
            screenW = screenW,
            screenH = screenH,
            viewW = viewW,
            viewH = viewH,
            desiredX = params.x,
            desiredY = params.y
        )
        if (clamped.x != params.x || clamped.y != params.y) {
            params.x = clamped.x
            params.y = clamped.y
            rememberedX = clamped.x
            rememberedY = clamped.y
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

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
        val resMetrics = appContext.resources.displayMetrics
        return resMetrics.widthPixels.coerceAtLeast(720) to resMetrics.heightPixels.coerceAtLeast(1280)
    }

    private fun dpToPx(dp: Int): Int =
        (dp * appContext.resources.displayMetrics.density).toInt()

    private fun runOnMain(block: () -> Unit) {
        mainHandler.post(block)
    }

    companion object {
        private const val TAG = "PresenterCast-Camera"
        private const val MIN_AI_FRAME_INTERVAL_MS = 66L // ~15fps thermal cap for AI segmentation
    }
}
