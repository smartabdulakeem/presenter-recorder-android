package com.presentercast.recording

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.IOException

data class PendingVideoFile(
    val uri: Uri,
    val parcelFileDescriptor: ParcelFileDescriptor,
    val displayName: String
)

/**
 * Scoped Storage MP4 output target writing pending recordings directly to
 * `Movies/PresenterCast/` via [MediaStore.Video.Media].
 */
class MediaStoreVideoTarget(private val context: Context) {

    fun openPendingMp4(displayName: String): PendingVideoFile {
        val normalizedName = if (displayName.endsWith(".mp4", ignoreCase = true)) {
            displayName
        } else {
            "$displayName.mp4"
        }

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, normalizedName)
            put(MediaStore.Video.Media.MIME_TYPE, MIME_TYPE_MP4)
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$OUTPUT_SUBDIR")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Failed to create pending MediaStore entry for $normalizedName")

        val pfd = try {
            resolver.openFileDescriptor(uri, "rw")
                ?: throw IOException("Failed to open ParcelFileDescriptor for $uri")
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }

        return PendingVideoFile(
            uri = uri,
            parcelFileDescriptor = pfd,
            displayName = normalizedName
        )
    }

    fun finalizePending(target: PendingVideoFile): Uri {
        runCatching { target.parcelFileDescriptor.close() }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.IS_PENDING, 0)
        }
        context.contentResolver.update(target.uri, values, null, null)
        return target.uri
    }

    fun abortPending(target: PendingVideoFile) {
        runCatching { target.parcelFileDescriptor.close() }
        runCatching { context.contentResolver.delete(target.uri, null, null) }
    }

    private companion object {
        const val MIME_TYPE_MP4 = "video/mp4"
        const val OUTPUT_SUBDIR = "PresenterCast"
    }
}
