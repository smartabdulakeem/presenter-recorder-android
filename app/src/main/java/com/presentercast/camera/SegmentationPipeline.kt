package com.presentercast.camera

import com.presentercast.settings.BackgroundMode

/**
 * Synchronous foreground-segmentation contract producing a per-pixel confidence mask in `[0f, 1f]`.
 */
interface MaskSegmenter : AutoCloseable {
    fun segmentMask(argbPixels: IntArray, width: Int, height: Int): FloatArray
}

/**
 * Pure-Kotlin, strictly lazy-loaded segmentation & compositing pipeline.
 *
 * Zero ML resources are created while [BackgroundMode.ORIGINAL] is active. Switching back to
 * [BackgroundMode.ORIGINAL] or calling [release] closes the active [MaskSegmenter] immediately.
 * Pre-allocated work buffers are reused across frames of matching dimensions to avoid per-frame
 * allocation churn.
 */
class SegmentationPipeline(
    private val gpuFactory: () -> MaskSegmenter,
    private val cpuFactory: () -> MaskSegmenter
) {
    private val lock = Any()

    private var currentMode: BackgroundMode = BackgroundMode.ORIGINAL
    private var activeSegmenter: MaskSegmenter? = null
    private var cpuFallbackActive: Boolean = false

    private var bufferWidth: Int = 0
    private var bufferHeight: Int = 0
    private var prevMaskBuffer: FloatArray = FloatArray(0)
    private var featheredMaskBuffer: FloatArray = FloatArray(0)
    private var blurTempBuffer: IntArray = IntArray(0)
    private var blurOutBuffer: IntArray = IntArray(0)
    private var hasPreviousMask: Boolean = false

    val isModelLoaded: Boolean
        get() = synchronized(lock) { activeSegmenter != null }

    val usingCpuFallback: Boolean
        get() = synchronized(lock) { cpuFallbackActive }

    fun setBackgroundMode(mode: BackgroundMode) {
        synchronized(lock) {
            currentMode = mode
            if (mode == BackgroundMode.ORIGINAL) {
                closeSegmenterLocked()
                hasPreviousMask = false
            }
        }
    }

    fun processFrame(
        argb: IntArray,
        width: Int,
        height: Int,
        solidBgColor: Int,
        outArgb: IntArray
    ) {
        if (width <= 0 || height <= 0) return
        val pixelCount = width * height
        if (argb.size < pixelCount || outArgb.size < pixelCount) return

        synchronized(lock) {
            val mode = currentMode
            if (mode == BackgroundMode.ORIGINAL) {
                copyOriginalFrame(argb, outArgb, pixelCount)
                return
            }

            ensureBuffersLocked(width, height, pixelCount)

            val rawMask = runSegmentationWithFallbackLocked(argb, width, height, pixelCount)
            if (rawMask == null) {
                copyOriginalFrame(argb, outArgb, pixelCount)
                return
            }

            // Edge feather first so smoothstep maps transition band [0.35, 0.65] -> [0, 1],
            // then apply temporal EMA smoothing (0.65 current + 0.35 prev) to suppress flicker.
            for (i in 0 until pixelCount) {
                val feathered = smoothstep(FEATHER_LOW, FEATHER_HIGH, rawMask[i])
                val alpha = if (hasPreviousMask) {
                    (TEMPORAL_CURRENT_WEIGHT * feathered) +
                        (TEMPORAL_PREV_WEIGHT * prevMaskBuffer[i])
                } else {
                    feathered
                }
                val clampedAlpha = alpha.coerceIn(0f, 1f)
                prevMaskBuffer[i] = clampedAlpha
                featheredMaskBuffer[i] = clampedAlpha
            }
            hasPreviousMask = true

            when (mode) {
                BackgroundMode.ORIGINAL -> copyOriginalFrame(argb, outArgb, pixelCount)
                BackgroundMode.CUTOUT -> compositeCutout(argb, featheredMaskBuffer, outArgb, pixelCount)
                BackgroundMode.SOLID_COLOR -> compositeSolidColor(
                    argb = argb,
                    alphaMask = featheredMaskBuffer,
                    solidBgColor = solidBgColor,
                    outArgb = outArgb,
                    pixelCount = pixelCount
                )
                BackgroundMode.BLUR -> compositeBlurredBackground(
                    argb = argb,
                    alphaMask = featheredMaskBuffer,
                    width = width,
                    height = height,
                    outArgb = outArgb
                )
            }
        }
    }

    fun release() {
        synchronized(lock) {
            currentMode = BackgroundMode.ORIGINAL
            closeSegmenterLocked()
            hasPreviousMask = false
        }
    }

    private fun ensureSegmenterLocked(): MaskSegmenter? {
        activeSegmenter?.let { return it }

        try {
            val gpu = gpuFactory()
            activeSegmenter = gpu
            cpuFallbackActive = false
            return gpu
        } catch (t: Throwable) {
            if (t is Error && t !is LinkageError) throw t
        }

        return try {
            val cpu = cpuFactory()
            activeSegmenter = cpu
            cpuFallbackActive = true
            cpu
        } catch (t: Throwable) {
            if (t is Error && t !is LinkageError) throw t
            activeSegmenter = null
            cpuFallbackActive = false
            null
        }
    }

    private fun runSegmentationWithFallbackLocked(
        argb: IntArray,
        width: Int,
        height: Int,
        pixelCount: Int
    ): FloatArray? {
        val segmenter = ensureSegmenterLocked() ?: return null
        try {
            val mask = segmenter.segmentMask(argb, width, height)
            if (mask.size >= pixelCount) return mask
        } catch (t: Throwable) {
            if (t is Error && t !is LinkageError) throw t
            if (!cpuFallbackActive) {
                closeSegmenterLocked()
                val cpu = try {
                    cpuFactory().also {
                        activeSegmenter = it
                        cpuFallbackActive = true
                    }
                } catch (cpuErr: Throwable) {
                    if (cpuErr is Error && cpuErr !is LinkageError) throw cpuErr
                    null
                }
                if (cpu != null) {
                    return try {
                        val mask = cpu.segmentMask(argb, width, height)
                        if (mask.size >= pixelCount) mask else null
                    } catch (cpuRunErr: Throwable) {
                        if (cpuRunErr is Error && cpuRunErr !is LinkageError) throw cpuRunErr
                        null
                    }
                }
            }
        }
        return null
    }

    private fun closeSegmenterLocked() {
        val segmenter = activeSegmenter
        activeSegmenter = null
        cpuFallbackActive = false
        if (segmenter != null) {
            try {
                segmenter.close()
            } catch (_: Throwable) {
                // Ignore native/delegate close errors during teardown.
            }
        }
    }

    private fun ensureBuffersLocked(width: Int, height: Int, pixelCount: Int) {
        if (bufferWidth != width || bufferHeight != height || prevMaskBuffer.size != pixelCount) {
            bufferWidth = width
            bufferHeight = height
            prevMaskBuffer = FloatArray(pixelCount)
            featheredMaskBuffer = FloatArray(pixelCount)
            blurTempBuffer = IntArray(pixelCount)
            blurOutBuffer = IntArray(pixelCount)
            hasPreviousMask = false
        }
    }

    private fun copyOriginalFrame(argb: IntArray, outArgb: IntArray, pixelCount: Int) {
        if (argb !== outArgb) {
            System.arraycopy(argb, 0, outArgb, 0, pixelCount)
        }
    }

    private fun compositeCutout(
        argb: IntArray,
        alphaMask: FloatArray,
        outArgb: IntArray,
        pixelCount: Int
    ) {
        for (i in 0 until pixelCount) {
            val alpha = alphaMask[i]
            when {
                alpha <= ALPHA_ZERO_EPSILON -> outArgb[i] = 0x00000000
                alpha >= ALPHA_ONE_EPSILON -> outArgb[i] = argb[i]
                else -> {
                    val src = argb[i]
                    val srcAlpha = (src ushr 24) and 0xFF
                    val outA = (srcAlpha * alpha + 0.5f).toInt().coerceIn(0, 255)
                    outArgb[i] = if (outA == 0) {
                        0x00000000
                    } else {
                        (outA shl 24) or (src and 0x00FFFFFF)
                    }
                }
            }
        }
    }

    private fun compositeSolidColor(
        argb: IntArray,
        alphaMask: FloatArray,
        solidBgColor: Int,
        outArgb: IntArray,
        pixelCount: Int
    ) {
        val bgA = (solidBgColor ushr 24) and 0xFF
        val bgR = (solidBgColor ushr 16) and 0xFF
        val bgG = (solidBgColor ushr 8) and 0xFF
        val bgB = solidBgColor and 0xFF

        for (i in 0 until pixelCount) {
            val alpha = alphaMask[i]
            when {
                alpha <= ALPHA_ZERO_EPSILON -> outArgb[i] = solidBgColor
                alpha >= ALPHA_ONE_EPSILON -> outArgb[i] = argb[i]
                else -> {
                    val src = argb[i]
                    val srcA = (src ushr 24) and 0xFF
                    val srcR = (src ushr 16) and 0xFF
                    val srcG = (src ushr 8) and 0xFF
                    val srcB = src and 0xFF
                    val inv = 1f - alpha

                    val a = (srcA * alpha + bgA * inv + 0.5f).toInt().coerceIn(0, 255)
                    val r = (srcR * alpha + bgR * inv + 0.5f).toInt().coerceIn(0, 255)
                    val g = (srcG * alpha + bgG * inv + 0.5f).toInt().coerceIn(0, 255)
                    val b = (srcB * alpha + bgB * inv + 0.5f).toInt().coerceIn(0, 255)
                    outArgb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    private fun compositeBlurredBackground(
        argb: IntArray,
        alphaMask: FloatArray,
        width: Int,
        height: Int,
        outArgb: IntArray
    ) {
        val radius = maxOf(1, minOf(MAX_BLUR_RADIUS, minOf(width, height) / 3))
        separableBoxBlur(argb, blurTempBuffer, blurOutBuffer, width, height, radius)
        if (minOf(width, height) >= SECOND_BLUR_PASS_MIN_DIM) {
            separableBoxBlur(blurOutBuffer, blurTempBuffer, blurOutBuffer, width, height, radius)
        }

        val pixelCount = width * height
        for (i in 0 until pixelCount) {
            val alpha = alphaMask[i]
            when {
                alpha <= ALPHA_ZERO_EPSILON -> outArgb[i] = blurOutBuffer[i]
                alpha >= ALPHA_ONE_EPSILON -> outArgb[i] = argb[i]
                else -> {
                    val fg = argb[i]
                    val bg = blurOutBuffer[i]
                    val inv = 1f - alpha

                    val fgA = (fg ushr 24) and 0xFF
                    val fgR = (fg ushr 16) and 0xFF
                    val fgG = (fg ushr 8) and 0xFF
                    val fgB = fg and 0xFF

                    val bgA = (bg ushr 24) and 0xFF
                    val bgR = (bg ushr 16) and 0xFF
                    val bgG = (bg ushr 8) and 0xFF
                    val bgB = bg and 0xFF

                    val a = (fgA * alpha + bgA * inv + 0.5f).toInt().coerceIn(0, 255)
                    val r = (fgR * alpha + bgR * inv + 0.5f).toInt().coerceIn(0, 255)
                    val g = (fgG * alpha + bgG * inv + 0.5f).toInt().coerceIn(0, 255)
                    val b = (fgB * alpha + bgB * inv + 0.5f).toInt().coerceIn(0, 255)
                    outArgb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    private fun separableBoxBlur(
        src: IntArray,
        temp: IntArray,
        dst: IntArray,
        width: Int,
        height: Int,
        radius: Int
    ) {
        val window = radius * 2 + 1
        val halfWindow = window / 2

        // Horizontal sliding-window pass: src -> temp
        for (y in 0 until height) {
            val rowOffset = y * width
            var sumA = 0
            var sumR = 0
            var sumG = 0
            var sumB = 0

            for (kx in -radius..radius) {
                val clampedX = kx.coerceIn(0, width - 1)
                val px = src[rowOffset + clampedX]
                sumA += (px ushr 24) and 0xFF
                sumR += (px ushr 16) and 0xFF
                sumG += (px ushr 8) and 0xFF
                sumB += px and 0xFF
            }

            for (x in 0 until width) {
                val a = ((sumA + halfWindow) / window).coerceIn(0, 255)
                val r = ((sumR + halfWindow) / window).coerceIn(0, 255)
                val g = ((sumG + halfWindow) / window).coerceIn(0, 255)
                val b = ((sumB + halfWindow) / window).coerceIn(0, 255)
                temp[rowOffset + x] = (a shl 24) or (r shl 16) or (g shl 8) or b

                val addX = (x + radius + 1).coerceIn(0, width - 1)
                val subX = (x - radius).coerceIn(0, width - 1)
                val addPx = src[rowOffset + addX]
                val subPx = src[rowOffset + subX]

                sumA += ((addPx ushr 24) and 0xFF) - ((subPx ushr 24) and 0xFF)
                sumR += ((addPx ushr 16) and 0xFF) - ((subPx ushr 16) and 0xFF)
                sumG += ((addPx ushr 8) and 0xFF) - ((subPx ushr 8) and 0xFF)
                sumB += (addPx and 0xFF) - (subPx and 0xFF)
            }
        }

        // Vertical sliding-window pass: temp -> dst
        for (x in 0 until width) {
            var sumA = 0
            var sumR = 0
            var sumG = 0
            var sumB = 0

            for (ky in -radius..radius) {
                val clampedY = ky.coerceIn(0, height - 1)
                val px = temp[clampedY * width + x]
                sumA += (px ushr 24) and 0xFF
                sumR += (px ushr 16) and 0xFF
                sumG += (px ushr 8) and 0xFF
                sumB += px and 0xFF
            }

            for (y in 0 until height) {
                val a = ((sumA + halfWindow) / window).coerceIn(0, 255)
                val r = ((sumR + halfWindow) / window).coerceIn(0, 255)
                val g = ((sumG + halfWindow) / window).coerceIn(0, 255)
                val b = ((sumB + halfWindow) / window).coerceIn(0, 255)
                dst[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b

                val addY = (y + radius + 1).coerceIn(0, height - 1)
                val subY = (y - radius).coerceIn(0, height - 1)
                val addPx = temp[addY * width + x]
                val subPx = temp[subY * width + x]

                sumA += ((addPx ushr 24) and 0xFF) - ((subPx ushr 24) and 0xFF)
                sumR += ((addPx ushr 16) and 0xFF) - ((subPx ushr 16) and 0xFF)
                sumG += ((addPx ushr 8) and 0xFF) - ((subPx ushr 8) and 0xFF)
                sumB += (addPx and 0xFF) - (subPx and 0xFF)
            }
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, value: Float): Float {
        if (!value.isFinite()) return 0f
        if (edge1 <= edge0) return if (value >= edge1) 1f else 0f
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private companion object {
        const val FEATHER_LOW = 0.35f
        const val FEATHER_HIGH = 0.65f
        const val TEMPORAL_CURRENT_WEIGHT = 0.65f
        const val TEMPORAL_PREV_WEIGHT = 0.35f
        const val ALPHA_ZERO_EPSILON = 0.002f
        const val ALPHA_ONE_EPSILON = 0.998f
        const val MAX_BLUR_RADIUS = 8
        const val SECOND_BLUR_PASS_MIN_DIM = 16
    }
}
