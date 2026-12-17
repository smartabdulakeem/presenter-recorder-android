package com.presentercast.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.security.MessageDigest
import java.util.Locale

enum class IntegrityStatus {
    VERIFIED_OFFICIAL,
    DEBUG_BUILD,
    UNVERIFIED_TAMPERED
}

/**
 * Offline APK signing certificate integrity verifier (API 29+).
 */
object ApkIntegrityChecker {

    const val EXPECTED_RELEASE_CERT_SHA256 =
        "601E401EFAC110D383FDBB3130399B3A0B0028A47B3C774E3C48169B0627F274"

    fun verifySigningCertificate(
        actualCertSha256Hex: String?,
        isDebugBuild: Boolean
    ): IntegrityStatus {
        if (isDebugBuild) {
            return IntegrityStatus.DEBUG_BUILD
        }
        val normalized = actualCertSha256Hex
            ?.replace(":", "")
            ?.replace(Regex("\\s+"), "")
            ?.uppercase(Locale.US)
            ?: ""

        if (normalized.isEmpty()) {
            return IntegrityStatus.UNVERIFIED_TAMPERED
        }

        val matches = MessageDigest.isEqual(
            EXPECTED_RELEASE_CERT_SHA256.toByteArray(Charsets.US_ASCII),
            normalized.toByteArray(Charsets.US_ASCII)
        )
        return if (matches) IntegrityStatus.VERIFIED_OFFICIAL else IntegrityStatus.UNVERIFIED_TAMPERED
    }

    @Suppress("DEPRECATION")
    fun checkInstalledApk(context: Context): IntegrityStatus {
        val isDebugBuild = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebugBuild) {
            return verifySigningCertificate(actualCertSha256Hex = null, isDebugBuild = true)
        }

        val signerHashes = runCatching {
            val pkgInfo = context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES
            )
            val signingInfo = pkgInfo.signingInfo ?: return@runCatching emptyList()
            val signatures = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
            signatures.orEmpty().map { sig -> sha256Hex(sig.toByteArray()) }
        }.getOrElse { emptyList() }

        if (signerHashes.isEmpty()) {
            return verifySigningCertificate(actualCertSha256Hex = null, isDebugBuild = false)
        }

        val hasOfficial = signerHashes.any { hash ->
            verifySigningCertificate(hash, isDebugBuild = false) == IntegrityStatus.VERIFIED_OFFICIAL
        }
        return if (hasOfficial) {
            IntegrityStatus.VERIFIED_OFFICIAL
        } else {
            verifySigningCertificate(signerHashes.firstOrNull(), isDebugBuild = false)
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            hex.append(HEX_CHARS[v ushr 4])
            hex.append(HEX_CHARS[v and 0x0F])
        }
        return hex.toString()
    }

    private const val HEX_CHARS = "0123456789ABCDEF"
}
