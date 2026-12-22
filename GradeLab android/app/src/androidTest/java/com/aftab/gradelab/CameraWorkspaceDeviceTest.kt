package com.aftab.gradelab

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.MediaCodecList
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
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.click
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
import com.aftab.gradelab.purchases.ProBilling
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
    fun advertisedSurfaceFormatsCanBeEncodedAtTheOfferedQualities() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(CameraManager::class.java)
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (front in listOf(false, true)) {
            val info = selectCameraLens(manager, front)?.info(0) ?: continue
            for (format in info.formats.filter { it.codec.proRes == null }) {
                val selected = requireNotNull(selectCameraLens(manager, front, format.key)).info(0)
                assertEquals(format, selected.format)
                assertTrue(selected.qualities.isNotEmpty())
                for (quality in selected.qualities) {
                    assertTrue("$format $quality", codecs.findEncoderForFormat(format.encoderFormat(quality)) != null)
                }
            }
        }
    }

    @Test
    fun controlsStayOutsidePictureAndZoomDismisses() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("am start -W -n ${context.packageName}/${MainActivity::class.java.name}"),
        ).use { it.readBytes() }
        fun text(id: Int) = compose.onNodeWithText(context.getString(id))
        fun icon(id: Int) = compose.onNode(hasContentDescription(context.getString(id)))
        val open = context.getString(R.string.home_camera)
        compose.waitUntil(15_000) { compose.onAllNodesWithText(open).fetchSemanticsNodes().size == 1 }
        text(R.string.home_camera).performClick()
        val ready = hasContentDescription(context.getString(R.string.camera_record)) and isEnabled()
        compose.waitUntil(15_000) { compose.onAllNodes(ready).fetchSemanticsNodes().size == 1 }
        val picture = compose.onNodeWithTag("camera-picture")
        val bounds = picture.fetchSemanticsNode().boundsInRoot
        val record = compose.onNode(ready).fetchSemanticsNode().boundsInRoot
        fun checkLayout() {
            val controls = compose.onNodeWithTag("camera-tools").fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.width > 0 && bounds.height > 0 && controls.height > 0)
            assertEquals(bounds, picture.fetchSemanticsNode().boundsInRoot)
            assertEquals(bounds, compose.onNodeWithTag("camera-guides").fetchSemanticsNode().boundsInRoot)
            assertEquals(record, compose.onNode(ready).fetchSemanticsNode().boundsInRoot)
            assertFalse("Tools $controls overlap picture $bounds", controls.overlaps(bounds))
            assertFalse(record.overlaps(bounds))
            assertFalse(record.overlaps(controls))
        }
        checkLayout()
        text(R.string.camera_guides).performClick()
        text(R.string.camera_frame_guide).performScrollTo().performClick()
        compose.onNodeWithText("16:9").performScrollTo().performClick()
        checkLayout()
        icon(R.string.done).performClick()
        for (id in listOf(R.string.camera_white_balance, R.string.camera_exposure)) {
            text(id).performClick()
            checkLayout()
            icon(R.string.camera_close_adjustment).performClick()
        }
        compose.onNode(hasContentDescription(context.getString(R.string.camera_format), substring = true)).performClick()
        checkLayout()
        icon(R.string.done).performClick()
        icon(R.string.histogram).performClick()
        checkLayout()
        icon(R.string.done).performClick()
        text(R.string.camera_looks).performClick()
        checkLayout()
        icon(R.string.done).performClick()
        compose.onNodeWithText("1×").performClick()
        val zoom = hasContentDescription(context.getString(R.string.framing_zoom))
        compose.onNode(zoom).assertExists()
        checkLayout()
        picture.performTouchInput { click() }
        compose.onNode(zoom).assertDoesNotExist()
        compose.onNodeWithText("1×").performClick()
        val lens = selectCameraLens(context.getSystemService(CameraManager::class.java), front = false)?.info(0)
        if (lens != null && 2.5f in lens.zoomRange) {
            compose.onNode(zoom).performSemanticsAction(SemanticsActions.SetProgress) { it(2.5f) }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(zoom).fetchSemanticsNodes().isEmpty() }
        if (lens != null && 2.5f in lens.zoomRange) compose.onNodeWithText("2.5×").assertExists()
        checkLayout()
        if (compose.onAllNodesWithText(context.getString(R.string.camera_manual)).fetchSemanticsNodes().isEmpty()) {
            text(R.string.camera_simple).performClick()
        } else text(R.string.camera_manual).performClick()
        for (id in listOf(R.string.camera_iso, R.string.camera_shutter, R.string.camera_wb_short, R.string.camera_focus)) {
            text(id).performClick()
            checkLayout()
            icon(R.string.camera_close_adjustment).performClick()
        }
        icon(R.string.camera_reset).performClick()
        text(R.string.cancel).performClick()
        text(R.string.camera_iso).assertExists()
        icon(R.string.camera_reset).performClick()
        text(R.string.reset).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1×").fetchSemanticsNodes().size == 1 }
        text(R.string.camera_exposure).assertExists()
        checkLayout()
        icon(R.string.export_close).performClick()
    }

    @Test
    fun lockedRecordOpensProWithoutCreatingATake() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        val store = ProjectStore(context)
        val pending = store.cameraTakes().map { it.id }.toSet()
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "am start -W -n ${context.packageName}/${MainActivity::class.java.name}",
        )).use { it.readBytes() }
        fun waitFor(matcher: SemanticsMatcher) {
            compose.waitUntil(18_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
        }
        val home = hasText(context.getString(R.string.home_camera))
        waitFor(home)
        compose.onNode(home).performClick()
        val record = hasContentDescription(context.getString(R.string.camera_record)) and isEnabled()
        waitFor(record)
        assumeTrue(!ProBilling.get(context).hasPro)
        compose.onNode(record).performClick()
        val close = hasContentDescription(context.getString(R.string.ui_close_paywall))
        waitFor(close)
        compose.onNode(hasText(context.getString(R.string.camera_access_detail))).assertExists()
        compose.onNode(close).performClick()
        waitFor(record)
        compose.onNode(hasContentDescription(context.getString(R.string.camera_stop))).assertDoesNotExist()
        assertEquals(pending, store.cameraTakes().map { it.id }.toSet())
        compose.onNode(hasContentDescription(context.getString(R.string.export_close))).performClick()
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
            val open = context.getString(R.string.home_camera)
            compose.waitUntil(15_000) { compose.onAllNodesWithText(open).fetchSemanticsNodes().size == 1 }
            compose.onNodeWithText(context.getString(R.string.home_camera)).performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(record).fetchSemanticsNodes().size == 1 }
            fun button(label: Int) = compose.onNodeWithText(context.getString(label))
            val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
            fun choice(label: Int) = compose.onNode(hasText(context.getString(label)) and radio and !hasAnyAncestor(hasTestTag("camera-header")))
            fun awaitRecordingReady() = compose.waitUntil(15_000) { compose.onAllNodes(record).fetchSemanticsNodes().size == 1 }
            if (lens?.hasFront == true && lens.hasBack) {
                for (target in listOf(R.string.camera_front, R.string.camera_rear)) {
                    compose.onNodeWithText("1×").performClick()
                    compose.onNode(hasContentDescription(context.getString(R.string.camera_lens))).performClick()
                    button(target).performClick()
                    awaitRecordingReady()
                }
            }

            var codec = lens?.format?.codec
            if (hlg && lens != null) {
                compose.onNode(hasContentDescription(lens.format.codec.title, substring = true)).performClick()
                choice(R.string.camera_hlg).performClick()
                compose.waitUntil(15_000) {
                    compose.onAllNodes(record).fetchSemanticsNodes().size == 1 &&
                        compose.onAllNodes(hasContentDescription(context.getString(R.string.camera_format_hlg_summary, CameraCodec.Hevc.title), substring = true))
                            .fetchSemanticsNodes().size == 1
                }
                codec = CameraCodec.Hevc
            } else if (lens?.formats?.any { it.width == lens.width && it.height == lens.height &&
                    it.fps == lens.fps && it.codec == CameraCodec.Hevc && it.profile == CameraProfile.Sdr } == true) {
                compose.onNode(hasContentDescription(lens.format.codec.title, substring = true)).performClick()
                button(R.string.export_codec).performScrollTo().performClick()
                compose.onNodeWithText(CameraCodec.Hevc.title).performScrollTo().performClick()
                compose.waitUntil(15_000) {
                    compose.onAllNodes(record).fetchSemanticsNodes().size == 1 &&
                        compose.onAllNodes(hasContentDescription(context.getString(R.string.camera_format_summary, CameraCodec.Hevc.title), substring = true))
                            .fetchSemanticsNodes().size == 1
                }
                codec = CameraCodec.Hevc
            }

            val header = hasAnyAncestor(hasTestTag("camera-header"))
            val mode = hasText(context.getString(R.string.camera_manual)) and header
            if (compose.onAllNodes(mode).fetchSemanticsNodes().isEmpty()) button(R.string.camera_simple).performClick()
            else compose.onNode(mode).performClick()
            fun testControl(dashboardLabel: Int, rulerLabel: Int, supported: Boolean, release: Boolean = true) {
                val title = context.getString(rulerLabel)
                val dashboard = hasText(context.getString(dashboardLabel)) and isEnabled()
                compose.waitUntil(15_000) { compose.onAllNodes(dashboard).fetchSemanticsNodes().size == 1 }
                compose.onNode(dashboard).performClick()
                if (supported && dashboardLabel == R.string.camera_wb_short) {
                    compose.onNode(hasText(context.getString(R.string.camera_manual)) and !header).performClick()
                    compose.onNode(hasContentDescription(title)).performSemanticsAction(SemanticsActions.SetProgress) { it(.41f) }
                    if (lens?.whiteBalanceTintRange != null) {
                        button(R.string.camera_tint).performClick()
                        compose.onNode(hasContentDescription(context.getString(R.string.camera_tint)))
                            .performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
                    }
                    button(R.string.camera_wb_short).performClick()
                    choice(R.string.camera_auto).performClick()
                } else if (supported) {
                    val manualChoice = hasText(context.getString(R.string.camera_manual)) and radio and !header
                    compose.waitUntil(4_000) { compose.onAllNodes(manualChoice).fetchSemanticsNodes().size == 1 }
                    choice(R.string.camera_manual).performClick()
                    val manual = hasText(context.getString(R.string.camera_manual)) and isSelected() and !header
                    compose.waitUntil(4_000) { compose.onAllNodes(manual).fetchSemanticsNodes().isNotEmpty() }
                    compose.onNode(hasContentDescription(title)).performSemanticsAction(SemanticsActions.SetProgress) { it(.41f) }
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
            compose.onNode(hasContentDescription(context.getString(R.string.done))).performClick()

            button(R.string.camera_looks).performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
            compose.onNode(hasSetTextAction()).performTextInput("sOfT Fi")
            button(R.string.original).assertExists()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Soft Film").fetchSemanticsNodes().size == 1 }
            compose.onNodeWithText("Soft Film").performClick()
            button(R.string.saturation).performScrollTo().performClick()
            val saturationRuler = compose.onNode(hasContentDescription(context.getString(R.string.saturation)))
            val before = saturationRuler.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            saturationRuler.performTouchInput { swipeLeft() }
            assertTrue(saturationRuler.fetchSemanticsNode().config[SemanticsProperties.StateDescription] != before)
            saturationRuler.performSemanticsAction(SemanticsActions.SetProgress) { it(.6f) }
            compose.onNode(hasContentDescription(context.getString(R.string.done))).performClick()
            compose.onNode(record).performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(stop).fetchSemanticsNodes().size == 1 }
            compose.onNode(hasContentDescription(context.getString(R.string.camera_reset)) and isEnabled()).assertDoesNotExist()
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
