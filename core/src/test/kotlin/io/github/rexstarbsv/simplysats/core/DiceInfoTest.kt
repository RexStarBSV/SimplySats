// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiceInfoTest {
    @Test
    fun theInfoPageOpensFromTheOptionsInBothDiceModesAndBackKeepsWhatWasTyped() {
        for (diceOnly in listOf(false, true)) {
            val s = TestEnv().setup
            s.chooseNew()
            s.setDiceOnly(diceOnly)
            s.setDice("123456")
            s.openDiceInfo()
            assertEquals(SetupStep.DICE_INFO, s.state.step)
            assertTrue(s.back())
            assertEquals(SetupStep.NEW_OPTIONS, s.state.step)
            assertEquals(diceOnly, s.state.diceOnly)
            assertEquals("123456", s.state.dice)
        }
    }

    @Test
    fun theInfoPageOpensOnlyFromTheOptions() {
        val s = TestEnv().setup
        s.openDiceInfo()
        assertEquals(SetupStep.CHOOSE, s.state.step)
    }

    @Test
    fun theNumbersOnThePageAreTheOnesTheCodeEnforces() {
        assertEquals("2.58", DiceOnly.bitsPerRollText)
        for (words in listOf(24, 12)) {
            val bits = DiceOnly.minRolls(words) * DiceOnly.BITS_PER_ROLL
            val target = DiceOnly.strengthBits(words)
            assertTrue(abs(bits - target) < 1.5, "$words words: $bits bits for $target")
            assertEquals(DiceOnly.hexChars(words) / 2, DiceOnly.entropy("1".repeat(DiceOnly.minRolls(words)), words).size)
        }
        assertEquals(64, DiceOnly.hexChars(24))
        assertEquals(32, DiceOnly.hexChars(12))
    }
}
