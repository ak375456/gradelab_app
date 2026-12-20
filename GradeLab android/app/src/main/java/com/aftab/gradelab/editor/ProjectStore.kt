package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.AtomicFile
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import com.aftab.gradelab.R
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal enum class MediaKind { Video, Photo, Audio }

internal data class CameraTake(
    val id: String,
    val file: File,
    val name: String,
    val createdAt: Long,
    val grade: GradeSettings,
    val type: ExportFileType = ExportFileType.Mp4,
)

internal data class SavedProject(
    val id: String,
    val name: String,
    val grade: GradeSettings = GradeSettings(),
    val updatedAt: Long = System.currentTimeMillis(),
    val kind: MediaKind = MediaKind.Video,
    val assets: Map<String, VideoAsset> = emptyMap(),
    val timeline: VideoTimeline? = null,
    val canvas: ProjectCanvas = ProjectCanvas(),
) {
    fun sourceCanvas(timeline: VideoTimeline): VideoAsset =
        assets[id] ?: requireNotNull(timeline.trackRows().flatMap { it.items }
            .mapNotNull { assets[it.clip.assetId] }.firstOrNull { it.type.isVisual })

    fun canvasFor(timeline: VideoTimeline): VideoAsset = canvas.resolve(sourceCanvas(timeline))
}

internal class ProjectStore(private val context: Context) {
    private val root = File(context.noBackupFilesDir, "projects")
    private val cameraRoot = File(context.noBackupFilesDir, "camera-recordings")
    private val records = context.getSharedPreferences("video_projects", Context.MODE_PRIVATE)
    private val presets = context.getSharedPreferences("grade_presets", Context.MODE_PRIVATE)

    fun listPresets(): List<GradePreset> = presets.all.mapNotNull { (id, value) ->
        runCatching {
            UUID.fromString(id)
            val json = JSONObject(value as String)
            GradePreset(id, json.getString("name"), readGrade(json.getJSONObject("grade")),
                json.optBoolean("favorite"), json.optLong("updated"))
        }.getOrNull()
    }.sortedWith(compareByDescending<GradePreset> { it.favorite }.thenByDescending { it.updated })

    fun savePreset(preset: GradePreset) {
        val json = JSONObject().put("name", preset.name).put("grade", writeGrade(preset.grade))
            .put("favorite", preset.favorite).put("updated", preset.updated)
        presets.edit { putString(preset.id, json.toString()) }
    }

    fun removePreset(id: String) {
        presets.edit { remove(id) }
    }

    fun list(): List<SavedProject> = records.all.mapNotNull { (id, data) ->
        runCatching { parse(id, data as String) }.getOrNull()
    }.sortedByDescending { it.updatedAt }

    fun prepareCameraTake(
        look: LookSelection, intensity: Int, saturation: Int = 0, vibrance: Int = 0, proRes: Boolean = false,
    ): CameraTake {
        check(cameraRoot.isDirectory || cameraRoot.mkdirs())
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(now))
        val type = if (proRes) ExportFileType.Mov else ExportFileType.Mp4
        val take = CameraTake(
            id, File(cameraRoot, "$id.${type.extension}"), context.getString(R.string.camera_take_name, date), now,
            GradeSettings(look = look, intensity = intensity.coerceIn(0, 100))
                .withAdjustment(Adjustment.Saturation, saturation.toFloat())
                .withAdjustment(Adjustment.Vibrance, vibrance.toFloat()),
            type,
        )
        val receipt = cameraReceipt(id)
        val output = receipt.startWrite()
        try {
            val data = JSONObject().put("name", take.name).put("createdAt", now).put("proRes", proRes)
                .put("grade", writeGrade(take.grade))
            output.write(data.toString().toByteArray(Charsets.UTF_8))
            receipt.finishWrite(output)
        } catch (error: Exception) {
            receipt.failWrite(output)
            throw error
        }
        return take
    }

    fun cameraTakes(cleanEmpty: Boolean = false): List<CameraTake> =
        cameraReceiptIds().mapNotNull { id ->
            runCatching {
                if (cleanEmpty && records.contains(id)) {
                    cameraReceipt(id).delete()
                    return@runCatching null
                }
                val take = readCameraTake(id) ?: return@runCatching null
                when {
                    take.file.length() > 0 -> take
                    cleanEmpty && (!take.file.exists() || take.file.delete()) -> {
                        cameraReceipt(id).delete()
                        null
                    }
                    else -> null
                }
            }.getOrNull()
        }.sortedByDescending(CameraTake::createdAt)

    suspend fun commitCameraTake(id: String): SavedProject {
        val take = readCameraTake(id)
        records.getString(id, null)?.let { existing ->
            val project = parse(id, existing)
            if (take != null) {
                // A failed commit can leave an in-memory record. Sync before retiring the receipt.
                save(project, durable = true)
                cameraReceipt(id).delete()
            }
            return project
        }
        if (take == null || !take.file.isFile || take.file.length() == 0L) throw IOException("Missing recording")
        check(root.isDirectory || root.mkdirs())
        val asset = if (take.type == ExportFileType.Mov) {
            val report = ProResEncoder.inspect(take.file)
            val dimensions = requireNotNull(report.size)
            val edge = appleLogProxyEdge(dimensions.width, dimensions.height) ?: throw UnsupportedSource()
            val copy = preparedLogFile(id)
            if (!copy.isFile || copy.length() == 0L) {
                val partial = File(copy.parentFile, "${copy.name}.partial")
                try {
                    ProResEncoder.prepareCameraSource(take.file, partial, edge)
                    if (!partial.renameTo(copy)) throw IOException("Could not retain the camera editing copy")
                } finally {
                    partial.delete()
                }
            }
            val prepared = inspectVideo(context, Uri.fromFile(copy), id, take.name, preparedCameraSource = true)
            val rotated = (dimensions.width > dimensions.height && prepared.width < prepared.height) ||
                (dimensions.width < dimensions.height && prepared.width > prepared.height)
            val originalSize = if (rotated) ExportDimensions(dimensions.height, dimensions.width) else dimensions
            prepared.copy(videoMime = ProResMime, sourceBitrate = null,
                originalLogSize = originalSize.takeUnless { it == ExportDimensions(prepared.width, prepared.height) })
        } else inspectVideo(context, Uri.fromFile(take.file), id, take.name)
        val project = SavedProject(
            id, take.name, take.grade, kind = MediaKind.Video, assets = mapOf(id to asset),
            timeline = VideoTimeline(listOf(asset.fullClip(id, take.grade))),
        )
        val destination = mediaFile(id, MediaKind.Video)
        // Both directories are on the same app-private volume. The receipt also protects a
        // moved video if the process stops before the project is durably saved.
        if (take.file != destination && (destination.exists() || !take.file.renameTo(destination))) {
            throw IOException("Could not move the recording")
        }
        save(project, durable = true)
        cameraReceipt(id).delete()
        return project
    }

    fun deleteCameraTake(id: String) {
        if (records.contains(id)) throw IOException("Recording belongs to a project")
        val take = readCameraTake(id) ?: return
        if (take.file.exists() && !take.file.delete()) throw IOException("Could not delete the recording")
        preparedLogFile(id).delete()
        cameraReceipt(id).delete()
    }

    private fun readCameraTake(id: String): CameraTake? {
        val receipt = cameraReceipt(id)
        val raw = try {
            JSONObject(receipt.readFully().toString(Charsets.UTF_8))
        } catch (_: FileNotFoundException) {
            return null
        }
        val type = if (raw.optBoolean("proRes")) ExportFileType.Mov else ExportFileType.Mp4
        val recording = File(cameraRoot, "$id.${type.extension}")
        val moved = mediaFile(id, MediaKind.Video)
        val source = if (!recording.exists() && moved.isFile) moved else recording
        return CameraTake(id, source, raw.getString("name"), raw.getLong("createdAt"), readGrade(raw.getJSONObject("grade")), type)
    }

    private fun cameraReceiptIds(): List<String> = cameraRoot.listFiles().orEmpty().mapNotNull { file ->
        file.nameWithoutExtension.takeIf { file.extension == "json" && file.isFile &&
            runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) }
    }

    private fun cameraReceipt(id: String): AtomicFile =
        AtomicFile(File(cameraRoot, "${UUID.fromString(id)}.json"))

    suspend fun copySource(id: String, kind: MediaKind, uri: Uri) {
        val destination = mediaFile(id, kind)
        check(root.isDirectory || root.mkdirs())
        val source = context.contentResolver.openInputStream(uri) ?: throw IOException("Media unavailable")
        source.use { input ->
            destination.outputStream().use { output -> input.copyMediaTo(output) }
        }
    }

    fun itemUri(id: String): Uri = playbackVideoUri(id)

    fun originalVideoFile(id: String): File = mediaFile(id, MediaKind.Video)

    fun preparedLogFile(id: String): File = File(root, "${UUID.fromString(id)}.logproxy")

    suspend fun copySound(id: String, sound: SoundEffect) {
        check(root.isDirectory || root.mkdirs())
        context.assets.open(sound.path).use { source ->
            mediaFile(id, MediaKind.Video).outputStream().use { source.copyMediaTo(it) }
        }
    }

    fun timelineClockUri(): Uri {
        val file = File(context.cacheDir, "timeline-clock.png")
        if (!file.exists()) {
            val bitmap = createBitmap(16, 16)
            val pending = File.createTempFile("timeline-clock-", ".png", context.cacheDir)
            try {
                pending.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                if (!pending.renameTo(file) && !file.isFile) throw IOException("Could not prepare timeline clock")
            } finally {
                bitmap.recycle()
                pending.delete()
            }
        }
        return Uri.fromFile(file)
    }

    fun retimedFile(id: String): File {
        check(root.isDirectory || root.mkdirs())
        return mediaFile(id, MediaKind.Video)
    }

    fun storeTimelineImage(id: String, bitmap: Bitmap) {
        check(root.isDirectory || root.mkdirs())
        mediaFile(id, MediaKind.Video).outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    fun source(project: SavedProject): EditorSource = EditorSource(
        if (project.kind == MediaKind.Video) playbackVideoUri(project.id) else mediaUri(project.id, project.kind),
        project.name, project.kind,
    )

    fun videoUri(asset: VideoAsset): Uri = playbackVideoUri(asset.id)

    private fun playbackVideoUri(id: String): Uri {
        val prepared = preparedLogFile(id)
        return if (prepared.isFile && prepared.length() > 0) Uri.fromFile(prepared) else mediaUri(id, MediaKind.Video)
    }

    private fun mediaUri(id: String, kind: MediaKind): Uri {
        val file = mediaFile(id, kind)
        if (!file.isFile || file.length() == 0L) throw IOException("Project media unavailable")
        return Uri.fromFile(file)
    }

    fun save(project: SavedProject, durable: Boolean = false) {
        val json = writeGrade(project.grade)
            .put("name", project.name)
            .put("updatedAt", project.updatedAt)
            .put("kind", project.kind.name)
        project.timeline?.let { timeline ->
            if (project.canvas != ProjectCanvas()) {
                val canvas = project.canvas
                val settings = JSONObject().put("frameRate", canvas.frameRate.name)
                    .put("background", canvas.background).put("exportFollowsCanvas", canvas.exportFollowsCanvas)
                canvas.size?.let { settings.put("width", it.width).put("height", it.height) }
                json.put("canvas", settings)
            }
            json.put("assets", JSONArray().also { array ->
                project.assets.values.forEach { asset ->
                    array.put(JSONObject().put("id", asset.id).put("name", asset.name)
                        .put("durationMs", asset.durationMs).put("frameMs", asset.frameMs)
                        .put("width", asset.width).put("height", asset.height).put("audio", asset.hasAudio)
                        .put("type", asset.type.name).also {
                            if (asset.videoColor.isHdr) it.put("videoColor", asset.videoColor.name)
                            asset.appleLog?.let { log -> it.put("appleLog", log.name) }
                            if (asset.appleLog != null && !asset.appleLogFullRange) it.put("appleLogFullRange", false)
                            asset.originalLogSize?.let { size ->
                                it.put("originalLogWidth", size.width).put("originalLogHeight", size.height)
                            }
                            asset.nominalFrameRate?.let { fps -> it.put("fps", fps) }
                            asset.videoMime?.let { mime -> it.put("mime", mime) }
                            asset.sourceBitrate?.let { rate -> it.put("bitrate", rate) }
                        })
                }
            })
            json.put("clips", JSONArray().apply { timeline.clips.forEach { clip ->
                put(writeClip(clip).apply { timeline.mainGapsMs[clip.id]?.let { put("gapBeforeMs", it) } })
            } })
            json.put("mainTrack", writeTrack(timeline.mainTrack))
            if (!timeline.decodeAppleLog) json.put("decodeAppleLog", false)
            if (timeline.layerOrder.isNotEmpty()) json.put("layerOrder", JSONArray(timeline.layerOrder))
            json.put("layers", JSONArray().apply {
                timeline.layers.forEach { layer ->
                    put(JSONObject().put("id", layer.id).put("type", layer.kind.name)
                        .put("settings", writeTrack(layer.settings)).put("items", JSONArray().apply {
                            layer.items.forEach { item -> put(writeClip(item.clip).put("timeMs", item.timeMs)) }
                        }))
                }
            })
            json.put("markers", JSONArray().apply {
                timeline.markers.forEach { put(JSONObject().put("id", it.id).put("timeMs", it.timeMs).put("name", it.name).put("color", it.color.name)) }
            })
            if (timeline.transitions.isNotEmpty()) json.put("transitions", JSONArray().also { array ->
                timeline.transitions.forEach { transition ->
                    array.put(JSONObject().put("outgoing", transition.outgoingId)
                        .put("incoming", transition.incomingId).put("style", transition.style.name)
                        .put("durationMs", transition.durationMs).put("centered", transition.centered))
                }
            })
        }
        val editor = records.edit().putString(project.id, json.toString())
        if (durable) {
            if (!editor.commit()) throw IOException("Could not save the project")
        } else editor.apply()
    }

    fun remove(project: SavedProject) {
        val editor = records.edit().remove(project.id)
        if (!editor.commit()) throw IOException("Could not remove project")
        // Unreferenced files that cannot be removed now are picked up on the next launch.
        val ids = project.assets.keys + project.id
        ids.forEach { id ->
            mediaFile(id, project.kind).delete()
            for (key in depthCacheKeys(id)) {
                File(context.noBackupFilesDir, "relight/$key.depth").delete()
            }
            if (project.kind == MediaKind.Video) preparedLogFile(id).delete()
        }
    }

    fun deleteSource(id: String, kind: MediaKind) {
        val original = mediaFile(id, kind)
        val prepared = if (kind == MediaKind.Video) preparedLogFile(id) else null
        val originalRemoved = !original.exists() || original.delete()
        val preparedRemoved = prepared == null || !prepared.exists() || prepared.delete()
        if (!originalRemoved || !preparedRemoved) throw IOException("Could not delete project media")
    }

    fun removeIncompleteImports() {
        val owned = cameraReceiptIds().toMutableSet()
        for ((id, data) in records.all) {
            val project = runCatching { parse(id, data as String) }.getOrNull() ?: return
            owned.add(project.id)
            owned.addAll(project.assets.keys)
        }
        root.listFiles()?.forEach { file ->
            if (file.extension in setOf("video", "photo", "logproxy") && file.nameWithoutExtension !in owned) file.delete()
        }
    }

    private fun mediaFile(id: String, kind: MediaKind): File {
        val extension = if (kind == MediaKind.Video) "video" else "photo"
        return File(root, "${UUID.fromString(id)}.$extension")
    }

    private fun parse(id: String, data: String): SavedProject {
        UUID.fromString(id)
        val json = JSONObject(data)
        val kind = if (json.optString("kind") == MediaKind.Photo.name) MediaKind.Photo else MediaKind.Video
        val assets = if (kind == MediaKind.Video) readAssets(json.optJSONArray("assets")) else emptyMap()
        val timeline = if (kind == MediaKind.Video) readTimeline(json, assets) else null
        val canvas = if (timeline == null) ProjectCanvas() else readCanvas(json.optJSONObject("canvas"))
        return SavedProject(id, json.getString("name"), readGrade(json), json.optLong("updatedAt"), kind, assets, timeline, canvas)
    }

    private fun readCanvas(json: JSONObject?): ProjectCanvas {
        if (json == null) return ProjectCanvas()
        return ProjectCanvas(
            size = canvasDimensions(json.optInt("width"), json.optInt("height")),
            frameRate = readEnum(json.optString("frameRate"), ExportFrameRate.Canvas),
            background = json.optInt("background", CanvasBlack) or CanvasBlack,
            exportFollowsCanvas = json.optBoolean("exportFollowsCanvas", true),
        )
    }

    private fun readAssets(array: JSONArray?): Map<String, VideoAsset> {
        if (array == null) return emptyMap()
        return (0 until array.length()).associate { index ->
            val entry = array.getJSONObject(index)
            val id = entry.getString("id")
            UUID.fromString(id)
            val duration = entry.getLong("durationMs")
            val width = entry.getInt("width")
            val height = entry.getInt("height")
            require(duration > 0 && width > 0 && height > 0)
            id to VideoAsset(
                id, entry.getString("name"), duration, entry.getLong("frameMs").coerceIn(1, duration),
                width, height, entry.optBoolean("audio"),
                readEnum(entry.optString("type"), TimelineMedia.Footage),
                readEnum(entry.optString("videoColor"), VideoColor.Sdr),
                entry.optDouble("fps").takeIf { it in 1.0..240.0 },
                entry.optString("mime").takeIf { it.isNotBlank() },
                entry.optInt("bitrate").takeIf { it > 0 },
                enumValues<AppleLogProfile>().firstOrNull { it.name == entry.optString("appleLog") },
                entry.optBoolean("appleLogFullRange", true),
                entry.optInt("originalLogWidth").takeIf { it > 0 }?.let { originalWidth ->
                    entry.optInt("originalLogHeight").takeIf { it > 0 }?.let { ExportDimensions(originalWidth, it) }
                },
            )
        }
    }

    private fun writeClip(clip: VideoClip): JSONObject {
        val item = JSONObject().put("id", clip.id).put("asset", clip.assetId)
            .put("inMs", clip.startMs).put("outMs", clip.endMs)
            .put("volume", clip.audio.volume).put("grade", writeGrade(clip.grade))
            .put("match", clip.savedMatch?.let { JSONObject().put("before", writeGrade(it.before)).put("after", writeGrade(it.after)) })
            .put("locked", clip.locked).put("audioOnly", clip.audioOnly).put("audioSeparated", clip.audioSeparated)
        clip.sceneCamera?.let { camera ->
            item.put("sceneCamera", JSONObject().apply {
                for ((field, value) in camera.fields) put(field.name, value.toDouble())
            })
        }
        if (clip.cameraDepth != CameraDepth.Screen) item.put("cameraDepth", clip.cameraDepth.name)
        if (clip.speed != NormalClipSpeed) item.put("speed", clip.speed)
        clip.stabilization?.let { item.put("stabilization", it.toJson()) }
        clip.freezeSourceMs?.let { item.put("freezeSourceMs", it) }
        if (clip.speedPoints.isNotEmpty()) item.put("speedPoints", JSONArray().apply {
            clip.speedPoints.forEach { point ->
                put(JSONObject().put("sourceMs", point.sourceMs).put("rate", point.rate).put("ease", point.ease.name)
                    .put("outX", point.outgoing.dx).put("outY", point.outgoing.dy)
                    .put("inX", point.incoming.dx).put("inY", point.incoming.dy))
            }
        })
        if (clip.reversed) item.put("reversed", true)
        if (clip.opticalFlow) item.put("opticalFlow", true)
        if (clip.frameBlending) item.put("frameBlending", true)
        if (clip.retimedAudio != RetimedAudio.PreservePitch) item.put("retimedAudio", clip.retimedAudio.name)
        if (clip.inlineFreezes.isNotEmpty()) item.put("inlineFreezes", JSONArray().apply {
            for (hold in clip.inlineFreezes) put(JSONArray(listOf(hold.sourceMs, hold.widthMs, hold.durationMs)).apply {
                if (hold.replacementHold) put(true)
            })
        })
        if (clip.opticalFlowQuality != OpticalFlowQuality.Preview) item.put("opticalFlowQuality", clip.opticalFlowQuality.name)
        clip.retimedPicture?.let { picture ->
            item.put("retimedPicture", JSONObject().put("asset", picture.assetId)
                .put("startMs", picture.startMs).put("endMs", picture.endMs).put("scale", picture.scale)
                .put("reversed", picture.reversed).put("quality", picture.quality.name)
                .put("interpolation", picture.interpolation.name).also { json ->
                    if (picture.sourceHolds.isNotEmpty()) json.put("sourceHolds", JSONArray().apply {
                        picture.sourceHolds.forEach { put(JSONArray(listOf(it.first, it.last))) }
                    })
                })
        }
        clip.color?.let { item.put("color", it.name) }
        val audio = clip.audio
        if (audio.effects != ClipAudioEffects.Default) item.put("audioEffects", writeAudioEffects(audio.effects))
        if (audio.muted || audio.balance != 0 || audio.hasFades) {
            item.put("audio", JSONObject().put("muted", audio.muted).put("balance", audio.balance)
                .put("fadeInMs", audio.fadeInMs).put("fadeOutMs", audio.fadeOutMs))
        }
        if (clip.animation.tracks.isNotEmpty()) item.put("keyframes", writeAnimation(clip.animation))
        val framing = clip.framing
        if (framing != ClipFraming.Default) {
            item.put("framing", JSONObject().put("fill", framing.fill).put("zoom", framing.zoom)
                .put("x", framing.x).put("y", framing.y).put("turns", framing.turns)
                .put("mirrored", framing.mirrored).put("flipped", framing.flipped)
                .put("rotation", framing.rotation.toDouble()).put("widthScale", framing.widthScale.toDouble())
                .put("heightScale", framing.heightScale.toDouble()).put("opacity", framing.opacity.toDouble())
                .put("blend", framing.blend.name))
        }
        clip.title?.let { title ->
            item.put("title", JSONObject().put("text", title.text)
                .put("inMs", title.startMs).put("outMs", title.endMs)
                .put("placement", title.placement.name).put("size", title.size))
        }
        clip.textLayer?.let { item.put("textLayer", it.toJson()) }
        clip.shapeLayer?.let { item.put("shapeLayer", it.toJson()) }
        clip.reframe?.let { item.put("reframe", it.toJson()) }
        clip.graphicTrackingSourceId?.let { item.put("graphicTrackingSource", it) }
        clip.layerMask?.let { item.put("layerMask", it.toJson()) }
        clip.trackMatte?.let { item.put("trackMatte", it.toJson()) }
        return item
    }

    private fun writeTrack(settings: TrackSettings): JSONObject =
        JSONObject().put("locked", settings.locked).put("hidden", settings.hidden).put("muted", settings.muted)
            .put("height", settings.height.name).put("waveform", settings.waveform.name).put("color", settings.color.name)
            .put("name", settings.name)

    private fun readTrack(json: JSONObject?, kind: TimelineMedia): TrackSettings {
        val defaults = TrackSettings.defaults(kind)
        if (json == null) return defaults
        return TrackSettings(json.optBoolean("locked"), json.optBoolean("hidden"), json.optBoolean("muted"),
            readEnum(json.optString("height"), defaults.height), readEnum(json.optString("waveform"), defaults.waveform),
            readEnum(json.optString("color"), defaults.color),
            if (json.isNull("name")) null else trackName(json.optString("name", "")))
    }

    private inline fun <reified T : Enum<T>> readEnum(value: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == value } ?: default

    private fun readClip(entry: JSONObject, assets: Map<String, VideoAsset>): VideoClip {
        val id = entry.getString("id")
        UUID.fromString(id)
        val asset = assets.getValue(entry.getString("asset"))
        val start = entry.getLong("inMs")
        val end = entry.getLong("outMs")
        require(start >= 0 && end > start && end <= asset.durationMs)
        val grade = readGrade(entry.getJSONObject("grade"))
        val ramp = entry.optJSONArray("speedPoints")
        val points = (0 until minOf(ramp?.length() ?: 0, MaxSpeedPoints)).mapNotNull { index ->
            val point = ramp?.optJSONObject(index) ?: return@mapNotNull null
            val source = point.optLong("sourceMs", -1L)
            if (source !in 0..asset.durationMs) return@mapNotNull null
            SpeedPoint(source, point.optInt("rate", NormalClipSpeed).coerceIn(ClipSpeedRange),
                readEnum(point.optString("ease"), SpeedEase.EaseInOut),
                outgoing = SpeedHandle(point.optDouble("outX"), point.optDouble("outY")).normalized(),
                incoming = SpeedHandle(point.optDouble("inX"), point.optDouble("inY")).normalized())
        }.distinctBy(SpeedPoint::sourceMs).sortedBy(SpeedPoint::sourceMs)
        val video = asset.type == TimelineMedia.Footage || asset.type == TimelineMedia.Overlay
        val visual = video && !entry.optBoolean("audioOnly")
        val reverse = entry.optBoolean("reversed") && visual
        val flow = entry.optBoolean("opticalFlow") && visual
        val blend = entry.optBoolean("frameBlending") && visual && !flow
        val freezes = entry.optJSONArray("inlineFreezes")
        val holds = if (video || asset.type == TimelineMedia.Audio) (0 until minOf(32, freezes?.length() ?: 0)).mapNotNull { index ->
            val value = freezes?.optJSONArray(index) ?: return@mapNotNull null
            val hold = InlineFreeze(value.optLong(0, -1), value.optLong(1, 0), value.optLong(2), value.optBoolean(3))
            hold.takeIf { it.sourceMs in 0 until asset.durationMs && it.widthMs in 1..1_000 &&
                it.endMs <= asset.durationMs && (it.durationMs in FreezeDurationRange ||
                    it.replacementHold && it.durationMs in 1..Int.MAX_VALUE.toLong()) }
        }.sortedBy(InlineFreeze::sourceMs).fold(mutableListOf<InlineFreeze>()) { result, hold ->
            if (result.lastOrNull()?.endMs?.let { it > hold.sourceMs } != true) result.add(hold)
            result
        } else emptyList()
        val quality = readEnum(entry.optString("opticalFlowQuality"), OpticalFlowQuality.Preview)
        val picture = entry.optJSONObject("retimedPicture")?.let {
            val pictureId = it.optString("asset")
            val low = it.optLong("startMs", -1L)
            val high = it.optLong("endMs")
            val scale = it.optInt("scale")
            val reversed = it.optBoolean("reversed")
            val prepared = assets[pictureId]
            val renderedQuality = readEnum(it.optString("quality"), OpticalFlowQuality.Preview)
            if (visual && (reverse || flow || blend) && reversed == reverse &&
                low in 0..start && high in end..asset.durationMs &&
                scale in 1..8 && (scale == 1 || renderedQuality == quality) &&
                prepared?.durationMs == (high - low) * scale) {
                val sourceHolds = it.optJSONArray("sourceHolds")
                val ranges = (0 until minOf(sourceHolds?.length() ?: 0, 32)).mapNotNull { index ->
                    val range = sourceHolds?.optJSONArray(index) ?: return@mapNotNull null
                    val left = range.optLong(0, -1)
                    val right = range.optLong(1, -1)
                    (left..right).takeIf { left in low until high && right in left until high }
                }
                RetimedPicture(pictureId, low, high, scale, reversed, renderedQuality,
                    readEnum(it.optString("interpolation"), if (scale > 1) FrameInterpolation.Flow else FrameInterpolation.Sampling), ranges)
            } else null
        }
        return VideoClip(
            id, asset.id, start, end, grade, readClipAudio(entry),
            readAnimation(entry.optJSONObject("keyframes"), asset.durationMs, grade), readTitle(entry.optJSONObject("title"), asset.durationMs),
            readFraming(entry.optJSONObject("framing")), entry.optBoolean("locked"),
            LayerColor.entries.firstOrNull { it.name == entry.optString("color") },
            entry.optBoolean("audioOnly"), entry.optBoolean("audioSeparated"),
            entry.optJSONObject("textLayer")?.let(::readTextLayer),
            savedMatch = entry.optJSONObject("match")?.let { match ->
                val before = match.optJSONObject("before") ?: return@let null
                val after = match.optJSONObject("after") ?: return@let null
                SavedMatch.capture(readGrade(before), readGrade(after))
            },
            speed = if (video || asset.type == TimelineMedia.Audio) {
                entry.optInt("speed", NormalClipSpeed).coerceIn(ClipSpeedRange)
            } else NormalClipSpeed,
            freezeSourceMs = entry.optLong("freezeSourceMs", -1L)
                .takeIf { it >= 0 && (asset.type == TimelineMedia.Image ||
                    (asset.type == TimelineMedia.Footage && asset.videoColor.isHdr && !asset.hasAudio)) },
            speedPoints = if (video || asset.type == TimelineMedia.Audio) points else emptyList(),
            reversed = reverse && picture != null,
            opticalFlow = flow,
            frameBlending = blend,
            inlineFreezes = holds,
            retimedAudio = readEnum(entry.optString("retimedAudio"), RetimedAudio.PreservePitch),
            opticalFlowQuality = quality,
            retimedPicture = picture,
            shapeLayer = entry.optJSONObject("shapeLayer")?.takeIf { asset.type == TimelineMedia.Shape }?.let(::readShapeLayer),
            layerMask = entry.optJSONObject("layerMask")?.takeIf { visual || asset.type == TimelineMedia.Image }?.let(::readLayerMask),
            trackMatte = entry.optJSONObject("trackMatte")?.let(::readTrackMatte),
            reframe = entry.optJSONObject("reframe")?.takeIf { visual || asset.type == TimelineMedia.Image }
                ?.let(ClipReframe::fromJson),
            sceneCamera = if (asset.type == TimelineMedia.Camera) {
                val camera = entry.optJSONObject("sceneCamera")
                SceneCamera(SceneCameraField.entries.mapNotNull { field ->
                    val value = camera?.optDouble(field.name)?.toFloat() ?: return@mapNotNull null
                    field.normalized(value).takeUnless { it == field.default }?.let { field to it }
                }.toMap())
            } else null,
            cameraDepth = readEnum(entry.optString("cameraDepth"), CameraDepth.Screen),
            graphicTrackingSourceId = entry.optString("graphicTrackingSource").takeIf {
                it.isNotBlank() && asset.type in setOf(TimelineMedia.Text, TimelineMedia.Shape, TimelineMedia.Image)
            },
            stabilization = entry.optJSONObject("stabilization")?.takeIf { visual }?.let(::readStabilization)
                ?.takeIf { it.endMs <= asset.durationMs },
        )
    }

    private fun readTimeline(json: JSONObject, assets: Map<String, VideoAsset>): VideoTimeline? {
        val array = json.optJSONArray("clips") ?: return null
        val gaps = mutableMapOf<String, Long>()
        var end = 0L
        val clips = (0 until array.length()).map { index ->
            val value = array.getJSONObject(index)
            val clip = readClip(value, assets)
            val gap = value.optLong("gapBeforeMs", 0L)
            require(gap >= 0)
            end = Math.addExact(Math.addExact(end, gap), clip.durationMs)
            if (gap > 0L) gaps[clip.id] = gap
            clip
        }
        val layers = json.optJSONArray("layers") ?: JSONArray()
        val tracks = (0 until layers.length()).map { index ->
            val entry = layers.getJSONObject(index)
            val kind = readEnum(entry.optString("type"), TimelineMedia.Overlay)
            require(kind != TimelineMedia.Footage)
            val items = entry.getJSONArray("items")
            val placed = (0 until items.length()).map {
                val item = items.getJSONObject(it)
                PlacedClip(readClip(item, assets), item.getLong("timeMs").also { time -> require(time >= 0) })
            }.sortedBy(PlacedClip::timeMs)
            require(placed.zipWithNext().all { (left, right) -> left.endMs <= right.timeMs })
            TimelineTrackLayer(entry.getString("id"), kind, readTrack(entry.optJSONObject("settings"), kind), placed)
        }
        val allClips = clips + tracks.flatMap { it.items.map(PlacedClip::clip) }
        require(allClips.isNotEmpty() && allClips.distinctBy(VideoClip::id).size == allClips.size)
        val marks = json.optJSONArray("markers") ?: JSONArray()
        val markers = (0 until marks.length()).map {
            val mark = marks.getJSONObject(it)
            TimelineMarker(mark.getString("id"), mark.getLong("timeMs").coerceAtLeast(0), mark.optString("name").take(60), readEnum(mark.optString("color"), MarkerColor.Yellow))
        }.sortedBy(TimelineMarker::timeMs)
        val order = json.optJSONArray("layerOrder")
        val trackIds = tracks.map { it.id }.toSet() + MainTrackId
        val layerOrder = if (order == null) emptyList() else
            (0 until order.length()).map { order.optString(it) }.filter(trackIds::contains).distinct()
        var timeline = VideoTimeline(clips, mainTrack = readTrack(json.optJSONObject("mainTrack"), TimelineMedia.Footage),
            layers = tracks, markers = markers, mainGapsMs = gaps, layerOrder = layerOrder,
            decodeAppleLog = json.optBoolean("decodeAppleLog", true))
        val transitions = json.optJSONArray("transitions")
        for (index in 0 until (transitions?.length() ?: 0)) {
            val entry = transitions?.optJSONObject(index) ?: continue
            val style = TransitionStyle.entries.firstOrNull { it.name == entry.optString("style") } ?: continue
            timeline = timeline.withTransition(ClipTransition(
                entry.optString("outgoing"), entry.optString("incoming"), style,
                entry.optLong("durationMs", ClipTransition.DefaultDuration),
                entry.optBoolean("centered", !style.isDip),
            ))
        }
        return timeline.withoutEmptyTracks().reconcileMattes()
    }

    private fun readClipAudio(clip: JSONObject): ClipAudio {
        val details = clip.optJSONObject("audio")
        return ClipAudio(
            volume = clip.optInt("volume", 100),
            muted = details?.optBoolean("muted") ?: false,
            balance = details?.optInt("balance") ?: 0,
            fadeInMs = details?.optInt("fadeInMs") ?: 0,
            fadeOutMs = details?.optInt("fadeOutMs") ?: 0,
            effects = readAudioEffects(clip.optJSONObject("audioEffects")),
        ).normalized()
    }

    private fun readFraming(json: JSONObject?): ClipFraming {
        if (json == null) return ClipFraming.Default
        return ClipFraming(
            fill = json.optBoolean("fill"),
            zoom = json.optInt("zoom", 100),
            x = json.optInt("x"),
            y = json.optInt("y"),
            turns = json.optInt("turns"),
            mirrored = json.optBoolean("mirrored"),
            flipped = json.optBoolean("flipped"),
            rotation = json.optDouble("rotation", 0.0).toFloat(),
            widthScale = json.optDouble("widthScale", 1.0).toFloat(),
            heightScale = json.optDouble("heightScale", 1.0).toFloat(),
            opacity = json.optDouble("opacity", 1.0).toFloat(),
            blend = readEnum(json.optString("blend"), VisualBlend.Normal),
        ).normalized()
    }

    private fun writeAnimation(animation: GradeAnimation) = JSONObject().also { json ->
        animation.tracks.forEach { (parameter, frames) ->
            json.put(parameter.key, JSONArray().also { array ->
                frames.forEach { frame ->
                    val entry = JSONArray().put(frame.sourceMs).put(when (val value = frame.value) {
                        is AnimationValue.Number -> value.value.toDouble()
                        is AnimationValue.Curve -> writeCurve(value.value)
                        is AnimationValue.Color -> value.argb
                    })
                    if (frame.interpolation != KeyframeInterpolation.Linear) entry.put(frame.interpolation.name)
                    array.put(entry)
                }
            })
        }
    }

    private fun readAnimation(json: JSONObject?, durationMs: Long, grade: GradeSettings): GradeAnimation {
        if (json == null) return GradeAnimation()
        val grades = AnimationProperties.filter { it is Adjustment || it is HslProperty || it is WheelProperty }
            .filterIsInstance<GradeProperty>()
        val layerProperties = grade.masks.flatMap { layer ->
            grades.map { MaskLayerControl(layer.id, it) } + MaskField.entries.map { MaskGeometryControl(layer.id, it) } +
                CurveChannel.entries.map { CurveProperty(it, layer.id) }
        }
        val lightProperties = grade.relight.lights.flatMap { light ->
            RelightField.entries.map { RelightLightProperty(light.id, it) } + RelightFilter(light.id)
        }
        return GradeAnimation((AnimationProperties + layerProperties + lightProperties).mapNotNull { parameter ->
            val legacy = parameter is RelightLightProperty && parameter.field == RelightField.Temperature &&
                !json.has(parameter.key)
            val key = if (legacy) parameter.key.substringBeforeLast('.') + ".Warmth" else parameter.key
            val stored = json.optJSONArray(key) ?: return@mapNotNull null
            val frames = (0 until minOf(stored.length(), GradeAnimation.MaxFrames)).mapNotNull frame@{ index ->
                val frame = stored.optJSONArray(index) ?: return@frame null
                val ms = frame.optLong(0, -1)
                if (ms !in 0 until durationMs) return@frame null
                val value = when (parameter) {
                    is ColorAnimationProperty -> AnimationValue.Color(frame.optLong(1, Long.MAX_VALUE)
                        .takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt() ?: return@frame null)
                    is CurveProperty -> AnimationValue.Curve(readCurve(frame.optJSONArray(1) ?: return@frame null, parameter.channel))
                    is NumericAnimationProperty -> {
                        val number = frame.optDouble(1).toFloat()
                        if (!number.isFinite()) return@frame null
                        AnimationValue.Number(parameter.normalized(if (legacy) warmthKelvin(number) else number))
                    }
                }
                val interpolation = KeyframeInterpolation.entries.find { it.name == frame.optString(2) }
                    ?: KeyframeInterpolation.Linear
                GradeKeyframe(ms, value, interpolation)
            }.distinctBy { it.sourceMs }.sortedBy { it.sourceMs }
            if (frames.isEmpty()) null else parameter to frames
        }.toMap())
    }

    private fun readTitle(json: JSONObject?, durationMs: Long): ClipTitle? {
        if (json == null) return null
        val text = json.optString("text").trim().take(ClipTitle.MaxLength)
        val start = json.optLong("inMs").coerceIn(0, durationMs)
        val end = json.optLong("outMs").coerceIn(0, durationMs)
        if (text.isEmpty() || start >= end) return null
        val position = TitlePlacement.entries.firstOrNull { it.name == json.optString("placement") } ?: TitlePlacement.Bottom
        return ClipTitle(text, start, end, position, json.optInt("size", 100).coerceIn(ClipTitle.MinSize, ClipTitle.MaxSize))
    }

    private fun writeGrade(grade: GradeSettings): JSONObject =
        JSONObject().put("adjustments", writeAdjustments(grade.adjustments))
            .put("look", (grade.look as? BundledLook)?.filename ?: "None")
            .put("intensity", grade.intensity)
            .put("advanced", writeAdvanced(grade.advanced))
            .also { json ->
                if (grade.adjustmentLayers.isNotEmpty()) json.put("adjustmentLayers", JSONArray(grade.adjustmentLayers.map { it.json() }))
                grade.filmPrint?.let { json.put("filmPrint", it.json()) }
                grade.skinProtection?.let { json.put("skinProtection", it.json()) }
                if (grade.palette.isNotEmpty()) json.put("palette", JSONArray(grade.palette.map { it.json() }))
                grade.cinemaDNA?.let { json.put("cinemaDNA", it.json()) }
                grade.cutout?.let { cutout ->
                    json.put("cutout", JSONObject().put("mode", cutout.mode.name)
                        .put("hue", cutout.hue.toDouble()).put("tolerance", cutout.tolerance.toDouble())
                        .put("feather", cutout.feather.toDouble()).put("refine", cutout.refine.toDouble())
                        .put("smoothness", cutout.smoothness.toDouble()).put("spill", cutout.spill.toDouble())
                        .put("inverted", cutout.inverted).put("analysis", cutout.analysis).also { entry ->
                            cutout.keyRgb?.let { entry.put("keyRgb", it) }
                            cutout.lasso?.let { entry.put("lasso", writeMask(it)) }
                            cutout.trackingLostMs?.let { entry.put("trackingLostMs", it) }
                            if (cutout.corrections.isNotEmpty()) entry.put("corrections", JSONArray().apply {
                                cutout.corrections.forEach { put(JSONArray().put(it.sourceMs).put(writeMask(it.mask))) }
                            })
                            if (cutout.strokes.isNotEmpty()) entry.put("strokes", JSONArray().apply {
                                cutout.strokes.forEach { stroke ->
                                    put(JSONObject().put("brush", stroke.brush.name).put("radius", stroke.radius.toDouble())
                                        .put("softness", stroke.softness.toDouble())
                                        .put("aspect", stroke.aspect.toDouble()).put("startMs", stroke.startMs).put("endMs", stroke.endMs)
                                        .put("points", JSONArray().apply { stroke.points.forEach {
                                            put(JSONArray().put(it.x.toDouble()).put(it.y.toDouble()))
                                        } }))
                                }
                            })
                        })
                }
                if (grade.noiseQuality != NoiseQuality.Preview) json.put("noiseQuality", grade.noiseQuality.name)
                if (grade.finishing.isNotEmpty()) json.put("finishing", JSONObject().apply {
                    grade.finishing.forEach { (control, value) -> put(control.name, value.toDouble()) }
                })
                if (grade.warps.isNotEmpty()) json.put("warps", JSONArray().apply {
                    grade.warps.forEach { point ->
                        put(JSONObject().put("id", point.id).put("plane", point.plane.name)
                            .put("x", point.source.x.toDouble()).put("y", point.source.y.toDouble())
                            .put("tx", point.target.x.toDouble()).put("ty", point.target.y.toDouble())
                            .put("radius", point.radius.toDouble()).put("weight", point.weight.toDouble()))
                    }
                })
                if (!grade.warpPreservesLuma) json.put("warpPreservesLuma", false)
                if (grade.relight != RelightSettings()) json.put("relight", writeRelight(grade.relight))
                (grade.look as? ImportedLook)?.let { json.put("importedLook", it.id.toString()) }
                grade.localMask?.let { json.put("localMask", writeMask(it)) }
                if (grade.masks.isNotEmpty()) json.put("masks", JSONArray().apply {
                    grade.masks.forEach { layer ->
                        put(JSONObject().put("id", layer.id).put("enabled", layer.enabled)
                            .put("mask", writeMask(layer.mask)).put("advanced", writeAdvanced(layer.advanced)).also { item ->
                                layer.qualifier?.let { item.put("qualifier", writeQualifier(it)) }
                            })
                    }
                })
            }

    private fun writeMask(mask: LocalMask): JSONObject = JSONObject().put("shape", mask.shape.name)
        .put("x", mask.center.x.toDouble()).put("y", mask.center.y.toDouble())
        .put("width", mask.width.toDouble()).put("height", mask.height.toDouble())
        .put("scale", mask.scale.toDouble())
        .put("rotation", mask.rotation.toDouble()).put("feather", mask.feather.toDouble())
        .put("opacity", mask.opacity.toDouble()).put("inverted", mask.inverted).put("corners", mask.corners.toDouble())
        .put("adjustments", writeAdjustments(mask.adjustments)).also { local ->
            if (mask.motion.points.isNotEmpty()) local.put("motion", mask.motion.toJson())
            if (mask.vertices.isNotEmpty()) local.put("vertices", mask.path.toJson())
        }

    private fun readMasks(layers: JSONArray?): List<MaskedGrade> =
        (0 until minOf(layers?.length() ?: 0, MaxGradeMasks)).mapNotNull { index ->
            val row = layers?.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val mask = readMask(row.optJSONObject("mask")) ?: return@mapNotNull null
            MaskedGrade(id, mask, readAdvanced(row.optJSONObject("advanced")), row.optBoolean("enabled", true),
                readQualifier(row.optJSONObject("qualifier")))
        }.distinctBy { it.id }

    private fun writeAdjustments(values: Map<Adjustment, Float>) = JSONObject().also { json ->
        values.forEach { (parameter, value) -> json.put(parameter.name, value.toDouble()) }
    }

    private fun readAdjustments(values: JSONObject?): Map<Adjustment, Float> =
        Adjustment.entries.mapNotNull { parameter ->
            val raw = values?.optDouble(parameter.name, 0.0)?.toFloat() ?: 0f
            val value = if (raw.isFinite()) raw.coerceIn(-parameter.limit, parameter.limit) else 0f
            if (value == 0f) null else parameter to value
        }.toMap()

    private fun readGrade(json: JSONObject): GradeSettings {
        val imported = runCatching { UUID.fromString(json.optString("importedLook")) }.getOrNull()
        val look = imported?.let(::ImportedLook) ?: Look.restore(json.optString("look"))
        val finishing = json.optJSONObject("finishing")
        val warps = json.optJSONArray("warps")
        return GradeSettings(
            readAdjustments(json.optJSONObject("adjustments")), look, json.optInt("intensity", 100).coerceIn(0, 100),
            readAdvanced(json.optJSONObject("advanced")), readMask(json.optJSONObject("localMask")),
            noiseQuality = readEnum(json.optString("noiseQuality"), NoiseQuality.Preview),
            finishing = FinishControl.entries.mapNotNull { control ->
                val value = finishing?.optDouble(control.name)?.toFloat()?.takeIf { it.isFinite() } ?: return@mapNotNull null
                control to value.coerceIn(control.range)
            }.toMap(),
            warps = (0 until minOf(warps?.length() ?: 0, MaxWarpPoints)).mapNotNull { index ->
                val point = warps?.optJSONObject(index) ?: return@mapNotNull null
                val plane = WarpPlane.entries.find { it.name == point.optString("plane") } ?: return@mapNotNull null
                val id = point.optString("id").takeIf { runCatching { UUID.fromString(it) }.isSuccess } ?: return@mapNotNull null
                val x = point.optDouble("x").toFloat()
                val y = point.optDouble("y").toFloat()
                val targetX = point.optDouble("tx").toFloat()
                val targetY = point.optDouble("ty").toFloat()
                if (!listOf(x, y, targetX, targetY).all { it.isFinite() }) return@mapNotNull null
                WarpPoint(plane, MaskUv(x, y), MaskUv(targetX, targetY),
                    point.optDouble("radius", .16).toFloat().takeIf { it.isFinite() } ?: .16f,
                    point.optDouble("weight", 1.0).toFloat().takeIf { it.isFinite() } ?: 1f, id).normalized()
            }.distinctBy { it.id },
            warpPreservesLuma = json.optBoolean("warpPreservesLuma", true),
            relight = readRelight(json.optJSONObject("relight")),
            masks = readMasks(json.optJSONArray("masks")),
            cutout = readCutout(json.optJSONObject("cutout")),
            cinemaDNA = CinemaDNA.read(json.optJSONObject("cinemaDNA")),
            skinProtection = SkinProtection.read(json.optJSONArray("skinProtection")),
            palette = PaletteColor.read(json.optJSONArray("palette")),
            adjustmentLayers = AdjustmentLayer.read(json.optJSONArray("adjustmentLayers")),
            filmPrint = FilmPrint.read(json.optJSONObject("filmPrint")),
        )
    }

    private fun readCutout(json: JSONObject?): BackgroundRemoval? {
        json ?: return null
        val mode = CutoutMode.entries.firstOrNull { it.name == json.optString("mode") } ?: return null
        fun number(key: String, default: Float, range: ClosedFloatingPointRange<Float> = 0f..1f) =
            json.optDouble(key, default.toDouble()).toFloat().takeIf { it.isFinite() }?.coerceIn(range) ?: default
        val savedCorrections = json.optJSONArray("corrections")
        val corrections = (0 until minOf(savedCorrections?.length() ?: 0, MaxCutoutCorrections)).mapNotNull { index ->
            val item = savedCorrections?.optJSONArray(index) ?: return@mapNotNull null
            val time = item.optLong(0, -1).takeIf { it >= 0 } ?: return@mapNotNull null
            val mask = readMask(item.optJSONObject(1))?.takeIf { it.vertices.size >= 3 } ?: return@mapNotNull null
            CutoutLassoCorrection(time, mask)
        }.distinctBy { it.sourceMs }.sortedBy { it.sourceMs }
        val savedStrokes = json.optJSONArray("strokes")
        val strokes = (0 until minOf(savedStrokes?.length() ?: 0, MaxCutoutStrokes)).mapNotNull { index ->
            readCutoutStroke(savedStrokes?.optJSONObject(index))
        }
        return BackgroundRemoval(mode, number("hue", 1f / 3), number("tolerance", .35f),
            number("feather", .25f), number("refine", 0f, -1f..1f), readMask(json.optJSONObject("lasso")),
            json.optString("analysis").takeIf { runCatching { UUID.fromString(it) }.isSuccess }, corrections, strokes,
            json.optLong("trackingLostMs", -1).takeIf { it >= 0 }, json.optBoolean("inverted", false),
            number("smoothness", number("feather", .25f)), number("spill", 0f),
            keyRgb = json.optInt("keyRgb", -1).takeIf { it in 0..0xffffff })
    }

    private fun readCutoutStroke(json: JSONObject?): CutoutStroke? {
        json ?: return null
        val brush = CutoutBrush.entries.firstOrNull { it.name == json.optString("brush") } ?: return null
        val radius = json.optDouble("radius").toFloat().takeIf { it in CutoutBrushRange } ?: return null
        val aspect = json.optDouble("aspect").toFloat().takeIf { it in .01f..100f } ?: return null
        val start = json.optLong("startMs", -1).takeIf { it >= 0 }
        val end = json.optLong("endMs", -1).takeIf { it >= 0 }
        if ((start == null) != (end == null) || (start != null && requireNotNull(end) <= start)) return null
        val saved = json.optJSONArray("points") ?: return null
        val points = (0 until minOf(saved.length(), MaxMaskVertices)).mapNotNull { index ->
            val point = saved.optJSONArray(index) ?: return@mapNotNull null
            val x = point.optDouble(0).toFloat()
            val y = point.optDouble(1).toFloat()
            if (x in 0f..1f && y in 0f..1f) MaskUv(x, y) else null
        }
        return if (points.isEmpty()) null else CutoutStroke(brush, points, radius, aspect, start, end,
            json.optDouble("softness", .3).toFloat().takeIf { it in 0f..1f } ?: .3f)
    }

    private fun writeRelight(relight: RelightSettings) = JSONObject()
        .put("analysis", relight.analysis)
        .put("highQuality", relight.highQuality)
        .put("strength", relight.strength.toDouble())
        .put("form", relight.form.toDouble())
        .put("highlights", relight.highlightProtection > 0f)
        .put("blacks", relight.blackProtection > 0f)
        .put("highlightProtection", relight.highlightProtection.toDouble())
        .put("blackProtection", relight.blackProtection.toDouble())
        .put("enabled", relight.enabled)
        .put("lights", JSONArray().apply {
            relight.lights.forEach { light ->
                put(JSONObject()
                    .put("id", light.id).put("kind", light.kind.name).put("enabled", light.enabled)
                    .put("x", light.x.toDouble()).put("y", light.y.toDouble())
                    .put("azimuth", light.azimuth.toDouble()).put("elevation", light.elevation.toDouble())
                    .put("intensity", light.intensity.toDouble()).put("warmth", light.warmth.toDouble())
                    .put("temperature", light.temperature?.toDouble())
                    .put("name", light.name).put("maskId", light.maskId)
                    .put("filter", light.filter).put("tint", light.tint.toDouble())
                    .put("aimX", light.aimX?.toDouble()).put("aimY", light.aimY?.toDouble())
                    .put("spotReach", light.spotReach.toDouble())
                    .put("falloff", light.falloff.toDouble()).put("feather", light.feather.toDouble())
                    .put("shadowResponse", light.shadowResponse.toDouble()).put("specular", light.specular.toDouble())
                    .put("roughness", light.roughness.toDouble()).put("lightWrap", light.lightWrap.toDouble())
                    .put("distance", light.distance.toDouble()).put("radius", light.radius.toDouble())
                    .put("softness", light.softness.toDouble()).put("exposure", light.exposure.toDouble()))
            }
        })

    private fun readRelight(json: JSONObject?): RelightSettings {
        if (json == null) return RelightSettings()
        fun JSONObject.number(name: String, default: Float, range: ClosedFloatingPointRange<Float> = 0f..1f): Float =
            optDouble(name, default.toDouble()).toFloat().takeIf { it.isFinite() }?.coerceIn(range) ?: default
        val lights = json.optJSONArray("lights")
        val analysis = json.optString("analysis").takeIf { runCatching { UUID.fromString(it) }.isSuccess }
        return RelightSettings(analysis, (0 until minOf(lights?.length() ?: 0, MaxSceneLights)).mapNotNull { index ->
            val light = lights?.optJSONObject(index) ?: return@mapNotNull null
            val id = light.optString("id").takeIf { runCatching { UUID.fromString(it) }.isSuccess } ?: return@mapNotNull null
            val kind = LightKind.entries.find { it.name == light.optString("kind") } ?: LightKind.Directional
            val radius = light.number("radius", .45f, RelightReachRange)
            val softness = light.number("softness", .5f)
            SceneLight(
                id, kind, light.optBoolean("enabled", true), light.number("x", .7f), light.number("y", .25f),
                light.number("azimuth", 35f, -180f..180f), light.number("elevation", 35f, -90f..90f),
                light.number("intensity", .45f, RelightField.Intensity.range), light.number("warmth", 0f, -1f..1f),
                light.number("distance", .7f, .05f..2f), radius,
                softness, exposure = light.number("exposure", 1f, RelightExposureRange),
                name = light.optString("name").trim().take(60),
                maskId = light.optString("maskId").takeIf { runCatching { UUID.fromString(it) }.isSuccess },
                filter = light.optInt("filter", -1) or 0xff000000.toInt(), tint = light.number("tint", 0f, -1f..1f),
                spotReach = light.number("spotReach", radius, RelightReachRange),
                falloff = light.number("falloff", .5f), feather = light.number("feather", softness),
                aimX = if (light.has("aimX")) light.number("aimX", .5f, RelightAimRange) else null,
                aimY = if (light.has("aimY")) light.number("aimY", .5f, RelightAimRange) else null,
                shadowResponse = light.number("shadowResponse", 0f), specular = light.number("specular", 0f),
                roughness = light.number("roughness", .6f), lightWrap = light.number("lightWrap", 0f),
                temperature = light.optDouble("temperature").toFloat().takeIf { it in RelightField.Temperature.range },
            )
        }.distinctBy { it.id }, json.number("strength", 1f),
            json.number("highlightProtection", if (json.optBoolean("highlights", true)) 1f else 0f),
            json.number("blackProtection", if (json.optBoolean("blacks", true)) 1f else 0f),
            json.number("form", .65f), json.optBoolean("enabled", true), json.optBoolean("highQuality", false))
    }

    private fun readMask(json: JSONObject?): LocalMask? {
        if (json == null) return null
        val defaults = LocalMask()
        fun number(key: String, default: Float, range: ClosedFloatingPointRange<Float>): Float {
            val value = json.optDouble(key, default.toDouble()).toFloat()
            return if (value.isFinite()) value.coerceIn(range) else default
        }
        val shape = MaskShape.entries.firstOrNull { it.name == json.optString("shape") } ?: defaults.shape
        val path = readFreehandPath(json.optJSONArray("vertices"))
        return LocalMask(
            shape = shape,
            center = MaskUv(number("x", defaults.center.x, 0f..1f), number("y", defaults.center.y, 0f..1f)),
            width = number("width", defaults.width, LocalMask.MinSize..LocalMask.MaxSize),
            height = number("height", defaults.height, LocalMask.MinSize..LocalMask.MaxSize),
            rotation = number("rotation", defaults.rotation, -180f..180f),
            feather = number("feather", defaults.feather, 0f..1f),
            opacity = number("opacity", defaults.opacity, 0f..1f),
            inverted = json.optBoolean("inverted"),
            corners = number("corners", 0f, 0f..1f),
            scale = number("scale", 1f, .05f..6f),
            adjustments = readAdjustments(json.optJSONObject("adjustments")),
            motion = readMaskMotion(json.optJSONArray("motion")),
            vertices = path.points,
            tangents = path.tangents,
        )
    }


    private fun writeAdvanced(grade: AdvancedGrade) = JSONObject()
        .put("curves", JSONObject().also { json ->
            grade.curves.forEach { (channel, curve) ->
                json.put(channel.name, writeCurve(curve))
            }
        })
        .put("wheels", JSONObject().also { json ->
            grade.wheels.forEach { (key, value) ->
                json.put(key.name, JSONArray(listOf(value.hue, value.strength, value.brightness)))
            }
        })
        .put("hsl", JSONObject().also { json ->
            grade.hsl.forEach { (key, value) ->
                json.put(key.name, JSONArray(listOf(value.hue, value.saturation, value.luminance)))
            }
        })

    private fun writeCurve(curve: ToneCurve) = JSONArray().apply {
        curve.points.forEach { put(JSONArray(listOf(it.x, it.y))) }
    }

    private fun JSONArray.number(index: Int, range: ClosedFloatingPointRange<Float>, fallback: Float = 0f): Float {
        val value = optDouble(index, fallback.toDouble()).toFloat()
        return if (value.isFinite()) value.coerceIn(range) else fallback
    }

    private fun readCurve(points: JSONArray, channel: CurveChannel): ToneCurve {
        if (points.length() == 0) return channel.neutral
        val values = if (points.optJSONArray(0) != null) {
            (0 until points.length()).mapNotNull { index ->
                val pair = points.optJSONArray(index) ?: return@mapNotNull null
                val x = pair.number(0, 0f..1f, Float.NaN)
                val y = pair.number(1, 0f..1f, Float.NaN)
                if (x.isFinite() && y.isFinite()) ToneCurvePoint(x, y) else null
            }
        } else {
            // Older projects stored five outputs at evenly spaced inputs.
            val legacy = (0..4).map { index ->
                val x = index / 4f
                ToneCurvePoint(x, points.number(index, 0f..1f, x))
            }
                if (legacy.all { it.x == it.y }) return channel.neutral
            legacy
        }
        return ToneCurve.fromPoints(values, channel.shape)
    }

    private fun readAdvanced(json: JSONObject?): AdvancedGrade {
        val curves = CurveChannel.entries.mapNotNull { channel ->
            val points = json?.optJSONObject("curves")?.optJSONArray(channel.name) ?: return@mapNotNull null
            val curve = readCurve(points, channel)
            if (curve == channel.neutral) null else channel to curve
        }.toMap()
        val wheels = WheelRange.entries.mapNotNull { range ->
            val wheel = json?.optJSONObject("wheels")?.optJSONArray(range.name) ?: return@mapNotNull null
            range to WheelGrade(wheel.number(0, 0f..360f), wheel.number(1, 0f..100f), wheel.number(2, -100f..100f))
        }.toMap()
        val hsl = HueBand.entries.mapNotNull { band ->
            val value = json?.optJSONObject("hsl")?.optJSONArray(band.name) ?: return@mapNotNull null
            band to HslGrade(value.number(0, -90f..90f), value.number(1, -100f..100f), value.number(2, -100f..100f))
        }.toMap()
        return AdvancedGrade(curves, wheels, hsl)
    }
}

private fun writeQualifier(q: MaskQualifier) = JSONObject()
    .put("hue", q.hue.toDouble()).put("width", q.width.toDouble()).put("saturation", q.saturation.toDouble())
    .put("luma", q.luma.toDouble()).put("saturationMax", q.saturationMax.toDouble()).put("inverted", q.inverted)
    .put("lumaWidth", q.lumaWidth.toDouble()).put("softness", q.softness.toDouble())

private fun readQualifier(json: JSONObject?): MaskQualifier? {
    if (json == null) return null
    fun value(key: String, default: Float, range: ClosedFloatingPointRange<Float> = 0f..1f): Float {
        val value = json.optDouble(key, default.toDouble()).toFloat()
        return if (value.isFinite()) value.coerceIn(range) else default
    }
    return MaskQualifier(value("hue", 0f), value("width", .12f, 0.02f..0.5f),
        value("saturation", 0f), value("luma", .5f), value("lumaWidth", .5f), value("softness", .25f),
        maxOf(value("saturation", 0f), value("saturationMax", 1f)), json.optBoolean("inverted", false))
}
