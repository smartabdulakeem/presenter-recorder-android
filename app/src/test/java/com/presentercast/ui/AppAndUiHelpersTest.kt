package com.presentercast.ui

import com.presentercast.PresenterCastApp
import com.presentercast.decks.CalloutCard
import com.presentercast.decks.CalloutDeck
import com.presentercast.decks.DeckDecodeResult
import com.presentercast.decks.DeckJsonCodec
import com.presentercast.decks.DeckRepository
import com.presentercast.settings.AppSettings
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppAndUiHelpersTest {

    private lateinit var rootDir: File
    private lateinit var decksDir: File
    private lateinit var seedMarker: File

    @Before
    fun setUp() {
        rootDir = Files.createTempDirectory("presentercast-app-ui-test").toFile()
        decksDir = File(rootDir, "decks")
        seedMarker = File(decksDir, ".starter_deck_seeded_v1")
    }

    @After
    fun tearDown() {
        rootDir.deleteRecursively()
    }

    @Test
    fun starterDeckSeedsOnceAndSurvivesDeckDeletion() {
        val repo = DeckRepository(decksDir)
        assertTrue(repo.decks.value.isEmpty())

        val firstSeeded = PresenterCastApp.seedStarterDeckIfNeeded(
            deckRepository = repo,
            seedMarkerFile = seedMarker,
            nowIso = "2026-12-15T01:00:00Z"
        )
        assertTrue(firstSeeded)
        assertEquals(1, repo.decks.value.size)
        val deck = repo.decks.value.first()
        assertEquals(2, deck.cards.size)
        assertTrue(deck.cards.any { it.text.contains("مرحباً") })

        val roundTrip = DeckJsonCodec.decode(DeckJsonCodec.encode(deck))
        assertTrue(roundTrip is DeckDecodeResult.Ok)

        // Deleting all decks later should not re-seed on next app launch
        repo.deleteDeck(deck.deckId)
        assertTrue(repo.decks.value.isEmpty())

        val secondSeeded = PresenterCastApp.seedStarterDeckIfNeeded(
            deckRepository = repo,
            seedMarkerFile = seedMarker,
            nowIso = "2026-12-15T02:00:00Z"
        )
        assertFalse(secondSeeded)
        assertTrue(repo.decks.value.isEmpty())
    }

    @Test
    fun starterDeckDoesNotOverwriteExistingDecks() {
        val repo = DeckRepository(decksDir)
        repo.saveDeck(
            CalloutDeck(
                deckId = "user-deck",
                title = "Existing",
                updatedAt = "2026-12-15T00:00:00Z",
                cards = listOf(CalloutCard(id = "c1", text = "Hello"))
            )
        )

        val seeded = PresenterCastApp.seedStarterDeckIfNeeded(
            deckRepository = repo,
            seedMarkerFile = seedMarker
        )
        assertFalse(seeded)
        assertEquals(1, repo.decks.value.size)
        assertEquals("user-deck", repo.decks.value.first().deckId)
    }

    @Test
    fun deckMutationsReorderUpsertDeleteAndSanitizeFilenames() {
        val c1 = CalloutCard(id = "c1", text = "One")
        val c2 = CalloutCard(id = "c2", text = "Two")
        val c3 = CalloutCard(id = "c3", text = "Three")
        val initial = listOf(c1, c2, c3)

        assertEquals(listOf(c2, c1, c3), DeckMutations.moveCardUp(initial, 1))
        assertEquals(initial, DeckMutations.moveCardUp(initial, 0))
        assertEquals(listOf(c1, c3, c2), DeckMutations.moveCardDown(initial, 1))
        assertEquals(initial, DeckMutations.moveCardDown(initial, 2))

        val c2Updated = c2.copy(text = "Two Updated")
        assertEquals(listOf(c1, c2Updated, c3), DeckMutations.upsertCard(initial, c2Updated))

        val c4 = CalloutCard(id = "c4", text = "Four")
        assertEquals(listOf(c1, c2, c3, c4), DeckMutations.upsertCard(initial, c4))
        assertEquals(listOf(c1, c3), DeckMutations.removeCard(initial, "c2"))

        assertEquals("Lesson_1", DeckMutations.sanitizeExportFilename("Lesson 1!"))
        assertEquals("presentercast-deck", DeckMutations.sanitizeExportFilename("مرحباً"))
    }

    @Test
    fun defaultSettingColorsAreIncludedInPresetLists() {
        val defaults = AppSettings()
        assertTrue(STROKE_COLOR_PRESETS.any { it.argb == defaults.defaultStrokeColorArgb })
        assertTrue(RING_COLOR_PRESETS.any { it.argb == defaults.cameraRingColorArgb })
        assertTrue(SOLID_BG_COLOR_PRESETS.any { it.argb == defaults.cameraSolidBgColorArgb })
    }

    @Test
    fun presenterLabelSyncStateDoesNotRevertDraftOnBlurWhileEditIsInFlight() {
        val sync = PresenterLabelSyncState(initialPersisted = "Old")

        // User edits and blurs before debounce/DataStore finishes.
        sync.onDraftChanged("New")
        assertEquals("New", sync.commitIfNeeded())
        assertEquals(null, sync.commitIfNeeded())

        // Stale persisted value emitted while DataStore edit is in flight does not revert draft.
        assertFalse(sync.onPersistedChanged(persistedValue = "Old", isFocused = false))
        assertEquals("New", sync.draft)
        assertEquals(null, sync.commitIfNeeded())

        // Committed value arrives cleanly without reverting or re-committing.
        assertFalse(sync.onPersistedChanged(persistedValue = "New", isFocused = false))
        assertEquals("New", sync.draft)

        // Genuine external change (e.g., Reset All Settings) syncs when unfocused.
        assertTrue(sync.onPersistedChanged(persistedValue = "", isFocused = false))
        assertEquals("", sync.draft)
        assertEquals("", sync.lastCommittedValue)
    }

    @Test
    fun presenterLabelSyncStateAbsorbsEarlierInFlightCommitWhenNewerCommitPending() {
        val sync = PresenterLabelSyncState(initialPersisted = "")

        // Debounce commits "Dr.", then user types "Dr. Ali" and blurs immediately.
        sync.onDraftChanged("Dr.")
        assertEquals("Dr.", sync.commitIfNeeded())
        sync.onDraftChanged("Dr. Ali")
        assertEquals("Dr. Ali", sync.commitIfNeeded())

        // Earlier DataStore emission ("Dr.") must NOT revert draft away from "Dr. Ali".
        assertFalse(sync.onPersistedChanged(persistedValue = "Dr.", isFocused = false))
        assertEquals("Dr. Ali", sync.draft)

        // Final commit ("Dr. Ali") settles pending queue cleanly.
        assertFalse(sync.onPersistedChanged(persistedValue = "Dr. Ali", isFocused = false))
        assertEquals("Dr. Ali", sync.draft)

        // Subsequent external Reset applies normally.
        assertTrue(sync.onPersistedChanged(persistedValue = "", isFocused = false))
        assertEquals("", sync.draft)

        // Conflated round-trip ("A" -> "AB" -> "A") followed by external Reset still applies.
        val roundTripSync = PresenterLabelSyncState(initialPersisted = "A")
        roundTripSync.onDraftChanged("AB")
        assertEquals("AB", roundTripSync.commitIfNeeded())
        roundTripSync.onDraftChanged("A")
        assertEquals("A", roundTripSync.commitIfNeeded())
        assertTrue(roundTripSync.onPersistedChanged(persistedValue = "", isFocused = false))
        assertEquals("", roundTripSync.draft)
    }
}
