package com.aftab.gradelab.editor

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal data class IsoMediaBox(val type: String, val payload: Long, val end: Long)

internal fun isoMediaBoxes(file: FileChannel, start: Long, end: Long) = sequence {
    var position = start
    while (position >= 0 && end - position >= 8) {
        val header = readIsoMediaAt(file, position, 8) ?: break
        val length = header.int.toLong() and 0xffffffffL
        val type = header.readFourCc()
        val extended = length == 1L
        val headerSize = if (extended) 16 else 8
        val size = when (length) {
            0L -> end - position
            1L -> if (end - position >= 16) readIsoMediaAt(file, position + 8, 8)?.long ?: break else break
            else -> length
        }
        if (size < headerSize || size > end - position) break
        yield(IsoMediaBox(type, position + headerSize, position + size))
        position += size
    }
}

internal fun readIsoMediaAt(file: FileChannel, offset: Long, bytes: Int): ByteBuffer? {
    val buffer = ByteBuffer.allocate(bytes)
    while (buffer.hasRemaining()) {
        if (file.read(buffer, offset + buffer.position()) <= 0) return null
    }
    buffer.flip()
    return buffer
}

internal fun ByteBuffer.readFourCc() = ByteArray(4).also(::get).decodeToString()
