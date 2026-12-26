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
        assertEquals(setOf("en", "de", "es", "fi", "fr", "id", "it", "ja", "ko", "ms", "sv", "zh-Hans", "zh-Hant"), configured)
        val projects = mapOf(
            "en-GB" to "New Project", "de-AT" to "Neues Projekt", "es-MX" to "Nuevo proyecto",
            "fi-FI" to "Uusi projekti", "fr-CA" to "Nouveau projet", "it-IT" to "Nuovo progetto",
            "id-ID" to "Proyek Baru", "ms-MY" to "Projek Baharu",
            "ja-JP" to "新規プロジェクト", "sv-SE" to "Nytt projekt", "zh-CN" to "新建项目",
            "zh-TW" to "新增專案", "zh-HK" to "新增專案", "ko-KR" to "새 프로젝트", "nl-NL" to "New Project",
        )
        for ((tag, expected) in projects) {
            val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
            val resources = app.createConfigurationContext(config).resources
            assertEquals(tag, expected, resources.getString(R.string.home_new))
            when (tag) {
                "id-ID" -> assertEquals("2 dari 6", resources.getString(R.string.relight_count, 2, 6))
                "ms-MY" -> assertEquals("2 daripada 6", resources.getString(R.string.relight_count, 2, 6))
                "ko-KR" -> assertEquals("6개 중 2개", resources.getString(R.string.relight_count, 2, 6))
            }
            for (count in 1..2) {
                val text = resources.getQuantityString(R.plurals.timeline_selected_clips, count, count)
                assertEquals(tag, true, text.contains(count.toString()))
                when (tag) {
                    "id-ID", "ms-MY" -> assertEquals(tag, "$count klip dipilih", text)
                    "ko-KR" -> assertEquals("클립 ${count}개 선택됨", text)
                }
            }
        }
    }
}
