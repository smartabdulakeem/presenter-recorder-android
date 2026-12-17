package com.presentercast.recording

/**
 * Thread-safe monotonic presentation timestamp (PTS) calculator that removes
 * paused intervals so pause/resume produces a single gap-free MP4 timeline.
 *
 * Emits zero-based timestamps (`rawUs - startUs - totalPausedUs`), returning `null`
 * before [start] or while paused, and clamping out-of-order inputs strictly forward.
 */
class PauseOffsetClock {

    private val lock = Any()
    private var started: Boolean = false
    private var paused: Boolean = false
    private var startUs: Long = 0L
    private var pauseStartedUs: Long = 0L
    private var totalPausedUs: Long = 0L
    private var lastEmittedPtsUs: Long? = null

    fun start(nowUs: Long) {
        synchronized(lock) {
            started = true
            paused = false
            startUs = nowUs
            pauseStartedUs = 0L
            totalPausedUs = 0L
            lastEmittedPtsUs = null
        }
    }

    fun pause(nowUs: Long) {
        synchronized(lock) {
            if (!started || paused) return
            paused = true
            pauseStartedUs = nowUs
        }
    }

    fun resume(nowUs: Long) {
        synchronized(lock) {
            if (!started || !paused) return
            val pausedDelta = (nowUs - pauseStartedUs).coerceAtLeast(0L)
            totalPausedUs += pausedDelta
            paused = false
            pauseStartedUs = 0L
        }
    }

    fun isPaused(): Boolean = synchronized(lock) { paused }

    fun adjustPtsUs(rawUs: Long): Long? {
        synchronized(lock) {
            if (!started || paused) return null
            val candidate = (rawUs - startUs - totalPausedUs).coerceAtLeast(0L)
            val prev = lastEmittedPtsUs
            val monotonic = if (prev != null && candidate <= prev) {
                prev + 1L
            } else {
                candidate
            }
            lastEmittedPtsUs = monotonic
            return monotonic
        }
    }
}
