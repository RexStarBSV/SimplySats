// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words the owner decided the sweep and import screens must say. */
class SweepStringsTest {
    private val strings = File("src/main/res/values/strings.xml").readText()

    private fun text(name: String): String {
        val m = Regex("<(?:string|plurals) name=\"$name\"[^>]*>(.*?)</(?:string|plurals)>", RegexOption.DOT_MATCHES_ALL).find(strings)
        assertTrue("no string $name", m != null)
        return m!!.groupValues[1]
    }

    @Test
    fun theOnlinePhoneWarningIsPlain() {
        val t = text("sweep_online_warning")
        assertTrue(t.contains("entered on an online phone") && t.contains("Do not reuse that paper wallet"))
    }

    @Test
    fun theDoneScreenSaysToKeepThePaper() {
        assertTrue(text("sweep_keep_paper").startsWith("Keep the paper until"))
    }

    @Test
    fun noCoinsIsNeverOneSourcesWord() {
        val t = text("sweep_no_coins")
        assertTrue(t.contains("%1\$d of %2\$d sources"))
        assertTrue(!t.contains("empty"))
        assertTrue(text("sweep_unseen").startsWith("Sent, not yet seen"))
    }

    @Test
    fun nothingFoundNamesThePassphraseThePathAndBothDerivations() {
        val t = text("import_nothing")
        assertTrue(t.contains("passphrase") && t.contains("path"))
        assertTrue(t.contains("standard derivation") && t.contains("old SimplyCash derivation"))
    }

    @Test
    fun aFoundResultSaysBsvOnlyAndTheIosNoteIsThere() {
        val t = text("import_found_note")
        assertTrue(t.contains("BSV only") && t.contains("other chains") && t.contains("not touched"))
        val ios = text("import_ios_note")
        assertTrue(ios.contains("iOS 14") && ios.contains("incomplete"))
        assertTrue(text("import_read_as").startsWith("The words were read as:"))
        assertTrue(text("import_err_word").contains("Korean") && !text("import_err_word").contains("not supported yet"))
    }

    @Test
    fun theImportScreenSaysTheOldWordsAreNotTheNewOnesAndWhenTheyAreRetired() {
        val n = text("import_new_words_notice")
        assertEquals("Words from another wallet open a different wallet path. They are not your new SimplySats words. Write down the NEW words you are about to make.", n)
        val next = text("import_next_body")
        assertTrue(next.contains("other chains") && next.contains("retired") && next.contains("Proven") && next.contains("Keep them until then") && next.contains("never saved"))
        assertTrue(text("setup_import_body").contains("Make a new wallet first"))
    }

    @Test
    fun noOtherChainIsNamedInTheSweepStrings() {
        val names = Regex("name=\"((?:sweep|import|left|scan)_[a-z_]*|error_sweep_[a-z_]*|error_key_[a-z]*)\"").findAll(strings).map { it.groupValues[1] }.toList()
        assertTrue(names.size > 30)
        for (n in names) {
            val t = text(n).lowercase()
            for (banned in listOf("bitcoin cash", "bch", "btc", "bitcoin core", "litecoin", "ethereum")) {
                assertTrue("$n names $banned", !t.contains(banned))
            }
        }
        assertEquals(1, Regex("name=\"more_import\"").findAll(strings).count())
    }
}
