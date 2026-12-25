package com.presentercast.pccam

import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Lightweight pure-Java ZXing QR decoder operating directly on CameraX `YUV_420_888` Y-plane bytes
 * with zero native libraries and zero Google Play Services dependencies.
 */
class PcCamQrDecoder {
    private val reader = QRCodeReader()
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true
    )

    private var yBuffer: ByteArray = ByteArray(0)

    fun decode(image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null

        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val buf = plane.buffer
        buf.rewind()

        val required = width * height
        if (yBuffer.size < required) {
            yBuffer = ByteArray(required)
        }

        if (pixelStride == 1 && rowStride == width) {
            buf.get(yBuffer, 0, required)
        } else {
            val row = ByteArray(rowStride)
            var outOffset = 0
            for (y in 0 until height) {
                val remaining = buf.remaining()
                val toRead = minOf(rowStride, remaining)
                if (toRead <= 0) break
                buf.get(row, 0, toRead)
                var col = 0
                for (x in 0 until width) {
                    val srcIdx = col
                    yBuffer[outOffset++] = if (srcIdx < toRead) row[srcIdx] else 0
                    col += pixelStride
                }
            }
        }

        return try {
            val source = PlanarYUVLuminanceSource(
                yBuffer,
                width,
                height,
                0,
                0,
                width,
                height,
                false
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            reader.decode(bitmap, hints)?.text
        } catch (_: Throwable) {
            null
        } finally {
            reader.reset()
        }
    }
}
