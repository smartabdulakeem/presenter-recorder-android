package com.presentercast.text

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.presentercast.settings.ArabicFontStyle
import kotlin.math.roundToInt

/**
 * Embedded native Android View Arabic + Harakat + Tajweed keypad for [com.presentercast.overlay.LiveWriterActivity].
 */
class ArabicKeypadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var onInsertText: ((String) -> Unit)? = null
    var onBackspace: (() -> Unit)? = null
    var onToggleFocusWrap: (() -> Unit)? = null
    var onSwitchToEnglishKeyboard: (() -> Unit)? = null

    private val arabicGlyphViews = mutableListOf<TextView>()

    init {
        orientation = VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setPadding(dpToPx(6), dpToPx(8), dpToPx(6), dpToPx(8))
        background = roundedRect(bgColor = 0xFF0B1324.toInt(), strokeColor = 0x33FFFFFF, radiusDp = 14f)

        addView(buildTopControlBar(), matchWrapWithBottomMargin(dpToPx(5)))

        ArabicKeypadLayout.harakatStrip.chunked(6).forEach { harakatRow ->
            addView(buildHarakatRow(harakatRow), matchWrapWithBottomMargin(dpToPx(4)))
        }

        ArabicKeypadLayout.letterRows.forEach { rowKeys ->
            addView(buildLetterRow(rowKeys), matchWrapWithBottomMargin(dpToPx(4)))
        }

        addView(buildBottomControlRow(), matchWrapWithBottomMargin(0))

        setFontStyle(ArabicFontStyle.AMIRI_QURAN)
    }

    /**
     * Applies the user's selected [ArabicFontStyle] across all Arabic, harakat, and preset keys.
     */
    fun setFontStyle(style: ArabicFontStyle) {
        val typeface = ArabicTypography.resolveTypeface(context, style, bold = false)
        arabicGlyphViews.forEach { tv ->
            tv.typeface = typeface
        }
    }

    private fun buildTopControlBar(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL

            val enButton = createActionButton(
                label = "EN ⌨",
                bgColor = 0xFF1D4ED8.toInt(),
                strokeColor = 0x5538BDF8,
                textColor = Color.WHITE,
                description = "Switch to English keyboard"
            ) {
                onSwitchToEnglishKeyboard?.invoke()
            }
            addView(enButton, LayoutParams(LayoutParams.WRAP_CONTENT, dpToPx(32)).apply {
                marginEnd = dpToPx(5)
            })

            val presetScroller = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                val strip = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    ArabicKeypadLayout.tajweedPresets.forEachIndexed { idx, preset ->
                        val chip = createKeyView(
                            key = preset,
                            bgColor = 0xFF1E293B.toInt(),
                            strokeColor = 0x88D4AF37.toInt(),
                            textColor = 0xFFFDE68A.toInt(),
                            textSp = 15f,
                            horizontalPadDp = 8,
                            trackArabicFont = true
                        ) {
                            onInsertText?.invoke(preset.insertText)
                        }
                        addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, dpToPx(32)).apply {
                            if (idx > 0) marginStart = dpToPx(4)
                        })
                    }
                }
                addView(strip)
            }
            addView(presetScroller, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val focusButton = createActionButton(
                label = "★ Focus",
                bgColor = 0x33D4AF37,
                strokeColor = 0xFFD4AF37.toInt(),
                textColor = 0xFFFDE68A.toInt(),
                description = "Wrap or unwrap selection with Focus markers"
            ) {
                onToggleFocusWrap?.invoke()
            }
            addView(focusButton, LayoutParams(LayoutParams.WRAP_CONTENT, dpToPx(32)).apply {
                marginStart = dpToPx(5)
            })
        }
    }

    private fun buildHarakatRow(rowKeys: List<KeypadKey>): LinearLayout {
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            rowKeys.forEachIndexed { index, key ->
                val tv = createKeyView(
                    key = key,
                    bgColor = 0xFF1E3A5F.toInt(),
                    strokeColor = 0x4438BDF8,
                    textColor = 0xFFE0F2FE.toInt(),
                    textSp = 17f,
                    horizontalPadDp = 0,
                    trackArabicFont = true
                ) {
                    onInsertText?.invoke(key.insertText)
                }
                addView(tv, LayoutParams(0, dpToPx(34), 1f).apply {
                    if (index > 0) marginStart = dpToPx(3)
                })
            }
        }
    }

    private fun buildLetterRow(rowKeys: List<KeypadKey>): LinearLayout {
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            rowKeys.forEachIndexed { index, key ->
                val tv = createKeyView(
                    key = key,
                    bgColor = 0xFF1E293B.toInt(),
                    strokeColor = 0x26FFFFFF,
                    textColor = 0xFFF8FAFC.toInt(),
                    textSp = if (key.label.length > 1) 14f else 17f,
                    horizontalPadDp = 0,
                    trackArabicFont = true
                ) {
                    onInsertText?.invoke(key.insertText)
                }
                addView(tv, LayoutParams(0, dpToPx(38), 1f).apply {
                    if (index > 0) marginStart = dpToPx(2)
                })
            }
        }
    }

    private fun buildBottomControlRow(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = HORIZONTAL

            val newlineBtn = createActionButton(
                label = "↵",
                bgColor = 0xFF1E293B.toInt(),
                strokeColor = 0x26FFFFFF,
                textColor = 0xFFF8FAFC.toInt(),
                description = "New line"
            ) {
                onInsertText?.invoke("\n")
            }
            addView(newlineBtn, LayoutParams(0, dpToPx(36), 0.18f))

            val spaceKey = KeypadKey(label = "مسافة · Space", insertText = " ", description = "Space")
            val spaceBtn = createKeyView(
                key = spaceKey,
                bgColor = 0xFF1E293B.toInt(),
                strokeColor = 0x26FFFFFF,
                textColor = 0xFFCBD5E1.toInt(),
                textSp = 13f,
                horizontalPadDp = 6,
                trackArabicFont = true
            ) {
                onInsertText?.invoke(" ")
            }
            addView(spaceBtn, LayoutParams(0, dpToPx(36), 0.60f).apply {
                marginStart = dpToPx(4)
                marginEnd = dpToPx(4)
            })

            val backspaceBtn = createActionButton(
                label = "⌫",
                bgColor = 0x44EF4444,
                strokeColor = 0x66F87171,
                textColor = 0xFFFEE2E2.toInt(),
                description = "Backspace"
            ) {
                onBackspace?.invoke()
            }
            addView(backspaceBtn, LayoutParams(0, dpToPx(36), 0.22f))
        }
    }

    private fun createKeyView(
        key: KeypadKey,
        bgColor: Int,
        strokeColor: Int,
        textColor: Int,
        textSp: Float,
        horizontalPadDp: Int,
        trackArabicFont: Boolean,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = key.label
            contentDescription = key.description.ifEmpty { key.label }
            gravity = Gravity.CENTER
            includeFontPadding = true
            maxLines = 1
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
            setPadding(dpToPx(horizontalPadDp), 0, dpToPx(horizontalPadDp), 0)
            background = roundedRect(bgColor = bgColor, strokeColor = strokeColor, radiusDp = 8f)
            setOnClickListener { onClick() }
            if (trackArabicFont) {
                arabicGlyphViews.add(this)
            }
        }
    }

    private fun createActionButton(
        label: String,
        bgColor: Int,
        strokeColor: Int,
        textColor: Int,
        description: String,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            contentDescription = description
            gravity = Gravity.CENTER
            maxLines = 1
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(9), 0, dpToPx(9), 0)
            background = roundedRect(bgColor = bgColor, strokeColor = strokeColor, radiusDp = 8f)
            setOnClickListener { onClick() }
        }
    }

    private fun roundedRect(bgColor: Int, strokeColor: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(radiusDp)
            setColor(bgColor)
            setStroke(dpToPx(1), strokeColor)
        }

    private fun matchWrapWithBottomMargin(bottomMargin: Int): LayoutParams =
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            this.bottomMargin = bottomMargin
        }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).roundToInt()

    private fun dpToPxF(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
}
