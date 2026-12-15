# PresenterCast Android Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the standalone, lean native Kotlin Android teaching screen recorder and floating presenter overlay (arrows + Smart Auto-Gesture, multilingual pop-up callout decks/live writer with SFX, customizable smart camera bubble with lazy-loaded MediaPipe background removal, and instant orientation-locked MP4 export).

**Architecture:** Single-process native Kotlin app splitting a persistent `PresenterOverlayService` (`specialUse`, managing 4 separate `WindowManager` windows to comply with Android 12+ untrusted-touch rules) from a per-take `RecordingService` (`mediaProjection` + conditional `microphone`/`camera`, zero-copy hardware `MediaCodec` + PCM dual-audio mixer + timestamp-offset pause/resume). Jetpack Compose powers the main app (Home, Decks, Settings, Onboarding), while a hardware-accelerated `Canvas` overlay and lazy-loaded CameraX + MediaPipe `ImageSegmenter` keep RAM lean.

**Tech Stack:** Kotlin 2.0.21, Gradle 8.10.2, AGP 8.7.3, `compileSdk = 36`, `targetSdk = 35`, `minSdk = 29`, Jetpack Compose (Material 3), DataStore Preferences, `kotlinx.serialization-json`, CameraX, MediaPipe Tasks Vision (`selfie_segmenter.tflite`), Android `MediaProjection`/`MediaCodec`/`MediaMuxer`/`AudioPlaybackCapture`, JUnit 4 + Kotlin Coroutines Test.

**Spec:** [2026-12-14-android-presenter-recorder-design.md](file:///C:/Users/HomePC/.gemini/antigravity/scratch/presenter-recorder-android/docs/superpowers/specs/2026-12-14-android-presenter-recorder-design.md)

## Global Constraints

- **SDK Versions:** `minSdk = 29` (Android 10), `targetSdk = 35` (Android 15), `compileSdk = 36` (matches installed local Android SDK `android-36`).
- **Single-Process Architecture:** One Android process; CameraX and MediaPipe MUST NOT initialize at app launch or during screen-only sessions, and MUST `.close()` immediately when toggled off or switched to `BackgroundMode.ORIGINAL`.
- **Android 12+ Window Separation:** Normal phone interaction keeps ONLY the tiny `WRAP_CONTENT` Edge Pill (plus optional `WRAP_CONTENT` Camera Bubble / Pop-Up Card); the full-screen `MATCH_PARENT` Annotation Canvas is attached ONLY during Annotate Mode and detaches on exit.
- **Orientation Locked at Record Start:** Zero-copy `MediaProjection -> VirtualDisplay -> MediaCodec` pipeline locks H.264 dimensions to start orientation (no OpenGL rotation compositor in v1).
- **Direct APK Distribution:** Offline-first, zero accounts/telemetry, direct `.mp4` export to `Movies/PresenterCast/` via `MediaStore`, plus Android 13+ "Restricted Settings" 2-step overlay permission guide.
- **Clean Permissive Licensing:** Apache 2.0 / MIT / BSD dependencies only; no GPL code.
- **Portable Deck Schema (`v1`):** UTF-8 JSON with `schemaVersion = 1`, preserving all Unicode/RTL/BiDi/CJK/emoji scripts cleanly.
- **No Printing & No Built-In Video Editor:** Option A instant clean MP4 export only.

## Review Focus

1. **Android 12+ swallowed touches on Annotate Mode exit:** Exiting Annotate Mode while temporary arrows are still fading MUST trigger a fast fade and detach the full-screen canvas window so underlying PDF/app taps are never dropped. *(Pinned in Task 7.)*
2. **Manual pause overwritten by Auto-Pause menu resume:** Opening and closing the Saved Notes drawer or Quick Bar while the user has *manually* paused recording MUST NOT accidentally resume recording. *(Pinned in Task 7.)*
3. **Mixed RTL/BiDi & external/corrupt JSON deck imports:** Importing a Desktop-edited JSON deck with mixed Arabic/English/emojis and extra forward-compatible fields must succeed without losing text direction; unsupported `schemaVersion` or blank card text must fail cleanly with a typed error. *(Pinned in Task 2.)*
4. **Screen-edge Smart Circle-Arrow clipping & degenerate strokes:** Drawing a circle near a screen edge must attach the optional pointer arrow on the side with the most open screen space; 0-point or single-point strokes must never divide by zero or produce `NaN`. *(Pinned in Task 3.)*
5. **Audio PCM overflow clipping & MediaPipe GPU delegate failure:** Mixing loud mic + internal audio + SFX simultaneously must saturate cleanly to `Short.MIN_VALUE..Short.MAX_VALUE` without wrap-around distortion; GPU delegate init failure on budget Android devices must fall back silently to CPU delegate without crashing. *(Pinned in Tasks 4 & 6.)*

---

## File Structure

```text
presenter-recorder-android/
├── settings.gradle.kts, build.gradle.kts, gradle.properties, gradlew, gradlew.bat
├── gradle/wrapper/gradle-wrapper.properties, gradle-wrapper.jar
└── app/
    ├── build.gradle.kts
    ├── src/main/
    │   ├── AndroidManifest.xml
    │   ├── assets/selfie_segmenter.tflite
    │   ├── res/values/strings.xml, themes.xml
    │   └── java/com/presentercast/
    │       ├── PresenterCastApp.kt                       # Manual DI container (AppContainer)
    │       ├── settings/
    │       │   ├── AppSettings.kt                        # All 4 Settings sections + enums + clamp()
    │       │   └── SettingsRepository.kt                 # DataStore-backed reactive settings
    │       ├── decks/
    │       │   ├── CalloutDeckModels.kt                  # v1 @Serializable JSON models
    │       │   ├── DeckJsonCodec.kt                      # Encode/decode + schema validation
    │       │   └── DeckRepository.kt                     # File-backed CRUD + JSON import/export
    │       ├── annotation/
    │       │   ├── AnnotationModels.kt                   # Tools, StrokePoint, RecognizedShape, ActiveAnnotation
    │       │   ├── SpringTrailFilter.kt                  # Exponential/spring trailing smoother
    │       │   ├── SmartGestureClassifier.kt             # Zero-AI <1ms geometric shape recognizer
    │       │   └── AnnotationStateController.kt          # Fade timers, Pin mode, Undo/Clear, quick-exit
    │       ├── audio/
    │       │   ├── SfxSynthesizer.kt                     # Pure-Kotlin 48kHz PCM pop/whoosh/snap synth
    │       │   ├── PcmAudioMixer.kt                      # Saturating Int16 mixer + RMS voice level
    │       │   └── AudioCaptureCoordinator.kt            # AudioRecord + AudioPlaybackCapture + AAC feed
    │       ├── recording/
    │       │   ├── RecordingConfig.kt                    # Resolution/FPS/Bitrate/Orientation-lock math
    │       │   ├── PauseOffsetClock.kt                   # Monotonic PTS adjustment across pause/resume
    │       │   ├── MediaStoreVideoTarget.kt              # Scoped Storage Movies/PresenterCast/ MP4 writer
    │       │   ├── ScreenRecorderEngine.kt               # MediaProjection -> VirtualDisplay -> MediaCodec -> MediaMuxer
    │       │   ├── ProjectionConsentActivity.kt          # Transparent trampoline Activity for per-take token
    │       │   └── RecordingService.kt                   # mediaProjection FGS + notification + Share/Open
    │       ├── camera/
    │       │   ├── CameraBubbleModels.kt                 # Shapes, sizes, smart ring styles, bg modes
    │       │   ├── SegmentationPipeline.kt               # Lazy MediaPipe GPU->CPU segmenter + buffer pool
    │       │   ├── CameraBubbleOverlayView.kt            # Clipped camera + smart ring + RTL presenter badge
    │       │   └── CameraOverlayController.kt            # Lazy CameraX lifecycle binding + teardown
    │       ├── overlay/
    │       │   ├── OverlaySessionCoordinator.kt          # State machine: pill, annotate, auto-pause, detach
    │       │   ├── EdgePillView.kt                       # Tiny WRAP_CONTENT edge pill + Quick Bar
    │       │   ├── AnnotationOverlayView.kt              # 60/120Hz Canvas + Exit/Undo/Clear/Pin strip
    │       │   ├── PopUpCalloutView.kt                   # Spring multilingual BiDi/RTL card + dismiss
    │       │   ├── LiveWriterActivity.kt                 # Translucent keyboard sheet for live callout entry
    │       │   └── PresenterOverlayService.kt            # specialUse FGS owning all 4 WindowManager windows
    │       └── ui/
    │           ├── MainActivity.kt                       # Compose host + NavHost
    │           ├── HomeScreen.kt                         # Launchpad + Android 13+ 2-step APK onboarding
    │           ├── DecksScreen.kt                        # Deck/card editor + SAF JSON import/export
    │           └── SettingsScreen.kt                     # All 4 grouped Settings sections
    └── src/test/java/com/presentercast/
        ├── settings/AppSettingsTest.kt
        ├── decks/DeckJsonCodecTest.kt, DeckRepositoryTest.kt
        ├── annotation/SpringTrailFilterTest.kt, SmartGestureClassifierTest.kt, AnnotationStateControllerTest.kt
        ├── audio/SfxSynthesizerTest.kt, PcmAudioMixerTest.kt
        ├── recording/RecordingConfigTest.kt, PauseOffsetClockTest.kt
        ├── camera/SegmentationPipelineTest.kt
        └── overlay/OverlaySessionCoordinatorTest.kt
```

---

### Task 1: Project Scaffold, Manifest Permissions & Settings Store

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/wrapper/gradle-wrapper.properties`, `gradlew`, `gradlew.bat`
- Create: `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values/themes.xml`
- Create: `app/src/main/java/com/presentercast/settings/AppSettings.kt`
- Create: `app/src/main/java/com/presentercast/settings/SettingsRepository.kt`
- Test: `app/src/test/java/com/presentercast/settings/AppSettingsTest.kt`

**Interfaces:**
- Consumes: None (project root)
- Produces:
  - `data class AppSettings(...)` with `fun clamped(): AppSettings`
  - Enums: `TrailFeel` (`OFF`, `SUBTLE`, `SILKY`), `CardTheme` (`DARK_GLASS`, `LIGHT_CARD`, `ACCENT_PILL`), `CardPosition` (`TOP`, `CENTER`, `BOTTOM`), `SfxStyle` (`CRISP_POP`, `SOFT_POP`, `WHOOSH`, `OFF`), `CameraShape` (`CIRCLE`, `BOX`, `PORTRAIT_CAPSULE`, `BORDERLESS_CUTOUT`), `CameraSizePreset` (`SMALL`, `MEDIUM`, `LARGE`), `CameraRingStyle` (`NONE`, `SOLID`, `GRADIENT_GLOW`, `VOICE_REACTIVE`), `BackgroundMode` (`ORIGINAL`, `CUTOUT`, `SOLID_COLOR`, `BLUR`), `CameraResolution` (`P480`, `P720`), `OrientationMode` (`LOCK_CURRENT`, `FORCE_PORTRAIT`, `FORCE_LANDSCAPE`), `VideoResolution` (`P720`, `P1080`), `BitratePreset` (`LIGHT`, `BALANCED`, `CRISP`), `AudioMode` (`MIC_INTERNAL_SFX`, `MIC_SFX`, `MIC_ONLY`, `INTERNAL_ONLY`, `MUTE`), `EdgeSide` (`LEFT`, `RIGHT`)
  - `class SettingsRepository(private val dataStore: DataStore<Preferences>)` exposing `val settings: Flow<AppSettings>` and `suspend fun update(transform: (AppSettings) -> AppSettings)`

- [ ] **Step 1: Initialize git repo & Gradle Android project scaffold**

Initialize git in `C:\Users\HomePC\.gemini\antigravity\scratch\presenter-recorder-android` (commit the approved spec first). Create Gradle wrapper (`8.10.2`), root `build.gradle.kts` (AGP `8.7.3`, Kotlin `2.0.21`, Kotlin Compose plugin, `kotlinx.serialization`), and `app/build.gradle.kts` with `applicationId = "com.presentercast"`, `minSdk = 29`, `targetSdk = 35`, `compileSdk = 36`, Compose Material 3, DataStore Preferences, `kotlinx-serialization-json`, CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`), MediaPipe `tasks-vision`, and test deps (`junit:junit:4.13.2`, `kotlinx-coroutines-test`). Declare all required permissions and foreground service types in `app/src/main/AndroidManifest.xml` (`SYSTEM_ALERT_WINDOW`, `RECORD_AUDIO`, `CAMERA`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_CAMERA`).

- [ ] **Step 2: Write the failing tests for `AppSettings` & `SettingsRepository`**

Create `app/src/test/java/com/presentercast/settings/AppSettingsTest.kt`:
```kotlin
class AppSettingsTest {
    @Test fun defaultsMatchApprovedSpec() {
        val s = AppSettings()
        assertEquals(2.0f, s.fadeHoldSeconds, 0.001f)
        assertEquals(TrailFeel.SILKY, s.trailFeel)
        assertTrue(s.smartAutoGestureEnabled)
        assertTrue(s.autoPauseWhileTyping)
        assertTrue(s.autoPauseOnMenu)
        assertEquals(BackgroundMode.ORIGINAL, s.cameraBackgroundMode)
        assertEquals(OrientationMode.LOCK_CURRENT, s.orientationMode)
        assertEquals(AudioMode.MIC_INTERNAL_SFX, s.audioMode)
        assertEquals(3, s.countdownSeconds)
    }

    @Test fun clampedEnforcesSpecBounds() {
        val raw = AppSettings(
            fadeHoldSeconds = 99f,
            calloutHoldSeconds = 0.2f,
            edgePillOpacity = 0.05f,
            cameraFpsCap = 120,
            videoFps = 15,
            countdownSeconds = 9
        ).clamped()
        assertEquals(10.0f, raw.fadeHoldSeconds, 0.001f)
        assertEquals(2.0f, raw.calloutHoldSeconds, 0.001f)
        assertEquals(0.2f, raw.edgePillOpacity, 0.001f)
        assertEquals(30, raw.cameraFpsCap)
        assertEquals(30, raw.videoFps)
        assertEquals(5, raw.countdownSeconds)
    }

    @Test fun repositoryPersistsAndReloadsUpdatedSettings() = runTest {
        val tmp = File.createTempFile("settings", ".preferences_pb").apply { delete() }
        val repo = SettingsRepository.createForFile(tmp, backgroundScope)
        repo.update { it.copy(fadeHoldSeconds = 4.5f, cameraShape = CameraShape.BOX, presenterLabel = "Dr. Ali") }
        val loaded = repo.settings.first()
        assertEquals(4.5f, loaded.fadeHoldSeconds, 0.001f)
        assertEquals(CameraShape.BOX, loaded.cameraShape)
        assertEquals("Dr. Ali", loaded.presenterLabel)
        tmp.delete()
    }
}
```

- [ ] **Step 3: Run test to verify it fails**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.settings.AppSettingsTest"`
Expected: FAIL with unresolved reference `AppSettings` / `SettingsRepository`.

- [ ] **Step 4: Implement `AppSettings.kt` and `SettingsRepository.kt`**

Implement `AppSettings` covering all 4 Settings sections from Spec Section 5.6 (Arrows & Gestures, Pop-Up Writer & Decks, Camera & Background, Recording & Overlay), with `clamped()` clamping `fadeHoldSeconds` to `1.0f..10.0f`, `calloutHoldSeconds` to `2.0f..10.0f`, `edgePillOpacity` to `0.2f..1.0f`, `cameraFpsCap` to `{24, 30}`, `videoFps` to `{30, 60}`, `countdownSeconds` to `{0, 3, 5}`. Implement `SettingsRepository` storing serialized JSON in a single `stringPreferencesKey("app_settings_json")` with safe fallback to `AppSettings()` on missing/corrupt data.

- [ ] **Step 5: Run test to verify it passes**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.settings.AppSettingsTest"`
Expected: PASS (3 tests passing).

- [ ] **Step 6: Commit**

```powershell
git add -A
git commit -m "feat: scaffold Android project, manifest permissions, and SettingsRepository"
```

---

### Task 2: Portable Callout Deck Schema (`v1` JSON) & Deck Repository

**Files:**
- Create: `app/src/main/java/com/presentercast/decks/CalloutDeckModels.kt`
- Create: `app/src/main/java/com/presentercast/decks/DeckJsonCodec.kt`
- Create: `app/src/main/java/com/presentercast/decks/DeckRepository.kt`
- Test: `app/src/test/java/com/presentercast/decks/DeckJsonCodecTest.kt`
- Test: `app/src/test/java/com/presentercast/decks/DeckRepositoryTest.kt`

**Interfaces:**
- Consumes: `CardPosition`, `CardTheme` from Task 1 (`com.presentercast.settings`)
- Produces:
  - `@Serializable data class CalloutCard(val id: String, val text: String, val position: String = "bottom", val theme: String = "dark_glass", val holdSeconds: Float? = null, val badge: String? = null)`
  - `@Serializable data class CalloutDeck(val schemaVersion: Int = 1, val deckId: String, val title: String, val updatedAt: String, val cards: List<CalloutCard>)`
  - `sealed class DeckDecodeResult { data class Ok(val deck: CalloutDeck) : DeckDecodeResult(); data class Error(val reason: String) : DeckDecodeResult() }`
  - `object DeckJsonCodec { fun encode(deck: CalloutDeck): String; fun decode(json: String): DeckDecodeResult }`
  - `class DeckRepository(private val decksDir: File)` exposing `val decks: StateFlow<List<CalloutDeck>>`, `fun saveDeck(deck: CalloutDeck)`, `fun deleteDeck(deckId: String)`, `fun appendCard(deckId: String, card: CalloutCard)`, `fun importJson(json: String): DeckDecodeResult`, `fun exportJson(deckId: String): String?`

- [ ] **Step 1: Write failing tests for `DeckJsonCodec` & `DeckRepository` (including Review Focus #3)**

Create `DeckJsonCodecTest.kt` and `DeckRepositoryTest.kt`:
- `encodeAndDecodePreservesV1SchemaAndMultilingualBidiText`: round-trips Arabic + English + numbers + CJK + emojis (`"مرحباً — Notice formula #1 重要 🔥"`), asserts encoded JSON contains `"schemaVersion":1`, `"deckId"`, `"title"`, `"updatedAt"`, `"cards"`.
- `decodeIgnoresUnknownForwardCompatibleFields`: decodes a Desktop-exported `schemaVersion: 1` JSON containing an extra `"desktopShortcut": "Ctrl+1"` field -> `DeckDecodeResult.Ok`.
- `decodeRejectsUnsupportedSchemaVersionAndBlankCards`: rejects `schemaVersion: 99`, malformed JSON, and a card with whitespace-only `text` -> `DeckDecodeResult.Error`.
- `repositoryCrudAndAppendCardPersistAcrossReload`: creates deck, appends live card, reloads new `DeckRepository(tempDir)`, verifies persistence, then deletes deck.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.decks.*"`
Expected: FAIL with unresolved references.

- [ ] **Step 3: Implement `CalloutDeckModels.kt`, `DeckJsonCodec.kt`, and `DeckRepository.kt`**

Use `Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }`. Validate `schemaVersion == 1`, `deckId.isNotBlank()`, `title.isNotBlank()`, and `cards.none { it.text.isBlank() }`. Store one UTF-8 `<deckId>.json` per deck in `decksDir` using atomic write-temp-then-rename.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.decks.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/presentercast/decks app/src/test/java/com/presentercast/decks
git commit -m "feat: add v1 portable multilingual callout deck codec and repository"
```

---

### Task 3: Smooth Trail Physics, Smart Auto-Gesture Classifier & Annotation State

**Files:**
- Create: `app/src/main/java/com/presentercast/annotation/AnnotationModels.kt`
- Create: `app/src/main/java/com/presentercast/annotation/SpringTrailFilter.kt`
- Create: `app/src/main/java/com/presentercast/annotation/SmartGestureClassifier.kt`
- Create: `app/src/main/java/com/presentercast/annotation/AnnotationStateController.kt`
- Test: `app/src/test/java/com/presentercast/annotation/SpringTrailFilterTest.kt`
- Test: `app/src/test/java/com/presentercast/annotation/SmartGestureClassifierTest.kt`
- Test: `app/src/test/java/com/presentercast/annotation/AnnotationStateControllerTest.kt`

**Interfaces:**
- Consumes: `TrailFeel` from Task 1 (`com.presentercast.settings`)
- Produces:
  - `data class StrokePoint(val x: Float, val y: Float, val timeMs: Long)`
  - `data class BoundsF(val left: Float, val top: Float, val right: Float, val bottom: Float)`
  - `enum class AnnotationTool { SMART_AUTO, STRAIGHT_ARROW, CURVED_ARROW, CIRCLE_ARROW, CIRCLE_OVAL, UNDERLINE, HIGHLIGHTER, BOX, DOUBLE_ARROW, SPOTLIGHT, STEP_BADGE, CHECK_STAMP, CROSS_STAMP }`
  - `sealed class RecognizedShape` (`PulseRing`, `CircleOval`, `CircleWithArrow`, `HighlightBox`, `Underline`, `StraightArrow`, `CurvedArrow`, `DoubleArrow`, `HighlighterStroke`, `Spotlight`, `StepBadge`, `CheckStamp`, `CrossStamp`, `FreehandStroke`)
  - `class SpringTrailFilter(private val feel: TrailFeel)` with `fun reset(x: Float, y: Float, timeMs: Long)`, `fun advance(targetX: Float, targetY: Float, nowMs: Long): StrokePoint`
  - `object SmartGestureClassifier { fun classify(points: List<StrokePoint>, screenWidth: Float, screenHeight: Float, density: Float, autoAttachArrowToCircle: Boolean): RecognizedShape }`
  - `class AnnotationStateController(...)` with `fun addShape(shape: RecognizedShape, colorArgb: Int, strokeWidthPx: Float, nowMs: Long, pinned: Boolean, holdSeconds: Float)`, `fun undo()`, `fun clearAll()`, `fun beginQuickExit(nowMs: Long)`, `fun tick(nowMs: Long): List<RenderableAnnotation>`, `fun nextStepNumber(): Int`, `fun resetStepCounter()`

- [ ] **Step 1: Write failing tests for trail filter, classifier, and state controller (including Review Focus #4)**

Tests to write:
- `SpringTrailFilterTest`:
  - `offModeMatchesTargetImmediately`
  - `silkyModeTrailsBehindTargetAndConvergesSmoothly`: steps at 16ms intervals moving right by 100px; verifies filtered `x` lags behind `targetX` initially and converges within 250ms without overshoot.
- `SmartGestureClassifierTest`:
  - `tinyTapRecognizesAsPulseRing` (< 18dp movement)
  - `closedLoopRecognizesAsCircleOvalOrCircleWithArrow`: generates 24-point circle; verifies `CircleOval` when `autoAttachArrowToCircle = false` and `CircleWithArrow` when `true`.
  - `circleNearRightEdgeAttachesArrowFromLeftOpenSpace`: circle centered near `x = 1000` on `1080x2400` screen -> arrow tail starts strictly to the left (`arrowStartX < centerX`) and inside `0..1080`.
  - `fourCornerClosedPathRecognizesAsHighlightBox`
  - `horizontalStrokeRecognizesAsUnderline`
  - `diagonalStrokeRecognizesAsStraightArrow` and `arcedStrokeRecognizesAsCurvedArrow`
  - `degenerateZeroOrSinglePointNeverProducesNaN`: empty list and identical-coordinate list return safe `PulseRing` or `FreehandStroke` with finite coordinates.
- `AnnotationStateControllerTest`:
  - `autoFadeHoldsThenFadesOver350MsAndRemoves`: checks alpha == 1f during hold (`2.0s`), ~0.5f halfway through 350ms fade, and removed after `2350ms`.
  - `pinnedAnnotationPersistsUntilUndoOrClear`
  - `quickExitFadesAllAnnotationsWithin200Ms`
  - `stepCounterIncrementsAndResets`

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.annotation.*"`
Expected: FAIL with unresolved references.

- [ ] **Step 3: Implement `AnnotationModels.kt`, `SpringTrailFilter.kt`, `SmartGestureClassifier.kt`, and `AnnotationStateController.kt`**

Key geometry details:
- `SpringTrailFilter`: exponential smoothing `alpha = 1 - exp(-dtMs / tauMs)` with `tauMs = 0f` (`OFF`), `45f` (`SUBTLE`), `110f` (`SILKY`).
- `SmartGestureClassifier`: compute path length, bounding box, start-to-end distance `closureDist`, horizontal aspect ratio `w / max(h, 1f)`, curvature (max perpendicular distance from chord / chord length), and Douglas-Peucker simplified vertex count (`4..5` sharp corners for `HighlightBox`). For `CircleWithArrow`, compare open margins `(left, right, top, bottom)` and place the arrow tail in the side with maximum margin clamped inside screen padding.
- `AnnotationStateController`: pure timestamp-driven list (no Android `Handler` inside controller), 350ms normal fade-out, 200ms quick-exit fade-out.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.annotation.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/presentercast/annotation app/src/test/java/com/presentercast/annotation
git commit -m "feat: implement smooth trail filter, Smart Auto-Gesture classifier, and annotation lifecycle"
```

---

### Task 4: Synthesized Pop/Whoosh SFX & PCM Dual-Audio Mixer

**Files:**
- Create: `app/src/main/java/com/presentercast/audio/SfxSynthesizer.kt`
- Create: `app/src/main/java/com/presentercast/audio/PcmAudioMixer.kt`
- Create: `app/src/main/java/com/presentercast/audio/AudioCaptureCoordinator.kt`
- Test: `app/src/test/java/com/presentercast/audio/SfxSynthesizerTest.kt`
- Test: `app/src/test/java/com/presentercast/audio/PcmAudioMixerTest.kt`

**Interfaces:**
- Consumes: `AudioMode`, `SfxStyle` from Task 1 (`com.presentercast.settings`)
- Produces:
  - `object SfxSynthesizer { const val SAMPLE_RATE = 48_000; fun synthesize(style: SfxStyle): ShortArray }`
  - `class PcmAudioMixer(private val sampleRate: Int = 48_000)` with `fun enqueueSfx(samples: ShortArray, gain: Float = 0.8f)`, `fun mixFrame(mic: ShortArray?, internal: ShortArray?, out: ShortArray, mode: AudioMode, includeSfx: Boolean): Float` *(returns normalized mic RMS `0f..1f` for Voice-Reactive Camera Ring)*
  - `class AudioCaptureCoordinator(private val mixer: PcmAudioMixer)` with `fun start(mediaProjection: MediaProjection?, mode: AudioMode, includeSfx: Boolean, onEncodedFrame: (ByteArray, Long) -> Unit)`, `fun triggerSfx(style: SfxStyle, volume: Float)`, `val micVoiceLevel: StateFlow<Float>`, `fun setPaused(paused: Boolean)`, `fun stop()`

- [ ] **Step 1: Write failing tests for `SfxSynthesizer` & `PcmAudioMixer` (including Review Focus #5)**

Tests to write:
- `SfxSynthesizerTest`:
  - `synthesizesNonEmptyBoundedPcmForEachActiveStyle`: `CRISP_POP`, `SOFT_POP`, `WHOOSH` return non-empty `ShortArray` (40–180ms at 48kHz), `OFF` returns empty array.
- `PcmAudioMixerTest`:
  - `saturatesLoudSignalsWithoutInt16WrapAround`: sums `Short.MAX_VALUE` mic + `Short.MAX_VALUE` internal + `Short.MAX_VALUE` SFX -> output is exactly `Short.MAX_VALUE` (never negative wrap-around).
  - `respectsAllFiveAudioModesAndIncludeSfxFlag`: verifies `MIC_ONLY` excludes internal/SFX, `INTERNAL_ONLY` excludes mic, `MUTE` zeros output, `MIC_SFX` injects queued SFX cleanly even when mic is silent.
  - `returnsNormalizedMicRmsLevelForVoiceRing`: silent mic returns `0f`; loud mic tone returns `> 0.3f` and `<= 1.0f`.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.audio.*"`
Expected: FAIL with unresolved references.

- [ ] **Step 3: Implement `SfxSynthesizer.kt`, `PcmAudioMixer.kt`, and `AudioCaptureCoordinator.kt`**

`SfxSynthesizer`: generate short pitch-swept sine/noise envelopes in pure Kotlin (`CRISP_POP`: 70ms 380Hz->920Hz pop; `SOFT_POP`: 90ms 260Hz->520Hz mellow pop; `WHOOSH`: 140ms filtered noise swell).
`PcmAudioMixer`: lock-free/synchronized active SFX cursor queue, `Int` accumulation clamped to `Short.MIN_VALUE..Short.MAX_VALUE`, mic RMS computed from raw mic frame.
`AudioCaptureCoordinator`: captures `AudioRecord` (mic) and Android 10+ `AudioPlaybackCaptureConfiguration` (internal, catching `SecurityException`/`UnsupportedOperationException` gracefully), plays SFX locally via `AudioTrack` low-latency buffer so creator hears it, and feeds mixed frames into AAC `MediaCodec` (`audio/mp4a-latm`, 48kHz mono, 128kbps).

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.audio.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/presentercast/audio app/src/test/java/com/presentercast/audio
git commit -m "feat: add synthesized pop/whoosh SFX and saturating PCM dual-audio mixer"
```

---

### Task 5: Orientation-Locked Hardware `MediaCodec` Recorder & Seamless Pause/Resume

**Files:**
- Create: `app/src/main/java/com/presentercast/recording/RecordingConfig.kt`
- Create: `app/src/main/java/com/presentercast/recording/PauseOffsetClock.kt`
- Create: `app/src/main/java/com/presentercast/recording/MediaStoreVideoTarget.kt`
- Create: `app/src/main/java/com/presentercast/recording/ScreenRecorderEngine.kt`
- Create: `app/src/main/java/com/presentercast/recording/ProjectionConsentActivity.kt`
- Create: `app/src/main/java/com/presentercast/recording/RecordingService.kt`
- Test: `app/src/test/java/com/presentercast/recording/RecordingConfigTest.kt`
- Test: `app/src/test/java/com/presentercast/recording/PauseOffsetClockTest.kt`

**Interfaces:**
- Consumes: `AppSettings`, `OrientationMode`, `VideoResolution`, `BitratePreset` (Task 1); `AudioCaptureCoordinator` (Task 4)
- Produces:
  - `data class ResolvedVideoSpec(val width: Int, val height: Int, val fps: Int, val bitrateBps: Int)`
  - `object RecordingConfig { fun resolve(settings: AppSettings, displayWidth: Int, displayHeight: Int): ResolvedVideoSpec }`
  - `class PauseOffsetClock` with `fun start(nowUs: Long)`, `fun pause(nowUs: Long)`, `fun resume(nowUs: Long)`, `fun isPaused(): Boolean`, `fun adjustPtsUs(rawUs: Long): Long?`
  - `enum class RecordingState { IDLE, COUNTDOWN, RECORDING, PAUSED }`
  - `class RecordingService : Service()` exposing static `Intent` builders (`startTakeIntent`, `pauseIntent`, `resumeIntent`, `stopTakeIntent`) and `companion object { val state: StateFlow<RecordingState>; val lastSavedUri: StateFlow<Uri?> }`
  - `class ProjectionConsentActivity : ComponentActivity()` (transparent trampoline requesting `MediaProjectionManager.createScreenCaptureIntent()` and forwarding `resultCode`/`data` to `RecordingService`)

- [ ] **Step 1: Write failing tests for `RecordingConfig` & `PauseOffsetClock`**

Tests to write:
- `RecordingConfigTest`:
  - `locksPortraitOrLandscapeWithEvenH264Dimensions`: `1080x2400` display with `P720` + `LOCK_CURRENT` -> `720 x 1600` (both divisible by 2, portrait preserved); `FORCE_LANDSCAPE` swaps to `1600 x 720`.
  - `oddDisplayAspectRoundsDownToEvenDimensions`: `1081x2341` resolves to even `width % 2 == 0` and `height % 2 == 0`.
  - `bitratePresetsMapAppropriatelyFor720pAnd1080p`: `LIGHT < BALANCED < CRISP`.
- `PauseOffsetClockTest`:
  - `adjustPtsProducesContinuousMonotonicTimestampsAcrossMultiplePauses`: starts at `1_000_000us`, pauses `2_000_000us..5_000_000us` (3s pause), resumes -> frame at `5_100_000us` adjusts to `2_100_000us`; returns `null` while paused; second pause accumulates cleanly.
  - `repeatedPauseOrResumeIsIdempotent`

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.recording.*"`
Expected: FAIL with unresolved references.

- [ ] **Step 3: Implement `RecordingConfig.kt`, `PauseOffsetClock.kt`, `MediaStoreVideoTarget.kt`, `ScreenRecorderEngine.kt`, `ProjectionConsentActivity.kt`, and `RecordingService.kt`**

Key details:
- `MediaStoreVideoTarget`: inserts pending row in `MediaStore.Video.Media.EXTERNAL_CONTENT_URI` with `RELATIVE_PATH = Environment.DIRECTORY_MOVIES + "/PresenterCast"`, opens `ParcelFileDescriptor` for `MediaMuxer`, clears `IS_PENDING = 0` on stop (or deletes row on empty/failed take).
- `ScreenRecorderEngine`: zero-copy `MediaProjection.createVirtualDisplay(...)` feeding `MediaCodec.createInputSurface()`; hardware `video/avc` encoder drains asynchronously using `PauseOffsetClock` to drop frames while paused and adjust PTS on resume; coordinates with `AudioCaptureCoordinator` to mux video + audio cleanly.
- `RecordingService`: calls `startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION [or microphone])` strictly before obtaining `MediaProjection` (Android 14+ requirement); runs optional `settings.countdownSeconds` (`0`, `3`, or `5` seconds in `RecordingState.COUNTDOWN`) before opening the encoder; posts completion notification with **Open** and **Share** `PendingIntent`s; does NOT tear down `PresenterOverlayService`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.recording.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/presentercast/recording app/src/test/java/com/presentercast/recording
git commit -m "feat: add orientation-locked hardware MediaCodec recorder and seamless pause/resume"
```

---

### Task 6: Lazy-Loaded CameraX + MediaPipe Background Removal & Smart Camera Bubble

**Files:**
- Create: `app/src/main/assets/selfie_segmenter.tflite` *(download official MediaPipe `< 1 MB` landscape/general selfie segmenter `.tflite` model)*
- Create: `app/src/main/java/com/presentercast/camera/CameraBubbleModels.kt`
- Create: `app/src/main/java/com/presentercast/camera/SegmentationPipeline.kt`
- Create: `app/src/main/java/com/presentercast/camera/CameraBubbleOverlayView.kt`
- Create: `app/src/main/java/com/presentercast/camera/CameraOverlayController.kt`
- Test: `app/src/test/java/com/presentercast/camera/SegmentationPipelineTest.kt`

**Interfaces:**
- Consumes: `AppSettings`, `CameraShape`, `CameraSizePreset`, `CameraRingStyle`, `BackgroundMode`, `CameraResolution` (Task 1); `micVoiceLevel: StateFlow<Float>` (Task 4)
- Produces:
  - `interface MaskSegmenter : AutoCloseable { fun segmentMask(argbPixels: IntArray, width: Int, height: Int): FloatArray }`
  - `class SegmentationPipeline(private val gpuFactory: () -> MaskSegmenter, private val cpuFactory: () -> MaskSegmenter)` with `fun setBackgroundMode(mode: BackgroundMode)`, `fun processFrame(argb: IntArray, width: Int, height: Int, solidBgColor: Int, outArgb: IntArray)`, `val isModelLoaded: Boolean`, `val usingCpuFallback: Boolean`, `fun release()`
  - `class CameraOverlayController(private val context: Context, private val windowManager: WindowManager)` with `fun enable(settings: AppSettings, voiceLevel: StateFlow<Float>)`, `fun updateSettings(settings: AppSettings)`, `fun disable()`, `val isEnabled: StateFlow<Boolean>`

- [ ] **Step 1: Bundle official `< 1 MB` `selfie_segmenter.tflite` model asset**

Download Google's Apache-2.0 MediaPipe `selfie_segmenter.tflite` (landscape 144×256 or general 256×256, `< 1 MB`) into `app/src/main/assets/selfie_segmenter.tflite` and verify file size `< 1_500_000` bytes.

- [ ] **Step 2: Write failing tests for `SegmentationPipeline` (including Review Focus #5)**

Create `SegmentationPipelineTest.kt`:
- `neverLoadsModelWhenOriginalMode`: calling `processFrame` with `BackgroundMode.ORIGINAL` passes pixels through unmodified and asserts `isModelLoaded == false` and factory invoke count == `0`.
- `lazyLoadsOnceOnCutoutAndClosesImmediatelyWhenDisabledOrSetToOriginal`: switching to `CUTOUT` invokes `gpuFactory` once (`isModelLoaded == true`), applies alpha mask (`0f -> transparent`, `1f -> opaque`), switching back to `ORIGINAL` or calling `release()` invokes `.close()` and sets `isModelLoaded == false`.
- `fallsBackSilentlyToCpuDelegateWhenGpuDelegateThrows`: `gpuFactory` throws `RuntimeException("GPU unsupported")` -> `SegmentationPipeline` catches it, invokes `cpuFactory`, sets `usingCpuFallback == true`, and segments frames without throwing.
- `temporalMaskSmoothingReducesSingleFrameFlicker`: sudden `1.0f -> 0.0f` drop blends smoothly using exponential temporal factor rather than hard snapping.
- `solidColorModeReplacesBackgroundPixels`: mask `0f` pixels become `solidBgColor` while mask `1f` pixels retain foreground.

- [ ] **Step 3: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.camera.*"`
Expected: FAIL with unresolved references.

- [ ] **Step 4: Implement `CameraBubbleModels.kt`, `SegmentationPipeline.kt`, `CameraBubbleOverlayView.kt`, and `CameraOverlayController.kt`**

Key details:
- `SegmentationPipeline`: temporal smoothing (`0.65 * current + 0.35 * prev`) + soft edge feathering (`smoothstep(0.35f, 0.65f, mask)`), box-blur fallback for `BackgroundMode.BLUR`, zero per-frame `IntArray` allocations by reusing cached mask/work buffers.
- `CameraBubbleOverlayView`: hardware-accelerated `View` clipping canvas to `Circle`, `Box` (rounded rect), `Portrait Capsule`, or `Borderless Cutout`; renders `SOLID`, `GRADIENT_GLOW`, or `VOICE_REACTIVE` ring scaled smoothly by `voiceLevel`; renders optional multilingual `presenterLabel` pill at bottom rim using `StaticLayout` with `TextDirectionHeuristics.FIRSTSTRONG_LTR`; supports touch drag + pinch-to-resize.
- `CameraOverlayController`: custom `LifecycleOwner` (`ServiceLifecycleOwner`) that binds CameraX (`ImageAnalysis` at 480p/720p + 24/30fps `CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE`, mirror/zoom/exposure controls) ONLY on `enable()` and calls `cameraProvider.unbindAll()` + `pipeline.release()` on `disable()`.

- [ ] **Step 5: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.camera.*"`
Expected: PASS.

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/assets/selfie_segmenter.tflite app/src/main/java/com/presentercast/camera app/src/test/java/com/presentercast/camera
git commit -m "feat: add lazy-loaded MediaPipe background removal and smart camera bubble overlay"
```

---

### Task 7: Multi-Window Floating Overlay (`PresenterOverlayService`) & Live Multilingual Writer

**Files:**
- Create: `app/src/main/java/com/presentercast/overlay/OverlaySessionCoordinator.kt`
- Create: `app/src/main/java/com/presentercast/overlay/EdgePillView.kt`
- Create: `app/src/main/java/com/presentercast/overlay/AnnotationOverlayView.kt`
- Create: `app/src/main/java/com/presentercast/overlay/PopUpCalloutView.kt`
- Create: `app/src/main/java/com/presentercast/overlay/LiveWriterActivity.kt`
- Create: `app/src/main/java/com/presentercast/overlay/PresenterOverlayService.kt`
- Test: `app/src/test/java/com/presentercast/overlay/OverlaySessionCoordinatorTest.kt`

**Interfaces:**
- Consumes: `AppSettings`, `SettingsRepository` (Task 1); `DeckRepository`, `CalloutCard` (Task 2); `AnnotationStateController`, `SmartGestureClassifier`, `SpringTrailFilter`, `AnnotationTool` (Task 3); `AudioCaptureCoordinator`, `SfxSynthesizer` (Task 4); `RecordingService`, `RecordingState`, `ProjectionConsentActivity` (Task 5); `CameraOverlayController` (Task 6)
- Produces:
  - `data class OverlayUiState(val overlayActive: Boolean, val quickBarOpen: Boolean, val deckDrawerOpen: Boolean, val liveWriterOpen: Boolean, val annotateMode: Boolean, val canvasWindowAttached: Boolean, val activeTool: AnnotationTool, val pinnedMode: Boolean, val recordingState: RecordingState, val autoPausedByUi: Boolean)`
  - `class OverlaySessionCoordinator(private val onPauseRecording: () -> Unit, private val onResumeRecording: () -> Unit, private val onDetachCanvasAfterFade: () -> Unit)` with `fun enterAnnotateMode()`, `fun exitAnnotateMode()`, `fun openQuickBar(settings: AppSettings)`, `fun closeQuickBar()`, `fun openDeckDrawer(settings: AppSettings)`, `fun closeDeckDrawer()`, `fun openLiveWriter(settings: AppSettings)`, `fun closeLiveWriter()`, `fun onManualPause()`, `fun onManualResume()`, `fun onRecordingStopped()`, `fun onCloseOverlayRequested()`
  - `class PresenterOverlayService : Service()` with `companion object { fun startIntent(context: Context): Intent; fun stopIntent(context: Context): Intent; val isRunning: StateFlow<Boolean> }`

- [ ] **Step 1: Write failing tests for `OverlaySessionCoordinator` (including Review Focus #1 & #2)**

Create `OverlaySessionCoordinatorTest.kt`:
- `exitingAnnotateModeAlwaysDetachesCanvasWindow`: enters Annotate Mode (`canvasWindowAttached == true`), exits Annotate Mode -> `annotateMode == false`, `canvasWindowAttached == false`, and `onDetachCanvasAfterFade` invoked (Android 12+ untrusted-touch guarantee).
- `autoPauseOnMenuPausesRecordingAndResumesOnClose`: while `RECORDING` with `autoPauseOnMenu = true`, `openDeckDrawer` calls `onPauseRecording` (`autoPausedByUi == true`), `closeDeckDrawer` calls `onResumeRecording` (`autoPausedByUi == false`).
- `closingMenuDoesNotResumeManualPause`: user calls `onManualPause()` first, then opens and closes Deck Drawer -> `onResumeRecording` is NOT called and recording stays `PAUSED`.
- `autoPauseWhileTypingRespectsSettingToggle`: pauses on `openLiveWriter` when `autoPauseWhileTyping = true`, does NOT pause when `false` (Live-Type Mode).
- `stopRecordingKeepsOverlayActiveWhileCloseOverlayShutsDownAll`: `onRecordingStopped()` leaves `overlayActive == true`; `onCloseOverlayRequested()` sets `overlayActive == false` and detaches canvas.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.overlay.*"`
Expected: FAIL with unresolved references.

- [ ] **Step 3: Implement `OverlaySessionCoordinator.kt`, the 4 overlay views, `LiveWriterActivity.kt`, and `PresenterOverlayService.kt`**

Key details:
- `EdgePillView`: tiny `WRAP_CONTENT` edge-snapping pill with idle opacity (`settings.edgePillOpacity`), single-tap expands compact Quick Bar (Record/Pause/Stop, Annotate toggle, Tool Picker, Saved Notes drawer, Live Write, Camera Frame Menu, Close Overlay); long-press directly toggles Annotate Mode.
- `AnnotationOverlayView`: 60/120Hz `Canvas` drawing all 13 `AnnotationTool`s (including animated circle-arrow, spotlight dim-mask with `PorterDuff.Mode.CLEAR` hole, numbered badges, check/cross stamps), driven by `SpringTrailFilter` + `SmartGestureClassifier` + `AnnotationStateController`, plus compact floating Exit/Undo/Clear/Pin strip.
- `PopUpCalloutView`: small `WRAP_CONTENT` card animated with `SpringAnimation` scale/alpha, `TextView` using `TextDirectionHeuristics.FIRSTSTRONG_LTR` (automatic BiDi/RTL shaping for Arabic/Hebrew/Urdu/CJK/Latin), Top/Center/Bottom gravity, Dark Glass / Light Card / Accent Pill themes, triggers `AudioCaptureCoordinator.triggerSfx(...)` on pop.
- `LiveWriterActivity`: translucent bottom-sheet input with immediate soft-keyboard focus, *"Also save to current deck"* toggle, and **Pop!** button that dismisses keyboard, notifies `PresenterOverlayService` to resume (if auto-paused) and pop the new card.
- `PresenterOverlayService`: `FOREGROUND_SERVICE_TYPE_SPECIAL_USE`, manages all 4 independent `WindowManager` windows strictly according to `OverlaySessionCoordinator` state.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.presentercast.overlay.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/java/com/presentercast/overlay app/src/test/java/com/presentercast/overlay
git commit -m "feat: add multi-window PresenterOverlayService, live annotation canvas, and multilingual pop-up writer"
```

---

### Task 8: Main Compose App (Home, Deck Manager, All-Toggles Settings & Android 13+ Onboarding) + APK Verification

**Files:**
- Create: `app/src/main/java/com/presentercast/PresenterCastApp.kt`
- Create: `app/src/main/java/com/presentercast/ui/MainActivity.kt`
- Create: `app/src/main/java/com/presentercast/ui/HomeScreen.kt`
- Create: `app/src/main/java/com/presentercast/ui/DecksScreen.kt`
- Create: `app/src/main/java/com/presentercast/ui/SettingsScreen.kt`
- Modify: `app/src/main/AndroidManifest.xml` *(register `PresenterCastApp`, `MainActivity`, `ProjectionConsentActivity`, `LiveWriterActivity`, `PresenterOverlayService`, `RecordingService`)*

**Interfaces:**
- Consumes: `SettingsRepository` (Task 1), `DeckRepository` + `DeckJsonCodec` (Task 2), `PresenterOverlayService` (Task 7), `RecordingService` (Task 5)
- Produces: Complete installable Android APK (`app/build/outputs/apk/debug/app-debug.apk`)

- [ ] **Step 1: Implement `PresenterCastApp.kt` and Compose UI screens**

- `PresenterCastApp`: holds single `AppContainer` (`SettingsRepository`, `DeckRepository`, `PcmAudioMixer`, `AudioCaptureCoordinator`, `OverlaySessionCoordinator` factory) — does NOT initialize CameraX or MediaPipe at startup.
- `HomeScreen`:
  - Primary CTA: **Launch Floating Presenter Pill** (or **Stop Presenter Pill** when active), checking runtime permissions (`RECORD_AUDIO`, `POST_NOTIFICATIONS`, optional `CAMERA`, and `Settings.canDrawOverlays(context)`).
  - **Android 13+ Direct-APK Onboarding Card** (shown when `!Settings.canDrawOverlays(context)`): concise 2-step guide (*1. Tap "Open App Info" -> tap ⋮ (top-right) -> "Allow restricted settings"; 2. Tap "Enable Overlay" -> toggle PresenterCast ON*) with direct action buttons to `ACTION_APPLICATION_DETAILS_SETTINGS` and `ACTION_MANAGE_OVERLAY_PERMISSION`.
  - Quick status summary (active deck, audio mode, orientation lock, camera state) and last saved MP4 quick **Open / Share** card.
- `DecksScreen`: create/rename/delete decks, add/edit/reorder/delete multilingual cards (with RTL preview, position, theme, custom hold duration), plus **Import JSON** (`OpenDocument`) and **Export JSON** (`CreateDocument`) speaking `schemaVersion = 1`.
- `SettingsScreen`: 4 collapsible/grouped sections exposing every toggle from Spec Section 5.6 (Arrows & Gestures, Pop-Up Writer & Decks, Camera & Background, Recording & Overlay), bound live to `SettingsRepository`.

- [ ] **Step 2: Run full unit test suite & assemble Debug APK**

Run: `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL` with all unit tests passing and `app/build/outputs/apk/debug/app-debug.apk` generated.

- [ ] **Step 3: Verify APK asset & dependency hygiene**

Run:
```powershell
.\gradlew.bat :app:dependencies --configuration releaseRuntimeClasspath | Select-String -Pattern "gpl|ffmpeg"
Get-Item app\build\outputs\apk\debug\app-debug.apk | Select-Object Name, Length
```
Expected: Zero GPL/FFmpeg dependencies matched, and `app-debug.apk` exists with clean lean size.

- [ ] **Step 4: Commit**

```powershell
git add -A
git commit -m "feat: add Material 3 Compose UI, Android 13+ APK onboarding, and verify full build"
```
