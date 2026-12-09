package com.aftab.gradelab.camera

import android.content.Context
import android.hardware.DataSpace
import android.graphics.SurfaceTexture
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.editor.HistogramSampler
import com.aftab.gradelab.editor.ScopeFeed
import com.aftab.gradelab.editor.ViewerAssistShader
import com.aftab.gradelab.editor.Look
import com.aftab.gradelab.editor.LookAtlas
import com.aftab.gradelab.editor.LookAtlasSamplingShader
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.LookSelection
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Detach hands ownership back to the camera session before abandoning its buffer queue.
 * The encoder has its own output surface and never sees a preview look.
 */
@Composable
internal fun CameraPreview(
    lookLibrary: LookLibrary,
    look: LookSelection,
    frameSize: Size?,
    clockwiseRotation: Int,
    active: Boolean,
    modifier: Modifier = Modifier,
    intensity: Int = 100,
    onDetachTexture: (SurfaceTexture, () -> Unit) -> Unit,
    onPreviewError: () -> Unit = {},
    guides: CameraGuides = CameraGuides(),
    scopes: ScopeFeed? = null,
    saturation: Int = 0,
    vibrance: Int = 0,
    hlg: Boolean = false,
    displayP3: Boolean = false,
    onTexture: (SurfaceTexture?) -> Unit,
) {
    val publish by rememberUpdatedState(onTexture)
    val detach by rememberUpdatedState(onDetachTexture)
    val failed by rememberUpdatedState(onPreviewError)
    val loaded by produceState<Pair<LookSelection, LookAtlas?>?>(null, lookLibrary, look) {
        val atlas = if (look == Look.None) null else withContext(Dispatchers.IO) { lookLibrary[look] }
        value = look to atlas
    }
    val preview = PreviewPicture(
        frameSize = frameSize,
        quarterTurns = Math.floorMod(clockwiseRotation / 90, 4),
        atlas = loaded?.takeIf { it.first == look }?.second,
        strength = (intensity / 100f).coerceIn(0f, 1f),
        guides = guides, saturation = saturation / 100f, vibrance = vibrance / 100f, hlg = hlg, displayP3 = displayP3,
    )
    AndroidView(
        factory = { context ->
            CameraPreviewView(context, scopes, publish = { publish(it) }, detach = { texture, release ->
                detach(texture, release)
            }, failed = { failed() })
        },
        modifier = modifier,
        onRelease = CameraPreviewView::closePreview,
        update = { view ->
            view.show(preview)
            view.setPreviewActive(active)
        },
    )
}

private data class PreviewPicture(
    val frameSize: Size? = null,
    val quarterTurns: Int = 0,
    val atlas: LookAtlas? = null,
    val strength: Float = 1f,
    val guides: CameraGuides = CameraGuides(),
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val hlg: Boolean = false,
    val displayP3: Boolean = false,
)

@OptIn(UnstableApi::class)
private class CameraPreviewView(
    context: Context,
    scopes: ScopeFeed?,
    private val publish: (SurfaceTexture?) -> Unit,
    private val detach: (SurfaceTexture, () -> Unit) -> Unit,
    private val failed: () -> Unit,
) : GLSurfaceView(context) {
    private val main = Handler(Looper.getMainLooper())
    private val drawing = CameraPreviewRenderer(
        scopes = scopes,
        ready = { texture -> main.post { receive(texture) } },
        failure = { main.post { if (!closed && active && isAttachedToWindow) failed() } },
        requestDraw = ::requestRender,
    )
    private var texture: SurfaceTexture? = null
    private var delivered: SurfaceTexture? = null
    private var active = true
    private var closed = false

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        preserveEGLContextOnPause = true
        setRenderer(drawing)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun show(picture: PreviewPicture) {
        if (closed || drawing.picture == picture) return
        drawing.picture = picture
        requestRender()
    }

    fun setPreviewActive(next: Boolean) {
        if (closed || active == next) return
        active = next
        if (active) {
            onResume()
            announce(texture)
        } else {
            announce(null)
            onPause()
        }
    }

    private fun receive(next: SurfaceTexture) {
        if (closed || !isAttachedToWindow) {
            next.release()
            return
        }
        val old = texture
        texture = next
        if (old != null) detach(old, old::release)
        if (active) announce(next)
    }

    private fun announce(next: SurfaceTexture?) {
        if (delivered === next) return
        delivered = next
        publish(next)
    }

    fun closePreview() {
        if (closed) return
        closed = true
        discardTexture()
    }

    private fun discardTexture() {
        announce(null)
        texture?.let { detach(it, it::release) }
        texture = null
    }

    override fun onDetachedFromWindow() {
        discardTexture()
        super.onDetachedFromWindow()
    }
}

@OptIn(UnstableApi::class)
private class CameraPreviewRenderer(
    private val scopes: ScopeFeed?,
    private val ready: (SurfaceTexture) -> Unit,
    private val failure: () -> Unit,
    private val requestDraw: () -> Unit,
) : GLSurfaceView.Renderer {
    @Volatile var picture = PreviewPicture()
    private val available = AtomicBoolean()
    private val cameraMatrix = FloatArray(16)
    private val bounds = FloatArray(4)
    private val atlasLayout = FloatArray(4)
    private var program: GlProgram? = null
    private var meter: HistogramSampler? = null
    private var image: SurfaceTexture? = null
    private var sourceId = 0
    private var lookId = 0
    private var appliedAtlas: LookAtlas? = null
    private var bufferAcquired = false
    private var width = 0
    private var height = 0

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // GLSurfaceView calls this again after context loss. The old texture ID belonged to that context.
        program = null
        meter = scopes?.let { HistogramSampler(it) }
        image?.setOnFrameAvailableListener(null)
        image = null
        bufferAcquired = false
        available.set(false)
        appliedAtlas = null
        try {
            program = GlProgram(PreviewVertex, PreviewFragment).apply {
                setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }
            sourceId = GlUtil.createExternalTexture()
            lookId = GlUtil.createTexture(1, 1, false)
            image = SurfaceTexture(sourceId).also { texture ->
                texture.setOnFrameAvailableListener {
                    if (available.compareAndSet(false, true)) requestDraw()
                }
                ready(texture)
            }
        } catch (error: Exception) {
            reportFailure(error)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = width
        this.height = height
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val shader = program ?: return
        val texture = image ?: return
        try {
            if (available.getAndSet(false)) {
                texture.updateTexImage()
                texture.getTransformMatrix(cameraMatrix)
                cameraTextureBounds(cameraMatrix, bounds)
                bufferAcquired = true
            }
            val take = picture
            val frame = take.frameSize ?: return
            if (!bufferAcquired || width <= 0 || height <= 0 || frame.width <= 0 || frame.height <= 0) return
            setViewport(frame, take.quarterTurns)
            uploadAtlas(take.atlas)
            shader.use()
            shader.setSamplerTexIdUniform("uCamera", sourceId, 0)
            shader.setSamplerTexIdUniform("uLook", lookId, 1)
            shader.setFloatsUniform("uAtlas", atlasLayout)
            shader.setFloatsUniform("uCameraBounds", bounds)
            shader.setFloatUniform("uTurns", take.quarterTurns.toFloat())
            shader.setFloatUniform("uStrength", if (take.atlas != null) take.strength else 0f)
            val transfer = DataSpace.getTransfer(texture.dataSpace)
            shader.setFloatUniform("uHlg",
                if (transfer == DataSpace.TRANSFER_HLG || (transfer == DataSpace.TRANSFER_UNSPECIFIED && take.hlg)) 1f else 0f)
            val standard = DataSpace.getStandard(texture.dataSpace)
            shader.setFloatUniform("uP3", if (take.displayP3 && (standard == DataSpace.STANDARD_DCI_P3 ||
                standard == DataSpace.STANDARD_UNSPECIFIED)) 1f else 0f)
            val guide = take.guides
            shader.setFloatsUniform("uCreative", floatArrayOf(take.saturation, take.vibrance))
            shader.setFloatsUniform("uPixel", floatArrayOf(bounds[2] / frame.width, bounds[3] / frame.height))
            val peaking = guide.peakingColor.color
            fun draw(analysis: Boolean) {
                shader.setFloatsUniform("uViewerAssist", floatArrayOf(if (analysis) 0f else guide.assist.assist.ordinal.toFloat(), guide.assist.threshold))
                shader.setFloatsUniform("uPeaking", floatArrayOf(peaking.red, peaking.green, peaking.blue,
                    if (guide.peaking && !analysis) guide.peakingSensitivity / 100f else -1f))
                shader.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            }
            draw(false)
            meter?.sample { draw(true) }
            GlUtil.checkGlError()
        } catch (error: Exception) {
            reportFailure(error)
        }
    }

    private fun setViewport(size: Size, turns: Int) {
        val swap = turns % 2 != 0
        val sourceWidth = if (swap) size.height else size.width
        val sourceHeight = if (swap) size.width else size.height
        val scale = minOf(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
        val fittedWidth = (sourceWidth * scale).roundToInt().coerceIn(1, width)
        val fittedHeight = (sourceHeight * scale).roundToInt().coerceIn(1, height)
        GLES20.glViewport((width - fittedWidth) / 2, (height - fittedHeight) / 2, fittedWidth, fittedHeight)
    }

    private fun uploadAtlas(atlas: LookAtlas?) {
        if (atlas == null || appliedAtlas === atlas) return
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lookId)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, atlas.width, atlas.height, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, atlas.pixels.duplicate(),
        )
        GlUtil.checkGlError()
        atlasLayout[0] = atlas.edge.toFloat()
        atlasLayout[1] = atlas.columns.toFloat()
        atlasLayout[2] = atlas.width.toFloat()
        atlasLayout[3] = atlas.height.toFloat()
        appliedAtlas = atlas
    }

    private fun reportFailure(error: Exception) {
        Log.w("GradeLabCamera", "Live camera preview failed", error)
        program = null
        image?.setOnFrameAvailableListener(null)
        failure()
    }
}

// SurfaceTexture includes HAL rotation/reflection and sampling crop. Retain just the crop;
// the same explicit, unmirrored rotation as the recorder is applied in our shader.
private fun cameraTextureBounds(matrix: FloatArray, out: FloatArray) {
    out[0] = matrix[12] + minOf(0f, matrix[0]) + minOf(0f, matrix[4])
    out[1] = matrix[13] + minOf(0f, matrix[1]) + minOf(0f, matrix[5])
    out[2] = abs(matrix[0]) + abs(matrix[4])
    out[3] = abs(matrix[1]) + abs(matrix[5])
}

private const val PreviewVertex = """
    attribute vec4 aPosition;
    varying vec2 vCoordinate;
    void main() {
        gl_Position = aPosition;
        vCoordinate = aPosition.xy * 0.5 + 0.5;
    }
"""

private const val PreviewFragment = """
    #extension GL_OES_EGL_image_external : require
    precision highp float;
    varying vec2 vCoordinate;
    uniform samplerExternalOES uCamera;
    uniform sampler2D uLook;
    uniform vec4 uAtlas;
    uniform vec4 uCameraBounds;
    uniform float uTurns;
    uniform float uStrength;
    uniform float uHlg, uP3;

    uniform vec2 uPixel, uCreative;
    uniform vec4 uPeaking;
    $LookAtlasSamplingShader
    $ViewerAssistShader

    const vec3 brightness = vec3(0.2126, 0.7152, 0.0722);

    vec3 displaySignal(vec3 signal) {
        if (uP3 > 0.5) {
            vec3 p3 = mix(signal / 12.92, pow((signal + 0.055) / 1.055, vec3(2.4)),
                step(vec3(0.04045), signal));
            vec3 rgb = clamp(mat3(1.22494, -0.042057, -0.019638,
                -0.22494, 1.042057, -0.078636, 0.0, 0.0, 1.098274) * p3, 0.0, 1.0);
            return mix(4.5 * rgb, 1.099 * pow(rgb, vec3(0.45)) - 0.099, step(vec3(0.018), rgb));
        }
        if (uHlg < 0.5) return signal;
        // Convert a 10-bit HLG camera preview to SDR ahead of the Rec.709 look and scopes.
        vec3 scene = mix(signal * signal / 3.0,
            (exp((signal - 0.55991073) / 0.17883277) + 0.28466892) / 12.0,
            step(vec3(0.5), signal));
        vec3 rgb = max(mat3(1.6605, -0.1246, -0.0182,
            -0.5876, 1.1329, -0.1006, -0.0728, -0.0083, 1.1187) * scene, 0.0);
        float y = dot(rgb, brightness);
        rgb *= 4.0 / (1.0 + 3.0 * y);
        rgb /= max(1.0, max(rgb.r, max(rgb.g, rgb.b)));
        return mix(4.5 * rgb, 1.099 * pow(rgb, vec3(0.45)) - 0.099, step(vec3(0.018), rgb));
    }

    vec3 creative(vec3 signal) {
        if (all(equal(uCreative, vec2(0.0)))) return signal;
        vec3 linear = mix(signal / 4.5, pow((signal + 0.099) / 1.099, vec3(1.0/0.45)), step(vec3(0.081), signal));
        float peak = max(linear.r, max(linear.g, linear.b));
        float low = min(linear.r, min(linear.g, linear.b));
        float chroma = clamp((peak - low) / max(peak, 0.0001), 0.0, 1.0);
        float scale = (1.0 + uCreative.x) * (1.0 + uCreative.y * (1.0 - chroma) * 0.75);
        linear = max(mix(vec3(dot(linear, brightness)), linear, scale), 0.0);
        return mix(4.5 * linear, 1.099 * pow(linear, vec3(0.45)) - 0.099, step(vec3(0.018), linear));
    }

    float cameraLuma(vec2 uv) {
        return dot(displaySignal(texture2D(uCamera, uv).rgb), brightness);
    }

    vec2 rawCoordinate(vec2 uv) {
        if (uTurns == 1.0) return vec2(1.0 - uv.y, uv.x);
        if (uTurns == 2.0) return vec2(1.0) - uv;
        if (uTurns == 3.0) return vec2(uv.y, 1.0 - uv.x);
        return uv;
    }

    void main() {
        vec2 uv = rawCoordinate(vCoordinate);
        uv.y = 1.0 - uv.y;
        uv = uCameraBounds.xy + uv * uCameraBounds.zw;
        vec3 signal = displaySignal(texture2D(uCamera, uv).rgb);
        vec3 preview = uStrength > 0.0 ? mix(signal, lookupLook(uLook, uAtlas, signal), uStrength) : signal;
        preview = applyViewerAssist(creative(preview));
        if (uPeaking.a >= 0.0) {
            float dx = cameraLuma(uv + vec2(uPixel.x, 0.0)) - cameraLuma(uv - vec2(uPixel.x, 0.0));
            float dy = cameraLuma(uv + vec2(0.0, uPixel.y)) - cameraLuma(uv - vec2(0.0, uPixel.y));
            float floor = mix(0.18, 0.045, uPeaking.a);
            preview = mix(preview, uPeaking.rgb, smoothstep(floor, floor * 1.7, length(vec2(dx, dy))) * 0.88);
        }
        gl_FragColor = vec4(preview, 1.0);
    }
"""
