package com.presentercast.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.TextDirectionHeuristics
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.presentercast.decks.CalloutCard
import com.presentercast.security.ProEntitlements
import com.presentercast.security.ProLicenseManager
import com.presentercast.settings.AppSettings
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CardTheme
import com.presentercast.text.ArabicTypography
import com.presentercast.text.CalloutTextAnimator
import com.presentercast.text.ParsedCalloutText
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Interactive, draggable, 60fps animated multilingual callout card rendered in Window 3.
 *
 * Uses a `SystemClock.uptimeMillis()` frame loop via [postOnAnimation] so ALL 7 animations work
 * smoothly and reliably even on devices with battery saver / reduced OS animator duration scales.
 * Includes compact management controls (Drag `⋮⋮`, Replay `↻`, Pin/Stay `📌`, Edit `✎`, Close `✕`).
 */
class PopUpCalloutView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onDismissed: (() -> Unit)? = null
    var onDragBy: ((dx: Int, dy: Int) -> Unit)? = null
    var onEditRequested: ((CalloutCard, Boolean) -> Unit)? = null
    var onPinChanged: ((Boolean) -> Unit)? = null

    private val cardContainer: LinearLayout
    private val headerRow: LinearLayout
    private val dragHandleView: TextView
    private val badgeView: TextView
    private val animTagView: TextView
    private val replayBtn: TextView
    private val pinBtn: TextView
    private val editBtn: TextView
    private val closeBtn: TextView
    private val bodyTextView: TextView

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var activeCard: CalloutCard? = null
    private var activeSettings: AppSettings = AppSettings()
    private var activeEntitlements: ProEntitlements = ProLicenseManager.resolveEntitlements(AppSettings())
    private var activeParsed: ParsedCalloutText = CalloutTextAnimator.parseFocusSpans("")
    private var activeAnimation: CalloutAnimation = CalloutAnimation.POP
    private var activeTheme: CardTheme = CardTheme.DARK_GLASS
    private var activeLoop: Boolean = false
    private var isPinned: Boolean = false
    private var controlsVisible: Boolean = false
    private var holdDurationMs: Long = 5_000L

    private var dismissPending = false
    private var animRunning = false
    private var animStartUptimeMs = 0L
    private var exitAnimating = false
    private var exitStartUptimeMs = 0L
    private var lastTypewriterVisibleLen = -1
    private var lastSpotlightIdx = -2

    private val autoDismissRunnable = Runnable {
        if (!isPinned) {
            animateOutAndNotify()
        }
    }

    private val hideControlsRunnable = Runnable {
        setControlsVisible(false)
    }

    private val frameTickRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) {
                animRunning = false
                exitAnimating = false
                return
            }
            val nowMs = SystemClock.uptimeMillis()
            if (exitAnimating) {
                val t = ((nowMs - exitStartUptimeMs) / EXIT_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                val eased = 1f - (1f - t) * (1f - t)
                cardContainer.alpha = 1f - eased
                val s = 1f - 0.14f * eased
                cardContainer.scaleX = s
                cardContainer.scaleY = s
                if (t >= 1f) {
                    exitAnimating = false
                    onDismissed?.invoke()
                } else {
                    postOnAnimation(this)
                }
                return
            }

            if (!animRunning || dismissPending) return
            val elapsedMs = (nowMs - animStartUptimeMs).coerceAtLeast(0L)
            val keepRunning = renderAnimationFrame(elapsedMs)
            if (keepRunning && animRunning && !dismissPending) {
                postOnAnimation(this)
            } else {
                animRunning = false
            }
        }
    }

    init {
        val outerPadH = dpToPx(14)
        val outerPadTop = dpToPx(18)
        val outerPadBottom = dpToPx(16)
        setPadding(outerPadH, outerPadTop, outerPadH, outerPadBottom)
        clipToPadding = false
        clipChildren = false

        cardContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dpToPx(10).toFloat()
            minimumWidth = dpToPx(120)
            clipToPadding = false
            clipChildren = false
        }

        headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        dragHandleView = TextView(context).apply {
            text = "⋮⋮"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(2), dpToPx(2), dpToPx(6), dpToPx(2))
            contentDescription = "Drag to move callout"
        }

        badgeView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(7), dpToPx(2), dpToPx(7), dpToPx(2))
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
            textAlignment = View.TEXT_ALIGNMENT_TEXT_START
            visibility = View.GONE
        }

        animTagView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dpToPx(6), dpToPx(2), dpToPx(6), dpToPx(2))
        }

        replayBtn = createControlButton("↻", "Replay animation") {
            replayAnimation()
            scheduleHideControls(AFTER_ACTION_HIDE_MS)
        }
        pinBtn = createControlButton("📌", "Pin card on screen") {
            togglePin()
            scheduleHideControls(AFTER_ACTION_HIDE_MS)
        }
        editBtn = createControlButton("✎", "Edit callout text") {
            val card = activeCard ?: return@createControlButton
            setControlsVisible(false)
            onEditRequested?.invoke(card, isPinned)
        }
        closeBtn = createControlButton("✕", "Dismiss callout") {
            animateOutAndNotify()
        }

        headerRow.addView(dragHandleView, wrapParams(endMargin = dpToPx(4)))
        headerRow.addView(badgeView, wrapParams(endMargin = dpToPx(4)))
        headerRow.addView(animTagView, wrapParams(endMargin = dpToPx(4)))
        headerRow.addView(View(context), LinearLayout.LayoutParams(dpToPx(6), 1, 1f))
        headerRow.addView(replayBtn, wrapParams(endMargin = dpToPx(4)))
        headerRow.addView(pinBtn, wrapParams(endMargin = dpToPx(4)))
        headerRow.addView(editBtn, wrapParams(endMargin = dpToPx(4)))
        headerRow.addView(closeBtn, wrapParams(endMargin = 0))

        bodyTextView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.24f)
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
                bottomMargin = dpToPx(8)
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

        attachCardDragListener()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachCardDragListener() {
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false

        val dragTouchListener = OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val rawX = event.rawX
                    val rawY = event.rawY
                    if (!dragging && hypot(rawX - downRawX, rawY - downRawY) >= touchSlop) {
                        dragging = true
                        // Hold card while the user is actively dragging it
                        removeCallbacks(autoDismissRunnable)
                        lastRawX = rawX
                        lastRawY = rawY
                    } else if (dragging) {
                        val dx = (rawX - lastRawX).roundToInt()
                        val dy = (rawY - lastRawY).roundToInt()
                        if (dx != 0 || dy != 0) {
                            lastRawX += dx
                            lastRawY += dy
                            onDragBy?.invoke(dx, dy)
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        // Give user a fresh hold window after repositioning if unpinned
                        if (!isPinned && !dismissPending) {
                            scheduleAutoDismiss(holdDurationMs)
                        }
                    } else {
                        // Tap card to toggle clean management bar (auto-hides cleanly after 2.5s)
                        if (controlsVisible) {
                            setControlsVisible(false)
                        } else {
                            setControlsVisible(true)
                            scheduleHideControls(TAP_CONTROLS_VISIBLE_MS)
                        }
                    }
                    dragging = false
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (!isPinned && !dismissPending) {
                        scheduleAutoDismiss(holdDurationMs)
                    }
                    dragging = false
                    true
                }

                else -> false
            }
        }

        dragHandleView.setOnTouchListener(dragTouchListener)
        bodyTextView.setOnTouchListener(dragTouchListener)
        cardContainer.setOnTouchListener(dragTouchListener)
    }

    fun showCard(
        card: CalloutCard,
        settings: AppSettings,
        entitlements: ProEntitlements = ProLicenseManager.resolveEntitlements(settings),
        startPinned: Boolean = false
    ) {
        removeCallbacks(autoDismissRunnable)
        stopAnimationLoop()
        resetCardTransform()
        dismissPending = false
        exitAnimating = false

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

        activeCard = card
        activeSettings = clampedSettings
        activeEntitlements = entitlements
        activeParsed = parsed
        activeAnimation = effectiveAnimation
        activeTheme = effectiveTheme
        activeLoop = effectiveLoop
        isPinned = startPinned || clampedSettings.calloutManualDismiss

        val holdSec = card.clampedHoldSeconds() ?: clampedSettings.calloutHoldSeconds
        holdDurationMs = (holdSec * 1000f).roundToInt().toLong().coerceIn(2_000L, 60_000L)

        applyThemePalette(resolvePalette(effectiveTheme))
        applyTypographyAndPadding(parsed, displayText, hasArabicOrHarakat, clampedSettings)

        bodyTextView.textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        bodyTextView.textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        bodyTextView.maxWidth = computeMaxCardWidthPx()
        // Keep header control strip LTR so icons stay predictable while body text handles RTL/BiDi natively
        headerRow.layoutDirection = View.LAYOUT_DIRECTION_LTR
        bodyTextView.layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        val badgeText = card.badge?.trim().orEmpty()
        if (badgeText.isNotEmpty()) {
            badgeView.text = badgeText
            badgeView.visibility = View.VISIBLE
        } else {
            badgeView.visibility = View.GONE
        }
        animTagView.text = effectiveAnimation.badgeLabel()
        updatePinButtonVisual()
        // Always start in Clean Viewer Mode: ONLY your text is shown (tap card anytime for controls)
        setControlsVisible(false)

        replayAnimation()

        if (!isPinned) {
            scheduleAutoDismiss(holdDurationMs)
        }
    }

    fun hideControlsNow() {
        setControlsVisible(false)
    }

    private fun setControlsVisible(visible: Boolean) {
        removeCallbacks(hideControlsRunnable)
        controlsVisible = visible
        val hasBadge = badgeView.visibility == View.VISIBLE
        headerRow.visibility = if (visible || hasBadge) View.VISIBLE else View.GONE
        val ctrlVis = if (visible) View.VISIBLE else View.GONE
        dragHandleView.visibility = ctrlVis
        animTagView.visibility = ctrlVis
        replayBtn.visibility = ctrlVis
        pinBtn.visibility = ctrlVis
        editBtn.visibility = ctrlVis
        closeBtn.visibility = ctrlVis
    }

    private fun scheduleHideControls(delayMs: Long) {
        removeCallbacks(hideControlsRunnable)
        postDelayed(hideControlsRunnable, delayMs)
    }

    fun replayAnimation() {
        if (dismissPending) return
        stopAnimationLoop()
        resetCardTransform()
        lastTypewriterVisibleLen = -1
        lastSpotlightIdx = -2
        animStartUptimeMs = SystemClock.uptimeMillis()
        animRunning = true

        // Render frame 0 immediately so the card is never blank/stale on attach
        val keepRunning = renderAnimationFrame(0L)
        if (keepRunning) {
            postOnAnimation(frameTickRunnable)
        } else {
            animRunning = false
        }

        if (!isPinned) {
            scheduleAutoDismiss(holdDurationMs)
        }
    }

    fun togglePin() {
        isPinned = !isPinned
        updatePinButtonVisual()
        applyThemePalette(resolvePalette(activeTheme))
        if (isPinned) {
            removeCallbacks(autoDismissRunnable)
        } else {
            scheduleAutoDismiss(holdDurationMs)
        }
        onPinChanged?.invoke(isPinned)
    }

    fun dismissImmediate() {
        removeCallbacks(autoDismissRunnable)
        removeCallbacks(hideControlsRunnable)
        stopAnimationLoop()
        exitAnimating = false
        dismissPending = false
    }

    override fun onDetachedFromWindow() {
        dismissImmediate()
        super.onDetachedFromWindow()
    }

    private fun scheduleAutoDismiss(delayMs: Long) {
        removeCallbacks(autoDismissRunnable)
        if (!isPinned && !dismissPending) {
            postDelayed(autoDismissRunnable, delayMs)
        }
    }

    private fun animateOutAndNotify() {
        if (dismissPending) return
        dismissPending = true
        removeCallbacks(autoDismissRunnable)
        stopAnimationLoop()
        exitAnimating = true
        exitStartUptimeMs = SystemClock.uptimeMillis()
        postOnAnimation(frameTickRunnable)
    }

    private fun stopAnimationLoop() {
        animRunning = false
        removeCallbacks(frameTickRunnable)
    }

    private fun renderAnimationFrame(elapsedMs: Long): Boolean {
        val parsed = activeParsed
        val displayText = parsed.displayText

        return when (activeAnimation) {
            CalloutAnimation.POP -> {
                if (elapsedMs == 0L) {
                    bodyTextView.text = renderStaticWithFocusHint(parsed, activeTheme)
                }
                val dur = 340f
                val t = (elapsedMs / dur).coerceIn(0f, 1f)
                val spring = dampedOvershoot(t)
                cardContainer.alpha = (t / 0.35f).coerceIn(0.18f, 1f)
                val scale = 0.68f + 0.32f * spring
                cardContainer.scaleX = scale
                cardContainer.scaleY = scale
                cardContainer.translationY = dpToPxF(14f) * (1f - spring)
                t < 1f
            }

            CalloutAnimation.TYPEWRITER -> {
                val revealMs = if (parsed.isArabic) {
                    (parsed.wordRanges.size.coerceAtLeast(1) * 380L).coerceIn(900L, 2_800L)
                } else {
                    (displayText.length * 48L).coerceIn(850L, 2_800L)
                }
                val holdMs = if (activeLoop) 1_100L else 0L
                val cycleMs = (revealMs + holdMs).coerceAtLeast(1L)

                val entranceT = (elapsedMs / 240f).coerceIn(0f, 1f)
                cardContainer.alpha = (entranceT / 0.5f).coerceIn(0.35f, 1f)
                val scale = 0.90f + 0.10f * dampedOvershoot(entranceT)
                cardContainer.scaleX = scale
                cardContainer.scaleY = scale
                cardContainer.translationY = 0f

                val cycleElapsed = if (activeLoop) elapsedMs % cycleMs else elapsedMs.coerceAtMost(revealMs)
                val revealProgress = (cycleElapsed.toFloat() / revealMs.toFloat()).coerceIn(0f, 1f)
                val visibleLen = CalloutTextAnimator.computeTypewriterVisibleLength(parsed, revealProgress)

                if (visibleLen != lastTypewriterVisibleLen) {
                    lastTypewriterVisibleLen = visibleLen
                    renderTypewriterFrame(parsed, visibleLen, activeTheme)
                }
                activeLoop || elapsedMs < revealMs || entranceT < 1f
            }

            CalloutAnimation.WORD_SPOTLIGHT -> {
                val entranceT = (elapsedMs / 240f).coerceIn(0f, 1f)
                cardContainer.alpha = (entranceT / 0.5f).coerceIn(0.35f, 1f)
                val scale = 0.88f + 0.12f * dampedOvershoot(entranceT)
                cardContainer.scaleX = scale
                cardContainer.scaleY = scale
                cardContainer.translationY = 0f

                val wordCount = parsed.wordRanges.size
                if (wordCount == 0) {
                    bodyTextView.text = displayText
                    return entranceT < 1f
                }
                val stepMs = 460L
                val totalMs = wordCount * stepMs
                val wordIdx = CalloutTextAnimator.computeSpotlightWordIndex(
                    wordCount = wordCount,
                    elapsedMs = elapsedMs,
                    stepMs = stepMs,
                    loop = activeLoop
                )
                if (wordIdx != lastSpotlightIdx) {
                    lastSpotlightIdx = wordIdx
                    renderSpotlightFrame(parsed, wordIdx)
                }
                activeLoop || elapsedMs < totalMs + stepMs || entranceT < 1f
            }

            CalloutAnimation.PULSE_LOOP -> {
                if (elapsedMs == 0L) {
                    bodyTextView.text = renderStaticWithFocusHint(parsed, activeTheme)
                }
                val entranceT = (elapsedMs / 220f).coerceIn(0f, 1f)
                cardContainer.alpha = entranceT.coerceIn(0.4f, 1f)
                val phase = (elapsedMs % 1_050L) / 1_050f
                val wave = sin(phase * 2.0 * PI).toFloat()
                val scale = 1.0f + 0.065f * wave
                cardContainer.scaleX = scale
                cardContainer.scaleY = scale
                cardContainer.translationY = 0f
                true
            }

            CalloutAnimation.FLOAT_BOUNCE -> {
                if (elapsedMs == 0L) {
                    bodyTextView.text = renderStaticWithFocusHint(parsed, activeTheme)
                }
                val entranceT = (elapsedMs / 220f).coerceIn(0f, 1f)
                cardContainer.alpha = entranceT.coerceIn(0.4f, 1f)
                cardContainer.scaleX = 0.94f + 0.06f * dampedOvershoot(entranceT)
                cardContainer.scaleY = 0.94f + 0.06f * dampedOvershoot(entranceT)
                val phase = (elapsedMs % 1_400L) / 1_400f
                cardContainer.translationY = sin(phase * 2.0 * PI).toFloat() * dpToPxF(10f)
                true
            }

            CalloutAnimation.KINETIC_DROP -> {
                if (elapsedMs == 0L) {
                    bodyTextView.text = renderStaticWithFocusHint(parsed, activeTheme)
                }
                val dropMs = 520f
                val cycleMs = 1_850L
                val cycleElapsed = if (activeLoop) elapsedMs % cycleMs else elapsedMs
                val t = (cycleElapsed / dropMs).coerceIn(0f, 1f)
                val eased = dampedOvershoot(t)
                cardContainer.alpha = (t / 0.25f).coerceIn(0.25f, 1f)
                cardContainer.translationY = -dpToPxF(34f) * (1f - eased)
                val sx = 1.18f - 0.18f * eased
                val sy = 0.90f + 0.10f * eased
                cardContainer.scaleX = sx
                cardContainer.scaleY = sy
                activeLoop || cycleElapsed < dropMs
            }

            CalloutAnimation.FOCUS_PART -> {
                val entranceT = (elapsedMs / 240f).coerceIn(0f, 1f)
                cardContainer.alpha = entranceT.coerceIn(0.35f, 1f)
                val scale = 0.88f + 0.12f * dampedOvershoot(entranceT)
                cardContainer.scaleX = scale
                cardContainer.scaleY = scale

                val periodMs = 1_050L
                val intensity = CalloutTextAnimator.computeFocusHighlightIntensity(elapsedMs, periodMs)
                renderFocusPartFrame(parsed, activeTheme, intensity)

                if (displayText.trim().length <= STANDALONE_BOUNCE_MAX_CHARS) {
                    cardContainer.translationY = -dpToPxF(6f) * intensity
                } else {
                    cardContainer.translationY = 0f
                }
                true
            }
        }
    }

    private fun renderTypewriterFrame(
        parsed: ParsedCalloutText,
        visibleLen: Int,
        theme: CardTheme
    ) {
        val displayText = parsed.displayText
        if (displayText.isEmpty()) {
            bodyTextView.text = ""
            return
        }
        if (visibleLen >= displayText.length) {
            bodyTextView.text = renderStaticWithFocusHint(parsed, theme)
            return
        }
        val focusFg = resolveFocusGoldColor(theme)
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
        spannable.setSpan(
            ForegroundColorSpan(Color.TRANSPARENT),
            visibleLen.coerceAtLeast(0),
            displayText.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        bodyTextView.text = spannable
        bodyTextView.invalidate()
    }

    private fun renderSpotlightFrame(
        parsed: ParsedCalloutText,
        wordIndex: Int
    ) {
        val displayText = parsed.displayText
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
        bodyTextView.invalidate()
    }

    private fun renderFocusPartFrame(
        parsed: ParsedCalloutText,
        theme: CardTheme,
        intensity: Float
    ) {
        val displayText = parsed.displayText
        if (displayText.isEmpty()) {
            bodyTextView.text = ""
            return
        }
        val targetRanges = parsed.focusRanges.ifEmpty { listOf(displayText.indices) }
        val fgColor = ColorUtils.blendARGB(resolveFocusGoldColor(theme), resolveFocusCyanColor(theme), intensity)
        val tintBase = ColorUtils.blendARGB(resolveFocusGoldTint(theme), resolveFocusCyanTint(theme), intensity)
        val tintAlpha = (45 + (115 * intensity).roundToInt()).coerceIn(0, 255)
        val bgColor = ColorUtils.setAlphaComponent(tintBase, tintAlpha)

        val spannable = SpannableString(displayText)
        for (range in targetRanges) {
            val start = range.first.coerceIn(0, spannable.length)
            val end = (range.last + 1).coerceIn(start, spannable.length)
            if (end > start) {
                spannable.setSpan(BackgroundColorSpan(bgColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                spannable.setSpan(ForegroundColorSpan(fgColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        bodyTextView.text = spannable
        bodyTextView.invalidate()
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
            bodyTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
        } else {
            bodyTextView.typeface = Typeface.DEFAULT_BOLD
            bodyTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        }
        bodyTextView.setLineSpacing(0f, ArabicTypography.recommendedLineHeightMultiplier(displayText))
        if (hasArabicOrHarakat) {
            cardContainer.setPadding(dpToPx(16), dpToPx(10), dpToPx(16), dpToPx(16))
            bodyTextView.setPadding(0, dpToPx(4), 0, dpToPx(4))
        } else {
            cardContainer.setPadding(dpToPx(14), dpToPx(9), dpToPx(14), dpToPx(13))
            bodyTextView.setPadding(0, 0, 0, 0)
        }
    }

    private fun updatePinButtonVisual() {
        pinBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(999f)
            setColor(if (isPinned) 0xFF0284C7.toInt() else 0x26FFFFFF)
            if (isPinned) {
                setStroke(dpToPx(1), 0xAA38BDF8.toInt())
            }
        }
        pinBtn.contentDescription = if (isPinned) "Unpin card" else "Pin card on screen"
    }

    private fun createControlButton(symbol: String, desc: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = symbol
            contentDescription = desc
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            minimumWidth = dpToPx(26)
            minimumHeight = dpToPx(24)
            setPadding(dpToPx(5), dpToPx(2), dpToPx(5), dpToPx(2))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(999f)
                setColor(0x26FFFFFF)
            }
            setOnClickListener { onClick() }
        }

    private fun renderStaticWithFocusHint(parsed: ParsedCalloutText, theme: CardTheme): CharSequence {
        val displayText = parsed.displayText
        if (parsed.focusRanges.isEmpty() || displayText.isEmpty()) return displayText
        val accentFg = resolveFocusGoldColor(theme)
        val spannable = SpannableString(displayText)
        for (range in parsed.focusRanges) {
            val start = range.first.coerceIn(0, displayText.length)
            val end = (range.last + 1).coerceIn(start, displayText.length)
            if (end > start) {
                spannable.setSpan(ForegroundColorSpan(accentFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return spannable
    }

    private fun dampedOvershoot(t: Float): Float {
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        // Smooth critically-underdamped spring response peaking ~1.10 before settling at 1.0
        val decay = kotlin.math.exp(-5.5 * t)
        return (1.0 - decay * cos(9.5 * t)).toFloat()
    }

    private fun resetCardTransform() {
        cardContainer.translationX = 0f
        cardContainer.translationY = 0f
        cardContainer.scaleX = 1f
        cardContainer.scaleY = 1f
        cardContainer.alpha = 1f
    }

    private fun resolveFocusGoldColor(theme: CardTheme): Int = when (theme) {
        CardTheme.LIGHT_CARD -> 0xFFB45309.toInt()
        CardTheme.TAJWEED_GOLD, CardTheme.DARK_GLASS, CardTheme.ACCENT_PILL -> 0xFFF2C94C.toInt()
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

    private fun resolvePalette(theme: CardTheme): ThemePalette = when (theme) {
        CardTheme.DARK_GLASS -> ThemePalette(
            bgColor = 0xEC111827.toInt(),
            strokeColor = 0x44FFFFFF,
            textColor = 0xFFF8FAFC.toInt(),
            badgeBg = 0x3338BDF8,
            badgeText = 0xFFBAE6FD.toInt(),
            controlIconColor = Color.WHITE,
            cornerDp = 18f
        )

        CardTheme.LIGHT_CARD -> ThemePalette(
            bgColor = 0xF8FFFFFF.toInt(),
            strokeColor = 0x330F172A,
            textColor = 0xFF0F172A.toInt(),
            badgeBg = 0x1A2563EB,
            badgeText = 0xFF1D4ED8.toInt(),
            controlIconColor = 0xFF0F172A.toInt(),
            cornerDp = 18f
        )

        CardTheme.ACCENT_PILL -> ThemePalette(
            bgColor = 0xF22563EB.toInt(),
            strokeColor = 0x66FFFFFF,
            textColor = Color.WHITE,
            badgeBg = 0x33FFFFFF,
            badgeText = Color.WHITE,
            controlIconColor = Color.WHITE,
            cornerDp = 24f
        )

        CardTheme.TAJWEED_GOLD -> ThemePalette(
            bgColor = 0xF41E160F.toInt(),
            strokeColor = 0x88F2C94C.toInt(),
            textColor = 0xFFF2C94C.toInt(),
            badgeBg = 0x2DF2C94C,
            badgeText = 0xFFF8F4EC.toInt(),
            controlIconColor = 0xFFF8F4EC.toInt(),
            cornerDp = 18f
        )
    }

    private fun applyThemePalette(palette: ThemePalette) {
        val strokeW = dpToPx(1)
        cardContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(palette.cornerDp)
            setColor(palette.bgColor)
            setStroke(strokeW, palette.strokeColor)
        }
        badgeView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(999f)
            setColor(palette.badgeBg)
        }
        badgeView.setTextColor(palette.badgeText)
        animTagView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(999f)
            setColor(palette.badgeBg)
        }
        animTagView.setTextColor(palette.badgeText)
        bodyTextView.setTextColor(palette.textColor)
        dragHandleView.setTextColor(ColorUtils.setAlphaComponent(palette.controlIconColor, 180))
        replayBtn.setTextColor(palette.controlIconColor)
        editBtn.setTextColor(palette.controlIconColor)
        closeBtn.setTextColor(palette.controlIconColor)
        val btnBg = ColorUtils.setAlphaComponent(palette.controlIconColor, 34)
        for (btn in listOf(replayBtn, editBtn, closeBtn)) {
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPxF(999f)
                setColor(btnBg)
            }
        }
        pinBtn.setTextColor(if (isPinned) Color.WHITE else palette.controlIconColor)
        updatePinButtonVisual()
    }

    private fun wrapParams(endMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = endMargin
        }

    private fun computeMaxCardWidthPx(): Int {
        val screenW = resources.displayMetrics.widthPixels.coerceAtLeast(dpToPx(320))
        return (screenW * 0.88f).roundToInt().coerceAtLeast(dpToPx(240))
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).roundToInt()

    private fun dpToPxF(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)

    private fun CalloutAnimation.badgeLabel(): String = when (this) {
        CalloutAnimation.POP -> "POP"
        CalloutAnimation.TYPEWRITER -> "TYPE"
        CalloutAnimation.WORD_SPOTLIGHT -> "SPOT"
        CalloutAnimation.PULSE_LOOP -> "PULSE"
        CalloutAnimation.FLOAT_BOUNCE -> "FLOAT"
        CalloutAnimation.KINETIC_DROP -> "DROP"
        CalloutAnimation.FOCUS_PART -> "FOCUS"
    }

    private data class ThemePalette(
        val bgColor: Int,
        val strokeColor: Int,
        val textColor: Int,
        val badgeBg: Int,
        val badgeText: Int,
        val controlIconColor: Int,
        val cornerDp: Float
    )

    private companion object {
        const val EXIT_DURATION_MS = 180L
        const val TAP_CONTROLS_VISIBLE_MS = 2_600L
        const val AFTER_ACTION_HIDE_MS = 1_500L
        const val STANDALONE_BOUNCE_MAX_CHARS = 24
        val SPOTLIGHT_PILL_BG = 0xFFF2E8D5.toInt()
        val SPOTLIGHT_PILL_TEXT = 0xFF1E160F.toInt()
    }
}
