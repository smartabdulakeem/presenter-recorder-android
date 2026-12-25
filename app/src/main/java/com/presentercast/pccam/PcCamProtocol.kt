package com.presentercast.pccam

import java.net.URI
import java.util.Locale

/**
 * Validated local SmartCast Desktop pairing endpoint parsed from Desktop's QR code or USB intent.
 */
data class PcCamEndpoint(
    val host: String,
    val port: Int,
    val token: String,
    val useTls: Boolean
) {
    val isUsbLocalhost: Boolean
        get() = host == "127.0.0.1"

    val transportLabel: String
        get() = if (isUsbLocalhost) "USB Cable" else "Wi-Fi / Hotspot"

    val wsNativeUrl: String
        get() {
            val scheme = if (useTls) "wss" else "ws"
            return "$scheme://$host:$port/ws-native?token=$token"
        }
}

/**
 * Pure-JVM parser & security validator for SmartCast Desktop camera pairing URLs.
 *
 * Security invariant: ONLY accepts private LAN IPv4 addresses (RFC1918: 10/8, 172.16/12, 192.168/16)
 * or USB loopback (127.0.0.1) paired with a valid 32-character hexadecimal session token.
 * Scanning any public internet URL is strictly rejected so camera frames can never leave the local network.
 */
object PcCamProtocol {

    private val TOKEN_HEX_32 = Regex("^[A-Fa-f0-9]{32}$")

    fun isPrivateLanOrLoopback(host: String): Boolean {
        val trimmed = host.trim()
        if (trimmed == "127.0.0.1") return true
        val parts = trimmed.split('.')
        if (parts.size != 4) return false
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return false
            val v = part.toIntOrNull() ?: return false
            if (v !in 0..255) return false
            octets[i] = v
        }
        val a = octets[0]
        val b = octets[1]
        return when {
            a == 10 -> true
            a == 192 && b == 168 -> true
            a == 172 && b in 16..31 -> true
            else -> false
        }
    }

    fun parsePairingUrl(rawUrl: String): Result<PcCamEndpoint> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pairing URL is empty."))
        }

        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid SmartCast pairing URL."))

        val scheme = uri.scheme?.lowercase(Locale.US) ?: ""
        val useTls = when (scheme) {
            "https", "wss" -> true
            "http", "ws" -> false
            else -> return Result.failure(
                IllegalArgumentException("Unsupported URL scheme '$scheme'. Scan the QR code inside SmartCast Desktop.")
            )
        }

        val host = uri.host?.trim().orEmpty()
        if (!isPrivateLanOrLoopback(host)) {
            return Result.failure(
                IllegalArgumentException("Refused non-local host '$host'. SmartCast PC Camera only connects over local Wi-Fi, Hotspot, or USB.")
            )
        }

        // Plaintext HTTP/WS is only allowed over USB loopback (127.0.0.1).
        if (!useTls && host != "127.0.0.1") {
            return Result.failure(
                IllegalArgumentException("Wi-Fi / Hotspot connections must use encrypted https:// or wss://.")
            )
        }

        val port = uri.port
        if (port !in 1..65535) {
            return Result.failure(IllegalArgumentException("Missing or invalid SmartCast port."))
        }

        val token = extractQueryParam(uri.rawQuery.orEmpty(), "token")
            ?.trim()
            ?.uppercase(Locale.US)
            .orEmpty()

        if (!TOKEN_HEX_32.matches(token)) {
            return Result.failure(
                IllegalArgumentException("Invalid or missing SmartCast session token. Refresh the QR code on your PC.")
            )
        }

        return Result.success(
            PcCamEndpoint(
                host = host,
                port = port,
                token = token,
                useTls = useTls
            )
        )
    }

    private fun extractQueryParam(rawQuery: String, key: String): String? {
        if (rawQuery.isEmpty()) return null
        for (pair in rawQuery.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = pair.substring(0, eq)
                if (k == key) {
                    return pair.substring(eq + 1)
                }
            }
        }
        return null
    }
}
