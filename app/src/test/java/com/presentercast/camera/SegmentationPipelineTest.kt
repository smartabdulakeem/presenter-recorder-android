package com.presentercast.camera

import com.presentercast.settings.AppSettings
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.CameraResolution
import com.presentercast.settings.CameraRingStyle
import com.presentercast.settings.CameraShape
import com.presentercast.settings.CameraSizePreset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentationPipelineTest {

    private class FakeMaskSegmenter(
        private val maskProvider: (IntArray, Int, Int) -> FloatArray
    ) : MaskSegmenter {
        var segmentCalls: Int = 0
        var closeCalls: Int = 0

        override fun segmentMask(argbPixels: IntArray, width: Int, height: Int): FloatArray {
            segmentCalls++
            return maskProvider(argbPixels, width, height)
        }

        override fun close() {
            closeCalls++
        }
    }

    @Test
    fun neverLoadsModelWhenOriginalMode() {
        var gpuInvocations = 0
        var cpuInvocations = 0
        val pipeline = SegmentationPipeline(
            gpuFactory = {
                gpuInvocations++
                FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 1f } }
            },
            cpuFactory = {
                cpuInvocations++
                FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 1f } }
            }
        )

        pipeline.setBackgroundMode(BackgroundMode.ORIGINAL)
        val input = intArrayOf(
            0xFFFF1122.toInt(),
            0xFF334455.toInt(),
            0xFF667788.toInt(),
            0xFF99AABB.toInt()
        )
        val out = IntArray(4)

        pipeline.processFrame(input, width = 2, height = 2, solidBgColor = 0xFF000000.toInt(), outArgb = out)

        assertArrayEquals(input, out)
        assertFalse(pipeline.isModelLoaded)
        assertFalse(pipeline.usingCpuFallback)
        assertEquals(0, gpuInvocations)
        assertEquals(0, cpuInvocations)
    }

    @Test
    fun lazyLoadsOnceOnCutoutAndClosesImmediatelyWhenDisabledOrSetToOriginal() {
        var gpuInvocations = 0
        var cpuInvocations = 0
        lateinit var createdSegmenter: FakeMaskSegmenter

        val pipeline = SegmentationPipeline(
            gpuFactory = {
                gpuInvocations++
                createdSegmenter = FakeMaskSegmenter { _, w, h ->
                    // Left half (x=0) is background 0f; right half (x=1) is foreground 1f.
                    FloatArray(w * h) { idx -> if (idx % w == 0) 0f else 1f }
                }
                createdSegmenter
            },
            cpuFactory = {
                cpuInvocations++
                FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 1f } }
            }
        )

        // Setting mode alone before first frame or lazy loading on first frame:
        pipeline.setBackgroundMode(BackgroundMode.CUTOUT)
        val fgColor = 0xFF20A0F0.toInt()
        val bgPersonColor = 0xFF102030.toInt()
        val input = intArrayOf(bgPersonColor, fgColor, bgPersonColor, fgColor)
        val out = IntArray(4)

        pipeline.processFrame(input, width = 2, height = 2, solidBgColor = 0xFF000000.toInt(), outArgb = out)
        assertTrue(pipeline.isModelLoaded)
        assertFalse(pipeline.usingCpuFallback)
        assertEquals(1, gpuInvocations)
        assertEquals(0, cpuInvocations)

        // Background pixels (mask 0f) -> alpha 0; foreground pixels (mask 1f) -> opaque fgColor.
        assertEquals(0, (out[0] ushr 24) and 0xFF)
        assertEquals(0, (out[2] ushr 24) and 0xFF)
        assertEquals(fgColor, out[1])
        assertEquals(fgColor, out[3])

        // Second frame reuses already-loaded segmenter without calling factory again.
        pipeline.processFrame(input, width = 2, height = 2, solidBgColor = 0xFF000000.toInt(), outArgb = out)
        assertEquals(1, gpuInvocations)
        assertEquals(2, createdSegmenter.segmentCalls)
        assertEquals(0, createdSegmenter.closeCalls)

        // Switching back to ORIGINAL closes segmenter immediately.
        pipeline.setBackgroundMode(BackgroundMode.ORIGINAL)
        assertFalse(pipeline.isModelLoaded)
        assertEquals(1, createdSegmenter.closeCalls)

        // Re-enabling CUTOUT lazy-loads a fresh segmenter, and release() closes it.
        pipeline.setBackgroundMode(BackgroundMode.CUTOUT)
        pipeline.processFrame(input, width = 2, height = 2, solidBgColor = 0xFF000000.toInt(), outArgb = out)
        assertTrue(pipeline.isModelLoaded)
        assertEquals(2, gpuInvocations)
        val secondSegmenter = createdSegmenter

        pipeline.release()
        assertFalse(pipeline.isModelLoaded)
        assertEquals(1, secondSegmenter.closeCalls)
    }

    @Test
    fun fallsBackSilentlyToCpuDelegateWhenGpuDelegateThrows() {
        var gpuInvocations = 0
        var cpuInvocations = 0
        lateinit var cpuSegmenter: FakeMaskSegmenter

        val pipeline = SegmentationPipeline(
            gpuFactory = {
                gpuInvocations++
                throw RuntimeException("GPU delegate unsupported")
            },
            cpuFactory = {
                cpuInvocations++
                cpuSegmenter = FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 1f } }
                cpuSegmenter
            }
        )

        pipeline.setBackgroundMode(BackgroundMode.CUTOUT)
        val input = intArrayOf(0xFF112233.toInt(), 0xFF445566.toInt())
        val out = IntArray(2)

        pipeline.processFrame(input, width = 2, height = 1, solidBgColor = 0xFF000000.toInt(), outArgb = out)

        assertTrue(pipeline.isModelLoaded)
        assertTrue(pipeline.usingCpuFallback)
        assertEquals(1, gpuInvocations)
        assertEquals(1, cpuInvocations)
        assertArrayEquals(input, out)

        pipeline.release()
        assertFalse(pipeline.isModelLoaded)
        assertEquals(1, cpuSegmenter.closeCalls)
    }

    @Test
    fun temporalMaskSmoothingReducesSingleFrameFlicker() {
        var frameMaskValue = 1.0f
        val pipeline = SegmentationPipeline(
            gpuFactory = {
                FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { frameMaskValue } }
            },
            cpuFactory = {
                FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { frameMaskValue } }
            }
        )

        pipeline.setBackgroundMode(BackgroundMode.CUTOUT)
        val input = intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt())
        val out = IntArray(2)

        // Frame 1: solid foreground (mask = 1.0f) -> alpha = 255
        frameMaskValue = 1.0f
        pipeline.processFrame(input, width = 2, height = 1, solidBgColor = 0xFF000000.toInt(), outArgb = out)
        assertEquals(255, (out[0] ushr 24) and 0xFF)

        // Frame 2: sudden flicker drop to 0.0f -> temporal smoothing keeps intermediate alpha (>0.1f and <0.9f)
        // With 0.65 * 0.0 + 0.35 * 1.0 = 0.35 (or after feathering still smoothly intermediate).
        frameMaskValue = 0.0f
        pipeline.processFrame(input, width = 2, height = 1, solidBgColor = 0xFF000000.toInt(), outArgb = out)
        val alphaNorm = ((out[0] ushr 24) and 0xFF) / 255f
        assertTrue("Expected smoothed alpha > 0.1f after single-frame drop, was $alphaNorm", alphaNorm > 0.1f)
        assertTrue("Expected smoothed alpha < 0.9f after drop, was $alphaNorm", alphaNorm < 0.9f)
    }

    @Test
    fun solidColorModeReplacesBackgroundPixels() {
        val pipeline = SegmentationPipeline(
            gpuFactory = {
                FakeMaskSegmenter { _, w, h ->
                    FloatArray(w * h) { idx -> if (idx % 2 == 0) 0f else 1f }
                }
            },
            cpuFactory = {
                FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 1f } }
            }
        )

        pipeline.setBackgroundMode(BackgroundMode.SOLID_COLOR)
        val solidBg = 0xFF1A2B3C.toInt()
        val fgColor = 0xFFEEDD11.toInt()
        val input = intArrayOf(0xFF000000.toInt(), fgColor, 0xFF999999.toInt(), fgColor)
        val out = IntArray(4)

        pipeline.processFrame(input, width = 2, height = 2, solidBgColor = solidBg, outArgb = out)

        assertEquals(solidBg, out[0])
        assertEquals(fgColor, out[1])
        assertEquals(solidBg, out[2])
        assertEquals(fgColor, out[3])
    }

    @Test
    fun blurModeSoftensBackgroundWhileKeepingForegroundSharp() {
        val width = 5
        val height = 5
        val centerIdx = 2 * width + 2 // (x=2, y=2)
        val pipeline = SegmentationPipeline(
            gpuFactory = {
                FakeMaskSegmenter { _, w, h ->
                    // Center pixel is background (0f) surrounded by high-contrast checkerboard;
                    // bottom-right pixel (4, 4) is sharp foreground (1f).
                    FloatArray(w * h) { idx ->
                        if (idx == w * h - 1) 1f else 0f
                    }
                }
            },
            cpuFactory = {
                FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 1f } }
            }
        )

        pipeline.setBackgroundMode(BackgroundMode.BLUR)
        val fgPixel = 0xFF123456.toInt()
        val input = IntArray(width * height) { idx ->
            when {
                idx == width * height - 1 -> fgPixel
                idx == centerIdx -> 0xFF000000.toInt() // pure black pixel in background
                else -> 0xFFFFFFFF.toInt() // pure white neighbors
            }
        }
        val out = IntArray(width * height)

        pipeline.processFrame(input, width = width, height = height, solidBgColor = 0xFF000000.toInt(), outArgb = out)

        // Foreground pixel remains crisp and unaltered.
        assertEquals(fgPixel, out[width * height - 1])

        // Background black center pixel is blurred with its white neighbors -> strictly brighter than black, darker than white.
        val centerOut = out[centerIdx]
        val centerRed = (centerOut ushr 16) and 0xFF
        val centerGreen = (centerOut ushr 8) and 0xFF
        val centerBlue = centerOut and 0xFF
        assertEquals(0xFF, (centerOut ushr 24) and 0xFF)
        assertTrue("Expected blurred background pixel to lighten > 100, was $centerRed", centerRed > 100)
        assertTrue("Expected blurred background pixel to retain some dark contribution < 255, was $centerRed", centerRed < 255)
        assertEquals(centerRed, centerGreen)
        assertEquals(centerRed, centerBlue)
    }

    @Test
    fun runtimeGpuFailureDuringInferenceFallsBackToCpuWithoutThrowing() {
        var gpuClosed = 0
        var cpuCalls = 0
        val failingGpu = object : MaskSegmenter {
            override fun segmentMask(argbPixels: IntArray, width: Int, height: Int): FloatArray {
                throw IllegalStateException("GPU execution failed")
            }

            override fun close() {
                gpuClosed++
            }
        }
        val pipeline = SegmentationPipeline(
            gpuFactory = { failingGpu },
            cpuFactory = {
                cpuCalls++
                FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 0f } }
            }
        )

        pipeline.setBackgroundMode(BackgroundMode.SOLID_COLOR)
        val input = intArrayOf(0xFF111111.toInt(), 0xFF222222.toInt())
        val out = IntArray(2)
        val bg = 0xFFAA5500.toInt()

        pipeline.processFrame(input, width = 2, height = 1, solidBgColor = bg, outArgb = out)

        assertTrue(pipeline.isModelLoaded)
        assertTrue(pipeline.usingCpuFallback)
        assertEquals(1, gpuClosed)
        assertEquals(1, cpuCalls)
        assertArrayEquals(intArrayOf(bg, bg), out)
    }

    @Test
    fun switchingActiveModesReusesSegmenterAndDimensionChangeResetsBuffers() {
        var factoryCalls = 0
        lateinit var segmenter: FakeMaskSegmenter
        val pipeline = SegmentationPipeline(
            gpuFactory = {
                factoryCalls++
                segmenter = FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 1f } }
                segmenter
            },
            cpuFactory = { FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 1f } } }
        )

        pipeline.setBackgroundMode(BackgroundMode.CUTOUT)
        val outSmall = IntArray(4)
        pipeline.processFrame(IntArray(4) { 0xFF102030.toInt() }, 2, 2, 0xFF000000.toInt(), outSmall)

        // Switching to SOLID_COLOR or BLUR keeps the same segmenter instance warm.
        pipeline.setBackgroundMode(BackgroundMode.SOLID_COLOR)
        pipeline.processFrame(IntArray(4) { 0xFF102030.toInt() }, 2, 2, 0xFF000000.toInt(), outSmall)
        assertEquals(1, factoryCalls)

        // Resizing dimensions cleanly reallocates work buffers and succeeds in BLUR mode.
        pipeline.setBackgroundMode(BackgroundMode.BLUR)
        val largeIn = IntArray(20 * 16) { 0xFF336699.toInt() }
        val largeOut = IntArray(20 * 16)
        pipeline.processFrame(largeIn, 20, 16, 0xFF000000.toInt(), largeOut)
        assertEquals(1, factoryCalls)
        assertEquals(3, segmenter.segmentCalls)
        assertArrayEquals(largeIn, largeOut)
    }

    @Test
    fun cameraBubbleStateMapsAndClampsSettingsFields() {
        val settings = AppSettings(
            useFrontCamera = false,
            cameraMirror = false,
            cameraShape = CameraShape.PORTRAIT_CAPSULE,
            cameraSizePreset = CameraSizePreset.LARGE,
            cameraRingStyle = CameraRingStyle.VOICE_REACTIVE,
            cameraRingColorArgb = 0xFFFF0088.toInt(),
            cameraRingWidthDp = 99.0f, // should clamp to 16.0f
            presenterLabelEnabled = true,
            presenterLabel = "مرحباً Lesson 1",
            cameraBackgroundMode = BackgroundMode.CUTOUT,
            cameraSolidBgColorArgb = 0xFF123456.toInt(),
            cameraResolution = CameraResolution.P720,
            cameraFpsCap = 22 // snaps to nearest allowed 24
        )

        val state = CameraBubbleState.fromSettings(settings)
        assertEquals(CameraShape.PORTRAIT_CAPSULE, state.shape)
        assertEquals(CameraSizePreset.LARGE, state.sizePreset)
        assertEquals(CameraRingStyle.VOICE_REACTIVE, state.ringStyle)
        assertEquals(0xFFFF0088.toInt(), state.ringColorArgb)
        assertEquals(16.0f, state.ringWidthDp, 0.001f)
        assertTrue(state.presenterLabelEnabled)
        assertEquals("مرحباً Lesson 1", state.presenterLabel)
        assertEquals(BackgroundMode.CUTOUT, state.backgroundMode)
        assertEquals(0xFF123456.toInt(), state.solidBgColorArgb)
        assertFalse(state.useFrontCamera)
        assertFalse(state.mirror)
        assertEquals(CameraResolution.P720, state.resolution)
        assertEquals(24, state.fpsCap)
        assertEquals(1f, state.customScale, 0.001f)
        assertEquals(1f, state.zoomRatio, 0.001f)
        assertEquals(0, state.exposureCompensation)
    }

    @Test
    fun processFrameAfterReleaseNeverReloadsSegmenterUntilModeReenabled() {
        var gpuInvocations = 0
        var cpuInvocations = 0
        lateinit var firstSegmenter: FakeMaskSegmenter

        val pipeline = SegmentationPipeline(
            gpuFactory = {
                gpuInvocations++
                firstSegmenter = FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 0f } }
                firstSegmenter
            },
            cpuFactory = {
                cpuInvocations++
                FakeMaskSegmenter { _, w, h -> FloatArray(w * h) { 0f } }
            }
        )

        pipeline.setBackgroundMode(BackgroundMode.CUTOUT)
        val input = intArrayOf(0xFF112233.toInt(), 0xFF445566.toInt())
        val out = IntArray(2)

        pipeline.processFrame(input, width = 2, height = 1, solidBgColor = 0xFF000000.toInt(), outArgb = out)
        assertTrue(pipeline.isModelLoaded)
        assertEquals(1, gpuInvocations)

        // Release shuts down the segmenter and resets mode to ORIGINAL so late frames cannot leak a reload.
        pipeline.release()
        assertFalse(pipeline.isModelLoaded)
        assertEquals(1, firstSegmenter.closeCalls)

        pipeline.processFrame(input, width = 2, height = 1, solidBgColor = 0xFF000000.toInt(), outArgb = out)
        assertFalse(pipeline.isModelLoaded)
        assertEquals(1, gpuInvocations)
        assertEquals(0, cpuInvocations)
        assertArrayEquals(input, out)

        // Explicitly re-enabling CUTOUT lazily loads a new segmenter again.
        pipeline.setBackgroundMode(BackgroundMode.CUTOUT)
        pipeline.processFrame(input, width = 2, height = 1, solidBgColor = 0xFF000000.toInt(), outArgb = out)
        assertTrue(pipeline.isModelLoaded)
        assertEquals(2, gpuInvocations)
    }
}
