package com.aftab.gradelab.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.GradeLabHdrPipeline
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Shared by the player and exporter, with the creative look applied before the grade. */
@UnstableApi
internal class GradeEffect(
    private val looks: LookLibrary,
    clip: VideoClip,
    private val timelineStartMs: Long,
    compare: Boolean = false,
    maskMatte: Boolean = false,
    private val relight: RelightStore? = null,
    maskMatteId: String? = null,
    private val stabilizationBefore: () -> Boolean = { false },
    private val cutouts: CutoutStore? = null,
    private val centeredNoise: Boolean = false,
    private val pausedPlayhead: (() -> Long?)? = null,
) : GlEffect, GradeLabHdrPipeline.LogSource {
    private data class Settings(val clip: VideoClip, val compare: Boolean, val maskMatte: Boolean, val maskMatteId: String?)

    @Volatile
    private var settings = Settings(clip, compare, maskMatte, maskMatteId)

    @Volatile var showCutoutMatte = false
    var sceneCamera: ((Long) -> SceneCamera)? = null

    var sourceLog: AppleLogProfile? = null
    var sourceLogRange: Boolean? = null

    override fun hasAppleLog() = sourceLog != null

    override fun appleLogFullRange(): Boolean? = sourceLogRange

    fun update(clip: VideoClip, compare: Boolean, maskMatte: Boolean, maskMatteId: String? = null) {
        settings = Settings(clip, compare, maskMatte, maskMatteId)
    }

    fun framing(presentationTimeUs: Long): ClipFraming {
        val clip = settings.clip
        val framing = clip.framingAt(clipLocalTime(presentationTimeUs, timelineStartMs, clip.durationMs))
        if (clip.cameraDepth == CameraDepth.Screen) return framing
        val camera = sceneCamera?.invoke(presentationTimeUs / 1_000L)?.project(clip.cameraDepth) ?: return framing
        return framing.copy(camera = camera, opacity = framing.opacity * camera.opacity)
    }

    fun cameraAperture(presentationTimeUs: Long): LayerMask? {
        val depth = settings.clip.cameraDepth
        return if (depth == CameraDepth.Screen) null else
            sceneCamera?.invoke(presentationTimeUs / 1_000L)?.project(depth)?.aperture()
    }

    fun reframe(presentationTimeUs: Long): ClipReframe? {
        val clip = settings.clip
        return clip.reframeAt(clipLocalTime(presentationTimeUs, timelineStartMs, clip.durationMs))
    }

    fun stabilization(presentationTimeUs: Long): CameraCorrection? {
        val clip = settings.clip
        val effect = clip.stabilization ?: return null
        if (!effect.enabled || !effect.covers(clip) || stabilizationBefore()) return null
        val local = clipLocalTime(presentationTimeUs, timelineStartMs, clip.durationMs)
        return effect.at(clip.sourceTimeAt(local))
    }

    fun layerMask(presentationTimeUs: Long): LayerMask? {
        val clip = settings.clip
        return clip.layerMaskAt(clipLocalTime(presentationTimeUs, timelineStartMs, clip.durationMs))
    }

    private fun frameAt(presentationTimeUs: Long): FrameGrade {
        val current = settings
        if (current.compare) return FrameGrade(GradeSettings(), false)
        val clip = current.clip
        val localMs = clipLocalTime(presentationTimeUs, timelineStartMs, clip.durationMs)
        val sourceMs = clip.sourceTimeAt(localMs)
        val grade = clip.gradeAt(localMs).withCutoutMatte(showCutoutMatte)
        val mask = grade.localMask?.resolvedAt(sourceMs)
        val layers = if (grade.masks.any { it.mask.motion.points.isNotEmpty() }) grade.masks.map {
            it.copy(mask = it.mask.resolvedAt(sourceMs))
        } else grade.masks
        val identifier = grade.relight.analysis
        val depth = if (identifier != null && grade.relight.isLightingActive) {
            relight?.frame(identifier, clip.freezeSourceMs ?: sourceMs)
        } else null
        val resolved = if (grade.localMask === mask && grade.masks === layers) grade else grade.copy(localMask = mask, masks = layers)
        // A decoder may seek past a fractional frame boundary. Keep the paused
        // matte on the same source clock as the brush and its clear-frame action.
        val paused = if (resolved.cutout?.strokes.isNullOrEmpty()) null else pausedPlayhead?.invoke()
        val matteTime = paused?.minus(timelineStartMs)?.takeIf { it in 0 until clip.durationMs }
            ?.let(clip::sourceTimeAt) ?: sourceMs
        return FrameGrade(resolved, current.maskMatte, depth, current.maskMatteId, matteTime)
    }

    fun matteVisible(): Boolean {
        val current = settings
        return current.maskMatte && !current.compare && current.clip.grade.maskAt(current.maskMatteId) != null
    }

    fun stillGrader() = StillGradeRenderer(looks, cutouts)

    fun drawStill(renderer: StillGradeRenderer, texture: Int, width: Int, height: Int, timeUs: Long) {
        val frame = frameAt(timeUs)
        val grade = if (frame.maskMatte) frame.grade else frame.grade.withTemporalNoiseFallback()
        renderer.draw(texture, grade, width, height, frame.maskMatte, frame.depth, frame.maskMatteId, frame.sourceMs, sourceLog)
    }

    // Reuse the GPU pipeline, but read the live grade and keyframe clock of
    // the clip at this presentation time, including after backwards seeks.
    fun continuousPreview(gradeAt: (Long) -> GradeEffect): GlEffect = object : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
            val renderer = GradeFrameRenderer(looks, { time -> gradeAt(time).frameAt(time) }, useHdr, cutouts, sourceLog)
            return GradeShader(useHdr, renderer)
        }
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val renderer = GradeFrameRenderer(looks, ::frameAt, useHdr, cutouts, sourceLog)
        return if (centeredNoise) BufferedNoiseShader(useHdr, renderer::lookAhead, renderer::drawCentered,
            renderer::reset, renderer::close) else GradeShader(useHdr, renderer)
    }
}

private data class FrameGrade(
    val grade: GradeSettings, val maskMatte: Boolean, val depth: DepthFrame? = null, val maskMatteId: String? = null,
    val sourceMs: Long = 0,
)

@UnstableApi
private class GradeShader(
    hdr: Boolean, private val renderer: GradeFrameRenderer,
) : BaseGlShaderProgram(hdr, 1) {
    private var size = Size(1, 1)

    override fun configure(inputWidth: Int, inputHeight: Int): Size =
        Size(inputWidth, inputHeight).also { size = it }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) =
        renderer.draw(inputTexId, size.width, size.height, presentationTimeUs)

    override fun flush() {
        renderer.reset()
        super.flush()
    }

    override fun release() {
        try {
            super.release()
        } finally {
            renderer.close()
        }
    }
}

@UnstableApi
private class GradeFrameRenderer(
    looks: LookLibrary, private val settings: (Long) -> FrameGrade, private val hdr: Boolean, cutouts: CutoutStore?,
    private val sourceLog: AppleLogProfile?,
) : AutoCloseable {
    private val pipeline = SourceGradeRenderer(looks, hdr, cutouts, sourceLog != null)
    private var temporal: TemporalNoise? = null

    fun lookAhead(timeUs: Long): Int {
        val frame = settings(timeUs)
        return if (!frame.maskMatte && frame.grade.usesTemporalNoise()) frame.grade.noiseLookAhead() else 0
    }

    fun drawCentered(texture: Int, width: Int, height: Int, timeUs: Long, future: List<NoiseInputFrame>) =
        draw(texture, width, height, timeUs, centered = true, future = future)

    fun draw(
        inputTexId: Int, width: Int, height: Int, presentationTimeUs: Long,
        centered: Boolean = false, future: List<NoiseInputFrame> = emptyList(),
    ) {
        try {
            val frame = settings(presentationTimeUs)
            val temporalEnabled = !frame.maskMatte && frame.grade.usesTemporalNoise()
            val input = if (temporalEnabled) {
                val pass = temporal ?: TemporalNoise(hdr).also { temporal = it }
                pass.draw(inputTexId, width, height, presentationTimeUs, frame.grade, centered, future)
            } else {
                temporal?.reset()
                inputTexId
            }
            val grade = if (temporalEnabled && input == inputTexId) frame.grade.withTemporalNoiseFallback() else frame.grade
            pipeline.draw(input, grade, width, height,
                maskMatte = frame.maskMatte, depth = frame.depth, maskMatteId = frame.maskMatteId, sourceMs = frame.sourceMs,
                log = sourceLog)
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }

    fun reset() { temporal?.reset() }

    override fun close() {
        try {
            temporal?.close()
        } finally {
            pipeline.close()
        }
    }
}

@UnstableApi
internal class StillGradeRenderer(looks: LookLibrary, cutouts: CutoutStore?) : AutoCloseable {
    private val renderer = SourceGradeRenderer(looks, false, cutouts, true)

    fun draw(
        texture: Int, grade: GradeSettings, width: Int, height: Int, maskMatte: Boolean,
        depth: DepthFrame?, maskMatteId: String?, sourceMs: Long, log: AppleLogProfile?,
    ) = renderer.draw(texture, grade, width, height, maskMatte, depth, maskMatteId, sourceMs,
        log, flip = true, sourceTopLeft = true)

    override fun close() = renderer.close()
}

@UnstableApi
private class SourceGradeRenderer(
    looks: LookLibrary, hdr: Boolean, cutouts: CutoutStore?, allowLog: Boolean,
) : AutoCloseable {
    private val normal = lazy { GradeProgram(looks, hdr, cutouts) }
    private val scene = lazy { GradeProgram(looks, true, cutouts) }
    private val transform = if (allowLog) lazy { AppleLogTransform(looks, hdr) } else null

    fun draw(
        texture: Int, grade: GradeSettings, width: Int, height: Int, maskMatte: Boolean,
        depth: DepthFrame?, maskMatteId: String?, sourceMs: Long, log: AppleLogProfile?,
        flip: Boolean = false, sourceTopLeft: Boolean = false,
    ) {
        if (log != null) {
            requireNotNull(transform).value.draw(texture, width, height, log, maskMatte) { input ->
                scene.value.draw(input, grade, width, height, flip = flip, maskMatte = maskMatte,
                    depth = depth, maskMatteId = maskMatteId, sourceMs = sourceMs, sourceTopLeft = sourceTopLeft)
            }
        } else normal.value.draw(texture, grade, width, height, flip = flip, maskMatte = maskMatte,
            depth = depth, maskMatteId = maskMatteId, sourceMs = sourceMs, sourceTopLeft = sourceTopLeft)
    }

    override fun close() {
        try {
            transform?.takeIf { it.isInitialized() }?.value?.close()
        } finally {
            try {
                if (scene.isInitialized()) scene.value.close()
            } finally {
                if (normal.isInitialized()) normal.value.close()
            }
        }
    }
}

@UnstableApi
internal class GradeProgram(
    private val looks: LookLibrary, private val hdr: Boolean = false, private val cutouts: CutoutStore? = null,
    private val cubeEdge: Int = 0,
) : AutoCloseable {
    private var cutoutTexture = 0
    private var cutoutFrameKey: Pair<String, Int>? = null
    private var cutoutPath: LocalMask? = null
    private var cutoutPixels: java.nio.IntBuffer? = null
    private var cutoutWidth = 0
    private var cutoutHeight = 0
    private var cutoutPaintTexture = 0
    private var cutoutPaint: List<CutoutStroke> = emptyList()
    private val cutoutPaintPixels by lazy { ByteBuffer.allocateDirect(CutoutPaintEdge * CutoutPaintEdge * 4) }

    private var curveTexture = 0
    private var polygonTexture = 0
    private val polygons = MaskDistanceTexture()
    private var maskTargets: MaskPassTargets? = null
    private var warpTexture = 0
    private val relightAtlas = RelightAtlas()
    private var currentWarps = emptyList<WarpPoint>()
    private val warpPixels by lazy { ByteBuffer.allocateDirect(WarpTextureWidth * WarpTextureHeight * 4) }
    private var filmPass: FilmPass? = null
    private var lookTexture = 0
    private var configuredLook: LookSelection = Look.None
    private var configuredGrade: GradeSettings? = null
    private var configuredMaskFrame: MaskFrame? = null
    private val curveTextures = LinkedHashMap<Map<CurveChannel, ToneCurve>, Int>(12, .75f, true)
    private val curvePixels = ByteBuffer.allocateDirect(CurveSamples * CurveChannel.entries.size * 4)
    private val program = try {
        GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute(
                "aPosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
        }
    } catch (error: GlUtil.GlException) {
        throw VideoFrameProcessingException(error)
    }

    fun draw(
        inputTexId: Int,
        inputGrade: GradeSettings,
        width: Int,
        height: Int,
        photo: Boolean = false,
        flip: Boolean = false,
        maskFrame: MaskFrame = MaskFrame.Full,
        maskMatte: Boolean = false,
        display: ScopeDisplay = ScopeDisplay(),
        depth: DepthFrame? = null,
        maskMatteId: String? = null,
        sourceMs: Long = 0,
        sourceTopLeft: Boolean = photo,
    ) {
        val grade = inputGrade.resolvingFilm()
        if (grade.cutout?.showMatte == true) {
            drawGrade(inputTexId, GradeSettings(cutout = grade.cutout), width, height, photo, flip, maskFrame,
                false, null, sourceMs = sourceMs, sourceTopLeft = sourceTopLeft)
            return
        }
        val matte = if (maskMatte) grade.maskAt(maskMatteId) else null
        val selectedLayer = if (matte == null || maskMatteId == null) -1 else grade.masks.indexOfFirst { it.id == maskMatteId }
        val selectedQualifier = grade.masks.getOrNull(selectedLayer)?.qualifier
        if (matte != null && selectedQualifier == null) {
            drawGrade(inputTexId, GradeSettings(localMask = matte), width, height, photo, flip, maskFrame, true, null, sourceTopLeft = sourceTopLeft)
            return
        }
        if (depth != null) relightAtlas.prepare(depth, grade) { layer ->
            drawGrade(inputTexId, GradeSettings(localMask = layer.mask), width, height, photo, false, maskFrame,
                true, null, qualifier = layer.qualifier, sourceTopLeft = sourceTopLeft, lightMask = true)
        }
        val layers = if (selectedLayer >= 0) grade.masks.take(selectedLayer).filter { it.visible }
            else grade.masks.filter { it.visible }
        val base = if (grade.masks.isEmpty()) grade else grade.copy(masks = emptyList())
        val previewCutout = photo && flip && base.cutout != null && matte == null
        val render: (Boolean) -> Unit = { finalFlip ->
            if (layers.isEmpty() && matte == null) {
                drawGrade(inputTexId, base, width, height, photo, finalFlip, maskFrame, false, depth, sourceMs = sourceMs, sourceTopLeft = sourceTopLeft)
            } else {
                val targets = maskTargets ?: MaskPassTargets(hdr).also { maskTargets = it }
                val steps = layers.size + if (matte == null) 0 else 1
                targets.prepare(width, height, if (steps == 1) 1 else 2)
                targets.use(0) {
                    drawGrade(inputTexId, base, width, height, photo, false, maskFrame, false, depth, sourceMs = sourceMs, sourceTopLeft = sourceTopLeft)
                }
                layers.forEachIndexed { index, layer ->
                    val local = GradeSettings(adjustments = layer.mask.adjustments, advanced = layer.advanced, localMask = layer.mask)
                    val input = targets.texture(index % 2)
                    if (index == steps - 1) {
                        drawGrade(input, local, width, height, photo, finalFlip, maskFrame, false, null, true, layer.qualifier, sourceTopLeft = sourceTopLeft)
                    } else targets.use((index + 1) % 2) {
                        drawGrade(input, local, width, height, photo, false, maskFrame, false, null, true, layer.qualifier, sourceTopLeft = sourceTopLeft)
                    }
                }
                if (matte != null) drawGrade(targets.texture(layers.size % 2), GradeSettings(localMask = matte),
                    width, height, photo, finalFlip, maskFrame, true, null, qualifier = selectedQualifier, sourceTopLeft = sourceTopLeft)
            }
        }
        if (matte == null && (grade.usesSpatialFilm() || display.assist != ViewerAssist.Off || previewCutout)) {
            val pass = filmPass ?: FilmPass(hdr).also { filmPass = it }
            pass.draw(width, height, grade, photo, flip, maskFrame, display, previewCutout) { render(false) }
        } else {
            render(flip)
        }
    }

    private fun drawGrade(
        inputTexId: Int, grade: GradeSettings, width: Int, height: Int,
        photo: Boolean, flip: Boolean, maskFrame: MaskFrame, maskMatte: Boolean, depth: DepthFrame?,
        maskedGrade: Boolean = false, qualifier: MaskQualifier? = null, sourceMs: Long = 0, sourceTopLeft: Boolean = photo,
        lightMask: Boolean = false,
    ) {
        program.use()
        if (configuredGrade != grade) {
            configureGrade(grade)
            configuredGrade = grade
        }
        program.setSamplerTexIdUniform("uTexture", inputTexId, 0)
        program.setSamplerTexIdUniform("uLook", if (lookTexture != 0) lookTexture else inputTexId, 1)
        program.setSamplerTexIdUniform("uCurves", if (curveTexture != 0) curveTexture else inputTexId, 2)
        program.setSamplerTexIdUniform("uWarp", if (warpTexture != 0) warpTexture else inputTexId, 3)
        if (depth != null) {
            program.setFloatsUniform("uDepthMap", relightAtlas.depthMap)
            program.setFloatsUniform("uMaskTile", relightAtlas.maskTile)
            grade.relight.lights.take(MaxSceneLights).forEachIndexed { index, light ->
                program.setFloatsUniform("uMaterial$index", floatArrayOf(light.shadowResponse, light.specular,
                    light.roughness, relightAtlas.slot(light.maskId)))
            }
        }
        program.setFloatUniform("uHasDepth", if (depth != null) 1f else 0f)
        program.setSamplerTexIdUniform("uDepth", if (depth != null) relightAtlas.texture else inputTexId, 4)
        program.setSamplerTexIdUniform("uPolygon", if (polygonTexture != 0) polygonTexture else inputTexId, 5)
        bindCutout(grade.cutout, sourceMs, inputTexId)
        program.setFloatUniform("uMaskedGrade", if (maskedGrade) 1f else 0f)
        program.setFloatsUniform("uQualifier", if (qualifier == null) floatArrayOf(0f, -1f, 0f, 0f)
            else floatArrayOf(qualifier.hue, qualifier.width, qualifier.saturation, qualifier.luma))
        program.setFloatsUniform("uQualifierFade", if (qualifier == null) FloatArray(4)
            else floatArrayOf(qualifier.lumaWidth, qualifier.softness, qualifier.saturationMax,
                if (qualifier.inverted) 1f else 0f))
        program.setFloatsUniform("uTexel", floatArrayOf(1f / width, 1f / height))
        if (configuredMaskFrame != maskFrame) {
            program.setFloatsUniform("uMaskFrame", maskFrame.uniform())
            configuredMaskFrame = maskFrame
        }
        program.setFloatUniform("uShowMask", if (lightMask) 2f else if (maskMatte && grade.localMask != null) 1f else 0f)
        program.setFloatUniform("uCubeEdge", cubeEdge.toFloat())
        program.setFloatUniform("uHdr", if (hdr) 1f else 0f)
        program.setFloatUniform("uSourceTopLeft", if (sourceTopLeft) 1f else 0f)
        program.setFloatUniform("uPhoto", if (photo) 1f else 0f)
        program.setFloatUniform("uFlip", if (flip) 1f else 0f)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun bindCutout(cutout: BackgroundRemoval?, time: Long, source: Int) {
        val path = cutout?.outlineAt(time)?.takeIf { cutout.mode == CutoutMode.Lasso && it.vertices.size >= 3 }
        val polygon = path?.copy(motion = MaskMotion())
        val frame = cutout?.analysis?.takeIf { cutout.mode == CutoutMode.People }?.let { cutouts?.frame(it, time) }
        val key = frame?.let { it.id to it.index }
        if ((key != null && key != cutoutFrameKey) || (polygon != null && polygon != cutoutPath)) {
            val width = frame?.width ?: CutoutEdge
            val height = frame?.height ?: CutoutEdge
            if (cutoutTexture == 0 || cutoutWidth != width || cutoutHeight != height) {
                if (cutoutTexture != 0) GlUtil.deleteTexture(cutoutTexture)
                cutoutTexture = GlUtil.createTexture(width, height, false)
                cutoutWidth = width
                cutoutHeight = height
                cutoutPixels = ByteBuffer.allocateDirect(width * height * 4).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer()
            }
            val vertices = polygon?.let { mask ->
                mask.vertices.map { mask.sourceAt(MaskUv((it.x - .5f) * mask.scaledWidth, (it.y - .5f) * mask.scaledHeight)) }
            }
            val pixels = requireNotNull(cutoutPixels)
            pixels.clear()
            for (y in 0 until height) for (x in 0 until width) {
                val coverage = frame?.coverage?.get(y * width + x)
                    ?: ((.5f - polygonDistance(requireNotNull(vertices), (x + .5f) / CutoutEdge,
                        (y + .5f) / CutoutEdge) * 5f).coerceIn(0f, 1f) * 255).roundToInt().toByte()
                pixels.put(0xff000000.toInt() or (coverage.toInt() and 255))
            }
            pixels.rewind()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, cutoutTexture)
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, width, height,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
            cutoutFrameKey = key
            cutoutPath = polygon
        }
        val mode = when {
            cutout?.mode == CutoutMode.Chroma -> 1f
            frame != null -> 2f
            path != null -> 3f
            else -> 0f
        }
        val sample = path?.motion?.sampleAt(time)
        val offset = sample?.offset ?: MaskUv(0f, 0f)
        program.setFloatsUniform("uCutoutTransform", floatArrayOf(path?.center?.x ?: 0f, path?.center?.y ?: 0f,
            sample?.scale?.x ?: 1f, sample?.scale?.y ?: 1f))
        program.setSamplerTexIdUniform("uCutoutMap", cutoutTexture.takeIf { it != 0 } ?: source, 6)
        val rgb = cutout?.keyRgb
        fun keyChannel(shift: Int) = if (rgb == null) -1f else ((rgb ushr shift) and 255) / 255f
        program.setFloatsUniform("uKeyRgb", floatArrayOf(keyChannel(16), keyChannel(8), keyChannel(0)))
        program.setFloatsUniform("uCutout", floatArrayOf(mode, cutout?.hue ?: 0f,
            cutout?.tolerance ?: 0f, cutout?.feather ?: 0f))
        program.setFloatsUniform("uCutoutOptions", floatArrayOf(
            if (cutout?.inverted == true && mode > 0f) 1f else 0f, cutout?.smoothness ?: 0f,
            if (mode == 1f) cutout?.spill ?: 0f else 0f, if (cutout?.showMatte == true) 1f else 0f))
        program.setFloatsUniform("uCutoutOffset", floatArrayOf(offset.x, offset.y, cutout?.refine ?: 0f))
        val strokes = cutout?.strokes.orEmpty().filter { it.appliesAt(time) }
        if (strokes.isNotEmpty() && strokes != cutoutPaint) {
            if (cutoutPaintTexture == 0) cutoutPaintTexture = GlUtil.createTexture(CutoutPaintEdge, CutoutPaintEdge, false)
            rasterizeCutoutStrokes(strokes, cutoutPaintPixels)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, cutoutPaintTexture)
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, CutoutPaintEdge, CutoutPaintEdge,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, cutoutPaintPixels)
            cutoutPaint = strokes
        }
        program.setFloatUniform("uPaintedCutout", if (strokes.isNotEmpty()) 1f else 0f)
        program.setSamplerTexIdUniform("uCutoutPaintMap", cutoutPaintTexture.takeIf { it != 0 } ?: source, 7)
    }

    private fun configureGrade(grade: GradeSettings) {
        val wantsLook = grade.look != Look.None && grade.intensity > 0
        if (wantsLook && configuredLook != grade.look) {
            val atlas = looks[grade.look]
            if (lookTexture != 0) GlUtil.deleteTexture(lookTexture)
            lookTexture = 0
            if (atlas != null) {
                lookTexture = upload(atlas)
                program.setFloatsUniform(
                    "uAtlas",
                    floatArrayOf(atlas.edge.toFloat(), atlas.columns.toFloat(), atlas.width.toFloat(), atlas.height.toFloat()),
                )
            }
            configuredLook = grade.look
        }
        if (cubeEdge > 0 && wantsLook && lookTexture == 0) throw CubeExporter.MissingLook()
        program.setFloatUniform("uIntensity", if (wantsLook && lookTexture != 0) grade.intensity / 100f else 0f)
        val advanced = grade.advanced
        val hasCurves = advanced.curves.values.any { !it.isIdentity }
        val hasAdjustments = grade.adjustments.isNotEmpty() ||
            hasCurves || advanced.wheels.isNotEmpty() || advanced.hsl.isNotEmpty()
        program.setFloatUniform("uAdjust", if (hasAdjustments) 1f else 0f)
        val stack = grade.adjustmentLayers.filter { it.active }.take(MaxAdjustmentLayers)
        program.setFloatUniform("uLayerCount", stack.size.toFloat())
        stack.forEachIndexed { i, layer ->
            program.setFloatsUniform("uLayerLight$i", floatArrayOf(layer.exposure, layer.contrast / 100f,
                layer.saturation / 100f, layer.opacity))
            program.setFloatsUniform("uLayerColor$i", floatArrayOf(layer.temperature / 100f, layer.tint / 100f))
        }
        val skin = grade.skinProtection ?: SkinProtection()
        val colors = grade.palette.take(5)
        val active = colors.any { swatch -> swatch.delta().any { it != 0f } }
        program.setFloatsUniform("uSelective", floatArrayOf(skin.amount, skin.hue, skin.width,
            if (active) colors.size.toFloat() else 0f))
        if (active) colors.forEachIndexed { i, color ->
            program.setFloatsUniform("uSource$i", color.source.toFloatArray() + (.08f + color.range * .6f))
            program.setFloatsUniform("uDelta$i", color.delta())
        }
        val dna = grade.cinemaDNA
        program.setFloatsUniform("uDnaAnchors", if (dna == null) FloatArray(4)
            else floatArrayOf(dna.anchors[0], dna.anchors[1], dna.anchors[2], 1f))
        if (dna != null) {
            program.setFloatsUniform("uDnaShadows", dna.tint(0))
            program.setFloatsUniform("uDnaMidtones", dna.tint(1))
            program.setFloatsUniform("uDnaHighlights", dna.tint(2))
            program.setFloatsUniform("uDnaTone", floatArrayOf(dna.lift[0] * dna.contrast,
                dna.lift[1] * dna.contrast, dna.lift[2] * dna.contrast, dna.protectSkin))
        }
        configureAdvanced(advanced, hasCurves)
        configureFinish(grade)
        configureRelight(grade.relight)
        configurePrimary(grade.adjustments, "u")
        for ((tone, axes) in balanceRanges) {
            program.setFloatsUniform("uBalance${tone.name}", FloatArray(3) { grade[axes[it]] / 100f })
        }
        configureMask(grade.localMask)
    }

    private fun configureRelight(settings: RelightSettings) {
        program.setFloatsUniform("uRelight", floatArrayOf(if (settings.enabled) settings.strength else 0f,
            settings.form, settings.highlightProtection, settings.blackProtection))
        for (index in 0 until MaxSceneLights) {
            val light = settings.lights.getOrNull(index) ?: SceneLight(enabled = false, id = "")
            // These depend on the light, never on the fragment. Pack the unit direction
            // and lamp height in geometry, attenuation in tone.y and cone edge in color.w.
            val angles = light.spotAngles()
            val azimuth = angles.x * (PI / 180).toFloat()
            val elevation = angles.y * (PI / 180).toFloat()
            val spread = cos(elevation)
            val geometry = if (light.kind == LightKind.Directional) {
                floatArrayOf(sin(azimuth) * spread, -sin(elevation), cos(azimuth) * spread, 0f)
            } else {
                floatArrayOf(cos(azimuth) * spread, sin(azimuth) * spread, -sin(elevation), light.distance)
            }
            val color = light.colorGain(hdr)
            val reach = color[3].coerceAtLeast(.035f)
            val tone = light.tone()
            tone[1] = (.6f + 2.4f * light.falloff) / (reach * reach)
            color[3] = .98f - .38f * light.radius.coerceIn(0f, 1f)
            program.setFloatsUniform("uLightInfo$index", light.uniform())
            program.setFloatsUniform("uLightGeometry$index", geometry)
            program.setFloatsUniform("uLightTone$index", tone)
            program.setFloatsUniform("uLightColor$index", color)
        }
    }

    private fun configureFinish(grade: GradeSettings) {
        fun amount(control: FinishControl) = control.value(grade) / 100f
        program.setFloatsUniform("uVignette", floatArrayOf(
            amount(FinishControl.Vignette), amount(FinishControl.Midpoint), amount(FinishControl.Feather),
        ))
        program.setFloatsUniform("uPrint", floatArrayOf(amount(FinishControl.Fade), amount(FinishControl.Grain)))
        program.setFloatUniform("uHighNoiseQuality", if (grade.noiseQuality == NoiseQuality.High) 1f else 0f)
        program.setFloatsUniform("uNoise", floatArrayOf(
            amount(FinishControl.NoiseLuma), amount(FinishControl.NoiseChroma),
            grade.noiseQuality.spatialRadius(amount(FinishControl.NoiseRadius)), amount(FinishControl.NoiseDetail),
        ))
        if (grade.warps.isNotEmpty() && currentWarps != grade.warps) {
            if (warpTexture == 0) warpTexture = GlUtil.createTexture(WarpTextureWidth, WarpTextureHeight, false)
            writeWarpField(grade.warps, warpPixels)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, warpTexture)
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, WarpTextureWidth, WarpTextureHeight,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, warpPixels)
            GlUtil.checkGlError()
            currentWarps = grade.warps
        }
        program.setFloatsUniform("uWarpFlags", floatArrayOf(
            if (grade.warps.any { it.plane == WarpPlane.HueSaturation && it.source != it.target }) 1f else 0f,
            if (grade.warps.any { it.plane == WarpPlane.ChromaLuma && it.source != it.target }) 1f else 0f,
            amount(FinishControl.WarperStrength),
            if (grade.warpPreservesLuma) 1f else 0f,
        ))
    }

    private fun configurePrimary(values: Map<Adjustment, Float>, prefix: String) {
        fun get(parameter: Adjustment) = values[parameter] ?: 0f
        program.setFloatsUniform(
            "${prefix}Light",
            floatArrayOf(get(Adjustment.Exposure), get(Adjustment.Contrast) / 100f,
                get(Adjustment.Highlights) / 100f, get(Adjustment.Shadows) / 100f),
        )
        program.setFloatsUniform(
            "${prefix}Levels", floatArrayOf(get(Adjustment.Whites) / 100f, get(Adjustment.Blacks) / 100f),
        )
        program.setFloatsUniform(
            "${prefix}Color",
            floatArrayOf(get(Adjustment.Temperature) / 100f, greenAxisTint(get(Adjustment.Tint)) / 100f,
                get(Adjustment.Saturation) / 100f, get(Adjustment.Vibrance) / 100f),
        )
    }

    private fun configureMask(mask: LocalMask?) {
        if (mask == null) {
            program.setFloatUniform("uCorners", 0f)
            program.setFloatsUniform("uMaskFlags", floatArrayOf(0f, 0f, 0f))
            return
        }
        val freehand = mask.shape == MaskShape.Freehand
        polygonTexture = if (freehand && mask.vertices.size >= 3) polygons.texture(mask.path) else 0
        program.setFloatUniform("uCorners", mask.corners)
        val angle = mask.rotation * PI.toFloat() / 180f
        program.setFloatsUniform("uMaskA", floatArrayOf(mask.center.x, mask.center.y, mask.scaledWidth, mask.scaledHeight))
        program.setFloatsUniform("uMaskB", floatArrayOf(cos(angle), sin(angle), mask.feather, mask.opacity))
        val hasGrade = mask.adjustments.isNotEmpty() && mask.opacity > 0f
        program.setFloatsUniform(
            "uMaskFlags", floatArrayOf(if (freehand && mask.vertices.size < 3) 4f else mask.shape.shaderCode, if (mask.inverted) 1f else 0f, if (hasGrade) 1f else 0f),
        )
        if (hasGrade) configurePrimary(mask.adjustments, "uLocal")
    }

    private fun configureAdvanced(grade: AdvancedGrade, hasCurves: Boolean) {
        if (hasCurves) {
            curveTexture = curveTextures[grade.curves] ?: run {
                val texture = GlUtil.createTexture(CurveSamples, CurveChannel.entries.size, false)
                curvePixels.clear()
                CurveChannel.entries.forEach { channel ->
                    val curve = grade.curves[channel]?.takeUnless { it.isIdentity } ?: channel.neutral
                    for (i in 0 until CurveSamples) {
                        val value = (curve.sample(i.toFloat() / (CurveSamples - 1)) * 65535f).roundToInt()
                        curvePixels.put((value shr 8).toByte()).put(value.toByte()).put(0).put(0xff.toByte())
                    }
                }
                curvePixels.rewind()
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                GLES20.glTexSubImage2D(
                    GLES20.GL_TEXTURE_2D, 0, 0, 0, CurveSamples, CurveChannel.entries.size,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, curvePixels,
                )
                GlUtil.checkGlError()
                rememberTexture(curveTextures, grade.curves, texture)
            }
        }
        program.setFloatUniform("uHasCurves", if (hasCurves) 1f else 0f)
        for (range in WheelRange.entries) {
            val wheel = grade.wheels[range] ?: WheelGrade()
            program.setFloatsUniform(
                "u${range.name}", floatArrayOf(wheel.hue / 360f, wheel.strength / 100f, wheel.brightness / 100f),
            )
        }
        program.setFloatUniform("uHasHsl", if (grade.hsl.isEmpty()) 0f else 1f)
        for (band in HueBand.entries) {
            val value = grade.hsl[band] ?: HslGrade()
            program.setFloatsUniform(
                "uBand${band.ordinal}",
                floatArrayOf(value.hue / 360f, value.saturation / 100f, value.luminance / 100f, band.center / 360f),
            )
        }
    }

    private fun <T> rememberTexture(cache: LinkedHashMap<T, Int>, key: T, texture: Int): Int {
        cache[key] = texture
        if (cache.size > MaxGradeMasks + 2) {
            val entries = cache.entries.iterator()
            val stale = entries.next()
            GlUtil.deleteTexture(stale.value)
            entries.remove()
        }
        return texture
    }

    private fun upload(atlas: LookAtlas): Int {
        val texture = GlUtil.createTexture(atlas.width, atlas.height, false)
        try {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glTexSubImage2D(
                GLES20.GL_TEXTURE_2D, 0, 0, 0, atlas.width, atlas.height,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, atlas.pixels.duplicate(),
            )
            GlUtil.checkGlError()
            return texture
        } catch (error: GlUtil.GlException) {
            GlUtil.deleteTexture(texture)
            throw error
        }
    }

    override fun close() {
        try {
            val ids = intArrayOf(lookTexture, warpTexture, cutoutTexture, cutoutPaintTexture) +
                curveTextures.values.toIntArray()
            polygons.close()
            relightAtlas.close()
            maskTargets?.close()
            filmPass?.close()
            GLES20.glDeleteTextures(ids.size, ids, 0)
            program.delete()
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error)
        }
    }

    companion object {
        private const val CurveSamples = 256
        internal const val VERTEX = """
            attribute vec4 aPosition;
            uniform float uFlip;
            varying vec2 vCoordinate;

            void main() {
                gl_Position = aPosition;
                vCoordinate = aPosition.xy * 0.5 + 0.5;
                vCoordinate.y = mix(vCoordinate.y, 1.0 - vCoordinate.y, uFlip);
            }
        """

        private const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTexture, uCutoutMap, uCutoutPaintMap;
            uniform float uPaintedCutout;
            uniform vec4 uCutout;
            uniform vec3 uKeyRgb;
            uniform vec4 uCutoutOptions;
            uniform vec3 uCutoutOffset;
            uniform vec4 uCutoutTransform;
            uniform float uSourceTopLeft;
            uniform sampler2D uLook;
            uniform vec4 uAtlas;
            uniform float uIntensity;
            uniform float uAdjust;
            uniform float uPhoto;
            uniform sampler2D uCurves;
            uniform sampler2D uWarp, uDepth, uPolygon;
            uniform float uMaskedGrade, uCorners;
            uniform vec4 uQualifier;
            uniform vec4 uQualifierFade;
            uniform float uHasDepth;
            uniform vec4 uRelight;
            uniform vec4 uDepthMap, uMaskTile;
            uniform vec4 uLightInfo0, uLightInfo1, uLightInfo2, uLightInfo3, uLightInfo4, uLightInfo5;
            uniform vec4 uLightGeometry0, uLightGeometry1, uLightGeometry2, uLightGeometry3, uLightGeometry4, uLightGeometry5;
            uniform vec4 uLightTone0, uLightTone1, uLightTone2, uLightTone3, uLightTone4, uLightTone5;
            uniform vec4 uMaterial0, uMaterial1, uMaterial2, uMaterial3, uMaterial4, uMaterial5;
            uniform vec4 uLightColor0, uLightColor1, uLightColor2, uLightColor3, uLightColor4, uLightColor5;
            uniform vec4 uWarpFlags, uNoise;
            uniform float uHighNoiseQuality;
            uniform vec3 uVignette;
            uniform vec2 uPrint, uTexel;
            uniform float uHasCurves;
            uniform float uHasHsl;
            uniform vec3 uShadows, uMidtones, uHighlights, uOffset;
            uniform vec4 uBand0, uBand1, uBand2, uBand3, uBand4, uBand5, uBand6, uBand7;
            uniform vec4 uLight;
            uniform vec2 uLevels;
            uniform vec4 uColor;
            uniform float uLayerCount;
            uniform vec4 uLayerLight0, uLayerLight1, uLayerLight2, uLayerLight3, uLayerLight4, uLayerLight5;
            uniform vec2 uLayerColor0, uLayerColor1, uLayerColor2, uLayerColor3, uLayerColor4, uLayerColor5;
            uniform vec4 uSelective, uSource0, uSource1, uSource2, uSource3, uSource4;
            uniform vec3 uDelta0, uDelta1, uDelta2, uDelta3, uDelta4;
            uniform vec4 uDnaShadows, uDnaMidtones, uDnaHighlights, uDnaTone, uDnaAnchors;
            uniform vec3 uBalanceShadows, uBalanceMidtones, uBalanceHighlights;
            uniform vec4 uMaskA, uMaskB, uMaskFrame;
            uniform vec3 uMaskFlags;
            uniform float uShowMask;
            uniform vec4 uLocalLight, uLocalColor;
            uniform vec2 uLocalLevels;
            varying vec2 vCoordinate;
            $HdrWorkingShader
            uniform float uHdr, uCubeEdge;

            vec3 gradeLuma() { return uHdr > 0.0 ? LUMA_2020 : LUMA_709; }

            void paletteWeight(vec3 source, vec4 point, vec3 delta, inout vec3 change,
                               inout float total, inout float influence) {
                float d = distance(source, point.xyz) / max(0.01, point.w);
                float falloff = 1.0 - smoothstep(0.0, 1.0, d);
                float weight = falloff / (0.0001 + d * d);
                change += delta * weight;
                total += weight;
                influence = max(influence, falloff);
            }

            vec3 selectiveColor(vec3 source, vec3 color) {
                if (uSelective.w > 0.0) {
                    vec3 change = vec3(0.0);
                    float total = 0.0, influence = 0.0;
                    paletteWeight(source, uSource0, uDelta0, change, total, influence);
                    if (uSelective.w > 1.0) paletteWeight(source, uSource1, uDelta1, change, total, influence);
                    if (uSelective.w > 2.0) paletteWeight(source, uSource2, uDelta2, change, total, influence);
                    if (uSelective.w > 3.0) paletteWeight(source, uSource3, uDelta3, change, total, influence);
                    if (uSelective.w > 4.0) paletteWeight(source, uSource4, uDelta4, change, total, influence);
                    color = clamp(color + change * (influence / max(total, 0.0001)), 0.0, 1.0);
                }
                if (uSelective.x > 0.0) {
                    float warmth = source.r - source.b;
                    float hue = 60.0 * (source.g - source.b) / max(0.001, warmth);
                    float deviation = abs(hue - uSelective.y) / max(1.0, uSelective.z);
                    float mask = (1.0 - smoothstep(0.48, 1.0, deviation)) * smoothstep(0.015, 0.075, warmth)
                               * (1.0 - smoothstep(0.68, 0.94, warmth / max(source.r, 0.001)));
                    float y = dot(color, gradeLuma());
                    vec3 chroma = source - dot(source, gradeLuma());
                    float headroom = (1.0 - y) / max(0.0001, max(chroma.r, max(chroma.g, chroma.b)));
                    float footroom = y / max(0.0001, -min(chroma.r, min(chroma.g, chroma.b)));
                    color = mix(color, y + chroma * min(1.0, min(headroom, footroom)), mask * uSelective.x);
                }
                return color;
            }

            vec3 cinemaDNA(vec3 rgb) {
                vec3 luma = gradeLuma();
                float y = dot(rgb, luma);
                vec3 pivot = uDnaAnchors.xyz;
                float s = clamp((pivot.y - y) / max(0.001, pivot.y - pivot.x), 0.0, 1.0);
                float h = clamp((y - pivot.y) / max(0.001, pivot.z - pivot.y), 0.0, 1.0);
                vec3 weights = vec3(s, 1.0 - s - h, h);
                vec4 zone = uDnaShadows * s + uDnaMidtones * weights.y + uDnaHighlights * h;
                vec3 tint = zone.xyz - dot(zone.xyz, luma);
                vec3 delta = dot(uDnaTone.xyz, weights) + (rgb - y) * zone.w + tint;
                float warmth = rgb.r - rgb.b;
                float hue = (rgb.g - rgb.b) / max(warmth, 0.001);
                float skin = smoothstep(0.025, 0.11, warmth) * smoothstep(-0.12, 0.20, hue)
                    * (1.0 - smoothstep(0.58, 0.90, hue)) * (1.0 - smoothstep(0.55, 0.85, warmth));
                return clamp(rgb + delta * (1.0 - skin * uDnaTone.w), 0.0, 1.0);
            }

            vec3 decode709(vec3 signal) {
                return mix(signal / 4.5,
                           pow((signal + 0.099) / 1.099, vec3(1.0 / 0.45)),
                           step(vec3(0.081), signal));
            }

            vec3 encode709(vec3 light) {
                light = max(light, 0.0);
                return mix(light * 4.5,
                           1.099 * pow(light, vec3(0.45)) - 0.099,
                           step(vec3(0.018), light));
            }

            vec3 gradeDecode(vec3 value) {
                return uHdr > 0.0 ? unpackHdr(value) / HDR_WHITE : decode709(value);
            }

            vec3 gradeEncode(vec3 linear) {
                return uHdr > 0.0 ? packHdr(linear * HDR_WHITE) : clamp(encode709(linear), 0.0, 1.0);
            }

            vec3 encodeSrgb(vec3 light) {
                return mix(light * 12.92, 1.055 * pow(light, vec3(1.0 / 2.4)) - 0.055,
                           step(vec3(0.0031308), light));
            }

            vec3 hueRgb(float hue) {
                return clamp(abs(fract(hue + vec3(0.0, 2.0/3.0, 1.0/3.0)) * 6.0 - 3.0) - 1.0, 0.0, 1.0);
            }

            vec3 wheelTint(float hue) {
                vec3 tint = hueRgb(hue);
                return tint - dot(tint, gradeLuma());
            }

            vec3 applyWheels(vec3 color) {
                color += (wheelTint(uOffset.x) * uOffset.y + uOffset.z) * 0.25;
                float luma = clamp(dot(color, gradeLuma()), 0.0, 1.0);
                float shadows = 1.0 - smoothstep(0.02, 0.35, luma);
                float highlights = smoothstep(0.35, 0.95, luma);
                float midtones = max(1.0 - shadows - highlights, 0.0);
                vec3 tilt = (wheelTint(uShadows.x) * uShadows.y * 0.8 + uShadows.z) * shadows
                    + (wheelTint(uMidtones.x) * uMidtones.y * 0.8 + uMidtones.z) * midtones
                    + (wheelTint(uHighlights.x) * uHighlights.y * 0.8 + uHighlights.z) * highlights;
                vec3 balance = uBalanceShadows * shadows + uBalanceMidtones * midtones
                    + uBalanceHighlights * highlights;
                tilt += balance - dot(balance, vec3(0.2126, 0.7152, 0.0722));
                return color * exp2(tilt);
            }

            float tone(float signal, float row) {
                vec2 components = texture2D(uCurves, vec2((signal * 255.0 + 0.5) / 256.0, (row + 0.5) / 10.0)).rg;
                return dot(components, vec2(65280.0, 255.0)) / 65535.0;
            }

            vec3 rgbToHsl(vec3 rgb) {
                float hi = max(rgb.r, max(rgb.g, rgb.b));
                float lo = min(rgb.r, min(rgb.g, rgb.b));
                float delta = hi - lo;
                float luma = (hi + lo) * 0.5;
                float hue = 0.0;
                if (delta > 0.00001) {
                    if (hi == rgb.r) hue = (rgb.g - rgb.b) / delta;
                    else if (hi == rgb.g) hue = 2.0 + (rgb.b - rgb.r) / delta;
                    else hue = 4.0 + (rgb.r - rgb.g) / delta;
                }
                return vec3(fract(hue / 6.0 + 1.0), delta / max(1.0 - abs(2.0 * luma - 1.0), 0.00001), luma);
            }

            vec3 bandDelta(float hue, vec4 band) {
                float distance = abs(hue - band.w);
                return band.xyz * (1.0 - smoothstep(0.0, 1.0 / 6.0, min(distance, 1.0 - distance)));
            }

            vec3 hslToRgb(vec3 hsl) {
                float chroma = (1.0 - abs(2.0 * hsl.z - 1.0)) * hsl.y;
                return clamp((hueRgb(hsl.x) - 0.5) * chroma + hsl.z, 0.0, 1.0);
            }

            float curveOffset(float x, float index) {
                return (tone(x, index) * 65535.0 - 32768.0) / 32767.0;
            }

            vec3 applyColorCurves(vec3 color) {
                vec3 hsl = rgbToHsl(color);
                float hue = hsl.x;
                float saturation = hsl.y;
                float luma = clamp(dot(color, gradeLuma()), 0.0, 1.0);
                float guard = smoothstep(0.0, 0.1, saturation);
                hsl.x = fract(hue + curveOffset(hue, 4.0) * guard / 6.0 + 1.0);
                float delta = curveOffset(hue, 5.0) * guard + curveOffset(luma, 7.0);
                hsl.y = tone(clamp(saturation * max(0.0, 1.0 + delta), 0.0, 1.0), 8.0);
                hsl.z = clamp(hsl.z + (curveOffset(hue, 6.0) * guard + curveOffset(saturation, 9.0)) * 0.3, 0.0, 1.0);
                return hslToRgb(hsl);
            }

            vec3 applyHsl(vec3 color) {
                vec3 hsl = rgbToHsl(color);
                vec3 delta = bandDelta(hsl.x, uBand0) + bandDelta(hsl.x, uBand1)
                    + bandDelta(hsl.x, uBand2) + bandDelta(hsl.x, uBand3)
                    + bandDelta(hsl.x, uBand4) + bandDelta(hsl.x, uBand5)
                    + bandDelta(hsl.x, uBand6) + bandDelta(hsl.x, uBand7);
                float colorMask = smoothstep(0.0, 0.1, hsl.y);
                hsl.x = fract(hsl.x + delta.x * colorMask + 1.0);
                hsl.y = clamp(hsl.y * (1.0 + delta.y), 0.0, 1.0);
                hsl.z = clamp(hsl.z + delta.z * 0.3 * colorMask, 0.0, 1.0);
                return hslToRgb(hsl);
            }

            $LookAtlasSamplingShader

            vec3 applyLook(vec3 signal) {
                if (uIntensity <= 0.0) return signal;
                if (uHdr < 0.5) return mix(signal, lookupLook(uLook, uAtlas, signal), uIntensity);
                vec3 original2020 = gradeDecode(signal);
                vec3 linear709 = TO_709 * original2020;
                vec3 domain = clamp(encode709(linear709), 0.0, 1.0);
                vec3 difference = TO_2020 * (decode709(lookupLook(uLook, uAtlas, domain)) - decode709(domain));
                float peak = max(linear709.r, max(linear709.g, linear709.b));
                return gradeEncode(original2020 + difference * (uIntensity / max(1.0, peak)));
            }

            vec3 whiteBalance(vec3 color, vec2 balance) {
                float temperature = balance.x;
                float tint = balance.y;
                if (temperature == 0.0 && tint == 0.0) return color;
                const mat3 rgbToXYZ = mat3(
                    0.4123908, 0.2126390, 0.0193308,
                    0.3575843, 0.7151687, 0.1191948,
                    0.1804808, 0.0721923, 0.9505322);
                const mat3 xyzToRGB = mat3(
                    3.2409699, -0.9692436, 0.0556301,
                    -1.5373832, 1.8759675, -0.2039770,
                    -0.4986108, 0.0415551, 1.0569715);
                const mat3 xyzToBradford = mat3(
                    0.8951, -0.7502, 0.0389,
                    0.2664, 1.7135, -0.0685,
                    -0.1614, 0.0367, 1.0296);
                const mat3 bradfordToXYZ = mat3(
                    0.9869929, 0.4323053, -0.0085287,
                    -0.1470543, 0.5183603, 0.0400428,
                    0.1599627, 0.0492912, 0.9684867);
                const mat3 rgb2020ToXYZ = mat3(
                    0.636958, 0.262700, 0.000000,
                    0.144617, 0.677998, 0.028073,
                    0.168881, 0.059302, 1.060985);
                const mat3 xyzTo2020 = mat3(
                    1.716651, -0.666684, 0.017640,
                    -0.355671, 1.616481, -0.042771,
                    -0.253366, 0.015769, 0.942103);
                vec3 xyz = uHdr > 0.0 ? rgb2020ToXYZ * color : rgbToXYZ * color;
                vec3 lms = xyzToBradford * xyz;
                vec3 gains = exp2(vec3(temperature * 0.18 - tint * 0.035,
                    tint * 0.14, -temperature * 0.18 - tint * 0.035));
                xyz = bradfordToXYZ * (lms * gains);
                return max(uHdr > 0.0 ? xyzTo2020 * xyz : xyzToRGB * xyz, 0.0);
            }

            vec3 primary(vec3 signal, vec4 light, vec2 levels, vec4 gradingColor) {
                vec3 color = whiteBalance(gradeDecode(signal), gradingColor.xy) * exp2(light.x);
                float luma = max(dot(color, gradeLuma()), 0.0);
                float shadowMask = 1.0 - smoothstep(0.08, 0.50, luma);
                float highlightMask = smoothstep(0.32, 1.0, luma);
                float blackMask = 1.0 - smoothstep(0.0, 0.18, luma);
                float whiteMask = smoothstep(0.25, 1.0, luma);
                float delta = light.w * shadowMask * max(luma, 0.035) * 0.75
                    + light.z * highlightMask * max(luma, 0.08) * 0.65
                    + levels.y * blackMask * 0.045
                    + levels.x * whiteMask * 0.25;
                float adjustedLuma = max(luma + delta, 0.0);
                color = luma > 0.00001 ? color * (adjustedLuma / luma) : vec3(adjustedLuma);
                color = max((color - 0.18) * exp2(light.y * 0.85) + 0.18, 0.0);

                luma = dot(color, gradeLuma());
                float hi = max(color.r, max(color.g, color.b));
                float lo = min(color.r, min(color.g, color.b));
                float chroma = clamp((hi - lo) / max(hi, 0.0001), 0.0, 1.0);
                float scale = (1.0 + gradingColor.z) * (1.0 + gradingColor.w * (1.0 - chroma) * 0.75);
                return mix(vec3(luma), color, scale);
            }

            vec3 adjustmentLayer(vec3 rgb, vec4 l, vec2 wb) {
                vec3 c = whiteBalance(rgb, wb);
                c = (c * exp2(l.x) - 0.18) * exp2(l.y * 0.85) + 0.18;
                float y = dot(c, gradeLuma());
                c = y + (c - y) * (1.0 + l.z);
                vec3 blended = mix(rgb, c, l.w);
                return uHdr > 0.0 ? blended : clamp(blended, 0.0, 1.0);
            }

            vec3 applyAdjustments(vec3 signal) {
                vec3 color = applyWheels(primary(signal, uLight, uLevels, uColor));
                color = gradeEncode(color);
                if (uHasCurves > 0.0) {
                    color = vec3(tone(color.r, 0.0), tone(color.g, 0.0), tone(color.b, 0.0));
                    color = vec3(tone(color.r, 1.0), tone(color.g, 2.0), tone(color.b, 3.0));
                }
                return color;
            }

            vec2 warpDelta(vec2 key, float plane) {
                vec2 uv = (clamp(key, 0.0, 1.0) * vec2(127.0, 39.0) +
                          vec2(0.5, 0.5 + plane * 40.0)) / vec2(128.0, 80.0);
                vec4 value = texture2D(uWarp, uv) * 255.0;
                return (vec2(value.x * 256.0 + value.y, value.z * 256.0 + value.w) - 32768.0) / 32767.0 * uWarpFlags.z;
            }

            vec3 applyWarp(vec3 color) {
                vec3 hsl = rgbToHsl(color);
                vec3 original = hsl;
                float luma = dot(color, gradeLuma());
                if (uWarpFlags.x > 0.0) {
                    vec2 shift = warpDelta(original.xy, 0.0) * smoothstep(0.0, 0.1, original.y);
                    hsl.xy = vec2(fract(hsl.x + shift.x + 1.0), clamp(hsl.y + shift.y, 0.0, 1.0));
                    if (uWarpFlags.w > 0.0) {
                        vec3 changed = hslToRgb(hsl);
                        float target = dot(changed, gradeLuma());
                        if (target > 0.00001 && luma > 0.00001)
                            hsl = rgbToHsl(clamp(changed * (luma / target), 0.0, 1.0));
                    }
                }
                if (uWarpFlags.y > 0.0) {
                    hsl.yz = clamp(hsl.yz + warpDelta(vec2(original.y, luma), 1.0), 0.0, 1.0);
                }
                return clamp(hslToRgb(hsl), 0.0, 1.0);
            }

            vec3 spatialNoise(vec3 inputColor) {
                float y = dot(inputColor, gradeLuma());
                vec3 chroma = inputColor - y;
                float sumY = y;
                float sumL = 1.0;
                vec3 sumChroma = chroma;
                float sumC = 1.0;
                float spread = mix(1.0, 5.0, uNoise.z);
                for (int index = 0; index < 8; index++) {
                    if (index >= 4 && uHighNoiseQuality < 0.5) break;
                    float angle = float(index) * mix(1.57079633, 0.78539816, uHighNoiseQuality);
                    vec2 dir = vec2(cos(angle), sin(angle));
                    vec3 other = texture2D(uTexture, vCoordinate + dir * uTexel * spread).rgb;
                    if (uHdr > 0.0) other = packHdr(other);
                    float otherY = dot(other, gradeLuma());
                    vec3 otherChroma = other - otherY;
                    float yDelta = abs(y - otherY);
                    float weightL = exp(-yDelta * mix(8.0, 60.0, uNoise.w));
                    float weightC = exp(-yDelta * 18.0);
                    sumL += weightL;
                    sumY += otherY * weightL;
                    sumC += weightC;
                    sumChroma += otherChroma * weightC;
                }
                return clamp(mix(y, sumY / sumL, uNoise.x) + mix(chroma, sumChroma / sumC, uNoise.y), 0.0, 1.0);
            }

            vec2 sourceUv() {
                return uMaskFrame.xy + vec2(vCoordinate.x, mix(1.0 - vCoordinate.y, vCoordinate.y, uSourceTopLeft)) * uMaskFrame.zw;
            }

            vec2 depthAt(vec2 uv) {
                vec2 inset = 0.5 * uDepthMap.zw;
                return texture2D(uDepth, clamp(uv, inset, 1.0 - inset) * uDepthMap.xy).rg;
            }

            vec3 lightContribution(vec4 info, vec4 geometry, vec4 tone, vec4 color, vec4 material,
                                   vec2 uv, vec2 depthConfidence, vec3 normal) {
                if (info.y == 0.0 || material.w < 0.0) return vec3(0.0);
                float depth = depthConfidence.x;
                vec3 direction;
                float beam = 1.0;
                if (info.x < 0.5) {
                    direction = geometry.xyz;
                } else {
                    vec2 delta = info.zw - uv;
                    float height = max(0.05, geometry.w - depth * 0.3);
                    direction = normalize(vec3(delta, height));
                    beam = 1.0 / (1.0 + dot(delta, delta) * tone.y);
                    if (info.x > 1.5) {
                        float alignment = dot(geometry.xyz, -direction);
                        float edge = color.w;
                        beam *= smoothstep(edge - tone.z * 0.10, min(1.0, edge + 0.0001 + tone.z * 0.04), alignment);
                    }
                }
                if (material.w > 0.0) {
                    vec2 tile = vec2(mod(material.w, 2.0), floor(material.w * 0.5));
                    vec2 coord = clamp(vCoordinate, uMaskTile.zw, 1.0 - uMaskTile.zw);
                    beam *= texture2D(uDepth, (tile + coord) * uMaskTile.xy).r;
                }
                float facing = dot(normal, direction);
                float diffuse = mix(max(0.0, facing), max(0.0, facing * 0.55 + 0.45), tone.x);
                diffuse += tone.w * (1.0 - smoothstep(0.15, 0.65, normal.z)) * (1.0 - diffuse) * 0.6;
                float away = smoothstep(0.0, 0.7, -facing) * depthConfidence.y;
                float shade = material.x * abs(info.y) * away * 0.6;
                float glint = 0.0;
                if (material.y > 0.0 && facing > 0.0 && info.y > 0.0) {
                    vec3 halfway = normalize(direction + vec3(0.0, 0.0, 1.0));
                    glint = pow(clamp(dot(normal, halfway), 0.0, 1.0), mix(96.0, 6.0, material.z))
                        * material.y * depthConfidence.y;
                }
                return beam * (info.y * (diffuse + glint) * (info.y < 0.0 ? vec3(1.0) : color.rgb) - vec3(shade));
            }

            vec3 relight(vec3 signal) {
                vec2 uv = sourceUv();
                vec2 distanceAndConfidence = depthAt(uv);
                vec2 stepSize = uDepthMap.zw;
                float dx = depthAt(uv + vec2(stepSize.x, 0.0)).r - depthAt(uv - vec2(stepSize.x, 0.0)).r;
                float dy = depthAt(uv + vec2(0.0, stepSize.y)).r - depthAt(uv - vec2(0.0, stepSize.y)).r;
                float form = uRelight.y * distanceAndConfidence.y;
                vec2 slope = vec2(dx, dy) / (stepSize * vec2(96.0, 56.0));
                vec3 normal = normalize(vec3(-slope * 13.0 * form, 1.0));
                vec3 lights = lightContribution(uLightInfo0, uLightGeometry0, uLightTone0, uLightColor0, uMaterial0, uv, distanceAndConfidence, normal) +
                    lightContribution(uLightInfo1, uLightGeometry1, uLightTone1, uLightColor1, uMaterial1, uv, distanceAndConfidence, normal) +
                    lightContribution(uLightInfo2, uLightGeometry2, uLightTone2, uLightColor2, uMaterial2, uv, distanceAndConfidence, normal) +
                    lightContribution(uLightInfo3, uLightGeometry3, uLightTone3, uLightColor3, uMaterial3, uv, distanceAndConfidence, normal) +
                    lightContribution(uLightInfo4, uLightGeometry4, uLightTone4, uLightColor4, uMaterial4, uv, distanceAndConfidence, normal) +
                    lightContribution(uLightInfo5, uLightGeometry5, uLightTone5, uLightColor5, uMaterial5, uv, distanceAndConfidence, normal);
                vec3 linear = gradeDecode(signal);
                float y = dot(linear, gradeLuma());
                float protect = (1.0 - uRelight.z * smoothstep(0.45, 1.0, y)) *
                    mix(1.0, smoothstep(0.0, 0.055, y), uRelight.w);
                vec3 change = lights * uRelight.x * protect;
                vec3 gain = 1.0 + max(change, vec3(0.0));
                return gradeEncode(linear * gain / (1.0 - min(change, vec3(0.0))));
            }

            vec3 finishPrint(vec3 color) {
                float floorLevel = 0.12 * uPrint.x;
                color = floorLevel + color * (1.0 - 0.05 * uPrint.x - floorLevel);
                vec2 uv = sourceUv();
                float radius = length((uv - 0.5) * 1.41421356);
                float midpoint = mix(0.1, 0.85, uVignette.y);
                float feather = mix(0.05, 0.65, uVignette.z);
                float mask = smoothstep(max(0.0, midpoint - feather), min(1.0, midpoint + feather), radius);
                color *= exp2(uVignette.x * mask * 1.5);
                if (uPrint.y > 0.0) {
                    vec2 p = fract(uv * 1440.0 * vec2(123.34, 456.21));
                    p += dot(p, p + 45.32);
                    float luma = clamp(dot(color, gradeLuma()), 0.0, 1.0);
                    color += (fract(p.x * p.y) - 0.5) * uPrint.y * 0.64 * luma * (1.0 - luma);
                }
                return clamp(color, 0.0, 1.0);
            }

            $FreehandCoverageGlsl
            float maskWeight() {
                vec2 uv = sourceUv();
                vec2 d = uv - uMaskA.xy;
                vec2 p = vec2(uMaskB.x * d.x + uMaskB.y * d.y, -uMaskB.y * d.x + uMaskB.x * d.y);
                float inside;
                if (uMaskFlags.x > 3.5) return 0.0;
                if (uMaskFlags.x > 2.5) {
                    inside = freehandCoverage(uPolygon, p / uMaskA.zw, uMaskB.z);
                } else if (uMaskFlags.x > 1.5) {
                    float soft = max(uMaskB.z * 0.5, 0.0001);
                    inside = 1.0 - smoothstep(-soft, soft, p.y);
                } else {
                    vec2 unit = abs(p) / (uMaskA.zw * 0.5);
                    float distance = length(unit);
                    if (uMaskFlags.x > 0.5) {
                        vec2 halfSize = uMaskA.zw * 0.5;
                        float corner = min(halfSize.x, halfSize.y) * uCorners * 0.85;
                        vec2 d = abs(p) - halfSize + corner;
                        float signedDistance = length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - corner;
                        distance = uCorners > 0.0 ? 1.0 + signedDistance / min(halfSize.x, halfSize.y) : max(unit.x, unit.y);
                    }
                    float soft = max(uMaskB.z, 0.0001);
                    inside = 1.0 - smoothstep(1.0 - soft, 1.0 + soft, distance);
                }
                if (uMaskFlags.y > 0.5) inside = 1.0 - inside;
                return inside * uMaskB.w;
            }

            float qualifiedMask(vec3 color) {
                float weight = maskWeight();
                if (uQualifier.y < 0.0 || weight == 0.0) return weight;
                vec3 hsl = rgbToHsl(color);
                float distance = abs(fract(hsl.x - uQualifier.x + 0.5) - 0.5);
                float soft = max(0.002, uQualifierFade.y * 0.2);
                float hue = 1.0 - smoothstep(max(0.0, uQualifier.y - soft), uQualifier.y + soft, distance);
                float saturation = smoothstep(uQualifier.z - soft, uQualifier.z + soft, hsl.y);
                if (uQualifier.z == 0.0) saturation = 1.0;
                float luma = dot(color, gradeLuma());
                float tone = 1.0 - smoothstep(max(0.0, uQualifierFade.x - soft), uQualifierFade.x + soft,
                    abs(luma - uQualifier.w));
                if (uQualifierFade.x >= 1.0) tone = 1.0;
                if (uQualifierFade.z < 1.0) {
                    saturation *= 1.0 - smoothstep(uQualifierFade.z - soft, uQualifierFade.z + soft, hsl.y);
                }
                float selected = hue * saturation * tone;
                return weight * (uQualifierFade.w > 0.5 ? 1.0 - selected : selected);
            }

            float foreground(vec3 color) {
                if (uCutout.x < 0.5) return 1.0;
                if (uCutout.x < 1.5) {
                    if (uKeyRgb.r >= 0.0) {
                        // Compare Cb/Cr without luma so a brightness shift alone keeps the key.
                        vec3 delta = clamp(color, 0.0, 1.0) - uKeyRgb;
                        vec2 chroma = vec2(dot(delta, vec3(-0.168736, -0.331264, 0.5)),
                                           dot(delta, vec3(0.5, -0.418688, -0.081312)));
                        float low = max(0.0, uCutout.z * 0.5 + uCutoutOffset.z * 0.10);
                        float softness = max(0.002, uCutoutOptions.y / 3.0 + (uCutout.w - 0.25) * 0.08);
                        return smoothstep(low, low + softness, length(chroma));
                    }
                    vec3 hsl = rgbToHsl(clamp(color, 0.0, 1.0));
                    float distance = abs(uCutout.y - hsl.x);
                    float threshold = mix(0.018, 0.19, uCutout.z) + uCutoutOffset.z * 0.035;
                    float width = mix(0.006, 0.082, uCutoutOptions.y);
                    float feather = mix(0.08, 0.36, uCutout.w);
                    return 1.0 - (1.0 - smoothstep(threshold, threshold + width, min(distance, 1.0 - distance))) *
                        smoothstep(0.28 - feather, 0.28 + feather, hsl.y) * smoothstep(0.02, 0.11, hsl.z);
                }
                vec2 uv = sourceUv() - uCutoutOffset.xy;
                uv = (uv - uCutoutTransform.xy) / uCutoutTransform.zw + uCutoutTransform.xy;
                if (min(uv.x, uv.y) < 0.0 || max(uv.x, uv.y) > 1.0) return 0.0;
                float cutoff = 0.5 + uCutoutOffset.z * 0.29;
                float feather = mix(0.013, 0.24, uCutout.w);
                return smoothstep(cutoff - feather, cutoff + feather, texture2D(uCutoutMap, uv).r);
            }

            void main() {
                vec4 source = texture2D(uTexture, vCoordinate);
                if (uCubeEdge > 0.0) {
                    // Two adjacent fragments share one sample, in red-fastest order.
                    float stride = floor(0.5 / uTexel.x + 0.5);
                    float index = floor(gl_FragCoord.y) * stride + floor(gl_FragCoord.x * 0.5);
                    float row = floor((index + 0.25) / uCubeEdge);
                    float slice = floor((row + 0.25) / uCubeEdge);
                    vec3 lattice = vec3(index - row * uCubeEdge, row - slice * uCubeEdge, slice);
                    source = vec4(min(lattice / (uCubeEdge - 1.0), 1.0), 1.0);
                }
                vec3 working = uHdr > 0.0 ? packHdr(source.rgb) : source.rgb;
                float matte = foreground(working);
                if (uCutoutOptions.x > 0.5) matte = 1.0 - matte;
                if (uPaintedCutout > 0.0) {
                    vec2 stroke = texture2D(uCutoutPaintMap, sourceUv()).rg;
                    matte = clamp(matte * stroke.x + stroke.y, 0.0, 1.0);
                }
                if (uCutoutOptions.w > 0.5) {
                    gl_FragColor = vec4(vec3(matte * (uHdr > 0.0 ? HDR_WHITE : 1.0)), 1.0);
                    return;
                }
                float spill = uCutoutOptions.z * 4.0 * matte * (1.0 - matte);
                working = mix(working, vec3(dot(working, gradeLuma())), spill);
                float alpha = (uPhoto > 0.0 && uMaskedGrade == 0.0 ? 1.0 : source.a) * matte;
                if (uShowMask > 0.0) {
                    float matte = qualifiedMask(working);
                    gl_FragColor = vec4(vec3(matte * (uHdr > 0.0 && uShowMask < 1.5 ? HDR_WHITE : 1.0)), alpha);
                    return;
                }
                float localWeight = uMaskFlags.z > 0.0 || uMaskedGrade > 0.0 ? qualifiedMask(working) : 0.0;
                if (uMaskedGrade > 0.0 && localWeight <= 0.0) {
                    gl_FragColor = vec4(source.rgb, alpha);
                    return;
                }
                bool warp = uWarpFlags.x + uWarpFlags.y > 0.0 && uWarpFlags.z > 0.0;
                bool noise = uNoise.x + uNoise.y > 0.0;
                bool finish = abs(uVignette.x) + uPrint.x + uPrint.y > 0.0;
                if (spill == 0.0 && uCubeEdge == 0.0 && uLayerCount == 0.0 && uSelective.w == 0.0 && uDnaAnchors.w == 0.0 && uAdjust == 0.0 && uIntensity == 0.0 && localWeight == 0.0 && !warp && !noise && !finish && uHasDepth == 0.0) {
                    gl_FragColor = vec4(source.rgb, alpha);
                    return;
                }
                vec3 inputColor = noise ? spatialNoise(working) : working;
                vec3 signal = uPhoto > 0.0 ? encode709(decodeSrgbLight(inputColor)) : inputColor;
                if (uHasDepth > 0.0) signal = relight(signal);
                vec3 original = signal;
                signal = applyLook(signal);
                if (uAdjust > 0.0) signal = applyAdjustments(signal);
                if (uHasCurves > 0.0) signal = applyColorCurves(signal);
                if (warp) signal = applyWarp(signal);
                if (uHasHsl > 0.0) signal = applyHsl(signal);
                if (uMaskedGrade <= 0.0 && localWeight > 0.0) {
                    vec3 local = primary(signal, uLocalLight, uLocalLevels, uLocalColor);
                    signal = mix(signal, gradeEncode(local), localWeight);
                }
                if (uLayerCount > 0.0) {
                    vec3 rgb = gradeDecode(signal);
                    rgb = adjustmentLayer(rgb, uLayerLight0, uLayerColor0);
                    if (uLayerCount > 1.0) rgb = adjustmentLayer(rgb, uLayerLight1, uLayerColor1);
                    if (uLayerCount > 2.0) rgb = adjustmentLayer(rgb, uLayerLight2, uLayerColor2);
                    if (uLayerCount > 3.0) rgb = adjustmentLayer(rgb, uLayerLight3, uLayerColor3);
                    if (uLayerCount > 4.0) rgb = adjustmentLayer(rgb, uLayerLight4, uLayerColor4);
                    if (uLayerCount > 5.0) rgb = adjustmentLayer(rgb, uLayerLight5, uLayerColor5);
                    signal = gradeEncode(rgb);
                }
                if (uDnaAnchors.w > 0.0) {
                    vec3 matched = cinemaDNA(signal);
                    if (uHdr > 0.0) matched = mix(matched, signal, smoothstep(vec3(0.55), vec3(0.92), signal));
                    signal = matched;
                }
                if (uSelective.w > 0.0 || uSelective.x > 0.0) {
                    vec3 edited = selectiveColor(original, signal);
                    if (uHdr > 0.0) edited = mix(edited, signal, smoothstep(vec3(0.55), vec3(0.92), signal));
                    signal = edited;
                }
                if (finish) signal = finishPrint(signal);
                if (uHdr > 0.0) signal = unpackHdr(signal);
                else if (uPhoto > 0.0) signal = encodeSrgb(decode709(signal));
                if (uMaskedGrade > 0.0) signal = mix(source.rgb, signal, localWeight);
                if (uCubeEdge > 0.0) {
                    // Split each 16-bit channel across two RGBA8 pixels for ES 2 readback.
                    vec3 value = floor(clamp(signal, 0.0, 1.0) * 65535.0 + 0.5);
                    vec3 hi = floor(value / 256.0);
                    vec3 bytes = mod(floor(gl_FragCoord.x), 2.0) < 1.0 ? hi : value - hi * 256.0;
                    gl_FragColor = vec4(bytes / 255.0, 1.0);
                } else {
                    gl_FragColor = vec4(signal, alpha);
                }
            }
        """
    }
}
