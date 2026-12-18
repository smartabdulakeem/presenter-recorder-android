package com.presentercast.text

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.res.ResourcesCompat
import com.presentercast.R
import com.presentercast.settings.ArabicFontStyle

/**
 * Arabic & Quranic typography utilities for bundled SIL OFL fonts (Amiri Quran, Amiri,
 * Scheherazade New), Unicode script/harakat detection, and harakat-safe line-height multipliers.
 */
object ArabicTypography {

    private const val ARABIC_LINE_HEIGHT_MULTIPLIER = 1.48f
    private const val DEFAULT_LINE_HEIGHT_MULTIPLIER = 1.20f

    private val amiriQuranFamily: FontFamily by lazy {
        FontFamily(
            Font(R.font.amiri_quran, FontWeight.Normal),
            Font(R.font.amiri_quran, FontWeight.Medium),
            Font(R.font.amiri_quran, FontWeight.SemiBold),
            Font(R.font.amiri_quran, FontWeight.Bold)
        )
    }

    private val amiriFamily: FontFamily by lazy {
        FontFamily(
            Font(R.font.amiri_regular, FontWeight.Normal),
            Font(R.font.amiri_bold, FontWeight.Medium),
            Font(R.font.amiri_bold, FontWeight.SemiBold),
            Font(R.font.amiri_bold, FontWeight.Bold)
        )
    }

    private val scheherazadeFamily: FontFamily by lazy {
        FontFamily(
            Font(R.font.scheherazade_new_regular, FontWeight.Normal),
            Font(R.font.scheherazade_new_bold, FontWeight.Medium),
            Font(R.font.scheherazade_new_bold, FontWeight.SemiBold),
            Font(R.font.scheherazade_new_bold, FontWeight.Bold)
        )
    }

    /**
     * Returns true when [text] contains any character in Unicode Arabic or Arabic Presentation blocks.
     */
    fun containsArabic(text: String): Boolean = text.any { ch ->
        ch in '\u0600'..'\u06FF' ||
            ch in '\u0750'..'\u077F' ||
            ch in '\u08A0'..'\u08FF' ||
            ch in '\uFB50'..'\uFDFF' ||
            ch in '\uFE70'..'\uFEFF'
    }

    /**
     * Returns true when [text] contains Arabic tashkeel / harakat or Quranic annotation diacritics.
     */
    fun containsHarakat(text: String): Boolean = text.any { ch ->
        ch in '\u064B'..'\u065F' ||
            ch == '\u0670' ||
            ch in '\u06D6'..'\u06ED'
    }

    /**
     * Returns a generous line-height multiplier (`1.48f`) whenever Arabic script or harakat are
     * present so tall stacked marks (`\u0651`, `\u0670`, `\u06E1`) are never clipped, or `1.20f` otherwise.
     */
    fun recommendedLineHeightMultiplier(text: String): Float =
        if (containsArabic(text) || containsHarakat(text)) {
            ARABIC_LINE_HEIGHT_MULTIPLIER
        } else {
            DEFAULT_LINE_HEIGHT_MULTIPLIER
        }

    /**
     * Loads the bundled Android [Typeface] for [style] (with safe fallback to [Typeface.DEFAULT]).
     */
    fun resolveTypeface(
        context: Context,
        style: ArabicFontStyle,
        bold: Boolean = false
    ): Typeface {
        val resId = when (style) {
            ArabicFontStyle.AMIRI_QURAN -> R.font.amiri_quran
            ArabicFontStyle.AMIRI_BOLD -> if (bold) R.font.amiri_bold else R.font.amiri_regular
            ArabicFontStyle.SCHEHERAZADE_NEW ->
                if (bold) R.font.scheherazade_new_bold else R.font.scheherazade_new_regular
            ArabicFontStyle.SYSTEM_DEFAULT ->
                return if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        return runCatching { ResourcesCompat.getFont(context, resId) }.getOrNull()
            ?: Typeface.DEFAULT
    }

    /**
     * Returns the Jetpack Compose [FontFamily] corresponding to [style].
     */
    fun resolveComposeFontFamily(style: ArabicFontStyle): FontFamily = when (style) {
        ArabicFontStyle.AMIRI_QURAN -> amiriQuranFamily
        ArabicFontStyle.AMIRI_BOLD -> amiriFamily
        ArabicFontStyle.SCHEHERAZADE_NEW -> scheherazadeFamily
        ArabicFontStyle.SYSTEM_DEFAULT -> FontFamily.Default
    }
}
