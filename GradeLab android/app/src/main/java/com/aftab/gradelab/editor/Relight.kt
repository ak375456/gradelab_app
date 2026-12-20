package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.PowerManager
import android.util.LruCache
import androidx.core.graphics.scale
import com.aftab.gradelab.R
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
    val name: String = "",
    val maskId: String? = null,
    val filter: Int = -1,
    val tint: Float = 0f,
    val spotReach: Float = radius,
    val falloff: Float = .5f,
    val feather: Float = .5f,
    val aimX: Float? = null,
    val aimY: Float? = null,
    val shadowResponse: Float = 0f,
    val specular: Float = 0f,
    val roughness: Float = .6f,
    val lightWrap: Float = 0f,
    val temperature: Float? = null,
) {
    val contributesLight get() = enabled && intensity != 0f && exposure > 0f

    // One stop preserves the original lighting response for existing projects.
    fun uniform() = floatArrayOf(kind.ordinal.toFloat(),
        if (contributesLight) intensity * (2f.pow(exposure) - 1f) else 0f, x, y)
    fun geometry() = spotAngles().let { floatArrayOf(it.x, it.y, distance, radius) }
    fun tone() = floatArrayOf(softness, falloff, feather, lightWrap)

    val kelvin get() = temperature ?: warmthKelvin(warmth)

    fun colorGain(hdr: Boolean = false): FloatArray {
        // Preserve the original gains of pre-temperature projects until edited.
        if (temperature != null || warmth == 0f) {
            val rgb = lightColor(kelvin, tint, filter, hdr)
            return floatArrayOf(rgb[0], rgb[1], rgb[2], if (kind == LightKind.Spot) spotReach else radius)
        }
        fun channel(shift: Int) = ((filter ushr shift and 255) / 255f).pow(2.2f)
        return floatArrayOf(
            channel(16) * (1f + .25f * warmth) * (1f + .16f * tint),
            channel(8) * (1f + .03f * warmth) * (1f - .22f * tint),
            channel(0) * (1f - .27f * warmth) * (1f + .16f * tint),
            if (kind == LightKind.Spot) spotReach else radius,
        )
    }
}

internal data class RelightSettings(
    val analysis: String? = null,
    val lights: List<SceneLight> = emptyList(),
    val strength: Float = 1f,
    val highlightProtection: Float = 1f,
    val blackProtection: Float = 1f,
    val form: Float = .65f,
    val enabled: Boolean = true,
    val highQuality: Boolean = false,
) {
    val isLightingActive get() = enabled && strength > 0f && lights.any(SceneLight::contributesLight)
}

internal val RelightExposureRange = 0f..4f

internal fun VideoClip.withRelight(settings: RelightSettings): VideoClip {
    val bounded = settings.copy(lights = settings.lights.take(MaxSceneLights))
    val updated = copy(grade = grade.copy(relight = bounded))
    val removed = grade.relight.lights.map(SceneLight::id).toSet() - bounded.lights.map(SceneLight::id).toSet()
    if (removed.isEmpty()) return updated
    return updated.copy(animation = animation.copy(tracks = animation.tracks.filterKeys {
        it.relightId !in removed
    }))
}

internal fun VideoClip.duplicateRelightLight(id: String, copyId: String): VideoClip {
    val scene = grade.relight
    if (scene.lights.size >= MaxSceneLights || scene.lights.any { it.id == copyId }) return this
    val light = scene.lights.find { it.id == id } ?: return this
    val duplicate = light.copy(id = copyId, name = "",
        x = (light.x + .04f).coerceAtMost(1f), y = (light.y + .04f).coerceAtMost(1f),
        azimuth = if (light.kind == LightKind.Directional) (light.azimuth + 12f).coerceAtMost(180f) else light.azimuth)
    val tracks = animation.tracks.filterKeys { it.relightId == id }.mapKeys { (key, _) ->
        when (key) {
            is RelightLightProperty -> key.copy(lightId = copyId)
            is RelightFilter -> key.copy(lightId = copyId)
            else -> key
        }
    }
    return withRelight(scene.copy(lights = scene.lights + duplicate))
        .copy(animation = animation.copy(tracks = animation.tracks + tracks))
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

internal const val MaxSceneLights = 6
// Original archives had a fixed grid and no dimensions in the header.
internal const val DepthWidth = 96
internal const val DepthHeight = 56
private const val MaxDepthFrames = 720
private const val SizedDepthHeader = -2L
private const val ProgressiveHeader = -3L
private const val CoverageOffset = 28L

internal fun depthKey(assetId: String, high: Boolean, version: Int = 4) =
    UUID.nameUUIDFromBytes("depth-v$version:$assetId:$high".toByteArray()).toString()

internal fun depthCacheKeys(assetId: String) = listOf(false, true).flatMap { high ->
    listOf(depthKey(assetId, high), depthKey(assetId, high, version = 3))
}

internal data class DepthWindow(val duration: Long, val high: Boolean, val start: Long, val end: Long) {
    val interval = if (high) 67L else 125L
    val count = ((duration - 1).coerceAtLeast(0) / interval + 1).coerceAtMost(2_000_000).toInt()
    fun index(ms: Long) = (ms.toDouble() / interval).roundToInt().coerceIn(0, count - 1)
    val range = index(start)..index(maxOf(start, end - 1))
    fun missing(done: ByteArray, playhead: Long): List<IntRange> = buildList {
        val cursor = index(playhead).coerceIn(range)
        fun collect(span: IntRange) {
            var first = span.first
            for (i in span) if (done[i].toInt() != 0) {
                if (first < i) add(first until i)
                first = i + 1
            }
            if (first <= span.last) add(first..span.last)
        }
        collect(cursor..range.last)
        collect(range.first until cursor)
    }
}

internal fun VideoClip.depthWindow(asset: VideoAsset, high: Boolean) = DepthWindow(
    asset.durationMs, high, freezeSourceMs ?: startMs, freezeSourceMs?.plus(1) ?: endMs,
)

internal data class DepthSize(val width: Int, val height: Int) {
    val bytes get() = width * height * 2
}

internal fun depthSize(width: Int, height: Int, high: Boolean): DepthSize {
    val edge = if (high) 384 else 224
    val scale = edge.toFloat() / maxOf(width, height, 1)
    fun dimension(value: Int) = ((value * scale / 2).roundToInt() * 2).coerceIn(16, edge)
    return DepthSize(dimension(width), dimension(height))
}

internal data class DepthFrame(
    val id: String, val index: Int, val data: ByteArray, val offset: Int,
    val width: Int = DepthWidth, val height: Int = DepthHeight,
)

internal data class DepthArchive(
    val file: File, val start: Long, val interval: Long, val count: Int, val size: DepthSize, val header: Long,
    val coverage: ByteArray? = null,
) {
    fun indexAt(sourceMs: Long) = ((sourceMs - start).toDouble() / interval).roundToLong()
        .coerceIn(0L, count - 1L).toInt()

    fun frame(index: Int): DepthFrame = RandomAccessFile(file, "r").use { stream ->
        require(index in 0 until count && coverage?.get(index)?.toInt() != 0)
        stream.seek(header + index.toLong() * size.bytes)
        val bytes = ByteArray(size.bytes)
        stream.readFully(bytes)
        DepthFrame(file.nameWithoutExtension, index, bytes, 0, size.width, size.height)
    }
}

internal fun readDepthArchive(file: File): DepthArchive = RandomAccessFile(file, "r").use { stream ->
    val marker = stream.readLong()
    val interval = stream.readLong()
    val count = stream.readInt()
    val progressive = marker == ProgressiveHeader
    require((marker >= 0 || marker == SizedDepthHeader || progressive) && interval > 0)
    require(count in 1..(if (progressive) 2_000_000 else MaxDepthFrames))
    val size = if (marker < 0) DepthSize(stream.readInt(), stream.readInt())
        else DepthSize(DepthWidth, DepthHeight)
    require(size.width in 16..384 && size.height in 16..384)
    val coverage = if (progressive) ByteArray(count).also { stream.readFully(it) } else null
    val header = stream.filePointer
    require(stream.length() == header + count.toLong() * size.bytes)
    DepthArchive(file, marker.coerceAtLeast(0), interval, count, size, header, coverage)
}

internal suspend fun awaitRelightTemperature(
    status: () -> Int, paused: (Boolean) -> Unit, wait: suspend (Long) -> Unit = { delay(it) },
) {
    var level = status()
    if (level >= PowerManager.THERMAL_STATUS_CRITICAL) {
        paused(true)
        try {
            while (level >= PowerManager.THERMAL_STATUS_CRITICAL) {
                wait(1000L)
                level = status()
            }
        } finally {
            paused(false)
        }
    }
    if (level >= PowerManager.THERMAL_STATUS_SEVERE) wait(120L)
}

internal class RelightStore(context: Context) {
    private val directory = File(context.noBackupFilesDir, "relight")
    private val archives = LruCache<String, DepthArchive>(32)
    // Keep a playback window in memory even when the full analysis is hundreds of MB.
    private val frames = object : LruCache<Pair<String, Int>, DepthFrame>(12 * 1024 * 1024) {
        override fun sizeOf(key: Pair<String, Int>, value: DepthFrame) = value.data.size
    }

    fun frame(id: String, sourceMs: Long): DepthFrame? = runCatching {
        val archive = archives.get(id) ?: run {
            UUID.fromString(id)
            readDepthArchive(File(directory, "$id.depth")).also { archives.put(id, it) }
        }
        val key = id to archive.indexAt(sourceMs)
        frames.get(key) ?: archive.frame(key.second).also { frames.put(key, it) }
    }.getOrNull()

    private val writer = Mutex()

    fun coverage(asset: VideoAsset, clip: VideoClip, high: Boolean): Int {
        val window = clip.depthWindow(asset, high)
        val archive = runCatching { readDepthArchive(File(directory, "${depthKey(asset.id, high)}.depth")) }.getOrNull()
        val done = archive?.coverage ?: return 0
        if (done.size != window.count) return 0
        val filled = window.range.count { done[it].toInt() != 0 }
        return if (filled == 0) 0 else (filled * 100 / window.range.count()).coerceAtLeast(1)
    }

    suspend fun clear(assetId: String) = writer.withLock {
        for (id in depthCacheKeys(assetId)) {
            val file = File(directory, "$id.depth")
            check(!file.exists() || file.delete())
            archives.remove(id)
            frames.snapshot().keys.filter { it.first == id }.forEach { frames.remove(it) }
        }
    }

    suspend fun analyze(
        context: Context, uri: Uri, duration: Long, size: DepthSize, high: Boolean,
        assetId: String? = null, window: DepthWindow = DepthWindow(duration, high, 0, duration),
        playhead: Long = window.start, paused: (Boolean) -> Unit, progress: (Int) -> Unit,
    ): String = writer.withLock {
        check(directory.isDirectory || directory.mkdirs())
        val id = assetId?.let { depthKey(it, high) } ?: UUID.randomUUID().toString()
        val file = File(directory, "$id.depth")
        val step = window.interval
        val count = window.count
        var complete = false
        try {
            val existing = runCatching { readDepthArchive(file) }.getOrNull()
            if (existing?.coverage == null || existing.count != count || existing.size != size || existing.interval != step) {
                RandomAccessFile(file, "rw").use { out ->
                    out.setLength(0)
                    out.writeLong(ProgressiveHeader)
                    out.writeLong(step)
                    out.writeInt(count)
                    out.writeInt(size.width)
                    out.writeInt(size.height)
                    // Sparse sample slots allow disjoint trims to share a source without decoding gaps.
                    out.setLength(CoverageOffset + count + count.toLong() * size.bytes)
                }
            }
            val archive = readDepthArchive(file)
            val done = requireNotNull(archive.coverage)
            archives.put(id, archive)
            val power = context.getSystemService(PowerManager::class.java)
            val total = window.range.count()
            var filled = window.range.count { done[it].toInt() != 0 }
            var percent = -1
            fun report() {
                val value = filled * 100 / total
                if (value != percent) { progress(value); percent = value }
            }
            if (filled > 0) report()
            RandomAccessFile(file, "rw").use { out ->
                val estimator = SceneGeometry(size.width, size.height)
                val bytes = ByteArray(size.bytes)
                for (span in window.missing(done, playhead)) {
                    estimator.clearHistory()
                    var index = span.first
                    suspend fun beforeSample() {
                        currentCoroutineContext().ensureActive()
                        awaitRelightTemperature({ power?.currentThermalStatus ?: 0 }, paused)
                    }
                    suspend fun writeSample(frame: Bitmap) {
                        estimator.estimate(frame, bytes)
                        out.seek(archive.header + index.toLong() * size.bytes)
                        out.write(bytes)
                        // Publish only complete frames. Cancellation leaves a resumable archive.
                        out.seek(CoverageOffset + index)
                        out.writeByte(1)
                        done[index] = 1
                        index++
                        filled++
                        report()
                    }
                    decodeRelightFrames(context, uri, size, span.count(), step, index * step, ::beforeSample) { writeSample(it) }
                    if (index <= span.last) MediaMetadataRetriever().use { retriever ->
                        retriever.setDataSource(context, uri)
                        val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                        while (index <= span.last) {
                            beforeSample()
                            val frame = requireNotNull(retriever.getScaledFrameAtTime(index * step * 1000,
                                MediaMetadataRetriever.OPTION_CLOSEST, size.width, size.height, params))
                            try { writeSample(frame) } finally { frame.recycle() }
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            complete = true
            id
        } finally {
            if (!complete && assetId == null) {
                archives.remove(id)
                file.delete()
            }
        }
    }
}

private class SceneGeometry(private val width: Int, private val height: Int) {
    private var pixels = IntArray(width * height)
    private var previousPixels = IntArray(pixels.size)
    private var luminance = FloatArray(pixels.size)
    private var previousLuma = FloatArray(pixels.size)
    private var hasHistory = false
    private val borderSamples = FloatArray(2 * (width + height))
    private val centerWeight = FloatArray(pixels.size) { at ->
        val x = (at % width + .5f) / width - .5f
        val y = (at / width + .5f) / height - .57f
        exp(-(x * x * 8f + y * y * 6f))
    }
    private val previous = FloatArray(pixels.size)
    private val depth = FloatArray(pixels.size)
    private val detector = runCatching { FaceDetector(width, height, 3) }.getOrNull()
    private val faces = arrayOfNulls<FaceDetector.Face>(3)

    fun clearHistory() { hasHistory = false }

    private fun faceHints(scaled: Bitmap): List<FloatArray> {
        val finder = detector ?: return emptyList()
        return runCatching {
            val rgb = requireNotNull(scaled.copy(Bitmap.Config.RGB_565, false))
            try {
                faces.fill(null)
                val found = finder.findFaces(rgb, faces)
                faces.take(found).filterNotNull().filter { it.confidence() >= .45f }.map { face ->
                    val center = android.graphics.PointF()
                    face.getMidPoint(center)
                    floatArrayOf(center.x, center.y, face.eyesDistance().coerceAtLeast(2f))
                }
            } finally {
                rgb.recycle()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun estimate(bitmap: Bitmap, output: ByteArray) {
        val scaled = if (bitmap.width == width && bitmap.height == height) bitmap else bitmap.scale(width, height)
        try {
            scaled.getPixels(pixels, 0, width, 0, 0, width, height)
            // Face detection reads the bitmap. Motion estimation uses a separate pixel
            // array, so they can overlap without queuing extra frames or sharing writes.
            coroutineScope {
                val hints = async(Dispatchers.Default) { faceHints(scaled) }
                for (i in pixels.indices) luminance[i] = colorLuma(pixels[i])
                val shift = if (hasHistory) registerDepthFrame(luminance, previousLuma, width, height) else null
                val flow = if (shift == null) null else OpticalFlow(pixels, previousPixels, width, height,
                    OpticalFlowQuality.High)
                fuseDepth(hints.await(), shift, flow, output)
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun fuseDepth(
        hints: List<FloatArray>, shift: Pair<Int, Int>?, flow: OpticalFlow?, output: ByteArray,
    ) {
        val displacements = flow?.consistentDisplacements()
        val step = flow?.step ?: width
        val columns = flow?.fieldWidth ?: 0
        // A full perimeter is less sensitive to a bright sky or a letterbox bar.
        luminance.copyInto(borderSamples, endIndex = width)
        luminance.copyInto(borderSamples, width, luminance.size - width)
        for (y in 0 until height) {
            borderSamples[2 * width + y * 2] = luminance[y * width]
            borderSamples[2 * width + y * 2 + 1] = luminance[(y + 1) * width - 1]
        }
        borderSamples.sort()
        val border = borderSamples[borderSamples.size / 2]
        for (row in 0 until height) {
            val py = row + .5f
            val base = .18f + .26f * (py / height)
            val motionRow = row / step * columns
            for (col in 0 until width) {
                val index = row * width + col
                val salience = abs(luminance[index] - border).coerceAtMost(.6f) * centerWeight[index]
                var faces = 0f
                for (i in hints.indices) {
                    val face = hints[i]
                    val dx = (col + .5f - face[0]) / (face[2] * 1.3f)
                    val dy = (py - face[1] - face[2] * .2f) / (face[2] * 1.65f)
                    faces = maxOf(faces, exp(-1.7f * (dx * dx + dy * dy)))
                }
                val local = displacements?.get(motionRow + col / step)
                // Only consistent local motion relative to the global shift adds a near cue.
                val parallax = if (local != null && shift != null) {
                    val dx = local.x - shift.first
                    val dy = local.y - shift.second
                    ((dx * dx + dy * dy - 1f) / 24f).coerceIn(0f, 1f) * centerWeight[index]
                } else 0f
                val estimate = (base + salience * .28f + faces * .57f + parallax * .14f).coerceIn(0f, 1f)
                val priorX = col + (local?.x?.roundToInt() ?: shift?.first ?: 0)
                val priorY = row + (local?.y?.roundToInt() ?: shift?.second ?: 0)
                depth[index] = if (shift != null && priorX in 0 until width && priorY in 0 until height) {
                    val sample = priorY * width + priorX
                    val weight = (if (local != null) .65f else .32f) *
                        (1f - abs(luminance[index] - previousLuma[sample]) / .09f).coerceIn(0f, 1f)
                    estimate * (1f - weight) + previous[sample] * weight
                } else estimate
                val confidence = (.22f + .35f * salience + .70f * faces + .18f * parallax).coerceIn(0f, 1f)
                output[index * 2 + 1] = (confidence * 255f).roundToInt().toByte()
            }
        }
        // The filter samples only the four axial neighbors. Preserve edge replication
        // and the original order of accumulation without scanning a 3x3 window.
        for (y in 0 until height) {
            val up = if (y == 0) 0 else -width
            val down = if (y == height - 1) 0 else width
            for (x in 0 until width) {
                val at = y * width + x
                val left = if (x == 0) at else at - 1
                val right = if (x == width - 1) at else at + 1
                val luma = luminance[at]
                val a = edgeWeight(luma, luminance[at + up])
                val b = edgeWeight(luma, luminance[left])
                val c = edgeWeight(luma, luminance[right])
                val d = edgeWeight(luma, luminance[at + down])
                val sum = depth[at] + depth[at + up] * a + depth[left] * b + depth[right] * c + depth[at + down] * d
                val value = (sum / (1f + a + b + c + d)).coerceIn(0f, 1f)
                previous[at] = value
                output[at * 2] = (value * 255f).roundToInt().toByte()
            }
        }
        val oldLuma = previousLuma
        previousLuma = luminance
        luminance = oldLuma
        val oldPixels = previousPixels
        previousPixels = pixels
        pixels = oldPixels
        hasHistory = true
    }

    private fun edgeWeight(a: Float, b: Float) = .25f * (1f - abs(a - b) / .15f).coerceIn(0f, 1f)

    private fun colorLuma(color: Int): Float =
        (.2126f * (color ushr 16 and 255) + .7152f * (color ushr 8 and 255) + .0722f * (color and 255)) / 255f
}


/** Align the previous depth estimates using the image itself. Reject scene cuts and large jumps. */
internal fun registerDepthFrame(
    current: FloatArray, previous: FloatArray, width: Int = DepthWidth, height: Int = DepthHeight,
): Pair<Int, Int>? {
    var best = .12f
    var shift: Pair<Int, Int>? = null
    for (dy in -4..4) for (dx in -6..6) {
        var error = 0f
        var samples = 0
        for (y in 5 until height - 5 step 4) for (x in 7 until width - 7 step 4) {
            error += abs(current[y * width + x] - previous[(y + dy) * width + x + dx])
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
