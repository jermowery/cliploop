// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.storage

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.mowery.cliploop.MainActivity
import dev.mowery.cliploop.R
import dev.mowery.cliploop.model.ConversionResult

/** Builds Android share and view intents backed by [FileProvider] for converted files. */
object ShareHelper {

    fun createShareChooserIntent(context: Context, result: ConversionResult): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, result.file)

        val sendIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = result.format.mimeType
                putExtra(Intent.EXTRA_STREAM, contentUri)
                clipData = ClipData.newRawUri(result.file.name, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

        return Intent.createChooser(
            sendIntent,
            context.getString(R.string.chooser_share_format, result.format.displayName),
        )
    }

    fun createViewIntent(context: Context, result: ConversionResult): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, result.file)

        val viewIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, result.format.mimeType)
                clipData = ClipData.newRawUri(result.file.name, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

        return Intent.createChooser(
                viewIntent,
                context.getString(R.string.chooser_open_format, result.format.displayName),
            )
            .apply {
                putExtra(
                    Intent.EXTRA_EXCLUDE_COMPONENTS,
                    arrayOf(ComponentName(context, MainActivity::class.java)),
                )
            }
    }
}
