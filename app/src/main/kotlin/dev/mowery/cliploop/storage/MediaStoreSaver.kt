// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import dev.mowery.cliploop.R
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.OutputFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Persists a converted file into the device gallery via MediaStore. */
interface GallerySaver {
    suspend fun save(result: ConversionResult): Uri
}

/**
 * Permission-free MediaStore implementation for API 29+. Stores GIF/WebP under `Pictures/ClipLoop`
 * and WebM under `Movies/ClipLoop`.
 */
class MediaStoreSaver(context: Context) : GallerySaver {

    private val appContext = context.applicationContext

    override suspend fun save(result: ConversionResult): Uri =
        withContext(Dispatchers.IO) {
            val resolver = appContext.contentResolver
            val isVideo = result.format == OutputFormat.WEBM
            val collection =
                if (isVideo) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
            val relativePath =
                if (isVideo) {
                    "${Environment.DIRECTORY_MOVIES}/ClipLoop"
                } else {
                    "${Environment.DIRECTORY_PICTURES}/ClipLoop"
                }

            val values =
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, result.file.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, result.format.mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }

            val insertedUri =
                resolver.insert(collection, values)
                    ?: throw IllegalStateException(
                        appContext.getString(R.string.error_mediastore_allocate)
                    )

            var published = false
            try {
                resolver.openOutputStream(insertedUri)?.use { out ->
                    result.file.inputStream().use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                }
                    ?: throw IllegalStateException(
                        appContext.getString(R.string.error_mediastore_stream)
                    )

                currentCoroutineContext().ensureActive()

                val publishValues =
                    ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                resolver.update(insertedUri, publishValues, null, null)
                published = true
                insertedUri
            } finally {
                if (!published) {
                    runCatching { resolver.delete(insertedUri, null, null) }
                }
            }
        }
}
