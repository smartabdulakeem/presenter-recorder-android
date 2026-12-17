# SmartCast Android v1.1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver SmartCast Android v1.1 with calligraphic Arabic/Quranic fonts + full harakat, an embedded in-app Arabic+Harakat keypad, 7 animated & Focus-Part callout text effects (English & Arabic), Half-Screen / 1/3 Social-Media Reaction Camera layouts, and a full Launch/Terms/APK-Integrity/Biometric-Lock/Offline-Pro-License security suite.

**Architecture:** Extends SmartCast v1.0.0's single-process native Kotlin architecture on branch `feat/smartcast-v1.1` with zero server dependencies: pure-Kotlin `com.presentercast.security` (HMAC-SHA256 offline keys + release cert SHA-256 verification), `com.presentercast.text` (OFL Amiri Quran / Scheherazade New typography, embedded keypad layout/UI, and ligature-safe 60fps text animator), `CameraLayoutGeometry` + split-screen `CameraBubbleOverlayView` resize handle, and Compose Launch/Terms/Biometric/Activation flows.

**Tech Stack:** Kotlin 2.0.21, AGP 8.7.3, `compileSdk = 36`, `targetSdk = 35`, `minSdk = 29`, Jetpack Compose Material 3, `androidx.biometric:biometric:1.1.0`, SIL OFL fonts (`Amiri Quran`, `Amiri`, `Scheherazade New`), `kotlinx.serialization-json`, JUnit 4 + Kotlin Coroutines Test.

**Spec:** [2026-12-17-smartcast-v1.1-design.md](file:///C:/Users/HomePC/.gemini/antigravity/scratch/presenter-recorder-android/docs/superpowers/specs/2026-12-17-smartcast-v1.1-design.md)

## Global Constraints

- **100% Offline & Backward Compatible:** No cloud servers; existing v1.0 `AppSettings` JSON and `schemaVersion = 1` `CalloutDeck` JSON MUST continue loading without errors.
- **Arabic Ligature Integrity:** Typewriter and Focus-Part animations MUST NEVER split connected Arabic letters into disconnected glyphs.
- **No OS IME Friction:** In-app Arabic+Harakat keypad lives inside SmartCast (`DecksScreen` & `LiveWriterActivity`) with 1-tap `EN ⌨ / عربي` switch back to system keyboard.
- **Permissive Licensing Only:** SIL OFL fonts + Apache 2.0 / MIT dependencies only; zero GPL/FFmpeg.
- **Existing v1.0 Invariants Preserved:** Lazy MediaPipe ML, Android 12+ canvas detach, Android 11–15 `FOREGROUND_SERVICE_TYPE_CAMERA`, 1-tap Draw pill, and R8 release minification.

## Review Focus

1. **Backward-compatible v1.0 JSON deserialization:** Existing v1.0 `AppSettings` and `CalloutDeck` JSON without v1.1 fields (`arabicFontStyle`, `animation`, `loopAnimation`, `proLicenseKey`, etc.) must deserialize cleanly with sensible defaults. *(Pinned in Task 1.)*
2. **Arabic grapheme & harakat cursor/backspace safety:** Pressing backspace after a letter + harakah (`بً`) must delete only the combining harakah first (not corrupt surrogate pairs or leave orphaned marks), and `**focus**` wrapping must handle Arabic + harakat cleanly. *(Pinned in Task 2.)*
3. **Ligature-safe Arabic animation & unclosed `**` markers:** `TYPEWRITER` on Arabic text must reveal on word boundaries (preserving cursive joins), and stray/unclosed `**` in user text must render literally without crashing or hiding text. *(Pinned in Task 3.)*
4. **Half-Screen Reaction Camera rotation & split bounds:** Dragging the split handle or rotating Portrait ↔ Landscape must keep `HALF_TOP` / `HALF_BOTTOM` within `30%..65%` screen height and never cover the Edge Pill. *(Pinned in Task 4.)*
5. **Biometric lockout & Pro license key validation edge cases:** Enabling App Lock on a device without enrolled biometrics/PIN must fail gracefully without permanently locking the user out; license verification must tolerate lowercase/spaces/hyphens and reject tampered/forged keys cleanly. *(Pinned in Tasks 1 & 5.)*

---

## Tasks

### Task 1: Security Foundation, Offline Pro Licensing, APK Integrity & v1.1 Settings/Deck Models
- **Files:** `AppSettings.kt`, `CalloutDeckModels.kt`, `security/ProLicenseManager.kt`, `security/ApkIntegrityChecker.kt`, `security/LegalPolicyContent.kt`, `tools/generate-smartcast-pro-key.ps1`, plus unit tests (`ProLicenseManagerTest.kt`, updated `AppSettingsTest.kt`, `DeckJsonCodecTest.kt`).
- **Deliverable:** Backward-compatible v1.1 settings & deck models (`ArabicFontStyle`, `CalloutAnimation`, `CameraLayoutMode`, `CardTheme.TAJWEED_GOLD`), offline HMAC-SHA256 `SMARTCAST-PRO-...` license validator/generator + `ProEntitlements`, release signing cert SHA-256 verifier, and full Terms/Policy legal text.

### Task 2: Bundled SIL OFL Quranic/Naskh Arabic Fonts & In-App Arabic + Harakat Keyboard
- **Files:** `app/src/main/res/font/{amiri_quran,amiri_regular,amiri_bold,scheherazade_new_regular,scheherazade_new_bold}.ttf`, `text/ArabicTypography.kt`, `text/ArabicKeypadLayout.kt`, `text/ArabicKeypadCompose.kt`, `text/ArabicKeypadView.kt`, plus unit tests (`ArabicKeypadLayoutTest.kt`, `ArabicTypographyTest.kt`).
- **Deliverable:** Authentic Mushaf/Tajweed fonts (`نْ`, `بً بٍ بٌ`, `ۡ` open sukun, maddah, shadda), Arabic script detection + generous harakat padding helper, and complete embedded Arabic+Harakat+`★ Focus` keypad for both Compose (`DecksScreen`) and View (`LiveWriterActivity`) with 1-tap `EN ⌨ / عربي` switch.

### Task 3: Multi-Style 60fps Animated & Focus-Part Callout Text Engine
- **Files:** `text/CalloutTextAnimator.kt`, `overlay/PopUpCalloutView.kt`, `overlay/PresenterOverlayService.kt` (pass font/animation settings + Pro gating check), plus unit tests (`CalloutTextAnimatorTest.kt`).
- **Deliverable:** Pure-Kotlin `CalloutTextAnimator` (`parseFocusSpans`, ligature-safe `computeTypewriterVisibleLength`, `computeSpotlightWordIndex`, `computeFocusHighlightIntensity`) + upgraded 60fps `PopUpCalloutView` supporting all 7 `CalloutAnimation` styles, `TAJWEED_GOLD` theme, bundled Arabic fonts, and Repeat Loop.

### Task 4: Social-Media Reaction Camera Modes (Half-Screen Top/Bottom, 1/3 Corner Box & Draggable Split Handle)
- **Files:** `camera/CameraLayoutGeometry.kt`, `camera/CameraBubbleModels.kt`, `camera/CameraBubbleOverlayView.kt`, `camera/CameraOverlayController.kt`, `overlay/EdgePillView.kt`, `overlay/PresenterOverlayService.kt`, plus unit tests (`CameraLayoutGeometryTest.kt`).
- **Deliverable:** `HALF_TOP`, `HALF_BOTTOM` (full-width + draggable 30%–65% split-height handle), `CORNER_LARGE` (1/3 reaction box), 1-Tap Expand/Shrink button (`⤢`/`⤡`), Quick Camera Menu layout chips, and Pro entitlement gating for Reaction Camera & AI Background Removal.

### Task 5: Branded Launch Screen, Mandatory Terms Gate, Biometric/PIN App Lock & v1.1 Compose UI
- **Files:** `app/build.gradle.kts` (`androidx.biometric:biometric:1.1.0`, `versionCode = 2`, `versionName = "1.1.0"`, `RELEASE_CERT_SHA256` buildConfigField), `ui/LaunchAndSecurityScreens.kt`, `ui/MainActivity.kt`, `ui/HomeScreen.kt`, `ui/DecksScreen.kt`, `ui/SettingsScreen.kt`, `overlay/LiveWriterActivity.kt`, `app/proguard-rules.pro`.
- **Deliverable:** Animated SmartCast Launch Screen, mandatory Terms & Policy consent gate, optional Biometric/PIN App Lock, Offline Pro Activation dialog + Verified APK badge, embedded Arabic+Harakat keypad in `DecksScreen` & `LiveWriterActivity`, Tajweed Gold + 7 animation pickers, and Settings Legal/License/Security section.

### Task 6: Final Verification, Signed SmartCast v1.1.0 APK, Phone Install via `adb`, GitHub & SmartStudioVault Publish
- **Deliverable:** Full unit test pass, R8-shrunk signed `SmartCast v1.1.0` Release APK, live install + `logcat` verification on Samsung S20 Ultra (`R3CN50L4A0H`), owner Pro activation key generated, `feat/smartcast-v1.1` merged to `main` & pushed to GitHub (`v1.1.0` Release), and updated on `SmartStudioVault` (`public/downloads/smartcast.apk`, `apps.json`).
