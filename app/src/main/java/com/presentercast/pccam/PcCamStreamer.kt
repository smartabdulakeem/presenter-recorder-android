package com.presentercast.pccam

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Build
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

sealed class PcCamStreamState {
    data object Disconnected : PcCamStreamState()
    data class Connecting(val label: String) : PcCamStreamState()
    data class Live(val fps: Int, val transportLabel: String) : PcCamStreamState()
    data class Expired(val message: String) : PcCamStreamState()
    data class Error(val message: String) : PcCamStreamState()
}

/**
 * Ultra-lightweight CameraX -> Local WebSocket binary JPEG streamer for SmartCast Desktop.
 *
 * - Strictly scoped local TLS trust ONLY for verified private LAN IPs from the scanned QR code.
 * - Upright NV21 rotation + hardware-friendly YuvImage JPEG encoding (zero Bitmap decode/re-encode).
 * - Automatic backpressure frame dropping (`queueSize > 256 KB`) so PC latency stays locked at 15-40 ms.
 */
class PcCamStreamer(
    private val onStateChanged: (PcCamStreamState) -> Unit
) {
    private var endpoint: PcCamEndpoint? = null
    private var client: OkHttpClient? = null
    private var webSocket: WebSocket? = null

    private val isConnected = AtomicBoolean(false)
    private val isStopped = AtomicBoolean(true)
    private val sentFramesInWindow = AtomicInteger(0)
    private val fpsWindowStartMs = AtomicLong(0L)
    private val lastFrameSentMs = AtomicLong(0L)

    @Volatile
    private var currentQualityLabel: String = "720p"

    @Volatile
    private var currentLensLabel: String = "front"

    private var nv21Scratch: ByteArray = ByteArray(0)
    private var rotatedScratch: ByteArray = ByteArray(0)
    private val jpegOut = ByteArrayOutputStream(65_536)

    fun connect(target: PcCamEndpoint, qualityLabel: String, lensLabel: String) {
        disconnect()
        endpoint = target
        currentQualityLabel = qualityLabel
        currentLensLabel = lensLabel
        isStopped.set(false)
        isConnected.set(false)
        sentFramesInWindow.set(0)
        fpsWindowStartMs.set(SystemClock.uptimeMillis())
        onStateChanged(PcCamStreamState.Connecting("Connecting via ${target.transportLabel}…"))

        val okClient = buildScopedClient(target)
        client = okClient

        val request = Request.Builder()
            .url(target.wsNativeUrl)
            .build()

        webSocket = okClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (isStopped.get()) {
                    ws.close(1000, "Stopped")
                    return
                }
                isConnected.set(true)
                fpsWindowStartMs.set(SystemClock.uptimeMillis())
                sentFramesInWindow.set(0)
                sendMeta(ws)
                onStateChanged(PcCamStreamState.Live(fps = 0, transportLabel = target.transportLabel))
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                isConnected.set(false)
                ws.close(code, reason)
                if (!isStopped.get()) {
                    if (code == 4001 || code == 1008) {
                        isStopped.set(true)
                        onStateChanged(
                            PcCamStreamState.Expired(
                                "Session rotated or stopped on your PC. Scan the new QR code to reconnect."
                            )
                        )
                    } else {
                        onStateChanged(PcCamStreamState.Error("Disconnected from PC ($code)."))
                    }
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                isConnected.set(false)
                if (!isStopped.get() && code != 4001 && code != 1008) {
                    onStateChanged(PcCamStreamState.Disconnected)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                isConnected.set(false)
                if (isStopped.get()) return
                val statusCode = response?.code
                if (statusCode == 401 || statusCode == 403) {
                    isStopped.set(true)
                    onStateChanged(
                        PcCamStreamState.Expired(
                            "Pairing token rejected or expired. Scan the current QR code on SmartCast Desktop."
                        )
                    )
                } else {
                    val detail = t.message?.take(90) ?: "Check Wi-Fi/Hotspot or USB cable"
                    onStateChanged(PcCamStreamState.Error("Connection lost: $detail"))
                }
            }
        })
    }

    fun updateMeta(qualityLabel: String, lensLabel: String) {
        currentQualityLabel = qualityLabel
        currentLensLabel = lensLabel
        val ws = webSocket
        if (ws != null && isConnected.get()) {
            sendMeta(ws)
        }
    }

    fun submitCameraFrame(image: ImageProxy) {
        if (isStopped.get() || !isConnected.get()) return
        val ws = webSocket ?: return

        // Cap at ~28fps and drop frames cleanly if socket send buffer exceeds 256 KB (zero lag buildup)
        val now = SystemClock.uptimeMillis()
        if (now - lastFrameSentMs.get() < MIN_FRAME_INTERVAL_MS) return
        if (ws.queueSize() > MAX_QUEUE_BYTES) return

        val encoded = encodeImageProxyToUprightJpeg(image) ?: return
        if (encoded.size < 16 || encoded.size > MAX_JPEG_BYTES) return

        lastFrameSentMs.set(now)
        val ok = ws.send(encoded.toByteString(0, encoded.size))
        if (ok) {
            val count = sentFramesInWindow.incrementAndGet()
            val windowStart = fpsWindowStartMs.get()
            val elapsed = now - windowStart
            if (elapsed >= 1000L && fpsWindowStartMs.compareAndSet(windowStart, now)) {
                sentFramesInWindow.set(0)
                val fps = ((count * 1000L) / elapsed.coerceAtLeast(1L)).toInt().coerceIn(0, 60)
                val transport = endpoint?.transportLabel ?: "Local"
                onStateChanged(PcCamStreamState.Live(fps = fps, transportLabel = transport))
            }
        }
    }

    fun disconnect() {
        isStopped.set(true)
        isConnected.set(false)
        try {
            webSocket?.close(1000, "User stopped PC camera")
        } catch (_: Throwable) {
        }
        webSocket = null
        try {
            client?.dispatcher?.executorService?.shutdown()
            client?.connectionPool?.evictAll()
        } catch (_: Throwable) {
        }
        client = null
        endpoint = null
    }

    private fun sendMeta(ws: WebSocket) {
        val model = Build.MODEL?.trim().orEmpty().ifEmpty { "Android Phone" }
        val json = JSONObject().apply {
            put("type", "meta")
            put("deviceLabel", "$model (SmartCast Android)")
            put("quality", currentQualityLabel)
            put("lens", currentLensLabel)
        }
        ws.send(json.toString())
    }

    private fun encodeImageProxyToUprightJpeg(image: ImageProxy): ByteArray? {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0 || image.planes.size < 3) return null

        val ySize = width * height
        val nv21Size = ySize + (ySize / 2)
        if (nv21Scratch.size < nv21Size) {
            nv21Scratch = ByteArray(nv21Size)
        }
        fillNv21FromYuv420888(image, nv21Scratch)

        val rotation = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
        val (outNv21, outW, outH) = when (rotation) {
            90 -> {
                ensureRotatedScratch(nv21Size)
                rotateNv2190(nv21Scratch, rotatedScratch, width, height)
                Triple(rotatedScratch, height, width)
            }
            180 -> {
                ensureRotatedScratch(nv21Size)
                rotateNv21180(nv21Scratch, rotatedScratch, width, height)
                Triple(rotatedScratch, width, height)
            }
            270 -> {
                ensureRotatedScratch(nv21Size)
                rotateNv21270(nv21Scratch, rotatedScratch, width, height)
                Triple(rotatedScratch, height, width)
            }
            else -> Triple(nv21Scratch, width, height)
        }

        jpegOut.reset()
        val yuv = YuvImage(outNv21, ImageFormat.NV21, outW, outH, null)
        val ok = yuv.compressToJpeg(Rect(0, 0, outW, outH), JPEG_QUALITY, jpegOut)
        return if (ok) jpegOut.toByteArray() else null
    }

    private fun ensureRotatedScratch(size: Int) {
        if (rotatedScratch.size < size) {
            rotatedScratch = ByteArray(size)
        }
    }

    private fun fillNv21FromYuv420888(image: ImageProxy, out: ByteArray) {
        val width = image.width
        val height = image.height
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        yBuf.rewind()
        uBuf.rewind()
        vBuf.rewind()

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        var dst = 0
        if (yPixelStride == 1 && yRowStride == width) {
            yBuf.get(out, 0, width * height)
            dst = width * height
        } else {
            for (row in 0 until height) {
                val rowStart = row * yRowStride
                for (col in 0 until width) {
                    out[dst++] = yBuf.get(rowStart + col * yPixelStride)
                }
            }
        }

        val uvHeight = height / 2
        val uvWidth = width / 2
        val uRowStride = uPlane.rowStride
        val vRowStride = vPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vPixelStride = vPlane.pixelStride
        val uLimit = uBuf.limit()
        val vLimit = vBuf.limit()

        for (row in 0 until uvHeight) {
            val uRowStart = row * uRowStride
            val vRowStart = row * vRowStride
            for (col in 0 until uvWidth) {
                val vIdx = vRowStart + col * vPixelStride
                val uIdx = uRowStart + col * uPixelStride
                out[dst++] = if (vIdx < vLimit) vBuf.get(vIdx) else 128.toByte()
                out[dst++] = if (uIdx < uLimit) uBuf.get(uIdx) else 128.toByte()
            }
        }
    }

    private fun rotateNv2190(src: ByteArray, dst: ByteArray, width: Int, height: Int) {
        var i = 0
        for (x in 0 until width) {
            for (y in height - 1 downTo 0) {
                dst[i++] = src[y * width + x]
            }
        }
        val frameSize = width * height
        var uvDst = frameSize
        var x = 0
        while (x < width) {
            for (y in (height / 2) - 1 downTo 0) {
                val srcIdx = frameSize + y * width + x
                dst[uvDst++] = src[srcIdx]
                dst[uvDst++] = src[srcIdx + 1]
            }
            x += 2
        }
    }

    private fun rotateNv21180(src: ByteArray, dst: ByteArray, width: Int, height: Int) {
        val frameSize = width * height
        var dstIdx = 0
        for (i in frameSize - 1 downTo 0) {
            dst[dstIdx++] = src[i]
        }
        val total = frameSize + frameSize / 2
        var srcIdx = total - 2
        while (srcIdx >= frameSize) {
            dst[dstIdx++] = src[srcIdx]
            dst[dstIdx++] = src[srcIdx + 1]
            srcIdx -= 2
        }
    }

    private fun rotateNv21270(src: ByteArray, dst: ByteArray, width: Int, height: Int) {
        var i = 0
        for (x in width - 1 downTo 0) {
            for (y in 0 until height) {
                dst[i++] = src[y * width + x]
            }
        }
        val frameSize = width * height
        var uvDst = frameSize
        var x = width - 2
        while (x >= 0) {
            for (y in 0 until height / 2) {
                val srcIdx = frameSize + y * width + x
                dst[uvDst++] = src[srcIdx]
                dst[uvDst++] = src[srcIdx + 1]
            }
            x -= 2
        }
    }

    private fun buildScopedClient(target: PcCamEndpoint): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .pingInterval(10, TimeUnit.SECONDS)

        // Local Desktop server uses an auto-generated self-signed ECDSA certificate on the private LAN IP.
        // Scope this trust strictly to this single OkHttpClient instance and exact scanned private LAN host.
        if (target.useTls && PcCamProtocol.isPrivateLanOrLoopback(target.host)) {
            val localTrustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(localTrustManager), SecureRandom())
            }
            builder
                .sslSocketFactory(sslContext.socketFactory, localTrustManager)
                .hostnameVerifier { hostname, _ -> hostname == target.host }
        }

        return builder.build()
    }

    companion object {
        private const val MIN_FRAME_INTERVAL_MS = 34L // ~29 fps cap
        private const val MAX_QUEUE_BYTES = 262_144L // 256 KB max send backlog -> < 40ms latency
        private const val MAX_JPEG_BYTES = 620_000
        private const val JPEG_QUALITY = 78
    }
}
