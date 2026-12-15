# Android Teaching Screen Recorder & Presenter Overlay — Design Document

**Status:** Approved
**Date:** 2026-12-15
**Working Name:** PresenterCast Android *(final brand name TBD)*
**Scope:** Standalone Android application distributed first as a direct APK via the creator's website (Play-Store-compliant for later release). Project 1 of 2; Desktop companion planned separately using the same portable callout deck format and UX language.

---

## 1. Intent & Why

Content creators and educators who teach directly from their Android phones (walking through PDFs, apps, slides, or mobile workflows) struggle with existing mobile screen recorders: they are bloated, consume heavy RAM/battery, offer crude freehand drawing, lack clean pointing tools, and make it clumsy to present prepared talking points or webcam commentary.

This app is a **standalone, ultra-lightweight teaching screen recorder and floating presenter overlay for Android**. It lets a creator record their phone screen smoothly, point and highlight over any app or PDF using polished animated arrows and smart finger-gesture recognition, pop multilingual text callouts onto screen with sound effects (pre-saved or written mid-recording), and optionally include a draggable webcam bubble with real-time background removal — exporting a clean MP4 directly to the phone's Gallery when done.

---

## 2. Goals, Non-Goals, and Anti-Goals

### Goals
* **Lean native RAM & snappy response:** Single-process native Kotlin architecture designed to keep memory low and avoid cross-platform bloat (directional targets on Android 12–15: ~80–130 MB PSS while recording screen + audio; ~150–250 MB when live AI camera background removal is active; zero ML library loaded if background removal is never turned on during a session).
* **Persistent presenter overlay:** Floating Edge Pill stays available before recording, between takes, and even for live teaching without recording — with separate "Stop Recording" vs. "Close Overlay" controls.
* **Effortless teaching annotations over any app/PDF:** Rich library of arrows & highlighters, smooth spring-trailing strokes, user-configurable auto-fade timing, optional pinning, and a zero-AI **Smart Auto-Gesture** mode that turns rough finger gestures into clean shapes.
* **Multilingual pop-up writer & note decks:** Prepare callouts/slide points before recording or write them mid-recording; pop them onto screen with a subtle sound effect; render **any language/script** cleanly (Latin, Arabic/Hebrew RTL, Urdu, Hindi, CJK, accented scripts, emojis).
* **Customizable smart webcam bubble with background removal:** Draggable, resizable camera overlay with a quick menu for shapes (Circle, Box/Rounded Square, Portrait Capsule, Borderless Cutout), smart circle/frame displays (accent rings, optional voice-reactive ring, optional presenter name/topic badge), and on-demand background removal (Original, Solid Color, Blur, Transparent Cutout).
* **Instant clean MP4 export (Option A):** Hitting Stop immediately finalizes and saves a clean `.mp4` to the phone's Gallery (with quick Share access) — no heavy built-in editor.
* **Smooth website APK onboarding:** Clear 2-step first-run permission guide so direct-APK downloaders on Android 13+ can enable "Display over other apps" effortlessly.
* **Experimental flexibility in Settings:** Expose all mode toggles (auto-pause behaviors, fade timers, gesture modes, SFX, camera styles/modes) in Settings so the creator can test everything on a real phone and decide later what to keep or simplify.
* **Future Desktop parity:** Store saved callout decks in a simple, documented JSON schema so the future Desktop version can import/export the exact same decks.

### Non-Goals (v1)
* **No printing features** of any kind.
* **No built-in video editor, trimmer, timeline, or music mixer** (creators export clean MP4 directly to Gallery/external editors).
* **No accounts, login, cloud sync, analytics, or backend server** (100% local, offline-first).
* **No Desktop or iOS build in this phase** (Android first; only the portable JSON deck format is designed for future reuse).

### Anti-Goals (Failure Conditions Even If Technically Working)
* **RAM bloat or janky recording:** Any architecture (e.g., heavy cross-platform runtime or eager ML model loading) that causes frame drops or kills background apps on mid-range Android devices.
* **Broken multilingual text:** Disconnected Arabic letters, reversed RTL punctuation, tofu boxes, or clipped diacritics.
* **Cluttered recordings by accident:** Menus or the Android soft keyboard getting baked into the final video when the user enabled Auto-Pause.
* **Swallowed touches on Android 12+:** Leaving an invisible full-screen overlay active while trying to scroll/tap underlying apps, causing Android's anti-tapjacking filter to block touches.
* **Restrictive licensing:** Pulling GPL/copyleft source code that prevents standalone or commercial distribution.

---

## 3. Platform Constraints & Technical Realities

1. **Android SDK Target *(our call)*:**
   * **Minimum SDK:** Android 10 (API 29) — required for `AudioPlaybackCapture` (recording internal device audio alongside microphone) and modern Scoped Storage `MediaStore` video saving.
   * **Target SDK:** Android 15 (API 35) — declares foreground service types (`mediaProjection`, `microphone`, `camera`) cleanly per Android 14+ rules.
2. **Android 12+ Untrusted Touch Restriction:**
   * Starting on Android 12 (API 31), touches passing through another app's full-screen `TYPE_APPLICATION_OVERLAY` window are blocked by the OS even with `FLAG_NOT_TOUCHABLE`.
   * **Design implication:** The app MUST NOT keep a full-screen overlay window attached during normal phone interaction. Instead, it separates windows strictly: a tiny `WRAP_CONTENT` floating edge pill stays on screen while interacting with other apps; the full-screen `MATCH_PARENT` drawing canvas is attached *only* while Annotate Mode is active, and cleanly fades/detaches when returning to Interact Mode.
3. **Android `MediaProjection` Captures Everything Visible:**
   * Unlike Windows (`SetWindowDisplayAffinity`), Android cannot make an overlay invisible to `MediaProjection` without turning it into a solid black box (`FLAG_SECURE`).
   * **Design implication:** Keep the idle edge pill tiny and low-opacity, and provide **Auto-Pause on Menu / Keyboard** (using timestamp-offset pause inside `MediaCodec`/`MediaMuxer`) so opening the tool bar, picking a saved callout, or typing a live note pauses capture seamlessly and never appears in the exported MP4.
4. **Single-Process Architecture & Lazy-Loading Discipline (v1):**
   * The app runs in a **single Android process** for simplicity, stability, and fast iteration.
   * CameraX and MediaPipe Selfie Segmentation are **strictly lazy-loaded**: they are never initialized at app launch or during screen-only sessions. When toggled off, camera capture and GPU/CPU inference stop immediately and `.close()` is called to free Java/bitmap resources (accepting that Android retains loaded native `.so` / GPU driver caches until process exit).
   * Camera frame analysis reuses pre-allocated buffers/bitmaps rather than allocating per frame to prevent GC pauses.
5. **Orientation Locked at Recording Start (Zero-Copy Pipeline):**
   * Video width/height lock to the device's current orientation (Portrait or Landscape, or a user-selected preset) when recording starts.
   * Mid-recording Portrait ↔ Landscape rotation is intentionally not supported in v1, allowing a zero-copy `MediaProjection -> VirtualDisplay -> MediaCodec` hardware surface pipeline with lowest RAM, heat, and battery drain.
6. **Split Service Lifecycle & Direct-APK Sideload Onboarding:**
   * **Persistent Overlay Service (`PresenterOverlayService`):** Runs as a foreground service (`FOREGROUND_SERVICE_TYPE_SPECIAL_USE`) so the Edge Pill, annotation canvas, pop-up cards, and camera bubble remain active before recording, between multiple takes, and for non-recording live teaching.
   * **Recording Service (`RecordingService`):** Separate `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` (+ conditional `microphone`/`camera`) lifecycle started per take. Tapping **Record** on the floating pill over another app launches a tiny transparent trampoline `Activity` to obtain Android's fresh single-use `MediaProjection` consent token and returns straight to the user's app.
   * **Direct APK Website Distribution (Android 13+):** Because sideloaded APKs hit Android 13+'s "Restricted Settings" block on `SYSTEM_ALERT_WINDOW`, the app's first-run onboarding includes a clear visual 2-step guide (*App Info -> ⋮ Allow restricted settings -> Enable Display over other apps*), while also maintaining clean API 35 FGS declarations for future Google Play submission.
7. **Licensing:**
   * Permissive dependencies only (Apache 2.0 / MIT / BSD). Open-source Android recorders like `FluxRecorder` and `LiteRec` (MIT) serve as architectural references for `MediaProjection` + `MediaCodec` + dual-audio capture patterns.

---

## 4. Approaches Considered

*(Cross-platform frameworks like Flutter / React Native were dropped immediately: screen capture, floating overlays over other apps, and hardware encoding must still be written natively in Kotlin, so a cross-platform UI runtime would only add 60–120 MB of RAM and touch latency against the core goal.)*

| Approach | Summary | Trade-offs |
|---|---|---|
| **Approach 1: Clean-Room Native Kotlin + Hardware `MediaCodec` + MediaPipe *(Picked)*** | Pure single-process Kotlin app: Jetpack Compose for main UI/decks/settings; custom hardware-accelerated `Canvas` overlay + geometric Smart Auto-Gesture engine; split `PresenterOverlayService` + `RecordingService` (`MediaProjection` + zero-copy `MediaCodec`/`MediaMuxer` + custom PCM audio mixer); CameraX + lazy-loaded `< 1 MB` MediaPipe Selfie Segmentation on GPU. | **Pros:** Lean native footprint (~80–130 MB recording; ~150–250 MB with live AI camera cutout), buttery 60fps trailing strokes, true Mic + Internal + SFX audio mixing, clean seamless Auto-Pause, persistent multi-take pill, and 100% clean licensing. **Cons:** More upfront engineering on the `MediaCodec` + dual-audio pipeline than Approach 3. |
| **Approach 2: Fork & Extend an Existing Open-Source Recorder** | Clone a repo like `FluxRecorder` or `Material Screen Recorder` and retrofit our smart gestures, pop-up writer, auto-pause, and camera cutout. | **Pros:** Fast basic MP4 recording on Day 1. **Cons:** Fighting someone else's overlay/service architecture, hidden device bugs, and potential GPL licensing constraints on some forks. |
| **Approach 3: Native Kotlin Fast-Track (`MediaRecorder` + ML Kit)** | Clean Kotlin app using Android's high-level `MediaRecorder` and drop-in ML Kit Selfie Segmentation. | **Pros:** Fastest clean-room v1 with fewer codec quirks. **Cons:** `MediaRecorder` cannot cleanly mix Mic + Internal + SFX audio simultaneously, pause/resume behavior varies across OEMs, and ML Kit adds ~4.5 MB with less GPU delegate control. |

**Why Approach 1 was chosen:** The user's core workflow requires voice narration **plus** pop-up sounds (and optionally app audio), ultra-low RAM, smooth auto-pause during menus/typing, and clean ownership for a standalone creator product. Approach 1 delivers all four without hitting `MediaRecorder`'s audio-mixing wall.

---

## 5. System & Feature Design

### 5.1 Floating Overlay Architecture (Multi-Window)

```
┌─────────────────────────┐
│  [Target PDF / App]     │
│                         │
│     ╭──────────╮        │
│     │ Important│◀──╮    │  ← Window 2: Annotation Canvas (attached ONLY in Annotate Mode)
│     ╰──────────╯    ╲   │
│                         │
│  ┌───────────────────┐  │
│  │ مرحباً / Key Tip! │  │  ← Window 3: Pop-Up Callout Card (WRAP_CONTENT, animated)
│  └───────────────────┘  │
│                      ▐  │  ← Window 1: Edge Pill (tiny WRAP_CONTENT, draggable)
│  ╭─────╮                │
│  │ Cam │                │  ← Window 4: Camera Bubble (WRAP_CONTENT, optional)
│  ╰─────╯                │
└─────────────────────────┘
```

1. **Edge Pill Window (`Window 1`):**
   * Always tiny (`WRAP_CONTENT`), snaps to left or right screen edge, vertically draggable, configurable idle opacity (20%–100%).
   * Persists before recording, between takes, and for live non-recording teaching until the user explicitly chooses **Close Overlay** (either from the Quick Bar or the persistent notification).
   * **Single tap:** Opens compact floating Quick Bar (Record/Pause/Stop, Annotate Mode toggle, Smart/Arrow picker, Saved Notes drawer, Live Write button, Camera menu toggle, Close Overlay).
   * **Stop vs. Close:** Hitting **Stop** finalizes and saves the MP4 while keeping the Edge Pill (and your positioned camera bubble) ready for Take 2. Hitting **Close Overlay** shuts down all floating windows and stops `PresenterOverlayService`.
   * **Quick gesture *(our call)*:** Long-press or quick-toggle icon directly enters/exits Annotate Mode in one tap without opening the full bar.
   * When **Auto-Pause on Menu** is enabled in Settings, expanding the Quick Bar or Saved Notes drawer during an active recording immediately pauses video+audio capture and resumes the moment the menu closes.
2. **Annotation Canvas Window (`Window 2`):**
   * Full-screen transparent custom Android `View` (hardware-accelerated 60/120Hz `Canvas`), **only attached when Annotate Mode is active**.
   * Includes a compact floating Exit/Undo/Clear/Pin strip at the top or edge so the creator can draw multiple marks in a row and exit back to scrolling their PDF/app in one tap.
   * When exiting Annotate Mode, any unfaded temporary strokes do a fast 200ms fade-out and the full-screen window detaches so underlying apps immediately receive 100% normal touches (respecting Android 12+ untrusted-touch rules).
3. **Pop-Up Callout Window (`Window 3`):**
   * Small `WRAP_CONTENT` floating card positioned at Top, Center, or Bottom (configurable per card or global default).
   * Plays a spring pop-in animation + optional pop SFX, holds for configured duration (or until tapped if Manual Dismiss is chosen), then animates out and detaches.
   * Uses `FLAG_NOT_FOCUSABLE` (and `FLAG_NOT_TOUCHABLE` when set to auto-dismiss) so it stays compact and non-intrusive.
4. **Camera Bubble Window (`Window 4`):**
   * Small `WRAP_CONTENT` floating view, draggable anywhere on screen, pinch-or-handle resizable, only attached when Camera is enabled.

---

### 5.2 Teaching Pointers, Smooth Trail & Smart Auto-Gesture Engine

#### Tool Palette
* **Smart Auto-Gesture (Default):** Single tool that interprets finger movement and snaps to clean animated shapes.
* **Explicit Tools (selectable anytime):**
  * Straight Arrow
  * Curved Arrow (follows drag arc cleanly)
  * **Circle-Arrow:** Drag from tail to target -> draws a clean circle around the target with an arrow pointing cleanly to the circle edge *(or tap-to-place default-sized circle-arrow, configurable)*
  * Circle / Oval Highlight
  * Underline (clean straight or subtle marker underline)
  * Highlighter (semi-transparent wide marker stroke)
  * Highlight Box / Rectangle
  * Double-Headed Arrow
  * Spotlight (dims outside area around a bright focus circle)
  * Numbered Step Badge (`1`, `2`, `3`... auto-incrementing, resettable)
  * Checkmark / Cross quick stamps

#### Smooth Trailing Physics
* Instead of drawing raw jagged touch coordinates immediately, the visible stroke tip **trails slightly behind the finger** (~80–200ms configurable lag via spring/exponential smoothing).
* Result: hand tremor disappears and every underline, circle, or arrow looks fluid and intentionally animated on video.

#### Auto-Fade & Pinning
* **Default behavior:** After finger-up, the stroke/shape holds visibly for a configurable duration (default **2.0 seconds**, adjustable in Settings from **1.0s to 10.0s**), then smoothly fades out (~350ms).
* **Pin toggle *(our call)*:** One tap switches to Pin Mode so placed marks stay visible until the user taps **Undo** or **Clear All** (while still in Annotate Mode).

#### Smart Auto-Gesture Classifier (Zero-AI, < 1 ms, ~0 MB RAM)
Pure geometric classification run on finger-up over the smoothed point list:
1. **Tap / tiny movement (< 18dp):** Animated **Pulse Ring** at that spot.
2. **Closed or nearly-closed loop** (start-to-end distance small relative to perimeter):
   * Fits bounding ellipse -> snaps to a clean animated **Circle / Oval**.
   * Optional Setting: *"Auto-attach pointer arrow to Smart Circles"* (On/Off) — automatically attaches a clean short arrow pointing into the circled area from the side with the most open screen space!
   * If 4 clear sharp corners are detected along the closed loop -> snaps to a clean **Highlight Box**.
3. **Mostly horizontal open stroke** (width >> height, low vertical deviation): Snaps to a clean animated **Underline**.
4. **Diagonal, vertical, or curved open stroke:** Snaps to a clean **Straight or Curved Pointing Arrow** (arrowhead oriented along the final tangent at finger-up).
5. **Complex/ambiguous stroke:** Retains the clean spring-smoothed freehand ink stroke without forcing a wrong shape.

---

### 5.3 Multilingual Pop-Up Writer & Portable Callout Decks

#### Pre-Saved Callout Decks (Prepared Before Recording)
* In the main app, creators organize short talking points / slide callouts into **Decks** (e.g., *"PDF Walkthrough"*, *"Lesson 3"*).
* Each card stores: text content (any Unicode language), optional short badge/label, visual style (Dark Glass, Light Card, Accent Pill), screen position (Top / Center / Bottom), and optional custom hold duration.
* **Portable JSON Schema (`schemaVersion: 1`)** for future Desktop sharing:
  ```json
  {
    "schemaVersion": 1,
    "deckId": "uuid",
    "title": "Lesson 1",
    "updatedAt": "2026-12-14T00:00:00Z",
    "cards": [
      {
        "id": "uuid",
        "text": "مرحباً — Notice this formula",
        "position": "bottom",
        "theme": "dark_glass",
        "holdSeconds": 3.5
      }
    ]
  }
  ```
* During recording, opening the Saved Notes drawer shows big, fast one-tap cards. Tapping a card closes the drawer, resumes recording (if Auto-Pause on Menu is enabled), and pops the card onto screen with a crisp pop sound.

#### Live Mid-Recording Writer
* Tapping **Write** in the Quick Bar lets the creator type a fresh callout mid-session.
* Controlled by a Settings toggle (both modes kept available to test):
  * **Auto-Pause While Typing (Default):** Recording pauses when the input dialog + Android keyboard open; tapping **Pop** dismisses the keyboard, resumes recording seamlessly, and animates the new card in with pop SFX. (Optional checkbox: *"Also save to current deck"*.)
  * **Live-Type Mode:** Recording continues while typing into a floating compact text card so viewers can watch text appear live.

#### Any-Language Rendering Guarantee
* All callout text renders via Android's native text pipeline (`TextView` / Jetpack Compose `Text` backed by HarfBuzz & ICU) with `TextDirectionHeuristics.FIRSTSTRONG_LTR` (or explicit RTL/LTR alignment detection per paragraph) and system fallback fonts.
* Properly handles Arabic/Urdu/Hebrew RTL shaping and mixed BiDi (e.g., Arabic + English + numbers), Devanagari/Indic conjuncts, CJK, Cyrillic, diacritics, and emojis.

---

### 5.4 Optional Camera Bubble, Shapes, Smart Display & Lazy-Loaded Background Removal

* **Off by default:** CameraX and MediaPipe are not initialized until toggled on.
* **Quick Camera Menu (accessible from the floating Quick Bar or Settings):**
  * **Shapes / Frames:** Choose anytime from **Circle**, **Box (Square / Rounded Rectangle)**, **Portrait Capsule**, or **Borderless Cutout** (transparent person cutout directly over the PDF/app when background removal is on).
  * **Size Controls:** Quick size presets (**Small / Medium / Large**) plus smooth pinch-or-corner-drag resizing directly on screen, and free dragging to any position.
  * **Smart Circle / Frame Display Styles:** Give the camera frame a polished, intentional presenter look directly inside the video:
    * **Frame Styles:** Minimal (none), Clean Solid Ring, Gradient / Glow Accent Ring, or Soft Shadow Frame (with customizable color & thickness).
    * **Voice-Reactive Ring *(our call)*:** Optional ring animation that subtly pulses/glows when the creator speaks into the microphone, making the camera bubble feel responsive and alive.
    * **Presenter Label Badge *(our call)*:** Optional compact pill anchored neatly along the bottom rim of the Circle or Box showing a short label (e.g., creator's name, channel handle, or current topic, full multilingual/RTL support).
* **Background Modes:**
  1. **Original** (no ML loaded — minimal RAM)
  2. **Transparent Cutout** (alpha mask over live screen)
  3. **Solid Color** (user-picked color behind person)
  4. **Blur** (soft background blur)
* **Segmentation Engine:** MediaPipe Tasks Vision (`selfie_segmenter.tflite`, `< 1 MB`, `LIVE_STREAM` mode, GPU delegate with automatic CPU fallback), running on a downscaled camera analysis stream (e.g. 480p capture -> 256×144/256×256 model input) with smooth alpha feathering and temporal mask smoothing to prevent flickering edges. Capture and inference halt and `.close()` immediately when toggled off or switched to Original.
* **Camera Settings:** Front/Back camera toggle, Mirror flip, Digital Zoom, Exposure/Brightness adjustment, Frame Rate cap (24/30 fps for low RAM/heat).

---

### 5.5 Screen Recording, Dual-Audio Mixing & Export Engine

* **Split Foreground Services:**
  * `PresenterOverlayService` (`specialUse`) keeps the floating Edge Pill, annotations, pop-ups, and camera bubble alive across takes and non-recording live sessions.
  * `RecordingService` (`mediaProjection` + conditional `microphone`/`camera`) manages each recording take, launched via a lightweight transparent consent trampoline `Activity` whenever Record is tapped from the floating pill. Persistent notification offers quick Pause / Resume / Stop / Close Overlay actions.
* **Video Pipeline (Orientation-Locked, Zero-Copy):**
  * Locks capture dimensions to the current screen orientation (Portrait or Landscape, or pre-selected Settings lock) when Record begins.
  * `MediaProjection` -> `VirtualDisplay` -> Hardware `MediaCodec` (`video/avc` H.264) surface input -> `MediaMuxer`.
  * **True Seamless Pause/Resume:** On pause, stop feeding frames and track paused wall-clock duration; on resume, subtract total paused duration from incoming video/audio presentation timestamps (`PTS`). Produces a single glitch-free MP4 with zero temporary file stitching.
* **Audio Pipeline:**
  * Lightweight PCM mixer combining enabled sources into a single AAC (`audio/mp4a-latm`) `MediaCodec` encoder:
    * **Microphone** (`AudioRecord`, voice/unprocessed source)
    * **Internal App Audio** (`AudioPlaybackCapture`, Android 10+; gracefully skips apps that opt out via `allowAudioPlaybackCapture="false"`)
    * **App Pop-Up & Gesture SFX** (synthesized or tiny bundled PCM clips played locally via `SoundPool` and optionally mixed straight into the recorded PCM stream so pop sounds are crisp even if device speaker volume is muted!)
  * Settings allow choosing: *Mic + Internal + SFX*, *Mic + SFX*, *Mic Only*, *Internal Only*, or *Mute*.
* **Output (Option A):**
  * Writes directly via `MediaStore.Video.Media` into `Movies/PresenterCast/` (Android 10+ Scoped Storage, no legacy storage permission needed).
  * On Stop: brief toast/notification with **Open** and **Share** buttons — zero extra editing screens.

---

### 5.6 Settings Screen (All Options Exposed)

Organized into 4 clean sections so the creator can test and later trim anything they don't use:
1. **Arrows & Gestures:** Auto-fade hold time (1.0s–10.0s slider), Smooth trail feel (Off / Subtle / Silky), Smart Auto-Gesture (On/Off), Auto-arrow on Smart Circle (On/Off), Pin mode toggle, Default color & thickness, Gesture snap SFX (On/Off).
2. **Pop-Up Writer & Decks:** Auto-pause while typing (On/Off), Auto-pause when opening menus/deck drawer (On/Off), Default callout hold time (2.0s–10.0s or Tap-to-Dismiss), Default card theme & screen position, Pop SFX style & volume.
3. **Camera & Background:** Default camera (Front/Back), Mirror (On/Off), Shape (Circle / Box / Portrait Capsule / Borderless Cutout), Size preset (Small / Medium / Large), Smart Ring style (None / Solid / Gradient Glow / Voice-Reactive), Ring color & thickness, Optional Presenter Label badge text & toggle, Background mode (Original / Cutout / Solid Color / Blur), Solid color picker, Camera resolution (480p / 720p), FPS cap (24 / 30).
4. **Recording & Overlay:** Orientation mode (Lock to current at start / Force Portrait / Force Landscape), Video resolution (720p / 1080p), FPS (30 / 60), Bitrate (Light / Balanced / Crisp), Audio mode, Include app SFX in recording (On/Off), Edge pill idle opacity & side, Countdown before recording (Off / 3s / 5s *(our call)*).

---

## 6. Decisions Made by Us (Check While Reading)

* **Minimum Android version:** Android 10 (API 29) to cleanly support internal audio capture and scoped `MediaStore` export; Target SDK 35 (Android 15).
* **Annotate Mode exit behavior:** Exiting Annotate Mode quickly fades (200ms) and detaches the full-screen canvas so Android 12+ never blocks touches on underlying apps.
* **Pin Mode & 3s Recording Countdown:** Included as lightweight toggles in Settings (easy to turn off).
* **Voice-Reactive Ring & Presenter Label Badge:** Added as optional toggleable styles for the Circle/Box camera display so the camera feels polished and intelligent without forcing clutter.
* **SFX direct PCM mixing:** Pop-up sounds are mixed directly into the recorded audio track (when enabled) so they still record cleanly even if the user wears headphones or lowers phone speaker volume.
* **Direct-APK Android 13+ Onboarding:** Included a 2-step visual guide for Android's "Allow restricted settings" prompt so website downloaders don't get stuck enabling the floating overlay.
* **Portable JSON Deck Schema (`v1`):** Adopted now so the future Desktop app can import/export the exact same callout decks.

---

## 7. Left to the Builder

* Exact Material 3 visual theme, color palette tokens, iconography, and typography scale.
* Internal Kotlin package/module layout, dependency injection setup, and local storage implementation (Room or JSON files, provided import/export uses the `v1` JSON deck schema).
* Exact spring-smoothing constants, gesture recognition threshold tuning, and PCM audio buffer sizes.
* Bundled lightweight pop/whoosh SFX asset creation or synthesis.
* Gradle configuration, ProGuard/R8 shrinking rules, and unit/instrumentation test structure.
