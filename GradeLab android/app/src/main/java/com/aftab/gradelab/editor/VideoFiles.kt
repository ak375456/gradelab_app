package com.aftab.gradelab.editor

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.media3.common.MimeTypes
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToLong

internal data class EditorSource(val uri: Uri, val name: String, val kind: MediaKind = MediaKind.Video)

internal class UnsupportedSource : IOException()

internal class AppleLogDecoderUnavailable : IOException()

internal fun appleLogProxyEdge(width: Int, height: Int): Int? = runCatching {
    val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS)
    val mime = MimeTypes.VIDEO_VP9
    val profile = MediaCodecInfo.CodecProfileLevel.VP9Profile2
    val hardware = codecs.codecInfos.any { codec ->
        !codec.isEncoder && codec.isHardwareAccelerated && mime in codec.supportedTypes &&
            codec.getCapabilitiesForType(mime).profileLevels.any { it.profile == profile }
    }
    if (width <= 0 || height <= 0) return@runCatching 1280
    val sourceEdge = maxOf(width, height)
    val maximum = sourceEdge.coerceAtMost(if (hardware) 4096 else 1920)
    sequenceOf(maximum, 3840, 2560, 1920, 1280, 960, 720, 480)
        .filter { it <= maximum }.distinct()
        .firstOrNull { edge ->
            fun scale(length: Int): Int = ((length * (edge.toDouble() / sourceEdge)).roundToLong().toInt() and -2).coerceAtLeast(2)
            val format = MediaFormat.createVideoFormat(mime, scale(width), scale(height)).apply {
                setInteger(MediaFormat.KEY_PROFILE, profile)
            }
            codecs.findDecoderForFormat(format) != null
        }
}.getOrNull()

internal fun supportsAppleLogDecoder(context: Context, uri: Uri): Boolean = runCatching {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val source = (0 until extractor.trackCount).asSequence().map(extractor::getTrackFormat)
            .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return@runCatching false
        val mime = source.getString(MediaFormat.KEY_MIME) ?: return@runCatching false
        val profile = when (mime) {
            MimeTypes.VIDEO_H265 -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
            MimeTypes.VIDEO_VP9 -> MediaCodecInfo.CodecProfileLevel.VP9Profile2
            MimeTypes.VIDEO_H264 -> source.getInteger(MediaFormat.KEY_PROFILE, 0)
            else -> return@runCatching false
        }
        val width = source.getInteger(MediaFormat.KEY_WIDTH, 0)
        val height = source.getInteger(MediaFormat.KEY_HEIGHT, 0)
        if (width <= 0 || height <= 0) return@runCatching false
        val format = MediaFormat.createVideoFormat(mime, width, height).apply {
            if (profile != 0) setInteger(MediaFormat.KEY_PROFILE, profile)
        }
        MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format) != null
    } finally {
        extractor.release()
    }
}.getOrDefault(false)

/** A paused preview holds the latest frame already reached by the playhead. */
internal suspend fun frameAtOrBefore(
    context: Context, uri: Uri, startUs: Long, targetUs: Long, exact: Boolean = false,
): Long {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: if (exact) throw UnsupportedSource() else return targetUs
        extractor.selectTrack(track)
        extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        var best: Long? = null
        var next: Long? = null
        while (extractor.sampleTrackIndex >= 0) {
            currentCoroutineContext().ensureActive()
            val timeUs = extractor.sampleTime
            if (timeUs > targetUs && (next == null || timeUs < next)) next = timeUs
            if (timeUs > targetUs && extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) break
            if (timeUs in startUs..targetUs && (best == null || timeUs > best)) best = timeUs
            if (!extractor.advance()) break
        }
        return best ?: if (exact) next ?: throw UnsupportedSource() else targetUs
    } finally {
        extractor.release()
    }
}

internal fun inspectVideo(
    context: Context, uri: Uri, id: String, name: String, knownLog: AppleLogProfile? = null,
    knownLogFullRange: Boolean? = null,
    preparedCameraSource: Boolean = false,
): VideoAsset {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val tracks = (0 until extractor.trackCount).map(extractor::getTrackFormat)
        val video = tracks.firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            ?: throw UnsupportedSource()
        val log = knownLog ?: inspectAppleLog(context, uri)
        val color = if (log != null) VideoColor.Sdr else video.videoColor() ?: throw UnsupportedSource()
        val mime = video.getString(MediaFormat.KEY_MIME)
        if (mime != MimeTypes.VIDEO_H264 && mime != MimeTypes.VIDEO_H265 && !((knownLog != null || preparedCameraSource) && mime == MimeTypes.VIDEO_VP9)) {
            throw UnsupportedSource()
        }
        val duration = video.getLong(MediaFormat.KEY_DURATION, 0L) / 1000
        val reportedDuration = if (duration > 0) duration else mediaDuration(context, uri)
        val w = video.getInteger(MediaFormat.KEY_WIDTH, 0)
        val h = video.getInteger(MediaFormat.KEY_HEIGHT, 0)
        if (reportedDuration <= 0 || w <= 0 || h <= 0) throw UnsupportedSource()
        val rotation = video.getInteger(MediaFormat.KEY_ROTATION, 0)
        val rotated = rotation % 180 != 0
        val reportedFps = video.getNumber(MediaFormat.KEY_FRAME_RATE)?.toDouble()
        val fps = reportedFps?.takeIf { it.isFinite() && it > 0 } ?: 30.0
        val frameMs = (1000.0 / fps)
            .roundToLong().coerceIn(1, reportedDuration)
        return VideoAsset(
            id, name, reportedDuration, frameMs, if (rotated) h else w, if (rotated) w else h,
            tracks.any { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true },
            videoColor = color,
            nominalFrameRate = fps.coerceIn(1.0, 240.0),
            videoMime = mime,
            sourceBitrate = video.getInteger(MediaFormat.KEY_BIT_RATE, 0).takeIf { it > 0 },
            appleLog = log,
            appleLogFullRange = knownLogFullRange ?: (video.getInteger(MediaFormat.KEY_COLOR_RANGE, 0) != MediaFormat.COLOR_RANGE_LIMITED),
        )
    } finally {
        extractor.release()
    }
}

internal fun inspectTimelineAudio(context: Context, uri: Uri, id: String, name: String): VideoAsset =
    MediaExtractor().let { extractor ->
        try {
            extractor.setDataSource(context, uri, null)
            val audio = (0 until extractor.trackCount).map(extractor::getTrackFormat).firstOrNull {
                it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw UnsupportedSource()
            val reported = audio.getLong(MediaFormat.KEY_DURATION, 0) / 1000
            val duration = if (reported > 0) reported else mediaDuration(context, uri)
            if (duration <= 0) throw UnsupportedSource()
            VideoAsset(id, name, duration, minOf(10, duration), 1, 1, true, TimelineMedia.Audio)
        } finally {
            extractor.release()
        }
    }

private fun mediaDuration(context: Context, uri: Uri): Long =
    MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    }

private fun MediaFormat.videoColor() =
    videoColor(getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0), getInteger(MediaFormat.KEY_COLOR_STANDARD, 0))

internal fun matchesHdrExport(file: File, expected: VideoColor): Boolean {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.absolutePath)
        val video = (0 until extractor.trackCount).asSequence().map(extractor::getTrackFormat)
            .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return false
        video.getString(MediaFormat.KEY_MIME) == MimeTypes.VIDEO_H265 && video.videoColor() == expected &&
            video.getInteger(MediaFormat.KEY_PROFILE, 0) != MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
    } finally {
        extractor.release()
    }
}

internal fun readExportedVideoSize(file: File): ExportDimensions? = runCatching {
    MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(file.absolutePath)
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        when {
            width < 1 || height < 1 -> null
            rotation % 180 != 0 -> ExportDimensions(height, width)
            else -> ExportDimensions(width, height)
        }
    }
}.getOrNull()

internal fun sourceName(context: Context, uri: Uri, defaultName: String): String {
    val name = context.contentResolver.query(
        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
    )?.use { if (it.moveToFirst()) it.getString(0) else null }

    // The system picker can replace the original filename with its own media identifier.
    val title = name?.takeIf { it.isNotBlank() && it.substringBeforeLast('.') != uri.lastPathSegment }
    return title ?: defaultName
}

internal fun inspectExportedVideo(file: File): ExportVideoReport {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.absolutePath)
        val track = (0 until extractor.trackCount).asSequence().map(extractor::getTrackFormat)
            .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: error("Missing video track")
        val fps = track.getNumber(MediaFormat.KEY_FRAME_RATE)?.toDouble()?.takeIf { it.isFinite() && it > 0 }
        ExportVideoReport(readExportedVideoSize(file), fps, exportCodecLabel(track.getString(MediaFormat.KEY_MIME)))
    } finally {
        extractor.release()
    }
}

internal suspend fun saveExport(
    context: Context, rendered: File, name: String, kind: MediaKind, type: ExportFileType,
): Uri {
    val resolver = context.contentResolver
    val collection = when (kind) {
        MediaKind.Photo -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        MediaKind.Video -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        MediaKind.Audio -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }
    val directory = when (kind) {
        MediaKind.Photo -> Environment.DIRECTORY_PICTURES
        MediaKind.Video -> Environment.DIRECTORY_MOVIES
        MediaKind.Audio -> Environment.DIRECTORY_MUSIC
    }
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, type.mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$directory/GradeLab")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(collection, values)
        ?: throw IOException("Could not create export destination")
    var published = false
    try {
        val output = resolver.openOutputStream(uri) ?: throw IOException("Could not open export")
        output.use { destination ->
            rendered.inputStream().use { input -> input.copyMediaTo(destination) }
        }
        currentCoroutineContext().ensureActive()
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        if (resolver.update(uri, values, null, null) != 1) {
            throw IOException("Could not publish export")
        }
        published = true
        return uri
    } finally {
        if (!published) resolver.delete(uri, null, null)
    }
}

internal suspend fun InputStream.copyMediaTo(destination: OutputStream) {
    val buffer = ByteArray(64 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return
        destination.write(buffer, 0, count)
    }
}
