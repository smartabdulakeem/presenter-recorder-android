package com.presentercast.text

import com.presentercast.decks.CalloutCard
import com.presentercast.settings.AppSettings
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CardTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Parsed representation of a callout string after extracting `**...**` focus markers,
 * tokenizing word boundaries, and detecting Arabic script.
 */
data class ParsedCalloutText(
    val displayText: String,
    val focusRanges: List<IntRange>,
    val wordRanges: List<IntRange>,
    val isArabic: Boolean
)

/**
 * Pure-JVM 60fps callout text parser, ligature-safe reveal math, spotlight stepper,
 * sinusoidal focus-pulse math, and Pro entitlement degradation resolver.
 */
object CalloutTextAnimator {

    private const val FOCUS_MARKER = "**"
    private const val FOCUS_MARKER_LEN = FOCUS_MARKER.length

    /**
     * Strips matched `**...**` pairs from [rawText] and records their exact [IntRange] spans in
     * `displayText` (preserving combining harakat inside focused Arabic ranges). Unclosed `**`
     * and empty `****` markers are kept literal so text is never lost or malformed.
     */
    fun parseFocusSpans(rawText: String): ParsedCalloutText {
        if (rawText.isEmpty()) {
            return ParsedCalloutText(
                displayText = "",
                focusRanges = emptyList(),
                wordRanges = emptyList(),
                isArabic = false
            )
        }

        val out = StringBuilder(rawText.length)
        val focusRanges = mutableListOf<IntRange>()
        var index = 0

        while (index < rawText.length) {
            if (rawText.startsWith(FOCUS_MARKER, startIndex = index)) {
                val closeIndex = rawText.indexOf(FOCUS_MARKER, startIndex = index + FOCUS_MARKER_LEN)
                when {
                    closeIndex < 0 -> {
                        out.append(FOCUS_MARKER)
                        index += FOCUS_MARKER_LEN
                    }
                    closeIndex == index + FOCUS_MARKER_LEN -> {
                        out.append(FOCUS_MARKER).append(FOCUS_MARKER)
                        index += FOCUS_MARKER_LEN * 2
                    }
                    else -> {
                        val inner = rawText.substring(index + FOCUS_MARKER_LEN, closeIndex)
                        val start = out.length
                        out.append(inner)
                        val endInclusive = out.length - 1
                        if (endInclusive >= start) {
                            focusRanges.add(start..endInclusive)
                        }
                        index = closeIndex + FOCUS_MARKER_LEN
                    }
                }
            } else {
                out.append(rawText[index])
                index++
            }
        }

        val displayText = out.toString()
        return ParsedCalloutText(
            displayText = displayText,
            focusRanges = focusRanges,
            wordRanges = computeWordRanges(displayText),
            isArabic = ArabicTypography.containsArabic(displayText)
        )
    }

    /**
     * Computes visible character length at [progress] (`0f..1f`).
     *
     * When [ParsedCalloutText.isArabic] is true, reveals strictly on whole-word boundaries so
     * Arabic cursive ligatures and harakat attachments never break mid-word.
     */
    fun computeTypewriterVisibleLength(parsed: ParsedCalloutText, progress: Float): Int {
        val text = parsed.displayText
        if (text.isEmpty()) return 0

        val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        if (clamped <= 0f) return 0
        if (clamped >= 1f) return text.length

        if (parsed.isArabic) {
            val words = parsed.wordRanges
            if (words.isEmpty()) return 0
            val visibleWords = (words.size * clamped).roundToInt().coerceIn(0, words.size)
            return when {
                visibleWords <= 0 -> 0
                visibleWords >= words.size -> text.length
                else -> words[visibleWords - 1].last + 1
            }
        }

        var len = (text.length * clamped).roundToInt().coerceIn(0, text.length)
        if (len in 1 until text.length &&
            text[len].isLowSurrogate() &&
            text[len - 1].isHighSurrogate()
        ) {
            len = (len + 1).coerceAtMost(text.length)
        }
        return len
    }

    /**
     * Computes the active spotlight word index for [elapsedMs].
     * Returns `-1` when [wordCount] `<= 0`; otherwise cycles `0 until wordCount` if [loop] is true
     * or clamps at `wordCount - 1` when [loop] is false.
     */
    fun computeSpotlightWordIndex(
        wordCount: Int,
        elapsedMs: Long,
        stepMs: Long = 520L,
        loop: Boolean = true
    ): Int {
        if (wordCount <= 0) return -1
        val safeStep = stepMs.coerceAtLeast(1L)
        val safeElapsed = elapsedMs.coerceAtLeast(0L)
        val stepIndex = safeElapsed / safeStep
        return if (loop) {
            (stepIndex % wordCount.toLong()).toInt()
        } else {
            stepIndex.coerceAtMost((wordCount - 1).toLong()).toInt()
        }
    }

    /**
     * Computes a smooth sinusoidal `0f..1f` glow intensity over [periodMs].
     */
    fun computeFocusHighlightIntensity(elapsedMs: Long, periodMs: Long = 1100L): Float {
        val safePeriod = periodMs.coerceAtLeast(1L)
        val safeElapsed = elapsedMs.coerceAtLeast(0L)
        val phase = (safeElapsed % safePeriod).toDouble() / safePeriod.toDouble()
        val raw = (0.5 - 0.5 * cos(2.0 * PI * phase)).toFloat()
        return if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
    }

    /**
     * Resolves the effective [CalloutAnimation] for [card] and [settings], degrading all Pro
     * animations to [CalloutAnimation.POP] when [proUnlocked] is false.
     */
    fun resolveEffectiveAnimation(
        card: CalloutCard,
        settings: AppSettings,
        proUnlocked: Boolean
    ): CalloutAnimation {
        if (!proUnlocked) return CalloutAnimation.POP
        val cardAnim = card.calloutAnimation
        return if (cardAnim != CalloutAnimation.POP) {
            cardAnim
        } else {
            settings.defaultCalloutAnimation
        }
    }

    /**
     * Resolves the effective [CardTheme] for [card] and [settings], degrading
     * [CardTheme.TAJWEED_GOLD] to [CardTheme.DARK_GLASS] when [proUnlocked] is false.
     */
    fun resolveEffectiveTheme(
        card: CalloutCard,
        settings: AppSettings,
        proUnlocked: Boolean
    ): CardTheme {
        val rawTheme = if (card.theme.isNotBlank()) card.cardTheme else settings.defaultCardTheme
        return if (rawTheme == CardTheme.TAJWEED_GOLD && !proUnlocked) {
            CardTheme.DARK_GLASS
        } else {
            rawTheme
        }
    }

    private fun computeWordRanges(text: String): List<IntRange> {
        if (text.isEmpty()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        var tokenStart = -1
        for (i in text.indices) {
            if (text[i].isWhitespace()) {
                if (tokenStart >= 0) {
                    ranges.add(tokenStart until i)
                    tokenStart = -1
                }
            } else if (tokenStart < 0) {
                tokenStart = i
            }
        }
        if (tokenStart >= 0) {
            ranges.add(tokenStart until text.length)
        }
        return ranges
    }
}
