package com.aftab.gradelab

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.camera.CameraCodec
import com.aftab.gradelab.camera.CameraProfile
import com.aftab.gradelab.camera.selectCameraLens
import com.aftab.gradelab.editor.ExportFileType
import com.aftab.gradelab.editor.ProResEncoder
import com.aftab.gradelab.editor.ProjectStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CameraProResDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun recordsProResAndOpensItsEditingCopy() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("This test records from the camera", args.getString("cameraCapture") == "true")
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.CAMERA))
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
        val profile = if (args.getString("cameraProfile") == "p3") CameraProfile.P3 else CameraProfile.Sdr
        val lens = selectCameraLens(context.getSystemService(CameraManager::class.java), front = false)?.info(0)
        val target = lens?.formats?.filter {
            it.profile == profile && it.codec == CameraCodec.ProRes422 && it.fps <= 30
        }?.minByOrNull { kotlin.math.abs(it.width - 1280) + (30 - it.fps) * 100 }
        assumeTrue("Rear lens does not advertise a compatible ${profile.name} ProRes format", target != null)
        requireNotNull(target)
        requireNotNull(lens)

        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("am start -W -n ${context.packageName}/${MainActivity::class.java.name}"),
        ).use { it.readBytes() }
        val store = ProjectStore(context)
        val existing = store.cameraTakes().map { it.id }.toSet()
        val record = hasContentDescription(context.getString(R.string.camera_record)) and isEnabled()
        val stop = hasContentDescription(context.getString(R.string.camera_stop)) and isEnabled()
        val edit = hasText(context.getString(R.string.camera_take_edit)) and isEnabled()
        var capturedId: String? = null
        try {
            compose.onNodeWithText(context.getString(R.string.home_camera)).performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(record).fetchSemanticsNodes().size == 1 }
            fun choose(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
            fun format() = compose.onNode(hasContentDescription(context.getString(R.string.camera_format), substring = true)).performClick()
            format()
            if (profile == CameraProfile.P3) {
                choose(context.getString(profile.label))
                compose.waitUntil(15_000) { compose.onAllNodes(record).fetchSemanticsNodes().size == 1 }
                format()
            }
            choose(context.getString(R.string.export_resolution))
            choose("${target.width} × ${target.height}")
            compose.waitUntil(15_000) { compose.onAllNodes(record).fetchSemanticsNodes().size == 1 }
            format()
            choose(context.getString(R.string.export_frame_rate))
            choose("${target.fps} fps")
            compose.waitUntil(15_000) { compose.onAllNodes(record).fetchSemanticsNodes().size == 1 }
            format()
            choose(context.getString(R.string.export_codec))
            choose(target.codec.title)
            compose.waitUntil(15_000) { compose.onAllNodes(record).fetchSemanticsNodes().size == 1 }
            compose.onNode(record).performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(stop).fetchSemanticsNodes().size == 1 }
            SystemClock.sleep(1_500)
            compose.onNode(stop).performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(edit).fetchSemanticsNodes().size == 1 }
            val take = store.cameraTakes().single { it.id !in existing }
            capturedId = take.id
            assertEquals(ExportFileType.Mov, take.type)
            assertEquals(target.codec.title, ProResEncoder.inspect(take.file).codec)
            compose.onNode(edit).performClick()
            val export = hasText(context.getString(R.string.export)) and isEnabled()
            compose.waitUntil(30_000) { compose.onAllNodes(export).fetchSemanticsNodes().isNotEmpty() }
            val project = store.list().single { it.id == take.id }
            assertTrue(project.assets.getValue(take.id).hasAudio)
            assertTrue(store.originalVideoFile(take.id).length() > 0)
            assertTrue(store.preparedLogFile(take.id).length() > 0)
        } finally {
            val id = capturedId ?: store.cameraTakes().singleOrNull { it.id !in existing }?.id
            if (id != null) {
                val project = store.list().firstOrNull { it.id == id }
                if (project == null) store.deleteCameraTake(id) else store.remove(project)
            }
        }
    }
}
