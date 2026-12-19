package com.aftab.gradelab.editor

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Build
import androidx.core.graphics.createBitmap
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.heifwriter.HeifWriter
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlin.math.min
import kotlin.math.roundToInt

private const val TileSize = 1024
private const val PreviewEdge = 1440
internal class PhotoTooLarge : IOException()

internal fun photoExportPixelBudget(context: Context): Long {
    val manager = context.getSystemService(ActivityManager::class.java) ?: return 0
    val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
    // Leave half the reclaimable memory to the system. Allow two RGBA buffers
    // during decode or encode and reserve space for the tiled GL workspace.
    val available = (memory.availMem - memory.threshold) / 2 - 32L * 1024 * 1024
    return (available / 8).coerceIn(0, Int.MAX_VALUE.toLong() / 4)
}

internal data class PhotoPreview(val bitmap: Bitmap, val sourceSize: ExportDimensions, val mime: String?)

internal fun readPhotoPreview(source: EditorSource, edge: Int = PreviewEdge): PhotoPreview =
    readPhotoPreview(photoDecoderSource(source), edge)

internal fun readTimelinePhoto(resolver: ContentResolver, uri: Uri, edge: Int = 2048): Bitmap =
    readPhotoPreview(ImageDecoder.createSource(resolver, uri), edge).bitmap

private fun readPhotoPreview(source: ImageDecoder.Source, edge: Int): PhotoPreview {
    lateinit var original: ExportDimensions
    var mime: String? = null
    val bitmap = decodePhoto(source, mutable = false, onMime = { mime = it }) { size ->
        original = size
        size.limitedTo(edge)
    }
    return PhotoPreview(bitmap, original, mime)
}

private fun photoDecoderSource(source: EditorSource): ImageDecoder.Source =
    ImageDecoder.createSource(File(requireNotNull(source.uri.path)))

private fun decodePhoto(
    source: ImageDecoder.Source,
    mutable: Boolean,
    onMime: (String) -> Unit = {},
    targetSize: (ExportDimensions) -> ExportDimensions,
): Bitmap {
    val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        if (info.isAnimated) throw UnsupportedSource()
        onMime(info.mimeType)
        val size = ExportDimensions(info.size.width, info.size.height)
        val target = targetSize(size)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = mutable
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        if (target != size) decoder.setTargetSize(target.width, target.height)
    }
    if (Build.VERSION.SDK_INT >= 34 && decoded.hasGainmap()) decoded.setGainmap(null)
    if (decoded.config == Bitmap.Config.ARGB_8888) return decoded
    return try {
        decoded.copy(Bitmap.Config.ARGB_8888, mutable) ?: throw IOException("Could not decode SDR pixels")
    } finally {
        decoded.recycle()
    }
}

@SuppressLint("ViewConstructor") // Created programmatically with the current photo and grading pipeline.
@UnstableApi
internal class PhotoPreviewView(
    context: Context,
    looks: LookLibrary,
    private val source: Bitmap,
    private val feed: ScopeFeed,
    private val frame: (Boolean) -> Unit,
) : GLSurfaceView(context) {
    private data class PreviewGrade(val grade: GradeSettings, val maskMatte: Boolean, val zoom: PreviewViewport, val display: ScopeDisplay, val maskMatteId: String? = null)

    @Volatile private var grade = PreviewGrade(GradeSettings(), false, PreviewViewport(), ScopeDisplay())
    private var lastGrade: PreviewGrade? = null
    private var lastScope = false

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        holder.setFormat(PixelFormat.RGBA_8888)
        setRenderer(object : Renderer {
            private var program: GradeProgram? = null
            private var sampler: HistogramSampler? = null
            private var texture = 0
            private var width = 1
            private var height = 1
            private var reported = false

            override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                texture = 0
                program = null
                sampler = null
                reported = false
                try {
                    texture = GlUtil.createTexture(source.width, source.height, false)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, source, 0)
                    GlUtil.checkGlError()
                    program = GradeProgram(looks, cutouts = CutoutStore(context))
                    sampler = HistogramSampler(feed)
                } catch (error: Exception) {
                    android.util.Log.w("GradeLabPhoto", "Photo preview setup failed", error)
                    post { if (isAttachedToWindow) frame(false) }
                }
            }

            override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
                width = w
                height = h
            }

            override fun onDrawFrame(gl: GL10?) {
                val pipeline = program ?: return
                try {
                    GLES20.glClearColor(.129f, .129f, .129f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    val scale = min(width.toFloat() / source.width, height.toFloat() / source.height)
                    val w = (source.width * scale).roundToInt()
                    val h = (source.height * scale).roundToInt()
                    val snapshot = grade
                    val zoom = snapshot.zoom.scale
                    val zoomWidth = (w * zoom).roundToInt()
                    val zoomHeight = (h * zoom).roundToInt()
                    GLES20.glViewport((width - zoomWidth) / 2 + (snapshot.zoom.x * w).roundToInt(),
                        (height - zoomHeight) / 2 - (snapshot.zoom.y * h).roundToInt(), zoomWidth, zoomHeight)
                    if (zoom != 1f) {
                        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
                        GLES20.glScissor((width - w) / 2, (height - h) / 2, w, h)
                    }
                    try {
                        pipeline.draw(texture, snapshot.grade, source.width, source.height,
                            photo = true, flip = true, maskMatte = snapshot.maskMatte, display = snapshot.display, maskMatteId = snapshot.maskMatteId)
                    } finally {
                        if (zoom != 1f) GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                    }
                    sampler?.sample(force = true) { pipeline.draw(texture, snapshot.grade, source.width, source.height, photo = true) }
                    if (!reported) {
                        reported = true
                        post { if (isAttachedToWindow) frame(true) }
                    }
                } catch (error: Exception) {
                    android.util.Log.w("GradeLabPhoto", "Photo preview render failed", error)
                    program = null
                    post { if (isAttachedToWindow) frame(false) }
                }
            }
        })
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun show(settings: GradeSettings, scopes: Boolean, maskMatte: Boolean, zoom: PreviewViewport, assist: ScopeDisplay, maskMatteId: String? = null) {
        val display = PreviewGrade(settings, maskMatte, zoom, assist, maskMatteId)
        if (display == lastGrade && scopes == lastScope) return
        grade = display
        lastGrade = display
        lastScope = scopes
        requestRender()
    }
}

@UnstableApi
internal suspend fun renderPhoto(
    source: EditorSource,
    grade: GradeSettings,
    looks: LookLibrary,
    destination: File,
    settings: ExportSettings.Photo,
    cutouts: CutoutStore,
    progress: (Int) -> Unit,
): ExportDimensions {
    val original = File(requireNotNull(source.uri.path))
    val bitmap = decodePhoto(photoDecoderSource(source), mutable = true) { size ->
        require(settings.size.longEdge > 0 && settings.size == size.limitedTo(settings.size.longEdge))
        settings.size
    }
    val exportGrade = grade.forNoiseExport()
    val margin = if (grade.usesSpatialFilm() || grade.usesSpatialNoise()) SpatialGradeMargin else 0
    val bufferEdge = TileSize + 2 * margin
    try {
        PhotoContext(bufferEdge).use {
            GradeProgram(looks, cutouts = cutouts).use { program ->
                val width = bitmap.width
                if (grade.cutout != null) bitmap.setHasAlpha(true)
                val height = bitmap.height
                val cols = (width + TileSize - 1) / TileSize
                val rows = (height + TileSize - 1) / TileSize
                val rgba = ByteBuffer.allocateDirect(bufferEdge * bufferEdge * 4)
                val argb = IntArray(bufferEdge * bufferEdge)
                val texture = GlUtil.createTexture(minOf(bufferEdge, width), minOf(bufferEdge, height), false)
                // Keep only the original overlaps from processed tiles. This allows spatial
                // effects to sample across tile boundaries without a second full-resolution photo.
                var previousRow = IntArray(margin * width)
                var nextRow = IntArray(margin * width)
                val previousColumn = IntArray(margin * bufferEdge)
                try {
                    for (row in 0 until rows) {
                        val y = row * TileSize
                        val h = minOf(TileSize, height - y)
                        if (margin > 0 && row + 1 < rows) {
                            bitmap.getPixels(nextRow, 0, width, 0, y + h - margin, width, margin)
                        }
                        for (col in 0 until cols) {
                            currentCoroutineContext().ensureActive()
                            val x = col * TileSize
                            val w = minOf(TileSize, width - x)
                            val left = maxOf(x - margin, 0)
                            val top = maxOf(y - margin, 0)
                            val sampleW = minOf(x + w + margin, width) - left
                            val sampleH = minOf(y + h + margin, height) - top
                            val trimLeft = x - left
                            val trimTop = y - top
                            bitmap.getPixels(argb, 0, sampleW, left, top, sampleW, sampleH)
                            for (dy in 0 until trimTop) {
                                val start = dy * width + left
                                previousRow.copyInto(argb, dy * sampleW, start, start + sampleW)
                            }
                            if (trimLeft > 0) {
                                for (dy in 0 until sampleH) {
                                    val start = dy * margin
                                    previousColumn.copyInto(argb, dy * sampleW, start, start + trimLeft)
                                }
                            }
                            if (margin > 0 && col + 1 < cols) {
                                for (dy in 0 until sampleH) {
                                    val start = dy * sampleW + trimLeft + w - margin
                                    argb.copyInto(previousColumn, dy * margin, start, start + margin)
                                }
                            }
                            rgba.clear()
                            for (i in 0 until sampleW * sampleH) {
                                val pixel = argb[i]
                                rgba.put((pixel shr 16).toByte())
                                rgba.put((pixel shr 8).toByte())
                                rgba.put(pixel.toByte())
                                rgba.put(0xff.toByte())
                            }
                            rgba.rewind()
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                            GLES20.glTexImage2D(
                                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, sampleW, sampleH,
                                0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rgba,
                            )
                            GLES20.glViewport(0, 0, sampleW, sampleH)
                            // Readback starts at the same row that was uploaded first. Display
                            // rendering flips that row for the Android window instead.
                            program.draw(texture, exportGrade, sampleW, sampleH, photo = true,
                                maskFrame = MaskFrame.tile(left, top, sampleW, sampleH, width, height))
                            rgba.rewind()
                            GLES20.glReadPixels(trimLeft, trimTop, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rgba)
                            GlUtil.checkGlError()
                            for (i in 0 until w * h) {
                                val r = rgba.get(i * 4).toInt() and 255
                                val g = rgba.get(i * 4 + 1).toInt() and 255
                                val b = rgba.get(i * 4 + 2).toInt() and 255
                                val originalAlpha = argb[(trimTop + i / w) * sampleW + trimLeft + i % w] ushr 24
                                val alpha = (originalAlpha * (rgba.get(i * 4 + 3).toInt() and 255) + 127) / 255
                                argb[i] = compositePhotoPixel(r, g, b, alpha,
                                    if (settings.type == ExportFileType.Png) null else settings.background)
                            }
                            bitmap.setPixels(argb, 0, w, x, y, w, h)
                            progress((row * cols + col + 1) * 95 / (rows * cols))
                        }
                        val swap = previousRow
                        previousRow = nextRow
                        nextRow = swap
                    }
                } finally {
                    GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
                }
            }
        }
        currentCoroutineContext().ensureActive()
        val metadata = photoCaptureMetadata(original)
        val quality = settings.quality.coerceIn(ExportSettings.Photo.QualityRange)
        when (settings.type) {
            ExportFileType.Heic -> runInterruptible {
                HeifWriter.Builder(destination.absolutePath, bitmap.width, bitmap.height,
                    HeifWriter.INPUT_MODE_BITMAP).setQuality(quality).setGridEnabled(true).build().use { writer ->
                    val exif = heicPhotoExif(destination.parentFile ?: error("Photo export directory is unavailable"),
                        metadata, settings.size)
                    writer.start()
                    if (exif != null) writer.addExifData(0, exif, 0, exif.size)
                    writer.addBitmap(bitmap)
                    writer.stop(90_000)
                }
            }
            ExportFileType.Png, ExportFileType.Jpeg -> {
                destination.outputStream().buffered().use { out ->
                    val format = if (settings.type == ExportFileType.Png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    if (!bitmap.compress(format, quality, out)) throw IOException("Image compression failed")
                }
                currentCoroutineContext().ensureActive()
                writePhotoExif(destination, metadata, settings.size)
            }
            else -> error("Invalid still image output")
        }
        return ExportDimensions(bitmap.width, bitmap.height)
    } finally {
        bitmap.recycle()
    }
}


internal class PhotoContext(edge: Int) : AutoCloseable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var initialized = false

    init {
        check(display != EGL14.EGL_NO_DISPLAY)
        try {
            check(EGL14.eglInitialize(display, null, 0, null, 0))
            initialized = true
            val config = arrayOfNulls<android.opengl.EGLConfig>(1)
            val count = IntArray(1)
            val attributes = intArrayOf(
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE,
            )
            check(EGL14.eglChooseConfig(display, attributes, 0, config, 0, 1, count, 0) && count[0] > 0)
            surface = EGL14.eglCreatePbufferSurface(
                display, config[0], intArrayOf(EGL14.EGL_WIDTH, edge, EGL14.EGL_HEIGHT, edge, EGL14.EGL_NONE), 0,
            )
            check(surface != EGL14.EGL_NO_SURFACE)
            context = EGL14.eglCreateContext(
                display, config[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
            )
            check(context != EGL14.EGL_NO_CONTEXT)
            check(EGL14.eglMakeCurrent(display, surface, surface, context))
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    override fun close() {
        if (!initialized) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        EGL14.eglTerminate(display)
        EGL14.eglReleaseThread()
    }
}

/** Runs the editor's grading pass on an unscaled, already-decoded comparison frame. */
@UnstableApi
internal fun gradedComparisonFrame(
    bitmap: Bitmap, grade: GradeSettings, looks: LookLibrary, photo: Boolean, depth: DepthFrame? = null,
): Bitmap {
    val width = bitmap.width
    val height = bitmap.height
    val pixels = ByteBuffer.allocateDirect(width * height * 4)
    PhotoContext(maxOf(width, height)).use {
        GradeProgram(looks).use { program ->
            val texture = GlUtil.createTexture(width, height, false)
            try {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
                GLES20.glViewport(0, 0, width, height)
                program.draw(texture, grade, width, height, photo = photo, depth = depth)
                GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
                GlUtil.checkGlError()
            } finally {
                GlUtil.deleteTexture(texture)
            }
        }
    }
    return createBitmap(width, height).also {
        pixels.rewind()
        it.copyPixelsFromBuffer(pixels)
    }
}
