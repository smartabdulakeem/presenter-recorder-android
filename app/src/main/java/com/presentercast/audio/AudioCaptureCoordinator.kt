package com.presentercast.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import com.presentercast.settings.AudioMode
import com.presentercast.settings.SfxStyle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates mic (`AudioRecord`), Android 10+ internal playback (`AudioPlaybackCaptureConfiguration`),
 * local SFX feedback (`AudioTrack`), PCM mixing (`PcmAudioMixer`), and 48kHz mono 128kbps AAC encoding.
 */
class AudioCaptureCoordinator(
    private val mixer: PcmAudioMixer = PcmAudioMixer()
) {

    private val _micVoiceLevel = MutableStateFlow(0f)
    val micVoiceLevel: StateFlow<Float> = _micVoiceLevel.asStateFlow()

    private val stateLock = Any()
    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)

    private var workerThread: Thread? = null
    private var micRecord: AudioRecord? = null
    private var internalRecord: AudioRecord? = null
    private var encoder: MediaCodec? = null

    private val localSfxExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "PresenterCast-LocalSfx").apply { isDaemon = true }
    }
    private val sfxCache = HashMap<SfxStyle, ShortArray>(4)

    fun start(
        mediaProjection: MediaProjection?,
        mode: AudioMode,
        includeSfx: Boolean,
        onEncodedFrame: (ByteArray, Long, Int) -> Unit,
        onFormatChanged: (MediaFormat) -> Unit = {}
    ) {
        synchronized(stateLock) {
            stopLocked()

            isPaused.set(false)
            isRunning.set(true)
            _micVoiceLevel.value = 0f

            val needsMic = mode == AudioMode.MIC_ONLY ||
                mode == AudioMode.MIC_SFX ||
                mode == AudioMode.MIC_INTERNAL_SFX
            val needsInternal = mediaProjection != null && (
                mode == AudioMode.INTERNAL_ONLY ||
                    mode == AudioMode.MIC_INTERNAL_SFX
                )

            micRecord = if (needsMic) createMicAudioRecord() else null
            internalRecord = if (needsInternal) createInternalAudioRecord(mediaProjection!!) else null
            encoder = createAacEncoder()

            val thread = Thread(
                {
                    runCaptureAndEncodeLoop(
                        mode = mode,
                        includeSfx = includeSfx,
                        onEncodedFrame = onEncodedFrame,
                        onFormatChanged = onFormatChanged
                    )
                },
                "PresenterCast-AudioLoop"
            )
            workerThread = thread
            thread.start()
        }
    }

    fun triggerSfx(
        style: SfxStyle,
        volume: Float = 0.8f,
        playLocally: Boolean = true,
        mixIntoRecording: Boolean = true
    ) {
        if (style == SfxStyle.OFF) return
        val clampedVolume = if (volume.isFinite()) volume.coerceIn(0f, 1f) else 0.8f
        if (clampedVolume <= 0f) return

        val samples = getOrSynthesizeSfx(style)
        if (samples.isEmpty()) return

        if (mixIntoRecording && isRunning.get() && !isPaused.get()) {
            mixer.enqueueSfx(samples, gain = clampedVolume)
        }

        if (playLocally) {
            localSfxExecutor.execute {
                playSfxLocally(samples, clampedVolume)
            }
        }
    }

    fun setPaused(paused: Boolean) {
        isPaused.set(paused)
        if (paused) {
            _micVoiceLevel.value = 0f
        }
    }

    fun stop() {
        synchronized(stateLock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        isRunning.set(false)
        // Stop active AudioRecords before joining so any blocking read() unblocks immediately.
        stopAudioRecord(micRecord)
        stopAudioRecord(internalRecord)

        val thread = workerThread
        workerThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            thread.interrupt()
            try {
                thread.join(2_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        releaseAudioRecord(micRecord)
        micRecord = null

        releaseAudioRecord(internalRecord)
        internalRecord = null

        releaseEncoder(encoder)
        encoder = null

        mixer.clearSfx()
        _micVoiceLevel.value = 0f
    }

    private fun runCaptureAndEncodeLoop(
        mode: AudioMode,
        includeSfx: Boolean,
        onEncodedFrame: (ByteArray, Long, Int) -> Unit,
        onFormatChanged: (MediaFormat) -> Unit
    ) {
        val mic = micRecord
        val internal = internalRecord
        val codec = encoder

        try {
            mic?.startRecording()
        } catch (_: Throwable) {
            // Device/permission issue: continue gracefully with remaining sources.
        }
        try {
            internal?.startRecording()
        } catch (_: Throwable) {
            // Restricted playback capture: continue gracefully with mic/SFX.
        }

        val micBuf = if (mic != null) ShortArray(FRAME_SAMPLES) else null
        val internalBuf = if (internal != null) ShortArray(FRAME_SAMPLES) else null
        val mixedBuf = ShortArray(FRAME_SAMPLES)
        val pcmBytes = ByteArray(FRAME_SAMPLES * BYTES_PER_SAMPLE)
        val pcmByteBuffer = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        val bufferInfo = MediaCodec.BufferInfo()

        var encodedSamples = 0L
        var nextFrameDeadlineNs = System.nanoTime()

        while (isRunning.get()) {
            val micReadOk = readMicFrame(mic, micBuf)
            readInternalFrameNonBlocking(internal, internalBuf)

            if (mic == null || !micReadOk) {
                // Pace frames at 48kHz when hardware mic blocking read is unavailable.
                nextFrameDeadlineNs += FRAME_DURATION_NS
                val sleepNs = nextFrameDeadlineNs - System.nanoTime()
                if (sleepNs > 1_000_000L) {
                    try {
                        Thread.sleep(sleepNs / 1_000_000L, (sleepNs % 1_000_000L).toInt())
                    } catch (_: InterruptedException) {
                        if (!isRunning.get()) break
                    }
                } else if (sleepNs < -FRAME_DURATION_NS * 4) {
                    nextFrameDeadlineNs = System.nanoTime()
                }
            } else {
                nextFrameDeadlineNs = System.nanoTime()
            }

            if (isPaused.get()) {
                _micVoiceLevel.value = 0f
                continue
            }

            val rms = mixer.mixFrame(
                mic = if (micReadOk) micBuf else null,
                internal = internalBuf,
                out = mixedBuf,
                mode = mode,
                includeSfx = includeSfx
            )
            _micVoiceLevel.value = rms

            if (codec != null) {
                pcmByteBuffer.clear()
                for (sample in mixedBuf) {
                    pcmByteBuffer.putShort(sample)
                }

                val ptsUs = encodedSamples * 1_000_000L / SAMPLE_RATE
                queueInputFrame(codec, pcmBytes, ptsUs)
                drainEncoder(codec, bufferInfo, onEncodedFrame, onFormatChanged)
            }
            encodedSamples += FRAME_SAMPLES
        }

        if (codec != null) {
            signalEndOfStream(codec, encodedSamples * 1_000_000L / SAMPLE_RATE)
            drainEncoder(codec, bufferInfo, onEncodedFrame, onFormatChanged, timeoutUs = 10_000L, drainUntilEos = true)
        }
    }

    private fun readMicFrame(mic: AudioRecord?, dst: ShortArray?): Boolean {
        if (mic == null || dst == null) return false
        return try {
            if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                false
            } else {
                val read = mic.read(dst, 0, dst.size, AudioRecord.READ_BLOCKING)
                if (read > 0) {
                    if (read < dst.size) {
                        dst.fill(0, read, dst.size)
                    }
                    true
                } else {
                    false
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun readInternalFrameNonBlocking(internal: AudioRecord?, dst: ShortArray?) {
        if (internal == null || dst == null) return
        try {
            if (internal.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                dst.fill(0)
                return
            }
            val read = internal.read(dst, 0, dst.size, AudioRecord.READ_NON_BLOCKING)
            when {
                read <= 0 -> dst.fill(0)
                read < dst.size -> dst.fill(0, read, dst.size)
            }
        } catch (_: Throwable) {
            dst.fill(0)
        }
    }

    private fun queueInputFrame(codec: MediaCodec, data: ByteArray, ptsUs: Long) {
        try {
            val inputIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (inputIdx >= 0) {
                val inputBuf = codec.getInputBuffer(inputIdx) ?: return
                inputBuf.clear()
                val bytesToCopy = minOf(data.size, inputBuf.remaining())
                inputBuf.put(data, 0, bytesToCopy)
                codec.queueInputBuffer(inputIdx, 0, bytesToCopy, ptsUs, 0)
            }
        } catch (_: Throwable) {
            // Codec stopped or released concurrently.
        }
    }

    private fun signalEndOfStream(codec: MediaCodec, ptsUs: Long) {
        try {
            val inputIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (inputIdx >= 0) {
                codec.queueInputBuffer(inputIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
        } catch (_: Throwable) {
            // Ignore during teardown.
        }
    }

    private fun drainEncoder(
        codec: MediaCodec,
        bufferInfo: MediaCodec.BufferInfo,
        onEncodedFrame: (ByteArray, Long, Int) -> Unit,
        onFormatChanged: (MediaFormat) -> Unit,
        timeoutUs: Long = 0L,
        drainUntilEos: Boolean = false
    ) {
        var iterations = 0
        while (iterations < MAX_DRAIN_ITERATIONS) {
            iterations++
            val outputIdx = try {
                codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            } catch (_: Throwable) {
                break
            }

            when {
                outputIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!drainUntilEos) break
                }

                outputIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    try {
                        onFormatChanged(codec.outputFormat)
                    } catch (_: Throwable) {
                        // Do not abort audio thread on listener exception.
                    }
                }

                outputIdx >= 0 -> {
                    try {
                        val outBuf = codec.getOutputBuffer(outputIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            val bytes = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.get(bytes)
                            onEncodedFrame(bytes, bufferInfo.presentationTimeUs, bufferInfo.flags)
                        }
                    } finally {
                        try {
                            codec.releaseOutputBuffer(outputIdx, false)
                        } catch (_: Throwable) {
                            // Ignore on teardown.
                        }
                    }
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }

                else -> break
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createMicAudioRecord(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val bufferSize = maxOf(minBuf, FRAME_SAMPLES * BYTES_PER_SAMPLE * 4)

        return try {
            val record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                record
            } else {
                record.release()
                null
            }
        } catch (_: SecurityException) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun createInternalAudioRecord(projection: MediaProjection): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val bufferSize = maxOf(minBuf, FRAME_SAMPLES * BYTES_PER_SAMPLE * 4)

        return try {
            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val record = AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(captureConfig)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .build()

            if (record.state == AudioRecord.STATE_INITIALIZED) {
                record
            } else {
                record.release()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun createAacEncoder(): MediaCodec? {
        return try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                SAMPLE_RATE,
                CHANNEL_COUNT
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AAC_BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_SAMPLES * BYTES_PER_SAMPLE * 2)
            }
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun getOrSynthesizeSfx(style: SfxStyle): ShortArray = synchronized(sfxCache) {
        sfxCache.getOrPut(style) { SfxSynthesizer.synthesize(style) }
    }

    private fun playSfxLocally(samples: ShortArray, volume: Float) {
        var track: AudioTrack? = null
        var cleanupScheduled = false
        try {
            val byteSize = samples.size * BYTES_PER_SAMPLE
            // Use USAGE_ASSISTANCE_SONIFICATION so local feedback is not re-captured by
            // AudioPlaybackCaptureConfiguration (which captures MEDIA / GAME / UNKNOWN).
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(byteSize)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                return
            }
            track.setVolume(volume)
            track.write(samples, 0, samples.size)
            track.play()

            val durationMs = (samples.size * 1000L) / SAMPLE_RATE
            val trackToRelease = track
            localSfxExecutor.schedule(
                { releaseAudioTrack(trackToRelease) },
                durationMs + 50L,
                TimeUnit.MILLISECONDS
            )
            cleanupScheduled = true
        } catch (_: Throwable) {
            // Local playback is best-effort feedback.
        } finally {
            if (!cleanupScheduled) {
                releaseAudioTrack(track)
            }
        }
    }

    private fun releaseAudioTrack(track: AudioTrack?) {
        if (track == null) return
        try {
            track.stop()
        } catch (_: Throwable) {
        }
        try {
            track.release()
        } catch (_: Throwable) {
        }
    }

    private fun stopAudioRecord(record: AudioRecord?) {
        if (record == null) return
        try {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop()
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseAudioRecord(record: AudioRecord?) {
        if (record == null) return
        stopAudioRecord(record)
        try {
            record.release()
        } catch (_: Throwable) {
        }
    }

    private fun releaseEncoder(codec: MediaCodec?) {
        if (codec == null) return
        try {
            codec.stop()
        } catch (_: Throwable) {
        }
        try {
            codec.release()
        } catch (_: Throwable) {
        }
    }

    private companion object {
        const val SAMPLE_RATE = SfxSynthesizer.SAMPLE_RATE
        const val CHANNEL_COUNT = 1
        const val BYTES_PER_SAMPLE = 2
        const val FRAME_SAMPLES = 1024
        const val FRAME_DURATION_NS = FRAME_SAMPLES * 1_000_000_000L / SAMPLE_RATE
        const val AAC_BIT_RATE = 128_000
        const val CODEC_TIMEOUT_US = 10_000L
        const val MAX_DRAIN_ITERATIONS = 32
    }
}
