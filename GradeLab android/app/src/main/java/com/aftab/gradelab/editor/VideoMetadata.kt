package com.aftab.gradelab.editor

import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.NalUnitUtil
import java.io.File
import java.nio.channels.FileChannel
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale
import kotlin.math.roundToLong

internal data class VideoMetadata(
    val fileSize: Long? = null,
    val bitrate: Long? = null,
    val created: Instant? = null,
    val codec: String? = null,
    val audioTracks: Int? = null,
    val primaries: String? = null,
    val transfer: String? = null,
    val matrix: String? = null,
    val bitDepth: Int? = null,
    val dynamicRange: String? = null,
)

/** Inspect the imported file, even when playback uses a transcoded editing copy. */
@UnstableApi
internal fun readVideoMetadata(file: File, asset: VideoAsset): VideoMetadata {
    val movie = runCatching {
        file.inputStream().use { movieMetadata(it.channel, asset.durationMs) }
    }.getOrNull() ?: VideoMetadata()
    val tracks = runCatching {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            List(extractor.trackCount, extractor::getTrackFormat)
        } finally {
            extractor.release()
        }
    }.getOrNull()
    val video = tracks?.firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
    val standard = video?.getInteger(MediaFormat.KEY_COLOR_STANDARD, 0)
    val transfer = video?.getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0)
    val log = asset.appleLog
    val created = runCatching {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.let(::videoCaptureDate)
        }
    }.getOrNull()
    val range = when {
        log != null -> "Log"
        movie.dynamicRange != null -> movie.dynamicRange
        transfer == MediaFormat.COLOR_TRANSFER_HLG -> "HDR · HLG"
        transfer == MediaFormat.COLOR_TRANSFER_ST2084 -> "HDR · PQ"
        asset.videoColor == VideoColor.Hlg -> "HDR · HLG"
        asset.videoColor == VideoColor.Hdr10 -> "HDR · PQ"
        transfer == MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR"
        else -> null
    }
    return movie.copy(
        fileSize = file.length().takeIf { it > 0 },
        created = created ?: movie.created,
        bitrate = movie.bitrate ?: video?.getNumber(MediaFormat.KEY_BIT_RATE)?.toLong()?.takeIf { it > 0 }
            ?: asset.sourceBitrate?.toLong()?.takeIf { it > 0 },
        codec = movie.codec ?: exportCodecLabel(video?.getString(MediaFormat.KEY_MIME) ?: asset.videoMime),
        audioTracks = movie.audioTracks ?: tracks?.takeIf { video != null }
            ?.count { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true },
        primaries = movie.primaries ?: when {
            log == AppleLogProfile.AppleLog2 -> "Apple Wide Gamut"
            log == AppleLogProfile.AppleLog || standard == MediaFormat.COLOR_STANDARD_BT2020 -> "BT.2020"
            standard == MediaFormat.COLOR_STANDARD_BT709 -> "BT.709"
            standard == MediaFormat.COLOR_STANDARD_BT601_PAL -> "BT.470 BG"
            standard == MediaFormat.COLOR_STANDARD_BT601_NTSC -> "SMPTE 170M"
            else -> null
        },
        transfer = movie.transfer ?: when (transfer) {
            MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
            MediaFormat.COLOR_TRANSFER_ST2084 -> "PQ (SMPTE ST 2084)"
            MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR"
            MediaFormat.COLOR_TRANSFER_LINEAR -> "Linear"
            else -> null
        },
        matrix = movie.matrix ?: when (standard) {
            MediaFormat.COLOR_STANDARD_BT709 -> "BT.709"
            MediaFormat.COLOR_STANDARD_BT2020 -> "BT.2020"
            MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC -> "BT.601"
            else -> null
        },
        bitDepth = movie.bitDepth ?: video?.let { runCatching { it.codedDepth() }.getOrNull() },
        dynamicRange = range,
    )
}

private val captureFormat = DateTimeFormatterBuilder().appendPattern("uuuuMMdd'T'HHmmss")
    .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).appendOffsetId().toFormatter(Locale.ROOT)

internal fun videoCaptureDate(value: String): Instant? =
    runCatching { OffsetDateTime.parse(value, captureFormat).toInstant() }.getOrNull()
        ?.takeIf { it > Instant.EPOCH }

@UnstableApi
private fun MediaFormat.codedDepth(): Int? {
    val mime = getString(MediaFormat.KEY_MIME)
    val data = getByteBuffer("csd-0")?.duplicate()?.takeIf { it.remaining() in 5..1_048_576 }
    if (data != null && (mime == MimeTypes.VIDEO_H264 || mime == MimeTypes.VIDEO_H265)) {
        val bytes = ByteArray(data.remaining()).also { data.get(it) }
        for (i in 3 until bytes.size) {
            if (bytes[i - 1].toInt() != 1 || bytes[i - 2].toInt() != 0 || bytes[i - 3].toInt() != 0) continue
            val header = bytes[i].toInt()
            val depth = when {
                mime == MimeTypes.VIDEO_H264 && (header and 31) == 7 ->
                    runCatching { NalUnitUtil.parseSpsNalUnit(bytes, i, bytes.size).bitDepthLumaMinus8 }.getOrNull()
                mime == MimeTypes.VIDEO_H265 && ((header shr 1) and 63) == 33 ->
                    runCatching { NalUnitUtil.parseH265SpsNalUnit(bytes, i, bytes.size, null).bitDepthLumaMinus8 }.getOrNull()
                else -> null
            }
            if (depth != null && depth in 0..8) return depth + 8
        }
    }
    val profile = getInteger(MediaFormat.KEY_PROFILE, 0)
    return when (mime) {
        MimeTypes.VIDEO_H264 -> when (profile) {
            CodecProfileLevel.AVCProfileBaseline, CodecProfileLevel.AVCProfileMain, CodecProfileLevel.AVCProfileHigh -> 8
            else -> null
        }
        MimeTypes.VIDEO_H265 -> when (profile) {
            CodecProfileLevel.HEVCProfileMain -> 8
            CodecProfileLevel.HEVCProfileMain10, CodecProfileLevel.HEVCProfileMain10HDR10,
            CodecProfileLevel.HEVCProfileMain10HDR10Plus -> 10
            else -> null
        }
        else -> null
    }
}

// Read the independent colour tags and sample sizes. A movie-wide bitrate includes audio.
internal fun movieMetadata(file: FileChannel, durationMs: Long): VideoMetadata? {
    fun IsoMediaBox.child(type: String) = isoMediaBoxes(file, payload, end).firstOrNull { it.type == type }
    fun IsoMediaBox.read(count: Int, skip: Int = 0) =
        if (end - payload >= skip + count) readIsoMediaAt(file, payload + skip, count) else null
    val movie = isoMediaBoxes(file, 0, file.size()).firstOrNull { it.type == "moov" } ?: return null
    val creation = movie.child("mvhd")?.let { header ->
        val seconds = when (header.read(1)?.get()?.toInt()) {
            0 -> header.read(4, 4)?.int?.toLong()?.and(0xffffffffL)
            1 -> header.read(8, 4)?.long
            else -> null
        }
        // Movie time starts in 1904. Ignore unset and out-of-range dates.
        seconds?.takeIf { it in 2_082_844_801L..253_402_300_799L }?.let { Instant.ofEpochSecond(it - 2_082_844_800L) }
    }
    var result: VideoMetadata? = null
    var audio = 0
    var knownHandlers = true
    for (track in isoMediaBoxes(file, movie.payload, movie.end).filter { it.type == "trak" }) {
        val media = track.child("mdia") ?: continue
        when (media.child("hdlr")?.read(4, 8)?.readFourCc()) {
            "soun" -> {
                audio++
                continue
            }
            null -> knownHandlers = false
            "vide" -> Unit
            else -> continue
        }
        if (result != null) continue
        val table = media.child("minf")?.child("stbl") ?: continue
        val description = table.child("stsd") ?: continue
        val entry = isoMediaBoxes(file, description.payload + 8, description.end)
            .firstOrNull { it.type in VideoEntryNames } ?: continue
        val extensions = isoMediaBoxes(file, entry.payload + 78, entry.end)
        val color = extensions.firstOrNull { it.type == "colr" }?.read(10)
            ?.takeIf { it.readFourCc() in listOf("nclc", "nclx") }
        val primary = color?.short?.toInt()
        val transfer = color?.short?.toInt()
        val matrix = color?.short?.toInt()
        val depth = when (entry.type) {
            "apco", "apcs", "apcn", "apch" -> 10
            "hvc1", "hev1" -> extensions.firstOrNull { it.type == "hvcC" }?.read(19)
                ?.takeIf { it.get(0).toInt() == 1 }?.let { 8 + (it.get(17).toInt() and 7) }
            else -> null
        }
        val bytes = table.child("stsz")?.let { sampleBytes(file, it) }
        result = VideoMetadata(
            codec = VideoEntryNames[entry.type], created = creation, bitDepth = depth,
            bitrate = if (durationMs > 0 && bytes != null) (bytes * 8000.0 / durationMs).roundToLong() else null,
            primaries = when (primary) {
                1 -> "BT.709"
                4 -> "BT.470 M"
                5 -> "BT.470 BG"
                6 -> "SMPTE 170M"
                7 -> "SMPTE 240M"
                9 -> "BT.2020"
                11 -> "DCI-P3"
                12 -> "Display P3"
                else -> null
            },
            transfer = when (transfer) {
                1 -> "BT.709"
                4 -> "Gamma 2.2"
                5 -> "Gamma 2.8"
                6 -> "SMPTE 170M"
                7 -> "SMPTE 240M"
                8 -> "Linear"
                13 -> "sRGB"
                14 -> "BT.2020 (10-bit)"
                15 -> "BT.2020 (12-bit)"
                16 -> "PQ (SMPTE ST 2084)"
                18 -> "HLG"
                else -> null
            },
            matrix = when (matrix) {
                0 -> "Identity (RGB)"
                1 -> "BT.709"
                5, 6 -> "BT.601"
                7 -> "SMPTE 240M"
                9 -> "BT.2020 NCL"
                10 -> "BT.2020 CL"
                14 -> "ICtCp"
                else -> null
            },
            dynamicRange = when (transfer) {
                16 -> "HDR · PQ"
                18 -> "HDR · HLG"
                1, 4, 5, 6, 7, 13, 14, 15 -> "SDR"
                else -> null
            },
        )
    }
    return result?.copy(audioTracks = audio.takeIf { knownHandlers }) ?: VideoMetadata(created = creation)
}

private val VideoEntryNames = mapOf(
    "hvc1" to "HEVC", "hev1" to "HEVC", "avc1" to "H.264", "avc3" to "H.264",
    "apco" to "ProRes 422 Proxy", "apcs" to "ProRes 422 LT", "apcn" to "ProRes 422", "apch" to "ProRes 422 HQ",
)

private fun sampleBytes(file: FileChannel, box: IsoMediaBox): Long? {
    if (box.end - box.payload < 12) return null
    val header = readIsoMediaAt(file, box.payload + 4, 8) ?: return null
    val fixed = header.int.toLong() and 0xffffffffL
    val count = header.int.toLong() and 0xffffffffL
    if (count !in 1L..10_000_000L) return null
    if (fixed > 0) return (fixed * count).takeIf { it <= file.size() }
    if (box.end - box.payload - 12 < count * 4) return null
    var total = 0L
    var offset = 0L
    while (offset < count) {
        val batch = minOf(4096L, count - offset).toInt()
        val sizes = readIsoMediaAt(file, box.payload + 12 + offset * 4, batch * 4) ?: return null
        repeat(batch) { total += sizes.int.toLong() and 0xffffffffL }
        offset += batch
    }
    return total.takeIf { it in 1..file.size() }
}
