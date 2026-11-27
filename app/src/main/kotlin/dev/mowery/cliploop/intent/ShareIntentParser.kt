// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.intent

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** Extracts a shared video [Uri] from incoming `ACTION_SEND` intents. */
object ShareIntentParser {

    fun extractSharedVideoUri(
        intent: Intent?,
        contentResolver: ContentResolver,
    ): Uri? {
        if (intent == null || intent.action != Intent.ACTION_SEND) return null

        val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            ?: return null

        val declaredType = intent.type
        if (declaredType != null && declaredType.startsWith("video/", ignoreCase = true)) {
            return streamUri
        }

        val resolvedType = runCatching { contentResolver.getType(streamUri) }.getOrNull()
        return if (resolvedType != null && resolvedType.startsWith("video/", ignoreCase = true)) {
            streamUri
        } else if (declaredType == null) {
            streamUri
        } else {
            null
        }
    }
}
