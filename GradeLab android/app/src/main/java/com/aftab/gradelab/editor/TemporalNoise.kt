package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import kotlin.math.roundToInt

// Keep the current frame as well as the widest history window so a redraw
// can use the same four neighbors as the original five-frame render.
private const val CachedNoiseFrames = 5
private const val MaxNoiseFrameGapUs = 160_000L

internal fun GradeSettings.usesTemporalNoise() =
    FinishControl.TemporalLuma.value(this) + FinishControl.TemporalChroma.value(this) > 0f

internal fun GradeSettings.historyFrames(): Int = when (FinishControl.TemporalFrames.value(this).roundToInt()) {
    2 -> 1
    5 -> 4
    else -> 2
}

internal fun GradeSettings.noiseLookAhead(): Int = when (historyFrames()) {
    1 -> 0
    4 -> 2
    else -> 1
}

internal fun VideoClip.mayUseTemporalNoise() = grade.usesTemporalNoise() ||
    animation.tracks.keys.any { it == FinishControl.TemporalLuma || it == FinishControl.TemporalChroma }

internal fun VideoClip.mayUseCenteredNoise() = mayUseTemporalNoise() &&
    (grade.noiseLookAhead() > 0 || FinishControl.TemporalFrames in animation.tracks)

internal data class NoiseInputFrame(val texture: Int, val timeUs: Long)

@UnstableApi
internal class TemporalNoise(private val hdr: Boolean) : AutoCloseable {
    private val program = GlProgram(GradeProgram.VERTEX, Fragment).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private data class Surface(val texture: Int, val buffer: Int)
    private data class Recorded(val texture: Surface, val time: Long)
    private val framebuffer = IntArray(1)
    private val viewport = IntArray(4)
    private val archive = ArrayDeque<Recorded>(CachedNoiseFrames)
    private val slots = ArrayDeque<Surface>(CachedNoiseFrames)
    private var output: Surface? = null
    private var motionNear: Surface? = null
    private var motionFar: Surface? = null
    private var width = 0
    private var height = 0
    private var motionStep = 16
    private var last = Long.MIN_VALUE

    fun draw(
        input: Int, w: Int, h: Int, timeUs: Long, grade: GradeSettings,
        centered: Boolean = false, future: List<NoiseInputFrame> = emptyList(),
    ): Int {
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, framebuffer, 0)
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
        try {
            val step = grade.noiseQuality.motionStep(maxOf(w, h))
            if (step != motionStep) {
                // History textures are independent of the motion grid. Keep them for paused redraws.
                releaseMotion()
                motionStep = step
            }
            if (width != w || height != h) {
                releaseSurfaces()
                width = w
                height = h
                output = surface(w, h)
                repeat(CachedNoiseFrames) { slots.addLast(surface(sampleWidth(), sampleHeight())) }
            }
            if (timeUs < last || (last != Long.MIN_VALUE && timeUs - last > MaxNoiseFrameGapUs)) reset()
            val ahead = if (centered) grade.noiseLookAhead() else 0
            val behind = grade.historyFrames() - ahead
            val past = archive.filter { it.time < timeUs }.take(behind)
            val following = future.take(ahead).takeWhile { it.timeUs > timeUs }
                .takeIf { it.firstOrNull()?.let { frame -> frame.timeUs - timeUs <= MaxNoiseFrameGapUs } == true }
                .orEmpty().let { frames ->
                    if (frames.size == 2 && frames[1].timeUs - frames[0].timeUs > MaxNoiseFrameGapUs) frames.take(1) else frames
                }
            val inputs = if (centered) {
                val pictures = past.mapIndexed { index, frame -> frame.texture.texture to index } +
                    following.mapIndexed { index, frame -> frame.texture to index }
                pictures.sortedBy { it.second }
            } else past.mapIndexed { index, frame -> frame.texture.texture to index }
            val destination = requireNotNull(output)
            if (inputs.isNotEmpty()) {
                val compensated = FinishControl.TemporalCompensation.value(grade) > 0f
                val near = if (compensated) motionNear ?: motionSurface().also { motionNear = it } else null
                val far = if (compensated && inputs.size > 2) motionFar ?: motionSurface().also { motionFar = it } else null
                if (near != null) {
                    bind(near, motionWidth(), motionHeight())
                    render(input, inputs, grade, findMotion = 1)
                }
                if (far != null) {
                    bind(far, motionWidth(), motionHeight())
                    render(input, inputs, grade, findMotion = 2)
                }
                bind(destination, w, h)
                render(input, inputs, grade, nearMap = near?.texture, farMap = far?.texture)
            }
            if (archive.firstOrNull()?.time != timeUs) {
                val slot = if (slots.isNotEmpty()) slots.removeFirst() else archive.removeLast().texture
                archive.addFirst(Recorded(slot, timeUs))
                bind(slot, sampleWidth(), sampleHeight())
                render(input, emptyList(), grade)
            }
            last = timeUs
            return if (inputs.isEmpty()) input else destination.texture
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer[0])
            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        }
    }

    fun reset() {
        while (archive.isNotEmpty()) slots.addLast(archive.removeFirst().texture)
        last = Long.MIN_VALUE
    }

    private fun render(
        input: Int, records: List<Pair<Int, Int>>, grade: GradeSettings,
        findMotion: Int = 0, nearMap: Int? = null, farMap: Int? = null,
    ) {
        fun strength(control: FinishControl) = control.value(grade) / 100f
        program.use()
        program.setFloatUniform("uFlip", 0f)
        program.setFloatUniform("uHdr", if (hdr) 1f else 0f)
        program.setFloatUniform("uCount", records.size.toFloat())
        program.setSamplerTexIdUniform("uCurrent", input, 0)
        for (index in 0..3) program.setSamplerTexIdUniform("uPrevious$index", records.getOrNull(index)?.first ?: input, index + 1)
        val weights = floatArrayOf(1f, .83f, .67f, .52f)
        program.setFloatsUniform("uWeights", FloatArray(4) { index -> records.getOrNull(index)?.let { weights[it.second] } ?: 0f })
        program.setFloatsUniform("uPixel", floatArrayOf(1f / sampleWidth(), 1f / sampleHeight()))
        program.setFloatsUniform("uTemporal", floatArrayOf(
            strength(FinishControl.TemporalLuma), strength(FinishControl.TemporalChroma),
            strength(FinishControl.TemporalMotion), strength(FinishControl.TemporalDetail),
        ))
        program.setFloatUniform("uFindMotion", findMotion.toFloat())
        program.setFloatUniform("uUseMotion", if (nearMap != null) 1f else 0f)
        program.setSamplerTexIdUniform("uMotionNear", nearMap ?: input, 5)
        program.setSamplerTexIdUniform("uMotionFar", farMap ?: input, 6)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun motionSurface() = surface(motionWidth(), motionHeight()).also { surface ->
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, surface.texture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
    }

    private fun motionWidth() = (width / motionStep).coerceAtLeast(1)
    private fun motionHeight() = (height / motionStep).coerceAtLeast(1)
    private fun sampleWidth() = (width / 3).coerceAtLeast(1)
    private fun sampleHeight() = (height / 3).coerceAtLeast(1)
    private fun bind(target: Surface, w: Int, h: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target.buffer)
        GLES20.glViewport(0, 0, w, h)
    }

    private fun surface(w: Int, h: Int): Surface {
        val texture = GlUtil.createTexture(w, h, hdr)
        return Surface(texture, GlUtil.createFboForTexture(texture))
    }

    private fun Surface.release() {
        GLES20.glDeleteFramebuffers(1, intArrayOf(buffer), 0)
        GlUtil.deleteTexture(texture)
    }

    private fun releaseMotion() {
        motionNear?.release()
        motionFar?.release()
        motionNear = null
        motionFar = null
    }

    private fun releaseSurfaces() {
        reset()
        slots.forEach { it.release() }
        slots.clear()
        output?.release()
        output = null
        releaseMotion()
    }

    override fun close() {
        releaseSurfaces()
        program.delete()
    }

    private companion object {
        const val Fragment = """
            precision highp float;
            varying vec2 vCoordinate;
            uniform sampler2D uCurrent, uPrevious0, uPrevious1, uPrevious2, uPrevious3, uMotionNear, uMotionFar;
            uniform float uCount, uFindMotion, uUseMotion;
            uniform vec2 uPixel;
            uniform vec4 uTemporal, uWeights;
            uniform float uHdr;
            $HdrWorkingShader
            vec3 noiseSignal(vec3 color) { return uHdr > 0.0 ? packHdr(color) : color; }
            vec3 noiseLuma() { return uHdr > 0.0 ? LUMA_2020 : LUMA_709; }
            float difference(vec3 a, vec3 b) {
                vec3 delta = abs(a - b);
                return dot(delta, noiseLuma());
            }
            bool inside(vec2 uv) {
                return all(greaterThanEqual(uv, uPixel)) && all(lessThanEqual(uv, 1.0 - uPixel));
            }

            float patchError(sampler2D frame, vec2 uv, vec3 center, vec3 dx, vec3 dy, float spread) {
                if (!inside(uv)) return 2.0;
                vec2 x = vec2(uPixel.x * spread, 0.0);
                vec2 y = vec2(0.0, uPixel.y * spread);
                vec3 mid = noiseSignal(texture2D(frame, uv).rgb);
                vec3 across = noiseSignal(texture2D(frame, uv + x).rgb) - noiseSignal(texture2D(frame, uv - x).rgb);
                vec3 down = noiseSignal(texture2D(frame, uv + y).rgb) - noiseSignal(texture2D(frame, uv - y).rgb);
                return 0.55 * difference(mid, center) + 0.225 * (difference(across, dx) + difference(down, dy));
            }

            vec2 search(sampler2D source, sampler2D target, vec2 uv, vec2 start, bool inverse) {
                vec2 shift = start;
                vec3 center = noiseSignal(texture2D(source, uv).rgb);
                for (int i = 0; i < 4; i++) {
                    if (inverse && i >= 2) break;
                    float step = inverse ? (i == 0 ? 2.0 : 1.0) : (i == 0 ? 8.0 : (i == 1 ? 4.0 : (i == 2 ? 2.0 : 1.0)));
                    float spread = step > 4.0 ? 2.5 : 1.0;
                    vec2 xoff = vec2(uPixel.x * spread, 0.0);
                    vec2 yoff = vec2(0.0, uPixel.y * spread);
                    vec3 dx = noiseSignal(texture2D(source, uv + xoff).rgb) - noiseSignal(texture2D(source, uv - xoff).rgb);
                    vec3 dy = noiseSignal(texture2D(source, uv + yoff).rgb) - noiseSignal(texture2D(source, uv - yoff).rgb);
                    vec2 origin = shift;
                    float best = patchError(target, uv + shift, center, dx, dy, spread);
                    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
                        if (x == 0 && y == 0) continue;
                        vec2 candidate = origin + vec2(float(x), float(y)) * uPixel * step;
                        float error = patchError(target, uv + candidate, center, dx, dy, spread) + 0.003;
                        if (error < best) {
                            shift = candidate;
                            best = error;
                        }
                    }
                }
                return shift;
            }

            vec2 motion(sampler2D frame, vec3 current) {
                if (!inside(vCoordinate)) return uPixel * -16.0;
                if (difference(noiseSignal(texture2D(frame, vCoordinate).rgb), current) < 0.018)
                    return vec2(0.0);
                vec2 shift = search(uCurrent, frame, vCoordinate, vec2(0.0), false);
                vec2 destination = vCoordinate + shift;
                if (!inside(destination)) return uPixel * -16.0;
                vec2 reverse = search(frame, uCurrent, destination, -shift, true);
                if (length((shift + reverse) / uPixel) > 1.75) return uPixel * -16.0;
                return shift;
            }

            vec4 history(sampler2D frame, vec3 current, vec2 shift) {
                if (any(lessThan(shift / uPixel, vec2(-15.5))) || !inside(vCoordinate + shift)) return vec4(0.0);
                vec3 nearest = noiseSignal(texture2D(frame, vCoordinate + shift).rgb);
                float error = difference(nearest, current);
                float maximum = mix(0.035, 0.17, uTemporal.z) * mix(1.0, 0.55, uTemporal.w);
                float confidence = 1.0 - smoothstep(maximum * 0.15, maximum, error);
                return vec4(nearest * confidence, confidence);
            }
            void main() {
                vec4 inputColor = texture2D(uCurrent, vCoordinate);
                if (uCount == 0.0) {
                    gl_FragColor = inputColor;
                    return;
                }
                vec3 inputRgb = noiseSignal(inputColor.rgb);
                if (uFindMotion > 0.0) {
                    vec2 first = uFindMotion < 1.5 ? motion(uPrevious0, inputRgb) : motion(uPrevious2, inputRgb);
                    vec2 second = vec2(0.0);
                    if (uFindMotion < 1.5 && uCount > 1.0) second = motion(uPrevious1, inputRgb);
                    if (uFindMotion > 1.5 && uCount > 3.0) second = motion(uPrevious3, inputRgb);
                    gl_FragColor = vec4(first, second) / uPixel.xyxy / 32.0 + 0.5;
                    return;
                }
                vec4 near = vec4(0.0);
                vec4 far = vec4(0.0);
                if (uUseMotion > 0.0) {
                    near = (texture2D(uMotionNear, vCoordinate) - 0.5) * 32.0 * uPixel.xyxy;
                    if (uCount > 2.0) far = (texture2D(uMotionFar, vCoordinate) - 0.5) * 32.0 * uPixel.xyxy;
                }
                vec4 sum = vec4(inputRgb, 1.0) + history(uPrevious0, inputRgb, near.xy) * uWeights.x;
                if (uCount > 1.0) sum += history(uPrevious1, inputRgb, near.zw) * uWeights.y;
                if (uCount > 2.0) sum += history(uPrevious2, inputRgb, far.xy) * uWeights.z;
                if (uCount > 3.0) sum += history(uPrevious3, inputRgb, far.zw) * uWeights.w;
                vec3 average = sum.rgb / sum.a;
                float inputLuma = dot(inputRgb, noiseLuma());
                float averageLuma = dot(average, noiseLuma());
                float y = mix(inputLuma, averageLuma, uTemporal.x);
                vec3 chroma = mix(inputRgb - inputLuma, average - averageLuma, uTemporal.y);
                vec3 outputColor = uHdr > 0.0 ? unpackHdr(y + chroma) : clamp(y + chroma, 0.0, 1.0);
                gl_FragColor = vec4(outputColor, inputColor.a);
            }
        """
    }
}
