package com.aftab.gradelab.editor

import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal enum class PhotoProfile { Icc, Tagged, Untagged, Unknown }

internal data class PhotoMetadata(
    val mime: String,
    val fileBytes: Long,
    val orientation: Int?,
    val containerOrientation: Boolean,
    val dpi: Pair<Double, Double>?,
    val captured: String?,
    val bitDepth: Int?,
    val colorName: String?,
    val colorModel: String?,
    val profile: PhotoProfile,
    val hasAlpha: Boolean,
    val gainMap: Boolean,
)

internal fun readPhotoMetadata(file: File): PhotoMetadata {
    lateinit var mime: String
    var color: ColorSpace? = null
    val sample = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        mime = info.mimeType
        color = info.colorSpace
        val target = ExportDimensions(info.size.width, info.size.height).limitedTo(256)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSize(target.width, target.height)
    }
    val alpha = sample.hasAlpha()
    val decodedGainMap = Build.VERSION.SDK_INT >= 34 && sample.hasGainmap()
    sample.recycle()
    val exif = photoExif(file)
    val header = inspectPhotoHeader(file, mime)
    val profile = if (header.profile in setOf(PhotoProfile.Untagged, PhotoProfile.Unknown) &&
        exif?.getAttributeInt(ExifInterface.TAG_COLOR_SPACE, -1) == 1) PhotoProfile.Tagged else header.profile
    val bitDepth = header.bitDepth ?: exif?.getAttribute(ExifInterface.TAG_BITS_PER_SAMPLE)
        ?.split(',')?.mapNotNull { it.trim().toIntOrNull()?.takeIf { bits -> bits in 1..64 } }?.maxOrNull()
    return PhotoMetadata(
        mime, file.length(), header.orientation
            ?: exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)?.takeIf { it in 1..8 },
        header.orientation != null,
        exif?.captureDpi() ?: header.dpi,
        exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME),
        bitDepth, color?.name, if (header.gray) "Grayscale" else color?.model?.name,
        profile, header.alpha ?: alpha, decodedGainMap || header.gainMap,
    )
}

private fun ExifInterface.captureDpi(): Pair<Double, Double>? {
    val multiplier = when (getAttributeInt(ExifInterface.TAG_RESOLUTION_UNIT, 0)) {
        2 -> 1.0
        3 -> 2.54
        else -> return null
    }
    val x = getAttributeDouble(ExifInterface.TAG_X_RESOLUTION, 0.0).takeIf { it.isFinite() && it > 0 }
    val y = getAttributeDouble(ExifInterface.TAG_Y_RESOLUTION, 0.0).takeIf { it.isFinite() && it > 0 }
    val width = x ?: y ?: return null
    return width * multiplier to (y ?: width) * multiplier
}

private data class PhotoHeader(
    val bitDepth: Int? = null,
    val profile: PhotoProfile = PhotoProfile.Untagged,
    val alpha: Boolean? = null,
    val gray: Boolean = false,
    val gainMap: Boolean = false,
    val dpi: Pair<Double, Double>? = null,
    val orientation: Int? = null,
)

private fun inspectPhotoHeader(file: File, mime: String): PhotoHeader =
    RandomAccessFile(file, "r").use { input ->
        when (mime) {
            "image/jpeg", "image/jpeg-r" -> jpegPhotoHeader(input)
            "image/png" -> pngPhotoHeader(input)
            "image/webp" -> webpPhotoHeader(input)
            "image/heif", "image/heic", "image/avif" -> heifPhotoHeader(input.channel)
            else -> PhotoHeader(profile = PhotoProfile.Unknown)
        }
    }

private fun jpegPhotoHeader(input: RandomAccessFile): PhotoHeader {
    var header = PhotoHeader(alpha = false)
    if (input.length() < 2 || input.readUnsignedShort() != 0xffd8) return PhotoHeader()
    while (input.length() - input.filePointer >= 4 && input.readUnsignedByte() == 0xff) {
        var marker = input.readUnsignedByte()
        while (marker == 0xff && input.filePointer < input.length()) marker = input.readUnsignedByte()
        if (marker == 0xd9 || marker == 0xda || input.length() - input.filePointer < 2) break
        val count = input.readUnsignedShort() - 2
        val end = input.filePointer + count
        if (count < 0 || end > input.length()) break
        when {
            marker == 0xe0 && count >= 12 && input.readAscii(5) == "JFIF\u0000" -> {
                input.skipBytes(2)
                val multiplier = when (input.readUnsignedByte()) {
                    1 -> 1.0
                    2 -> 2.54
                    else -> 0.0
                }
                val x = input.readUnsignedShort() * multiplier
                val y = input.readUnsignedShort() * multiplier
                if (x > 0 && y > 0) header = header.copy(dpi = x to y)
            }
            marker == 0xe1 -> {
                val xmp = input.readAscii(count)
                if ("hdr-gain-map" in xmp || "Item:Semantic=\"GainMap\"" in xmp) header = header.copy(gainMap = true)
            }
            marker == 0xe2 && count >= 12 && input.readAscii(12) == "ICC_PROFILE\u0000" ->
                header = header.copy(profile = PhotoProfile.Icc)
            marker in JpegStartOfFrame && count >= 6 -> {
                val depth = input.readUnsignedByte()
                input.skipBytes(4)
                header = header.copy(bitDepth = depth, gray = input.readUnsignedByte() == 1)
            }
        }
        input.seek(end)
    }
    return header
}

private val JpegStartOfFrame = (0xc0..0xcf).filterNot { it in listOf(0xc4, 0xc8, 0xcc) }.toSet()

private fun pngPhotoHeader(input: RandomAccessFile): PhotoHeader {
    var header = PhotoHeader(alpha = false)
    if (input.length() < 8) return PhotoHeader()
    input.seek(8)
    while (input.length() - input.filePointer >= 12) {
        val count = Integer.toUnsignedLong(input.readInt())
        val type = input.readAscii(4)
        val end = input.filePointer + count + 4
        if (end > input.length() || type == "IDAT" || type == "IEND") break
        when {
            type == "IHDR" && count >= 10 -> {
                input.skipBytes(8)
                val depth = input.readUnsignedByte()
                val channels = input.readUnsignedByte()
                header = header.copy(bitDepth = depth, gray = channels == 0 || channels == 4,
                    alpha = channels == 4 || channels == 6)
            }
            type == "tRNS" -> header = header.copy(alpha = true)
            type == "iCCP" -> header = header.copy(profile = PhotoProfile.Icc)
            type in setOf("sRGB", "cICP", "gAMA", "cHRM") && header.profile != PhotoProfile.Icc ->
                header = header.copy(profile = PhotoProfile.Tagged)
            type == "pHYs" && count == 9L -> {
                val x = Integer.toUnsignedLong(input.readInt())
                val y = Integer.toUnsignedLong(input.readInt())
                if (input.readUnsignedByte() == 1 && x > 0 && y > 0) header = header.copy(dpi = x * .0254 to y * .0254)
            }
        }
        input.seek(end)
    }
    return header
}

private fun webpPhotoHeader(input: RandomAccessFile): PhotoHeader {
    if (input.length() < 12) return PhotoHeader()
    input.seek(12)
    var profile = PhotoProfile.Untagged
    while (input.length() - input.filePointer >= 8) {
        val type = input.readAscii(4)
        val count = Integer.toUnsignedLong(Integer.reverseBytes(input.readInt()))
        val end = input.filePointer + count + count % 2
        if (end > input.length()) break
        if (type == "ICCP") {
            profile = PhotoProfile.Icc
            break
        }
        input.seek(end)
    }
    return PhotoHeader(bitDepth = 8, profile = profile)
}

private fun heifPhotoHeader(file: FileChannel): PhotoHeader {
    val meta = isoMediaBoxes(file, 0, file.size()).firstOrNull { it.type == "meta" } ?: return PhotoHeader()
    val items = isoMediaBoxes(file, meta.payload + 4, meta.end).toList()
    val item = items.firstOrNull { it.type == "pitm" }?.let { box ->
        val bytes = file.readBoxPrefix(box, 8) ?: return@let null
        if (bytes.remaining() < 6) return@let null
        val version = bytes.int ushr 24
        if (version == 0) bytes.short.toInt() and 0xffff else if (bytes.remaining() >= 4) bytes.int else null
    }
    val iprp = items.firstOrNull { it.type == "iprp" } ?: return PhotoHeader()
    val iprpBoxes = isoMediaBoxes(file, iprp.payload, iprp.end).toList()
    val container = iprpBoxes.firstOrNull { it.type == "ipco" } ?: return PhotoHeader()
    val properties = isoMediaBoxes(file, container.payload, container.end).toList()
    val indexes = if (item == null) emptyList() else iprpBoxes.filter { it.type == "ipma" }
        .flatMap { readHeifPropertyIndexes(file, it, item) }
    val primary = indexes.mapNotNull { properties.getOrNull(it - 1) }
    val gain = properties.asSequence().filter { it.type == "auxC" }.any { box ->
        val name = file.readBoxPrefix(box, 256)?.array()?.decodeToString().orEmpty()
        "gainmap" in name.lowercase() || "21496" in name
    }
    val profile = primary.filter { it.type == "colr" }
        .mapNotNull { file.readBoxPrefix(it, 4)?.takeIf { value -> value.remaining() == 4 }?.readFourCc() }.let {
        when {
            it.any { type -> type == "rICC" || type == "prof" } -> PhotoProfile.Icc
            it.isNotEmpty() -> PhotoProfile.Tagged
            else -> PhotoProfile.Untagged
        }
    }
    val pixi = primary.firstOrNull { it.type == "pixi" }?.let { file.readBoxPrefix(it, 9) }
    val count = pixi?.takeIf { it.remaining() >= 5 }?.get(4)?.toInt()?.and(255)
    val bits = if (count != null && count in 1..4 && pixi.limit() >= 5 + count) {
        (0 until count).maxOf { pixi.get(5 + it).toInt() and 255 }
    } else {
        primary.firstNotNullOfOrNull { property ->
            when (property.type) {
                "hvcC" -> file.readBoxPrefix(property, 18)?.takeIf { it.limit() >= 18 }
                    ?.let { 8 + (it.get(17).toInt() and 7) }
                "av1C" -> file.readBoxPrefix(property, 3)?.takeIf { it.limit() >= 3 }?.get(2)?.toInt()?.let {
                    if (it and 0x40 == 0) 8 else if (it and 0x20 != 0) 12 else 10
                }
                else -> null
            }
        }
    }
    return PhotoHeader(bits, profile, gray = count == 1, gainMap = gain, orientation = heifOrientation(file, primary))
}

private fun heifOrientation(file: FileChannel, properties: List<IsoMediaBox>): Int? {
    fun flag(type: String) = properties.firstOrNull { it.type == type }
        ?.let { file.readBoxPrefix(it, 1) }?.takeIf { it.hasRemaining() }?.get()?.toInt()
    val rotation = flag("irot")?.and(3)
    val mirror = flag("imir")?.and(1)
    if (rotation == null && mirror == null) return null
    // HEIF stores quarter turns counterclockwise and applies mirroring after
    // rotation. Rows map each rotation to the equivalent EXIF orientation.
    val orientations = arrayOf(
        intArrayOf(1, 4, 2),
        intArrayOf(8, 7, 5),
        intArrayOf(3, 2, 4),
        intArrayOf(6, 5, 7),
    )
    return orientations[rotation ?: 0][mirror?.plus(1) ?: 0]
}

private fun readHeifPropertyIndexes(file: FileChannel, box: IsoMediaBox, primary: Int): List<Int> {
    // ipma associates properties with item IDs. Thumbnail and gain-map
    // properties can describe a different bit depth or profile.
    if (box.end - box.payload !in 8L..1_048_576L) return emptyList()
    val bytes = file.readBoxPrefix(box, (box.end - box.payload).toInt()) ?: return emptyList()
    val flags = bytes.int
    val itemSize = if (flags ushr 24 == 0) 2 else 4
    val associationSize = if (flags and 1 == 0) 1 else 2
    val count = bytes.int
    if (count < 0 || count > bytes.remaining() / (itemSize + 1)) return emptyList()
    repeat(count) {
        if (bytes.remaining() < itemSize + 1) return emptyList()
        val id = if (itemSize == 2) bytes.short.toInt() and 0xffff else bytes.int
        val associations = bytes.get().toInt() and 255
        val size = associations * associationSize
        if (bytes.remaining() < size) return emptyList()
        if (id == primary) return List(associations) {
            if (associationSize == 1) bytes.get().toInt() and 0x7f else bytes.short.toInt() and 0x7fff
        }
        bytes.position(bytes.position() + size)
    }
    return emptyList()
}

private fun FileChannel.readBoxPrefix(box: IsoMediaBox, maximum: Int): ByteBuffer? =
    readIsoMediaAt(this, box.payload, minOf(box.end - box.payload, maximum.toLong()).toInt())

private fun RandomAccessFile.readAscii(count: Int): String = ByteArray(count).also(::readFully).decodeToString()
