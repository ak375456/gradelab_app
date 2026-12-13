package com.aftab.gradelab

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aftab.gradelab.editor.CinemaDNAPanel
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.purchases.ProBilling
import com.aftab.gradelab.ui.theme.GradeLabTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@UnstableApi
@RunWith(AndroidJUnit4::class)
class CinemaDNAProPanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun compactPanelAllowsReferenceSelectionBeforeExport() {
        val activity = compose.activity
        compose.setContent {
            GradeLabTheme {
                Column(Modifier.width(276.dp)) {
                    CinemaDNAPanel(ViewModelProvider(activity)[EditorModel::class.java], enabled = true)
                }
            }
        }
        compose.onNodeWithText(activity.getString(R.string.dna_choose))
            .assertIsDisplayed().assertIsEnabled().assertHasClickAction()
        if (!ProBilling.get(activity).hasPro) {
            compose.onNodeWithText("Pro to export", substring = true).assertIsDisplayed()
        }
    }
}
