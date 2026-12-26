package com.aftab.gradelab

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/** Resource lookups fall back to English, so check the actual files for omissions. */
class TranslationCoverageTest {
    private val resources = File("src/main/res")
    private val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
    private val placeholder = Regex("""%(?:\d+\$)?[+.0-9]*[sdf%]""")

    private fun Element.elements() = (0 until childNodes.length)
        .mapNotNull { childNodes.item(it) as? Element }

    private fun catalog(directory: String) = buildMap {
        for (file in File(resources, directory).listFiles().orEmpty().filter { it.extension == "xml" }) {
            for (entry in parser.parse(file).documentElement.elements()) {
                if (entry.getAttribute("translatable") == "false") continue
                val name = entry.getAttribute("name")
                val entries = when (entry.tagName) {
                    "string" -> listOf(entry)
                    "plurals" -> entry.elements()
                    else -> continue
                }
                for (item in entries) {
                    val key = name + "/" + item.getAttribute("quantity")
                    val text = item.textContent
                    check(text.isNotBlank() && "<unk>" !in text) { "$file $key" }
                    val formats = placeholder.findAll(text).map { it.value }.sorted().toList()
                    check(put(key, formats) == null) { "Duplicate $key in $directory" }
                }
            }
        }
    }

    @Test fun localizedStringsAndPluralFormatsMatchDefaultResources() {
        val base = catalog("values")
        check(base.isNotEmpty())
        val locales = parser.parse(File(resources, "xml/locales_config.xml")).documentElement.elements()
        for (locale in locales) {
            val tag = locale.getAttribute("android:name")
            if (tag == "en") continue
            val qualifier = when {
                // Android uses the legacy resource qualifier for Bahasa Indonesia.
                tag == "id" -> "in"
                '-' in tag -> "b+" + tag.replace('-', '+')
                else -> tag
            }
            val translated = catalog("values-$qualifier")
            for ((key, formats) in base) assertEquals("$tag $key", formats, translated[key])
        }
    }
}
