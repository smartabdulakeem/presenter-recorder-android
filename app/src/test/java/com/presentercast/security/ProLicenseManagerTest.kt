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
}
