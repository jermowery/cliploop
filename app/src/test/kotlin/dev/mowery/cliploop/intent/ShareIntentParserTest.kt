// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.intent

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareIntentParserTest {

    private val resolver
        get() = ApplicationProvider.getApplicationContext<android.app.Application>().contentResolver

    @Test
    fun extractSharedVideoUri_readsExtraStreamForVideoSendIntent() {
        val uri = Uri.parse("content://media/external/video/42")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
        }
        assertEquals(uri, ShareIntentParser.extractSharedVideoUri(intent, resolver))
    }

    @Test
    fun extractSharedVideoUri_fallsBackToClipDataWhenExtraStreamMissing() {
        val uri = Uri.parse("content://media/external/video/99")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            clipData = ClipData.newRawUri("clip", uri)
        }
        assertEquals(uri, ShareIntentParser.extractSharedVideoUri(intent, resolver))
    }

    @Test
    fun extractSharedVideoUri_ignoresNonVideoAndNonSendIntents() {
        val uri = Uri.parse("content://media/external/images/1")
        val imageIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
        }
        val mainIntent = Intent(Intent.ACTION_MAIN).apply {
            putExtra(Intent.EXTRA_STREAM, uri)
        }

        assertNull(ShareIntentParser.extractSharedVideoUri(imageIntent, resolver))
        assertNull(ShareIntentParser.extractSharedVideoUri(mainIntent, resolver))
        assertNull(ShareIntentParser.extractSharedVideoUri(null, resolver))
    }
}
