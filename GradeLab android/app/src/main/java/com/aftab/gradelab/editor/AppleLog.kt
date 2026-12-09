package com.aftab.gradelab.editor

import android.content.Context
import android.net.Uri
import com.aftab.gradelab.R
import java.io.IOException
import java.nio.channels.FileChannel

internal enum class AppleLogProfile(val tag: String, val label: Int) {
    AppleLog("com.apple.rec2020.apple-log", R.string.apple_log),
    AppleLog2("com.apple.apple-wide-gamut.apple-log", R.string.apple_log_2),
}

internal data class AppleLogMedia(
    val profile: AppleLogProfile, val codec: String, val fullRange: Boolean?, val width: Int, val height: Int,
) {
    val isProRes get() = codec in ProResEntries
}

internal fun inspectAppleLog(context: Context, uri: Uri): AppleLogProfile? = inspectAppleLogMedia(context, uri)?.profile

internal fun inspectAppleLogMedia(context: Context, uri: Uri): AppleLogMedia? = try {
    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { source ->
        source.createInputStream().use { stream ->
            val start = source.startOffset
            val end = source.declaredLength.takeIf { it >= 0 }?.plus(start) ?: stream.channel.size()
            appleLogMedia(stream.channel, start, end)
        }
    }
} catch (_: IOException) {
    null
}

/** Apple Log is signalled by a `logs` extension of a video sample description. */
internal fun appleLogProfile(file: FileChannel, start: Long = 0, end: Long = file.size()): AppleLogProfile? =
    appleLogMedia(file, start, end)?.profile

internal fun appleLogMedia(file: FileChannel, start: Long = 0, end: Long = file.size()): AppleLogMedia? {
    val movie = isoMediaBoxes(file, start, end).firstOrNull { it.type == "moov" } ?: return null
    for (track in isoMediaBoxes(file, movie.payload, movie.end).filter { it.type == "trak" }) {
        val media = isoMediaBoxes(file, track.payload, track.end).firstOrNull { it.type == "mdia" } ?: continue
        val info = isoMediaBoxes(file, media.payload, media.end).firstOrNull { it.type == "minf" } ?: continue
        val table = isoMediaBoxes(file, info.payload, info.end).firstOrNull { it.type == "stbl" } ?: continue
        val description = isoMediaBoxes(file, table.payload, table.end).firstOrNull { it.type == "stsd" } ?: continue
        for (entry in isoMediaBoxes(file, description.payload + 8, description.end).filter { it.type in LogVideoEntries }) {
            var log: IsoMediaBox? = null
            var color: IsoMediaBox? = null
            for (extension in isoMediaBoxes(file, entry.payload + 78, entry.end)) {
                if (extension.type == "logs" && log == null) log = extension
                if (extension.type == "colr" && color == null) color = extension
                if (log != null && color != null) break
            }
            if (log == null || color == null) continue
            if (color.end - color.payload < 10) continue
            val colorInfo = readIsoMediaAt(file, color.payload, 10) ?: continue
            val colorType = colorInfo.readFourCc()
            colorInfo.position(8)
            if (colorType !in setOf("nclc", "nclx") || colorInfo.short.toInt() != 9) continue
            val fullRange = if (colorType == "nclx" && color.end - color.payload >= 11) {
                readIsoMediaAt(file, color.payload + 10, 1)?.get()?.let { it.toInt() and 0x80 != 0 }
            } else null
            val size = log.end - log.payload
            val profile = AppleLogProfile.entries.firstOrNull { it.tag.length.toLong() == size } ?: continue
            val tag = readIsoMediaAt(file, log.payload, size.toInt())?.array()?.decodeToString()
            if (profile.tag == tag) {
                val dimensions = readIsoMediaAt(file, entry.payload + 24, 4) ?: continue
                return AppleLogMedia(profile, entry.type, fullRange, dimensions.short.toInt() and 0xffff,
                    dimensions.short.toInt() and 0xffff)
            }
        }
    }
    return null
}

private val ProResEntries = setOf("apco", "apcs", "apcn", "apch")
private val LogVideoEntries = setOf("hvc1", "hev1", "avc1", "avc3") + ProResEntries
