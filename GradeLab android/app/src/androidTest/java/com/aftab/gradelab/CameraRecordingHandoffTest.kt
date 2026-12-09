package com.aftab.gradelab

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.GradeSettings
import com.aftab.gradelab.editor.Look
import com.aftab.gradelab.editor.ProjectStore
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CameraRecordingHandoffTest {
    @Test
    fun resumesAfterTheMoveAndKeepsTheOriginalAndEditableLook() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "take-handoff-").toFile()
        val prefix = "camera_test_${UUID.randomUUID()}_"
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = root
            override fun getSharedPreferences(name: String?, mode: Int) =
                super.getSharedPreferences(prefix + name, mode)
        }
        try {
            val store = ProjectStore(context)
            val take = store.prepareCameraTake(Look.SoftFilm, 63)
            val original = instrumentation.context.assets.open("track-matte-green.mp4").use { it.readBytes() }
            take.file.writeBytes(original)
            assertEquals(take, store.cameraTakes().single())

            // Simulate the process stopping between moving the original and saving the project.
            val moved = store.originalVideoFile(take.id)
            assertTrue(moved.parentFile?.mkdirs() == true)
            assertTrue(take.file.renameTo(moved))
            val reopened = ProjectStore(context)
            reopened.removeIncompleteImports()
            assertEquals(moved, reopened.cameraTakes(cleanEmpty = true).single().file)

            val project = runBlocking { reopened.commitCameraTake(take.id) }
            val grade = GradeSettings(look = Look.SoftFilm, intensity = 63)
            assertEquals(grade, project.timeline?.clips?.single()?.grade)
            assertEquals(grade, reopened.list().single().timeline?.clips?.single()?.grade)
            assertArrayEquals(original, moved.readBytes())
            assertTrue(reopened.cameraTakes().isEmpty())
            assertEquals(project, runBlocking { reopened.commitCameraTake(take.id) })
            assertTrue(runCatching { reopened.deleteCameraTake(take.id) }.isFailure)
            assertTrue(moved.isFile)
        } finally {
            app.deleteSharedPreferences(prefix + "video_projects")
            app.deleteSharedPreferences(prefix + "grade_presets")
            root.deleteRecursively()
        }
    }
}
