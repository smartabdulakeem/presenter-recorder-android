package com.presentercast.decks

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeckRepositoryTest {

    private lateinit var rootDir: File
    private lateinit var decksDir: File

    @Before
    fun setUp() {
        rootDir = Files.createTempDirectory("presentercast-decks-test").toFile()
        decksDir = File(rootDir, "decks")
    }

    @After
    fun tearDown() {
        rootDir.deleteRecursively()
    }

    @Test
    fun repositoryCrudAndAppendCardPersistAcrossReload() {
        val repo = DeckRepository(decksDir)
        assertTrue(repo.decks.value.isEmpty())

        val initialDeck = CalloutDeck(
            deckId = "lesson-1",
            title = "Lesson 1 — الشرح",
            updatedAt = "2026-12-15T00:00:00Z",
            cards = listOf(
                CalloutCard(id = "c1", text = "مرحباً بكم")
            )
        )
        repo.saveDeck(initialDeck)
        assertEquals(1, repo.decks.value.size)

        val liveCard = CalloutCard(
            id = "c2",
            text = "Key formula: E = mc² 🚀",
            position = "top",
            theme = "accent_pill",
            holdSeconds = 4.0f
        )
        repo.appendCard("lesson-1", liveCard)

        val reloadedRepo = DeckRepository(decksDir)
        assertEquals(1, reloadedRepo.decks.value.size)
        val loadedDeck = reloadedRepo.decks.value.first()
        assertEquals("lesson-1", loadedDeck.deckId)
        assertEquals(2, loadedDeck.cards.size)
        assertEquals("Key formula: E = mc² 🚀", loadedDeck.cards[1].text)

        val exported = reloadedRepo.exportJson("lesson-1")
        assertNotNull(exported)
        assertNull(reloadedRepo.exportJson("missing-deck"))

        val importedJson = exported!!
            .replace("\"lesson-1\"", "\"lesson-1-copy\"")
            .replace("\"Lesson 1 — الشرح\"", "\"Lesson 1 Copy\"")
        val importResult = reloadedRepo.importJson(importedJson)
        assertTrue("Expected Ok import but got $importResult", importResult is DeckDecodeResult.Ok)
        assertEquals(2, reloadedRepo.decks.value.size)

        reloadedRepo.deleteDeck("lesson-1")
        val afterDeleteReload = DeckRepository(decksDir)
        assertEquals(1, afterDeleteReload.decks.value.size)
        assertEquals("lesson-1-copy", afterDeleteReload.decks.value.first().deckId)

        // Guard against path traversal in deckId
        val outsideTarget = File(rootDir, "outside-escape.json")
        val traversalImport = afterDeleteReload.importJson(
            """
            {
              "schemaVersion": 1,
              "deckId": "../outside-escape",
              "title": "Traversal Attempt",
              "updatedAt": "2026-12-15T00:00:00Z",
              "cards": []
            }
            """.trimIndent()
        )
        assertTrue(traversalImport is DeckDecodeResult.Error)
        assertFalse(outsideTarget.exists())

        val slashTraversalImport = afterDeleteReload.importJson(
            """
            {
              "schemaVersion": 1,
              "deckId": "nested\\evil",
              "title": "Slash Traversal Attempt",
              "updatedAt": "2026-12-15T00:00:00Z",
              "cards": []
            }
            """.trimIndent()
        )
        assertTrue(slashTraversalImport is DeckDecodeResult.Error)
        assertNull(afterDeleteReload.exportJson("../outside-escape"))

        val saveTraversalFailed = runCatching {
            afterDeleteReload.saveDeck(initialDeck.copy(deckId = "../outside-escape"))
        }.exceptionOrNull()
        assertTrue(saveTraversalFailed is IllegalArgumentException)
        assertFalse(outsideTarget.exists())
    }

    @Test
    fun unicodeDeckIdAndCorruptFilesOnDiskAreHandledSafely() {
        decksDir.mkdirs()
        File(decksDir, "corrupt.json").writeText("{broken-json", Charsets.UTF_8)
        File(decksDir, "leftover.tmp").writeText("partial", Charsets.UTF_8)

        val repo = DeckRepository(decksDir)
        assertTrue(repo.decks.value.isEmpty())

        val unicodeDeck = CalloutDeck(
            deckId = "درس-١",
            title = "Arabic Deck",
            updatedAt = "2026-12-15T00:05:00Z",
            cards = listOf(CalloutCard(id = "u1", text = "النقطة الأولى"))
        )
        repo.saveDeck(unicodeDeck)

        val reloaded = DeckRepository(decksDir)
        assertEquals(1, reloaded.decks.value.size)
        assertEquals("درس-١", reloaded.decks.value.first().deckId)
        assertNotNull(reloaded.exportJson("درس-١"))

        reloaded.deleteDeck("درس-١")
        assertTrue(DeckRepository(decksDir).decks.value.isEmpty())
    }
}
