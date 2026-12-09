package com.aftab.gradelab.editor

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.math.min

/** Remuxes the Media3 output into QuickTime atoms without changing the encoded samples. */
internal fun writeQuickTime(source: File, output: File, fastStart: Boolean, checkCancelled: () -> Unit) {
    RandomAccessFile(source, "r").use { input ->
        val roots = readFileAtoms(input)
        val movie = roots.single { it.name == "moov" }
        val media = roots.single { it.name == "mdat" }
        require(roots.none { it.name == "moof" })
        require(movie.size - movie.header <= 64L * 1024 * 1024)
        val original = ByteArray((movie.size - movie.header).toInt())
        input.seek(movie.offset + movie.header)
        input.readFully(original)
        val fileType = atom("ftyp", "qt  ".encodeToByteArray() + ByteArray(4) + "qt  ".encodeToByteArray())
        val preliminary = movieAtoms(original, media, fileType.size.toLong())
        val newMediaOffset = fileType.size.toLong() + if (fastStart) preliminary.size else 0
        val rewritten = if (!fastStart) preliminary else movieAtoms(original, media, newMediaOffset)
        output.outputStream().buffered().use { out ->
            out.write(fileType)
            if (fastStart) out.write(rewritten)
            input.seek(media.offset)
            var remaining = media.size
            val buffer = ByteArray(128 * 1024)
            while (remaining > 0) {
                checkCancelled()
                val count = min(remaining, buffer.size.toLong()).toInt()
                input.readFully(buffer, 0, count)
                out.write(buffer, 0, count)
                remaining -= count
            }
            if (!fastStart) out.write(rewritten)
        }
    }
}

private data class FileAtom(val name: String, val offset: Long, val size: Long, val header: Int)

private fun readFileAtoms(file: RandomAccessFile): List<FileAtom> = buildList {
    while (file.filePointer < file.length()) {
        val offset = file.filePointer
        val size32 = file.readInt().toLong() and 0xffff_ffffL
        val name = ByteArray(4).also(file::readFully).decodeToString()
        val header = if (size32 == 1L) 16 else 8
        val size = when (size32) {
            0L -> file.length() - offset
            1L -> file.readLong()
            else -> size32
        }
        require(size in header.toLong()..(file.length() - offset))
        add(FileAtom(name, offset, size, header))
        file.seek(offset + size)
    }
}

private fun movieAtoms(original: ByteArray, media: FileAtom, newMediaOffset: Long): ByteArray {
    val mediaHandler = handler("dhlr", "url ", "DataHandler")
    fun rewrite(children: ByteArray, parent: String): ByteArray {
        val result = ByteArrayOutputStream(children.size)
        val atoms = ByteBuffer.wrap(children)
        while (atoms.hasRemaining()) {
            val length = atoms.int
            val name = ByteArray(4).also(atoms::get).decodeToString()
            require(length >= 8 && length - 8 <= atoms.remaining())
            val content = ByteArray(length - 8).also(atoms::get)
            val entry = when (name) {
                "trak", "mdia", "minf", "stbl", "dinf" -> atom(name, rewrite(content, name))
                "hdlr" -> if (parent == "mdia") {
                    require(content.size >= 12)
                    val kind = content.copyOfRange(8, 12).decodeToString()
                    handler("mhlr", kind, if (kind == "soun") "SoundHandler" else "VideoHandler")
                } else atom(name, content)
                "vmhd", "smhd" -> atom(name, content) + if (parent == "minf") mediaHandler else ByteArray(0)
                "stsd" -> atom(name, quickTimeSampleDescriptions(content))
                "stco", "co64" -> {
                    val offsets = ByteBuffer.wrap(content)
                    val flags = offsets.int
                    val count = offsets.int
                    val stride = if (name == "stco") 4 else 8
                    require(count >= 0 && count == offsets.remaining() / stride && offsets.remaining() % stride == 0)
                    val moved = ByteBuffer.allocate(8 + count * 8).putInt(flags).putInt(count)
                    repeat(count) {
                        val at = if (stride == 4) offsets.int.toLong() and 0xffff_ffffL else offsets.long
                        require(at in (media.offset + media.header) until (media.offset + media.size))
                        moved.putLong(newMediaOffset + at - media.offset)
                    }
                    atom("co64", moved.array())
                }
                else -> atom(name, content)
            }
            result.write(entry)
        }
        return result.toByteArray()
    }
    return atom("moov", rewrite(original, "moov"))
}

private fun quickTimeSampleDescriptions(content: ByteArray): ByteArray {
    val entries = ByteBuffer.wrap(content)
    val header = ByteArray(8).also(entries::get)
    val result = ByteArrayOutputStream(content.size)
    result.write(header)
    repeat(ByteBuffer.wrap(header).getInt(4)) {
        val size = entries.int
        val name = ByteArray(4).also(entries::get).decodeToString()
        require(size >= 8 && size - 8 <= entries.remaining())
        val payload = ByteArray(size - 8).also(entries::get)
        result.write(atom(name, if (name == "mp4a") quickTimeAac(payload) else payload))
    }
    require(!entries.hasRemaining())
    return result.toByteArray()
}

private fun quickTimeAac(payload: ByteArray): ByteArray {
    require(payload.size >= 28)
    val audio = ByteBuffer.wrap(payload)
    if (audio.getShort(8).toInt() != 0) return payload
    audio.position(28)
    val extras = ByteArrayOutputStream()
    var esds: ByteArray? = null
    while (audio.hasRemaining()) {
        val size = audio.int
        val name = ByteArray(4).also(audio::get).decodeToString()
        require(size >= 8 && size - 8 <= audio.remaining())
        val bytes = atom(name, ByteArray(size - 8).also(audio::get))
        if (name == "esds") esds = bytes else extras.write(bytes)
    }
    val descriptor = requireNotNull(esds)
    // QuickTime's version-one sound description expects the decoder
    // configuration inside its wave atom.
    val header = payload.copyOfRange(0, 28)
    ByteBuffer.wrap(header).putShort(8, 1).putShort(20, -2)
    val packetLayout = ByteBuffer.allocate(16).putInt(1024).putInt(0).putInt(0).putInt(2).array()
    val wave = atom("wave", atom("frma", "mp4a".encodeToByteArray()) + atom("mp4a", ByteArray(4)) +
        descriptor + atom("\u0000\u0000\u0000\u0000", ByteArray(0)))
    return header + packetLayout + wave + extras.toByteArray()
}

private fun handler(type: String, subtype: String, label: String): ByteArray {
    val name = label.encodeToByteArray()
    val bytes = ByteBuffer.allocate(25 + name.size).putInt(0).putInt(fourcc(type)).putInt(fourcc(subtype))
        .putInt(fourcc("appl")).putLong(0).put(name.size.toByte()).put(name).array()
    return atom("hdlr", bytes)
}

private fun atom(name: String, bytes: ByteArray) =
    ByteBuffer.allocate(bytes.size + 8).putInt(bytes.size + 8).putInt(fourcc(name)).put(bytes).array()

private fun fourcc(name: String) = ByteBuffer.wrap(name.encodeToByteArray()).int
