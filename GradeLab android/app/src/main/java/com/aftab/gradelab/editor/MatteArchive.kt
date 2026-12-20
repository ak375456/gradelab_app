package com.aftab.gradelab.editor

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Deflater
import java.util.zip.Inflater

private const val Legacy = 0x474C4231
private const val Indexed = 0x474C4232
internal const val MatteEdge = 768
private const val MaxSamples = 2_000_000

internal data class CutoutFrame(val id: String, val index: Int, val coverage: ByteArray, val width: Int, val height: Int)

// Independent lossless frames keep seeking cheap. Publish only after the index is complete.
internal class MatteIndex private constructor(
    val width: Int, val height: Int, private val timesUs: LongArray,
    private val offsets: LongArray, private val compressed: Boolean,
) {
    fun indexAt(ms: Long): Int {
        val us = ms * 1000
        val i = timesUs.binarySearch(us)
        if (i >= 0) return i
        val next = -i - 1
        return when {
            next == 0 -> 0
            next == timesUs.size -> next - 1
            timesUs[next] - us < us - timesUs[next - 1] -> next
            else -> next - 1
        }
    }

    fun read(file: File, id: String, i: Int): CutoutFrame {
        val bytes = (offsets[i + 1] - offsets[i]).toInt()
        require(bytes in 1..(width * height + 4096))
        val encoded = ByteArray(bytes)
        RandomAccessFile(file, "r").use { it.seek(offsets[i]); it.readFully(encoded) }
        val mask = if (!compressed) encoded else {
            val inflater = Inflater()
            try {
                inflater.setInput(encoded)
                ByteArray(width * height).also { require(inflater.inflate(it) == it.size && inflater.finished()) }
            } finally {
                inflater.end()
            }
        }
        return CutoutFrame(id, i, mask, width, height)
    }

    companion object {
        fun open(file: File): MatteIndex = RandomAccessFile(file, "r").use { data ->
            val magic = data.readInt()
            if (magic == Legacy) {
                val start = data.readLong()
                val step = data.readLong()
                val count = data.readInt()
                require(start >= 0 && step > 0 && count in 1..1200 && data.length() == 24L + count * 128 * 128)
                return MatteIndex(128, 128, LongArray(count) { (start + step * it) * 1000 },
                    LongArray(count + 1) { 24L + it * 128 * 128 }, false)
            }
            require(magic == Indexed)
            val width = data.readInt()
            val height = data.readInt()
            val count = data.readInt()
            require(width in 1..MatteEdge && height in 1..MatteEdge && count in 1..MaxSamples)
            require(data.length() >= 16L + count * 16L)
            val times = LongArray(count)
            val offsets = LongArray(count + 1)
            offsets[count] = data.length()
            for (i in times.indices) {
                times[i] = data.readLong()
                offsets[i] = data.readLong()
                require(i == 0 || (times[i] > times[i - 1] && offsets[i] > offsets[i - 1]))
            }
            require(offsets.first() == data.filePointer && offsets[count - 1] < data.length())
            MatteIndex(width, height, times, offsets, true)
        }

        suspend fun write(file: File, width: Int, height: Int, timesUs: LongArray,
                          produce: suspend ((ByteArray) -> Unit) -> Unit) {
            require(timesUs.size in 1..MaxSamples && width in 1..MatteEdge && height in 1..MatteEdge)
            val offsets = LongArray(timesUs.size)
            val encoder = Deflater(Deflater.BEST_SPEED)
            try {
                val buffer = ByteArray(width * height + 4096)
                RandomAccessFile(file, "rw").use { data ->
                    data.setLength(0)
                    data.writeInt(Indexed)
                    data.writeInt(width)
                    data.writeInt(height)
                    data.writeInt(timesUs.size)
                    data.seek(16L + timesUs.size * 16L)
                    var index = 0
                    produce { mask ->
                        require(mask.size == width * height)
                        offsets[index++] = data.filePointer
                        encoder.reset()
                        encoder.setInput(mask)
                        encoder.finish()
                        val count = encoder.deflate(buffer)
                        check(encoder.finished())
                        data.write(buffer, 0, count)
                    }
                    check(index == offsets.size)
                    data.seek(16L)
                    for (i in timesUs.indices) {
                        data.writeLong(timesUs[i])
                        data.writeLong(offsets[i])
                    }
                }
            } finally {
                encoder.end()
            }
        }
    }
}
