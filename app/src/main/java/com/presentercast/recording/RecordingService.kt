package com.presentercast.recording

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.presentercast.audio.AudioCaptureCoordinator
import com.presentercast.settings.AudioMode
import com.presentercast.settings.SettingsRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RecordingState {
    IDLE,
    COUNTDOWN,
    RECORDING,
    PAUSED
}

/**
 * Per-take foreground recording service managing `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`
 * (plus conditional `FOREGROUND_SERVICE_TYPE_MICROPHONE`), optional countdown, pause/resume,
 * and Gallery MP4 export without tearing down the persistent presenter overlay service.
 */
class RecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val stopRequested = AtomicBoolean(false)
    private val fallbackAudioCoordinator by lazy { AudioCaptureCoordinator() }

    private var takeJob: Job? = null
    private var countdownJob: Job? = null
    private var stopJob: Job? = null

    @Volatile
    private var recorderEngine: ScreenRecorderEngine? = null

    @Volatile
    private var pendingVideoTarget: PendingVideoFile? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_TAKE -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    if (_state.value == RecordingState.IDLE && takeJob?.isActive != true) {
                        stopSelf()
                    }
                    return START_NOT_STICKY
                }
                if (_state.value != RecordingState.IDLE || takeJob?.isActive == true || stopJob?.isActive == true) {
                    return START_NOT_STICKY
                }

                stopRequested.set(false)
                ensureNotificationChannels()
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID_RECORDING,
                    buildActiveNotification(RecordingState.COUNTDOWN, 0),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
                takeJob = serviceScope.launch {
                    startTakeFlow(resultCode, resultData)
                }
            }

            ACTION_PAUSE -> {
                if (_state.value == RecordingState.RECORDING) {
                    recorderEngine?.pause()
                    _state.value = RecordingState.PAUSED
                    updateActiveNotification(RecordingState.PAUSED, 0)
                }
            }

            ACTION_RESUME -> {
                if (_state.value == RecordingState.PAUSED) {
                    recorderEngine?.resume()
                    _state.value = RecordingState.RECORDING
                    updateActiveNotification(RecordingState.RECORDING, 0)
                }
            }

            ACTION_STOP_TAKE -> {
                requestStopAndFinalize()
            }

            else -> {
                if (_state.value == RecordingState.IDLE && takeJob?.isActive != true) {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun startTakeFlow(resultCode: Int, resultData: Intent) {
        var projection: MediaProjection? = null
        try {
            val settings = withContext(Dispatchers.IO) {
                SettingsRepository.createForContext(applicationContext).settings.first().clamped()
            }

            val foregroundType = resolveForegroundServiceType(settings.audioMode)
            if (foregroundType != ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID_RECORDING,
                    buildActiveNotification(RecordingState.COUNTDOWN, settings.countdownSeconds),
                    foregroundType
                )
            }

            if (settings.countdownSeconds > 0) {
                _state.value = RecordingState.COUNTDOWN
                val job = serviceScope.launch {
                    for (sec in settings.countdownSeconds downTo 1) {
                        _countdownRemaining.value = sec
                        updateActiveNotification(RecordingState.COUNTDOWN, sec)
                        delay(1_000L)
                    }
                    _countdownRemaining.value = 0
                }
                countdownJob = job
                job.join()
                countdownJob = null
            }

            if (stopRequested.get()) {
                return
            }

            val projectionManager = getSystemService(MediaProjectionManager::class.java)
            projection = projectionManager?.getMediaProjection(resultCode, resultData)
            if (projection == null) {
                if (!stopRequested.get()) {
                    cleanupIdleAndStopSelf()
                }
                return
            }

            val (displayWidth, displayHeight, densityDpi) = resolveDisplayMetrics()
            val videoSpec = RecordingConfig.resolve(settings, displayWidth, displayHeight)

            val coordinator = audioCoordinatorProvider?.invoke() ?: fallbackAudioCoordinator
            val engine = ScreenRecorderEngine(coordinator)

            withContext(NonCancellable + Dispatchers.IO) {
                val target = MediaStoreVideoTarget(applicationContext).openPendingMp4(createOutputFilename())
                pendingVideoTarget = target
                recorderEngine = engine
                try {
                    engine.start(
                        mediaProjection = projection,
                        spec = videoSpec,
                        densityDpi = densityDpi,
                        outputFd = target.parcelFileDescriptor.fileDescriptor,
                        audioMode = settings.audioMode,
                        includeSfx = settings.includeAppSfxInRecording,
                        onProjectionStopped = {
                            requestStopAndFinalize()
                        }
                    )
                } catch (startError: Throwable) {
                    recorderEngine = null
                    pendingVideoTarget = null
                    MediaStoreVideoTarget(applicationContext).abortPending(target)
                    throw startError
                }
            }

            if (stopRequested.get()) {
                return
            }

            _countdownRemaining.value = 0
            _state.value = RecordingState.RECORDING
            updateActiveNotification(RecordingState.RECORDING, 0)
        } catch (cancelled: CancellationException) {
            if (!stopRequested.get()) {
                cleanupIdleAndStopSelf()
            }
            throw cancelled
        } catch (_: Throwable) {
            runCatching { projection?.stop() }
            if (!stopRequested.get()) {
                cleanupIdleAndStopSelf()
            }
        }
    }

    private fun requestStopAndFinalize() {
        if (!stopRequested.compareAndSet(false, true)) return
        countdownJob?.cancel()
        stopJob = serviceScope.launch {
            runCatching { takeJob?.join() }
            stopAndFinalizeInternal()
        }
    }

    private suspend fun stopAndFinalizeInternal() {
        val engine = recorderEngine
        recorderEngine = null
        val target = pendingVideoTarget
        pendingVideoTarget = null

        var savedUri: Uri? = null
        withContext(NonCancellable + Dispatchers.IO) {
            val targetStore = MediaStoreVideoTarget(applicationContext)
            val hasValidOutput = if (engine != null) {
                runCatching { engine.stop() }.getOrDefault(false)
            } else {
                false
            }
            if (target != null) {
                if (hasValidOutput) {
                    savedUri = runCatching { targetStore.finalizePending(target) }.getOrNull()
                }
                if (savedUri == null) {
                    targetStore.abortPending(target)
                }
            }
        }

        _countdownRemaining.value = 0
        _state.value = RecordingState.IDLE

        val completedUri = savedUri
        if (completedUri != null) {
            _lastSavedUri.value = completedUri
            postSavedNotification(completedUri, target?.displayName)
        }

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupIdleAndStopSelf() {
        _countdownRemaining.value = 0
        _state.value = RecordingState.IDLE
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        countdownJob?.cancel()
        val lingeringEngine = recorderEngine
        recorderEngine = null
        val lingeringTarget = pendingVideoTarget
        pendingVideoTarget = null

        if (lingeringEngine != null || lingeringTarget != null) {
            val saved = if (lingeringEngine != null) {
                runCatching { lingeringEngine.stop() }.getOrDefault(false)
            } else {
                false
            }
            if (lingeringTarget != null) {
                val targetStore = MediaStoreVideoTarget(applicationContext)
                if (saved) {
                    val uri = runCatching { targetStore.finalizePending(lingeringTarget) }.getOrNull()
                    if (uri != null) {
                        _lastSavedUri.value = uri
                    }
                } else {
                    targetStore.abortPending(lingeringTarget)
                }
            }
        }

        _countdownRemaining.value = 0
        _state.value = RecordingState.IDLE
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun resolveForegroundServiceType(audioMode: AudioMode): Int {
        val modeUsesMic = audioMode == AudioMode.MIC_ONLY ||
            audioMode == AudioMode.MIC_SFX ||
            audioMode == AudioMode.MIC_INTERNAL_SFX
        val hasMicPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        var fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && modeUsesMic && hasMicPermission) {
            fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        return fgsType
    }

    private fun resolveDisplayMetrics(): Triple<Int, Int, Int> {
        val densityDpi = resources.configuration.densityDpi.coerceAtLeast(DisplayMetrics.DENSITY_DEFAULT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowManager = getSystemService(WindowManager::class.java)
            if (windowManager != null) {
                val bounds = windowManager.maximumWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return Triple(bounds.width(), bounds.height(), densityDpi)
                }
            }
        }

        val displayManager = getSystemService(DisplayManager::class.java)
        val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics()
        if (display != null) {
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                return Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
            }
        }

        val fallback = resources.displayMetrics
        return Triple(
            fallback.widthPixels.coerceAtLeast(720),
            fallback.heightPixels.coerceAtLeast(1280),
            densityDpi
        )
    }

    private fun createOutputFilename(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "PresenterCast_$stamp.mp4"
    }

    private fun ensureNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val activeChannel = NotificationChannel(
            CHANNEL_RECORDING,
            "Screen Recording",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Controls for an active PresenterCast recording take"
            setShowBadge(false)
        }
        val savedChannel = NotificationChannel(
            CHANNEL_SAVED,
            "Saved Recordings",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Open or share completed PresenterCast MP4 recordings"
        }
        manager.createNotificationChannel(activeChannel)
        manager.createNotificationChannel(savedChannel)
    }

    private fun updateActiveNotification(state: RecordingState, countdownSec: Int) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID_RECORDING, buildActiveNotification(state, countdownSec))
    }

    private fun buildActiveNotification(state: RecordingState, countdownSec: Int): Notification {
        val title = when (state) {
            RecordingState.COUNTDOWN -> {
                if (countdownSec > 0) "Starting recording in ${countdownSec}s…" else "Preparing screen recorder…"
            }
            RecordingState.RECORDING -> "Recording screen"
            RecordingState.PAUSED -> "Recording paused"
            RecordingState.IDLE -> "PresenterCast Recorder"
        }
        val text = when (state) {
            RecordingState.COUNTDOWN -> "Tap Stop to cancel before capture begins"
            RecordingState.RECORDING -> "Tap Pause or Stop anytime"
            RecordingState.PAUSED -> "Capture paused cleanly — tap Resume to continue"
            RecordingState.IDLE -> ""
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_RECORDING)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)

        when (state) {
            RecordingState.RECORDING -> {
                builder.addAction(
                    android.R.drawable.ic_media_pause,
                    "Pause",
                    servicePendingIntent(REQ_PAUSE, pauseIntent(this))
                )
            }
            RecordingState.PAUSED -> {
                builder.addAction(
                    android.R.drawable.ic_media_play,
                    "Resume",
                    servicePendingIntent(REQ_RESUME, resumeIntent(this))
                )
            }
            RecordingState.COUNTDOWN, RecordingState.IDLE -> Unit
        }

        builder.addAction(
            android.R.drawable.ic_menu_close_clear_cancel,
            "Stop",
            servicePendingIntent(REQ_STOP, stopTakeIntent(this))
        )

        return builder.build()
    }

    @SuppressLint("MissingPermission")
    private fun postSavedNotification(savedUri: Uri, displayName: String?) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val openIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(savedUri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val shareBase = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, savedUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val shareChooser = Intent.createChooser(shareBase, "Share recording").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val sharePendingIntent = PendingIntent.getActivity(
            this,
            REQ_SHARE,
            shareChooser,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val subtitle = if (!displayName.isNullOrBlank()) {
            "Saved $displayName to Movies/PresenterCast"
        } else {
            "Saved MP4 to Movies/PresenterCast"
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_SAVED)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Recording saved")
            .setContentText(subtitle)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent)
            .addAction(android.R.drawable.ic_menu_view, "Open", openPendingIntent)
            .addAction(android.R.drawable.ic_menu_share, "Share", sharePendingIntent)
            .build()

        runCatching { manager.notify(NOTIFICATION_ID_SAVED, notification) }
    }

    private fun servicePendingIntent(requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    companion object {
        private const val ACTION_START_TAKE = "com.presentercast.recording.action.START_TAKE"
        private const val ACTION_PAUSE = "com.presentercast.recording.action.PAUSE"
        private const val ACTION_RESUME = "com.presentercast.recording.action.RESUME"
        private const val ACTION_STOP_TAKE = "com.presentercast.recording.action.STOP_TAKE"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_RECORDING = "presentercast_recording_active"
        private const val CHANNEL_SAVED = "presentercast_recording_saved"

        private const val NOTIFICATION_ID_RECORDING = 2001
        private const val NOTIFICATION_ID_SAVED = 2002

        private const val REQ_PAUSE = 101
        private const val REQ_RESUME = 102
        private const val REQ_STOP = 103
        private const val REQ_OPEN = 104
        private const val REQ_SHARE = 105

        private val _state = MutableStateFlow(RecordingState.IDLE)
        val state: StateFlow<RecordingState> = _state.asStateFlow()

        private val _countdownRemaining = MutableStateFlow(0)
        val countdownRemaining: StateFlow<Int> = _countdownRemaining.asStateFlow()

        private val _lastSavedUri = MutableStateFlow<Uri?>(null)
        val lastSavedUri: StateFlow<Uri?> = _lastSavedUri.asStateFlow()

        @Volatile
        var audioCoordinatorProvider: (() -> AudioCaptureCoordinator)? = null

        fun startTakeIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, RecordingService::class.java).apply {
                action = ACTION_START_TAKE
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }

        fun pauseIntent(context: Context): Intent =
            Intent(context, RecordingService::class.java).apply {
                action = ACTION_PAUSE
            }

        fun resumeIntent(context: Context): Intent =
            Intent(context, RecordingService::class.java).apply {
                action = ACTION_RESUME
            }

        fun stopTakeIntent(context: Context): Intent =
            Intent(context, RecordingService::class.java).apply {
                action = ACTION_STOP_TAKE
            }
    }
}
