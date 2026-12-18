package com.presentercast.security

import com.presentercast.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProLicenseManagerTest {

    @Test
    fun generatedKeyVerifiesAcrossCaseAndWhitespaceVariations() {
        val key = ProLicenseManager.generateKey("OWNER-01")
        assertTrue("Expected SMARTCAST-PRO-<8>-<8> format, got: $key", key.startsWith("SMARTCAST-PRO-"))
        assertEquals(31, key.length) // SMARTCAST-PRO- (14) + 8 + '-' (1) + 8 = 31
        val parts = key.split("-")
        assertEquals(4, parts.size)
        assertEquals("SMARTCAST", parts[0])
        assertEquals("PRO", parts[1])
        assertEquals(8, parts[2].length)
        assertEquals(8, parts[3].length)

        val directResult = ProLicenseManager.verifyKey(key)
        assertTrue("Expected Valid for direct key, got $directResult", directResult is LicenseVerificationResult.Valid)
        val expectedNormalized = (directResult as LicenseVerificationResult.Valid).normalizedKey
        assertEquals(key, expectedNormalized)

        val variations = listOf(
            key.lowercase(),
            "  $key  ",
            "  ${key.lowercase()} \n\t ",
            key.replace("-", " "),
            key.replace("SMARTCAST-PRO-", "smartcast pro "),
            "smartcast-pro  ${parts[2].lowercase()}  ${parts[3].lowercase()}",
            "SMARTCASTPRO-${parts[2]}-${parts[3]}"
        )

        variations.forEach { variant ->
            val res = ProLicenseManager.verifyKey(variant)
            assertTrue("Expected Valid for variant '$variant', got $res", res is LicenseVerificationResult.Valid)
            assertEquals(expectedNormalized, (res as LicenseVerificationResult.Valid).normalizedKey)
            assertEquals(parts[2], res.payload)
        }
    }

    @Test
    fun tamperedOrForgedKeysAreRejected() {
        val validKey = ProLicenseManager.generateKey("CREATOR-2026")
        val parts = validKey.split("-")
        val payload = parts[2]
        val sig = parts[3]

        val mutatedChar = if (sig.last() == 'A') 'B' else 'A'
        val tamperedSigKey = "SMARTCAST-PRO-$payload-${sig.dropLast(1)}$mutatedChar"

        val mutatedPayloadChar = if (payload.first() == 'A') 'B' else 'A'
        val tamperedPayloadKey = "SMARTCAST-PRO-$mutatedPayloadChar${payload.drop(1)}-$sig"

        val invalidCandidates = listOf(
            "",
            "   ",
            "SMARTCAST-PRO",
            "SMARTCAST-PRO-$payload",
            "SMARTCAST-PRO-${payload.take(7)}-$sig",
            "SMARTCAST-PRO-$payload-${sig.take(7)}",
            "OTHERAPP-PRO-$payload-$sig",
            "SMARTCAST-FREE-$payload-$sig",
            tamperedSigKey,
            tamperedPayloadKey,
            "SMARTCAST-PRO-AAAAAAAA-BBBBBBBB"
        )

        invalidCandidates.forEach { candidate ->
            val result = ProLicenseManager.verifyKey(candidate)
            assertTrue("Expected Invalid for '$candidate', got $result", result is LicenseVerificationResult.Invalid)
        }
    }

    @Test
    fun resolveEntitlementsMatchesFreeVsProSplit() {
        val freeSettings = AppSettings(proLicenseKey = "")
        val freeEntitlements = ProLicenseManager.resolveEntitlements(freeSettings)
        assertFalse(freeEntitlements.isPro)
        assertFalse(freeEntitlements.canUseReactionCamera)
        assertFalse(freeEntitlements.canUseAiBackgroundRemoval)
        assertFalse(freeEntitlements.canUseAdvancedTextAnimations)
        assertFalse(freeEntitlements.canUseTajweedGoldTheme)
        assertFalse(freeEntitlements.canUseAppLock)

        val invalidSettings = AppSettings(proLicenseKey = "SMARTCAST-PRO-AAAAAAAA-BBBBBBBB")
        val invalidEntitlements = ProLicenseManager.resolveEntitlements(invalidSettings)
        assertFalse(invalidEntitlements.isPro)
        assertFalse(invalidEntitlements.canUseReactionCamera)
        assertFalse(invalidEntitlements.canUseAiBackgroundRemoval)
        assertFalse(invalidEntitlements.canUseAdvancedTextAnimations)
        assertFalse(invalidEntitlements.canUseTajweedGoldTheme)
        assertFalse(invalidEntitlements.canUseAppLock)

        val validKey = ProLicenseManager.generateKey("PRO-USER")
        val proSettings = AppSettings(proLicenseKey = validKey.lowercase())
        val proEntitlements = ProLicenseManager.resolveEntitlements(proSettings)
        assertTrue(proEntitlements.isPro)
        assertTrue(proEntitlements.canUseReactionCamera)
        assertTrue(proEntitlements.canUseAiBackgroundRemoval)
        assertTrue(proEntitlements.canUseAdvancedTextAnimations)
        assertTrue(proEntitlements.canUseTajweedGoldTheme)
        assertTrue(proEntitlements.canUseAppLock)
    }

    @Test
    fun apkIntegrityVerifierHandlesOfficialDebugAndTamperedCerts() {
        val official = ApkIntegrityChecker.EXPECTED_RELEASE_CERT_SHA256
        assertEquals(
            IntegrityStatus.VERIFIED_OFFICIAL,
            ApkIntegrityChecker.verifySigningCertificate(official, isDebugBuild = false)
        )
        assertEquals(
            IntegrityStatus.VERIFIED_OFFICIAL,
            ApkIntegrityChecker.verifySigningCertificate(official.lowercase(), isDebugBuild = false)
        )
        assertEquals(
            IntegrityStatus.VERIFIED_OFFICIAL,
            ApkIntegrityChecker.verifySigningCertificate(
                official.chunked(2).joinToString(":"),
                isDebugBuild = false
            )
        )
        assertEquals(
            IntegrityStatus.DEBUG_BUILD,
            ApkIntegrityChecker.verifySigningCertificate(official, isDebugBuild = true)
        )
        assertEquals(
            IntegrityStatus.DEBUG_BUILD,
            ApkIntegrityChecker.verifySigningCertificate(null, isDebugBuild = true)
        )
        assertEquals(
            IntegrityStatus.UNVERIFIED_TAMPERED,
            ApkIntegrityChecker.verifySigningCertificate(
                "0000000000000000000000000000000000000000000000000000000000000000",
                isDebugBuild = false
            )
        )
        assertEquals(
            IntegrityStatus.UNVERIFIED_TAMPERED,
            ApkIntegrityChecker.verifySigningCertificate(null, isDebugBuild = false)
        )
        assertEquals(
            IntegrityStatus.UNVERIFIED_TAMPERED,
            ApkIntegrityChecker.verifySigningCertificate("   ", isDebugBuild = false)
        )
    }

    @Test
    fun threeDayFreeTrialUnlocksProAndExpiresAfter72HoursWithRollbackGuard() {
        val t0 = 1_760_000_000_000L
        val settings = AppSettings(firstLaunchEpochMs = t0)

        // Immediately after install -> active 3-day trial
        val startEnt = ProLicenseManager.resolveEntitlements(settings, nowEpochMs = t0 + 1_000L)
        assertTrue(startEnt.isPro)
        assertEquals(AccessTier.FREE_TRIAL, startEnt.accessTier)
        assertTrue(startEnt.canUseReactionCamera)
        assertTrue(startEnt.canUseAiBackgroundRemoval)
        assertTrue(startEnt.canUseAdvancedTextAnimations)
        assertTrue(startEnt.canUseTajweedGoldTheme)
        assertTrue(startEnt.canUseAppLock)
        assertTrue(startEnt.trialRemainingMs > 0L)

        // 1 millisecond before 72h -> still active
        val nearEndEnt = ProLicenseManager.resolveEntitlements(
            settings,
            nowEpochMs = t0 + ProLicenseManager.TRIAL_DURATION_MS - 1L
        )
        assertTrue(nearEndEnt.isPro)
        assertEquals(AccessTier.FREE_TRIAL, nearEndEnt.accessTier)

        // Exactly at 72h -> expired
        val expiredEnt = ProLicenseManager.resolveEntitlements(
            settings,
            nowEpochMs = t0 + ProLicenseManager.TRIAL_DURATION_MS
        )
        assertFalse(expiredEnt.isPro)
        assertEquals(AccessTier.FREE_EXPIRED, expiredEnt.accessTier)
        assertEquals(0L, expiredEnt.trialRemainingMs)

        // Backward clock tampering (> 5 min before install) -> treated as expired
        val rolledBackEnt = ProLicenseManager.resolveEntitlements(
            settings,
            nowEpochMs = t0 - 10L * 60L * 1000L
        )
        assertFalse(rolledBackEnt.isPro)
        assertEquals(AccessTier.FREE_EXPIRED, rolledBackEnt.accessTier)
    }

    @Test
    fun cachedSmartSystemCloudKeysUnlockLifetimeAndRespectExpiration() {
        val now = 1_760_000_000_000L
        val lifetimeSettings = AppSettings(
            cachedCloudLicenseKey = "SC-PRO-3650D-7A9C4E",
            cachedCloudExpiresAtEpochMs = 0L
        )
        val lifetimeEnt = ProLicenseManager.resolveEntitlements(lifetimeSettings, nowEpochMs = now)
        assertTrue(lifetimeEnt.isPro)
        assertEquals(AccessTier.PAID_PRO, lifetimeEnt.accessTier)
        assertTrue(lifetimeEnt.isCloudLicense)

        val validTimedSettings = AppSettings(
            cachedCloudLicenseKey = "SC-PRO-30D-AABBCC",
            cachedCloudExpiresAtEpochMs = now + 86_400_000L
        )
        assertTrue(ProLicenseManager.resolveEntitlements(validTimedSettings, nowEpochMs = now).isPro)

        val expiredTimedSettings = AppSettings(
            cachedCloudLicenseKey = "SC-PRO-30D-AABBCC",
            cachedCloudExpiresAtEpochMs = now - 1_000L
        )
        assertFalse(ProLicenseManager.resolveEntitlements(expiredTimedSettings, nowEpochMs = now).isPro)
    }

    @Test
    fun smartSystemFirestoreDocumentParserValidatesActiveRevokedExpiredWrongAppAndMasterPass() {
        val now = 1_760_000_000_000L // 2025-10-10T...

        val activeLifetimeJson = """
            {
              "name": "projects/the-reading-blueprints-3745d/databases/(default)/documents/smart_system_licenses/SC-PRO-3650D-7A9C4E",
              "fields": {
                "license_key": { "stringValue": "SC-PRO-3650D-7A9C4E" },
                "app_id": { "stringValue": "smartcast" },
                "status": { "stringValue": "active" },
                "tier": { "stringValue": "pro" },
                "recipient_name": { "stringValue": "Creator A" },
                "expires_at": { "stringValue": "Lifetime" }
              }
            }
        """.trimIndent()
        val okLifetime = SmartSystemLicenseClient.parseFirestoreLicenseDocument(
            activeLifetimeJson,
            "sc-pro-3650d-7a9c4e",
            nowEpochMs = now
        )
        assertTrue(okLifetime is CloudLicenseResult.Valid)
        okLifetime as CloudLicenseResult.Valid
        assertEquals("SC-PRO-3650D-7A9C4E", okLifetime.normalizedKey)
        assertEquals(0L, okLifetime.expiresAtEpochMs)

        val masterPassJson = """
            {
              "fields": {
                "license_key": { "stringValue": "SS-PRO-60D-B712A4" },
                "app_id": { "stringValue": "smartstudio" },
                "status": { "stringValue": "active" },
                "tier": { "stringValue": "pro" },
                "expires_at": { "stringValue": "2027-01-06T01:30:54.985Z" }
              }
            }
        """.trimIndent()
        val okMaster = SmartSystemLicenseClient.parseFirestoreLicenseDocument(
            masterPassJson,
            "SS-PRO-60D-B712A4",
            nowEpochMs = now
        )
        assertTrue("Studio Master Pass SS-* should unlock SmartCast", okMaster is CloudLicenseResult.Valid)

        val revokedJson = activeLifetimeJson.replace("\"active\"", "\"revoked\"")
        assertTrue(
            SmartSystemLicenseClient.parseFirestoreLicenseDocument(revokedJson, "SC-PRO-3650D-7A9C4E", now) is CloudLicenseResult.Invalid
        )

        val wrongAppJson = activeLifetimeJson.replace("\"smartcast\"", "\"siteest\"")
        assertTrue(
            SmartSystemLicenseClient.parseFirestoreLicenseDocument(wrongAppJson, "SC-PRO-3650D-7A9C4E", now) is CloudLicenseResult.Invalid
        )

        val expiredJson = activeLifetimeJson.replace("\"Lifetime\"", "\"2020-01-01T00:00:00Z\"")
        assertTrue(
            SmartSystemLicenseClient.parseFirestoreLicenseDocument(expiredJson, "SC-PRO-3650D-7A9C4E", now) is CloudLicenseResult.Invalid
        )
    }
}
