package com.aftab.gradelab

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aftab.gradelab.editor.TextLayer
import com.aftab.gradelab.editor.TextStyleGrid
import com.aftab.gradelab.ui.theme.GradeLabTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TextStyleGridTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun phoneStylesFillFourEqualColumnsWithNoCaptions() {
        compose.setContent {
            GradeLabTheme {
                var layer by remember { mutableStateOf(TextLayer()) }
                Box(Modifier.requiredWidth(360.dp)) {
                    TextStyleGrid(emptyList(), layer, enabled = true) { layer = layer.applying(it.style) }
                }
            }
        }
        val names = listOf("Clean", "Label", "White + black stroke", "Black + white stroke")
        val firstRow = names.map { compose.onNodeWithContentDescription(it).getUnclippedBoundsInRoot() }
        assertTrue(firstRow.all { it.top == firstRow.first().top })
        val cardWidth = firstRow.first().right - firstRow.first().left
        assertTrue(firstRow.all { kotlin.math.abs((it.right - it.left - cardWidth).value) < 1f })
        assertTrue(compose.onNodeWithContentDescription("Subtitle").getUnclippedBoundsInRoot().top > firstRow.first().top)
        assertEquals(64f, (firstRow.first().bottom - firstRow.first().top).value, .75f)
        compose.onAllNodesWithText("White + black stroke").assertCountEquals(0)
        compose.onNodeWithContentDescription("White + black stroke").performClick().assertIsSelected()
    }
}
