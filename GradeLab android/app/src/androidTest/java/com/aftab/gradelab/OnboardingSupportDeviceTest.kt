package com.aftab.gradelab

import android.animation.ValueAnimator
import android.content.Context
import android.os.ParcelFileDescriptor
import android.view.ViewGroup
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.content.edit
import androidx.core.view.descendants
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aftab.gradelab.feedback.FeedbackClient
import com.aftab.gradelab.feedback.FeedbackSubmission
import com.aftab.gradelab.onboarding.OnboardingCompleted
import com.aftab.gradelab.onboarding.OnboardingPreferences
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class OnboardingSupportDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test
    fun walkthroughPlaysAllThreeClipsAndCompletingKeepsItClosed() = withUnfinishedWalkthrough {
        val activity = launch()
        val steps = listOf(
            R.string.onboarding_before_title to R.string.onboarding_next,
            R.string.onboarding_after_title to R.string.onboarding_next,
            R.string.onboarding_in_app_title to R.string.onboarding_start,
        )
        for ((title, button) in steps) {
            node(title).assertIsDisplayed()
            if (!ValueAnimator.areAnimatorsEnabled()) {
                compose.onNode(hasContentDescription(context.getString(R.string.onboarding_play))).performClick()
            }
            compose.waitUntil("the page's video is decoded", 12_000) {
                compose.runOnIdle {
                    val views = (activity.window.decorView as ViewGroup).descendants.filterIsInstance<PlayerView>()
                    views.singleOrNull()?.player?.let { it.videoSize.width > 0 && it.currentPosition > 0 } == true
                }
            }
            node(button).performClick()
        }
        assertHome()
        assertTrue(context.getSharedPreferences(OnboardingPreferences, Context.MODE_PRIVATE)
            .getBoolean(OnboardingCompleted, false))
        finishActivities()
        launch()
        assertHome()
    }

    @Test
    fun skipPersistsAndFeedbackOpensFromSettings() = withUnfinishedWalkthrough {
        launch()
        node(R.string.onboarding_skip).performClick()
        assertHome()
        finishActivities()
        launch()
        assertHome()
        compose.onNode(hasContentDescription(context.getString(R.string.settings))).performClick()
        val feedback = hasText(context.getString(R.string.settings_feedback))
        compose.onNode(hasScrollAction() and hasAnyDescendant(feedback)).performScrollToNode(feedback)
        compose.onNode(feedback).performClick()
        val send = hasText(context.getString(R.string.feedback_send))
        compose.waitUntil(10_000) { compose.onAllNodes(send).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollAction() and hasAnyDescendant(send)).performScrollToNode(send)
        compose.onNode(send).assertIsDisplayed()
    }

    @Test
    fun feedbackRecoversLostResponseAndReadsDeveloperReplyUsingSameId() = runBlocking {
        val file = context.noBackupFilesDir.resolve("feedback-test-${UUID.randomUUID()}.json")
        val submission = FeedbackSubmission("issue", "camera", "A fixture report", null, byteArrayOf(1, 2, 3))
        var documentPath: String? = null
        var deleted = false
        var reply = " "
        var writes = 0
        val request: (String, JSONObject?) -> Pair<Int, String> = { url, body ->
            if (body != null) {
                writes++
                assertTrue(url.endsWith("/documents:commit"))
                val write = body.getJSONArray("writes").getJSONObject(0)
                assertFalse(write.getJSONObject("currentDocument").getBoolean("exists"))
                val transform = write.getJSONArray("updateTransforms").getJSONObject(0)
                assertEquals("REQUEST_TIME", transform.getString("setToServerValue"))
                val update = write.getJSONObject("update")
                documentPath = update.getString("name")
                assertTrue(documentPath.orEmpty().substringAfterLast('/').startsWith("report_"))
                assertEquals("AQID", update.getJSONObject("fields").getJSONObject("screenshot").getString("bytesValue"))
                throw IOException("Simulated lost response")
            }
            assertTrue(url.contains("/v1/${requireNotNull(documentPath)}?mask.fieldPaths=message"))
            if (deleted) 404 to "" else {
                val fields = JSONObject()
                    .put("message", JSONObject().put("stringValue", submission.message))
                    .put("developer", JSONObject().put("stringValue", reply))
                200 to JSONObject().put("fields", fields).toString()
            }
        }
        try {
            val client = FeedbackClient(file, request)
            assertNull(client.cachedReceipt())
            assertEquals(submission.message, client.send(submission).message)
            val reopened = FeedbackClient(file, request)
            assertNotNull(reopened.cachedReceipt())
            assertNull(reopened.checkReply()?.reply)
            reply = " Please send the camera resolution. "
            assertEquals("Please send the camera resolution.", reopened.checkReply()?.reply)
            reopened.send(submission)
            assertEquals(1, writes)
            deleted = true
            assertNull(reopened.checkReply())
            assertNull(reopened.cachedReceipt())
        } finally {
            file.delete()
        }
    }

    private fun node(label: Int) = compose.onNode(hasText(context.getString(label)))

    private fun assertHome() {
        compose.onNode(hasContentDescription(context.getString(R.string.settings))).assertIsDisplayed()
        node(R.string.onboarding_skip).assertDoesNotExist()
    }

    private fun withUnfinishedWalkthrough(test: () -> Unit) {
        val preferences = context.getSharedPreferences(OnboardingPreferences, Context.MODE_PRIVATE)
        val previous = if (preferences.contains(OnboardingCompleted)) preferences.getBoolean(OnboardingCompleted, false) else null
        finishActivities()
        preferences.edit(commit = true) { putBoolean(OnboardingCompleted, false) }
        try {
            test()
        } finally {
            finishActivities()
            preferences.edit(commit = true) {
                if (previous == null) remove(OnboardingCompleted) else putBoolean(OnboardingCompleted, previous)
            }
        }
    }

    private fun finishActivities() = instrumentation.runOnMainSync {
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().forEach { it.finish() }
    }

    private fun launch(): MainActivity {
        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("am start -W -n ${context.packageName}/${MainActivity::class.java.name}"),
        ).bufferedReader().use { it.readText() }
        return compose.runOnIdle {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().single()
        }
    }
}
