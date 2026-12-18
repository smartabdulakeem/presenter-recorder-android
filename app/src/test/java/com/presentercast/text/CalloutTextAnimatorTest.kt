package com.presentercast.text

import com.presentercast.decks.CalloutCard
import com.presentercast.decks.toDeckValue
import com.presentercast.settings.AppSettings
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CardTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalloutTextAnimatorTest {

    @Test
    fun parseFocusSpansExtractsEnglishAndArabicHarakatFocusRanges() {
        val raw = "When you see **ن\u06E1** or **tanween**"
        val parsed = CalloutTextAnimator.parseFocusSpans(raw)

        assertEquals("When you see ن\u06E1 or tanween", parsed.displayText)
        assertTrue(parsed.isArabic)
        assertEquals(2, parsed.focusRanges.size)

        val firstFocus = parsed.displayText.substring(
            parsed.focusRanges[0].first,
            parsed.focusRanges[0].last + 1
        )
        val secondFocus = parsed.displayText.substring(
            parsed.focusRanges[1].first,
            parsed.focusRanges[1].last + 1
        )
        assertEquals("ن\u06E1", firstFocus)
        assertEquals("tanween", secondFocus)

        val words = parsed.wordRanges.map { range ->
            parsed.displayText.substring(range.first, range.last + 1)
        }
        assertEquals(listOf("When", "you", "see", "ن\u06E1", "or", "tanween"), words)

        // Focus inside a connected Arabic word preserves the intact word & exact harakat range
        val connectedArabic = "ب\u0650**س\u06E1**م\u0650 الل\u0651\u064Eه\u0650"
        val parsedConnected = CalloutTextAnimator.parseFocusSpans(connectedArabic)
        assertEquals("ب\u0650س\u06E1م\u0650 الل\u0651\u064Eه\u0650", parsedConnected.displayText)
        assertTrue(parsedConnected.isArabic)
        assertEquals(1, parsedConnected.focusRanges.size)
        val innerFocus = parsedConnected.displayText.substring(
            parsedConnected.focusRanges[0].first,
            parsedConnected.focusRanges[0].last + 1
        )
        assertEquals("س\u06E1", innerFocus)
        assertEquals(2, parsedConnected.wordRanges.size)
    }

    @Test
    fun parseFocusSpansHandlesUnclosedOrEmptyMarkersLiterally() {
        val unclosed = CalloutTextAnimator.parseFocusSpans("Keep **unclosed")
        assertEquals("Keep **unclosed", unclosed.displayText)
        assertTrue(unclosed.focusRanges.isEmpty())
        assertFalse(unclosed.isArabic)
        assertEquals(listOf("Keep", "**unclosed"), unclosed.wordRanges.map {
            unclosed.displayText.substring(it.first, it.last + 1)
        })

        val emptyMarker = CalloutTextAnimator.parseFocusSpans("Empty ****")
        assertEquals("Empty ****", emptyMarker.displayText)
        assertTrue(emptyMarker.focusRanges.isEmpty())

        val mixedEmptyAndValid = CalloutTextAnimator.parseFocusSpans("Start **** then **focus** and **end")
        assertEquals("Start **** then focus and **end", mixedEmptyAndValid.displayText)
        assertEquals(1, mixedEmptyAndValid.focusRanges.size)
        assertEquals(
            "focus",
            mixedEmptyAndValid.displayText.substring(
                mixedEmptyAndValid.focusRanges[0].first,
                mixedEmptyAndValid.focusRanges[0].last + 1
            )
        )

        val blank = CalloutTextAnimator.parseFocusSpans("")
        assertEquals("", blank.displayText)
        assertTrue(blank.focusRanges.isEmpty())
        assertTrue(blank.wordRanges.isEmpty())
        assertFalse(blank.isArabic)
    }

    @Test
    fun typewriterPreservesArabicWordBoundariesWhileEnglishRevealsChars() {
        val arabicRaw = "ب\u0650س\u0652م\u0650 الل\u0651\u064Eه\u0650 الر\u0651\u064Eح\u0652م\u064E\u0670ن\u0650"
        val arabicParsed = CalloutTextAnimator.parseFocusSpans(arabicRaw)
        assertTrue(arabicParsed.isArabic)
        assertEquals(3, arabicParsed.wordRanges.size)

        val validArabicBoundaries = setOf(0, arabicParsed.displayText.length) +
            arabicParsed.wordRanges.map { it.last + 1 }

        val at35 = CalloutTextAnimator.computeTypewriterVisibleLength(arabicParsed, 0.35f)
        assertTrue(
            "Arabic typewriter length $at35 must fall on a word boundary $validArabicBoundaries",
            at35 in validArabicBoundaries
        )
        assertEquals("ب\u0650س\u0652م\u0650", arabicParsed.displayText.substring(0, at35))

        for (step in 0..20) {
            val len = CalloutTextAnimator.computeTypewriterVisibleLength(arabicParsed, step / 20f)
            assertTrue(
                "Step $step length $len must fall on word boundary $validArabicBoundaries",
                len in validArabicBoundaries
            )
        }
        assertEquals(0, CalloutTextAnimator.computeTypewriterVisibleLength(arabicParsed, 0f))
        assertEquals(
            arabicParsed.displayText.length,
            CalloutTextAnimator.computeTypewriterVisibleLength(arabicParsed, 1f)
        )

        val englishParsed = CalloutTextAnimator.parseFocusSpans("Hello World")
        assertFalse(englishParsed.isArabic)
        assertEquals(0, CalloutTextAnimator.computeTypewriterVisibleLength(englishParsed, 0f))
        val engHalf = CalloutTextAnimator.computeTypewriterVisibleLength(englishParsed, 0.5f)
        assertTrue("Expected ~5-6 visible chars for 'Hello World' at 0.5f, got $engHalf", engHalf in 5..6)
        assertEquals(2, CalloutTextAnimator.computeTypewriterVisibleLength(englishParsed, 0.2f))
        assertEquals(11, CalloutTextAnimator.computeTypewriterVisibleLength(englishParsed, 1f))
        assertEquals(0, CalloutTextAnimator.computeTypewriterVisibleLength(englishParsed, Float.NaN))
    }

    @Test
    fun wordSpotlightLoopsAndClampsCorrectly() {
        assertEquals(-1, CalloutTextAnimator.computeSpotlightWordIndex(0, 0L))
        assertEquals(-1, CalloutTextAnimator.computeSpotlightWordIndex(-3, 520L, loop = false))

        // Looping across 3 words at 520ms/word
        assertEquals(0, CalloutTextAnimator.computeSpotlightWordIndex(3, 0L, stepMs = 520L, loop = true))
        assertEquals(0, CalloutTextAnimator.computeSpotlightWordIndex(3, 519L, stepMs = 520L, loop = true))
        assertEquals(1, CalloutTextAnimator.computeSpotlightWordIndex(3, 520L, stepMs = 520L, loop = true))
        assertEquals(2, CalloutTextAnimator.computeSpotlightWordIndex(3, 1040L, stepMs = 520L, loop = true))
        assertEquals(0, CalloutTextAnimator.computeSpotlightWordIndex(3, 1560L, stepMs = 520L, loop = true))
        assertEquals(1, CalloutTextAnimator.computeSpotlightWordIndex(3, 2080L, stepMs = 520L, loop = true))

        // Non-looping clamps at wordCount - 1
        assertEquals(0, CalloutTextAnimator.computeSpotlightWordIndex(3, 0L, stepMs = 520L, loop = false))
        assertEquals(1, CalloutTextAnimator.computeSpotlightWordIndex(3, 520L, stepMs = 520L, loop = false))
        assertEquals(2, CalloutTextAnimator.computeSpotlightWordIndex(3, 1040L, stepMs = 520L, loop = false))
        assertEquals(2, CalloutTextAnimator.computeSpotlightWordIndex(3, 1560L, stepMs = 520L, loop = false))
        assertEquals(2, CalloutTextAnimator.computeSpotlightWordIndex(3, 99999L, stepMs = 520L, loop = false))

        // Negative elapsedMs safely clamps to word 0
        assertEquals(0, CalloutTextAnimator.computeSpotlightWordIndex(3, -100L, stepMs = 520L, loop = true))
    }

    @Test
    fun focusPulseIntensityStaysWithinZeroToOne() {
        val values = (-100L..2500L step 25L).map { ms ->
            val v = CalloutTextAnimator.computeFocusHighlightIntensity(ms, periodMs = 1100L)
            assertTrue("Expected intensity >= 0f at $ms ms, got $v", v in 0f..1f)
            assertFalse("Expected finite intensity at $ms ms", v.isNaN())
            v
        }
        val min = values.min()
        val max = values.max()
        assertTrue("Expected pulse minimum near 0f, got $min", min <= 0.05f)
        assertTrue("Expected pulse peak near 1f, got $max", max >= 0.95f)
    }

    @Test
    fun freeUsersDegradeProAnimationsAndTajweedThemeCleanly() {
        val tajweedFocusCard = CalloutCard(
            id = "c1",
            text = "**ن\u06E1**",
            theme = CardTheme.TAJWEED_GOLD.toDeckValue(),
            animation = CalloutAnimation.FOCUS_PART.toDeckValue()
        )
        val lightTypewriterCard = CalloutCard(
            id = "c2",
            text = "Hello",
            theme = CardTheme.LIGHT_CARD.toDeckValue(),
            animation = CalloutAnimation.TYPEWRITER.toDeckValue()
        )
        val defaultPopCard = CalloutCard(
            id = "c3",
            text = "Default card"
        )
        val blankThemeCard = CalloutCard(
            id = "c4",
            text = "Blank theme",
            theme = ""
        )

        val proSettings = AppSettings(
            defaultCardTheme = CardTheme.TAJWEED_GOLD,
            defaultCalloutAnimation = CalloutAnimation.WORD_SPOTLIGHT
        )

        // Free user degrades all advanced animations -> POP and TAJWEED_GOLD -> DARK_GLASS
        for (anim in CalloutAnimation.entries) {
            val card = defaultPopCard.withAnimation(anim)
            assertEquals(
                CalloutAnimation.POP,
                CalloutTextAnimator.resolveEffectiveAnimation(card, proSettings, proUnlocked = false)
            )
        }
        assertEquals(
            CardTheme.DARK_GLASS,
            CalloutTextAnimator.resolveEffectiveTheme(tajweedFocusCard, proSettings, proUnlocked = false)
        )
        assertEquals(
            CardTheme.DARK_GLASS,
            CalloutTextAnimator.resolveEffectiveTheme(blankThemeCard, proSettings, proUnlocked = false)
        )
        // Standard themes remain available for Free users
        assertEquals(
            CardTheme.LIGHT_CARD,
            CalloutTextAnimator.resolveEffectiveTheme(lightTypewriterCard, proSettings, proUnlocked = false)
        )

        // Pro user gets card's explicit animation, falls back to settings.defaultCalloutAnimation on POP, and keeps TAJWEED_GOLD
        assertEquals(
            CalloutAnimation.FOCUS_PART,
            CalloutTextAnimator.resolveEffectiveAnimation(tajweedFocusCard, proSettings, proUnlocked = true)
        )
        assertEquals(
            CalloutAnimation.TYPEWRITER,
            CalloutTextAnimator.resolveEffectiveAnimation(lightTypewriterCard, proSettings, proUnlocked = true)
        )
        assertEquals(
            CalloutAnimation.WORD_SPOTLIGHT,
            CalloutTextAnimator.resolveEffectiveAnimation(defaultPopCard, proSettings, proUnlocked = true)
        )
        assertEquals(
            CardTheme.TAJWEED_GOLD,
            CalloutTextAnimator.resolveEffectiveTheme(tajweedFocusCard, proSettings, proUnlocked = true)
        )
        assertEquals(
            CardTheme.TAJWEED_GOLD,
            CalloutTextAnimator.resolveEffectiveTheme(blankThemeCard, proSettings, proUnlocked = true)
        )
    }
}
