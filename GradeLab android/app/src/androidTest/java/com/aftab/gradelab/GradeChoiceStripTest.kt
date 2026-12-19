package com.aftab.gradelab

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.Adjustment
import com.aftab.gradelab.editor.CurveChannel
import com.aftab.gradelab.editor.GradeChoiceStrip
import com.aftab.gradelab.editor.GradeSegmentedSelector
import com.aftab.gradelab.editor.GradeTool
import com.aftab.gradelab.editor.GradeToolPage
import com.aftab.gradelab.editor.HslSwatches
import com.aftab.gradelab.editor.HueBand
import com.aftab.gradelab.editor.WheelRange
import com.aftab.gradelab.editor.WheelRangeSelector
import com.aftab.gradelab.editor.icon
import com.aftab.gradelab.ui.theme.GradeLabTheme
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GradeChoiceStripTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun openingRelightKeepsTheTopOfTheInspectorVisibleAboveShadows() {
        compose.setContent {
            GradeLabTheme {
                GradeToolPage(rememberSaveableStateHolder(), GradeTool.Relight,
                    Modifier.width(250.dp).height(170.dp), scrollable = true) {
                    Text("Selected light")
                    Spacer(Modifier.height(400.dp))
                    GradeSegmentedSelector(listOf(false, true), false,
                        { if (it) R.string.relight_shading else R.string.relight_only }, true) {}
                }
            }
        }
        compose.onNodeWithText("Selected light").assertIsDisplayed()
    }

    @Test
    fun returningToColorRestoresTheCurveChannelAndInspectorScroll() {
        val blue = InstrumentationRegistry.getInstrumentation().targetContext.getString(CurveChannel.Blue.label)
        compose.setContent {
            GradeLabTheme {
                val pages = rememberSaveableStateHolder()
                var inColor by remember { mutableStateOf(true) }
                Column {
                    TextButton(onClick = { inColor = !inColor }) { Text(if (inColor) "Timeline" else "Color") }
                    if (inColor) {
                        GradeToolPage(pages, GradeTool.Curves, Modifier.width(290.dp).height(170.dp), scrollable = true) {
                            var channel by rememberSaveable { mutableStateOf(CurveChannel.Master) }
                            GradeChoiceStrip(listOf(CurveChannel.Master, CurveChannel.Blue), channel, CurveChannel::label) {
                                channel = it
                            }
                            Spacer(Modifier.height(300.dp))
                            Text("Curve details")
                        }
                    }
                }
            }
        }

        compose.onNodeWithText(blue).performClick().assertIsSelected()
        compose.onNodeWithText("Curve details").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Timeline").performClick()
        compose.onNodeWithText("Color").performClick()
        compose.onNodeWithText("Curve details").assertIsDisplayed()
        compose.onNodeWithText(blue).assertIsSelected()
    }

    @Test
    fun narrowStripsScrollAndKeepTheFullLabelAtLargeTextSize() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.6f)) {
                GradeLabTheme {
                    var tool by remember { mutableStateOf(GradeTool.Light) }
                    var parameter by remember { mutableStateOf(Adjustment.Exposure) }
                    var band by remember { mutableStateOf(HueBand.Red) }
                    var range by remember { mutableStateOf(WheelRange.Shadows) }
                    Column(Modifier.width(208.dp)) {
                        GradeChoiceStrip(GradeTool.entries, tool, GradeTool::label, icon = { it.icon }) { tool = it }
                        GradeChoiceStrip(
                            Adjustment.entries.filter { it.tool == GradeTool.Light },
                            parameter,
                            Adjustment::label,
                        ) { parameter = it }
                        HslSwatches(band, enabled = true) { band = it }
                        WheelRangeSelector(range, enabled = true) { range = it }
                    }
                }
            }
        }

        for (label in listOf(R.string.cinema_dna, R.string.grade_balance, R.string.masks, R.string.blacks, R.string.offset)) {
            val text = resources.getString(label)
            compose.onNodeWithText(text, useUnmergedTree = true).performScrollTo()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getResult ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    getResult(layouts)
                    val layout = layouts.single()
                    assertFalse("$text overflow at ${layout.size}, paragraph=${layout.multiParagraph.width}, width=${layout.didOverflowWidth}, height=${layout.didOverflowHeight}", layout.hasVisualOverflow)
                }
            compose.onNodeWithText(text).performClick().assertIsSelected()
        }
        compose.onNodeWithContentDescription(resources.getString(R.string.hue_magenta))
            .performScrollTo().performClick().assertIsSelected()
    }
}
