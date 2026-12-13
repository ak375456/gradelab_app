package com.aftab.gradelab

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aftab.gradelab.editor.EditorSlider
import com.aftab.gradelab.editor.GradeRail
import com.aftab.gradelab.ui.theme.GradeLabTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SliderResetTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun verticalSwipeOnGradeRailScrollsWithoutEditing() {
        val scroll = ScrollState(0)
        var edits = 0
        var commits = 0
        compose.setContent {
            GradeLabTheme {
                Column(Modifier.height(240.dp).verticalScroll(scroll)) {
                    Spacer(Modifier.height(140.dp))
                    EditorSlider(.5f, { edits++ }, 0f..1f,
                        Modifier.fillMaxWidth().testTag("rail"), onValueChangeFinished = { commits++ },
                        gradeRail = GradeRail(null, 0f))
                    Spacer(Modifier.height(400.dp))
                }
            }
        }
        compose.onNodeWithTag("rail").performTouchInput {
            swipe(center, center + Offset(width * .03f, -height * 2f))
        }
        compose.runOnIdle {
            assertTrue(scroll.value > 0)
            assertEquals(0, edits)
            assertEquals(0, commits)
        }
    }

    @Test
    fun doubleTapResetsWithoutApplyingEitherTapAsAnEdit() {
        val value = mutableFloatStateOf(1.6f)
        val edits = mutableListOf<Float>()
        var commits = 0
        compose.setContent {
            GradeLabTheme {
                EditorSlider(
                    value.floatValue, { value.floatValue = it; edits.add(it) }, 0f..2f,
                    Modifier.fillMaxWidth().testTag("scale"),
                    onValueChangeFinished = { commits++ },
                    gradeRail = GradeRail(null, 1f),
                )
            }
        }

        compose.onNodeWithTag("scale").performTouchInput {
            doubleClick(Offset(width * .2f, center.y))
        }
        compose.runOnIdle {
            assertEquals(1f, value.floatValue, 0f)
            assertEquals(listOf(1f), edits)
            assertEquals(1, commits)
        }
    }

    @Test
    fun tapsAndDragsStillAdjustAndDisabledSlidersIgnoreDoubleTap() {
        val value = mutableFloatStateOf(0f)
        var commits = 0
        compose.setContent {
            GradeLabTheme {
                Column {
                    EditorSlider(value.floatValue, { value.floatValue = it }, 0f..1f,
                        Modifier.fillMaxWidth().testTag("active"), onValueChangeFinished = { commits++ },
                        resetValue = .25f)
                    EditorSlider(value.floatValue, { error("Disabled slider changed") }, 0f..1f,
                        Modifier.fillMaxWidth().testTag("disabled"), enabled = false, resetValue = .25f)
                }
            }
        }

        compose.onNodeWithTag("disabled").performTouchInput { doubleClick() }
        val slider = compose.onNodeWithTag("active")
        slider.performTouchInput { click(Offset(width * .7f, center.y)) }
        compose.waitUntil(3_000) { value.floatValue > .6f }
        compose.runOnIdle { assertEquals(1, commits) }

        slider.performTouchInput {
            swipe(start = Offset(width * .7f, center.y), end = Offset(width * .1f, center.y))
        }
        compose.runOnIdle {
            assertTrue(value.floatValue < .2f)
            assertEquals(2, commits)
        }

        slider.performTouchInput { doubleClick() }
        compose.runOnIdle {
            assertEquals(.25f, value.floatValue, 0f)
            assertEquals(3, commits)
        }
    }
}
