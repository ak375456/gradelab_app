package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import kotlinx.coroutines.runBlocking
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class CinemaDNADeviceTest {
    @Test fun exportedPngMatchesPreview() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val library = LookLibrary(context)
        val bitmap = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.GRAY)
        val look = requireNotNull(CinemaDNA.match(bitmap.matchPixels(), IntArray(50) { Color.rgb(90, 110, 185) }))
        val grade = GradeSettings(cinemaDNA = look)
        val preview = gradedComparisonFrame(bitmap, grade, library, true).getPixel(64, 48)
        val source = File.createTempFile("dna-source", ".png", context.cacheDir)
        val output = File.createTempFile("dna-output", ".png", context.cacheDir)
        try {
            source.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            runBlocking {
                renderPhoto(EditorSource(Uri.fromFile(source), "Cinema DNA", MediaKind.Photo),
                    grade, library, output, ExportSettings.Photo(ExportDimensions(128, 96), 100, ExportFileType.Png),
                    CutoutStore(context)) {}
            }
            val exported = BitmapFactory.decodeFile(output.path).getPixel(64, 48)
            assertEquals(preview, exported)
            assertNotEquals(Color.GRAY, exported)
        } finally {
            output.delete()
            source.delete()
        }
    }

    @Test fun savedLookRendersOnPhotoAndVideoFrames() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val library = LookLibrary(context)
        val gray = IntArray(10) { Color.GRAY }
        val reference = IntArray(10) { Color.rgb(75, 120, 185) }
        val look = requireNotNull(CinemaDNA.match(gray, reference))
        assertEquals(look, CinemaDNA.read(JSONObject(look.json().toString())))
        assertNull(CinemaDNA.read(JSONObject()))
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        fun render(photo: Boolean, protection: Float): Int {
            val grade = GradeSettings(cinemaDNA = look.copy(protectSkin = protection))
            return gradedComparisonFrame(bitmap, grade, library, photo).getPixel(30, 30)
        }
        for (photo in listOf(true, false)) {
            bitmap.eraseColor(Color.GRAY)
            val matched = render(photo, 0f)
            assertTrue(Color.blue(matched) > Color.red(matched) + 10)
            val skin = Color.rgb(183, 125, 92)
            bitmap.eraseColor(skin)
            assertNotEquals(skin, render(photo, 0f))
            val protected = render(photo, 1f)
            assertEquals(Color.red(skin).toFloat(), Color.red(protected).toFloat(), 2f)
            assertEquals(Color.blue(skin).toFloat(), Color.blue(protected).toFloat(), 2f)
        }
    }
}
