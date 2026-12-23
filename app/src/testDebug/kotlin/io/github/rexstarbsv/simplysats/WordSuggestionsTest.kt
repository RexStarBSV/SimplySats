// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.ui.pillsThatFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The suggested words under a word field: whole pills on one line, never one squeezed into what is left. */
class WordSuggestionsTest {
    @Test
    fun aPillThatDoesNotFitWholeIsLeftOut() {
        assertEquals(4, pillsThatFit(listOf(80, 90, 90, 100, 85), 4, 400))
        assertEquals(3, pillsThatFit(listOf(100, 100, 100, 100), 4, 411))
    }

    @Test
    fun anExactFitCountsAndOnePixelLessDoesNot() {
        assertEquals(4, pillsThatFit(listOf(100, 100, 100, 100), 4, 412))
        assertEquals(1, pillsThatFit(listOf(100, 100), 4, 203))
    }

    @Test
    fun theFirstWordIsAlwaysShown() {
        assertEquals(1, pillsThatFit(listOf(500, 10), 4, 400))
        assertEquals(0, pillsThatFit(emptyList(), 4, 400))
    }

    @Test
    fun atMostFourWordsAndAWholeWordComesFirst() {
        val words = Bip39WordList()
        assertEquals(listOf("lab", "label", "labor", "ladder"), words.suggest("l"))
        assertEquals("add", words.suggest("add").first())
    }

    @Test
    fun everyScreenThatSuggestsWordsUsesTheSharedLine() {
        val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
        val users = ui.listFiles()!!.filter { it.isFile && ".suggestions(" in it.readText() }
        assertTrue(users.isNotEmpty())
        users.forEach { f ->
            f.readLines().filter { ".suggestions(" in it }.forEach { assertTrue("${f.name}: $it", "WordSuggestions(" in it) }
        }
        assertFalse(File(ui, "WordSuggestions.kt").readText().contains("Row("))
    }

    @Test
    fun aPhoneThatCannotHoldLevelOneIsToldOnEveryWayIn() {
        val setup = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/SetupScreens.kt").readText()
        val card = "WarningCard(stringResource(R.string.setup_keys_refused_here))"
        assertTrue("above the level list", "if (st.keysRefusedHere) $card\n    levels.forEach" in setup)
        assertTrue("on the radio cover of a restore", "if (st.keysRefusedHere && st.step == SetupStep.RESTORE_WORDS) $card" in setup)
        assertTrue("a restore does not scroll past the card", "if (focuses.isNotEmpty() && !cardFirst) AutoFocusEffect" in setup)
        val file = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/BackupFileScreens.kt").readText()
        assertTrue("on the list of a backup file", "it.onPhone == null && vm.needsNewerAndroid(it) }) WarningCard(stringResource(R.string.bf_level_one_refused))" in file)
    }
}
