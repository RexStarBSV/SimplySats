// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.i18n

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Every security text of every language was translated back into English, compared, and recorded. */
class BackTranslationDocsTest {
    private val docs = File("../docs/i18n")
    private val keys = File(docs, "security-keys.txt").readLines().filter { it.isNotBlank() }

    private val tables = mapOf(
        "de" to "values-de", "es" to "values-es", "fr" to "values-fr", "ja" to "values-ja",
        "pt" to "values-pt", "ru" to "values-ru", "zh-CN" to "values-zh-rCN",
    )

    @Test
    fun theSecurityListHasOnlyRealKeysOnce() {
        assertEquals(keys.size, keys.toSet().size)
        val english = TranslationCheck.parse(File("../app/src/main/res/values/strings.xml").readText())
        for (k in keys) assertTrue(english[k]?.translatable == true, "$k is not a translatable string")
    }

    @Test
    fun everyLanguageHasATableWithEveryKeyAndAVerdict() {
        for ((lang, folder) in tables) {
            val text = File(docs, "back-translations-$lang.md").readText()
            val rows = text.lines().filter { it.startsWith("| ") && !it.startsWith("| Key") }
            val byKey = rows.associateBy { it.removePrefix("| ").substringBefore(" | ") }
            assertEquals(keys.toSet(), byKey.keys, "$lang: the table must list exactly the security keys")
            for ((key, row) in byKey) {
                val cells = row.split(" | ")
                assertTrue(cells.size >= 4, "$lang/$key: key, English, back-translation, verdict")
                val verdict = cells.last().removeSuffix(" |")
                assertTrue(verdict.startsWith("match") || verdict.startsWith("minor") || verdict.startsWith("corrected"), "$lang/$key: $verdict")
                assertTrue(cells[2].isNotBlank(), "$lang/$key: an empty back-translation")
            }
            val translated = TranslationCheck.parse(File("../app/src/main/res/$folder/strings.xml").readText())
            for (k in keys) assertTrue(translated.containsKey(k), "$lang/$k is not translated")
        }
    }

    @Test
    fun theDocsHaveNoEmDash() {
        val dash = 0x2014.toChar()
        for (f in docs.listFiles().orEmpty()) assertFalse(f.readText().contains(dash), f.name)
    }
}
