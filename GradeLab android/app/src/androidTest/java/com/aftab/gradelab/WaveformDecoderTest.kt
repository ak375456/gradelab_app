package com.aftab.gradelab

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.WaveformBucketMs
import com.aftab.gradelab.editor.readWaveform
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WaveformDecoderTest {
    @Test
    fun bundledAacWithPrimingHasAudioInItsFirstVisibleWindow() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("waveform-priming-", ".m4a", context.cacheDir)
        try {
            context.assets.open("sound_effects/essential_0001.m4a").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            val peaks = requireNotNull(readWaveform(context, Uri.fromFile(file), startMs = 0))
            assertTrue(peaks.take((120 / WaveformBucketMs).toInt()).any { it > .05f })
        } finally {
            file.delete()
        }
    }
}
