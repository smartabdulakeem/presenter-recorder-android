package com.presentercast.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArabicKeypadLayoutTest {

    @Test
    fun harakatStripContainsAll12TajweedDiacriticsIncludingQuranicSukun() {
        val strip = ArabicKeypadLayout.harakatStrip
        assertEquals(12, strip.size)

        val expectedMarks = listOf(
            "\u064E", // Fatha
            "\u0650", // Kasra
            "\u064F", // Damma
            "\u064B", // Fathatan
            "\u064D", // Kasratan
            "\u064C", // Dammatan
            "\u0651", // Shadda
            "\u0652", // Sukun
            "\u06E1", // Quranic Open Sukun
            "\u0670", // Small Alif (Alif Khanjariyyah)
            "\u0653", // Maddah
            "\u0640"  // Tatweel
        )

        val actualInserts = strip.map { it.insertText }
        assertEquals(expectedMarks.size, actualInserts.toSet().size)
        expectedMarks.forEach { mark ->
            assertTrue("Missing harakat mark U+${mark[0].code.toString(16).uppercase()}", mark in actualInserts)
        }
        strip.forEach { key ->
            assertTrue("Expected non-blank label for ${key.description}", key.label.isNotBlank())
            assertTrue("Expected non-blank description for ${key.insertText}", key.description.isNotBlank())
        }
    }

    @Test
    fun tajweedPresetsAndLetterRowsCoverFullArabicAlphabetAndHamzaForms() {
        val presetInserts = ArabicKeypadLayout.tajweedPresets.map { it.insertText }
        assertTrue(presetInserts.contains("ن\u06E1"))
        assertTrue(presetInserts.contains("ب\u064B ب\u064D ب\u064C"))
        assertTrue(presetInserts.contains("م\u0651"))
        assertTrue(presetInserts.contains("ا\u0670"))

        val rows = ArabicKeypadLayout.letterRows
        assertEquals(3, rows.size)

        val allLetters = rows.flatten().map { it.insertText }
        assertEquals("Letter rows must not contain duplicate keys", allLetters.size, allLetters.toSet().size)

        val requiredLetters = listOf(
            "ا", "ب", "ت", "ث", "ج", "ح", "خ",
            "د", "ذ", "ر", "ز", "س", "ش", "ص",
            "ض", "ط", "ظ", "ع", "غ", "ف", "ق",
            "ك", "ل", "م", "ن", "ه", "و", "ي",
            "أ", "إ", "آ", "ة", "ى", "ؤ", "ئ", "ء", "لا"
        )
        requiredLetters.forEach { expected ->
            assertTrue("Missing Arabic key '$expected'", expected in allLetters)
        }
    }

    @Test
    fun insertAndBackspaceHandleArabicHarakatAndEmojiSurrogatePairsCleanly() {
        // Type ب then Fathatan (\u064B)
        val step1 = ArabicKeypadLayout.insertAtCursor("", 0, 0, "ب")
        assertEquals(KeypadEditResult("ب", 1, 1), step1)

        val step2 = ArabicKeypadLayout.insertAtCursor(step1.text, step1.selectionStart, step1.selectionEnd, "\u064B")
        assertEquals(KeypadEditResult("ب\u064B", 2, 2), step2)

        // Backspace after بً deletes ONLY the combining harakah first
        val back1 = ArabicKeypadLayout.backspaceAtCursor(step2.text, step2.selectionStart, step2.selectionEnd)
        assertEquals(KeypadEditResult("ب", 1, 1), back1)

        // Second backspace deletes ب
        val back2 = ArabicKeypadLayout.backspaceAtCursor(back1.text, back1.selectionStart, back1.selectionEnd)
        assertEquals(KeypadEditResult("", 0, 0), back2)

        // Backspace at cursor 0 is a safe no-op
        val backStart = ArabicKeypadLayout.backspaceAtCursor("ب", 0, 0)
        assertEquals(KeypadEditResult("ب", 0, 0), backStart)

        // Insert 🔥 (UTF-16 surrogate pair \uD83D\uDD25) and backspace removes full code point cleanly
        val withEmoji = ArabicKeypadLayout.insertAtCursor("ب", 1, 1, "🔥")
        assertEquals(KeypadEditResult("ب🔥", 3, 3), withEmoji)

        val afterEmojiBackspace = ArabicKeypadLayout.backspaceAtCursor(
            withEmoji.text,
            withEmoji.selectionStart,
            withEmoji.selectionEnd
        )
        assertEquals(KeypadEditResult("ب", 1, 1), afterEmojiBackspace)
        assertEquals(1, afterEmojiBackspace.text.length)

        // Range selection deletion (normal and reversed order)
        val rangeDelete = ArabicKeypadLayout.backspaceAtCursor("ب\u064Bم", 1, 3)
        assertEquals(KeypadEditResult("ب", 1, 1), rangeDelete)

        val reversedRangeDelete = ArabicKeypadLayout.backspaceAtCursor("ب\u064Bم", 3, 1)
        assertEquals(KeypadEditResult("ب", 1, 1), reversedRangeDelete)

        // Range selection replacement
        val rangeReplace = ArabicKeypadLayout.insertAtCursor("hello world", 6, 11, "عربي")
        assertEquals(KeypadEditResult("hello عربي", 10, 10), rangeReplace)
    }

    @Test
    fun wrapSelectionWithFocusWrapsUnwrapsAndCentersEmptyCursor() {
        // Empty selection inserts **** and centers cursor at selStart + 2
        val emptyWrap = ArabicKeypadLayout.wrapSelectionWithFocus("", 0, 0)
        assertEquals(KeypadEditResult("****", 2, 2), emptyWrap)

        val midEmptyWrap = ArabicKeypadLayout.wrapSelectionWithFocus("Read  here", 5, 5)
        assertEquals(KeypadEditResult("Read **** here", 7, 7), midEmptyWrap)

        // English word wrap & toggle unwrap (inner selection)
        val englishWrap = ArabicKeypadLayout.wrapSelectionWithFocus("or a tanween,", 5, 12)
        assertEquals(KeypadEditResult("or a **tanween**,", 7, 14), englishWrap)

        val englishUnwrapInner = ArabicKeypadLayout.wrapSelectionWithFocus(
            englishWrap.text,
            englishWrap.selectionStart,
            englishWrap.selectionEnd
        )
        assertEquals(KeypadEditResult("or a tanween,", 5, 12), englishUnwrapInner)

        // Toggle unwrap when outer **...** markers are included in selection
        val englishUnwrapOuter = ArabicKeypadLayout.wrapSelectionWithFocus("or a **tanween**,", 5, 16)
        assertEquals(KeypadEditResult("or a tanween,", 5, 12), englishUnwrapOuter)

        // Arabic + harakah wrap & toggle unwrap
        val arabicText = "اقرأ بً الآن"
        val arabicWrap = ArabicKeypadLayout.wrapSelectionWithFocus(arabicText, 5, 7)
        assertEquals(KeypadEditResult("اقرأ **بً** الآن", 7, 9), arabicWrap)

        val arabicUnwrapInner = ArabicKeypadLayout.wrapSelectionWithFocus(
            arabicWrap.text,
            arabicWrap.selectionStart,
            arabicWrap.selectionEnd
        )
        assertEquals(KeypadEditResult(arabicText, 5, 7), arabicUnwrapInner)

        val arabicUnwrapOuter = ArabicKeypadLayout.wrapSelectionWithFocus("اقرأ **بً** الآن", 5, 11)
        assertEquals(KeypadEditResult(arabicText, 5, 7), arabicUnwrapOuter)

        // Reversed selection endpoints normalize cleanly
        val reversedWrap = ArabicKeypadLayout.wrapSelectionWithFocus("or a tanween,", 12, 5)
        assertEquals(KeypadEditResult("or a **tanween**,", 7, 14), reversedWrap)
    }
}
