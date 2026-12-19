package com.aftab.gradelab

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.EditorBody
import com.aftab.gradelab.editor.LocalPhoneLandscape
import com.aftab.gradelab.editor.PhoneViewerDp
import com.aftab.gradelab.editor.TabletWorkspace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TabletWorkspaceTest {
    @get:Rule val compose = createComposeRule()
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = target.getSharedPreferences("tablet_workspace_test", Context.MODE_PRIVATE)
    private val isolated = object : ContextWrapper(target) {
        override fun getSharedPreferences(name: String, mode: Int) =
            if (name == "tablet_workspace") prefs else super.getSharedPreferences(name, mode)
    }

    @After fun clearSizes() { prefs.edit().clear().apply() }

    // Fit a tablet viewport on any test device without changing system display settings.
    private fun show(width: Int, height: Int, video: Boolean, timeline: Boolean = false) {
        compose.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val density = minOf(constraints.maxWidth.toFloat() / width, constraints.maxHeight.toFloat() / height)
                val config = Configuration(LocalConfiguration.current).apply {
                    screenWidthDp = width
                    screenHeightDp = height
                    orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
                }
                CompositionLocalProvider(LocalContext provides isolated, LocalDensity provides Density(density),
                    LocalConfiguration provides config) {
                    val footer: @Composable () -> Unit = {
                        Spacer(Modifier.fillMaxWidth().height(56.dp).testTag("footer"))
                    }
                    EditorBody(Modifier.size(width.dp, height.dp), footer) { layout ->
                        TabletWorkspace(requireNotNull(layout), maxWidth, maxHeight, video,
                            showTimelineForTool = timeline, rowsHeight = 82f, scopes = true,
                            preview = {
                                Spacer(it.testTag("viewer"))
                                Spacer(Modifier.height(if (LocalPhoneLandscape.current) PhoneViewerDp.dp else 48.dp))
                            },
                            transport = { Spacer(Modifier.height(48.dp).testTag("transport")) },
                            timeline = { Spacer(Modifier.fillMaxWidth().height(it + 85.dp).testTag("tracks")) },
                            scope = { Spacer(Modifier.fillMaxSize().testTag("scope")) },
                            inspector = { modifier, _ -> Spacer(modifier.testTag("tools")) },
                            footer = footer)
                    }
                }
            }
        }
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    @Test fun phoneLandscapeKeepsTimelineUnderPreviewAndTabsUnderTools() {
        show(798, 309, video = true, timeline = true)
        assertTrue(bounds("viewer").bottom < bounds("transport").top)
        assertTrue(bounds("transport").bottom <= bounds("tracks").top)
        assertEquals(bounds("viewer").width, bounds("tracks").width, 1f)
        assertTrue(bounds("tracks").right < bounds("footer").left)
        assertEquals(bounds("tools").width, bounds("footer").width, 1f)
        assertEquals(bounds("tracks").bottom, bounds("footer").bottom, 1f)
        compose.onNodeWithTag("scope").assertDoesNotExist()
    }

    @Test fun phoneLandscapeColorReclaimsTimelineHeight() {
        show(798, 309, video = true)
        compose.onNodeWithTag("tracks").assertDoesNotExist()
        assertTrue(bounds("viewer").height > bounds("tools").height * .75f)
        assertTrue(bounds("viewer").right < bounds("tools").left)
        assertEquals(bounds("transport").bottom, bounds("footer").bottom, 1f)
    }

    @Test fun landscapeVideoKeepsPlaybackAndTracksBesideResizableTools() {
        show(1280, 760, video = true)
        assertTrue(bounds("viewer").bottom <= bounds("scope").top)
        assertTrue(bounds("scope").bottom <= bounds("transport").top)
        assertTrue(bounds("transport").bottom <= bounds("tracks").top)
        assertTrue(!bounds("tracks").overlaps(bounds("tools")))
        assertTrue(bounds("tools").bottom <= bounds("footer").top)
        val initial = bounds("viewer").width
        val divider = compose.onNodeWithContentDescription(target.getString(R.string.workspace_resize_tools))
        divider.performSemanticsAction(SemanticsActions.SetProgress) { it(500f) }
        assertTrue(bounds("viewer").width < initial)
        divider.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(initial, bounds("viewer").width, 1f)
    }

    @Test fun portraitPhotoStacksScopeAndToolsWithoutPlaybackControls() {
        show(800, 1180, video = false)
        assertTrue(bounds("viewer").bottom < bounds("scope").top)
        assertTrue(bounds("scope").bottom < bounds("tools").top)
        assertTrue(bounds("tools").bottom <= bounds("footer").top)
        assertEquals(bounds("viewer").width, bounds("tools").width, 1f)
        compose.onNodeWithTag("tracks").assertDoesNotExist()
        compose.onNodeWithTag("transport").assertDoesNotExist()
    }
}
