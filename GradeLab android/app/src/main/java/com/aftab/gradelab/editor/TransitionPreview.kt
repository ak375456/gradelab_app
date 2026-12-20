package com.aftab.gradelab.editor

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.LruCache
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect

internal data class TransitionEdge(val assetId: String, val sourceMs: Long, val motion: Boolean = false)

// Keep the playback clock and audio on the live track. Decode the opposite handle
// off the render thread. Both planning and rendering use the same sampling grid.
private const val MotionSamplesPerSide = 24
private const val MotionBytes = 48 * 1024 * 1024

private fun TransitionSpan.motionStep(asset: VideoAsset) = maxOf(16L, asset.frameMs,
    (half + MotionSamplesPerSide - 1) / MotionSamplesPerSide)

// Fit both nearby transitions into the cache, favoring detail on short transitions.
internal fun motionPreviewEdge(asset: VideoAsset, samples: Int): Int {
    val aspect = maxOf(asset.width, asset.height).toDouble() / minOf(asset.width, asset.height).coerceAtLeast(1)
    return kotlin.math.sqrt(MotionBytes * .96 * aspect / (4 * samples.coerceAtLeast(1))).toInt().coerceIn(256, 720)
}

internal fun TransitionSpan.motionEdge(incoming: Boolean, timeMs: Long, assets: Map<String, VideoAsset>): TransitionEdge {
    val clip = if (incoming) cut.outgoing.clip else cut.incoming.clip
    val asset = assets.getValue(clip.assetId)
    val edge = cut.previewEdge(incoming, assets)
    if (asset.type == TimelineMedia.Image || clip.freezeSourceMs != null || clip.usesTimeMap ||
        clip.retimedPicture != null || clip.reversed) return edge
    val distance = kotlin.math.abs(timeMs - cut.timeMs).coerceAtMost(half)
    val step = motionStep(asset)
    val offset = ((distance + step / 2) / step * step).coerceAtMost(half)
    if (offset == 0L) return edge
    val source = if (incoming) clip.endMs + (offset * clip.playbackRate).roundToLong()
        else clip.startMs - (offset * clip.playbackRate).roundToLong()
    val clamped = source.coerceIn(0L, (asset.durationMs - asset.frameMs).coerceAtLeast(0L))
    return if (clamped == edge.sourceMs || (incoming && clip.endMs >= asset.durationMs)) edge
        else TransitionEdge(asset.id, clamped, motion = true)
}

internal fun TransitionSpan.motionPlan(assets: Map<String, VideoAsset>): List<TransitionEdge> = buildList {
    for (incoming in listOf(false, true)) {
        val clip = if (incoming) cut.outgoing.clip else cut.incoming.clip
        val step = motionStep(assets.getValue(clip.assetId))
        for (index in 1..MotionSamplesPerSide) {
            val offset = minOf(half, index * step)
            add(motionEdge(incoming, cut.timeMs + if (incoming) offset else -offset, assets))
            if (offset == half) break
        }
    }
}.filter { it.motion }.distinct()

internal fun TransitionCut.previewEdge(forIncoming: Boolean, assets: Map<String, VideoAsset>): TransitionEdge {
    val clip = if (forIncoming) outgoing.clip else incoming.clip
    val frame = assets.getValue(clip.assetId).frameMs
    val end = maxOf(clip.startMs, clip.endMs - frame)
    val sourceMs = if (forIncoming != clip.reversed) end else clip.startMs
    return TransitionEdge(clip.assetId, sourceMs)
}

internal fun TransitionSpan.previewSource(clipId: String, timeUs: Long): Boolean? {
    if (progress(timeUs) == null) return null
    return when (clipId) {
        cut.outgoingId -> false.takeIf { timeUs < cut.timeMs * 1_000L }
        cut.incomingId -> true.takeIf { timeUs >= cut.timeMs * 1_000L }
        else -> null
    }
}

internal class TransitionPreviewFrames(private val context: Context, private val uri: (VideoAsset) -> Uri) {
    private val frames = object : LruCache<TransitionEdge, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: TransitionEdge, value: Bitmap) = value.allocationByteCount
    }

    private val motion = object : LruCache<TransitionEdge, Bitmap>(MotionBytes) {
        override fun sizeOf(key: TransitionEdge, value: Bitmap) = value.allocationByteCount
    }

    operator fun get(edge: TransitionEdge): Bitmap? = if (edge.motion) motion.get(edge) else frames.get(edge)

    suspend fun loadMotion(edges: List<TransitionEdge>, asset: VideoAsset, sampleCount: Int) {
        val missing = edges.filter { this[it] == null }
        if (missing.isEmpty()) return
        val size = previewDimensions(asset.width, asset.height, motionPreviewEdge(asset, sampleCount))
        MediaMetadataRetriever().use { reader ->
            reader.setDataSource(context, uri(asset))
            val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
            for (edge in missing.sortedBy { it.sourceMs }) {
                currentCoroutineContext().ensureActive()
                val bitmap = reader.getScaledFrameAtTime(edge.sourceMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST,
                    size.width, size.height, params) ?: continue
                motion.put(edge, bitmap)
            }
        }
    }

    fun load(edge: TransitionEdge, asset: VideoAsset) {
        if (frames.get(edge) != null) return
        val size = previewDimensions(asset.width, asset.height, 720)
        if (asset.type == TimelineMedia.Image) {
            val source = EditorSource(uri(asset), asset.name, MediaKind.Photo)
            frames.put(edge, readPhotoPreview(source, 720).bitmap)
            return
        }
        MediaMetadataRetriever().use { reader ->
            reader.setDataSource(context, uri(asset))
            val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
            val bitmap = reader.getScaledFrameAtTime(edge.sourceMs * 1_000, MediaMetadataRetriever.OPTION_CLOSEST,
                size.width, size.height, params)
                ?: reader.getScaledFrameAtTime(edge.sourceMs * 1_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    size.width, size.height, params)
            if (bitmap != null) frames.put(edge, bitmap)
        }
    }

    fun clear() { frames.evictAll(); motion.evictAll() }
}

/** The live picture and its audio continue while the other side is prefetched. */
@UnstableApi
internal class TransitionPreviewEffect(
    private val clipAt: (Long) -> String,
    private val spans: List<TransitionSpan>,
    private val frames: TransitionPreviewFrames,
    private val assets: Map<String, VideoAsset>,
    private val grade: (String) -> GradeEffect?,
    private val opacityBaked: Boolean,
    private val preserveAlpha: Boolean = !opacityBaked,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram {
        return TransitionPreviewShader(clipAt, spans, frames, assets, grade, opacityBaked, preserveAlpha, useHdr)
    }
}

@UnstableApi
private class TransitionPreviewShader(
    private val clipAt: (Long) -> String,
    private val spans: List<TransitionSpan>,
    private val frames: TransitionPreviewFrames,
    private val assets: Map<String, VideoAsset>,
    private val grade: (String) -> GradeEffect?,
    private val opacityBaked: Boolean,
    private val preserveAlpha: Boolean,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(VERTEX, FRAGMENT.replace("TRANSITION_FUNCTION",
        TimelineTransitionShader.replace("TRANSITION_SAMPLER", EDGE_SAMPLER))).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    // Render the opposite clip once. Inlining mask and blur into every transition
    // sample can overwhelm mobile GL compilers even for a simple slide.
    private val edgeProgram = GlProgram(VERTEX, EDGE_FRAGMENT).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private val placedEdge = MaskPassTargets(hdr = false)
    private lateinit var edgeSize: ExportDimensions
    private val target = MaskPassTargets(hdr = false)
    private val polygons = MaskDistanceTexture()
    private var grader: StillGradeRenderer? = null
    private var uploaded: Bitmap? = null
    private var bitmapTexture = 0
    private var aspect = 1f

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        edgeSize = previewDimensions(inputWidth, inputHeight, 720)
        aspect = inputWidth.toFloat() / inputHeight
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val clipId = clipAt(presentationTimeUs)
            val span = spans.firstOrNull { it.previewSource(clipId, presentationTimeUs) != null }
            val incoming = span?.previewSource(clipId, presentationTimeUs) == true
            val opposite = span?.cut?.let { if (incoming) it.outgoingId else it.incomingId }?.let(grade)
            val bitmap = span?.let {
                frames[it.motionEdge(incoming, presentationTimeUs / 1000, assets)]
                    ?: frames[it.cut.previewEdge(incoming, assets)]
            }
            val enabled = span != null && opposite != null && bitmap != null
            var edgeTexture = inputTexId
            var alpha = 1f
            if (span != null && opposite != null && bitmap != null) {
                if (uploaded !== bitmap) {
                    if (bitmapTexture == 0 || uploaded?.width != bitmap.width || uploaded?.height != bitmap.height) {
                        if (bitmapTexture != 0) GlUtil.deleteTexture(bitmapTexture)
                        bitmapTexture = GlUtil.createTexture(bitmap.width, bitmap.height, false)
                    }
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bitmapTexture)
                    GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
                    uploaded = bitmap
                }
                val grading = grader ?: opposite.stillGrader().also { grader = it }
                target.prepare(bitmap.width, bitmap.height, 1)
                target.use(0) {
                    opposite.drawStill(grading, bitmapTexture, bitmap.width, bitmap.height, presentationTimeUs)
                }
                val framing = opposite.framing(presentationTimeUs)
                val reframe = opposite.reframe(presentationTimeUs)
                val edgeAspect = bitmap.width.toFloat() / bitmap.height
                val placement = framing.placement(if (reframe == null) edgeAspect else aspect, aspect)
                val zero = placement.toSource(MaskUv(0f, 0f))
                val right = placement.toSource(MaskUv(1f, 0f)) - zero
                val down = placement.toSource(MaskUv(0f, 1f)) - zero
                val camera = opposite.stabilization(presentationTimeUs) ?: CameraCorrection(0f, 0f, 0f, 1f)
                alpha = if (opposite.matteVisible()) 1f else framing.opacity
                placedEdge.prepare(edgeSize.width, edgeSize.height, 1)
                placedEdge.use(0) {
                    edgeProgram.use()
                    edgeProgram.setSamplerTexIdUniform("uEdge", target.texture(0), 0)
                    edgeProgram.setFloatsUniform("uEdgePose", floatArrayOf(camera.x, camera.y, cos(camera.roll), sin(camera.roll)))
                    edgeProgram.setFloatsUniform("uEdgeAperture", floatArrayOf(framing.camera.frameWidth, framing.camera.frameHeight))
                    edgeProgram.setFloatsUniform("uEdgeCamera", floatArrayOf(edgeAspect, camera.zoom))
                    edgeProgram.setLayerMask(opposite.layerMask(presentationTimeUs), polygons, target.texture(0), 1)
                    edgeProgram.setReframe(reframe, edgeAspect, aspect)
                    edgeProgram.setFloatsUniform("uSourceOrigin", floatArrayOf(zero.x, zero.y))
                    edgeProgram.setFloatsUniform("uSourceAxes", floatArrayOf(right.x, right.y, down.x, down.y))
                    edgeProgram.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    GlUtil.checkGlError()
                }
                edgeTexture = placedEdge.texture(0)
            }
            val liveGrade = if (!opacityBaked && span != null) grade(clipId) else null
            val liveAlpha = if (liveGrade == null || liveGrade.matteVisible()) 1f else liveGrade.framing(presentationTimeUs).opacity
            program.use()
            program.setSamplerTexIdUniform("uLive", inputTexId, 0)
            program.setSamplerTexIdUniform("uEdge", edgeTexture, 1)
            program.setFloatsUniform("uFrame", floatArrayOf(aspect, if (incoming) 1f else 0f, liveAlpha, alpha))
            program.setFloatUniform("uTransitionWhite", 1f)
            program.setFloatsUniform("uEffect", floatArrayOf(
                if (enabled) span.transition.style.shaderId.toFloat() else -1f,
                span?.progress(presentationTimeUs) ?: 0f,
                if (preserveAlpha) 0f else 1f,
            ))
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (error: Exception) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }

    override fun release() {
        try {
            super.release()
        } finally {
            grader?.close()
            target.close()
            placedEdge.close()
            edgeProgram.delete()
            polygons.close()
            if (bitmapTexture != 0) GlUtil.deleteTexture(bitmapTexture)
            uploaded = null
            program.delete()
        }
    }

    private companion object {
        const val VERTEX = """
            attribute vec4 aPosition;
            varying vec2 vUv;
            void main() {
                gl_Position = aPosition;
                vUv = aPosition.xy * 0.5 + 0.5;
            }
        """

        const val EDGE_FRAGMENT = """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uEdge;
            uniform vec2 uSourceOrigin;
            uniform vec4 uSourceAxes, uEdgePose;
            uniform vec2 uEdgeCamera, uEdgeAperture;
            $LayerMaskGlsl
            $ReframeUniforms

            vec4 reframeSource(vec2 scene) {
                vec2 aspect = vec2(uEdgeCamera.x, 1.0);
                vec2 offset = (scene - 0.5) * aspect / uEdgeCamera.y - uEdgePose.xy;
                vec2 source = mat2(uEdgePose.z, -uEdgePose.w, uEdgePose.w, uEdgePose.z) * offset / aspect + 0.5;
                vec4 edge = texture2D(uEdge, vec2(source.x, 1.0 - source.y));
                return vec4(edge.rgb, edge.a * layerCoverage(source));
            }
            $ReframeSampling
            void main() {
                vec2 uv = vec2(vUv.x, 1.0 - vUv.y);
                if (any(greaterThan(abs(uv - 0.5) * 2.0, uEdgeAperture))) { gl_FragColor = vec4(0.0); return; }
                vec2 scene = uSourceOrigin + uSourceAxes.xy * uv.x + uSourceAxes.zw * uv.y;
                if (scene.x < 0.0 || scene.x > 1.0 || scene.y < 0.0 || scene.y > 1.0) { gl_FragColor = vec4(0.0); return; }
                vec4 edge = reframePixel(scene);
                gl_FragColor = vec4(edge.rgb * edge.a, edge.a);
            }
        """

        const val EDGE_SAMPLER = """
            vec4 transitionSample(vec4 tile, vec2 uv) {
                if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) return vec4(0.0);
                if (tile.x == uFrame.y) {
                    vec4 live = texture2D(uLive, vec2(uv.x, 1.0 - uv.y));
                    return vec4(live.rgb * live.a, live.a) * uFrame.z;
                }
                return texture2D(uEdge, vec2(uv.x, 1.0 - uv.y)) * uFrame.w;
            }
        """

        const val FRAGMENT = """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uLive;
            uniform sampler2D uEdge;
            uniform vec4 uFrame;
            uniform vec3 uEffect;
            $HdrWorkingShader
            const vec4 uTile = vec4(0.0);
            const vec4 uNextTile = vec4(1.0);
            TRANSITION_FUNCTION

            void main() {
                if (uEffect.x < 0.0) {
                    vec4 live = texture2D(uLive, vUv);
                    gl_FragColor = vec4(live.rgb, uEffect.z > 0.0 ? 1.0 : live.a * uFrame.z);
                    return;
                }
                vec4 color = renderTimelineTransition(vec2(vUv.x, 1.0 - vUv.y), uEffect.y, int(uEffect.x), uFrame.x);
                vec3 straight = clamp(color.rgb / max(color.a, 0.0001), 0.0, 1.0);
                gl_FragColor = uEffect.z > 0.0 ? vec4(straight * color.a, 1.0) : vec4(straight, color.a);
            }
        """
    }
}
