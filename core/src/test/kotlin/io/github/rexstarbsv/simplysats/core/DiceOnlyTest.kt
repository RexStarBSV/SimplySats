// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.NewWalletRequest
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The verifiable dice-only rule against gold/g6-dice-only.json, made by a shell script that shares no code with it. */
class DiceOnlyTest {
    @Suppress("UNCHECKED_CAST")
    private val root = JsonReader.parseObject(GoldFiles.text("g6-dice-only.json"))
    @Suppress("UNCHECKED_CAST")
    private val vectors = root["vectors"] as List<Map<String, Any?>>
    @Suppress("UNCHECKED_CAST")
    private val refused = root["refused"] as List<Map<String, Any?>>

    @Test
    fun everyGoldVectorIsReproducedByteForByte() {
        assertTrue(vectors.size >= 6)
        for (v in vectors) {
            val name = v["name"] as String
            val count = (v["word_count"] as Long).toInt()
            val rolls = v["rolls"] as String
            assertEquals((v["roll_count"] as Long).toInt(), rolls.length, name)
            val words = DiceOnly.words(rolls, count)
            assertEquals(v["words"], words, name)
            assertContentEquals(Hex.decode(v["entropy"] as String), Bip39.mnemonicToEntropy(words), name)
            assertEquals(count, words.split(" ").size, name)
        }
    }

    @Test
    fun theEntropyIsTheFirstBytesOfTheHashOfTheDigitsAndNothingElse() {
        for (v in vectors) {
            val rolls = v["rolls"] as String
            val digest = MessageDigest.getInstance("SHA-256").digest(rolls.toByteArray(Charsets.US_ASCII))
            assertEquals(v["sha256_of_digits"], Hex.encode(digest))
            val n = if ((v["word_count"] as Long) == 24L) 32 else 16
            assertContentEquals(digest.copyOf(n), DiceOnly.entropy(rolls, (v["word_count"] as Long).toInt()))
        }
    }

    @Test
    fun fewerRollsThanTheFloorAreRefused() {
        assertEquals(99, DiceOnly.minRolls(24))
        assertEquals(50, DiceOnly.minRolls(12))
        assertTrue(refused.size >= 4)
        for (r in refused) {
            val count = (r["word_count"] as Long).toInt()
            assertFailsWith<IllegalArgumentException>(r["name"] as String) { DiceOnly.words(r["rolls"] as String, count) }
        }
        assertFailsWith<IllegalArgumentException> { DiceOnly.words("1".repeat(99), 15) }
    }

    @Test
    fun onlyTheDigitsOneToSixCountTowardsTheFloor() {
        val spaced = "1 2 3 4 5 6 ".repeat(16) + "0 7 9 x"
        assertEquals(96, DiceEntropy.cleanRolls(spaced).length)
        assertFailsWith<IllegalArgumentException> { DiceOnly.words(spaced, 24) }
        val ok = DiceOnly.words(spaced + "123", 24)
        assertEquals(DiceOnly.words(DiceEntropy.cleanRolls(spaced + "123"), 24), ok)
    }

    @Test
    fun theRollsAloneDecideTheWordsEveryTime() {
        val rolls = "35".repeat(60)
        assertEquals(DiceOnly.words(rolls, 24), DiceOnly.words(rolls, 24))
        assertNotEquals(DiceOnly.words(rolls, 24), DiceOnly.words(rolls.reversed() + "1", 24))
    }

    @Test
    fun theWalletRepositoryBuildsTheWalletFromTheRollsAndRefusesFewRolls() {
        val e = VaultRig()
        val rolls = "1234565432".repeat(10)
        val w = e.wallets.beginNew(NewWalletRequest(ColdLevel.ONE, 24, null, rolls, diceOnly = true))
        assertEquals(DiceOnly.words(rolls, 24).split(" "), e.wallets.words(w.id))
        assertFailsWith<IllegalArgumentException> {
            e.wallets.beginNew(NewWalletRequest(ColdLevel.ONE, 24, null, "1".repeat(98), diceOnly = true))
        }
    }

    @Test
    fun theSetupScreenRefusesFewRollsAndSaysWhy() {
        val e = TestEnv()
        val vm = e.setup
        vm.chooseNew()
        vm.setDiceOnly(true)
        vm.setDice("1".repeat(98))
        vm.nextFromOptions()
        assertEquals(SetupStep.NEW_OPTIONS, vm.state.step)
        assertEquals(SetupError.DICE_TOO_FEW, vm.state.error)
        assertEquals(99, vm.state.diceNeeded)
        vm.setWordCount(12)
        assertEquals(50, vm.state.diceNeeded)
        vm.setDice("1".repeat(50))
        vm.nextFromOptions()
        assertEquals(SetupStep.PASSPHRASE, vm.state.step)
    }
}
