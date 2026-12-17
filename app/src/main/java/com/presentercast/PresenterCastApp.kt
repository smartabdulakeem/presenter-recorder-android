package com.presentercast

import android.app.Application
import com.presentercast.audio.AudioCaptureCoordinator
import com.presentercast.audio.PcmAudioMixer
import com.presentercast.decks.CalloutCard
import com.presentercast.decks.CalloutDeck
import com.presentercast.decks.DeckRepository
import com.presentercast.decks.toDeckValue
import com.presentercast.overlay.OverlayDependencies
import com.presentercast.overlay.PresenterOverlayService
import com.presentercast.recording.RecordingService
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CardPosition
import com.presentercast.settings.CardTheme
import com.presentercast.settings.SettingsRepository
import java.io.File
import java.time.Instant

/**
 * Single-process application container holding shared PresenterCast repositories and audio engine.
 *
 * Strictly avoids initializing CameraX or MediaPipe at startup so screen-only sessions remain lean.
 */
data class AppContainer(
    val settingsRepository: SettingsRepository,
    val deckRepository: DeckRepository,
    val pcmAudioMixer: PcmAudioMixer,
    val audioCaptureCoordinator: AudioCaptureCoordinator
)

class PresenterCastApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        val settingsRepository = SettingsRepository.createForContext(this)
        val decksDir = File(filesDir, DECKS_DIR_NAME)
        val deckRepository = DeckRepository(decksDir)
        val pcmAudioMixer = PcmAudioMixer()
        val audioCaptureCoordinator = AudioCaptureCoordinator(pcmAudioMixer)

        container = AppContainer(
            settingsRepository = settingsRepository,
            deckRepository = deckRepository,
            pcmAudioMixer = pcmAudioMixer,
            audioCaptureCoordinator = audioCaptureCoordinator
        )

        seedStarterDeckIfNeeded(
            deckRepository = deckRepository,
            seedMarkerFile = File(decksDir, STARTER_SEED_MARKER)
        )

        RecordingService.audioCoordinatorProvider = { container.audioCaptureCoordinator }
        PresenterOverlayService.coordinatorProvider = {
            OverlayDependencies(
                settingsRepository = container.settingsRepository,
                deckRepository = container.deckRepository,
                audioCaptureCoordinator = container.audioCaptureCoordinator
            )
        }
    }

    internal companion object {
        private const val DECKS_DIR_NAME = "decks"
        private const val STARTER_SEED_MARKER = ".starter_deck_seeded_v1"
        internal const val STARTER_DECK_ID = "starter-welcome"

        fun seedStarterDeckIfNeeded(
            deckRepository: DeckRepository,
            seedMarkerFile: File,
            nowIso: String = Instant.now().toString()
        ): Boolean {
            if (deckRepository.decks.value.isNotEmpty() || seedMarkerFile.exists()) {
                return false
            }

            val starterDeck = CalloutDeck(
                schemaVersion = CalloutDeck.CURRENT_SCHEMA_VERSION,
                deckId = STARTER_DECK_ID,
                title = "Quick Start — البداية",
                updatedAt = nowIso,
                cards = listOf(
                    CalloutCard(
                        id = "starter-card-1",
                        text = "Tap the Edge Pill anytime to draw arrows or pop saved notes ✨",
                        position = CardPosition.BOTTOM.toDeckValue(),
                        theme = CardTheme.DARK_GLASS.toDeckValue(),
                        holdSeconds = 4.0f,
                        badge = "Quick Tip"
                    ),
                    CalloutCard(
                        id = "starter-card-2",
                        text = "مرحباً بكم — لاحظ هذه المعادلة المهمة E = mc² 📌",
                        position = CardPosition.TOP.toDeckValue(),
                        theme = CardTheme.ACCENT_PILL.toDeckValue(),
                        holdSeconds = 4.5f,
                        badge = "RTL"
                    ),
                    CalloutCard(
                        id = "starter-card-3",
                        text = "When you see **ن\u06E1** or **tanween** — **ب\u064B ب\u064D ب\u064C**",
                        position = CardPosition.CENTER.toDeckValue(),
                        theme = CardTheme.TAJWEED_GOLD.toDeckValue(),
                        holdSeconds = 5.5f,
                        badge = "Tajweed",
                        animation = CalloutAnimation.FOCUS_PART.toDeckValue(),
                        loopAnimation = true
                    )
                )
            )

            deckRepository.saveDeck(starterDeck)
            runCatching {
                seedMarkerFile.parentFile?.mkdirs()
                seedMarkerFile.writeText("seeded:$nowIso", Charsets.UTF_8)
            }
            return true
        }
    }
}
