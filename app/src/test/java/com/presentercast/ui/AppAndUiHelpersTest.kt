package com.presentercast.ui

import com.presentercast.PresenterCastApp
import com.presentercast.decks.CalloutCard
import com.presentercast.decks.CalloutDeck
import com.presentercast.decks.DeckDecodeResult
import com.presentercast.decks.DeckJsonCodec
import com.presentercast.decks.DeckRepository
import com.presentercast.security.LegalPolicyContent
import com.presentercast.security.ProLicenseManager
import com.presentercast.settings.AppSettings
import com.presentercast.settings.ArabicFontStyle
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CameraLayoutMode
import com.presentercast.settings.CardTheme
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
        assertEquals(3, deck.cards.size)
        assertTrue(deck.cards.any { it.text.contains("مرحباً") })
        val tajweedCard = deck.cards.firstOrNull { it.id == "starter-card-3" }
        assertTrue(tajweedCard != null)
        assertEquals("When you see **ن\u06E1** or **tanween** — **ب\u064B ب\u064D ب\u064C**", tajweedCard!!.text)
        assertEquals(CardTheme.TAJWEED_GOLD, tajweedCard.cardTheme)
        assertEquals(CalloutAnimation.FOCUS_PART, tajweedCard.calloutAnimation)
        assertTrue(tajweedCard.loopAnimation)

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

    @Test
    fun launchGateResolverEnforcesSplashTermsAppLockAndNoLockoutFallback() {
        val proKey = ProLicenseManager.generateKey("TEST-LOCK")
        val policyVersion = LegalPolicyContent.CURRENT_POLICY_VERSION

        // 1. Splash always takes precedence while splashDone == false
        assertEquals(
            LaunchGateStage.SPLASH,
            LaunchGateResolver.resolve(
                splashDone = false,
                settings = AppSettings(
                    termsAcceptedVersion = policyVersion,
                    appLockEnabled = true,
                    proLicenseKey = proKey
                ),
                isUnlockedThisSession = false,
                deviceSupportsLock = true
            )
        )

        // 2. Mandatory Terms/Policy Gate blocks until termsAcceptedVersion >= CURRENT_POLICY_VERSION
        assertEquals(
            LaunchGateStage.TERMS_CONSENT,
            LaunchGateResolver.resolve(
                splashDone = true,
                settings = AppSettings(
                    termsAcceptedVersion = policyVersion - 1,
                    appLockEnabled = true,
                    proLicenseKey = proKey
                ),
                isUnlockedThisSession = false,
                deviceSupportsLock = true
            )
        )

        // 3. App Lock activates ONLY when appLockEnabled && Pro unlocked && deviceSupportsLock && !unlocked
        val lockedProSettings = AppSettings(
            termsAcceptedVersion = policyVersion,
            appLockEnabled = true,
            proLicenseKey = proKey
        )
        assertEquals(
            LaunchGateStage.APP_LOCK,
            LaunchGateResolver.resolve(
                splashDone = true,
                settings = lockedProSettings,
                isUnlockedThisSession = false,
                deviceSupportsLock = true
            )
        )

        // 4. Once authenticated this session, proceeds to READY
        assertEquals(
            LaunchGateStage.READY,
            LaunchGateResolver.resolve(
                splashDone = true,
                settings = lockedProSettings,
                isUnlockedThisSession = true,
                deviceSupportsLock = true
            )
        )

        // 5. CRITICAL: No lockout when device has no biometric/PIN enrolled (!deviceSupportsLock)
        assertEquals(
            LaunchGateStage.READY,
            LaunchGateResolver.resolve(
                splashDone = true,
                settings = lockedProSettings,
                isUnlockedThisSession = false,
                deviceSupportsLock = false
            )
        )

        // 6. No lockout when user is Free or has invalid/tampered Pro key (!isPro)
        assertEquals(
            LaunchGateStage.READY,
            LaunchGateResolver.resolve(
                splashDone = true,
                settings = lockedProSettings.copy(proLicenseKey = ""),
                isUnlockedThisSession = false,
                deviceSupportsLock = true
            )
        )
        assertEquals(
            LaunchGateStage.READY,
            LaunchGateResolver.resolve(
                splashDone = true,
                settings = lockedProSettings.copy(proLicenseKey = "SMARTCAST-PRO-AAAAAAAA-BBBBBBBB"),
                isUnlockedThisSession = false,
                deviceSupportsLock = true
            )
        )

        // 7. No lock when appLockEnabled == false
        assertEquals(
            LaunchGateStage.READY,
            LaunchGateResolver.resolve(
                splashDone = true,
                settings = lockedProSettings.copy(appLockEnabled = false),
                isUnlockedThisSession = false,
                deviceSupportsLock = true
            )
        )
    }

    @Test
    fun resetConfigurableSettingsPreservesTermsAcceptanceAndProLicense() {
        val proKey = ProLicenseManager.generateKey("OWNER")
        val customized = AppSettings(
            arabicFontStyle = ArabicFontStyle.SCHEHERAZADE_NEW,
            defaultCalloutAnimation = CalloutAnimation.WORD_SPOTLIGHT,
            calloutLoopAnimation = true,
            cameraLayoutMode = CameraLayoutMode.HALF_TOP,
            cameraSplitFraction = 0.60f,
            termsAcceptedVersion = LegalPolicyContent.CURRENT_POLICY_VERSION,
            appLockEnabled = true,
            proLicenseKey = proKey
        )

        val reset = resetConfigurableSettings(customized)
        assertEquals(ArabicFontStyle.AMIRI_QURAN, reset.arabicFontStyle)
        assertEquals(CalloutAnimation.POP, reset.defaultCalloutAnimation)
        assertFalse(reset.calloutLoopAnimation)
        assertEquals(CameraLayoutMode.BUBBLE, reset.cameraLayoutMode)
        assertEquals(0.45f, reset.cameraSplitFraction, 0.001f)
        assertFalse(reset.appLockEnabled)
        assertEquals(LegalPolicyContent.CURRENT_POLICY_VERSION, reset.termsAcceptedVersion)
        assertEquals(proKey, reset.proLicenseKey)
    }
}
