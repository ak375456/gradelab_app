package com.aftab.gradelab.editor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class CubeLookTest {
    @get:Rule
    val directory = TemporaryFolder()

    @Test
    fun cubeRowsMapRedFastestAndKeepBlueSlicesSeparate() {
        val atlas = LookAtlas.decode(compile(
            "\uFEFF# creative LUT\r\nTITLE \"A look\"\r\nDOMAIN_MIN 0 0 0\r\n" +
                "DOMAIN_MAX 1 1 1\r\nLUT_3D_SIZE 2\r\n" + identityRows.replace("\n", "\r\n"),
        ))
        assertEquals(2, atlas.edge)
        assertEquals(2, atlas.columns)
        assertEquals(4, atlas.width)
        assertEquals(2, atlas.height)
        assertArrayEquals(intArrayOf(0, 0, 0, 255), texel(atlas, 0, 0))
        assertArrayEquals(intArrayOf(255, 0, 0, 255), texel(atlas, 1, 0))
        assertArrayEquals(intArrayOf(0, 255, 0, 255), texel(atlas, 0, 1))
        assertArrayEquals(intArrayOf(0, 0, 255, 255), texel(atlas, 2, 0))
        assertArrayEquals(intArrayOf(255, 255, 255, 255), texel(atlas, 3, 1))
    }

    @Test
    fun acceptsNormalizedResolveRangesAndScientificValues() {
        val rows = identityRows.replaceFirst("0 0 0", "5e-1\t.25 0.75 # first sample")
        val atlas = LookAtlas.decode(compile("LUT_3D_INPUT_RANGE 0 1\nLUT_3D_SIZE\t2\n$rows"))
        assertArrayEquals(intArrayOf(128, 64, 191, 255), texel(atlas, 0, 0))
    }

    @Test
    fun rejectsNonNormalizedDomainsAndOneDimensionalCubes() {
        assertIssue(CubeIssue.Domain, "DOMAIN_MAX 1 1 2\nLUT_3D_SIZE 2\n$identityRows")
        assertIssue(CubeIssue.Domain, "LUT_3D_INPUT_RANGE -1 1\nLUT_3D_SIZE 2\n$identityRows")
        assertIssue(CubeIssue.Format, "LUT_1D_SIZE 2\n0 0 0\n1 1 1")
        assertIssue(CubeIssue.Format, "LUT_1D_SIZE 2\nLUT_3D_SIZE 2\n$identityRows")
        assertIssue(CubeIssue.Size, "LUT_3D_SIZE 66\n$identityRows")
    }

    @Test
    fun rejectsTruncatedExtraAndInvalidSamples() {
        val header = "LUT_3D_SIZE 2\n"
        assertIssue(CubeIssue.Samples, header + identityRows.substringBeforeLast('\n'))
        assertIssue(CubeIssue.Samples, header + identityRows + "\n0 0 0")
        assertIssue(CubeIssue.Samples, header + identityRows.replaceFirst("0 0 0", "NaN 0 0"))
        assertIssue(CubeIssue.Samples, header + identityRows.replaceFirst("0 0 0", "-.01 0 0"))
        assertIssue(CubeIssue.Format, "#" + "x".repeat(9_000))
    }

    @Test
    fun largestSupportedCubeFitsTheSharedAtlas() {
        val size = LookAtlas.MaxEdge
        val cube = "LUT_3D_SIZE $size\n" + "0 .5 1\n".repeat(size * size * size)
        val compiled = compile(cube)
        assertEquals(LookAtlas.MaxCompiledBytes, compiled.size)
        val atlas = LookAtlas.decode(compiled)
        assertEquals(size, atlas.edge)
        assertArrayEquals(intArrayOf(0, 128, 255, 255), texel(atlas, 2 * size - 1, 8 * size - 1))
    }

    @Test
    fun savedCubesReopenWithStableIdsAndDistinctPickerNames() {
        val root = directory.newFolder()
        val bytes = compile("LUT_3D_SIZE 2\n$identityRows")
        val initial = ImportedLookFiles(root)
        val first = initial.save("Daylight", bytes)
        val second = initial.save("daylight", bytes)
        val reopened = ImportedLookFiles(root)
        assertEquals("Daylight", first.name)
        assertEquals("daylight (2)", second.name)
        assertEquals(listOf(first, second), reopened.list())
        assertEquals(LookAtlas.decode(bytes).pixels, reopened.load(first.look)?.pixels)
        assertNull(reopened.load(ImportedLook(UUID.randomUUID())))
    }

    private fun compile(input: String): ByteArray = input.byteInputStream().use(CubeLook::compile)

    private fun assertIssue(issue: CubeIssue, input: String) {
        assertEquals(issue, assertThrows(InvalidCube::class.java) { compile(input) }.issue)
    }

    private fun texel(atlas: LookAtlas, x: Int, y: Int): IntArray =
        IntArray(4) { atlas.pixels.get((y * atlas.width + x) * 4 + it).toInt() and 255 }

    private val identityRows = """
        0 0 0
        1 0 0
        0 1 0
        1 1 0
        0 0 1
        1 0 1
        0 1 1
        1 1 1
    """.trimIndent()
}
