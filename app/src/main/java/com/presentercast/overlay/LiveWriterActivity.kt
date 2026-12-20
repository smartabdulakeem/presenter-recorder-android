package com.presentercast.overlay

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.presentercast.PresenterCastApp
import com.presentercast.security.ProEntitlements
import com.presentercast.security.ProLicenseManager
import com.presentercast.settings.ArabicFontStyle
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CardTheme
import com.presentercast.text.ArabicKeypadLayout
import com.presentercast.text.ArabicKeypadView
import com.presentercast.text.ArabicTypography
import com.presentercast.text.KeypadEditResult
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Translucent bottom-sheet Activity for entering or editing live multilingual callouts mid-recording.
 *
 * Runs in an isolated empty-affinity task (`android:taskAffinity=""` + `FLAG_ACTIVITY_MULTIPLE_TASK`)
 * so closing it returns straight to the app being recorded without pulling `MainActivity` forward.
 * Includes inline Animation, Theme, Loop, and Pin (Stay) controls plus the built-in Arabic+Harakat keypad.
 */
class LiveWriterActivity : ComponentActivity() {

    private lateinit var inputField: EditText
    private lateinit var saveToDeckCheck: CheckBox
    private lateinit var keyboardModeBtn: TextView
    private lateinit var focusWrapBtn: TextView
    private lateinit var loopToggleBtn: TextView
    private lateinit var pinToggleBtn: TextView
    private lateinit var arabicKeypadView: ArabicKeypadView

    private val animChips = LinkedHashMap<CalloutAnimation, TextView>()
    private val themeChips = LinkedHashMap<CardTheme, TextView>()

    private var notifiedService = false
    private var targetDeckId: String? = null
    private var isArabicKeypadVisible = false
    private var currentArabicFontStyle: ArabicFontStyle = ArabicFontStyle.AMIRI_QURAN
    private var currentEntitlements: ProEntitlements = ProLicenseManager.resolveEntitlements(
        com.presentercast.settings.AppSettings()
    )
    private var lastAppliedFontStyle: ArabicFontStyle? = null
    private var lastAppliedArabicState: Boolean? = null

    private var selectedAnimation: CalloutAnimation = CalloutAnimation.POP
    private var selectedTheme: CardTheme = CardTheme.DARK_GLASS
    private var selectedLoop: Boolean = false
    private var selectedPinned: Boolean = false
    private var userPickedStyleOverrides: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableTransitionAnimation(isOpen = true)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        } else {
            @Suppress("DEPRECATION")
            window.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
        }

        val autoPauseWhileTyping = intent.getBooleanExtra(EXTRA_AUTO_PAUSE_WHILE_TYPING, true)
        val passedDeckId = intent.getStringExtra(EXTRA_CURRENT_DECK_ID)?.takeIf { it.isNotBlank() }
        val passedDeckTitle = intent.getStringExtra(EXTRA_CURRENT_DECK_TITLE)?.takeIf { it.isNotBlank() }
        val initialText = intent.getStringExtra(EXTRA_INITIAL_TEXT).orEmpty()
        val initialAnimName = intent.getStringExtra(EXTRA_INITIAL_ANIMATION)
        val initialThemeName = intent.getStringExtra(EXTRA_INITIAL_THEME)
        val hasExplicitInitialStyle = initialAnimName != null || initialThemeName != null
        if (hasExplicitInitialStyle) {
            userPickedStyleOverrides = true
            initialAnimName?.let { name ->
                selectedAnimation = runCatching { CalloutAnimation.valueOf(name) }.getOrDefault(CalloutAnimation.POP)
            }
            initialThemeName?.let { name ->
                selectedTheme = runCatching { CardTheme.valueOf(name) }.getOrDefault(CardTheme.DARK_GLASS)
            }
            selectedLoop = intent.getBooleanExtra(EXTRA_INITIAL_LOOP, false)
            selectedPinned = intent.getBooleanExtra(EXTRA_INITIAL_PINNED, false)
        }
        targetDeckId = passedDeckId ?: PresenterOverlayService.QUICK_NOTES_DECK_ID

        val root = FrameLayout(this).apply {
            setBackgroundColor(if (autoPauseWhileTyping) 0x66000000 else Color.TRANSPARENT)
            setOnClickListener { cancelAndFinish() }
        }

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(16), dpToPx(14), dpToPx(16), dpToPx(16))
            elevation = dpToPx(12).toFloat()
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    dpToPxF(22f), dpToPxF(22f),
                    dpToPxF(22f), dpToPxF(22f),
                    0f, 0f,
                    0f, 0f
                )
                setColor(0xF50F172A.toInt())
                setStroke(dpToPx(1), 0x33FFFFFF)
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = when {
                initialText.isNotBlank() -> "Edit Pop-Up Callout"
                autoPauseWhileTyping -> "Live Callout (Paused)"
                else -> "Live Callout (Live-Type)"
            }
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val cancelBtn = TextView(this).apply {
            text = "Cancel"
            setTextColor(0xFF94A3B8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(10), dpToPx(6), dpToPx(4), dpToPx(6))
            setOnClickListener { cancelAndFinish() }
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(cancelBtn)
        sheet.addView(header, matchWrapWithBottomMargin(dpToPx(8)))

        inputField = EditText(this).apply {
            hint = "Type callout in any language…"
            setHintTextColor(0xFF64748B.toInt())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            includeFontPadding = true
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
            textAlignment = View.TEXT_ALIGNMENT_TEXT_START
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
            setHorizontallyScrolling(false)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dpToPx(14), dpToPx(11), dpToPx(14), dpToPx(11))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(14f)
                setColor(0xFF1E293B.toInt())
                setStroke(dpToPx(1), 0x4438BDF8)
            }
            if (initialText.isNotBlank()) {
                setText(initialText)
                setSelection(initialText.length)
            }
            setOnClickListener {
                if (isArabicKeypadVisible) {
                    hideKeyboard()
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    applyInputTypography(force = false)
                }
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submitAndPop()
                    true
                } else {
                    false
                }
            }
        }
        sheet.addView(inputField, matchWrapWithBottomMargin(dpToPx(8)))

        // Quick Style Strip: Animation Picker
        val animScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val animRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val animLabels = listOf(
            CalloutAnimation.POP to "✨ Pop",
            CalloutAnimation.TYPEWRITER to "⌨ Type",
            CalloutAnimation.WORD_SPOTLIGHT to "🔦 Spot",
            CalloutAnimation.PULSE_LOOP to "💓 Pulse",
            CalloutAnimation.FLOAT_BOUNCE to "🎈 Float",
            CalloutAnimation.KINETIC_DROP to "⬇ Drop",
            CalloutAnimation.FOCUS_PART to "⭐ Focus"
        )
        animLabels.forEachIndexed { idx, (anim, label) ->
            val chip = createMiniChip(label) {
                userPickedStyleOverrides = true
                selectedAnimation = anim
                if (anim == CalloutAnimation.PULSE_LOOP || anim == CalloutAnimation.FLOAT_BOUNCE) {
                    selectedLoop = true
                }
                refreshStyleChips()
            }
            animChips[anim] = chip
            animRow.addView(chip, wrapEndMargin(if (idx == animLabels.lastIndex) 0 else dpToPx(6)))
        }
        animScroll.addView(animRow)
        sheet.addView(animScroll, matchWrapWithBottomMargin(dpToPx(6)))

        // Quick Theme + Loop + Pin Strip
        val themeScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val themeLabels = listOf(
            CardTheme.DARK_GLASS to "🌑 Dark",
            CardTheme.LIGHT_CARD to "☀ Light",
            CardTheme.ACCENT_PILL to "🔵 Blue",
            CardTheme.TAJWEED_GOLD to "🕌 Gold"
        )
        themeLabels.forEach { (theme, label) ->
            val chip = createMiniChip(label) {
                userPickedStyleOverrides = true
                selectedTheme = theme
                refreshStyleChips()
            }
            themeChips[theme] = chip
            themeRow.addView(chip, wrapEndMargin(dpToPx(6)))
        }
        loopToggleBtn = createMiniChip("↻ Loop") {
            userPickedStyleOverrides = true
            selectedLoop = !selectedLoop
            refreshStyleChips()
        }
        pinToggleBtn = createMiniChip("📌 Stay") {
            userPickedStyleOverrides = true
            selectedPinned = !selectedPinned
            refreshStyleChips()
        }
        themeRow.addView(loopToggleBtn, wrapEndMargin(dpToPx(6)))
        themeRow.addView(pinToggleBtn, wrapEndMargin(0))
        themeScroll.addView(themeRow)
        sheet.addView(themeScroll, matchWrapWithBottomMargin(dpToPx(8)))

        val toolbarRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        keyboardModeBtn = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(12), dpToPx(7), dpToPx(12), dpToPx(7))
            setOnClickListener {
                if (isArabicKeypadVisible) {
                    switchToEnglishKeyboard()
                } else {
                    switchToArabicKeypad()
                }
            }
        }
        focusWrapBtn = TextView(this).apply {
            text = "★ Focus"
            gravity = Gravity.CENTER
            setTextColor(0xFFFDE68A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(12), dpToPx(7), dpToPx(12), dpToPx(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(10f)
                setColor(0x33D4AF37)
                setStroke(dpToPx(1), 0xFFD4AF37.toInt())
            }
            setOnClickListener { applyFocusWrap() }
        }
        toolbarRow.addView(keyboardModeBtn, wrapEndMargin(dpToPx(8)))
        toolbarRow.addView(focusWrapBtn, wrapEndMargin(0))
        sheet.addView(toolbarRow, matchWrapWithBottomMargin(dpToPx(8)))

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        saveToDeckCheck = CheckBox(this).apply {
            text = if (passedDeckTitle != null) {
                "Also save to \"$passedDeckTitle\""
            } else {
                "Also save to current deck"
            }
            setTextColor(0xFFE2E8F0.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isChecked = false
        }

        val popButton = TextView(this).apply {
            text = if (initialText.isNotBlank()) "Update!" else "Pop!"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(22), dpToPx(10), dpToPx(22), dpToPx(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(12f)
                setColor(0xFF2563EB.toInt())
            }
            setOnClickListener { submitAndPop() }
        }

        footer.addView(
            saveToDeckCheck,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpToPx(10)
            }
        )
        footer.addView(popButton)
        sheet.addView(footer, matchWrapWithBottomMargin(dpToPx(8)))

        arabicKeypadView = ArabicKeypadView(this).apply {
            visibility = View.GONE
            onInsertText = { insertion ->
                val current = inputField.text?.toString().orEmpty()
                val res = ArabicKeypadLayout.insertAtCursor(
                    text = current,
                    selStart = inputField.selectionStart.coerceAtLeast(0),
                    selEnd = inputField.selectionEnd.coerceAtLeast(0),
                    insertion = insertion
                )
                applyKeypadEdit(res)
            }
            onBackspace = {
                val current = inputField.text?.toString().orEmpty()
                val res = ArabicKeypadLayout.backspaceAtCursor(
                    text = current,
                    selStart = inputField.selectionStart.coerceAtLeast(0),
                    selEnd = inputField.selectionEnd.coerceAtLeast(0)
                )
                applyKeypadEdit(res)
            }
            onToggleFocusWrap = { applyFocusWrap() }
            onSwitchToEnglishKeyboard = { switchToEnglishKeyboard() }
        }
        sheet.addView(arabicKeypadView, matchWrapWithBottomMargin(0))

        updateKeyboardModeToggleStyle()
        refreshStyleChips()

        val sheetScroller = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = false
            addView(
                sheet,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        root.addView(
            sheetScroller,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM
            }
        )

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val imeAndBars = insets.getInsets(
                WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.systemBars()
            )
            view.setPadding(imeAndBars.left, imeAndBars.top, imeAndBars.right, imeAndBars.bottom)
            insets
        }

        setContentView(root)
        observeSettings()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    cancelAndFinish()
                }
            }
        )

        inputField.post {
            showEnglishKeyboard()
        }
    }

    private fun observeSettings() {
        val settingsRepo = (applicationContext as? PresenterCastApp)?.container?.settingsRepository ?: return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                settingsRepo.settings.collect { settings ->
                    currentArabicFontStyle = settings.arabicFontStyle
                    currentEntitlements = ProLicenseManager.resolveEntitlements(settings)
                    if (!userPickedStyleOverrides) {
                        selectedAnimation = if (currentEntitlements.canUseAdvancedTextAnimations) {
                            settings.defaultCalloutAnimation
                        } else {
                            CalloutAnimation.POP
                        }
                        selectedTheme = if (
                            settings.defaultCardTheme == CardTheme.TAJWEED_GOLD &&
                            !currentEntitlements.canUseTajweedGoldTheme
                        ) {
                            CardTheme.DARK_GLASS
                        } else {
                            settings.defaultCardTheme
                        }
                        selectedLoop = settings.calloutLoopAnimation &&
                            currentEntitlements.canUseAdvancedTextAnimations
                        selectedPinned = settings.calloutManualDismiss
                    }
                    arabicKeypadView.setFontStyle(currentArabicFontStyle)
                    applyInputTypography(force = false)
                    refreshStyleChips()
                }
            }
        }
    }

    private fun refreshStyleChips() {
        for ((anim, chip) in animChips) {
            val active = anim == selectedAnimation
            val locked = anim != CalloutAnimation.POP && !currentEntitlements.canUseAdvancedTextAnimations
            chip.background = miniChipBg(
                fillColor = when {
                    active -> 0xFF2563EB.toInt()
                    locked -> 0x1A78350F
                    else -> 0x22FFFFFF
                },
                strokeColor = if (active) 0xFF93C5FD.toInt() else 0x26FFFFFF
            )
            chip.setTextColor(
                when {
                    active -> Color.WHITE
                    locked -> 0xFFFCD34D.toInt()
                    else -> 0xFFCBD5E1.toInt()
                }
            )
        }
        for ((theme, chip) in themeChips) {
            val active = theme == selectedTheme
            val locked = theme == CardTheme.TAJWEED_GOLD && !currentEntitlements.canUseTajweedGoldTheme
            chip.background = miniChipBg(
                fillColor = when {
                    active -> 0xFF0284C7.toInt()
                    locked -> 0x1A78350F
                    else -> 0x22FFFFFF
                },
                strokeColor = if (active) 0xFF7DD3FC.toInt() else 0x26FFFFFF
            )
            chip.setTextColor(if (active) Color.WHITE else 0xFFCBD5E1.toInt())
        }
        loopToggleBtn.background = miniChipBg(
            fillColor = if (selectedLoop) 0xFF059669.toInt() else 0x22FFFFFF,
            strokeColor = if (selectedLoop) 0xFF6EE7B7.toInt() else 0x26FFFFFF
        )
        loopToggleBtn.setTextColor(if (selectedLoop) Color.WHITE else 0xFFCBD5E1.toInt())

        pinToggleBtn.background = miniChipBg(
            fillColor = if (selectedPinned) 0xFFD97706.toInt() else 0x22FFFFFF,
            strokeColor = if (selectedPinned) 0xFFFCD34D.toInt() else 0x26FFFFFF
        )
        pinToggleBtn.setTextColor(if (selectedPinned) Color.WHITE else 0xFFCBD5E1.toInt())
    }

    private fun applyInputTypography(force: Boolean) {
        val text = inputField.text?.toString().orEmpty()
        val useArabicFont = isArabicKeypadVisible ||
            ArabicTypography.containsArabic(text) ||
            ArabicTypography.containsHarakat(text)
        if (!force && useArabicFont == lastAppliedArabicState && currentArabicFontStyle == lastAppliedFontStyle) {
            return
        }
        lastAppliedArabicState = useArabicFont
        lastAppliedFontStyle = currentArabicFontStyle
        if (useArabicFont) {
            inputField.typeface = ArabicTypography.resolveTypeface(
                context = this,
                style = currentArabicFontStyle,
                bold = false
            )
            val mult = ArabicTypography.recommendedLineHeightMultiplier(text.ifEmpty { "ب" })
            inputField.setLineSpacing(0f, mult)
        } else {
            inputField.typeface = Typeface.DEFAULT
            inputField.setLineSpacing(0f, 1.15f)
        }
    }

    private fun switchToArabicKeypad() {
        isArabicKeypadVisible = true
        inputField.showSoftInputOnFocus = false
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        hideKeyboard()
        arabicKeypadView.visibility = View.VISIBLE
        updateKeyboardModeToggleStyle()
        applyInputTypography(force = true)
        inputField.requestFocus()
    }

    private fun switchToEnglishKeyboard() {
        isArabicKeypadVisible = false
        arabicKeypadView.visibility = View.GONE
        inputField.showSoftInputOnFocus = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        } else {
            @Suppress("DEPRECATION")
            window.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
        }
        updateKeyboardModeToggleStyle()
        applyInputTypography(force = true)
        showEnglishKeyboard()
    }

    private fun showEnglishKeyboard() {
        inputField.post {
            if (!isArabicKeypadVisible && !isFinishing) {
                inputField.requestFocus()
                WindowInsetsControllerCompat(window, inputField).show(WindowInsetsCompat.Type.ime())
                val imm = getSystemService(InputMethodManager::class.java)
                imm?.showSoftInput(inputField, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun updateKeyboardModeToggleStyle() {
        if (isArabicKeypadVisible) {
            keyboardModeBtn.text = "EN ⌨"
            keyboardModeBtn.setTextColor(Color.WHITE)
            keyboardModeBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(10f)
                setColor(0xFF1D4ED8.toInt())
                setStroke(dpToPx(1), 0x8838BDF8.toInt())
            }
        } else {
            keyboardModeBtn.text = "عربي · Harakat"
            keyboardModeBtn.setTextColor(0xFFE0F2FE.toInt())
            keyboardModeBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(10f)
                setColor(0xFF1E3A5F.toInt())
                setStroke(dpToPx(1), 0x5538BDF8)
            }
        }
    }

    private fun applyFocusWrap() {
        val current = inputField.text?.toString().orEmpty()
        val result = ArabicKeypadLayout.wrapSelectionWithFocus(
            text = current,
            selStart = inputField.selectionStart.coerceAtLeast(0),
            selEnd = inputField.selectionEnd.coerceAtLeast(0)
        )
        applyKeypadEdit(result)
    }

    private fun applyKeypadEdit(result: KeypadEditResult) {
        val editable = inputField.text
        if (editable != null) {
            editable.replace(0, editable.length, result.text)
        } else {
            inputField.setText(result.text)
        }
        val safeStart = result.selectionStart.coerceIn(0, result.text.length)
        val safeEnd = result.selectionEnd.coerceIn(0, result.text.length)
        inputField.setSelection(safeStart, safeEnd)
        inputField.requestFocus()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isFinishing && !notifiedService) {
            cancelAndFinish()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isFinishing) {
            cancelAndFinish()
        }
    }

    override fun onDestroy() {
        if (isFinishing && !notifiedService) {
            notifiedService = true
            dispatchToOverlayService(PresenterOverlayService.liveWriterClosedIntent(this))
        }
        super.onDestroy()
    }

    private fun submitAndPop() {
        val text = inputField.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            inputField.error = "Enter callout text"
            return
        }
        hideKeyboard()
        notifiedService = true
        val saveDeckId = if (saveToDeckCheck.isChecked) targetDeckId else null
        dispatchToOverlayService(
            PresenterOverlayService.popLiveCalloutIntent(
                context = this,
                text = text,
                saveToDeckId = saveDeckId,
                animation = selectedAnimation,
                theme = selectedTheme,
                loopAnimation = selectedLoop,
                pinned = selectedPinned
            )
        )
        finishWithoutAnimation()
    }

    private fun cancelAndFinish() {
        hideKeyboard()
        if (!notifiedService) {
            notifiedService = true
            dispatchToOverlayService(PresenterOverlayService.liveWriterClosedIntent(this))
        }
        finishWithoutAnimation()
    }

    private fun dispatchToOverlayService(intent: Intent) {
        if (PresenterOverlayService.isRunning.value) {
            runCatching { startService(intent) }
        }
    }

    private fun hideKeyboard() {
        WindowInsetsControllerCompat(window, inputField).hide(WindowInsetsCompat.Type.ime())
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(inputField.windowToken, 0)
    }

    private fun finishWithoutAnimation() {
        finishAndRemoveTask()
        disableTransitionAnimation(isOpen = false)
    }

    private fun disableTransitionAnimation(isOpen: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (isOpen) OVERRIDE_TRANSITION_OPEN else OVERRIDE_TRANSITION_CLOSE
            overrideActivityTransition(type, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun createMiniChip(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(0xFFCBD5E1.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dpToPx(10), dpToPx(6), dpToPx(10), dpToPx(6))
        background = miniChipBg(0x22FFFFFF, 0x26FFFFFF)
        setOnClickListener { onClick() }
    }

    private fun miniChipBg(fillColor: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(999f)
            setColor(fillColor)
            setStroke(dpToPx(1), strokeColor)
        }

    private fun wrapEndMargin(endMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = endMargin
        }

    private fun matchWrapWithBottomMargin(bottomMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            this.bottomMargin = bottomMargin
        }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).roundToInt()

    private fun dpToPxF(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)

    companion object {
        private const val EXTRA_CURRENT_DECK_ID = "extra_current_deck_id"
        private const val EXTRA_CURRENT_DECK_TITLE = "extra_current_deck_title"
        private const val EXTRA_AUTO_PAUSE_WHILE_TYPING = "extra_auto_pause_while_typing"
        private const val EXTRA_INITIAL_TEXT = "extra_initial_text"
        private const val EXTRA_INITIAL_ANIMATION = "extra_initial_animation"
        private const val EXTRA_INITIAL_THEME = "extra_initial_theme"
        private const val EXTRA_INITIAL_LOOP = "extra_initial_loop"
        private const val EXTRA_INITIAL_PINNED = "extra_initial_pinned"

        fun createIntent(
            context: Context,
            currentDeckId: String? = null,
            currentDeckTitle: String? = null,
            autoPauseWhileTyping: Boolean = true,
            initialText: String? = null,
            initialAnimation: CalloutAnimation? = null,
            initialTheme: CardTheme? = null,
            initialLoop: Boolean = false,
            initialPinned: Boolean = false
        ): Intent = Intent(context, LiveWriterActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
            putExtra(EXTRA_CURRENT_DECK_ID, currentDeckId)
            putExtra(EXTRA_CURRENT_DECK_TITLE, currentDeckTitle)
            putExtra(EXTRA_AUTO_PAUSE_WHILE_TYPING, autoPauseWhileTyping)
            if (initialText != null) putExtra(EXTRA_INITIAL_TEXT, initialText)
            if (initialAnimation != null) putExtra(EXTRA_INITIAL_ANIMATION, initialAnimation.name)
            if (initialTheme != null) putExtra(EXTRA_INITIAL_THEME, initialTheme.name)
            putExtra(EXTRA_INITIAL_LOOP, initialLoop)
            putExtra(EXTRA_INITIAL_PINNED, initialPinned)
        }
    }
}
