package com.aftab.gradelab

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import com.aftab.gradelab.ui.theme.GradeLabTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeScreenTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var chosen: GradeTool? = null
    private var picked: Pair<MediaKind, Boolean>? = null
    private var sample = false
    private var opened: String? = null

    private fun show() {
        val projects = List(5) { SavedProject("id$it", "Project $it", kind = MediaKind.Photo) }
        compose.setContent {
            GradeLabTheme {
                HomeScreen(projects, emptyList(), busy = false, importing = false, thumbnail = { null },
                    onImport = { kind, files -> picked = kind to files }, onOpen = { opened = it.id },
                    onDelete = {}, onCamera = {}, onOpenTake = {}, onDeleteTake = {}, onSettings = {},
                    onExplorePro = {}, onChooseTool = { chosen = it }, onSample = { sample = true },
                    onFeedback = {}, feedbackOpen = false, shareTake = { error("No take selected") },
                    modifier = Modifier.width(360.dp))
            }
        }
    }

    private fun text(label: Int) = compose.onNodeWithText(context.getString(label))

    @Test
    fun comparisonAndToolSample() {
        show()
        val comparison = compose.onNodeWithContentDescription(context.getString(R.string.home_compare_label))
        comparison.performSemanticsAction(SemanticsActions.SetProgress) { it(.7f) }
        compose.waitForIdle()
        assertEquals(.7f, comparison.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        text(R.string.film_lab).performScrollTo().performClick()
        text(R.string.home_link_film).assertIsDisplayed()
        text(R.string.home_sample).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(true, sample)
            assertEquals(GradeTool.FilmLab, chosen)
        }
    }

    @Test
    fun libraryRetainsToolAndBackNavigation() {
        show()
        text(R.string.cinema_dna).performScrollTo().performClick()
        text(R.string.home_view_all).performScrollTo().performClick()
        text(R.string.home_library).assertIsDisplayed()
        compose.onNodeWithText("Project 4").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("id4", opened)
            assertEquals(GradeTool.CinemaDNA, chosen)
        }
        text(R.string.cinema_dna).performScrollTo().performClick()
        text(R.string.home_back).performScrollTo().performClick()
        text(R.string.home_new).performScrollTo().performClick()
        text(R.string.home_file_photo).performClick()
        compose.runOnIdle {
            assertEquals(MediaKind.Photo to true, picked)
            assertEquals(null, chosen)
        }
    }
}
