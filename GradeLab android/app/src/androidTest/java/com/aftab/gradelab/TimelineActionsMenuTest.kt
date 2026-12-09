package com.aftab.gradelab

import android.app.Application
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.TimelineActionsMenu
import com.aftab.gradelab.editor.TimelineMediaActions
import com.aftab.gradelab.ui.theme.GradeLabTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class TimelineActionsMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun previewQualityRemainsReachableWithoutAnEditableSelection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ViewModelStore()
        val factory = ViewModelProvider.AndroidViewModelFactory.getInstance(context.applicationContext as Application)
        val model = ViewModelProvider(store, factory)[EditorModel::class.java]
        val currentQuality = context.getString(model.previewQuality.label)
        try {
            compose.setContent {
                GradeLabTheme {
                    Box(Modifier.width(280.dp), contentAlignment = Alignment.CenterEnd) {
                        TimelineActionsMenu(
                            model, TimelineMediaActions({ _, _, _ -> }, {}), snap = true, enabled = true,
                            addText = {}, addShape = {}, addTransition = {}, clipAction = { _, _ -> },
                        )
                    }
                }
            }
            compose.onNodeWithContentDescription(context.getString(R.string.timeline_actions)).performClick()
            compose.onNodeWithText(context.getString(R.string.timeline_split_at_playhead)).assertIsNotEnabled()
            val preview = compose.onNodeWithText(context.getString(R.string.preview_quality))
            preview.performClick()
            compose.onNodeWithText(currentQuality).assertIsDisplayed().assertIsSelected()
            preview.performClick()
            compose.onNodeWithText(context.getString(R.string.timeline_show_markers)).assertIsDisplayed()
        } finally {
            compose.runOnIdle { store.clear() }
        }
    }
}
