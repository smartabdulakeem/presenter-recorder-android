package com.presentercast.decks

import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CardPosition
import com.presentercast.settings.CardTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckJsonCodecTest {

    @Test
    fun encodeAndDecodePreservesV1SchemaAndMultilingualBidiText() {
        val mixedText = "مرحباً — Notice formula #1 重要 🔥"
        val deck = CalloutDeck(
            schemaVersion = 1,
            deckId = "deck-bidi-001",
            title = "الدرس الأول — Lesson 1 日本語 ✨",
            updatedAt = "2026-12-15T00:00:00Z",
            cards = listOf(
                CalloutCard(
                    id = "card-1",
                    text = mixedText,
                    position = "top",
                    theme = "accent_pill",
                    holdSeconds = 4.5f,
                    badge = "مهم • Key"
                ),
                CalloutCard(
                    id = "card-2",
                    text = "שלום עולם • Devanagari नमस्ते • 123"
                )
            )
        )

        val encoded = DeckJsonCodec.encode(deck)

        assertTrue(
            "Expected schemaVersion 1 in JSON:\n$encoded",
            encoded.contains("\"schemaVersion\": 1") || encoded.contains("\"schemaVersion\":1")
        )
        assertTrue(encoded.contains("\"deckId\""))
        assertTrue(encoded.contains("\"title\""))
        assertTrue(encoded.contains("\"updatedAt\""))
        assertTrue(encoded.contains("\"cards\""))

        val decoded = DeckJsonCodec.decode(encoded)
        assertTrue("Expected Ok but got $decoded", decoded is DeckDecodeResult.Ok)
        val roundTripped = (decoded as DeckDecodeResult.Ok).deck
        assertEquals(deck, roundTripped)
        assertEquals(mixedText, roundTripped.cards[0].text)
        assertEquals(CardPosition.TOP, roundTripped.cards[0].cardPosition)
        assertEquals(CardTheme.ACCENT_PILL, roundTripped.cards[0].cardTheme)
        assertEquals(CardPosition.BOTTOM, roundTripped.cards[1].cardPosition)
        assertEquals(CardTheme.DARK_GLASS, roundTripped.cards[1].cardTheme)
    }

    @Test
    fun decodeIgnoresUnknownForwardCompatibleFields() {
        val desktopExportedJson = """
            {
              "schemaVersion": 1,
              "deckId": "desktop-deck-42",
              "title": "Desktop Physics Walkthrough",
              "updatedAt": "2026-12-15T00:10:00Z",
              "desktopAppVersion": "2.4.0",
              "cards": [
                {
                  "id": "c1",
                  "text": "Newton's 2nd Law: F = ma",
                  "position": "CENTER",
                  "theme": "Light_Card",
                  "holdSeconds": 5.0,
                  "badge": "Formula",
                  "desktopShortcut": "Ctrl+1"
                }
              ]
            }
        """.trimIndent()

        val result = DeckJsonCodec.decode(desktopExportedJson)
        assertTrue("Expected Ok but got $result", result is DeckDecodeResult.Ok)
        val deck = (result as DeckDecodeResult.Ok).deck
        assertEquals("desktop-deck-42", deck.deckId)
        assertEquals(1, deck.cards.size)
        assertEquals(CardPosition.CENTER, deck.cards.first().cardPosition)
        assertEquals(CardTheme.LIGHT_CARD, deck.cards.first().cardTheme)
    }

    @Test
    fun decodeRejectsUnsupportedSchemaVersionAndBlankCards() {
        val futureSchemaJson = """
            {
              "schemaVersion": 99,
              "deckId": "deck-future",
              "title": "Future Deck",
              "updatedAt": "2026-12-15T00:00:00Z",
              "cards": []
            }
        """.trimIndent()
        assertTrue(DeckJsonCodec.decode(futureSchemaJson) is DeckDecodeResult.Error)

        val malformedJson = "{ not valid json"
        assertTrue(DeckJsonCodec.decode(malformedJson) is DeckDecodeResult.Error)

        val blankDeckIdJson = """
            {
              "schemaVersion": 1,
              "deckId": "   ",
              "title": "Valid Title",
              "updatedAt": "2026-12-15T00:00:00Z",
              "cards": []
            }
        """.trimIndent()
        assertTrue(DeckJsonCodec.decode(blankDeckIdJson) is DeckDecodeResult.Error)

        val blankTitleJson = """
            {
              "schemaVersion": 1,
              "deckId": "deck-1",
              "title": "\t\n ",
              "updatedAt": "2026-12-15T00:00:00Z",
              "cards": []
            }
        """.trimIndent()
        assertTrue(DeckJsonCodec.decode(blankTitleJson) is DeckDecodeResult.Error)

        val blankCardTextJson = """
            {
              "schemaVersion": 1,
              "deckId": "deck-1",
              "title": "Valid Title",
              "updatedAt": "2026-12-15T00:00:00Z",
              "cards": [
                {
                  "id": "card-blank",
                  "text": "   \n\t "
                }
              ]
            }
        """.trimIndent()
        assertTrue(DeckJsonCodec.decode(blankCardTextJson) is DeckDecodeResult.Error)
    }

    @Test
    fun cardPositionThemeConversionAndHoldSecondsClamping() {
        val customCard = CalloutCard(
            id = "c1",
            text = "Hello",
            position = "unknown_pos",
            theme = "unknown_theme"
        )
        assertEquals(CardPosition.BOTTOM, customCard.cardPosition)
        assertEquals(CardTheme.DARK_GLASS, customCard.cardTheme)

        val updatedCard = customCard
            .withPosition(CardPosition.CENTER)
            .withTheme(CardTheme.LIGHT_CARD)
        assertEquals("center", updatedCard.position)
        assertEquals("light_card", updatedCard.theme)
        assertEquals(CardPosition.CENTER, updatedCard.cardPosition)
        assertEquals(CardTheme.LIGHT_CARD, updatedCard.cardTheme)

        val outOfRangeHoldJson = """
            {
              "schemaVersion": 1,
              "deckId": "deck-clamp",
              "title": "Clamp Test",
              "updatedAt": "2026-12-15T00:00:00Z",
              "cards": [
                { "id": "low", "text": "Low", "holdSeconds": 0.2 },
                { "id": "high", "text": "High", "holdSeconds": 180.0 },
                { "id": "none", "text": "Default" }
              ]
            }
        """.trimIndent()
        val decoded = DeckJsonCodec.decode(outOfRangeHoldJson) as DeckDecodeResult.Ok
        assertEquals(1.0f, decoded.deck.cards[0].holdSeconds!!, 0.001f)
        assertEquals(60.0f, decoded.deck.cards[1].holdSeconds!!, 0.001f)
        assertNull(decoded.deck.cards[2].holdSeconds)
    }

    @Test
    fun v1DeckJsonDecodesWithV11AnimationDefaultsAndRoundTripsTajweedGoldAndFocusPart() {
        val v1Json = """
            {
              "schemaVersion": 1,
              "deckId": "v1-legacy-deck",
              "title": "Legacy V1 Deck",
              "updatedAt": "2026-10-01T12:00:00Z",
              "cards": [
                {
                  "id": "legacy-1",
                  "text": "Legacy card without animation fields",
                  "position": "bottom",
                  "theme": "dark_glass"
                }
              ]
            }
        """.trimIndent()

        val legacyResult = DeckJsonCodec.decode(v1Json)
        assertTrue("Expected Ok but got $legacyResult", legacyResult is DeckDecodeResult.Ok)
        val legacyCard = (legacyResult as DeckDecodeResult.Ok).deck.cards.single()
        assertEquals("pop", legacyCard.animation)
        assertEquals(CalloutAnimation.POP, legacyCard.calloutAnimation)
        assertFalse(legacyCard.loopAnimation)

        val v11Card = CalloutCard(
            id = "tajweed-1",
            text = "بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ",
            loopAnimation = true
        )
            .withTheme(CardTheme.TAJWEED_GOLD)
            .withAnimation(CalloutAnimation.FOCUS_PART)

        assertEquals("tajweed_gold", v11Card.theme)
        assertEquals("focus_part", v11Card.animation)
        assertEquals(CardTheme.TAJWEED_GOLD, v11Card.cardTheme)
        assertEquals(CalloutAnimation.FOCUS_PART, v11Card.calloutAnimation)

        val v11Deck = CalloutDeck(
            schemaVersion = 1,
            deckId = "v11-tajweed-deck",
            title = "Tajweed Gold Deck",
            updatedAt = "2026-12-17T00:00:00Z",
            cards = listOf(v11Card)
        )
        val encoded = DeckJsonCodec.encode(v11Deck)
        assertTrue(encoded.contains("\"tajweed_gold\""))
        assertTrue(encoded.contains("\"focus_part\""))

        val decodedResult = DeckJsonCodec.decode(encoded)
        assertTrue("Expected Ok but got $decodedResult", decodedResult is DeckDecodeResult.Ok)
        val roundTripped = (decodedResult as DeckDecodeResult.Ok).deck
        assertEquals(v11Deck, roundTripped)
        assertEquals(CardTheme.TAJWEED_GOLD, roundTripped.cards.single().cardTheme)
        assertEquals(CalloutAnimation.FOCUS_PART, roundTripped.cards.single().calloutAnimation)
        assertTrue(roundTripped.cards.single().loopAnimation)
    }
}
