// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.model.LanguageChoice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Language setting reaches the system: the phone's per-app language list, the activity and the gallery. */
class LanguageWiringTest {
    private val res = File("src/main/res")

    @Test
    fun theLocaleConfigListsTheEightLanguages() {
        val tags = Regex("android:name=\"([^\"]+)\"").findAll(File(res, "xml/locales_config.xml").readText()).map { it.groupValues[1] }.toList()
        assertEquals(LanguageChoice.values().mapNotNull { it.tag }, tags)
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains("android:localeConfig=\"@xml/locales_config\""))
    }

    @Test
    fun everyLanguageHasItsResourceFolderAndItsNameInTheList() {
        val folders = mapOf("de" to "values-de", "es" to "values-es", "fr" to "values-fr", "ja" to "values-ja", "pt" to "values-pt", "ru" to "values-ru", "zh-CN" to "values-zh-rCN")
        for ((_, folder) in folders) assertTrue(folder, File(res, "$folder/strings.xml").isFile)
        val english = File(res, "values/strings.xml").readText()
        for (name in listOf("language_system", "language_english", "language_german", "language_spanish", "language_french", "language_japanese", "language_portuguese", "language_russian", "language_chinese", "language_note", "paper_english_note")) {
            assertTrue(name, english.contains("name=\"$name\""))
        }
    }

    @Test
    fun theActivityAppliesTheStoredLanguageAndTheGalleryHasAPicker() {
        val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats/MainActivity.kt").readText()
        assertTrue(main.contains("attachBaseContext"))
        assertTrue(main.contains("recreate()"))
        val gallery = File("src/debug/kotlin/io/github/rexstarbsv/simplysats/GalleryActivity.kt").readText()
        assertTrue(gallery.contains("GalleryIndex"))
        assertTrue(gallery.contains("\"lang\""))
        val index = File("src/debug/kotlin/io/github/rexstarbsv/simplysats/GalleryIndex.kt").readText()
        assertTrue(index.contains("LanguageChoice.values()"))
    }
}
