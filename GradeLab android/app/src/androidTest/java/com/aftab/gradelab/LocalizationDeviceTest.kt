package com.aftab.gradelab

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.HomeShowcase
import com.aftab.gradelab.editor.WorkspaceMode
import com.aftab.gradelab.editor.WorkspaceModeBar
import com.aftab.gradelab.ui.theme.GradeLabTheme
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LocalizationDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun homeAndWorkspaceLabelsFit() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val languages = listOf("en", "de", "es", "fi", "fr", "id-ID", "it", "ja", "ko-KR", "ms-MY", "sv", "zh-CN", "zh-TW")
        var tag by mutableStateOf("en")
        var width by mutableStateOf(320)
        compose.setContent {
            val config = Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            }
            val localized = app.createConfigurationContext(config)
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides config,
                LocalDensity provides Density(LocalDensity.current.density, if (width == 320) 1.3f else 1f),
            ) {
                GradeLabTheme {
                    Column(Modifier.requiredWidth(width.dp).verticalScroll(rememberScrollState())) {
                        WorkspaceModeBar(WorkspaceMode.Color, {}, {}, {})
                        HomeShowcase(null, false, true, {}, {}, {}, { _, _ -> })
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        for (language in languages) for (size in listOf(320, 342, 760)) {
            compose.runOnIdle { tag = language; width = size }
            val config = Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(language))
            }
            val label = app.createConfigurationContext(config).getString(R.string.home_new)
            assertTrue(language, language == "en" || label != "New Project")
            compose.onNodeWithText(label).assertExists()
            val nodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true)
            val labels = nodes.fetchSemanticsNodes()
            assertTrue("Missing labels in $language", labels.size > 8)
            compose.runOnIdle {
                for (node in labels) {
                    val results = mutableListOf<TextLayoutResult>()
                    node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                    for (layout in results) {
                        // Semantics can reconstruct a paragraph without the final measured size.
                        val clipped = layout.multiParagraph.didExceedMaxLines ||
                            layout.multiParagraph.height > node.size.height + 1 ||
                            (0 until layout.lineCount).any { line ->
                                layout.isLineEllipsized(line) ||
                                    layout.getLineRight(line) - layout.getLineLeft(line) > node.size.width + 1
                            }
                        if (clipped) problems += "$language at $size dp: ${layout.layoutInput.text}"
                    }
                }
            }
        }
        assertTrue(problems.take(10).joinToString(), problems.isEmpty())
    }
}
