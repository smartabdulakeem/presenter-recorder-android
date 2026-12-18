package com.presentercast.text

/**
 * Immutable cursor/selection result returned by [ArabicKeypadLayout] editing helpers.
 */
data class KeypadEditResult(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int
)

/**
 * Single key definition for the in-app Arabic + Harakat keypad.
 */
data class KeypadKey(
    val label: String,
    val insertText: String,
    val description: String = ""
)

/**
 * Pure-JVM layout definitions and cursor-safe text editing primitives for SmartCast's
 * built-in Arabic, Harakat, and Tajweed keypad.
 */
object ArabicKeypadLayout {

    private const val DOTTED_CIRCLE = "\u25CC"
    private const val FOCUS_MARKER = "**"
    private const val FOCUS_EMPTY_PLACEHOLDER = "****"

    val harakatStrip: List<KeypadKey> = listOf(
        KeypadKey(label = "$DOTTED_CIRCLE\u064E", insertText = "\u064E", description = "Fatha"),
        KeypadKey(label = "$DOTTED_CIRCLE\u0650", insertText = "\u0650", description = "Kasra"),
        KeypadKey(label = "$DOTTED_CIRCLE\u064F", insertText = "\u064F", description = "Damma"),
        KeypadKey(label = "$DOTTED_CIRCLE\u064B", insertText = "\u064B", description = "Fathatan"),
        KeypadKey(label = "$DOTTED_CIRCLE\u064D", insertText = "\u064D", description = "Kasratan"),
        KeypadKey(label = "$DOTTED_CIRCLE\u064C", insertText = "\u064C", description = "Dammatan"),
        KeypadKey(label = "$DOTTED_CIRCLE\u0651", insertText = "\u0651", description = "Shadda"),
        KeypadKey(label = "$DOTTED_CIRCLE\u0652", insertText = "\u0652", description = "Sukun"),
        KeypadKey(label = "$DOTTED_CIRCLE\u06E1", insertText = "\u06E1", description = "Quranic Open Sukun"),
        KeypadKey(label = "$DOTTED_CIRCLE\u0670", insertText = "\u0670", description = "Small Alif"),
        KeypadKey(label = "$DOTTED_CIRCLE\u0653", insertText = "\u0653", description = "Maddah"),
        KeypadKey(label = "\u0640", insertText = "\u0640", description = "Tatweel")
    )

    val tajweedPresets: List<KeypadKey> = listOf(
        KeypadKey(label = "ن\u06E1", insertText = "ن\u06E1", description = "Noon + Quranic sukun"),
        KeypadKey(label = "ب\u064B ب\u064D ب\u064C", insertText = "ب\u064B ب\u064D ب\u064C", description = "Tanween"),
        KeypadKey(label = "م\u0651", insertText = "م\u0651", description = "Meem Mushaddadah"),
        KeypadKey(label = "ا\u0670", insertText = "ا\u0670", description = "Alif Khanjariyyah")
    )

    val letterRows: List<List<KeypadKey>> = listOf(
        listOf(
            key("ض", "Dad"),
            key("ص", "Sad"),
            key("ث", "Tha"),
            key("ق", "Qaf"),
            key("ف", "Fa"),
            key("غ", "Ghain"),
            key("ع", "Ain"),
            key("ه", "Ha"),
            key("خ", "Kha"),
            key("ح", "Haa"),
            key("ج", "Jeem"),
            key("د", "Dal"),
            key("ذ", "Dhal")
        ),
        listOf(
            key("ش", "Sheen"),
            key("س", "Seen"),
            key("ي", "Ya"),
            key("ب", "Ba"),
            key("ل", "Lam"),
            key("ا", "Alif"),
            key("ت", "Ta"),
            key("ن", "Noon"),
            key("م", "Meem"),
            key("ك", "Kaf"),
            key("ط", "Tah"),
            key("ة", "Ta Marbuta")
        ),
        listOf(
            key("ئ", "Ya Hamza"),
            key("ء", "Hamza"),
            key("ؤ", "Waw Hamza"),
            key("ر", "Ra"),
            key("لا", "Lam Alif"),
            key("ى", "Alif Maksura"),
            key("و", "Waw"),
            key("ز", "Zay"),
            key("ظ", "Zah"),
            key("أ", "Alif Hamza Above"),
            key("إ", "Alif Hamza Below"),
            key("آ", "Alif Madda")
        )
    )

    /**
     * Inserts [insertion] at the normalized selection `[selStart, selEnd)`, replacing any selected
     * slice and placing the cursor immediately after the inserted string.
     */
    fun insertAtCursor(
        text: String,
        selStart: Int,
        selEnd: Int,
        insertion: String
    ): KeypadEditResult {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        val nextText = text.substring(0, start) + insertion + text.substring(end)
        val nextCursor = start + insertion.length
        return KeypadEditResult(
            text = nextText,
            selectionStart = nextCursor,
            selectionEnd = nextCursor
        )
    }

    /**
     * Deletes the selected range if `selStart != selEnd`; otherwise deletes a single Unicode code
     * point / combining harakah immediately before the cursor without splitting UTF-16 surrogates.
     */
    fun backspaceAtCursor(
        text: String,
        selStart: Int,
        selEnd: Int
    ): KeypadEditResult {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        if (start != end) {
            return KeypadEditResult(
                text = text.removeRange(start, end),
                selectionStart = start,
                selectionEnd = start
            )
        }
        if (start == 0) {
            return KeypadEditResult(text = text, selectionStart = 0, selectionEnd = 0)
        }
        val codePoint = Character.codePointBefore(text, start)
        val deleteStart = (start - Character.charCount(codePoint)).coerceAtLeast(0)
        return KeypadEditResult(
            text = text.removeRange(deleteStart, start),
            selectionStart = deleteStart,
            selectionEnd = deleteStart
        )
    }

    /**
     * Toggles `**...**` Focus-Part emphasis around the selection:
     * - If the selection is empty, inserts `****` and centers the cursor at `selStart + 2`.
     * - If the selection is already wrapped (with markers either included or surrounding it), unwraps it.
     * - Otherwise wraps the selected text with `**...**` and keeps the inner text selected.
     */
    fun wrapSelectionWithFocus(
        text: String,
        selStart: Int,
        selEnd: Int
    ): KeypadEditResult {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        if (start == end) {
            val nextText = text.substring(0, start) + FOCUS_EMPTY_PLACEHOLDER + text.substring(start)
            val cursor = start + FOCUS_MARKER.length
            return KeypadEditResult(text = nextText, selectionStart = cursor, selectionEnd = cursor)
        }

        val selected = text.substring(start, end)
        if (selected.startsWith(FOCUS_MARKER) &&
            selected.endsWith(FOCUS_MARKER) &&
            selected.length >= FOCUS_MARKER.length * 2
        ) {
            val inner = selected.substring(FOCUS_MARKER.length, selected.length - FOCUS_MARKER.length)
            if (!inner.contains(FOCUS_MARKER)) {
                val nextText = text.substring(0, start) + inner + text.substring(end)
                return KeypadEditResult(
                    text = nextText,
                    selectionStart = start,
                    selectionEnd = start + inner.length
                )
            }
        }

        if (start >= FOCUS_MARKER.length &&
            end + FOCUS_MARKER.length <= text.length &&
            text.substring(start - FOCUS_MARKER.length, start) == FOCUS_MARKER &&
            text.substring(end, end + FOCUS_MARKER.length) == FOCUS_MARKER &&
            !selected.contains(FOCUS_MARKER)
        ) {
            val nextText = text.substring(0, start - FOCUS_MARKER.length) +
                selected +
                text.substring(end + FOCUS_MARKER.length)
            val nextStart = start - FOCUS_MARKER.length
            return KeypadEditResult(
                text = nextText,
                selectionStart = nextStart,
                selectionEnd = nextStart + selected.length
            )
        }

        val nextText = text.substring(0, start) + FOCUS_MARKER + selected + FOCUS_MARKER + text.substring(end)
        val nextStart = start + FOCUS_MARKER.length
        return KeypadEditResult(
            text = nextText,
            selectionStart = nextStart,
            selectionEnd = nextStart + selected.length
        )
    }

    private fun key(glyph: String, description: String): KeypadKey =
        KeypadKey(label = glyph, insertText = glyph, description = description)
}
