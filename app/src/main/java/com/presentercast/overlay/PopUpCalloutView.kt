package com.presentercast.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextDirectionHeuristics
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.presentercast.decks.CalloutCard
import com.presentercast.settings.AppSettings
import com.presentercast.settings.CardTheme
import kotlin.math.roundToInt

/**
 * Small `WRAP_CONTENT` spring-animated multilingual callout card rendered in Window 3.
 *
 * Uses native Android [TextView] with `TextDirectionHeuristics.FIRSTSTRONG_LTR` so RTL scripts
 * (Arabic, Hebrew, Urdu), mixed BiDi strings, Indic conjuncts, CJK, and emojis render natively
 * without clipped diacritics.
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
    private var dismissPending = false
    private var manualDismissActive = false

    private val autoDismissRunnable = Runnable {
        animateOutAndNotify()
    }

    init {
        val outerPadH = dpToPx(16)
        val outerPadV = dpToPx(12)
        setPadding(outerPadH, outerPadV, outerPadH, outerPadV)
        clipToPadding = false
        clipChildren = false

        cardContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padH = dpToPx(18)
            val padV = dpToPx(14)
            setPadding(padH, padV, padH, padV)
            elevation = dpToPx(10).toFloat()
            minimumWidth = dpToPx(180)
        }

        headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        badgeView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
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
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setLineSpacing(0f, 1.18f)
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

    fun showCard(card: CalloutCard, settings: AppSettings) {
        removeCallbacks(autoDismissRunnable)
        cancelAnimations()
        dismissPending = false

        val clampedSettings = settings.clamped()
        val cleanText = card.text.trim()
        val isRtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(cleanText, 0, cleanText.length)
        val resolvedTheme = if (card.theme.isNotBlank()) card.cardTheme else clampedSettings.defaultCardTheme
        manualDismissActive = clampedSettings.calloutManualDismiss

        applyTheme(resolvedTheme)

        bodyTextView.text = cleanText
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
        cardContainer.alpha = 0f
        cardContainer.scaleX = 0.82f
        cardContainer.scaleY = 0.82f

        cardContainer.animate()
            .alpha(1f)
            .setDuration(160L)
            .start()

        scaleXAnim = createPopSpring(DynamicAnimation.SCALE_X)
        scaleYAnim = createPopSpring(DynamicAnimation.SCALE_Y)
        scaleXAnim?.start()
        scaleYAnim?.start()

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

    private fun createPopSpring(property: DynamicAnimation.ViewProperty): SpringAnimation {
        return SpringAnimation(cardContainer, property, 1f).apply {
            spring = SpringForce(1f).apply {
                dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                stiffness = SpringForce.STIFFNESS_MEDIUM
            }
        }
    }

    private fun cancelAnimations() {
        cardContainer.animate().cancel()
        scaleXAnim?.cancel()
        scaleXAnim = null
        scaleYAnim?.cancel()
        scaleYAnim = null
    }

    private fun applyTheme(theme: CardTheme) {
        val bgColor: Int
        val strokeColor: Int
        val textColor: Int
        val badgeBg: Int
        val badgeText: Int
        val hintColor: Int
        val cornerDp: Float

        when (theme) {
            CardTheme.DARK_GLASS -> {
                bgColor = 0xE8111827.toInt()
                strokeColor = 0x40FFFFFF
                textColor = 0xFFF8FAFC.toInt()
                badgeBg = 0x3338BDF8
                badgeText = 0xFFBAE6FD.toInt()
                hintColor = 0xFF94A3B8.toInt()
                cornerDp = 18f
            }

            CardTheme.LIGHT_CARD -> {
                bgColor = 0xF7FFFFFF.toInt()
                strokeColor = 0x260F172A
                textColor = 0xFF0F172A.toInt()
                badgeBg = 0x1A2563EB
                badgeText = 0xFF1D4ED8.toInt()
                hintColor = 0xFF64748B.toInt()
                cornerDp = 18f
            }

            CardTheme.ACCENT_PILL -> {
                bgColor = 0xF22563EB.toInt()
                strokeColor = 0x60FFFFFF
                textColor = Color.WHITE
                badgeBg = 0x33FFFFFF
                badgeText = Color.WHITE
                hintColor = 0xFFE2E8F0.toInt()
                cornerDp = 28f
            }

            CardTheme.TAJWEED_GOLD -> {
                bgColor = 0xF21B150C.toInt()
                strokeColor = 0xFFD4AF37.toInt()
                textColor = 0xFFFFF8E7.toInt()
                badgeBg = 0x33D4AF37
                badgeText = 0xFFFDE68A.toInt()
                hintColor = 0xFFD6C39A.toInt()
                cornerDp = 18f
            }
        }

        cardContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(cornerDp)
            setColor(bgColor)
            setStroke(dpToPx(1), strokeColor)
        }
        badgeView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(999f)
            setColor(badgeBg)
        }
        badgeView.setTextColor(badgeText)
        bodyTextView.setTextColor(textColor)
        dismissHintView.setTextColor(hintColor)
    }

    private fun computeMaxCardWidthPx(): Int {
        val screenW = resources.displayMetrics.widthPixels.coerceAtLeast(dpToPx(320))
        return (screenW * 0.84f).roundToInt().coerceAtLeast(dpToPx(220))
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).roundToInt()

    private fun dpToPxF(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
}
