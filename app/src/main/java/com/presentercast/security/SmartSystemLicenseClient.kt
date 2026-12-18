package com.presentercast.security

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

sealed class CloudLicenseResult {
    data class Valid(
        val normalizedKey: String,
        val expiresAtEpochMs: Long,
        val tier: String,
        val recipientName: String
    ) : CloudLicenseResult()

    data class Invalid(val reason: String) : CloudLicenseResult()
}

/**
 * Lightweight, zero-SDK Smart System Firestore REST license verifier for `SC-*` and `SS-*` keys.
 *
 * Verified keys are cached in DataStore (`cachedCloudLicenseKey` + `cachedCloudExpiresAtEpochMs`)
 * so SmartCast keeps running 100% offline after one-time activation.
 */
object SmartSystemLicenseClient {

    private const val FIRESTORE_COLLECTION_URL =
        "https://firestore.googleapis.com/v1/projects/the-reading-blueprints-3745d/databases/(default)/documents/smart_system_licenses"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 8_000

    private val SMART_SYSTEM_KEY_PATTERN =
        Regex("""^(SC|SS)-[A-Z0-9]+-[A-Z0-9]+-[A-F0-9]{6,}$""")

    private val json = Json { ignoreUnknownKeys = true }

    fun normalizeKey(rawKey: String): String =
        rawKey.trim().uppercase(Locale.US).replace(Regex("""\s+"""), "-")

    fun looksLikeSmartSystemKey(rawKey: String): Boolean {
        val normalized = normalizeKey(rawKey)
        return SMART_SYSTEM_KEY_PATTERN.matches(normalized)
    }

    suspend fun verifyCloudKey(
        rawKey: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): CloudLicenseResult = withContext(Dispatchers.IO) {
        val normalized = normalizeKey(rawKey)
        if (!SMART_SYSTEM_KEY_PATTERN.matches(normalized)) {
            return@withContext CloudLicenseResult.Invalid(
                "Key format must be SC-PRO-3650D-XXXXXX (Smart System / Paystack) or SMARTCAST-PRO-XXXXXXXX-XXXXXXXX."
            )
        }

        val encodedKey = URLEncoder.encode(normalized, "UTF-8")
        val endpoint = "$FIRESTORE_COLLECTION_URL/$encodedKey"

        var connection: HttpURLConnection? = null
        try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
            }
            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    parseFirestoreLicenseDocument(
                        rawJson = body,
                        requestedKey = normalized,
                        nowEpochMs = nowEpochMs
                    )
                }
                HttpURLConnection.HTTP_NOT_FOUND -> {
                    CloudLicenseResult.Invalid("License key not found in Smart System. Double-check your key and try again.")
                }
                else -> {
                    CloudLicenseResult.Invalid("Smart System returned status $code. Please try again shortly.")
                }
            }
        } catch (t: Throwable) {
            CloudLicenseResult.Invalid("Could not reach Smart System. Check your internet connection and try again.")
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Pure JVM parser for Firestore REST document responses so verification logic is 100% unit-testable.
     */
    fun parseFirestoreLicenseDocument(
        rawJson: String,
        requestedKey: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): CloudLicenseResult {
        val normalizedRequested = normalizeKey(requestedKey)
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return CloudLicenseResult.Invalid("Invalid response from Smart System.")

        val fields = root["fields"]?.jsonObject
            ?: return CloudLicenseResult.Invalid("Malformed Smart System license record.")

        val docKey = fields.readString("license_key").uppercase(Locale.US)
        if (docKey != normalizedRequested) {
            return CloudLicenseResult.Invalid("License key mismatch in Smart System record.")
        }

        val status = fields.readString("status").lowercase(Locale.US)
        if (status != "active") {
            return CloudLicenseResult.Invalid(
                when (status) {
                    "revoked" -> "This Smart System license key has been revoked."
                    "expired" -> "This Smart System license key has expired."
                    else -> "This license key is currently inactive ($status)."
                }
            )
        }

        val appId = fields.readString("app_id").lowercase(Locale.US)
        val isMasterPass = normalizedRequested.startsWith("SS-") || appId == "smartstudio"
        if (appId != "smartcast" && !isMasterPass) {
            return CloudLicenseResult.Invalid("This license key belongs to another SmartStudio app ($appId).")
        }

        val expiresAtRaw = fields.readString("expires_at").trim()
        val expiresAtEpochMs = parseExpirationEpochMs(expiresAtRaw)
            ?: return CloudLicenseResult.Invalid("Unrecognized expiration date on license key.")

        if (expiresAtEpochMs > 0L && nowEpochMs >= expiresAtEpochMs) {
            return CloudLicenseResult.Invalid("This Smart System license key has expired.")
        }

        val tier = fields.readString("tier").ifBlank { "pro" }.lowercase(Locale.US)
        val recipientName = fields.readString("recipient_name").ifBlank { "SmartCast Pro Creator" }

        return CloudLicenseResult.Valid(
            normalizedKey = normalizedRequested,
            expiresAtEpochMs = expiresAtEpochMs,
            tier = tier,
            recipientName = recipientName
        )
    }

    private fun parseExpirationEpochMs(raw: String): Long? {
        if (raw.isEmpty() || raw.equals("lifetime", ignoreCase = true) || raw.equals("null", ignoreCase = true)) {
            return 0L
        }
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    private fun JsonObject.readString(fieldName: String): String {
        val fieldObj = this[fieldName]?.jsonObject ?: return ""
        return fieldObj["stringValue"]?.jsonPrimitive?.content ?: ""
    }
}
