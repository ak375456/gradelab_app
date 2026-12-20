package com.aftab.gradelab

import android.app.LocaleConfig
import android.content.res.Configuration
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageResourcesTest {
    @Test
    fun supportedLanguagesAndRegionalFallback() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val configured = LocaleConfig(app).supportedLocales!!.toLanguageTags().split(',').toSet()
        assertEquals(setOf("en", "de", "es", "fi", "fr", "it", "ja", "sv", "zh-Hans", "zh-Hant"), configured)
        val projects = mapOf(
            "en-GB" to "New Project", "de-AT" to "Neues Projekt", "es-MX" to "Nuevo proyecto",
            "fi-FI" to "Uusi projekti", "fr-CA" to "Nouveau projet", "it-IT" to "Nuovo progetto",
            "ja-JP" to "新規プロジェクト", "sv-SE" to "Nytt projekt", "zh-CN" to "新建项目",
            "zh-TW" to "新增專案", "zh-HK" to "新增專案", "ko-KR" to "New Project",
        )
        for ((tag, expected) in projects) {
            val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
            val resources = app.createConfigurationContext(config).resources
            assertEquals(tag, expected, resources.getString(R.string.home_new))
            for (count in 1..2) {
                val text = resources.getQuantityString(R.plurals.timeline_selected_clips, count, count)
                assertEquals(tag, true, text.contains(count.toString()))
            }
        }
    }
}
