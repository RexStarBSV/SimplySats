// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Counted phrases use plural resources in every language, the gap notices do not stack, and the print intro is true. */
class Rc4TextFixesSourceTest {
    private val res = File("src/main/res")
    private val locales = listOf("values", "values-de", "values-es", "values-fr", "values-ja", "values-pt", "values-ru", "values-zh-rCN")
    private val required = mapOf(
        "values" to setOf("one", "other"), "values-de" to setOf("one", "other"),
        "values-es" to setOf("one", "many", "other"), "values-fr" to setOf("one", "many", "other"), "values-pt" to setOf("one", "many", "other"),
        "values-ru" to setOf("one", "few", "many", "other"), "values-ja" to setOf("other"), "values-zh-rCN" to setOf("other"),
    )
    private val counted = listOf(
        "sweep_choice_line", "sweep_sources", "sweep_no_coins", "damaged_banner", "tb_sheets_damaged",
        "gap_numbers", "error_throttled", "import_gap", "notice_bad_sources",
    )

    private fun doc(folder: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings.xml")).documentElement

    private fun plurals(folder: String): Map<String, Map<String, String>> {
        val out = mutableMapOf<String, Map<String, String>>()
        val nodes = doc(folder).getElementsByTagName("plurals")
        for (i in 0 until nodes.length) {
            val p = nodes.item(i) as Element
            val items = p.getElementsByTagName("item")
            out[p.getAttribute("name")] = (0 until items.length).associate { (items.item(it) as Element).getAttribute("quantity") to items.item(it).textContent }
        }
        return out
    }

    @Test
    fun everyCountedPhraseHasTheRightPluralFormsInEveryLanguage() {
        for (folder in locales) {
            val p = plurals(folder)
            for (k in counted) assertEquals("$folder/$k", required.getValue(folder), p[k]?.keys)
        }
    }

    @Test
    fun theEnglishOneFormIsSingular() {
        val en = plurals("values")
        assertTrue(en.getValue("sweep_choice_line").getValue("one").contains("%2\$d transaction,"))
        assertEquals("Too many tries. Wait %1\$d second and try again.", en.getValue("error_throttled").getValue("one"))
        assertEquals("%1\$d wallet on this phone cannot be opened. Restore it from your words.", en.getValue("damaged_banner").getValue("one"))
    }

    @Test
    fun noStringIsPluralisedByABracketedS() {
        for (folder in locales) {
            val text = File(res, "$folder/strings.xml").readText()
            assertFalse(folder, Regex("[A-Za-zÀ-ÿ]\\([a-zß]{1,2}\\)").containsMatchIn(text))
        }
    }

    @Test
    fun theOldCountedStringsAreGoneAndTheCallersUsePlurals() {
        for (folder in locales) {
            val text = File(res, "$folder/strings.xml").readText()
            for (k in counted) assertFalse("$folder/$k", text.contains("<string name=\"$k\""))
            assertFalse("$folder", text.contains("name=\"notice_bad_source\""))
        }
        val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui").walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        for (k in counted) assertFalse(k, ui.contains("R.string.$k"))
    }

    @Test
    fun theGapNoticesShowOnePerScreenNotAStack() {
        val ledger = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/LedgerNotices.kt").readText()
        val address = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/AddressScreens.kt").readText()
        for (src in listOf(ledger, address)) {
            assertTrue(src.contains("primaryNotice()") || src.contains("gapNoticeTextId"))
            assertFalse(src.contains("if (g.warn) Text"))
            assertFalse(src.contains("if (g.holes > 0) Text"))
            assertFalse(src.contains("if (g.mayHaveBeenUsed) Text"))
        }
    }

    @Test
    fun thePrintIntroNeverPromisesAReceiveCardThatWaitingRemoves() {
        val strings = File(res, "values/strings.xml").readText()
        val intro = Regex("name=\"print_intro\">(.*?)</string>").find(strings)!!.groupValues[1]
        assertFalse(intro.contains("receive", ignoreCase = true))
        val screen = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/PrintScreen.kt").readText()
        assertTrue(screen.contains("if (!vm.receiveWaiting) Muted(stringResource(R.string.print_intro_receive))"))
        for (folder in locales) assertTrue(folder, File(res, "$folder/strings.xml").readText().contains("name=\"print_intro_receive\""))
    }
}
