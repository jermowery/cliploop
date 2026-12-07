// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.intent

import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.mowery.cliploop.MainActivity
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareIntentParserTest {

    private val app
        get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    private val resolver
        get() = app.contentResolver

    @Test
    fun extractSharedVideoUri_readsExtraStreamForVideoSendIntent() {
        val uri = Uri.parse("content://media/external/video/42")
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
            }
        assertEquals(uri, ShareIntentParser.extractSharedVideoUri(intent, resolver))
    }

    @Test
    fun extractSharedVideoUri_fallsBackToClipDataWhenExtraStreamMissing() {
        val uri = Uri.parse("content://media/external/video/99")
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "video/*"
                clipData = ClipData.newRawUri("clip", uri)
            }
        assertEquals(uri, ShareIntentParser.extractSharedVideoUri(intent, resolver))
    }

    @Test
    fun extractSharedVideoUri_handlesOpenWithViewAndEditIntents() {
        val contentUri = Uri.parse("content://media/external/video/media/7")
        val fileUri = Uri.parse("file:///storage/emulated/0/Movies/clip.webm")

        for (action in listOf(Intent.ACTION_VIEW, Intent.ACTION_EDIT)) {
            for (mime in listOf("video/mp4", "video/webm", "video/x-matroska", "video/quicktime")) {
                val intent =
                    Intent(action).apply {
                        setDataAndType(contentUri, mime)
                    }
                assertEquals(contentUri, ShareIntentParser.extractSharedVideoUri(intent, resolver))
            }
        }

        val untypedVideoFile = Intent(Intent.ACTION_VIEW, fileUri)
        assertEquals(fileUri, ShareIntentParser.extractSharedVideoUri(untypedVideoFile, resolver))
    }

    @Test
    fun extractSharedVideoUri_rejectsNonLocalSchemesAndNonVideoTypes() {
        val httpUri = Uri.parse("https://example.com/clip.mp4")
        val httpIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(httpUri, "video/mp4")
            }
        assertNull(ShareIntentParser.extractSharedVideoUri(httpIntent, resolver))

        val imageFileIntent =
            Intent(Intent.ACTION_VIEW, Uri.parse("file:///sdcard/Pictures/photo.png"))
        assertNull(ShareIntentParser.extractSharedVideoUri(imageFileIntent, resolver))

        val imageContentIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse("content://media/external/images/1"), "image/png")
            }
        assertNull(ShareIntentParser.extractSharedVideoUri(imageContentIntent, resolver))
    }

    @Test
    fun extractSharedVideoUri_ignoresNonVideoAndNonSendIntents() {
        val uri = Uri.parse("content://media/external/images/1")
        val imageIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
            }
        val mainIntent =
            Intent(Intent.ACTION_MAIN).apply {
                putExtra(Intent.EXTRA_STREAM, uri)
            }

        assertNull(ShareIntentParser.extractSharedVideoUri(imageIntent, resolver))
        assertNull(ShareIntentParser.extractSharedVideoUri(mainIntent, resolver))
        assertNull(ShareIntentParser.extractSharedVideoUri(null, resolver))
    }

    @Test
    @Suppress("DEPRECATION")
    fun manifestIntentFilters_resolveOpenWithAndEditWithForVideoUris() {
        val pm = app.packageManager
        val mainActivityName = MainActivity::class.java.name
        val videoMimes =
            listOf("video/mp4", "video/webm", "video/x-matroska", "video/quicktime", "video/3gpp")

        for (mime in videoMimes) {
            val contentView =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse("content://media/external/video/media/1"), mime)
                }
            val fileView =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse("file:///storage/emulated/0/Movies/sample.mp4"), mime)
                }
            val contentEdit =
                Intent(Intent.ACTION_EDIT).apply {
                    setDataAndType(Uri.parse("content://media/external/video/media/1"), mime)
                }

            assertTrue(
                "Expected MainActivity in Open with for $mime content URI",
                pm.queryIntentActivities(contentView, PackageManager.MATCH_DEFAULT_ONLY).any {
                    it.activityInfo.name == mainActivityName
                },
            )
            assertTrue(
                "Expected MainActivity in Open with for $mime file URI",
                pm.queryIntentActivities(fileView, PackageManager.MATCH_DEFAULT_ONLY).any {
                    it.activityInfo.name == mainActivityName
                },
            )
            assertTrue(
                "Expected MainActivity in Edit with for $mime content URI",
                pm.queryIntentActivities(contentEdit, PackageManager.MATCH_DEFAULT_ONLY).any {
                    it.activityInfo.name == mainActivityName
                },
            )
        }

        val imageView =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse("content://media/external/images/media/1"), "image/png")
            }
        val webVideoView =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse("https://example.com/sample.mp4"), "video/mp4")
            }
        assertFalse(
            pm.queryIntentActivities(imageView, PackageManager.MATCH_DEFAULT_ONLY).any {
                it.activityInfo.name == mainActivityName
            }
        )
        assertFalse(
            pm.queryIntentActivities(webVideoView, PackageManager.MATCH_DEFAULT_ONLY).any {
                it.activityInfo.name == mainActivityName
            }
        )
    }

    @Test
    @Suppress("DEPRECATION")
    fun manifestAppLinkAndAssetStatements_linkWebOriginWithoutHandlingUrlAsVideo() {
        val pm = app.packageManager
        val mainActivityName = MainActivity::class.java.name

        val appLinkIntent =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://mowery.dev/cliploop/app/")).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
        assertTrue(
            pm.queryIntentActivities(appLinkIntent, PackageManager.MATCH_DEFAULT_ONLY).any {
                it.activityInfo.name == mainActivityName
            }
        )
        assertNull(ShareIntentParser.extractSharedVideoUri(appLinkIntent, resolver))

        val landingPageIntent =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://mowery.dev/cliploop/")).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
        assertFalse(
            pm.queryIntentActivities(landingPageIntent, PackageManager.MATCH_DEFAULT_ONLY).any {
                it.activityInfo.name == mainActivityName
            }
        )

        val appInfo = pm.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
        val statementsResId = appInfo.metaData.getInt("asset_statements")
        assertTrue("Expected asset_statements metadata resource", statementsResId != 0)
        val statements = JSONArray(app.getString(statementsResId))
        assertEquals(1, statements.length())
        val entry = statements.getJSONObject(0)
        val relations = entry.getJSONArray("relation")
        assertEquals("delegate_permission/common.handle_all_urls", relations.getString(0))
        val target = entry.getJSONObject("target")
        assertEquals("web", target.getString("namespace"))
        assertEquals("https://mowery.dev", target.getString("site"))
    }
}
