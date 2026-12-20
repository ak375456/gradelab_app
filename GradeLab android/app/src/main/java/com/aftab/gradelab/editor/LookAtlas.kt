package com.aftab.gradelab.editor

import android.content.Context
import android.content.res.AssetManager
import android.net.Uri
import android.util.Log
import android.util.LruCache
import com.aftab.gradelab.R
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.sqrt
import org.json.JSONArray

internal data class LookEntry(
    val look: LookSelection,
    val name: String,
    val input: String,
    @param:androidx.annotation.StringRes val summary: Int?,
)

private const val LooksFolder = "looks"
private const val CompiledExtension = ".gclut"
internal const val LookWorkingSpace = "Rec.709 / working SDR"

// Blue planes are tiles. A bilinear texture sample within each tile interpolates red and green.
internal const val LookAtlasSamplingShader = """
    vec3 lookSlice(sampler2D atlas, vec4 lutLayout, vec2 rg, float slice) {
        vec2 tile = vec2(mod(slice, lutLayout.y), floor(slice / lutLayout.y));
        vec2 texel = tile * lutLayout.x + rg * (lutLayout.x - 1.0) + 0.5;
        return texture2D(atlas, texel / lutLayout.zw).rgb;
    }

    vec3 lookupLook(sampler2D atlas, vec4 lutLayout, vec3 signal) {
        float blue = signal.b * (lutLayout.x - 1.0);
        vec3 lower = lookSlice(atlas, lutLayout, signal.rg, floor(blue));
        vec3 upper = lookSlice(atlas, lutLayout, signal.rg, min(floor(blue) + 1.0, lutLayout.x - 1.0));
        return mix(lower, upper, fract(blue));
    }
"""

private fun lookSummary(filename: String): Int? = when (filename) {
    "Warm_Cinema.cube" -> R.string.look_summary_warm_cinema
    "Teal_Orange.cube" -> R.string.look_summary_teal_orange
    "Soft_Film.cube" -> R.string.look_summary_soft_film
    "Daylight.cube" -> R.string.look_summary_daylight
    "Vivid_Cinema.cube" -> R.string.look_summary_vivid_cinema
    "Silver_Mono.cube" -> R.string.look_summary_silver_mono
    "Dramatic_Cinema.cube" -> R.string.look_summary_dramatic_cinema
    "Cool_Cinema.cube" -> R.string.look_summary_cool_cinema
    "Vintage_Chrome.cube" -> R.string.look_summary_vintage_chrome
    "Film_Print.cube" -> R.string.look_summary_film_print
    "Studio_Portrait.cube" -> R.string.look_summary_studio_portrait
    "Desert_Sunset.cube" -> R.string.look_summary_desert_sunset
    "Evergreen_Chrome.cube" -> R.string.look_summary_evergreen_chrome
    "Amber_Grove.cube" -> R.string.look_summary_amber_grove
    "Soft_Bloom.cube" -> R.string.look_summary_soft_bloom
    "Azure_Film.cube" -> R.string.look_summary_azure_film
    "Azure_Film_Deep.cube" -> R.string.look_summary_azure_film_deep
    "SLog3_LC709.cube" -> R.string.look_summary_s_log3_to_lc_709
    "SLog3_LC709TypeA.cube" -> R.string.look_summary_s_log3_to_lc_709_type_a
    "SLog3_Cine709.cube" -> R.string.look_summary_s_log3_to_cine_709
    "SLog3_SLog2709.cube" -> R.string.look_summary_s_log3_to_s_log2_709
    "SLog2_LC709.cube" -> R.string.look_summary_s_log2_to_lc_709
    "SLog2_LC709TypeA.cube" -> R.string.look_summary_s_log2_to_lc_709_type_a
    "SLog2_Cine709.cube" -> R.string.look_summary_s_log2_to_cine_709
    "SLog2_SLog2709.cube" -> R.string.look_summary_s_log2_to_s_log2_709
    "DJI Mavic 3 D-Log M to Rec.709 V1.cube" -> R.string.look_summary_dji_d_log_m_to_rec_709
    else -> null
}

internal fun readBundledLooks(assets: AssetManager): List<LookEntry> {
    val available = assets.list(LooksFolder).orEmpty()
        .filter { it.endsWith(CompiledExtension) && it.removeSuffix(CompiledExtension).isCubeName() }
        .map { it.removeSuffix(CompiledExtension) }
        .toSet()
    val manifest = JSONArray(assets.open("$LooksFolder/catalog.json").bufferedReader().use { it.readText() })
    val remaining = available.toMutableSet()
    val named = (0 until manifest.length()).mapNotNull { index ->
        val item = manifest.getJSONObject(index)
        val filename = item.getString("file")
        if (!remaining.remove(filename)) return@mapNotNull null
        LookEntry(BundledLook(filename), item.getString("name"), item.getString("input"), lookSummary(filename))
    }
    return named + remaining.sortedWith(String.CASE_INSENSITIVE_ORDER).map { filename ->
        val resourceName = filename.substringBeforeLast('.')
        val appleInput = when (resourceName) {
            "Apple_Log_To_Rec_709" -> "Apple Log"
            "Apple_LOG2_A", "Apple_LOG2_B", "Apple_LOG2_C" -> "Apple Log 2"
            else -> null
        }
        LookEntry(BundledLook(filename), lookDisplayName(resourceName), appleInput ?: LookWorkingSpace, null)
    }
}

internal fun lookDisplayName(name: String): String = name
    .replace(Regex("^(?i:FG|ON1|IWLTBAP)(?:[_\\s-]+|(?=[A-Z][a-z]))"), "")
    .replace('_', ' ')
    .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
    .replace(Regex("\\s*&\\s*"), " & ")
    .replace(Regex("\\s+"), " ").trim().ifEmpty { name }

internal class LookLibrary(private val context: Context) {
    private val assets = context.assets
    private val files = ImportedLookFiles(File(context.noBackupFilesDir, "imported-looks"))
    private val atlases = object : LruCache<LookSelection, LookAtlas>(8 * 1024 * 1024) {
        override fun sizeOf(key: LookSelection, value: LookAtlas): Int = value.pixels.capacity()
    }
    val bundled by lazy {
        runCatching { readBundledLooks(assets) }.getOrElse {
            Log.w("GradeLab", "Could not read LUT catalog", it)
            emptyList()
        }
    }

    fun listImported(): List<ImportedLookEntry> = files.list()
    fun archive(look: ImportedLook) = files.hide(look)
    fun importedName(look: ImportedLook): String? = runCatching { files.entry(look)?.name }.getOrNull()

    fun appleLogDisplayAtlas(): LookAtlas = checkNotNull(get(BundledLook("Apple_Log_To_Rec_709.cube")))

    fun importCube(uri: Uri): ImportedLookEntry {
        val fallback = context.getString(R.string.look_imported_default)
        val original = sourceName(context, uri, fallback)
        val name = lookDisplayName(original.replace(Regex("(?i)\\.cube$"), ""))
            .filterNot { it.isISOControl() }.trim().take(100).ifBlank { fallback }
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("LUT unavailable")
        val bytes = input.use(CubeLook::compile)
        val atlas = LookAtlas.decode(bytes)
        val entry = files.save(name, bytes)
        atlases.put(entry.look, atlas)
        return entry
    }

    @Synchronized
    operator fun get(look: LookSelection): LookAtlas? = atlases.get(look) ?: try {
        val atlas = when (look) {
            Look.None -> null
            is BundledLook -> LookAtlas.decode(assets.open("$LooksFolder/${look.filename}$CompiledExtension").use { it.readBytes() })
            is ImportedLook -> files.load(look)
        }
        atlas?.also { atlases.put(look, it) }
    } catch (error: IOException) {
        Log.w("GradeLab", "Could not read LUT $look", error)
        null
    } catch (error: IllegalArgumentException) {
        Log.w("GradeLab", "Could not decode LUT $look", error)
        null
    }
}

internal class LookAtlas(val edge: Int, val columns: Int, val width: Int, val height: Int, val pixels: ByteBuffer) {
    companion object {
        const val HeaderBytes = 16
        const val MaxEdge = 65
        const val MaxCompiledBytes = HeaderBytes + MaxEdge * MaxEdge * MaxEdge * 6

        fun decode(bytes: ByteArray): LookAtlas {
            require(bytes.size >= HeaderBytes && bytes.copyOfRange(0, 4).decodeToString() == "GLUT")
            val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            input.position(4)
            require(input.short.toInt() == 1)
            val edge = input.short.toInt()
            require(edge in 2..MaxEdge)
            val count = edge * edge * edge
            require(input.int == count && bytes.size == HeaderBytes + count * 6)
            input.position(HeaderBytes)

            // Consecutive blue slices form a 2D atlas. Red and green are sampled
            // bilinearly within each slice, and the shader blends adjacent slices.
            val columns = ceil(sqrt(edge.toDouble())).toInt()
            val width = columns * edge
            val height = ((edge + columns - 1) / columns) * edge
            val pixels = ByteBuffer.allocateDirect(width * height * 4)
            for (blue in 0 until edge) {
                for (green in 0 until edge) {
                    val row = blue / columns * edge + green
                    val column = blue % columns * edge
                    pixels.position((row * width + column) * 4)
                    for (red in 0 until edge) {
                        repeat(3) {
                            val sample = input.short.toInt() and 0xffff
                            pixels.put(((sample + 128) / 257).toByte())
                        }
                        pixels.put(0xff.toByte())
                    }
                }
            }
            pixels.rewind()
            return LookAtlas(edge, columns, width, height, pixels)
        }
    }
}
