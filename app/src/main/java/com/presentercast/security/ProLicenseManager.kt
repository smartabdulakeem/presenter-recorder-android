package com.presentercast.security

import com.presentercast.settings.AppSettings
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class AccessTier {
    PAID_PRO,
    FREE_TRIAL,
    FREE_EXPIRED
}

data class ProEntitlements(
    val isPro: Boolean,
    val canUseReactionCamera: Boolean,
    val canUseAiBackgroundRemoval: Boolean,
    val canUseAdvancedTextAnimations: Boolean,
    val canUseTajweedGoldTheme: Boolean,
    val canUseAppLock: Boolean,
    val accessTier: AccessTier = if (isPro) AccessTier.PAID_PRO else AccessTier.FREE_EXPIRED,
    val trialRemainingMs: Long = 0L,
    val isCloudLicense: Boolean = false
)

sealed class LicenseVerificationResult {
    data class Valid(
        val normalizedKey: String,
        val payload: String,
        val isCloudKey: Boolean = false,
        val expiresAtEpochMs: Long = 0L
    ) : LicenseVerificationResult()

    data class Invalid(val reason: String) : LicenseVerificationResult()
}

/**
 * Pro license key verifier, 3-day free trial manager, and entitlement resolver.
 *
 * Supports:
 * 1. Smart System cloud-verified keys (`SC-PRO-3650D-XXXXXX` / `SS-*` Master Pass), cached locally for offline use.
 * 2. Offline HMAC-SHA256 keys (`SMARTCAST-PRO-<8_BASE32_PAYLOAD>-<8_BASE32_SIG>`).
 * 3. Built-in 3-day (72-hour) full-Pro free trial starting on first launch.
 */
object ProLicenseManager {

    const val PRO_PRICE_DISPLAY = "₦20,000"
    const val TRIAL_DURATION_DAYS = 3
    const val TRIAL_DURATION_MS = 3L * 24L * 60L * 60L * 1000L
    const val PAYSTACK_PURCHASE_URL = "https://smartstudioo.vercel.app/app.html?slug=smartcast"

    private const val CLOCK_ROLLBACK_GRACE_MS = 5L * 60L * 1000L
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
                payload = payload,
                isCloudKey = false,
                expiresAtEpochMs = 0L
            )
        } else {
            LicenseVerificationResult.Invalid("Invalid SmartCast Pro license signature.")
        }
    }

    fun resolveEntitlements(
        settings: AppSettings,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ProEntitlements {
        // 1. Offline HMAC Pro key
        if (verifyKey(settings.proLicenseKey) is LicenseVerificationResult.Valid) {
            return buildEntitlements(
                isPro = true,
                accessTier = AccessTier.PAID_PRO,
                trialRemainingMs = 0L,
                isCloudLicense = false
            )
        }

        // 2. Cached Smart System Cloud key (`SC-...` or `SS-...` master pass)
        val cloudKey = settings.cachedCloudLicenseKey
        if (cloudKey.isNotBlank() && SmartSystemLicenseClient.looksLikeSmartSystemKey(cloudKey)) {
            val exp = settings.cachedCloudExpiresAtEpochMs
            val notExpired = (exp == 0L) || (nowEpochMs < exp)
            if (notExpired) {
                return buildEntitlements(
                    isPro = true,
                    accessTier = AccessTier.PAID_PRO,
                    trialRemainingMs = 0L,
                    isCloudLicense = true
                )
            }
        }

        // 3. 3-Day (72-hour) Free Trial from firstLaunchEpochMs
        val trialRemaining = computeTrialRemainingMs(
            firstLaunchEpochMs = settings.firstLaunchEpochMs,
            nowEpochMs = nowEpochMs
        )
        if (trialRemaining > 0L) {
            return buildEntitlements(
                isPro = true,
                accessTier = AccessTier.FREE_TRIAL,
                trialRemainingMs = trialRemaining,
                isCloudLicense = false
            )
        }

        return buildEntitlements(
            isPro = false,
            accessTier = AccessTier.FREE_EXPIRED,
            trialRemainingMs = 0L,
            isCloudLicense = false
        )
    }

    fun computeTrialRemainingMs(
        firstLaunchEpochMs: Long,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Long {
        if (firstLaunchEpochMs <= 0L) return 0L
        // Guard against manual backward device clock tampering (> 5 min before install timestamp)
        if (nowEpochMs < firstLaunchEpochMs - CLOCK_ROLLBACK_GRACE_MS) {
            return 0L
        }
        val elapsed = (nowEpochMs - firstLaunchEpochMs).coerceAtLeast(0L)
        return (TRIAL_DURATION_MS - elapsed).coerceAtLeast(0L)
    }

    fun formatTrialRemaining(remainingMs: Long): String {
        if (remainingMs <= 0L) return "Trial ended"
        val totalMinutes = ((remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)
        val days = totalMinutes / (24L * 60L)
        val hours = (totalMinutes % (24L * 60L)) / 60L
        val mins = totalMinutes % 60L
        return when {
            days > 0L -> "${days}d ${hours}h left"
            hours > 0L -> "${hours}h ${mins}m left"
            else -> "${mins}m left"
        }
    }

    private fun buildEntitlements(
        isPro: Boolean,
        accessTier: AccessTier,
        trialRemainingMs: Long,
        isCloudLicense: Boolean
    ): ProEntitlements = ProEntitlements(
        isPro = isPro,
        canUseReactionCamera = isPro,
        canUseAiBackgroundRemoval = isPro,
        canUseAdvancedTextAnimations = isPro,
        canUseTajweedGoldTheme = isPro,
        canUseAppLock = isPro,
        accessTier = accessTier,
        trialRemainingMs = trialRemainingMs,
        isCloudLicense = isCloudLicense
    )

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
