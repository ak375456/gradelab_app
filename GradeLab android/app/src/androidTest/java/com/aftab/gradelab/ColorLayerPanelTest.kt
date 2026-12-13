package com.aftab.gradelab

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
    @get:Rule val compose = createComposeRule()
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
}
