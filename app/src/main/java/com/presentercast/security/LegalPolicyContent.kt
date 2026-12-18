package com.presentercast.security

/**
 * Offline bundled Terms of Use and Privacy Policy content for SmartCast v1.1.
 */
object LegalPolicyContent {
    const val CURRENT_POLICY_VERSION = 1

    val termsTitle: String = "SmartCast Terms of Use"

    val termsBody: String = """
        1. Offline Presenter Tool
        SmartCast is a 100% offline screen-recording, floating overlay, and callout presentation utility. All recordings, callout decks, settings, and Pro license checks operate locally on your device.

        2. User Responsibility & Content Rights
        You are solely responsible for the screen content, camera feed, audio, and callout text you record or share using SmartCast. Only capture or publish third-party apps, media, or conversations when you have the legal right or permission to do so.

        3. Permissions & Safety
        Screen capture, camera, microphone, and display-over-other-apps permissions are used strictly while you actively preview or record. You may revoke any permission at any time in Android Settings.

        4. Pro Licensing
        SmartCast Pro features unlock locally via a valid offline license key (`SMARTCAST-PRO-...`). Keep your personal license key private.
    """.trimIndent()

    val privacyTitle: String = "SmartCast Privacy Policy"

    val privacyBody: String = """
        1. Zero Telemetry & Zero Cloud Uploads
        SmartCast does not collect analytics, crash telemetry, advertising identifiers, or usage logs. No audio, video, camera frames, drawings, or callout decks leave your device unless you manually share an exported file.

        2. On-Device Processing Only
        • Screen, camera, and microphone streams are encoded directly to your device's Movies/SmartCast directory only during active recording.
        • Optional AI background segmentation runs locally on-device.
        • App Lock preferences and Pro license verification remain strictly local.

        3. Local Storage
        Settings and callout decks are stored inside the app's private storage and can be cleared or uninstalled by you at any time.
    """.trimIndent()
}
