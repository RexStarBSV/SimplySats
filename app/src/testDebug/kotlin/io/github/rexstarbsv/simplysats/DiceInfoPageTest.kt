// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.DiceOnly
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source and text checks (there is no device): the info button, the page, the docs, and the numbers on the page. */
class DiceInfoPageTest {
    private val strings = File("src/main/res/values/strings.xml").readText()
    private val screens = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/SetupScreens.kt").readText()
    private val docs = File("../docs/guide/making-a-wallet.md").readText()

    private fun raw(name: String) = Regex("<string name=\"$name\">(.*?)</string>").find(strings)!!.groupValues[1]

    private fun text(name: String, vararg args: Any) =
        String.format(Locale.ROOT, raw(name).replace("\\'", "'").replace("\\\"", "\""), *args)

    private fun flat(s: String) = s.replace(Regex("\\s+"), " ")

    private fun body(fn: String): String {
        val start = screens.indexOf("fun $fn(")
        assertTrue("no $fn", start >= 0)
        val next = screens.indexOf("\n@Composable", start)
        return screens.substring(start, if (next < 0) screens.length else next)
    }

    private val lo = DiceOnly.minRolls(12)
    private val hi = DiceOnly.minRolls(24)

    private val pageStrings: List<String> = listOf(
        text("dice_info_intro"),
        text("dice_info_mixed_1"), text("dice_info_mixed_2"),
        text("dice_info_only_1"),
        text(
            "dice_info_only_2", DiceOnly.bitsPerRollText, hi, DiceOnly.strengthBits(24), lo, DiceOnly.strengthBits(12),
        ),
        text("dice_info_wrong_1"), text("dice_info_wrong_2"), text("dice_info_wrong_3"),
        text("dice_info_check", DiceOnly.hexChars(24), DiceOnly.hexChars(12)),
        text("dice_info_closing"),
    )

    private val headings = listOf("dice_info_mixed_head", "dice_info_only_head", "dice_info_wrong_head", "dice_info_check_head").map { text(it) }

    @Test
    fun theInfoButtonSitsInTheOneDiceHeadingThatBothModesShare() {
        val options = body("NewOptions")
        assertEquals(1, Regex("DiceHeading\\(vm\\)").findAll(options).count())
        val before = options.substringBefore("DiceHeading(vm)")
        assertFalse("the heading is inside a dice-only branch", Regex("if \\(st\\.diceOnly\\)\\s*\\{?\\s*$").containsMatchIn(before))
        val heading = body("DiceHeading")
        assertTrue(heading.contains("Icons.Default.Info"))
        assertTrue(heading.contains("R.string.setup_dice_heading"))
        assertTrue(heading.contains("vm.openDiceInfo()"))
        assertTrue(heading.contains("R.string.dice_info_button"))
    }

    @Test
    fun thePageIsShownForItsStepAndUsesEveryParagraph() {
        assertTrue(screens.contains("SetupStep.DICE_INFO -> DiceInfo()"))
        val page = body("DiceInfo")
        for (name in Regex("<string name=\"(dice_info_[a-z_0-9]+)\"").findAll(strings).map { it.groupValues[1] }) {
            if (name == "dice_info_button" || name == "dice_info_title") continue
            assertTrue("$name is not on the page", page.contains("R.string.$name"))
        }
    }

    @Test
    fun theNumbersOnThePageAreFilledInFromTheCodeAndNotWrittenTwice() {
        val page = body("DiceInfo")
        for (call in listOf("DiceOnly.bitsPerRollText", "DiceOnly.minRolls(24)", "DiceOnly.minRolls(12)", "DiceOnly.strengthBits(24)", "DiceOnly.strengthBits(12)")) {
            assertTrue(call, page.contains(call))
        }
        for (name in Regex("<string name=\"(dice_info_[a-z_0-9]+)\"").findAll(strings).map { it.groupValues[1] }) {
            val t = raw(name)
            assertFalse("$name has $hi", Regex("\\b$hi\\b").containsMatchIn(t))
            assertFalse("$name has $lo", Regex("\\b$lo\\b").containsMatchIn(t))
            assertFalse("$name has 2.58", t.contains("2.58"))
        }
        val numbers = pageStrings[4]
        assertTrue(numbers, numbers.contains("about 2.58 bits"))
        assertTrue(numbers, numbers.contains("$hi rolls reach 256 bits (24 words)"))
        assertTrue(numbers, numbers.contains("$lo rolls reach 128 bits (12 words)"))
        assertEquals(99, hi)
        assertEquals(50, lo)
    }

    @Test
    fun theDocsSectionHasTheSameWordsAsThePage() {
        val doc = flat(docs)
        for (p in pageStrings + headings) assertTrue("missing from the docs: $p", doc.contains(flat(p)))
        assertTrue(doc.contains("Tap the info button next to **Dice** in setup"))
    }

    @Test
    fun thePageNamesWhatTheBriefAsksFor() {
        val all = pageStrings.joinToString(" ")
        for (s in listOf("HMAC-SHA512", "SHA-256", "worn or cheap die", "write down, say aloud, film or type", "123456 repeated", "cannot tell real rolls from made-up ones", "Mixed with the phone")) {
            assertTrue(s, all.contains(s))
        }
        assertFalse(all.contains("—"))
    }
}
