package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

internal data class TextFontFace(val id: String, val family: String, val face: String, val postScript: String, val variable: Boolean = false)

internal class TextFontLibrary(context: Context) {
    private val app = context.applicationContext
    private val directory = File(app.noBackupFilesDir, "text-fonts")
    private val cache = LruCache<String, Typeface>(32)

    private val bundled by lazy {
        val entries = app.assets.open("text-fonts/catalog.json").bufferedReader().use { JSONArray(it.readText()) }
        List(entries.length()) { index ->
            val item = entries.getJSONObject(index)
            TextFontFace(item.getString("file"), item.getString("family"), item.getString("face"),
                item.getString("name"), item.optBoolean("variable"))
        }
    }

    fun faces(): List<TextFontFace> = bundled.distinctBy { it.postScript to it.variable } + directory.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { index ->
        runCatching {
            val entry = JSONObject(index.readText())
            val name = entry.getString("family")
            val id = "import/" + index.nameWithoutExtension
            TextFontFace(id, name, entry.optString("face", "Imported"), name)
        }.getOrNull()
    }

    fun typeface(id: String?, bold: Boolean = false, italic: Boolean = false): Typeface {
        // Preserve the selected face exactly when no additional styling was requested.
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        if (id == null) return Typeface.defaultFromStyle(style)
        val key = "$id#$style"
        cache.get(key)?.let { return it }
        val original = load(id) ?: return Typeface.defaultFromStyle(style)
        val result = if (style == 0) original else {
            val face = bundled.firstOrNull { it.id == id }
            val weight = maxOf(original.weight, if (bold) 700 else 400)
            val slanted = italic || original.isItalic
            val variant = face?.let { base ->
                bundled.filter { it.family == base.family && !it.variable }
                    .firstOrNull {
                        val name = it.face.lowercase()
                        ("italic" in name || "oblique" in name) == slanted &&
                            (if (bold) name in listOf("bold", "bold italic", "bold oblique")
                            else name in listOf("regular italic", "italic", "oblique"))
                    }?.let { load(it.id) }
            }
            variant ?: Typeface.create(original, weight, slanted)
        }
        cache.put(key, result)
        return result
    }

    private fun load(id: String): Typeface? = runCatching {
        if (id.startsWith("import/")) {
            val key = UUID.fromString(id.removePrefix("import/")).toString()
            val file = File(directory, "$key.font")
            if (!file.isFile) return null
            Typeface.Builder(file).build()
        } else {
            Typeface.Builder(app.assets, "text-fonts/$id").build()
        }
    }.getOrNull()

    fun import(uri: Uri): TextFontFace {
        val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null
        }?.take(100)?.takeIf { it.isNotBlank() } ?: "Imported font"
        check(directory.isDirectory || directory.mkdirs())
        val key = UUID.randomUUID().toString()
        val temporary = File(directory, "$key.tmp")
        val file = File(directory, "$key.font")
        val index = File(directory, "$key.json")
        try {
            val stream = app.contentResolver.openInputStream(uri) ?: throw IOException("Font document is unavailable")
            stream.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var length = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        length += read
                        require(length <= 24 * 1024 * 1024)
                        output.write(buffer, 0, read)
                    }
                }
            }
            // Font.Builder rejects malformed data even when Typeface would substitute the system font.
            android.graphics.fonts.Font.Builder(temporary).build()
            check(temporary.renameTo(file))
            index.writeText(JSONObject().put("family", name).toString())
            return TextFontFace("import/$key", name, "Imported", name)
        } catch (error: Exception) {
            file.delete()
            index.delete()
            throw error
        } finally {
            temporary.delete()
        }
    }
}
