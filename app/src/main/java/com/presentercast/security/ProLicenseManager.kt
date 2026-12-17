package com.presentercast.security

import com.presentercast.settings.AppSettings
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class ProEntitlements(
    val isPro: Boolean,
    val canUseReactionCamera: Boolean,
    val canUseAiBackgroundRemoval: Boolean,
    val canUseAdvancedTextAnimations: Boolean,
    val canUseTajweedGoldTheme: Boolean,
    val canUseAppLock: Boolean
)

sealed class LicenseVerificationResult {
    data class Valid(val normalizedKey: String, val payload: String) : LicenseVerificationResult()
    data class Invalid(val reason: String) : LicenseVerificationResult()
}

/**
 * 100% offline Pro license key generator, verifier, and entitlement resolver.
 *
 * Key format: `SMARTCAST-PRO-<8_BASE32_PAYLOAD>-<8_BASE32_SIG>`
 * where `SIG` is the first 8 RFC 4648 Base32 chars (40 bits) of
 * `HMAC-SHA256(secret, "SMARTCAST-PRO:" + payload)`.
 */
object ProLicenseManager {

    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val HMAC_SECRET = "smartcast-v1.1-offline-hmac-2026-tajweed-pro"

    private val KEY_PATTERN = Regex("""^SMARTCAST[\s-]*PRO[\s-]*([A-Z2-7]{8})[\s-]*([A-Z2-7]{8})$""")
    private val BASE32_8_PATTERN = Regex("""^[A-Z2-7]{8}$""")

    fun generateKey(payload: String): String {
        val base32Payload = normalizePayloadToBase32(payload)
        val sig = computeSignature(base32Payload)
        return "SMARTCAST-PRO-$base32Payload-$sig"
    }

    fun verifyKey(rawKey: String): LicenseVerificationResult {
        if (rawKey.isBlank()) {
            return LicenseVerificationResult.Invalid("License key is blank.")
        }
        val normalizedInput = rawKey.trim().uppercase(Locale.US)
        val match = KEY_PATTERN.matchEntire(normalizedInput)
            ?: return LicenseVerificationResult.Invalid("Malformed SmartCast Pro license key format.")

        val payload = match.groupValues[1]
        val providedSig = match.groupValues[2]
        val expectedSig = computeSignature(payload)

        val isMatch = MessageDigest.isEqual(
            expectedSig.toByteArray(Charsets.US_ASCII),
            providedSig.toByteArray(Charsets.US_ASCII)
        )
        return if (isMatch) {
            LicenseVerificationResult.Valid(
                normalizedKey = "SMARTCAST-PRO-$payload-$providedSig",
                payload = payload
            )
        } else {
            LicenseVerificationResult.Invalid("Invalid SmartCast Pro license signature.")
        }
    }

    fun resolveEntitlements(settings: AppSettings): ProEntitlements {
        val isPro = verifyKey(settings.proLicenseKey) is LicenseVerificationResult.Valid
        return ProEntitlements(
            isPro = isPro,
            canUseReactionCamera = isPro,
            canUseAiBackgroundRemoval = isPro,
            canUseAdvancedTextAnimations = isPro,
            canUseTajweedGoldTheme = isPro,
            canUseAppLock = isPro
        )
    }

    private fun normalizePayloadToBase32(payload: String): String {
        val cleaned = payload.trim().uppercase(Locale.US).ifEmpty { "OWNER" }
        if (BASE32_8_PATTERN.matches(cleaned)) {
            return cleaned
        }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(cleaned.toByteArray(Charsets.UTF_8))
        return encodeBase32First5Bytes(hash)
    }

    private fun computeSignature(base32Payload: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(HMAC_SECRET.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM))
        val digest = mac.doFinal("SMARTCAST-PRO:$base32Payload".toByteArray(Charsets.UTF_8))
        return encodeBase32First5Bytes(digest)
    }

    private fun encodeBase32First5Bytes(bytes: ByteArray): String {
        require(bytes.size >= 5)
        var buffer = 0
        var bitsLeft = 0
        val out = StringBuilder(8)
        for (i in 0 until 5) {
            buffer = (buffer shl 8) or (bytes[i].toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                out.append(BASE32_ALPHABET[(buffer ushr bitsLeft) and 0x1F])
            }
        }
        return out.toString()
    }
}
