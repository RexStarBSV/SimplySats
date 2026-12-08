// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The warning of a payment the PayMail host is not told of says "compare the address and its seal above". That is only
 * true while the review rows are drawn before the card, on the level 1 and 3 dialog and on the level 2 paper step.
 */
class HostNotToldLayoutSourceTest {
    private val screens = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/SendScreens.kt").readText()

    @Test
    fun theReviewRowsComeBeforeTheWarningCard() {
        val dialog = screens.substringAfter("title = { Text(stringResource(R.string.confirm_title)) }")
        assertTrue(dialog.indexOf("QuoteRows(quote") in 0 until dialog.indexOf("HostNotToldTick("))
        val paper = screens.substringAfter("SendPhase.PAPER -> {")
        assertTrue(paper.indexOf("QuoteRows(q") in 0 until paper.indexOf("HostNotToldTick("))
    }

    @Test
    fun everyLanguageSaysAboveAndNoneSaysBelow() {
        val below = mapOf(
            "values" to "below", "values-de" to "unten", "values-es" to "de abajo", "values-fr" to "ci-dessous",
            "values-ja" to "下の", "values-pt" to "abaixo", "values-ru" to "ниже", "values-zh-rCN" to "下面",
        )
        for ((folder, word) in below) {
            val line = File("src/main/res/$folder/strings.xml").readLines().single { "name=\"paymail_basic_warning\"" in it }
            assertEquals("$folder still says $word", false, word in line)
        }
    }
}
