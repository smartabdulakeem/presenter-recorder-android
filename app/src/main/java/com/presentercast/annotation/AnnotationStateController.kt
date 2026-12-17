package com.presentercast.annotation

/**
 * Pure timestamp-driven lifecycle controller for screen annotations.
 * Manages auto-fade holds, pinned persistence, quick-exit fade-outs, undo, and step badges.
 */
class AnnotationStateController {

    private data class Entry(
        val id: Long,
        val shape: RecognizedShape,
        val colorArgb: Int,
        val strokeWidthPx: Float,
        val pinned: Boolean,
        val createdAtMs: Long,
        val holdMs: Long,
        var quickExitStartMs: Long? = null,
        var quickExitStartAlpha: Float = 1f
    )

    private val entries = mutableListOf<Entry>()
    private var nextId = 1L
    private var stepCounter = 0

    fun addShape(
        shape: RecognizedShape,
        colorArgb: Int,
        strokeWidthPx: Float,
        nowMs: Long,
        pinned: Boolean,
        holdSeconds: Float
    ): Long {
        val safeHoldSeconds = if (holdSeconds.isFinite()) holdSeconds.coerceAtLeast(0f) else DEFAULT_HOLD_SECONDS
        val safeStroke = if (strokeWidthPx.isFinite() && strokeWidthPx > 0f) strokeWidthPx else 1f
        val id = nextId++
        entries.add(
            Entry(
                id = id,
                shape = shape,
                colorArgb = colorArgb,
                strokeWidthPx = safeStroke,
                pinned = pinned,
                createdAtMs = nowMs,
                holdMs = (safeHoldSeconds * 1000f).toLong()
            )
        )
        return id
    }

    fun undo(): Boolean {
        if (entries.isEmpty()) return false
        entries.removeAt(entries.lastIndex)
        return true
    }

    fun clearAll() {
        entries.clear()
    }

    fun beginQuickExit(nowMs: Long) {
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val alpha = computeAlpha(entry, nowMs)
            if (alpha <= 0f) {
                iterator.remove()
            } else if (entry.quickExitStartMs == null) {
                entry.quickExitStartMs = nowMs
                entry.quickExitStartAlpha = alpha
            }
        }
    }

    fun cancelQuickExit() {
        for (entry in entries) {
            entry.quickExitStartMs = null
            entry.quickExitStartAlpha = 1f
        }
    }

    fun tick(nowMs: Long): List<RenderableAnnotation> {
        val active = ArrayList<RenderableAnnotation>(entries.size)
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val alpha = computeAlpha(entry, nowMs)
            if (alpha <= 0f) {
                iterator.remove()
            } else {
                active.add(
                    RenderableAnnotation(
                        id = entry.id,
                        shape = entry.shape,
                        colorArgb = entry.colorArgb,
                        strokeWidthPx = entry.strokeWidthPx,
                        alpha = alpha,
                        pinned = entry.pinned,
                        createdAtMs = entry.createdAtMs
                    )
                )
            }
        }
        return active
    }

    fun hasActiveAnnotations(nowMs: Long): Boolean = tick(nowMs).isNotEmpty()

    fun nextStepNumber(): Int {
        stepCounter += 1
        return stepCounter
    }

    fun resetStepCounter() {
        stepCounter = 0
    }

    private fun computeAlpha(entry: Entry, nowMs: Long): Float {
        val quickStart = entry.quickExitStartMs
        if (quickStart != null) {
            val elapsed = (nowMs - quickStart).coerceAtLeast(0L)
            if (elapsed >= QUICK_EXIT_FADE_MS) return 0f
            return (entry.quickExitStartAlpha * (1f - elapsed.toFloat() / QUICK_EXIT_FADE_MS))
                .coerceIn(0f, 1f)
        }

        if (entry.pinned) return 1f

        val age = (nowMs - entry.createdAtMs).coerceAtLeast(0L)
        if (age <= entry.holdMs) return 1f
        val fadeElapsed = age - entry.holdMs
        if (fadeElapsed >= NORMAL_FADE_MS) return 0f
        return (1f - fadeElapsed.toFloat() / NORMAL_FADE_MS).coerceIn(0f, 1f)
    }

    companion object {
        const val NORMAL_FADE_MS = 350L
        const val QUICK_EXIT_FADE_MS = 200L
        private const val DEFAULT_HOLD_SECONDS = 2.0f
    }
}
