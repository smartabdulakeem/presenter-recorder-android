package com.presentercast.text

import androidx.compose.ui.text.font.FontFamily
import com.presentercast.settings.ArabicFontStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArabicTypographyTest {

    @Test
    fun arabicTypographyDetectsArabicHarakatAndLineHeight() {
        // Empty and Latin text
        assertFalse(ArabicTypography.containsArabic(""))
        assertFalse(ArabicTypography.containsHarakat(""))
        assertEquals(1.20f, ArabicTypography.recommendedLineHeightMultiplier(""), 0.001f)

        val english = "or a tanween"
        assertFalse(ArabicTypography.containsArabic(english))
        assertFalse(ArabicTypography.containsHarakat(english))
        assertEquals(1.20f, ArabicTypography.recommendedLineHeightMultiplier(english), 0.001f)

        // Plain Arabic without diacritics
        val plainArabic = "بسم الله الرحمن الرحيم"
        assertTrue(ArabicTypography.containsArabic(plainArabic))
        assertFalse(ArabicTypography.containsHarakat(plainArabic))
        assertEquals(1.48f, ArabicTypography.recommendedLineHeightMultiplier(plainArabic), 0.001f)

        // Vocalized Arabic & Quranic marks
        val tanweenSample = "ب\u064B ب\u064D ب\u064C"
        assertTrue(ArabicTypography.containsArabic(tanweenSample))
        assertTrue(ArabicTypography.containsHarakat(tanweenSample))
        assertEquals(1.48f, ArabicTypography.recommendedLineHeightMultiplier(tanweenSample), 0.001f)

        // Mixed BiDi string with Quranic open sukun (\u06E1)
        val mixedQuranic = "Noon Sakinah: ن\u06E1 example"
        assertTrue(ArabicTypography.containsArabic(mixedQuranic))
        assertTrue(ArabicTypography.containsHarakat(mixedQuranic))
        assertEquals(1.48f, ArabicTypography.recommendedLineHeightMultiplier(mixedQuranic), 0.001f)

        // Small Alif (\u0670) and Quranic annotation mark range (\u06D6..\u06ED)
        assertTrue(ArabicTypography.containsHarakat("ا\u0670"))
        assertTrue(ArabicTypography.containsHarakat("\u06E1"))
        assertTrue(ArabicTypography.containsHarakat("\u0653"))

        // Tatweel (\u0640) is Arabic script but not a combining harakah
        assertTrue(ArabicTypography.containsArabic("\u0640"))
        assertFalse(ArabicTypography.containsHarakat("\u0640"))
        assertEquals(1.48f, ArabicTypography.recommendedLineHeightMultiplier("\u0640"), 0.001f)

        // Extended Arabic ranges
        assertTrue(ArabicTypography.containsArabic("\u0750")) // Arabic Supplement
        assertTrue(ArabicTypography.containsArabic("\u08A0")) // Arabic Extended-A
        assertTrue(ArabicTypography.containsArabic("\uFB50")) // Presentation Forms-A
        assertTrue(ArabicTypography.containsArabic("\uFE70")) // Presentation Forms-B
    }

    @Test
    fun resolveComposeFontFamilyHandlesAllArabicFontStyles() {
        assertEquals(FontFamily.Default, ArabicTypography.resolveComposeFontFamily(ArabicFontStyle.SYSTEM_DEFAULT))
        assertNotEquals(FontFamily.Default, ArabicTypography.resolveComposeFontFamily(ArabicFontStyle.AMIRI_QURAN))
        assertNotEquals(FontFamily.Default, ArabicTypography.resolveComposeFontFamily(ArabicFontStyle.AMIRI_BOLD))
        assertNotEquals(FontFamily.Default, ArabicTypography.resolveComposeFontFamily(ArabicFontStyle.SCHEHERAZADE_NEW))
    }
}
