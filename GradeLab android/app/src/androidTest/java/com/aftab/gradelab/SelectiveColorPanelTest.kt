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
class SelectiveColorPanelTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun compactSwatchesAndReset() {
        val colors = (0..4).map { PaletteColor.original(listOf(it / 5f, .25f, .6f)) }
        val saved = mutableStateOf(emptyList<PaletteColor>())
        var commits = 0
        compose.setContent {
            GradeLabTheme {
                Column(Modifier.width(276.dp).verticalScroll(rememberScrollState())) {
                    PalettePanel(saved.value, true, { colors }, { saved.value = it }, { commits++ })
                }
            }
        }
        compose.onNodeWithContentDescription("Color 5,", substring = true).performClick().assertIsSelected()
        compose.onNodeWithContentDescription(context.getString(R.string.hue)).performTouchInput {
            swipe(Offset(width * .3f, center.y), Offset(width * .5f, center.y))
        }
        compose.runOnIdle {
            assertEquals(1, commits)
            assertNotEquals(colors[4].hue, saved.value[4].hue)
            assertEquals(colors.take(4), saved.value.take(4))
        }
        compose.onNodeWithText(context.getString(R.string.reset)).performClick()
        compose.runOnIdle { assertEquals(colors, saved.value) }
    }

    @Test fun undoWhenOpeningAnEditedPaletteRestoresOriginalSwatch() {
        val edited = PaletteColor.original(listOf(1f, 0f, 0f)).copy(hue = 240f)
        val saved = mutableStateOf(listOf(edited))
        compose.setContent {
            GradeLabTheme {
                PalettePanel(saved.value, true, { emptyList() }, { saved.value = it }, {})
            }
        }
        compose.onNodeWithText("#FF0000 → #0000FF").assertIsDisplayed()
        compose.runOnIdle { saved.value = emptyList() }
        compose.onNodeWithText("#FF0000 → #FF0000").assertIsDisplayed()
    }

    @Test fun skinGestureCommitsOnce() {
        val skin = mutableStateOf(SkinProtection())
        var commits = 0
        compose.setContent {
            GradeLabTheme {
                SkinProtectionPanel(skin.value, true, { skin.value = it }, { commits++ })
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.skin_amount)).performTouchInput {
            swipe(Offset(width * .1f, center.y), Offset(width * .8f, center.y))
        }
        compose.runOnIdle {
            assertEquals(1, commits)
            assertTrue(skin.value.amount > .6f)
        }
    }
}
