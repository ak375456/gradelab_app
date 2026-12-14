package com.aftab.gradelab

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import com.aftab.gradelab.ui.theme.GradeLabTheme
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class CubeExportDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun chooseGridExcludeMissingLookAndSaveDocument() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val output = File.createTempFile("export-test", ".cube", context.cacheDir)
        val closed = AtomicBoolean()
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                                             input: I, options: ActivityOptionsCompat?) {
                    val request = contract.createIntent(context, input)
                    assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.action)
                    assertEquals("GradeLab-17.cube", request.getStringExtra(Intent.EXTRA_TITLE))
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(output)))
                }
            }
        }
        try {
            compose.setContent {
                val scope = rememberCoroutineScope()
                val session = remember { CubeExportSession(GradeSettings(look = BundledLook("missing.cube")), scope) }
                val looks = remember { LookLibrary(context) }
                GradeLabTheme {
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                        CubeExportDialog(session, looks, true) { closed.set(true) }
                    }
                }
            }
            compose.onNodeWithText("Premium look").assertExists()
            compose.onNodeWithText("33³").assertIsSelected()
            compose.onNodeWithText("17³").performClick().assertIsSelected()
            compose.onNodeWithText(context.getString(R.string.cube_look)).performScrollTo().performClick()
            compose.onNodeWithText("Premium look").assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.cube_save)).performClick()
            compose.waitUntil(15_000) { closed.get() }
            assertEquals(17, LookAtlas.decode(output.inputStream().use(CubeLook::compile)).edge)
        } finally {
            output.delete()
        }
    }
}
