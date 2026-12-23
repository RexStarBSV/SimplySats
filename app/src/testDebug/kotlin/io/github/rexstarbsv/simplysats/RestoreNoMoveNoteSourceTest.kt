// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source check: the restore words screen says, in all eight languages, that restoring never moves coins. */
class RestoreNoMoveNoteSourceTest {
    private val res = "src/main/res/"
    private val folders = listOf("values", "values-de", "values-es", "values-fr", "values-ja", "values-pt", "values-ru", "values-zh-rCN")

    private fun value(folder: String): String? =
        Regex("""<string name="restore_no_move">([^<]*)</string>""").find(File(res + folder + "/strings.xml").readText())?.groupValues?.get(1)

    @Test
    fun theEnglishSentenceIsExact() {
        assertEquals("Restoring never moves your coins: it only shows them.", value("values"))
    }

    @Test
    fun everyLanguageHasTheSentence() {
        folders.forEach { assertTrue(it, !value(it).isNullOrBlank()) }
    }

    @Test
    fun theRestoreWordsScreenShowsItRightUnderTheIntro() {
        val setup = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/SetupScreens.kt").readText()
        val screen = setup.substring(setup.indexOf("private fun RestoreWords("))
        assertTrue(screen.contains("Body(stringResource(R.string.restore_body))\n    Muted(stringResource(R.string.restore_no_move))"))
    }
}
