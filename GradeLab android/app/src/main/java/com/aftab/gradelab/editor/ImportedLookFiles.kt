package com.aftab.gradelab.editor

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID

internal data class ImportedLookEntry(val look: ImportedLook, val name: String)

/** One private file holds both the picker label and the compiled cube. */
internal class ImportedLookFiles(private val root: File) {
    fun list(): List<ImportedLookEntry> = root.listFiles().orEmpty().mapNotNull { file ->
        if (file.extension != "gclut" || !file.isFile) return@mapNotNull null
        val id = runCatching { UUID.fromString(file.nameWithoutExtension) }.getOrNull() ?: return@mapNotNull null
        try {
            if (!validSize(file)) return@mapNotNull null
            DataInputStream(file.inputStream().buffered()).use { ImportedLookEntry(ImportedLook(id), it.readUTF()) }
        } catch (_: IOException) {
            null
        }
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    fun save(requestedName: String, bytes: ByteArray): ImportedLookEntry {
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Could not create LUT library")
        val usedNames = list().mapTo(mutableSetOf()) { it.name.lowercase() }
        var name = requestedName
        var suffix = 2
        while (name.lowercase() in usedNames) name = "$requestedName (${suffix++})"
        val entry = ImportedLookEntry(ImportedLook(UUID.randomUUID()), name)
        val pending = File.createTempFile("look-", ".pending", root)
        try {
            pending.outputStream().use { raw ->
                val output = DataOutputStream(raw)
                output.writeUTF(name)
                output.write(bytes)
                raw.fd.sync()
            }
            Files.move(pending.toPath(), file(entry.look).toPath(), ATOMIC_MOVE)
        } finally {
            pending.delete()
        }
        return entry
    }

    fun hide(look: ImportedLook) {
        Files.move(file(look).toPath(), archived(look).toPath(), ATOMIC_MOVE)
    }

    fun entry(look: ImportedLook): ImportedLookEntry? = read(look) { file ->
        DataInputStream(file.inputStream().buffered()).use { ImportedLookEntry(look, it.readUTF()) }
    }

    fun load(look: ImportedLook): LookAtlas? = read(look) { file ->
        DataInputStream(file.inputStream().buffered()).use {
            it.readUTF()
            LookAtlas.decode(it.readBytes())
        }
    }

    private fun <T> read(look: ImportedLook, load: (File) -> T): T? {
        val file = file(look).takeIf(::validSize) ?: archived(look).takeIf(::validSize) ?: return null
        return load(file)
    }

    private fun archived(look: ImportedLook) = File(root, "${look.id}.archived")

    private fun validSize(file: File): Boolean =
        file.length() in LookAtlas.HeaderBytes.toLong()..(LookAtlas.MaxCompiledBytes + 512L)

    private fun file(look: ImportedLook): File = File(root, "${look.id}.gclut")
}
