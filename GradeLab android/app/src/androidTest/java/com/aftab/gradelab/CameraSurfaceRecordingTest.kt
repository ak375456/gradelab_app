package com.aftab.gradelab

import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.camera.CameraCodec
import com.aftab.gradelab.camera.CameraError
import com.aftab.gradelab.camera.CameraProfile
import com.aftab.gradelab.camera.CameraQuality
import com.aftab.gradelab.camera.CameraRecording
import com.aftab.gradelab.camera.CameraVideoFormat
import com.aftab.gradelab.editor.VideoColor
import com.aftab.gradelab.editor.matchesHdrExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class CameraSurfaceRecordingTest {
    @Test
    fun encodesAndFinishesAnOriginalSurfaceRecording() {
        checkSurfaceRecording(CameraVideoFormat(640, 480, 30, CameraCodec.Avc))
    }

    @Test
    fun supportedEncoderWritesAnHlgHevcTrack() {
        val format = CameraVideoFormat(640, 480, 30, CameraCodec.Hevc, CameraProfile.Hlg)
        assumeNotNull(MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format.encoderFormat(CameraQuality.High)))
        checkSurfaceRecording(format)
    }

    private fun checkSurfaceRecording(format: CameraVideoFormat) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("camera-surface-", ".mp4", context.cacheDir)
        val failure = AtomicReference<CameraError>()
        val recorder = CameraRecording(file, format, CameraQuality.High, 90, withAudio = false,
            byteLimit = 20_000_000, meter = {}, interrupted = failure::set)
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        var gl = EGL14.EGL_NO_CONTEXT
        var window = EGL14.EGL_NO_SURFACE
        var saved = false
        try {
            val major = IntArray(1)
            val minor = IntArray(1)
            check(EGL14.eglInitialize(display, major, 0, minor, 0))
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val count = IntArray(1)
            val attributes = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, 0x3142, EGL14.EGL_TRUE, EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] == 1)
            gl = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            window = EGL14.eglCreateWindowSurface(display, configs[0], recorder.surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, window, window, gl))
            recorder.start()
            val origin = SystemClock.elapsedRealtimeNanos()
            repeat(18) { frame ->
                GLES20.glClearColor(frame / 18f, .25f, .4f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                check(EGLExt.eglPresentationTimeANDROID(display, window, origin + frame * 33_333_333L))
                check(EGL14.eglSwapBuffers(display, window))
            }
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
            if (gl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, gl)
            EGL14.eglTerminate(display)
            saved = recorder.stop()
            if (!saved) file.delete()
        }
        try {
            assertNull(failure.get())
            assertTrue("The recorder should finalize a playable MP4", saved)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.path)
                assertEquals(1, extractor.trackCount)
                val track = extractor.getTrackFormat(0)
                assertEquals(format.codec.mime, track.getString(MediaFormat.KEY_MIME))
                assertEquals(90, track.getInteger(MediaFormat.KEY_ROTATION))
                assertEquals(format.width, track.getInteger(MediaFormat.KEY_WIDTH))
                assertTrue(track.getLong(MediaFormat.KEY_DURATION) >= 500_000)
            } finally {
                extractor.release()
            }
            if (format.profile == CameraProfile.Hlg) assertTrue(matchesHdrExport(file, VideoColor.Hlg))
        } finally {
            file.delete()
        }
    }
}
