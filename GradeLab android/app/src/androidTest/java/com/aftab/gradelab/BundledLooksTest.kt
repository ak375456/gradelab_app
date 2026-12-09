package com.aftab.gradelab

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.BundledLook
import com.aftab.gradelab.editor.GradeSettings
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.MediaKind
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BundledLooksTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun installedCatalogFindsEveryCompiledCubeAndDecodesIt() {
        val library = LookLibrary(context)
        val files = context.assets.list("looks").orEmpty().filter { it.endsWith(".gclut") }.toSet()
        assertTrue(files.size >= 55)
        val looks = library.bundled
        assertEquals(files, looks.map { (it.look as BundledLook).filename + ".gclut" }.toSet())
        assertEquals(listOf("Warm Cinema", "Teal Orange", "Soft Film"), looks.take(3).map { it.name })
        assertEquals("S-Log3 / S-Gamut3.Cine", looks.first { it.name == "S-Log3 to LC-709" }.input)
        for (look in looks) assertNotNull(look.name, library[look.look])
    }

    @Test
    fun currentAndLegacyProjectsResolveStableLookIds() {
        val records = context.getSharedPreferences("video_projects", Context.MODE_PRIVATE)
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val look = BundledLook("CIne_Grade .cube")
        val project = SavedProject(id, "LUT project", GradeSettings(look = look, intensity = 65), kind = MediaKind.Photo)
        try {
            store.save(project)
            assertEquals(project, store.list().single { it.id == id })
            val legacy = """{"name":"Old LUT project","kind":"Photo","look":"SoftFilm","intensity":70}"""
            check(records.edit().putString(id, legacy).commit())
            val reopened = store.list().single { it.id == id }
            assertEquals(GradeSettings(look = BundledLook("Soft_Film.cube"), intensity = 70), reopened.grade)
        } finally {
            records.edit().remove(id).commit()
        }
    }
}
