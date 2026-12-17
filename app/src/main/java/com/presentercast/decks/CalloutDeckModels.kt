package com.presentercast.decks

import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CardPosition
import com.presentercast.settings.CardTheme
import kotlinx.serialization.Serializable

/**
 * Single portable callout card inside a [CalloutDeck].
 *
 * Uses lowercase wire strings (`"top"`, `"dark_glass"`, etc.) for cross-platform `v1` JSON
 * compatibility while exposing typed helpers for [CardPosition] and [CardTheme].
 */
@Serializable
data class CalloutCard(
    val id: String,
    val text: String,
    val position: String = DEFAULT_POSITION,
    val theme: String = DEFAULT_THEME,
    val holdSeconds: Float? = null,
    val badge: String? = null,
    val animation: String = DEFAULT_ANIMATION,
    val loopAnimation: Boolean = false
) {
    val cardPosition: CardPosition
        get() = position.toCardPosition()

    val cardTheme: CardTheme
        get() = theme.toCardTheme()

    val calloutAnimation: CalloutAnimation
        get() = animation.toCalloutAnimation()

    fun withPosition(cardPosition: CardPosition): CalloutCard =
        copy(position = cardPosition.toDeckValue())

    fun withTheme(cardTheme: CardTheme): CalloutCard =
        copy(theme = cardTheme.toDeckValue())

    fun withAnimation(anim: CalloutAnimation): CalloutCard =
        copy(animation = anim.toDeckValue())

    fun clampedHoldSeconds(): Float? =
        holdSeconds?.let { if (it.isFinite()) it.coerceIn(MIN_HOLD_SECONDS, MAX_HOLD_SECONDS) else null }

    companion object {
        const val DEFAULT_POSITION = "bottom"
        const val DEFAULT_THEME = "dark_glass"
        const val DEFAULT_ANIMATION = "pop"
        const val MIN_HOLD_SECONDS = 1.0f
        const val MAX_HOLD_SECONDS = 60.0f
    }
}

fun CardPosition.toDeckValue(): String = name.lowercase()

fun CardTheme.toDeckValue(): String = name.lowercase()

fun CalloutAnimation.toDeckValue(): String = name.lowercase()

fun String.toCardPosition(): CardPosition {
    val normalized = trim().replace('-', '_').replace(' ', '_').uppercase()
    return CardPosition.entries.firstOrNull { it.name == normalized } ?: CardPosition.BOTTOM
}

fun String.toCardTheme(): CardTheme {
    val normalized = trim().replace('-', '_').replace(' ', '_').uppercase()
    return CardTheme.entries.firstOrNull { it.name == normalized } ?: CardTheme.DARK_GLASS
}

fun String.toCalloutAnimation(): CalloutAnimation {
    val normalized = trim().replace('-', '_').replace(' ', '_').uppercase()
    return CalloutAnimation.entries.firstOrNull { it.name == normalized } ?: CalloutAnimation.POP
}

/**
 * Portable `v1` callout deck shared between PresenterCast Android and future Desktop builds.
 */
@Serializable
data class CalloutDeck(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val deckId: String,
    val title: String,
    val updatedAt: String,
    val cards: List<CalloutCard>
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

sealed class DeckDecodeResult {
    data class Ok(val deck: CalloutDeck) : DeckDecodeResult()
    data class Error(val reason: String) : DeckDecodeResult()
}
