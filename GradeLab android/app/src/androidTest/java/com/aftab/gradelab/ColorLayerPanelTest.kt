package com.aftab.gradelab

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import com.aftab.gradelab.ui.theme.GradeLabTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ColorLayerPanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun compactStockSelectionAndRemoval() {
        val film = mutableStateOf<FilmPrint?>(null)
        var commits = 0
        compose.setContent {
            GradeLabTheme {
                Column(Modifier.width(276.dp).verticalScroll(rememberScrollState())) {
                    FilmLabControls(film.value, true, { film.value = it }, { commits++ })
                }
            }
        }
        compose.onNodeWithText("Mono 400").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(FilmStock.Mono, film.value?.stock) }
        compose.onNodeWithText(context.getString(R.string.cutout_brush_remove)).performClick()
        compose.runOnIdle { assertNull(film.value); assertEquals(2, commits) }
    }

    @Test fun singleLayerDragIsOneEdit() {
        val layer = mutableStateOf(AdjustmentLayer("Layer"))
        var commits = 0
        compose.setContent {
            GradeLabTheme {
                Column(Modifier.width(276.dp).verticalScroll(rememberScrollState())) {
                    AdjustmentControls(layer.value, true, { layer.value = it }, { commits++ })
                }
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.mask_opacity)).performTouchInput {
            swipe(Offset(width * .9f, center.y), Offset(width * .4f, center.y))
        }
        compose.runOnIdle {
            assertTrue(layer.value.opacity < .6f)
            assertEquals(1, commits)
        }
    }

    private fun showPanel(modifier: Modifier = Modifier, panel: @Composable () -> Unit) {
        compose.setContent {
            GradeLabTheme {
                Scaffold { padding ->
                    Column(modifier.padding(padding).padding(horizontal = 14.dp).verticalScroll(rememberScrollState())) {
                        panel()
                    }
                }
            }
        }
    }

    @Test fun stockTextureCanBeRemovedInOneEditOnCompactScreens() {
        val original = FilmPrint(FilmStock.Tungsten, mix = .5f, fade = 11f)
        val film = mutableStateOf<FilmPrint?>(original)
        var commits = 0
        showPanel(Modifier.width(304.dp)) {
            FilmLabControls(film.value, true, { film.value = it }, { commits++ })
        }
        compose.onNodeWithText("Film Lab · Tungsten 500").assertIsDisplayed()
        compose.onNodeWithText("Bloom, Halation, Grain", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Remove Pro texture").performScrollTo().performClick()
        compose.onNodeWithText("Color and fade only · Free").assertIsDisplayed()
        compose.onNodeWithText("Remove Pro texture").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(original.withoutTexture(), film.value)
            assertEquals(1, commits)
        }
    }

    @UnstableApi
    @Test fun effectsShowsTheIndependentStockAmountsAndSupportsUndo() {
        val original = FilmPrint(FilmStock.Tungsten)
        val model = compose.runOnIdle {
            ViewModelProvider(compose.activity)[EditorModel::class.java].apply {
                setFilmPrint(original)
                commitGrade()
            }
        }
        showPanel { FinishingPanel(model, GradeTool.Effects, true) }
        fun hasBadgeOnRow(label: String): Boolean {
            val row = compose.onNodeWithText(label).performScrollTo().fetchSemanticsNode().boundsInRoot
            return compose.onAllNodesWithText("PRO").fetchSemanticsNodes().any {
                val badge = it.boundsInRoot
                badge.left >= row.right && badge.center.y in row.top..row.bottom
            }
        }
        assertTrue(hasBadgeOnRow("Bloom"))
        assertFalse(hasBadgeOnRow("Sharpen"))
        for (amount in listOf(20, 42, 32)) {
            compose.onNodeWithText("Film Lab · Tungsten 500 adds $amount").performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("Remove Pro texture").performScrollTo().performClick()
        compose.onNodeWithText("Tungsten 500 adds 20", substring = true).assertDoesNotExist()
        compose.runOnIdle {
            assertNull(proGradeRequirement(model.state.grade))
            model.undoGrade()
            assertEquals(original, model.state.grade.filmPrint)
        }
    }
}
