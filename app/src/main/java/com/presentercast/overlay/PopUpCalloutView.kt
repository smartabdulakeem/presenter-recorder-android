package com.presentercast.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextDirectionHeuristics
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.presentercast.decks.CalloutCard
import com.presentercast.security.ProEntitlements
import com.presentercast.security.ProLicenseManager
import com.presentercast.settings.AppSettings
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CardTheme
import com.presentercast.text.ArabicTypography
import com.presentercast.text.CalloutTextAnimator
import com.presentercast.text.ParsedCalloutText
import kotlin.math.roundToInt

/**
 * Small `WRAP_CONTENT` 60fps animated multilingual callout card rendered in Window 3.
 *
 * Uses a single native Android [TextView] with `TextDirectionHeuristics.FIRSTSTRONG_LTR`,
 * bundled SIL OFL Arabic/Quranic fonts via [ArabicTypography], and [Spannable] glow/spotlight/
 * word-boundary typewriter spans from [CalloutTextAnimator] so RTL/BiDi scripts and connected
 * Arabic cursive ligatures + tall harakat never clip or break mid-word.
 */
class PopUpCalloutView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onDismissed: (() -> Unit)? = null

    private val cardContainer: LinearLayout
    private val headerRow: LinearLayout
    private val badgeView: TextView
    private val dismissHintView: TextView
    private val bodyTextView: TextView

    private var scaleXAnim: SpringAnimation? = null
    private var scaleYAnim: SpringAnimation? = null
    private var translationYAnim: SpringAnimation? = null
    private val runningAnimators = mutableListOf<ValueAnimator>()
    private val activeFocusSpans = mutableListOf<Any>()

    private var dismissPending = false
    private var manualDismissActive = false
    private var kineticLoopActive = false

    private val autoDismissRunnable = Runnable {
        animateOutAndNotify()
    }

    private val repeatKineticRunnable = object : Runnable {
        override fun run() {
            if (!kineticLoopActive || dismissPending) return
            triggerKineticDropOnce()
            postDelayed(this, KINETIC_REPEAT_INTERVAL_MS)
        }
    }

    init {
        val outerPadH = dpToPx(22)
        val outerPadTop = dpToPx(26)
        val outerPadBottom = dpToPx(18)
        setPadding(outerPadH, outerPadTop, outerPadH, outerPadBottom)
        clipToPadding = false
        clipChildren = false

        cardContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padH = dpToPx(18)
            val padV = dpToPx(14)
            setPadding(padH, padV, padH, padV)
            elevation = dpToPx(10).toFloat()
            minimumWidth = dpToPx(180)
            clipToPadding = false
            clipChildren = false
        }

        headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        badgeView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(8), dpToPx(3), dpToPx(8), dpToPx(3))
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
            textAlignment = View.TEXT_ALIGNMENT_TEXT_START
            visibility = View.GONE
        }

        dismissHintView = TextView(context).apply {
            text = "Tap to close"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dpToPx(8), 0, 0, 0)
            visibility = View.GONE
        }

        headerRow.addView(
            badgeView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val spacer = View(context)
        headerRow.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        headerRow.addView(
            dismissHintView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        bodyTextView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.20f)
            includeFontPadding = true
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
            textAlignment = View.TEXT_ALIGNMENT_TEXT_START
            maxWidth = computeMaxCardWidthPx()
        }

        cardContainer.addView(
            headerRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(6)
            }
        )
        cardContainer.addView(
            bodyTextView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        addView(
            cardContainer,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        )

        cardContainer.setOnClickListener {
            if (manualDismissActive) {
                animateOutAndNotify()
            }
        }
    }

    fun showCard(
        card: CalloutCard,
        settings: AppSettings,
        entitlements: ProEntitlements = ProLicenseManager.resolveEntitlements(settings)
    ) {
        removeCallbacks(autoDismissRunnable)
        cancelAnimations()
        resetCardTransform()
        dismissPending = false

        val clampedSettings = settings.clamped()
        val parsed = CalloutTextAnimator.parseFocusSpans(card.text.trim())
        val displayText = parsed.displayText
        val isRtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(displayText, 0, displayText.length)
        val hasArabicOrHarakat = parsed.isArabic || ArabicTypography.containsHarakat(displayText)

        val effectiveTheme = CalloutTextAnimator.resolveEffectiveTheme(
            card = card,
            settings = clampedSettings,
            proUnlocked = entitlements.canUseTajweedGoldTheme
        )
        val effectiveAnimation = CalloutTextAnimator.resolveEffectiveAnimation(
            card = card,
            settings = clampedSettings,
            proUnlocked = entitlements.canUseAdvancedTextAnimations
        )
        val effectiveLoop = (card.loopAnimation || clampedSettings.calloutLoopAnimation) &&
            entitlements.canUseAdvancedTextAnimations

        manualDismissActive = clampedSettings.calloutManualDismiss

        val palette = resolvePalette(effectiveTheme)
        applyThemePalette(palette)
        applyTypographyAndPadding(parsed, displayText, hasArabicOrHarakat, clampedSettings)

        bodyTextView.textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        bodyTextView.textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        bodyTextView.maxWidth = computeMaxCardWidthPx()
        cardContainer.layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        val badgeText = card.badge?.trim().orEmpty()
        if (badgeText.isNotEmpty()) {
            badgeView.text = badgeText
            badgeView.visibility = View.VISIBLE
        } else {
            badgeView.visibility = View.GONE
        }

        dismissHintView.visibility = if (manualDismissActive) View.VISIBLE else View.GONE
        headerRow.visibility = if (badgeView.visibility == View.VISIBLE || manualDismissActive) {
            View.VISIBLE
        } else {
            View.GONE
        }

        cardContainer.isClickable = manualDismissActive

        startCalloutAnimation(
            animation = effectiveAnimation,
            loopAnimation = effectiveLoop,
            parsed = parsed,
            theme = effectiveTheme
        )

        if (!manualDismissActive) {
            val holdSec = card.clampedHoldSeconds() ?: clampedSettings.calloutHoldSeconds
            val holdMs = (holdSec * 1000f).roundToInt().toLong().coerceIn(1_000L, 60_000L)
            postDelayed(autoDismissRunnable, holdMs)
        }
    }

    fun dismissImmediate() {
        removeCallbacks(autoDismissRunnable)
        cancelAnimations()
        dismissPending = false
    }

    override fun onDetachedFromWindow() {
        dismissImmediate()
        super.onDetachedFromWindow()
    }

    private fun animateOutAndNotify() {
        if (dismissPending) return
        dismissPending = true
        removeCallbacks(autoDismissRunnable)
        cancelAnimations()

        cardContainer.animate()
            .alpha(0f)
            .scaleX(0.9f)
            .scaleY(0.9f)
            .setDuration(180L)
            .withEndAction {
                onDismissed?.invoke()
            }
            .start()
    }

    private fun applyTypographyAndPadding(
        parsed: ParsedCalloutText,
        displayText: String,
        hasArabicOrHarakat: Boolean,
        settings: AppSettings
    ) {
        if (parsed.isArabic) {
            bodyTextView.typeface = ArabicTypography.resolveTypeface(
                context = context,
                style = settings.arabicFontStyle,
                bold = true
            )
            bodyTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        } else {
            bodyTextView.typeface = Typeface.DEFAULT_BOLD
            bodyTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        }

        bodyTextView.setLineSpacing(0f, ArabicTypography.recommendedLineHeightMultiplier(displayText))

        if (hasArabicOrHarakat) {
            cardContainer.setPadding(dpToPx(20), dpToPx(18), dpToPx(20), dpToPx(18))
            bodyTextView.setPadding(0, dpToPx(6), 0, dpToPx(6))
        } else {
            cardContainer.setPadding(dpToPx(18), dpToPx(14), dpToPx(18), dpToPx(14))
            bodyTextView.setPadding(0, 0, 0, 0)
        }
    }

    private fun startCalloutAnimation(
        animation: CalloutAnimation,
        loopAnimation: Boolean,
        parsed: ParsedCalloutText,
        theme: CardTheme
    ) {
        when (animation) {
            CalloutAnimation.POP -> {
                bodyTextView.text = renderStaticWithFocusHint(parsed, theme)
                startEntrancePop(initialScale = 0.82f, alphaDurationMs = 160L)
            }

            CalloutAnimation.TYPEWRITER -> {
                startTypewriterAnimation(parsed, theme, loopAnimation)
            }

            CalloutAnimation.WORD_SPOTLIGHT -> {
                startWordSpotlightAnimation(parsed, loopAnimation)
            }

            CalloutAnimation.PULSE_LOOP -> {
                bodyTextView.text = renderStaticWithFocusHint(parsed, theme)
                startPulseLoopAnimation()
            }

            CalloutAnimation.FLOAT_BOUNCE -> {
                bodyTextView.text = renderStaticWithFocusHint(parsed, theme)
                startFloatBounceAnimation()
            }

            CalloutAnimation.KINETIC_DROP -> {
                bodyTextView.text = renderStaticWithFocusHint(parsed, theme)
                startKineticDropAnimation(loopAnimation)
            }

            CalloutAnimation.FOCUS_PART -> {
                startFocusPartAnimation(parsed, theme)
            }
        }
    }

    private fun startEntrancePop(initialScale: Float, alphaDurationMs: Long) {
        cardContainer.alpha = 0f
        cardContainer.scaleX = initialScale
        cardContainer.scaleY = initialScale

        cardContainer.animate()
            .alpha(1f)
            .setDuration(alphaDurationMs)
            .start()

        scaleXAnim = createSpring(DynamicAnimation.SCALE_X, 1f).apply { start() }
        scaleYAnim = createSpring(DynamicAnimation.SCALE_Y, 1f).apply { start() }
    }

    private fun startTypewriterAnimation(
        parsed: ParsedCalloutText,
        theme: CardTheme,
        loopAnimation: Boolean
    ) {
        startEntrancePop(initialScale = 0.92f, alphaDurationMs = 120L)
        val displayText = parsed.displayText
        if (displayText.isEmpty()) {
            bodyTextView.text = ""
            return
        }

        val revealDurationMs = if (parsed.isArabic) {
            (parsed.wordRanges.size.coerceAtLeast(1) * 360L).coerceIn(850L, 2_600L)
        } else {
            (displayText.length * 42L).coerceIn(750L, 2_600L)
        }
        val holdPauseMs = if (loopAnimation) 850L else 0L
        val totalCycleMs = revealDurationMs + holdPauseMs
        val focusFg = resolveFocusGoldColor(theme)

        var lastVisibleLen = -1
        fun renderVisible(visibleLen: Int) {
            if (visibleLen >= displayText.length) {
                bodyTextView.text = renderStaticWithFocusHint(parsed, theme)
                return
            }
            val spannable = SpannableString(displayText)
            for (range in parsed.focusRanges) {
                val start = range.first.coerceAtLeast(0)
                val end = (range.last + 1).coerceAtMost(visibleLen)
                if (end > start) {
                    spannable.setSpan(
                        ForegroundColorSpan(focusFg),
                        start,
                        end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
            if (visibleLen < displayText.length) {
                spannable.setSpan(
                    ForegroundColorSpan(Color.TRANSPARENT),
                    visibleLen.coerceAtLeast(0),
                    displayText.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            bodyTextView.text = spannable
        }

        val initialVisible = CalloutTextAnimator.computeTypewriterVisibleLength(parsed, 0f)
        lastVisibleLen = initialVisible
        renderVisible(initialVisible)

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = totalCycleMs
            interpolator = LinearInterpolator()
            repeatCount = if (loopAnimation) ValueAnimator.INFINITE else 0
            repeatMode = ValueAnimator.RESTART
            addUpdateListener { anim ->
                val cycleFraction = (anim.animatedValue as Float).coerceIn(0f, 1f)
                val revealProgress =
                    (cycleFraction * totalCycleMs.toFloat() / revealDurationMs.toFloat()).coerceIn(0f, 1f)
                val visibleLen = CalloutTextAnimator.computeTypewriterVisibleLength(parsed, revealProgress)
                if (visibleLen != lastVisibleLen) {
                    lastVisibleLen = visibleLen
                    renderVisible(visibleLen)
                }
            }
        }
        runningAnimators.add(animator)
        animator.start()
    }

    private fun startWordSpotlightAnimation(
        parsed: ParsedCalloutText,
        loopAnimation: Boolean
    ) {
        startEntrancePop(initialScale = 0.88f, alphaDurationMs = 140L)
        val displayText = parsed.displayText
        if (parsed.wordRanges.isEmpty()) {
            bodyTextView.text = displayText
            return
        }

        val wordCount = parsed.wordRanges.size
        val stepMs = 520L
        val totalCycleMs = (wordCount * stepMs).coerceAtLeast(stepMs)

        var lastIndex = -2
        fun renderWord(wordIndex: Int) {
            if (wordIndex !in parsed.wordRanges.indices) {
                bodyTextView.text = displayText
                return
            }
            val range = parsed.wordRanges[wordIndex]
            val spannable = SpannableString(displayText)
            spannable.setSpan(
                BackgroundColorSpan(SPOTLIGHT_PILL_BG),
                range.first,
                (range.last + 1).coerceAtMost(displayText.length),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            spannable.setSpan(
                ForegroundColorSpan(SPOTLIGHT_PILL_TEXT),
                range.first,
                (range.last + 1).coerceAtMost(displayText.length),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            bodyTextView.text = spannable
        }

        lastIndex = 0
        renderWord(0)

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = totalCycleMs
            interpolator = LinearInterpolator()
            repeatCount = if (loopAnimation) ValueAnimator.INFINITE else 0
            repeatMode = ValueAnimator.RESTART
            addUpdateListener { anim ->
                val fraction = (anim.animatedValue as Float).coerceIn(0f, 1f)
                val elapsedMs = (fraction * totalCycleMs.toFloat()).toLong()
                val wordIndex = CalloutTextAnimator.computeSpotlightWordIndex(
                    wordCount = wordCount,
                    elapsedMs = elapsedMs,
                    stepMs = stepMs,
                    loop = loopAnimation
                )
                if (wordIndex != lastIndex) {
                    lastIndex = wordIndex
                    renderWord(wordIndex)
                }
            }
        }
        runningAnimators.add(animator)
        animator.start()
    }

    private fun startPulseLoopAnimation() {
        cardContainer.alpha = 0f
        cardContainer.scaleX = 1.0f
        cardContainer.scaleY = 1.0f
        cardContainer.animate()
            .alpha(1f)
            .setDuration(160L)
            .start()

        val animator = ValueAnimator.ofFloat(1.0f, 1.055f).apply {
            duration = 700L
            interpolator = AccelerateDecelerateInterpolator()
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                val scale = anim.animatedValue as Float
                cardContainer.scaleX = scale
                cardContainer.scaleY = scale
            }
        }
        runningAnimators.add(animator)
        animator.start()
    }

    private fun startFloatBounceAnimation() {
        startEntrancePop(initialScale = 0.90f, alphaDurationMs = 160L)
        val amplitudePx = dpToPxF(6f)
        val animator = ValueAnimator.ofFloat(-amplitudePx, amplitudePx).apply {
            duration = 1_100L
            interpolator = AccelerateDecelerateInterpolator()
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                cardContainer.translationY = anim.animatedValue as Float
            }
        }
        runningAnimators.add(animator)
        animator.start()
    }

    private fun startKineticDropAnimation(loopAnimation: Boolean) {
        kineticLoopActive = loopAnimation
        triggerKineticDropOnce()
        if (loopAnimation) {
            postDelayed(repeatKineticRunnable, KINETIC_REPEAT_INTERVAL_MS)
        }
    }

    private fun triggerKineticDropOnce() {
        scaleXAnim?.cancel()
        scaleYAnim?.cancel()
        translationYAnim?.cancel()
        cardContainer.animate().setListener(null).cancel()

        cardContainer.alpha = 0f
        cardContainer.translationY = -dpToPxF(24f)
        cardContainer.scaleX = 1.12f
        cardContainer.scaleY = 1.12f

        cardContainer.animate()
            .alpha(1f)
            .setDuration(140L)
            .start()

        translationYAnim = createSpring(DynamicAnimation.TRANSLATION_Y, 0f).apply { start() }
        scaleXAnim = createSpring(DynamicAnimation.SCALE_X, 1f).apply { start() }
        scaleYAnim = createSpring(DynamicAnimation.SCALE_Y, 1f).apply { start() }
    }

    private fun startFocusPartAnimation(
        parsed: ParsedCalloutText,
        theme: CardTheme
    ) {
        startEntrancePop(initialScale = 0.86f, alphaDurationMs = 160L)
        val displayText = parsed.displayText
        if (displayText.isEmpty()) {
            bodyTextView.text = ""
            return
        }

        val targetRanges = parsed.focusRanges.ifEmpty { listOf(displayText.indices) }
        val shouldBounceCard = displayText.trim().length <= STANDALONE_BOUNCE_MAX_CHARS

        bodyTextView.setText(SpannableString(displayText), TextView.BufferType.SPANNABLE)
        val spannable = bodyTextView.text as? Spannable ?: return

        val goldFg = resolveFocusGoldColor(theme)
        val cyanFg = resolveFocusCyanColor(theme)
        val goldTint = resolveFocusGoldTint(theme)
        val cyanTint = resolveFocusCyanTint(theme)
        val bounceAmplitudePx = dpToPxF(4f)

        fun applyFocusFrame(intensity: Float) {
            activeFocusSpans.forEach { spannable.removeSpan(it) }
            activeFocusSpans.clear()

            val fgColor = ColorUtils.blendARGB(goldFg, cyanFg, intensity)
            val tintBase = ColorUtils.blendARGB(goldTint, cyanTint, intensity)
            val tintAlpha = (26 + (54 * intensity).roundToInt()).coerceIn(0, 255)
            val bgColor = ColorUtils.setAlphaComponent(tintBase, tintAlpha)

            for (range in targetRanges) {
                val start = range.first.coerceIn(0, spannable.length)
                val end = (range.last + 1).coerceIn(start, spannable.length)
                if (end > start) {
                    val bgSpan = BackgroundColorSpan(bgColor)
                    val fgSpan = ForegroundColorSpan(fgColor)
                    spannable.setSpan(bgSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    spannable.setSpan(fgSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    activeFocusSpans.add(bgSpan)
                    activeFocusSpans.add(fgSpan)
                }
            }
            bodyTextView.invalidate()

            if (shouldBounceCard) {
                cardContainer.translationY = -bounceAmplitudePx * intensity
            }
        }

        applyFocusFrame(0.35f)

        val periodMs = 1_100L
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = periodMs
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            addUpdateListener { anim ->
                val fraction = (anim.animatedValue as Float).coerceIn(0f, 1f)
                val elapsedMs = (fraction * periodMs.toFloat()).toLong()
                val intensity = CalloutTextAnimator.computeFocusHighlightIntensity(elapsedMs, periodMs)
                applyFocusFrame(intensity)
            }
        }
        runningAnimators.add(animator)
        animator.start()
    }

    private fun renderStaticWithFocusHint(
        parsed: ParsedCalloutText,
        theme: CardTheme
    ): CharSequence {
        val displayText = parsed.displayText
        if (parsed.focusRanges.isEmpty() || displayText.isEmpty()) {
            return displayText
        }
        val accentFg = resolveFocusGoldColor(theme)
        val spannable = SpannableString(displayText)
        for (range in parsed.focusRanges) {
            val start = range.first.coerceIn(0, displayText.length)
            val end = (range.last + 1).coerceIn(start, displayText.length)
            if (end > start) {
                spannable.setSpan(
                    ForegroundColorSpan(accentFg),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return spannable
    }

    private fun resolveFocusGoldColor(theme: CardTheme): Int = when (theme) {
        CardTheme.LIGHT_CARD -> 0xFFB45309.toInt()
        CardTheme.TAJWEED_GOLD -> 0xFFF2C94C.toInt()
        CardTheme.DARK_GLASS, CardTheme.ACCENT_PILL -> 0xFFF2C94C.toInt()
    }

    private fun resolveFocusCyanColor(theme: CardTheme): Int = when (theme) {
        CardTheme.LIGHT_CARD -> 0xFF0284C7.toInt()
        CardTheme.TAJWEED_GOLD, CardTheme.DARK_GLASS, CardTheme.ACCENT_PILL -> 0xFF67E8F9.toInt()
    }

    private fun resolveFocusGoldTint(theme: CardTheme): Int = when (theme) {
        CardTheme.LIGHT_CARD -> 0xFFF59E0B.toInt()
        CardTheme.TAJWEED_GOLD, CardTheme.DARK_GLASS, CardTheme.ACCENT_PILL -> 0xFFF2C94C.toInt()
    }

    private fun resolveFocusCyanTint(theme: CardTheme): Int = when (theme) {
        CardTheme.LIGHT_CARD -> 0xFF0EA5E9.toInt()
        CardTheme.TAJWEED_GOLD, CardTheme.DARK_GLASS, CardTheme.ACCENT_PILL -> 0xFF38BDF8.toInt()
    }

    private fun createSpring(property: DynamicAnimation.ViewProperty, finalPosition: Float): SpringAnimation {
        return SpringAnimation(cardContainer, property, finalPosition).apply {
            spring = SpringForce(finalPosition).apply {
                dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                stiffness = SpringForce.STIFFNESS_MEDIUM
            }
        }
    }

    private fun resetCardTransform() {
        cardContainer.translationX = 0f
        cardContainer.translationY = 0f
        cardContainer.scaleX = 1f
        cardContainer.scaleY = 1f
        cardContainer.alpha = 1f
    }

    private fun cancelAnimations() {
        kineticLoopActive = false
        removeCallbacks(repeatKineticRunnable)
        cardContainer.animate().setListener(null).cancel()
        scaleXAnim?.cancel()
        scaleXAnim = null
        scaleYAnim?.cancel()
        scaleYAnim = null
        translationYAnim?.cancel()
        translationYAnim = null
        runningAnimators.forEach { animator ->
            animator.removeAllUpdateListeners()
            animator.removeAllListeners()
            animator.cancel()
        }
        runningAnimators.clear()
        activeFocusSpans.clear()
    }

    private fun resolvePalette(theme: CardTheme): ThemePalette = when (theme) {
        CardTheme.DARK_GLASS -> ThemePalette(
            bgColor = 0xE8111827.toInt(),
            strokeColor = 0x40FFFFFF,
            textColor = 0xFFF8FAFC.toInt(),
            badgeBg = 0x3338BDF8,
            badgeText = 0xFFBAE6FD.toInt(),
            hintColor = 0xFF94A3B8.toInt(),
            cornerDp = 18f
        )

        CardTheme.LIGHT_CARD -> ThemePalette(
            bgColor = 0xF7FFFFFF.toInt(),
            strokeColor = 0x260F172A,
            textColor = 0xFF0F172A.toInt(),
            badgeBg = 0x1A2563EB,
            badgeText = 0xFF1D4ED8.toInt(),
            hintColor = 0xFF64748B.toInt(),
            cornerDp = 18f
        )

        CardTheme.ACCENT_PILL -> ThemePalette(
            bgColor = 0xF22563EB.toInt(),
            strokeColor = 0x60FFFFFF,
            textColor = Color.WHITE,
            badgeBg = 0x33FFFFFF,
            badgeText = Color.WHITE,
            hintColor = 0xFFE2E8F0.toInt(),
            cornerDp = 28f
        )

        CardTheme.TAJWEED_GOLD -> ThemePalette(
            bgColor = 0xF21E160F.toInt(),
            strokeColor = 0x88F2C94C.toInt(),
            textColor = 0xFFF2C94C.toInt(),
            badgeBg = 0x2DF2C94C,
            badgeText = 0xFFF8F4EC.toInt(),
            hintColor = 0xFFF8F4EC.toInt(),
            cornerDp = 18f
        )
    }

    private fun applyThemePalette(palette: ThemePalette) {
        cardContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(palette.cornerDp)
            setColor(palette.bgColor)
            setStroke(dpToPx(1), palette.strokeColor)
        }
        badgeView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(999f)
            setColor(palette.badgeBg)
        }
        badgeView.setTextColor(palette.badgeText)
        bodyTextView.setTextColor(palette.textColor)
        dismissHintView.setTextColor(palette.hintColor)
    }

    private fun computeMaxCardWidthPx(): Int {
        val screenW = resources.displayMetrics.widthPixels.coerceAtLeast(dpToPx(320))
        return (screenW * 0.84f).roundToInt().coerceAtLeast(dpToPx(220))
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).roundToInt()

    private fun dpToPxF(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)

    private data class ThemePalette(
        val bgColor: Int,
        val strokeColor: Int,
        val textColor: Int,
        val badgeBg: Int,
        val badgeText: Int,
        val hintColor: Int,
        val cornerDp: Float
    )

    private companion object {
        private const val SPOTLIGHT_PILL_BG = 0xFFF2C94C.toInt()
        private const val SPOTLIGHT_PILL_TEXT = 0xFF1E160F.toInt()
        private const val KINETIC_REPEAT_INTERVAL_MS = 1_850L
        private const val STANDALONE_BOUNCE_MAX_CHARS = 8
    }
}
