package com.aftab.gradelab

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aftab.gradelab.editor.*
import com.aftab.gradelab.purchases.Paywall
import com.aftab.gradelab.purchases.ProBilling
import com.aftab.gradelab.ui.theme.GradeLabTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@UnstableApi
@RunWith(AndroidJUnit4::class)
class ProExportDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun photoShowsTheReasonsBeforeOpeningProAndCanSwitchBackToFree() {
        val activity = compose.activity
        val billing = ProBilling.get(activity)
        val config = ExportState.Configuring(MediaKind.Photo, ExportDimensions(4000, 3000), photoMime = "image/png")
        var exported: ExportSettings? = null
        compose.setContent {
            GradeLabTheme {
                ExportDialog(config, { exported = it }, {}, {}, {}, {})
                if (billing.requestedFeature != null) Paywall(activity, billing) { billing.requestedFeature = null }
            }
        }
        val card = compose.onNodeWithText("This export uses 1 Pro feature")
        card.performScrollTo().assertIsDisplayed().assert(hasText("PNG export")).assert(hasClickAction())
        compose.onNodeWithText("Unlock Pro to Export").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("GRADELAB PRO").assertDoesNotExist()
        card.performClick()
        compose.onNodeWithText("GRADELAB PRO").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close paywall").performClick()
        card.assertExists()
        compose.onNodeWithText("Unlock Pro to Export").performScrollTo().performClick()
        compose.onNodeWithText("GRADELAB PRO").assertIsDisplayed()
        compose.runOnIdle { assertNull(exported) }
        compose.onNodeWithContentDescription("Close paywall").performClick()
        compose.onNodeWithText("PNG").assert(hasText("PRO")).performScrollTo().performClick()
        compose.onNodeWithText("JPEG").performClick()
        card.assertDoesNotExist()
        compose.onNodeWithText("Unlock Pro to Export").assertDoesNotExist()
        compose.onNode(hasClickAction() and hasText("Export photo")).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(ExportFileType.Jpeg, exported?.type) }
    }

    @Test fun videoShowsBothTheCanvasResolutionAndGrade() {
        val config = ExportState.Configuring(MediaKind.Video, ExportDimensions(3840, 2160), durationMs = 2000,
            usage = ProEditUsage(setOf(ProExportFeature.PremiumLook, ProExportFeature.Glow)))
        compose.setContent {
            GradeLabTheme { ExportDialog(config, {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText("This export uses 3 Pro features").performScrollTo().assertIsDisplayed()
            .assert(hasText("Resolution above 1080p")).assert(hasText("Premium look")).assert(hasText("Glow"))
        compose.onNodeWithText("GRADELAB PRO").assertDoesNotExist()
        compose.onNode(isToggleable() and isOn()).performScrollTo().performClick()
        compose.onNodeWithText("Canvas size").assert(hasText("PRO")).performScrollTo().performClick()
        compose.onNodeWithText("1080p").performClick()
        compose.onNodeWithText("This export uses 2 Pro features").performScrollTo().assertIsDisplayed()
            .assert(hasText("Premium look")).assert(hasText("Glow"))
        compose.onNodeWithText("Resolution above 1080p").assertDoesNotExist()
    }

    @Test fun filmLabExplainsWhyZeroEffectsStillRequirePro() {
        val grade = GradeSettings(filmPrint = FilmPrint(FilmStock.Tungsten))
        val clip = VideoClip("clip", "asset", 0, 2466, grade)
        val config = ExportState.Configuring(MediaKind.Video, ExportDimensions(1280, 720), durationMs = 2466,
            usage = EditorEdit(timeline = VideoTimeline(listOf(clip))).proUsage())
        compose.setContent {
            GradeLabTheme { ExportDialog(config, {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText("This export uses 3 Pro features").performScrollTo().assertIsDisplayed()
            .assert(hasText("Film Lab · Tungsten 500")).assert(hasText("Adds Bloom, Halation, Grain"))
            .assert(hasText("Remove Pro texture", substring = true))
        compose.onNodeWithText("Set Bloom to zero", substring = true).assertDoesNotExist()
    }
}
