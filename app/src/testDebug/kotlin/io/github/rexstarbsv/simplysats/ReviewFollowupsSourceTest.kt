// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The follow-ups of the review of the scroll pass: labels quoted in texts, the restore gate, a held-open row, a restore stopped halfway. */
class ReviewFollowupsSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
    private val res = File("src/main/res")
    private val folders = listOf("values", "values-de", "values-es", "values-fr", "values-ja", "values-pt", "values-ru", "values-zh-rCN")

    private fun strings(folder: String): Map<String, String> =
        Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
            .findAll(File(res, "$folder/strings.xml").readText()).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }

    @Test
    fun theTextsThatQuoteTheProvenLabelQuoteItInTheWordsOfThatLanguage() {
        for (f in folders) {
            val s = strings(f)
            val label = s.getValue("state_proven")
            assertTrue("$f: min_sources_note must quote the label \"$label\"", s.getValue("min_sources_note").contains(label))
        }
    }

    @Test
    fun theTextsUseTheWordsOfTheLabelsForTheBridgeAndTheTwentyFifthWord() {
        val de = strings("values-de")
        assertFalse(de.filterKeys { it.startsWith("bridge_") || it == "min_sources_note" }.values.any { it.contains("Brücke") })
        val es = strings("values-es")
        assertFalse("one word for the 25th word in Spanish", es.values.any { it.contains("25.ª palabra") })
    }

    @Test
    fun theWipeNoticeSaysAFileNeverHoldsALevelTwoWalletsWordsOrThe25thWord() {
        val en = strings("values").getValue("data_wipe_notice")
        assertTrue(en.contains("A backup file never holds the words of a level 2 wallet, or a 25th word: keep the paper."))
        for (f in folders.drop(1)) {
            val t = strings(f).getValue("data_wipe_notice")
            assertTrue("$f keeps the level 2 / 25th word sentence", t.contains("2") && t.contains("25"))
        }
    }

    @Test
    fun theRestorePageUsesTheSameNotesGateAsTheFirstSetupPage() {
        val setup = File(ui, "SetupScreens.kt").readText()
        val restore = setup.substringAfter("private fun RestoreWords(").substringBefore("private fun RestoreSeal(")
        assertTrue(restore.contains("var seen by remember(st.level)"))
        assertTrue(restore.contains("SeenMarker(st.level) { seen = true }"))
        assertTrue(restore.contains("enabled = seen"))
        assertTrue(restore.contains("R.string.setup_read_first"))
    }

    @Test
    fun aRowHeldOpenByItsProblemShowsNeitherHideNorATapThatDoesNothing() {
        val fold = File(ui, "Components.kt").readText().substringAfter("fun FoldSection(").substringBefore("fun Heading(")
        assertTrue(fold.contains("if (startOpen) Modifier else Modifier.clickable"))
        assertTrue(fold.contains("if (!startOpen) Text(stringResource(if (shown) R.string.fold_hide else R.string.fold_show)"))
    }

    @Test
    fun aRestoreStoppedHalfwayIsSaidOnceAndTheIdleLockWaitsForASave() {
        val root = File(ui, "AppRoot.kt").readText()
        assertTrue(root.contains("remember(noteClosed) { holder.setup.interrupted }"))
        assertTrue("closed only by the person, cleared on erase", root.contains("holder.setup.clearInterrupted()"))
        assertTrue(root.contains("R.string.setup_file_interrupted"))
        assertTrue(File(ui, "SetupScreens.kt").readText().contains("vm.interrupted"))
        assertTrue(File("src/main/kotlin/io/github/rexstarbsv/simplysats/AppSession.kt").readText().contains("|| setup.state.saving"))
        val vm = File("../core/src/main/kotlin/io/github/rexstarbsv/simplysats/core/vm/SetupViewModel.kt").readText()
        assertEquals("a wallet that cannot be restored is counted", 2, Regex("fileFailed = it.fileFailed \\+ 1").findAll(vm).count())
    }

    @Test
    fun theNoTickRestoreRunsOffTheMainThreadAndShowsTheWorkingState() {
        val setup = File(ui, "SetupScreens.kt").readText().substringAfter("private fun RestoreFile(").substringBefore("private fun FilePassphrase(")
        assertTrue(setup.contains("offMain { vm.restoreChosen() }"))
        assertTrue(setup.contains("if (st.saving) {\n        SetupSavingPanel(st)"))
    }
}
