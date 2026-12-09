package com.aftab.gradelab.editor

import java.io.FilterInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

internal enum class CubeIssue { Format, Size, Domain, Samples, TooLarge }

internal class InvalidCube(val issue: CubeIssue) : IllegalArgumentException()

/** Validates a Rec.709/sRGB 3D cube and compiles it to the bundled LUT format. */
internal object CubeLook {
    private val whitespace = Regex("\\s+")
    private const val MaxInputBytes = 32 * 1024 * 1024

    fun compile(source: InputStream): ByteArray {
        val reader = LimitedInput(source).bufferedReader()
        var output: ByteBuffer? = null
        var firstLine = true
        while (true) {
            val raw = reader.readLine() ?: break
            val line = (if (firstLine) raw.removePrefix("\uFEFF") else raw).substringBefore('#').trim()
            firstLine = false
            if (line.isEmpty()) continue
            val fields = whitespace.split(line, limit = 4)
            when (fields[0]) {
                "TITLE" -> checkCube(output == null || output.position() == LookAtlas.HeaderBytes, CubeIssue.Format)
                "LUT_1D_SIZE", "LUT_1D_INPUT_RANGE" -> throw InvalidCube(CubeIssue.Format)
                "LUT_3D_SIZE" -> {
                    checkCube(output == null && fields.size == 2, CubeIssue.Format)
                    val edge = fields[1].toIntOrNull() ?: throw InvalidCube(CubeIssue.Size)
                    checkCube(edge in 2..LookAtlas.MaxEdge, CubeIssue.Size)
                    val count = edge * edge * edge
                    output = ByteBuffer.allocate(LookAtlas.HeaderBytes + count * 6).order(ByteOrder.LITTLE_ENDIAN)
                    output.put("GLUT".encodeToByteArray()).putShort(1).putShort(edge.toShort()).putInt(count).putInt(0)
                }
                "DOMAIN_MIN", "DOMAIN_MAX" -> {
                    checkCube(output == null || output.position() == LookAtlas.HeaderBytes, CubeIssue.Format)
                    val expected = if (fields[0] == "DOMAIN_MIN") 0.0 else 1.0
                    checkCube(fields.size == 4 && fields.drop(1).all { it.toDoubleOrNull() == expected }, CubeIssue.Domain)
                }
                "LUT_3D_INPUT_RANGE" -> {
                    checkCube(output == null || output.position() == LookAtlas.HeaderBytes, CubeIssue.Format)
                    checkCube(fields.size == 3 && fields[1].toDoubleOrNull() == 0.0 &&
                        fields[2].toDoubleOrNull() == 1.0, CubeIssue.Domain)
                }
                else -> {
                    val samples = output ?: throw InvalidCube(CubeIssue.Format)
                    checkCube(fields.size == 3 && samples.remaining() >= 6, CubeIssue.Samples)
                    for (field in fields) {
                        val value = field.toDoubleOrNull() ?: throw InvalidCube(CubeIssue.Samples)
                        checkCube(value in 0.0..1.0, CubeIssue.Samples)
                        samples.putShort((value * 65535.0).roundToInt().toShort())
                    }
                }
            }
        }
        val compiled = output ?: throw InvalidCube(CubeIssue.Format)
        checkCube(!compiled.hasRemaining(), CubeIssue.Samples)
        return compiled.array()
    }

    private fun checkCube(condition: Boolean, issue: CubeIssue) {
        if (!condition) throw InvalidCube(issue)
    }

    private class LimitedInput(source: InputStream) : FilterInputStream(source) {
        private var bytes = 0
        private var lineBytes = 0

        override fun read(): Int = super.read().also {
            if (it >= 0) {
                count(1)
                countLineByte(it)
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            super.read(buffer, offset, minOf(length, MaxInputBytes - bytes + 1)).also { read ->
                if (read > 0) {
                    count(read)
                    for (index in offset until offset + read) countLineByte(buffer[index].toInt())
                }
            }

        private fun count(amount: Int) {
            bytes += amount
            checkCube(bytes <= MaxInputBytes, CubeIssue.TooLarge)
        }

        private fun countLineByte(byte: Int) {
            lineBytes = if (byte == 10 || byte == 13) 0 else lineBytes + 1
            checkCube(lineBytes <= 8_192, CubeIssue.Format)
        }
    }
}
