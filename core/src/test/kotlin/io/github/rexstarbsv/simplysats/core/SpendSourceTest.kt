// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.StoredCoin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Proven-coin spend selection. */
class SpendSourceTest {

    private val xpub = Bip32.fromSeed(ByteArray(32) { 7 }).xpub()

    private fun coin(
        txid: String, vout: Int = 0, sats: Long = 10_000, chain: Long = 0, index: Long = 0,
        state: CoinState = CoinState.PROVEN,
    ) = StoredCoin(txid, vout, sats, chain, index, height = 100, state = state)

    private val t1 = "11".repeat(32)
    private val t2 = "22".repeat(32)
    private val t3 = "33".repeat(32)

    @Test
    fun only_proven_coins_are_spendable() {
        val coins = listOf(
            coin(t1, state = CoinState.PROVEN),
            coin(t2, state = CoinState.REPORTED),
            coin(t3, state = CoinState.REPORTED),
            coin("44".repeat(32), state = CoinState.IMMATURE),
        )
        val utxos = SpendSource.spendableCoins(coins, xpub).map { it.utxo }
        assertEquals(1, utxos.size, "only the proven coin is spendable")
        assertEquals(t1, utxos[0].txidHex)
    }

    @Test
    fun the_locking_script_is_the_public_derivation_at_the_coins_path() {
        val c = coin(t1, vout = 3, sats = 25_000, chain = 1, index = 9)
        val utxo = SpendSource.spendableCoins(listOf(c), xpub).map { it.utxo }.single()
        assertEquals(3L, utxo.vout)
        assertEquals(25_000L, utxo.valueSats)
        val expected = TxBuilder.p2pkhScript(WatchOnly.publicKeyAt(xpub, 1, 9))
        assertTrue(expected.contentEquals(utxo.scriptPubKey), "script must match the account xpub derivation")
    }

    @Test
    fun a_one_sat_ordinal_candidate_is_never_spendable_even_when_confirmed() {
        val coins = listOf(coin(t1, sats = 1L), coin(t2, sats = 10_000L))
        val utxos = SpendSource.spendableCoins(coins, xpub).map { it.utxo }
        assertEquals(1, utxos.size, "the 1-sat (possible ordinal) coin is excluded")
        assertEquals(t2, utxos[0].txidHex)
    }

    @Test
    fun a_frozen_coin_is_never_spendable() {
        val coins = listOf(coin(t1), coin(t2), coin(t3))
        val frozen = setOf(t2 to 0)
        val utxos = SpendSource.spendableCoins(coins, xpub, frozen).map { it.utxo.txidHex }
        assertEquals(listOf(t1, t3), utxos, "the frozen outpoint is left out, the rest stay")
    }

    @Test
    fun freezing_is_by_outpoint_so_another_vout_of_the_same_txid_stays() {
        val coins = listOf(coin(t1, vout = 0), coin(t1, vout = 1))
        val utxos = SpendSource.spendableCoins(coins, xpub, setOf(t1 to 0)).map { it.utxo.vout }
        assertEquals(listOf(1L), utxos, "only vout 0 is frozen; vout 1 of the same txid is still spendable")
    }

    @Test
    fun an_empty_frozen_set_changes_nothing() {
        val coins = listOf(coin(t1), coin(t2))
        assertEquals(
            SpendSource.spendableCoins(coins, xpub).map { it.utxo.txidHex },
            SpendSource.spendableCoins(coins, xpub, emptySet()).map { it.utxo.txidHex },
        )
    }

    @Test
    fun spendable_coins_carry_the_derivation_path_for_signing() {
        val coins = listOf(
            coin(t1, chain = 0, index = 7, state = CoinState.PROVEN),
            coin(t2, chain = 1, index = 3, state = CoinState.REPORTED),   // not proven: excluded
        )
        val spendable = SpendSource.spendableCoins(coins, xpub)
        assertEquals(1, spendable.size)
        assertEquals(0L, spendable[0].chain)
        assertEquals(7L, spendable[0].index)
        assertEquals(t1, spendable[0].utxo.txidHex)
    }
}
