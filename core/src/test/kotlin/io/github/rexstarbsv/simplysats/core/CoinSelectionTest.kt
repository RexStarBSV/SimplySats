// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** BRC-221 conformance: the test vectors of the standard, and order-independence over many permutations. */
class CoinSelectionTest {

    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))

    private class Coin(val name: String, val group: String, val value: Long, val vout: Int)

    private val coins = listOf(
        Coin("alpha", "K1", 3000, 0), Coin("bravo", "K1", 1500, 1), Coin("charlie", "K2", 5200, 0),
        Coin("delta", "K3", 2100, 2), Coin("echo", "K3", 2400, 0), Coin("foxtrot", "K4", 7000, 7),
    )

    private fun candidate(c: Coin): CoinSelection.Candidate<String> {
        val ser = sha256("coin:" + c.name) + ByteArray(4) { ((c.vout ushr (8 * it)) and 0xff).toByte() }
        return CoinSelection.Candidate(ser, c.value, c.group, 148, c.name)
    }

    private val secret = sha256("deterministic coin selection test vector: wallet secret")
    private val secret2 = sha256("deterministic coin selection test vector: second wallet secret")

    private fun choose(list: List<Coin>, target: Long, w: ByteArray = secret): Set<String> =
        CoinSelection.select(list.map(::candidate), listOf(target), 0, { 0L }, w).map { it.item }.toSet()

    private fun display(name: String) = Hex.encode(sha256("coin:$name").reversedArray())

    @Test
    fun the_display_outpoints_of_the_text_match() {
        assertEquals("60c3af876af45e05c5b00dbb8d30ef3339ac42a5ce223408b56b4b8fe9f9e1c8", display("alpha"))
        assertEquals("4cd5d32fd10e3f1aa06d77ed50cb7939c7704018e1d914309bcacb40bc970564", display("foxtrot"))
    }

    @Test
    fun the_five_targets_of_the_text_select_what_it_lists() {
        assertEquals(setOf("foxtrot"), choose(coins, 6000))
        assertEquals(setOf("alpha", "bravo", "echo", "delta"), choose(coins, 9000))
        assertEquals(setOf("charlie", "echo", "delta"), choose(coins, 9700))
        assertEquals(setOf("charlie", "foxtrot"), choose(coins, 12000))
        assertEquals(coins.map { it.name }.toSet(), choose(coins, 20000))
    }

    @Test
    fun a_second_secret_picks_the_other_tied_subset() {
        assertEquals(setOf("alpha", "bravo", "charlie"), choose(coins, 9700, secret2))
    }

    @Test
    fun an_unreachable_target_is_insufficient_funds() {
        assertFailsWith<CoinSelection.NotEnoughFunds> { choose(coins, 999_999) }
        assertFailsWith<CoinSelection.NotEnoughFunds> { choose(emptyList(), 1) }
    }

    @Test
    fun every_permutation_gives_the_same_selection() {
        val rnd = Random(221)
        for (target in listOf(6000L, 9000L, 9700L, 12000L, 20000L)) {
            val want = choose(coins, target)
            repeat(200) {
                assertEquals(want, choose(coins.shuffled(rnd), target), "target $target")
            }
        }
    }

    @Test
    fun the_selection_is_returned_in_canonical_outpoint_order() {
        val out = CoinSelection.select(coins.map(::candidate), listOf(20000L), 0, { 0L }, secret)
        val sers = out.map { Hex.encode(it.outpoint) }
        assertEquals(sers.sorted(), sers)
    }

    @Test
    fun a_coin_of_one_satoshi_is_never_selected() {
        val withOne = coins + Coin("zulu", "K9", 1, 0)
        assertEquals(setOf("foxtrot"), choose(withOne, 6000))
        assertFailsWith<CoinSelection.NotEnoughFunds> { choose(withOne, 21_200 + 1) }
        assertFailsWith<CoinSelection.NotEnoughFunds> { choose(listOf(Coin("one", "K1", 1, 0)), 1) }
    }

    @Test
    fun the_fee_of_the_inputs_counts() {
        val fee = { size: Int -> size.toLong() * 10 }           // 10 sats per byte
        val list = coins.map(::candidate)
        val sel = CoinSelection.select(list, listOf(6500L), 100, fee, secret)
        val total = sel.sumOf { it.value }
        assertTrue(total >= 6500 + fee(100 + sel.sumOf { it.inputBytes }))
    }

    @Test
    fun a_repeated_outpoint_is_refused_and_an_empty_secret_still_works() {
        assertFailsWith<IllegalArgumentException> {
            CoinSelection.select(listOf(candidate(coins[0]), candidate(coins[0])), listOf(10L), 0, { 0L }, secret)
        }
        assertEquals(setOf("foxtrot"), choose(coins, 6000, ByteArray(0)))
    }
}
