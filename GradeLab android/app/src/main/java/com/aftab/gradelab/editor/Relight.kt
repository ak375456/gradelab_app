package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.core.graphics.scale
import com.aftab.gradelab.R
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class LightKind(val label: Int) {
    Directional(R.string.relight_directional), Point(R.string.relight_point), Spot(R.string.relight_spot),
}

internal data class SceneLight(
    val id: String = UUID.randomUUID().toString(),
    val kind: LightKind = LightKind.Directional,
    val enabled: Boolean = true,
    val x: Float = .7f,
    val y: Float = .25f,
    val azimuth: Float = 35f,
    val elevation: Float = 35f,
    val intensity: Float = .45f,
    val warmth: Float = 0f,
    val distance: Float = .7f,
    val radius: Float = .45f,
    val softness: Float = .5f,
    val exposure: Float = 1f,
) {
    val contributesLight get() = enabled && intensity != 0f && exposure > 0f

    // One stop preserves the original lighting response for existing projects.
    fun uniform() = floatArrayOf(kind.ordinal.toFloat(),
        if (contributesLight) intensity * (2f.pow(exposure) - 1f) else 0f, x, y)
    fun geometry() = floatArrayOf(azimuth, elevation, distance, radius)
    fun tone() = floatArrayOf(warmth, softness)
}

internal data class RelightSettings(
    val analysis: String? = null,
    val lights: List<SceneLight> = emptyList(),
    val strength: Float = 1f,
    val highlightProtection: Float = 1f,
    val blackProtection: Float = 1f,
    val form: Float = .65f,
    val enabled: Boolean = true,
) {
    val isLightingActive get() = enabled && strength > 0f && lights.any(SceneLight::contributesLight)
}

internal val RelightExposureRange = 0f..4f

internal fun VideoClip.withRelight(settings: RelightSettings): VideoClip {
    val updated = copy(grade = grade.copy(relight = settings))
    val removed = grade.relight.lights.map(SceneLight::id).toSet() - settings.lights.map(SceneLight::id).toSet()
    if (removed.isEmpty()) return updated
    return updated.copy(animation = animation.copy(tracks = animation.tracks.filterKeys {
        it !is RelightLightProperty || it.lightId !in removed
    }))
}

internal fun VideoClip.usedRelightAnalysis(): String? {
    val settings = grade.relight
    val analysis = settings.analysis ?: return null
    if (!settings.enabled || settings.strength <= 0f) return null
    return analysis.takeIf {
        settings.lights.any { light ->
            if (!light.enabled) return@any false
            fun active(field: RelightField): Boolean {
                val property = RelightLightProperty(light.id, field)
                val frames = animation.frames(property)
                if (frames.isEmpty()) return field.read(light) != 0f
                return (animation.value(property, startMs) ?: 0f) != 0f ||
                    (animation.value(property, endMs - 1) ?: 0f) != 0f ||
                    frames.any { it.sourceMs in startMs until endMs && (it.value as AnimationValue.Number).value != 0f }
            }
            active(RelightField.Intensity) && active(RelightField.Exposure)
        }
    }
}

internal const val MaxSceneLights = 4
internal const val DepthWidth = 96
internal const val DepthHeight = 56
internal const val DepthBytes = DepthWidth * DepthHeight * 2
private const val MaxDepthFrames = 720

internal data class DepthFrame(val id: String, val index: Int, val data: ByteArray, val offset: Int)

internal class RelightStore(context: Context) {
    private val directory = File(context.noBackupFilesDir, "relight")
    private data class Archive(val start: Long, val interval: Long, val count: Int, val bytes: ByteArray)
    private val archives = object : LruCache<String, Archive>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Archive) = value.bytes.size
    }

    fun frame(id: String, sourceMs: Long): DepthFrame? {
        val archive = archives.get(id) ?: read(id)?.also { archives.put(id, it) } ?: return null
        val index = ((sourceMs - archive.start).toDouble() / archive.interval).roundToLong()
            .coerceIn(0L, archive.count - 1L).toInt()
        return DepthFrame(id, index, archive.bytes, index * DepthBytes)
    }

    private fun read(id: String): Archive? = runCatching {
        UUID.fromString(id)
        DataInputStream(File(directory, "$id.depth").inputStream().buffered()).use { stream ->
            val start = stream.readLong()
            val interval = stream.readLong()
            val count = stream.readInt()
            require(start >= 0 && interval > 0 && count in 1..MaxDepthFrames)
            Archive(start, interval, count, ByteArray(count * DepthBytes).also { stream.readFully(it) })
        }
    }.getOrNull()

    suspend fun analyze(
        context: Context, uri: Uri, duration: Long, high: Boolean, progress: (Int) -> Unit,
    ): String {
        val step = maxOf(if (high) 67L else 125L, (duration + MaxDepthFrames - 1) / MaxDepthFrames)
        val count = ((duration + step - 1) / step).toInt().coerceIn(1, MaxDepthFrames)
        check(directory.isDirectory || directory.mkdirs())
        val id = UUID.randomUUID().toString()
        val pending = File(directory, "$id.partial")
        var decoded = 0
        try {
            val estimator = SceneGeometry()
            val bytes = ByteArray(DepthBytes)
            DataOutputStream(pending.outputStream().buffered()).use { stream ->
                stream.writeLong(0L)
                stream.writeLong(step)
                stream.writeInt(count)
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(context, uri)
                    val bitmapParams = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                    for (index in 0 until count) {
                        currentCoroutineContext().ensureActive()
                        val frame = retriever.getScaledFrameAtTime(index * step * 1000,
                            MediaMetadataRetriever.OPTION_CLOSEST, 192, 192, bitmapParams)
                        if (frame != null) {
                            try {
                                estimator.estimate(frame, bytes)
                                decoded++
                            } finally {
                                frame.recycle()
                            }
                        } else estimator.clearHistory()
                        stream.write(bytes)
                        progress((index + 1) * 100 / count)
                    }
                }
            }
            check(decoded > 0)
            check(pending.renameTo(File(directory, "$id.depth")))
            read(id)?.also { archives.put(id, it) }
            return id
        } finally {
            pending.delete()
        }
    }
}

private class SceneGeometry {
    private val pixels = IntArray(DepthWidth * DepthHeight)
    private val previous = FloatArray(pixels.size)
    private val depth = FloatArray(pixels.size)
    private val detector = runCatching { FaceDetector(DepthWidth, DepthHeight, 3) }.getOrNull()
    private val faces = arrayOfNulls<FaceDetector.Face>(3)
    private var previousLuma: FloatArray? = null
    private val previousPixels = IntArray(pixels.size)

    fun clearHistory() { previousLuma = null }

    fun estimate(bitmap: Bitmap, output: ByteArray) {
        val scaled = bitmap.scale(DepthWidth, DepthHeight)
        scaled.getPixels(pixels, 0, DepthWidth, 0, 0, DepthWidth, DepthHeight)
        val hints = runCatching {
            val rgb = requireNotNull(scaled.copy(Bitmap.Config.RGB_565, false))
            try {
                faces.fill(null)
                val found = detector?.findFaces(rgb, faces) ?: 0
                faces.take(found).filterNotNull().filter { it.confidence() >= .45f }.map { face ->
                    val center = android.graphics.PointF()
                    face.getMidPoint(center)
                    floatArrayOf(center.x, center.y, face.eyesDistance().coerceAtLeast(2f))
                }
            } finally {
                rgb.recycle()
            }
        }.getOrDefault(emptyList())
        if (scaled !== bitmap) scaled.recycle()
        val luminance = FloatArray(pixels.size) { colorLuma(pixels[it]) }
        val prior = previousLuma
        val shift = prior?.let { registerDepthFrame(luminance, it) }
        val flow = if (shift == null) null else OpticalFlow(pixels, previousPixels, DepthWidth, DepthHeight,
            OpticalFlowQuality.High, localDepthGrid = true)
        val displacements = flow?.consistentDisplacements()
        previousLuma = luminance
        pixels.copyInto(previousPixels)
        val border = luminance.take(DepthWidth).sorted().let { it[it.size / 2] }
        for (index in pixels.indices) {
            val px = index % DepthWidth + .5f
            val py = index / DepthWidth + .5f
            val x = px / DepthWidth
            val y = py / DepthHeight
            val centerWeight = exp(-((x - .5f) * (x - .5f) * 8f + (y - .57f) * (y - .57f) * 6f))
            val salience = abs(luminance[index] - border).coerceAtMost(.6f) * centerWeight
            val faces = hints.maxOfOrNull { face ->
                val dx = (px - face[0]) / (face[2] * 1.3f)
                val dy = (py - face[1] - face[2] * .2f) / (face[2] * 1.65f)
                exp(-1.7f * (dx * dx + dy * dy))
            } ?: 0f
            val estimate = (.18f + .26f * y + salience * .28f + faces * .57f).coerceIn(0f, 1f)
            val local = if (flow == null || displacements == null) null else
                displacements[(index / DepthWidth / flow.step) * flow.fieldWidth + index % DepthWidth / flow.step]
            val priorX = index % DepthWidth + (local?.x?.roundToInt() ?: shift?.first ?: 0)
            val priorY = index / DepthWidth + (local?.y?.roundToInt() ?: shift?.second ?: 0)
            if (prior != null && shift != null && priorX in 0 until DepthWidth && priorY in 0 until DepthHeight) {
                val sample = priorY * DepthWidth + priorX
                val weight = (if (local != null) .65f else .32f) *
                    (1f - abs(luminance[index] - prior[sample]) / .09f).coerceIn(0f, 1f)
                depth[index] = estimate * (1f - weight) + previous[sample] * weight
            } else depth[index] = estimate
            val confidence = (.22f + .35f * salience + .70f * faces).coerceIn(0f, 1f)
            output[index * 2 + 1] = (confidence * 255f).roundToInt().toByte()
        }
        for (y in 0 until DepthHeight) for (x in 0 until DepthWidth) {
            val at = y * DepthWidth + x
            var sum = depth[at]
            var total = 1f
            for (dy in -1..1) for (dx in -1..1) {
                if (kotlin.math.abs(dx) + kotlin.math.abs(dy) != 1) continue
                val nx = (x + dx).coerceIn(0, DepthWidth - 1)
                val ny = (y + dy).coerceIn(0, DepthHeight - 1)
                val neighbor = ny * DepthWidth + nx
                val weight = .25f * (1f - abs(luminance[at] - luminance[neighbor]) / .15f).coerceIn(0f, 1f)
                sum += depth[neighbor] * weight
                total += weight
            }
            val depth = (sum / total).coerceIn(0f, 1f)
            previous[at] = depth
            output[at * 2] = (depth * 255f).roundToInt().toByte()
        }
    }

    private fun colorLuma(color: Int): Float =
        (.2126f * (color ushr 16 and 255) + .7152f * (color ushr 8 and 255) + .0722f * (color and 255)) / 255f
}


/** Align the previous depth estimates using the image itself. Reject scene cuts and large jumps. */
internal fun registerDepthFrame(current: FloatArray, previous: FloatArray): Pair<Int, Int>? {
    var best = .12f
    var shift: Pair<Int, Int>? = null
    for (dy in -4..4) for (dx in -6..6) {
        var error = 0f
        var samples = 0
        for (y in 5 until DepthHeight - 5 step 4) for (x in 7 until DepthWidth - 7 step 4) {
            error += abs(current[y * DepthWidth + x] - previous[(y + dy) * DepthWidth + x + dx])
            samples++
        }
        val score = error / samples + (abs(dx) + abs(dy)) * .0015f
        if (score < best) {
            best = score
            shift = dx to dy
        }
    }
    return shift
}
