// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.intent

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat

/** Extracts a shared, viewed, or edited video [Uri] from incoming intents. */
object ShareIntentParser {

    private val SUPPORTED_OPEN_SCHEMES = setOf("content", "file")

    fun extractSharedVideoUri(
        intent: Intent?,
        contentResolver: ContentResolver,
    ): Uri? {
        if (intent == null) return null

        val candidateUri = when (intent.action) {
            Intent.ACTION_SEND -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }

            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> {
                val uri = intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                val scheme = uri?.scheme?.lowercase()
                if (scheme != null && scheme in SUPPORTED_OPEN_SCHEMES) uri else null
            }

            else -> null
        } ?: return null

        return if (isSupportedVideoMime(intent.type, candidateUri, contentResolver)) candidateUri else null
    }

    private fun isSupportedVideoMime(
        declaredType: String?,
        uri: Uri,
        contentResolver: ContentResolver,
    ): Boolean {
        if (declaredType != null) {
            return declaredType.startsWith("video/", ignoreCase = true)
        }

        val resolvedType = runCatching { contentResolver.getType(uri) }.getOrNull()
        if (resolvedType != null) {
            return resolvedType.startsWith("video/", ignoreCase = true)
        }

        val ext = MimeTypeMap.getFileExtensionFromUrl(uri.toString()).lowercase()
        val inferredType = if (ext.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        } else {
            null
        }
        return inferredType == null || inferredType.startsWith("video/", ignoreCase = true)
    }
}
