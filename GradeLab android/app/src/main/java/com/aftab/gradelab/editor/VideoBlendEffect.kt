package com.aftab.gradelab.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.StaticOverlaySettings
import kotlin.math.sqrt

/** Separate compositor inputs stay in their own cells until the blend shader can sample both layers. */
internal data class BlendLayout(val columns: Int, val rows: Int, val tileWidth: Int, val tileHeight: Int) {
    fun anchor(index: Int) = MaskUv(2f * (index % columns + .5f) / columns - 1f,
        2f * (index / columns + .5f) / rows - 1f)

    companion object {
        fun fit(width: Int, height: Int, layers: Int, textureLimit: Int, hdr: Boolean = false): BlendLayout {
            // Keep the two atlas buffers within a predictable pixel budget on mobile GPUs.
            val pixelBudget = maxOf((if (hdr) 1.0 else 2.0) * 3840 * 2160, width.toDouble() * height)
            val layouts = (1..layers).map { columns ->
                val rows = (layers + columns - 1) / columns
                val scale = minOf(1.0, textureLimit.toDouble() / (width.toDouble() * columns),
                    textureLimit.toDouble() / (height.toDouble() * rows),
                    sqrt(pixelBudget / (width.toDouble() * height * columns * rows)))
                BlendLayout(columns, rows, (width * scale).toInt().coerceAtLeast(1),
                    (height * scale).toInt().coerceAtLeast(1))
            }
            return layouts.maxWith(compareBy<BlendLayout> { it.tileWidth.toLong() * it.tileHeight }
                .thenBy { -(it.columns * it.rows) })
        }
    }
}

@UnstableApi
internal class VideoBlendInputs(private val size: Size, private val count: Int, private val hdr: Boolean = false) {
    private data class Layout(val grid: BlendLayout, val settings: List<OverlaySettings>)
    @Volatile private var active: Layout? = null

    private fun layout(): Layout {
        active?.let { return it }
        val maximum = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maximum, 0)
        val grid = BlendLayout.fit(size.width, size.height, count, maximum[0].takeIf { it > 0 } ?: 4096, hdr)
        return Layout(grid, List(count) { index ->
            val anchor = grid.anchor(index)
            StaticOverlaySettings.Builder().setBackgroundFrameAnchor(anchor.x, anchor.y)
                .setScale(grid.tileWidth.toFloat() / size.width, grid.tileHeight.toFloat() / size.height).build()
        }).also { active = it }
    }

    fun outputSize(): Size = grid().let { Size(it.tileWidth * it.columns, it.tileHeight * it.rows) }
    fun overlay(index: Int): OverlaySettings = layout().settings[index]
    fun grid(): BlendLayout = layout().grid
}

internal data class VideoBlendFrame(
    val slot: Int, val framing: ClipFraming, val transition: VideoTransitionFrame? = null,
    val mattes: List<VideoMatteSample> = emptyList(),
    val shape: ShapeLayer? = null,
    val text: TextRenderFrame? = null,
    val camera: CameraProjection = CameraProjection.Identity,
)

internal data class VideoMatteSample(val picture: VideoBlendFrame?, val inverted: Boolean)

internal data class VideoTransitionFrame(
    val incomingSlot: Int, val opacity: Float, val style: TransitionStyle, val progress: Float,
)

@UnstableApi
internal class VideoBlendEffect(
    private val size: Size,
    private val inputs: VideoBlendInputs?,
    private val layerCount: Int,
    private val transitions: Boolean = false,
    private val background: Int = CanvasBlack,
    private val inspection: ((Long) -> List<VideoMatteSample>)? = null,
    private val referenceWidth: Int = size.width,
    private val straightInput: Boolean = false,
    private val textFonts: TextFontLibrary? = null,
    private val frame: (Int, Long) -> VideoBlendFrame?,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        VideoBlendProgram(size, inputs, layerCount, transitions, background, inspection, frame, referenceWidth,
            straightInput, textFonts, useHdr)
}

@UnstableApi
private class VideoBlendProgram(
    private val size: Size,
    private val inputs: VideoBlendInputs?,
    private val layerCount: Int,
    private val transitions: Boolean,
    background: Int,
    private val inspection: ((Long) -> List<VideoMatteSample>)?,
    private val frame: (Int, Long) -> VideoBlendFrame?,
    private val referenceWidth: Int,
    private val straightInput: Boolean,
    private val textFonts: TextFontLibrary?,
    private val hdr: Boolean,
) : BaseGlShaderProgram(hdr, 1) {
    private val targets = MaskPassTargets(hdr)
    private val matteTargets = MaskPassTargets(hdr)
    private val artworkTarget = MaskPassTargets(hdr)
    private var shapeRenderer: ShapeRenderer? = null
    private var textRenderer: TextFrameRenderer? = null
    private var renderedShape: Pair<ShapeLayer, CameraProjection>? = null
    private var renderedText: TextRenderFrame? = null
    private val backgroundRgb = canvasRgb(background)
    private val directGrid = BlendLayout(1, 1, size.width, size.height)
    private val program = try {
        val transition = if (transitions) TimelineTransitionShader.replace("TRANSITION_SAMPLER", TRANSITION_ATLAS) else ""
        val fragment = FRAGMENT.replace("TRANSITION_FUNCTION", transition)
            .replace("TRANSITION_SAMPLE", if (transitions) TRANSITION_SAMPLE else "")
        GlProgram(VERTEX, fragment).apply {
            setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
    } catch (error: GlUtil.GlException) {
        throw VideoFrameProcessingException(error)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size = size

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val grid = inputs?.grid() ?: directGrid
            val inspected = inspection?.invoke(presentationTimeUs).orEmpty()
            if (inspected.isNotEmpty()) {
                val mask = renderMatte(grid, inputTexId, inspected)
                drawLayer(grid, inputTexId, null, null, mask, visualizeCoverage = true)
                return
            }
            if (layerCount > 1) targets.prepare(size.width, size.height, minOf(2, layerCount - 1))
            var backdrop: Int? = inputTexId.takeIf { inputs == null && !straightInput }
            for (index in layerCount - 1 downTo 0) {
                val layer = frame(index, presentationTimeUs)
                val transition = layer?.transition
                val opacity = layer?.framing?.opacity ?: 0f
                if (index != 0 && opacity == 0f && (transition?.opacity ?: 0f) == 0f) continue
                val maskTexture = renderMatte(grid, inputTexId, layer?.mattes.orEmpty())
                fun render() = drawLayer(grid, inputTexId, layer, backdrop, maskTexture)
                if (index == 0) render()
                else {
                    val target = if (backdrop == null || backdrop != targets.texture(0)) 0 else 1
                    targets.use(target, ::render)
                    backdrop = targets.texture(target)
                }
            }
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }

    private fun renderMatte(grid: BlendLayout, atlas: Int, mattes: List<VideoMatteSample>): Int? {
        if (mattes.isEmpty()) return null
        matteTargets.prepare(size.width, size.height, minOf(2, mattes.size))
        var mask: Int? = null
        for ((pass, matte) in mattes.asReversed().withIndex()) {
            val target = pass % 2
            matteTargets.use(target) {
                drawLayer(grid, atlas, matte.picture, null, mask, coverageOnly = true, invert = matte.inverted)
            }
            mask = matteTargets.texture(target)
        }
        return mask
    }

    private fun drawLayer(
        grid: BlendLayout, atlas: Int, layer: VideoBlendFrame?, backdrop: Int?, coverage: Int?,
        coverageOnly: Boolean = false, invert: Boolean = false, visualizeCoverage: Boolean = false,
    ) {
        val transition = layer?.transition
        val shape = layer?.shape
        val text = layer?.text
        val shapeFrame = shape?.let { it to layer.camera }
        if (shapeFrame != null && shapeFrame != renderedShape) {
            val renderer = shapeRenderer ?: ShapeRenderer(size, referenceWidth).also { shapeRenderer = it }
            artworkTarget.prepare(size.width, size.height, 1)
            artworkTarget.use(0) { renderer.draw(shapeFrame.first, shapeFrame.second) }
            renderedShape = shapeFrame
            renderedText = null
        } else if (text != null && text != renderedText) {
            val referenceHeight = (referenceWidth.toLong() * size.height / size.width).toInt().coerceAtLeast(1)
            val renderer = textRenderer ?: TextFrameRenderer(requireNotNull(textFonts), Size(referenceWidth, referenceHeight), hdr)
                .also { it.setSize(size.width, size.height); textRenderer = it }
            artworkTarget.prepare(size.width, size.height, 1)
            artworkTarget.use(0) { renderer.draw(atlas, text, isolated = true, premultiplied = true) }
            renderedText = text
            renderedShape = null
        }
        val artworkTexture = artworkTarget.texture(0).takeIf { shape != null || text != null }
        fun tile(slot: Int) = floatArrayOf((slot % grid.columns).toFloat(),
            (slot / grid.columns).toFloat(), 1f / grid.columns, 1f / grid.rows)
        program.use()
        program.setSamplerTexIdUniform("uAtlas", artworkTexture ?: atlas, 0)
        program.setSamplerTexIdUniform("uBackdrop", backdrop ?: atlas, 1)
        program.setSamplerTexIdUniform("uMatte", coverage ?: atlas, 2)
        program.setFloatsUniform("uBackground", backgroundRgb)
        program.setFloatsUniform("uColorMode", floatArrayOf(if (hdr) 1f else 0f, if (shape != null) 1f else 0f,
            if (straightInput && artworkTexture == null) 1f else 0f))
        program.setFloatsUniform("uTile", if (artworkTexture == null) tile(layer?.slot ?: 0) else floatArrayOf(0f, 0f, 1f, 1f))
        program.setFloatsUniform("uParameters", floatArrayOf(
            layer?.framing?.opacity ?: 0f, (layer?.framing?.blend ?: VisualBlend.Normal).ordinal.toFloat(),
            if (backdrop == null) 0f else 1f, if (coverage == null) 0f else 1f,
        ))
        program.setFloatUniform("uCoveragePass", when {
            visualizeCoverage -> 2f
            !coverageOnly -> 0f
            invert -> -1f
            else -> 1f
        })
        val sampleWidth = if (artworkTexture == null) grid.tileWidth else size.width
        val sampleHeight = if (artworkTexture == null) grid.tileHeight else size.height
        program.setFloatsUniform("uPadding", floatArrayOf(.5f / sampleWidth, .5f / sampleHeight))
        program.setFloatsUniformIfPresent("uNextTile", tile(transition?.incomingSlot ?: 0))
        if (transitions) program.setFloatUniform("uTransitionWhite", if (hdr) .203f else 1f)
        program.setFloatsUniformIfPresent("uTransition", floatArrayOf(
            transition?.style?.shaderId?.toFloat() ?: -1f, transition?.progress ?: 0f,
            transition?.opacity ?: 0f, size.width.toFloat() / size.height,
        ))
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun release() {
        try {
            super.release()
        } finally {
            try {
                targets.close()
                matteTargets.close()
                artworkTarget.close()
                shapeRenderer?.close()
                textRenderer?.close()
                program.delete()
            } catch (error: GlUtil.GlException) {
                throw VideoFrameProcessingException(error)
            }
        }
    }

    private companion object {
        const val TRANSITION_ATLAS = """
            vec4 transitionSample(vec4 tile, vec2 uv) {
                if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) return vec4(0.0);
                vec2 at = clamp(vec2(uv.x, 1.0 - uv.y), uPadding, 1.0 - uPadding);
                float opacity = tile.x == uTile.x && tile.y == uTile.y ? uParameters.x : uTransition.z;
                return texture2D(uAtlas, (tile.xy + at) * tile.zw) * opacity;
            }
        """
        const val TRANSITION_SAMPLE = """
                if (uTransition.x >= 0.0) {
                    tile = renderTimelineTransition(vec2(vUv.x, 1.0 - vUv.y), uTransition.y,
                        int(uTransition.x), uTransition.w);
                }
        """
        const val VERTEX = """
            attribute vec4 aPosition;
            varying vec2 vUv;
            void main() {
                gl_Position = aPosition;
                vUv = aPosition.xy * 0.5 + 0.5;
            }
        """
        const val FRAGMENT = """
            precision highp float;
            varying vec2 vUv;
            uniform highp sampler2D uAtlas;
            uniform highp sampler2D uBackdrop;
            uniform highp sampler2D uMatte;
            uniform float uCoveragePass;
            uniform vec3 uBackground;
            uniform vec3 uColorMode;
            uniform vec4 uTile;
            uniform vec4 uParameters;
            uniform vec2 uPadding;
            uniform vec4 uNextTile;
            uniform vec4 uTransition;
            $VisualBlendShader
            $HdrWorkingShader
            TRANSITION_FUNCTION

            void main() {
                if (uCoveragePass == 2.0) {
                    float maskWhite = uColorMode.x > 0.0 ? HDR_WHITE : 1.0;
                    gl_FragColor = vec4(vec3(maskWhite * texture2D(uMatte, vUv).a), 1.0);
                    return;
                }
                bool hdr = uColorMode.x > 0.0;
                float white = hdr ? HDR_WHITE : 1.0;
                vec3 canvas = hdr ? white * (TO_2020 * decodeSrgbLight(uBackground)) : uBackground;
                vec3 background = uParameters.z > 0.0 ? texture2D(uBackdrop, vUv).rgb : canvas;
                vec2 uv = (uTile.xy + clamp(vUv, uPadding, 1.0 - uPadding)) * uTile.zw;
                vec4 tile = texture2D(uAtlas, uv);
                if (uColorMode.z > 0.0) tile.rgb *= tile.a;
                tile *= uParameters.x;
                TRANSITION_SAMPLE
                if (uParameters.w > 0.0) tile *= texture2D(uMatte, vUv).a;
                if (uCoveragePass != 0.0) {
                    gl_FragColor = vec4(uCoveragePass < 0.0 ? 1.0 - tile.a : tile.a);
                    return;
                }
                if (tile.a <= 0.0) {
                    gl_FragColor = vec4(background, 1.0);
                    return;
                }
                vec3 layer = tile.rgb / max(tile.a, 0.0001);
                if (hdr && uColorMode.y > 0.0) layer = white * (TO_2020 * decodeSrgbLight(layer));
                float coverage = tile.a;
                vec3 color = layer;
                if (!hdr || uParameters.y > 0.5) {
                    vec3 backdrop = background / white;
                    color = blendVisual(clamp(backdrop, 0.0, 1.0), clamp(layer / white, 0.0, 1.0), uParameters.y);
                    if (hdr) color += max(backdrop - 1.0, 0.0);
                    color *= white;
                }
                gl_FragColor = vec4(mix(background, color, coverage), 1.0);
            }
        """
    }
}
