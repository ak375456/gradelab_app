package com.aftab.gradelab.editor

import android.graphics.Bitmap
import androidx.exifinterface.media.ExifInterface
import java.io.DataInputStream
import java.io.File
import java.io.IOException

// Copy capture fields individually. The source can also contain location, device
// identifiers, a thumbnail, and encoding tags that do not describe the grade.
private val CaptureTags = listOf(
    ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
    ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_LENS_SPECIFICATION,
    ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
    ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
    ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
    ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_APERTURE_VALUE,
    ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
    ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_EXPOSURE_MODE, ExifInterface.TAG_EXPOSURE_PROGRAM,
    ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
    ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
    ExifInterface.TAG_X_RESOLUTION, ExifInterface.TAG_Y_RESOLUTION, ExifInterface.TAG_RESOLUTION_UNIT,
)

internal fun photoExif(file: File): ExifInterface? = try {
    ExifInterface(file)
} catch (_: IOException) {
    null
}

internal fun photoCaptureMetadata(file: File): Map<String, String> {
    val exif = photoExif(file) ?: return emptyMap()
    val tags = CaptureTags.mapNotNull { tag -> exif.getAttribute(tag)?.takeIf { it.isNotBlank() }?.let { tag to it } }
        .toMap().toMutableMap()
    // These EXIF orientations exchange the horizontal and vertical axes.
    if (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) in 5..8) {
        val x = tags.remove(ExifInterface.TAG_X_RESOLUTION)
        val y = tags.remove(ExifInterface.TAG_Y_RESOLUTION)
        if (x != null) tags[ExifInterface.TAG_Y_RESOLUTION] = x
        if (y != null) tags[ExifInterface.TAG_X_RESOLUTION] = y
    }
    return tags
}

internal fun writePhotoExif(file: File, capture: Map<String, String>, size: ExportDimensions) {
    if (capture.isEmpty()) return
    val exif = ExifInterface(file)
    capture.forEach(exif::setAttribute)
    exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
    exif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, size.width.toString())
    exif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, size.height.toString())
    exif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, size.width.toString())
    exif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, size.height.toString())
    exif.saveAttributes()
}

internal fun heicPhotoExif(directory: File, capture: Map<String, String>, size: ExportDimensions): ByteArray? {
    if (capture.isEmpty()) return null
    // HeifWriter accepts an Exif APP1 payload. Use ExifInterface to serialize
    // the same allowlist into a tiny JPEG and extract its metadata segment.
    val temporary = File.createTempFile("photo-exif-", ".jpg", directory)
    try {
        val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            temporary.outputStream().use { if (!pixel.compress(Bitmap.CompressFormat.JPEG, 90, it)) throw IOException("Photo EXIF encoding failed") }
        } finally {
            pixel.recycle()
        }
        writePhotoExif(temporary, capture, size)
        DataInputStream(temporary.inputStream().buffered()).use { input ->
            check(input.readUnsignedShort() == 0xffd8)
            while (input.readUnsignedByte() == 0xff) {
                val marker = input.readUnsignedByte()
                if (marker == 0xda || marker == 0xd9) break
                val length = input.readUnsignedShort() - 2
                if (length < 0) break
                if (marker == 0xe1) {
                    val payload = ByteArray(length).also(input::readFully)
                    if (payload.size >= 6 && payload.decodeToString(0, 6) == "Exif\u0000\u0000") return payload
                } else {
                    if (input.skipBytes(length) != length) break
                }
            }
        }
        throw IOException("Encoded photo EXIF was not found")
    } finally {
        temporary.delete()
    }
}
