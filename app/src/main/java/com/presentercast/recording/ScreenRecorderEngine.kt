package com.presentercast.recording

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import com.presentercast.audio.AudioCaptureCoordinator
import com.presentercast.settings.AudioMode
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-copy hardware H.264 screen recorder (`MediaProjection -> VirtualDisplay -> MediaCodec Surface`)
 * paired with [AudioCaptureCoordinator] AAC audio into a single [MediaMuxer] MP4 stream.
 *
 * Uses [PauseOffsetClock] and `VirtualDisplay.setSurface(null)` for seamless pause/resume without
 * temporary segment stitching.
 */
class ScreenRecorderEngine(
    private val audioCoordinator: AudioCaptureCoordinator
) {

    private class PendingPacket(
        val isVideo: Boolean,
        val bytes: ByteArray,
        val ptsUs: Long,
        val flags: Int
    )

    private val lifecycleLock = Any()
    private val muxerLock = Any()

    private val stoppedByEngine = AtomicBoolean(false)
    private val videoDrainAbort = AtomicBoolean(false)

    @Volatile
    private var isStarted = false

    @Volatile
    private var isStopping = false

    @Volatile
    private var paused = false

    @Volatile
    private var lastPauseClockUs = Long.MAX_VALUE

    @Volatile
    private var lastResumeClockUs = Long.MIN_VALUE

    @Volatile
    private var onErrorTeardown: (() -> Unit)? = null

    private val videoClock = PauseOffsetClock()

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var videoCodec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var videoThread: Thread? = null
    private var audioActive = false

    private var muxer: MediaMuxer? = null
    private var videoFormat: MediaFormat? = null
    private var audioFormat: MediaFormat? = null
    private var audioTrackDisabled = false
    private var videoFormatArrivedMs = 0L
    private var muxerStarted = false
    private var muxerReleased = false
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var writtenVideoSamples = 0L
    private var lastAudioPtsUs = -1L
    private val pendingPackets = ArrayDeque<PendingPacket>()

    fun start(
        mediaProjection: MediaProjection,
        spec: ResolvedVideoSpec,
        densityDpi: Int,
        outputFd: FileDescriptor,
        audioMode: AudioMode,
        includeSfx: Boolean,
        onProjectionStopped: () -> Unit = {}
    ) {
        synchronized(lifecycleLock) {
            check(!isStarted) { "ScreenRecorderEngine is already started" }

            stoppedByEngine.set(false)
            videoDrainAbort.set(false)
            isStopping = false
            paused = false
            lastPauseClockUs = Long.MAX_VALUE
            lastResumeClockUs = Long.MIN_VALUE
            onErrorTeardown = onProjectionStopped

            val expectAudio = audioMode != AudioMode.MUTE
            resetMuxerStateLocked(expectAudio = expectAudio)

            try {
                val callback = object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (stoppedByEngine.compareAndSet(false, true)) {
                            onProjectionStopped()
                        }
                    }
                }
                mediaProjection.registerCallback(callback, Handler(Looper.getMainLooper()))
                this.mediaProjection = mediaProjection
                this.projectionCallback = callback

                val videoFormatConfig = MediaFormat.createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_AVC,
                    spec.width,
                    spec.height
                ).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, spec.bitrateBps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, spec.fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SECONDS)
                    setInteger(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, REPEAT_FRAME_AFTER_US)
                }

                val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec.configure(videoFormatConfig, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = codec.createInputSurface()
                codec.start()
                this.videoCodec = codec
                this.inputSurface = surface

                this.muxer = MediaMuxer(outputFd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                    setOrientationHint(0)
                }

                val nowUs = System.nanoTime() / 1_000L
                videoClock.start(nowUs)

                this.virtualDisplay = mediaProjection.createVirtualDisplay(
                    VIRTUAL_DISPLAY_NAME,
                    spec.width,
                    spec.height,
                    densityDpi.coerceAtLeast(1),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    surface,
                    null,
                    null
                )

                val drainThread = Thread(
                    { drainVideoLoop(codec) },
                    "PresenterCast-VideoLoop"
                )
                this.videoThread = drainThread
                isStarted = true
                drainThread.start()

                if (expectAudio) {
                    audioActive = true
                    audioCoordinator.start(
                        mediaProjection = mediaProjection,
                        mode = audioMode,
                        includeSfx = includeSfx,
                        onEncodedFrame = { bytes, ptsUs, flags ->
                            handleEncodedAudioFrame(bytes, ptsUs, flags)
                        },
                        onFormatChanged = { format ->
                            handleAudioFormatChanged(format)
                        }
                    )
                } else {
                    audioActive = false
                }
            } catch (error: Throwable) {
                cleanupFailedStart()
                throw error
            }
        }
    }

    fun pause() {
        synchronized(lifecycleLock) {
            if (!isStarted || isStopping || paused) return
            paused = true
            val nowUs = System.nanoTime() / 1_000L
            lastPauseClockUs = nowUs
            videoClock.pause(nowUs)
            if (audioActive) {
                audioCoordinator.setPaused(true)
            }
            runCatching { virtualDisplay?.setSurface(null) }
            setVideoCodecSuspended(true)
        }
    }

    fun resume() {
        synchronized(lifecycleLock) {
            if (!isStarted || isStopping || !paused) return
            val nowUs = System.nanoTime() / 1_000L
            lastResumeClockUs = nowUs
            paused = false
            setVideoCodecSuspended(false)
            videoClock.resume(nowUs)
            if (audioActive) {
                audioCoordinator.setPaused(false)
            }
            runCatching { virtualDisplay?.setSurface(inputSurface) }
            requestSyncFrame()
        }
    }

    fun stop(): Boolean {
        val threadToJoin: Thread?
        val codecToStop: MediaCodec?
        val projectionToStop: MediaProjection?
        val callbackToUnregister: MediaProjection.Callback?
        val displayToRelease: VirtualDisplay?
        val surfaceToRelease: Surface?
        val shouldStopAudio: Boolean

        synchronized(lifecycleLock) {
            if (!isStarted || isStopping) return false
            isStopping = true
            stoppedByEngine.set(true)
            paused = false
            threadToJoin = videoThread
            codecToStop = videoCodec
            projectionToStop = mediaProjection
            callbackToUnregister = projectionCallback
            displayToRelease = virtualDisplay
            surfaceToRelease = inputSurface
            shouldStopAudio = audioActive
        }

        // Wake codec and signal EOS before joining so static/paused screens flush immediately.
        setVideoCodecSuspended(false)
        runCatching { displayToRelease?.setSurface(null) }
        runCatching { codecToStop?.signalEndOfInputStream() }

        if (shouldStopAudio) {
            runCatching { audioCoordinator.stop() }
        }

        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try {
                threadToJoin.join(VIDEO_STOP_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (threadToJoin.isAlive) {
                videoDrainAbort.set(true)
                threadToJoin.interrupt()
                try {
                    threadToJoin.join(500L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }

        runCatching { displayToRelease?.release() }
        if (projectionToStop != null && callbackToUnregister != null) {
            runCatching { projectionToStop.unregisterCallback(callbackToUnregister) }
        }
        runCatching { projectionToStop?.stop() }

        releaseVideoCodec(codecToStop)
        runCatching { surfaceToRelease?.release() }

        val hasValidOutput = synchronized(muxerLock) {
            if (!muxerStarted && videoFormat != null && pendingPackets.any { it.isVideo }) {
                audioTrackDisabled = true
                tryStartMuxerLocked()
            }
            val stoppedCleanly = if (muxerStarted) {
                runCatching { muxer?.stop() }.isSuccess
            } else {
                false
            }
            runCatching { muxer?.release() }
            muxerReleased = true
            pendingPackets.clear()
            stoppedCleanly && writtenVideoSamples > 0L
        }

        synchronized(lifecycleLock) {
            mediaProjection = null
            projectionCallback = null
            virtualDisplay = null
            videoCodec = null
            inputSurface = null
            videoThread = null
            audioActive = false
            muxer = null
            onErrorTeardown = null
            isStarted = false
            isStopping = false
        }

        return hasValidOutput
    }

    private fun drainVideoLoop(codec: MediaCodec) {
        val bufferInfo = MediaCodec.BufferInfo()
        while (!videoDrainAbort.get()) {
            checkAudioTimeout()

            val outputIdx = try {
                codec.dequeueOutputBuffer(bufferInfo, DRAIN_TIMEOUT_US)
            } catch (_: Throwable) {
                break
            }

            when {
                outputIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit

                outputIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val format = runCatching { codec.outputFormat }.getOrNull()
                    if (format != null) {
                        var startFailed = false
                        synchronized(muxerLock) {
                            if (!muxerReleased && videoFormat == null) {
                                videoFormat = format
                                videoFormatArrivedMs = SystemClock.elapsedRealtime()
                                startFailed = !tryStartMuxerLocked()
                            }
                        }
                        if (startFailed) {
                            notifyErrorTeardown()
                            break
                        }
                    }
                }

                outputIdx >= 0 -> {
                    val eos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    try {
                        if (!isConfig && bufferInfo.size > 0) {
                            val normalizedPtsUs = normalizeVideoPtsUs(bufferInfo.presentationTimeUs)
                            val pauseUs = lastPauseClockUs
                            val resumeUs = lastResumeClockUs
                            val adjustedPtsUs = if (normalizedPtsUs >= pauseUs && normalizedPtsUs < resumeUs) {
                                null
                            } else {
                                videoClock.adjustPtsUs(normalizedPtsUs)
                            }
                            if (adjustedPtsUs != null) {
                                val outBuf = codec.getOutputBuffer(outputIdx)
                                if (outBuf != null) {
                                    writeOrQueueVideoBuffer(outBuf, bufferInfo, adjustedPtsUs)
                                }
                            }
                        }
                    } finally {
                        runCatching { codec.releaseOutputBuffer(outputIdx, false) }
                    }
                    if (eos) break
                }
            }
        }
    }

    private fun normalizeVideoPtsUs(rawPtsUs: Long): Long =
        normalizeVideoPtsUs(rawPtsUs = rawPtsUs, nowUs = System.nanoTime() / 1_000L)

    private fun writeOrQueueVideoBuffer(
        outBuf: ByteBuffer,
        bufferInfo: MediaCodec.BufferInfo,
        adjustedPtsUs: Long
    ) {
        val sampleFlags = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
        synchronized(muxerLock) {
            if (muxerReleased) return
            if (muxerStarted && videoTrackIndex >= 0) {
                val activeMuxer = muxer ?: return
                val sampleInfo = MediaCodec.BufferInfo().apply {
                    set(bufferInfo.offset, bufferInfo.size, adjustedPtsUs, sampleFlags)
                }
                outBuf.position(bufferInfo.offset)
                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                runCatching {
                    activeMuxer.writeSampleData(videoTrackIndex, outBuf, sampleInfo)
                    writtenVideoSamples++
                }
            } else {
                val bytes = ByteArray(bufferInfo.size)
                outBuf.position(bufferInfo.offset)
                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                outBuf.get(bytes)
                enqueuePendingPacketLocked(
                    PendingPacket(
                        isVideo = true,
                        bytes = bytes,
                        ptsUs = adjustedPtsUs,
                        flags = sampleFlags
                    )
                )
            }
        }
    }

    private fun handleAudioFormatChanged(format: MediaFormat) {
        var startFailed = false
        synchronized(muxerLock) {
            if (muxerReleased || audioTrackDisabled || audioFormat != null) return
            audioFormat = format
            startFailed = !tryStartMuxerLocked()
        }
        if (startFailed) {
            notifyErrorTeardown()
        }
    }

    private fun handleEncodedAudioFrame(bytes: ByteArray, ptsUs: Long, flags: Int) {
        if (bytes.isEmpty() || (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return
        val sampleFlags = flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()

        synchronized(muxerLock) {
            if (muxerReleased || audioTrackDisabled) return

            val safePtsUs = if (lastAudioPtsUs >= 0L && ptsUs <= lastAudioPtsUs) {
                lastAudioPtsUs + 1L
            } else {
                ptsUs.coerceAtLeast(0L)
            }
            lastAudioPtsUs = safePtsUs

            if (muxerStarted && audioTrackIndex >= 0) {
                val activeMuxer = muxer ?: return
                val buf = ByteBuffer.wrap(bytes)
                val info = MediaCodec.BufferInfo().apply {
                    set(0, bytes.size, safePtsUs, sampleFlags)
                }
                runCatching { activeMuxer.writeSampleData(audioTrackIndex, buf, info) }
            } else {
                enqueuePendingPacketLocked(
                    PendingPacket(
                        isVideo = false,
                        bytes = bytes,
                        ptsUs = safePtsUs,
                        flags = sampleFlags
                    )
                )
            }
        }
    }

    private fun checkAudioTimeout() {
        var startFailed = false
        synchronized(muxerLock) {
            if (muxerReleased || muxerStarted || audioTrackDisabled || videoFormat == null) return
            if (SystemClock.elapsedRealtime() - videoFormatArrivedMs >= AUDIO_FORMAT_WAIT_TIMEOUT_MS) {
                audioTrackDisabled = true
                startFailed = !tryStartMuxerLocked()
            }
        }
        if (startFailed) {
            notifyErrorTeardown()
        }
    }

    private fun tryStartMuxerLocked(): Boolean {
        if (muxerStarted || muxerReleased) return true
        val vFormat = videoFormat ?: return true
        if (!audioTrackDisabled && audioFormat == null) return true

        val activeMuxer = muxer ?: return true
        try {
            videoTrackIndex = activeMuxer.addTrack(vFormat)
            audioTrackIndex = if (!audioTrackDisabled && audioFormat != null) {
                activeMuxer.addTrack(audioFormat!!)
            } else {
                -1
            }
            activeMuxer.start()
            muxerStarted = true
        } catch (_: Throwable) {
            muxerStarted = false
            muxerReleased = true
            videoTrackIndex = -1
            audioTrackIndex = -1
            pendingPackets.clear()
            videoDrainAbort.set(true)
            runCatching { activeMuxer.release() }
            muxer = null
            return false
        }

        while (pendingPackets.isNotEmpty()) {
            val packet = pendingPackets.removeFirst()
            val trackIdx = if (packet.isVideo) videoTrackIndex else audioTrackIndex
            if (trackIdx < 0) continue
            val buf = ByteBuffer.wrap(packet.bytes)
            val info = MediaCodec.BufferInfo().apply {
                set(0, packet.bytes.size, packet.ptsUs, packet.flags)
            }
            runCatching {
                activeMuxer.writeSampleData(trackIdx, buf, info)
                if (packet.isVideo) writtenVideoSamples++
            }
        }
        return true
    }

    private fun notifyErrorTeardown() {
        if (stoppedByEngine.compareAndSet(false, true)) {
            val callback = onErrorTeardown
            if (callback != null) {
                Handler(Looper.getMainLooper()).post { callback() }
            }
        }
    }

    private fun enqueuePendingPacketLocked(packet: PendingPacket) {
        if (pendingPackets.size >= MAX_PENDING_PACKETS) {
            // Prefer evicting oldest audio packet before dropping initial video frames.
            val firstAudioIdx = pendingPackets.indexOfFirst { !it.isVideo }
            if (firstAudioIdx >= 0) {
                pendingPackets.removeAt(firstAudioIdx)
            } else {
                pendingPackets.removeFirst()
            }
        }
        pendingPackets.addLast(packet)
    }

    private fun resetMuxerStateLocked(expectAudio: Boolean) {
        synchronized(muxerLock) {
            muxer = null
            videoFormat = null
            audioFormat = null
            audioTrackDisabled = !expectAudio
            videoFormatArrivedMs = 0L
            muxerStarted = false
            muxerReleased = false
            videoTrackIndex = -1
            audioTrackIndex = -1
            writtenVideoSamples = 0L
            lastAudioPtsUs = -1L
            pendingPackets.clear()
        }
    }

    private fun cleanupFailedStart() {
        isStarted = false
        isStopping = false
        stoppedByEngine.set(true)
        videoDrainAbort.set(true)
        if (audioActive) {
            runCatching { audioCoordinator.stop() }
            audioActive = false
        }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        val projection = mediaProjection
        val callback = projectionCallback
        if (projection != null && callback != null) {
            runCatching { projection.unregisterCallback(callback) }
        }
        runCatching { projection?.stop() }
        mediaProjection = null
        projectionCallback = null
        onErrorTeardown = null
        releaseVideoCodec(videoCodec)
        videoCodec = null
        runCatching { inputSurface?.release() }
        inputSurface = null
        synchronized(muxerLock) {
            runCatching { muxer?.release() }
            muxer = null
            muxerReleased = true
            pendingPackets.clear()
        }
        videoThread = null
    }

    private fun setVideoCodecSuspended(suspended: Boolean) {
        val codec = videoCodec ?: return
        val params = Bundle().apply {
            putInt(MediaCodec.PARAMETER_KEY_SUSPEND, if (suspended) 1 else 0)
        }
        runCatching { codec.setParameters(params) }
    }

    private fun requestSyncFrame() {
        val codec = videoCodec ?: return
        val params = Bundle().apply {
            putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
        }
        runCatching { codec.setParameters(params) }
    }

    private fun releaseVideoCodec(codec: MediaCodec?) {
        if (codec == null) return
        runCatching { codec.stop() }
        runCatching { codec.release() }
    }

    internal companion object {
        private const val VIRTUAL_DISPLAY_NAME = "PresenterCast-Display"
        private const val I_FRAME_INTERVAL_SECONDS = 1
        private const val REPEAT_FRAME_AFTER_US = 100_000
        private const val DRAIN_TIMEOUT_US = 10_000L
        private const val VIDEO_STOP_JOIN_TIMEOUT_MS = 2_500L
        private const val AUDIO_FORMAT_WAIT_TIMEOUT_MS = 1_500L
        private const val MAX_PENDING_PACKETS = 512
        private const val MAX_CLOCK_EPOCH_DRIFT_US = 60_000_000L

        internal fun normalizeVideoPtsUs(rawPtsUs: Long, nowUs: Long): Long {
            if (rawPtsUs <= 0L) return nowUs
            val driftUs = kotlin.math.abs(rawPtsUs - nowUs)
            return if (driftUs > MAX_CLOCK_EPOCH_DRIFT_US) {
                nowUs
            } else {
                rawPtsUs
            }
        }
    }
}
