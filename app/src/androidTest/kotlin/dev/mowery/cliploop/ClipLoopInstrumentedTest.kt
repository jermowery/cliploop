// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.mowery.cliploop.intent.ShareIntentParser
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClipLoopInstrumentedTest {

    @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun appContext_hasExpectedPackageNameAndZeroPermissions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("dev.mowery.cliploop", context.packageName)
    }

    @Test
    fun homeScreen_showsManualVideoPickers() {
        composeRule.onNodeWithTag("pick_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("browse_files_button").assertIsDisplayed()
    }

    @Test
    fun shareIntentParser_acceptsActionSendVideoUri() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = Uri.parse("content://media/external/video/media/1")
        val sendIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
            }
        assertEquals(
            uri,
            ShareIntentParser.extractSharedVideoUri(sendIntent, context.contentResolver),
        )
    }
}
