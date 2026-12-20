package com.aftab.gradelab

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.camera.CameraCodec
import com.aftab.gradelab.camera.CameraProfile
import com.aftab.gradelab.camera.CameraVideoFormat
import com.aftab.gradelab.camera.selectCameraLens
import com.aftab.gradelab.editor.Adjustment
import com.aftab.gradelab.editor.Look
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.VideoColor
import com.aftab.gradelab.editor.matchesHdrExport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CameraWorkspaceDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun pixel8ProRestores1080pHlgAt30FpsAndKeeps60FpsForSdr() {
        assumeTrue(Build.MANUFACTURER.equals("Google", ignoreCase = true) && Build.DEVICE == "husky")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(CameraManager::class.java)
        val legacy = CameraVideoFormat(1920, 1080, 60, CameraCodec.Hevc, CameraProfile.Hlg)
        val lens = requireNotNull(selectCameraLens(manager, front = false, requestedFormat = legacy.key))
        val info = lens.info(0)
        assertFalse(info.front)
        assertEquals(legacy.copy(fps = 30), info.format)
        assertFalse(legacy in info.formats)
        assertTrue(info.formats.any {
            it.width == legacy.width && it.height == legacy.height && it.fps == 60 && it.profile == CameraProfile.Sdr
        })
    }

    @Test
    fun recordsTheCameraAndOpensTheOriginalWithItsEditableLook() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue("Run explicitly with -e cameraCapture true to record a short rear-camera test clip",
            InstrumentationRegistry.getArguments().getString("cameraCapture") == "true")
        assumeTrue(context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))
        val automation = instrumentation.uiAutomation
        for (permission in listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) {
            assertEquals("Grant $permission to GradeLab before the physical recording check",
                PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))
        }
        ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("am start -W -n ${context.packageName}/${MainActivity::class.java.name}"),
        ).bufferedReader().use { it.readText() }
        val store = ProjectStore(context)
        val pending = store.cameraTakes().map { it.id }.toSet()
        val captureStarted = System.currentTimeMillis()
        var testTake: String? = null
        val record = hasContentDescription(context.getString(R.string.camera_record)) and isEnabled()
        val stop = hasContentDescription(context.getString(R.string.camera_stop)) and isEnabled()
        val lens = selectCameraLens(context.getSystemService(CameraManager::class.java), front = false)?.info(0)
        val hlg = InstrumentationRegistry.getArguments().getString("cameraHlg") == "true"
        if (hlg) assumeTrue("The rear sensor and encoder must both support HLG10",
            lens?.formats?.any { it.profile == CameraProfile.Hlg } == true)
        Log.i("GradeLabCameraCheck", "Rear camera capabilities: $lens")
        try {
            val open = context.getString(R.string.camera_open)
            compose.waitUntil(15_000) { compose.onAllNodesWithText(open).fetchSemanticsNodes().size == 1 }
            compose.onNodeWithText(context.getString(R.string.camera_open)).performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(record).fetchSemanticsNodes().size == 1 }
            fun button(label: Int) = compose.onNodeWithText(context.getString(label))
            val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
            fun choice(label: Int) = compose.onNode(hasText(context.getString(label)) and radio)
            fun awaitRecordingReady() = compose.waitUntil(15_000) { compose.onAllNodes(record).fetchSemanticsNodes().size == 1 }
            if (lens?.hasFront == true && lens.hasBack) {
                button(R.string.camera_main_lens).performClick()
                button(R.string.camera_front).performClick()
                compose.waitUntil(15_000) {
                    compose.onAllNodes(record).fetchSemanticsNodes().size == 1 &&
                        compose.onAllNodesWithText(context.getString(R.string.camera_selfie_lens)).fetchSemanticsNodes().size == 1
                }
                button(R.string.camera_selfie_lens).performClick()
                button(R.string.camera_rear).performClick()
                compose.waitUntil(15_000) {
                    compose.onAllNodes(record).fetchSemanticsNodes().size == 1 &&
                        compose.onAllNodesWithText(context.getString(R.string.camera_main_lens)).fetchSemanticsNodes().size == 1
                }
            }

            var codec = lens?.format?.codec
            if (hlg && lens != null) {
                compose.onNodeWithText(context.getString(R.string.camera_format_summary, lens.format.codec.title)).performClick()
                choice(R.string.camera_hlg).performClick()
                compose.waitUntil(15_000) {
                    compose.onAllNodes(record).fetchSemanticsNodes().size == 1 &&
                        compose.onAllNodesWithText(context.getString(R.string.camera_format_hlg_summary, CameraCodec.Hevc.title))
                            .fetchSemanticsNodes().size == 1
                }
                codec = CameraCodec.Hevc
            } else if (lens?.formats?.any { it.width == lens.width && it.height == lens.height &&
                    it.fps == lens.fps && it.codec == CameraCodec.Hevc && it.profile == CameraProfile.Sdr } == true) {
                compose.onNodeWithText(context.getString(R.string.camera_format_summary, lens.format.codec.title)).performClick()
                compose.onNodeWithText(CameraCodec.Hevc.title).performClick()
                compose.waitUntil(15_000) {
                    compose.onAllNodes(record).fetchSemanticsNodes().size == 1 &&
                        compose.onAllNodesWithText(context.getString(R.string.camera_format_summary, CameraCodec.Hevc.title))
                            .fetchSemanticsNodes().size == 1
                }
                codec = CameraCodec.Hevc
            }

            button(R.string.camera_pro).performClick()
            fun testControl(dashboardLabel: Int, rulerLabel: Int, supported: Boolean, release: Boolean = true) {
                val title = context.getString(rulerLabel)
                val dashboard = hasText(context.getString(dashboardLabel)) and isEnabled()
                compose.waitUntil(15_000) { compose.onAllNodes(dashboard).fetchSemanticsNodes().size == 1 }
                compose.onNode(dashboard).performClick()
                if (supported) {
                    val manualChoice = hasText(context.getString(R.string.camera_manual)) and radio
                    compose.waitUntil(4_000) { compose.onAllNodes(manualChoice).fetchSemanticsNodes().size == 1 }
                    choice(R.string.camera_manual).performClick()
                    val manual = hasText(context.getString(R.string.camera_manual)) and isSelected()
                    compose.waitUntil(4_000) { compose.onAllNodes(manual).fetchSemanticsNodes().isNotEmpty() }
                    compose.onNode(hasContentDescription(title)).performSemanticsAction(SemanticsActions.SetProgress) { it(.41f) }
                    if (dashboardLabel == R.string.camera_wb_short && lens?.whiteBalanceTintRange != null) {
                        compose.onNode(hasContentDescription(context.getString(R.string.camera_tint)))
                            .performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
                    }
                    if (release) choice(R.string.camera_auto).performClick()
                }
                compose.onNode(hasContentDescription(context.getString(R.string.camera_close_adjustment))).performClick()
            }
            testControl(R.string.camera_iso, R.string.camera_iso, lens?.isoRange?.let { it.first < it.last } == true)
            testControl(R.string.camera_shutter, R.string.camera_shutter, lens?.shutterRangeNs?.let { it.first < it.last } == true)
            testControl(R.string.camera_wb_short, R.string.camera_white_balance, lens?.whiteBalanceRange?.let { it.first < it.last } == true)
            testControl(R.string.camera_focus, R.string.camera_focus, (lens?.focusMaxDiopters ?: 0f) > 0f)

            if (lens?.evRange != null) {
                button(R.string.camera_iso).performClick()
                compose.onNode(hasContentDescription(context.getString(R.string.camera_exposure)))
                    .performSemanticsAction(SemanticsActions.SetProgress) { it(.65f) }
                compose.onNode(hasContentDescription(context.getString(R.string.camera_close_adjustment))).performClick()
            }
            compose.onNode(hasContentDescription(context.getString(R.string.camera_hide_controls))).performClick()
            button(R.string.camera_looks).assertDoesNotExist()
            compose.onNode(hasContentDescription(context.getString(R.string.camera_show_controls))).performClick()
            awaitRecordingReady()

            button(R.string.camera_guides).performClick()
            button(R.string.camera_grid_thirds).performClick()
            (hasText(context.getString(R.string.camera_grid_thirds)) and isSelected()).let { compose.onNode(it).assertExists() }
            button(R.string.done).performClick()

            button(R.string.camera_looks).performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
            compose.onNode(hasSetTextAction()).performTextInput("sOfT Fi")
            button(R.string.original).assertExists()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Soft Film").fetchSemanticsNodes().size == 1 }
            compose.onNodeWithText("Soft Film").performClick()
            button(R.string.saturation).performClick()
            val saturationRuler = compose.onNode(hasContentDescription(context.getString(R.string.saturation)))
            val before = saturationRuler.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            saturationRuler.performTouchInput { swipeLeft() }
            assertTrue(saturationRuler.fetchSemanticsNode().config[SemanticsProperties.StateDescription] != before)
            saturationRuler.performSemanticsAction(SemanticsActions.SetProgress) { it(.6f) }
            button(R.string.done).performClick()
            compose.onNode(record).performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(stop).fetchSemanticsNodes().size == 1 }
            SystemClock.sleep(1_200)
            compose.onNode(stop).performClick()

            val edit = hasText(context.getString(R.string.camera_take_edit)) and isEnabled()
            compose.waitUntil(15_000) { compose.onAllNodes(edit).fetchSemanticsNodes().size == 1 }
            val take = store.cameraTakes().single { it.id !in pending && it.createdAt >= captureStarted }
            testTake = take.id
            val original = take.file.readBytes()
            assertTrue(original.isNotEmpty())
            if (hlg) assertTrue(matchesHdrExport(take.file, VideoColor.Hlg))
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(take.file.path)
                if (codec != null) assertTrue((0 until extractor.trackCount).any {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == codec.mime
                })
                val audioTrack = (0 until extractor.trackCount).single {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                }
                val audioFormat = extractor.getTrackFormat(audioTrack)
                assertTrue(audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) in 1..2)
                extractor.selectTrack(audioTrack)
                assertTrue("Audio should begin with the picture", extractor.sampleTime in 0..150_000L)
            } finally {
                extractor.release()
            }
            compose.onNode(edit).performClick()
            val export = hasText(context.getString(R.string.export)) and isEnabled()
            compose.waitUntil(15_000) { compose.onAllNodes(export).fetchSemanticsNodes().isNotEmpty() }

            val project = store.list().single { it.id == testTake }
            val asset = project.assets.getValue(take.id)
            assertEquals(if (hlg) VideoColor.Hlg else VideoColor.Sdr, asset.videoColor)
            assertTrue(asset.hasAudio)
            assertTrue(asset.durationMs >= 1_000L)
            val grade = requireNotNull(project.timeline?.clips?.single()?.grade)
            assertEquals(Look.SoftFilm, grade.look)
            assertEquals(20f, grade[Adjustment.Saturation], .01f)
            assertArrayEquals(original, store.originalVideoFile(take.id).readBytes())
        } finally {
            val id = testTake ?: store.cameraTakes()
                .singleOrNull { it.id !in pending && it.createdAt >= captureStarted }?.id
            if (id != null) {
                val project = store.list().firstOrNull { it.id == id }
                if (project != null) store.remove(project)
                else store.deleteCameraTake(id)
            }
        }
    }
}
