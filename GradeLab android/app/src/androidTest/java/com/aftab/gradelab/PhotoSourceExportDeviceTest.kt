package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aftab.gradelab.editor.CutoutStore
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.EditorSource
import com.aftab.gradelab.editor.ExportDimensions
import com.aftab.gradelab.editor.ExportFileType
import com.aftab.gradelab.editor.ExportSettings
import com.aftab.gradelab.editor.ExportState
import com.aftab.gradelab.editor.GradeSettings
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.MediaKind
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.readPhotoMetadata
import com.aftab.gradelab.editor.renderPhoto
import com.aftab.gradelab.editor.supportsHeicExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class PhotoSourceExportDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun photoInformationAndOriginalSizeExportWorkForA48MegapixelProject() {
        val id = UUID.randomUUID().toString()
        val project = SavedProject(id, "48 MP source check", kind = MediaKind.Photo)
        val store = ProjectStore(context)
        val size = ExportDimensions(8000, 6000)
        val input = File.createTempFile("large-photo-", ".jpg", context.cacheDir)
        var activity: MainActivity? = null
        try {
            createCameraPhoto(input, size, ExifInterface.ORIENTATION_NORMAL)
            runBlocking { store.copySource(id, MediaKind.Photo, Uri.fromFile(input)) }
            store.save(project, durable = true)
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                "am start -W -n ${context.packageName}/${MainActivity::class.java.name}",
            )).bufferedReader().use { it.readText() }
            val main = compose.runOnIdle {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().single()
            }
            activity = main
            val model = compose.runOnIdle { ViewModelProvider(main)[EditorModel::class.java] }
            val card = hasText(project.name)
            compose.waitUntil("photo project card is visible", 15_000) {
                compose.onAllNodes(card).fetchSemanticsNodes().size == 1
            }
            compose.onNode(card).performClick()
            compose.waitUntil("photo preview renders", 20_000) { model.state.ready && model.state.frameVisible }
            compose.onNode(hasContentDescription(context.getString(R.string.project_options))).performClick()
            compose.onNode(hasText(context.getString(R.string.workspace_source_info))).performClick()
            val depth = hasText(context.getString(R.string.photo_source_depth_value, 8))
            compose.waitUntil("source metadata loads", 10_000) { compose.onAllNodes(depth).fetchSemanticsNodes().size == 1 }
            compose.onNode(hasScrollAction() and hasAnyDescendant(depth)).performScrollToNode(depth)
            compose.onNode(depth).assertIsDisplayed()
            compose.onNode(hasText(context.getString(R.string.done))).performClick()
            compose.runOnIdle { model.showExportOptions() }
            val options = model.state.export as ExportState.Configuring
            assertEquals(size, options.photoSizes.first())
            val original = hasText(context.getString(R.string.export_photo_original))
            compose.onNode(original).assertIsDisplayed()
            compose.runOnIdle { model.startExport(ExportSettings.Photo(size, 90, ExportFileType.Jpeg)) }
            compose.waitUntil("the full-size photo exports", 75_000) {
                model.state.export is ExportState.Saved || model.state.export is ExportState.Problem
            }
            val output = requireNotNull(model.state.export as? ExportState.Saved) { "Export failed: ${model.state.export}" }
            val dimensions = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(output.file.path, dimensions)
            assertEquals(size.width, dimensions.outWidth)
            assertEquals(size.height, dimensions.outHeight)
            assertExportExif(output.file, size)
            compose.runOnIdle { model.dismissExport(); model.closeClip() }
        } finally {
            activity?.let { main -> compose.runOnIdle { main.finish() } }
            store.remove(store.list().firstOrNull { it.id == id } ?: project)
            input.delete()
        }
    }

    @Test
    fun pngExportWritesUprightDimensionsAndCaptureMetadata() {
        checkSmallExport(ExportFileType.Png)
    }

    @Test
    fun heicExportEmbedsCaptureMetadataWhenAnEncoderIsAvailable() {
        assumeTrue("Device has no HEIC encoder", supportsHeicExport())
        checkSmallExport(ExportFileType.Heic)
    }

    @Test
    fun rendersA48MegapixelPhotoAtOriginalSize() {
        val size = ExportDimensions(8000, 6000)
        val input = File.createTempFile("full-size-source-", ".jpg", context.cacheDir)
        val output = File.createTempFile("full-size-graded-", ".jpg", context.cacheDir)
        try {
            createCameraPhoto(input, size, ExifInterface.ORIENTATION_NORMAL)
            val actual = runBlocking(Dispatchers.IO) {
                renderPhoto(EditorSource(Uri.fromFile(input), "Large photo fixture", MediaKind.Photo),
                    GradeSettings(), LookLibrary(context), output, ExportSettings.Photo(size, 90), CutoutStore(context)) {}
            }
            assertEquals(size, actual)
            assertExportExif(output, size)
        } finally {
            input.delete()
            output.delete()
        }
    }

    @Test
    fun reportsTheSourceGainMapAndExportsAnSdrJpeg() {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        val input = File.createTempFile("gain-map-source-", ".jpg", context.cacheDir)
        val output = File.createTempFile("gain-map-graded-", ".jpg", context.cacheDir)
        val picture = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val boost = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            picture.eraseColor(Color.DKGRAY)
            boost.eraseColor(Color.WHITE)
            picture.setGainmap(Gainmap(boost).apply {
                setRatioMax(2f, 2f, 2f)
                setDisplayRatioForFullHdr(2f)
            })
            input.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            assertTrue(readPhotoMetadata(input).gainMap)
            runBlocking(Dispatchers.IO) {
                renderPhoto(EditorSource(Uri.fromFile(input), "Ultra HDR fixture", MediaKind.Photo),
                    GradeSettings(), LookLibrary(context), output,
                    ExportSettings.Photo(ExportDimensions(64, 64), 90), CutoutStore(context)) {}
            }
            assertFalse(readPhotoMetadata(output).gainMap)
        } finally {
            picture.recycle()
            boost.recycle()
            input.delete()
            output.delete()
        }
    }

    private fun checkSmallExport(type: ExportFileType) {
        val input = File.createTempFile("oriented-photo-", ".jpg", context.cacheDir)
        val output = File.createTempFile("graded-photo-", ".${type.extension}", context.cacheDir)
        val size = ExportDimensions(96, 160)
        try {
            createCameraPhoto(input, ExportDimensions(160, 96), ExifInterface.ORIENTATION_ROTATE_90)
            val metadata = readPhotoMetadata(input)
            assertEquals(8, metadata.bitDepth)
            assertEquals(ExifInterface.ORIENTATION_ROTATE_90, metadata.orientation)
            assertEquals(300.0 to 200.0, metadata.dpi)
            assertFalse(metadata.hasAlpha)
            assertFalse(metadata.gainMap)
            val actual = runBlocking(Dispatchers.IO) {
                renderPhoto(EditorSource(Uri.fromFile(input), "Camera fixture", MediaKind.Photo),
                    GradeSettings(), LookLibrary(context), output, ExportSettings.Photo(size, 90, type),
                    CutoutStore(context)) {}
            }
            assertEquals(size, actual)
            assertExportExif(output, size)
            assertEquals(200.0 to 300.0, readPhotoMetadata(output).dpi)
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun createCameraPhoto(file: File, size: ExportDimensions, orientation: Int) {
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(30, 120, 185))
            file.outputStream().buffered().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
        } finally {
            bitmap.recycle()
        }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            setAttribute(ExifInterface.TAG_MAKE, "GradeLab Camera Fixture")
            setAttribute(ExifInterface.TAG_MODEL, "Test lens body")
            setAttribute(ExifInterface.TAG_LENS_MODEL, "Test lens")
            setAttribute(ExifInterface.TAG_EXPOSURE_TIME, "1/125")
            setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, "400")
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:11:30 12:15:45")
            setAttribute(ExifInterface.TAG_RESOLUTION_UNIT, "2")
            setAttribute(ExifInterface.TAG_X_RESOLUTION, "300/1")
            setAttribute(ExifInterface.TAG_Y_RESOLUTION, "200/1")
            setLatLong(1.5, 2.5)
            saveAttributes()
            assertNotNull(latLong)
        }
    }

    private fun assertExportExif(file: File, size: ExportDimensions) {
        val exif = ExifInterface(file)
        assertEquals(ExifInterface.ORIENTATION_NORMAL, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        assertEquals("GradeLab Camera Fixture", exif.getAttribute(ExifInterface.TAG_MAKE))
        assertEquals("Test lens", exif.getAttribute(ExifInterface.TAG_LENS_MODEL))
        assertEquals("400", exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY))
        assertEquals("2026:11:30 12:15:45", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals(size.width, exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, -1))
        assertEquals(size.height, exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, -1))
        assertNull(exif.latLong)
    }
}
