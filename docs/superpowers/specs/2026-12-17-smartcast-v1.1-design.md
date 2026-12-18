# SmartCast Android v1.1 — Arabic/Harakat, Animated Text, Reaction Camera & Security Design

**Status:** Approved
**Date:** 2026-12-17
**Base Version:** SmartCast Android v1.0.0 (`main` @ `7643c1e`, 74/74 unit tests passing, 25.28 MB signed Release APK)

---

## 1. Intent & Why

Expand **SmartCast** from a lean teaching screen recorder into a complete studio for **bilingual English + Arabic/Quran/Tajweed educators** and **social-media video reaction creators**, while securing the app with a branded launch flow, legal consent gate, APK integrity checks, optional biometric/PIN app lock, and an offline Pro activation key system ready for commercialization on SmartStudioVault / Gumroad / Paystack.

---

## 2. Approaches Considered

| Approach | Summary | Trade-offs |
|---|---|---|
| **Approach A: Native In-App Arabic+Harakat Keypad + Native 60fps Text Animator + Split-Screen Camera Window + Offline Signed Pro Keys *(Recommended)*** | Bundle OFL **Amiri Quran** & **Scheherazade New** TTF fonts; embed a 1-tap Arabic+Harakat keypad directly inside Deck Editor & Live Writer (with instant EN/System-keyboard toggle); animate text natively via `ValueAnimator` + `SpannableString` (preserving Arabic cursive shaping); extend `CameraBubbleOverlayView` to full-width Half-Screen Top/Bottom + draggable split handle; verify offline cryptographic license keys (`SMARTCAST-PRO-...`) + Android Biometric/PIN lock + release signature check. | **Pros:** Zero OS keyboard setup friction for users, 100% offline, ~1 MB total APK size increase, buttery 60fps animations, Arabic ligatures never break, and you can generate/sell Pro keys anytime with zero server cost. **Cons:** Custom keypad only appears inside SmartCast (not inside WhatsApp/other apps), which is actually ideal for a focused presenter app. |
| **Approach B: System-Wide Android IME Keyboard + Cloud License Server** | Build a full Android `InputMethodService` (users must enable it in Android System Settings → Language & Input) and wire online license verification to a hosted server. | **Pros:** Arabic keypad usable outside SmartCast; real-time remote key revocation. **Cons:** High onboarding friction (many users abandon apps asking to enable a system keyboard), breaks SmartCast's 100% offline promise, and adds server maintenance/outage risk. |

**Recommendation:** **Approach A** — keeps SmartCast 100% offline, fast, lean, and frictionless for educators and creators.

---

## 3. Feature Design (v1.1)

### 3.1 Calligraphic Arabic Fonts & Tajweed Gold Theme
* **Bundled OFL Fonts (`app/src/main/res/font/`):**
  * **Amiri Quran** (`amiri_quran.ttf`) — classic Mushaf Naskh with authentic open-circle Quranic sukun (`ۡ`), maddah (`ٓ`), superscript alif (`ٰ`), and exact harakat stacking (matches the Taj Quran Academy reference screenshot).
  * **Amiri Bold / Regular** (`amiri_regular.ttf`, `amiri_bold.ttf`) — crisp calligraphic display Arabic for titles and cards.
  * **Scheherazade New** (`scheherazade_new_regular.ttf`, `scheherazade_new_bold.ttf`) — high-legibility scholarly Naskh with full Unicode 14 Arabic/harakat support.
* **New Card Theme:** `TAJWEED_GOLD` — warm dark espresso background (`#1E160F`), subtle gold border, warm gold Arabic script (`#F2C94C`), crisp cream Latin caption text (`#F8F4EC`) — matching the reference screenshot.
* **Font Selector in Settings & Deck Editor:** `Amiri Quran` (default for Arabic), `Amiri Bold`, `Scheherazade New`, or `System Default`, with automatic generous line-height (`1.45x`) and vertical padding so tall harakat/shadda/tanween marks are never clipped.

### 3.2 Built-In In-App Arabic + Harakat Keyboard
* Embedded directly inside **Deck Card Editor** (`DecksScreen`) and **Live Writer** (`LiveWriterActivity`) — no Android System Settings IME setup required.
* **Top Harakat & Tajweed Bar (1-tap directly above letters):**
  * `َ` Fatha · `ِ` Kasra · `ُ` Damma · `ً` Fathatan · `ٍ` Kasratan · `ٌ` Dammatan · `ّ` Shadda · `ْ` Sukun · `ۡ` Quranic Open Sukun · `ٰ` Small Alif · `ٓ` Maddah · `ـ` Tatweel
  * **`★ Focus` button:** Wraps selected text (or inserts `**...**`) so that exact word, letter, or harakah animates on screen.
* **3-Row Arabic Keypad:** Full 28 letters + Hamza/Alef variants (`أ إ آ ة ى ؤ ئ ء`), Arabic space/backspace/newline, plus quick preset showcase symbols (`نْ`, `بً بٍ بٌ`, `مّ`).
* **1-Tap Language Switch (`EN ⌨ / عربي`):** Instantly switches between the SmartCast Arabic+Harakat keypad and the phone's normal English system keyboard (hiding the Android IME cleanly when SmartCast's Arabic keypad is active so the two never overlap!).

### 3.3 Multi-Style Animated & Part-Moving Callout Text (English & Arabic)
Added to `CalloutCard` (backward-compatible `v1` JSON optional fields `animation` & `loopAnimation`) and `AppSettings`:
1. **`POP` (Pop & Hold):** Classic spring pop-in and hold.
2. **`TYPEWRITER`:** Progressive reveal — character-by-character for English and ligature-safe word/grapheme reveal for Arabic (so Arabic letters never detach while typing!).
3. **`WORD_SPOTLIGHT`:** Loops highlighting each word sequentially with a glowing pill badge (just like `"or a [tanween,]"` in the screenshot).
4. **`PULSE_LOOP`:** Continuous smooth rhythmic breathing/scale emphasis.
5. **`FLOAT_BOUNCE`:** Gentle continuous vertical float/bounce motion.
6. **`KINETIC_DROP`:** Dynamic scale-drop / slide-in entrance per word/line.
7. **`FOCUS_PART` (Specific Part Moving/Glowing):** Any text wrapped in `**...**` (via the keypad's `★ Focus` button) animates continuously while surrounding text stays steady:
   * Standalone words or standalone showcase glyphs (like `**نْ**` or `**tanween**`) pulse/bounce + glow gold.
   * Letters or harakat inside a connected Arabic word animate via smooth gold/cyan glow-color cycling (`ForegroundColorSpan` / highlight span) so cursive Arabic joining stays 100% unbroken!
* **Repeat Loop toggle** (per card or global setting): Keeps the animation repeating smoothly on screen until hold expires or the user taps to dismiss.

### 3.4 Social-Media Reaction Camera Layouts
Extend `CameraShape` / `CameraLayoutMode` in `CameraBubbleOverlayView`, `CameraOverlayController`, and the Quick Camera Menu:
* **Floating Bubbles (existing):** `Circle`, `Box`, `Capsule`, `Cutout` (`Small` / `Medium` / `Large` + pinch resize).
* **NEW Reaction Layouts:**
  * **`HALF_TOP` (Half-Screen Top):** Full-width camera docked cleanly to the top half of the screen (default 45–50% height) while TikTok/Reels/YouTube plays in the bottom half.
  * **`HALF_BOTTOM` (Half-Screen Bottom):** Full-width camera docked cleanly to the bottom half while the social video plays in the top half.
  * **`CORNER_LARGE` (1/3 Screen Reaction Box):** Large vertical portrait reaction window docked in any corner.
* **Draggable Split-Height Handle:** In `HALF_TOP` / `HALF_BOTTOM`, a slim translucent drag bar along the inner edge lets the creator smoothly resize the camera between **30% and 65%** of screen height live!
* **1-Tap Expand / Shrink Button:** Small unobtrusive corner button on the camera view to quickly toggle between your Reaction layout (Half-Screen) and compact Bubble mid-recording!

### 3.5 Branded Launch Screen, Legal Gate & Full Security Suite
1. **Branded Launch / Splash Screen:** Clean SmartCast animated launch screen with logo, tagline, and version badge.
2. **Mandatory First-Run Terms & Conditions + Policy of Use Gate:**
   * First launch displays scrollable **SmartCast Terms & Conditions** and **Privacy / Policy of Use** (100% offline processing, creator responsibility for screen-recording & copyright/privacy consent, no warranty/liability).
   * User must check *"I have read and agree to the SmartCast Terms & Policy of Use"* and tap **Accept & Continue** (persisted in `DataStore` with policy version `1`; always re-viewable inside Settings → *Legal & Security*).
3. **Offline Cryptographic Pro Activation Gate (Free vs. Pro):**
   * Offline signed activation key format: `SMARTCAST-PRO-<PAYLOAD>-<SIG>` verified locally via HMAC-SHA256 / Ed25519 (100% offline, zero server required, plus a local owner CLI script `tools/generate-license-key.kts` / `.ps1` so you can issue valid keys for Gumroad/Paystack/SmartStudioVault buyers!).
   * **Proposed Free vs. Pro split *(confirm or adjust)*:**
     * **Free Edition:** Full screen recording (720p/1080p), 1-Tap Draw Pill, all 13 arrow/Smart Auto-Gesture tools, standard Pop & Hold multilingual notes, standard Camera Bubble (Original background), built-in Arabic+Harakat keypad.
     * **Pro Edition (Activation Key):** Half-Screen / Split-Screen Reaction Camera, AI Camera Background Removal (Cutout / Solid / Blur), Advanced Animated & Focus-Part Text (`Typewriter`, `Word Spotlight`, `Focus Part`, `Kinetic Drop`, `Tajweed Gold` theme), and Biometric/PIN App Lock.
     * *(Note: We can also include an easy **"Owner / Free Test Mode"** toggle or issue your personal Pro key right away so you can test every Pro feature immediately on your phone!)*
4. **APK Integrity & Optional App Lock:**
   * **APK Signature Self-Check:** Verifies the app's release signing certificate SHA-256 at startup (in release builds) and flags tampered/repackaged clones.
   * **Optional Biometric / PIN App Lock:** Uses `androidx.biometric:biometric` (fingerprint / face / device PIN) when enabled in Settings → *Legal & Security* to lock SmartCast and protect saved scripts/decks.

---

## 4. Compatibility & Constraints
* Preserves all v1.0.0 guarantees: `minSdk = 29`, `targetSdk = 35`, `compileSdk = 36`, single-process lazy-loaded MediaPipe, Android 12+ canvas detach, Android 11–15 `FOREGROUND_SERVICE_TYPE_CAMERA`, zero GPL/FFmpeg deps, and backward-compatible `v1` JSON decks.
