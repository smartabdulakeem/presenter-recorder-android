package com.presentercast.decks

import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * UTF-8 JSON codec for portable `v1` [CalloutDeck] documents.
 */
object DeckJsonCodec {

    private val jsonFormat = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(deck: CalloutDeck): String = jsonFormat.encodeToString(deck)

    fun decode(json: String): DeckDecodeResult {
        if (json.isBlank()) {
            return DeckDecodeResult.Error("Deck JSON must not be blank.")
        }

        val decoded = try {
            jsonFormat.decodeFromString<CalloutDeck>(json)
        } catch (e: SerializationException) {
            return DeckDecodeResult.Error("Malformed deck JSON: ${e.message ?: "unknown error"}")
        } catch (e: IllegalArgumentException) {
            return DeckDecodeResult.Error("Invalid deck JSON: ${e.message ?: "unknown error"}")
        }

        if (decoded.schemaVersion != CalloutDeck.CURRENT_SCHEMA_VERSION) {
            return DeckDecodeResult.Error(
                "Unsupported schemaVersion ${decoded.schemaVersion}; expected ${CalloutDeck.CURRENT_SCHEMA_VERSION}."
            )
        }
        if (decoded.deckId.isBlank()) {
            return DeckDecodeResult.Error("Deck deckId must not be blank.")
        }
        if (decoded.title.isBlank()) {
            return DeckDecodeResult.Error("Deck title must not be blank.")
        }
        if (decoded.cards.any { it.text.isBlank() }) {
            return DeckDecodeResult.Error("Deck contains a card with blank text.")
        }

        val normalizedCards = decoded.cards.map { card ->
            val clamped = card.clampedHoldSeconds()
            if (clamped == card.holdSeconds) card else card.copy(holdSeconds = clamped)
        }

        return DeckDecodeResult.Ok(decoded.copy(cards = normalizedCards))
    }
}
