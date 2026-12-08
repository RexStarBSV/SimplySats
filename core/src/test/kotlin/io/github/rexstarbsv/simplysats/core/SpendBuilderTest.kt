// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Assemble + sign a P2PKH spend. */
class SpendBuilderTest {

    private val account = Bip32.fromSeed(ByteArray(32) { 3 })
    private val dest = TxBuilder.p2pkhScript(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey)
    private val change = 0L

    private fun coinAt(chain: Long, index: Long, sats: Long, txid: String, vout: Long = 0): SpendBuilder.SpendableCoin {
        val script = TxBuilder.p2pkhScript(account.child(chain).child(index).pubKey)
        return SpendBuilder.SpendableCoin(TxBuilder.Utxo(txid, vout, sats, script), chain, index)
    }

    @Test
    fun it_builds_a_spend_with_the_destination_output_and_balanced_accounting() {
        val coins = listOf(coinAt(0, 0, 100_000, "11".repeat(32)), coinAt(0, 1, 100_000, "22".repeat(32)))
        val plan = SpendBuilder.buildSignedSpend(account, coins, 120_000, dest, change)

        val destOut = plan.signedTx.outputs.first { it.script.contentEquals(dest) }
        assertEquals(120_000L, destOut.value)
        val inputTotal = plan.coins.sumOf { it.valueSats }
        assertEquals(inputTotal, 120_000L + plan.feeSats + plan.changeSats, "inputs = amount + fee + change")
        assertTrue(plan.signedTx.inputs.all { it.script.isNotEmpty() }, "every input must be signed")
    }

    @Test
    fun every_input_is_signed_by_the_key_for_its_own_derivation_path() {
        // Two coins at DIFFERENT paths; after selection + signing, each input's signature must verify
        // against the key for THAT coin's (chain, index) — proving no key/input mix-up.
        val coins = listOf(coinAt(0, 5, 150_000, "33".repeat(32)), coinAt(1, 2, 150_000, "44".repeat(32)))
        val plan = SpendBuilder.buildSignedSpend(account, coins, 200_000, dest, change)

        assertEquals(2, plan.inputCount)
        for (input in plan.signedTx.inputs) {
            val coin = coins.first {
                Hex.decode(it.utxo.txidHex).reversedArray().contentEquals(input.prevHash) &&
                    it.utxo.vout == input.prevIndex
            }
            // scriptSig = push(sig+flag) push(pubkey); recover the DER sig and verify over the sighash.
            val n = input.script[0].toInt() and 0xff
            val sigWithFlag = input.script.copyOfRange(1, 1 + n)
            val der = sigWithFlag.copyOf(sigWithFlag.size - 1)   // drop the sighash flag byte
            val sighash = Bip143.sighash(plan.signedTx, plan.signedTx.inputs.indexOf(input),
                coin.utxo.valueSats, coin.utxo.scriptPubKey)
            val pub = account.child(coin.chain).child(coin.index).pubKey
            assertTrue(Secp256k1.verifyDer(pub, sighash, der),
                "input for ${coin.utxo.txidHex} must be signed by the key at ${coin.chain}/${coin.index}")
        }
    }

    @Test
    fun it_refuses_a_spend_it_cannot_fund() {
        val coins = listOf(coinAt(0, 0, 1_000, "55".repeat(32)))
        assertFailsWith<TxBuilder.InsufficientFunds> {
            SpendBuilder.buildSignedSpend(account, coins, 500_000, dest, change)
        }
    }

    @Test
    fun a_non_positive_amount_is_refused() {
        val coins = listOf(coinAt(0, 0, 100_000, "66".repeat(32)))
        assertFailsWith<IllegalArgumentException> {
            SpendBuilder.buildSignedSpend(account, coins, 0, dest, change)
        }
    }

    @Test
    fun an_amount_above_all_the_coins_there_are_is_refused_up_front() {
        val coins = listOf(coinAt(0, 0, 100_000, "66".repeat(32)))
        for (amount in listOf(Long.MAX_VALUE - 10, ExtendedFormat.MAX_SATS + 1)) {
            assertFailsWith<IllegalArgumentException> { SpendBuilder.buildSignedSpend(account, coins, amount, dest, change) }
            assertFailsWith<IllegalArgumentException> { SpendBuilder.estimate(coins, amount) }
            assertFailsWith<IllegalArgumentException> { TxBuilder.selectCoins(coins.map { it.utxo }, amount) }
        }
    }

    @Test
    fun a_coin_with_a_value_out_of_range_is_refused() {
        val bad = TxBuilder.Utxo("77".repeat(32), 0, ExtendedFormat.MAX_SATS + 1, coinAt(0, 0, 1, "11".repeat(32)).utxo.scriptPubKey)
        assertFailsWith<IllegalArgumentException> { TxBuilder.selectCoins(listOf(bad), 1_000) }
    }

    @Test
    fun a_coin_whose_script_is_not_its_own_path_is_refused_before_signing() {
        val right = coinAt(0, 0, 100_000, "11".repeat(32))
        val wrongPath = SpendBuilder.SpendableCoin(right.utxo, 0, 1)
        assertFailsWith<IllegalArgumentException> { SpendBuilder.buildSignedSpend(account, listOf(wrongPath), 50_000, dest, change) }
    }

    @Test
    fun the_change_always_goes_to_a_change_key_of_this_account() {
        val coins = listOf(coinAt(0, 0, 100_000, "11".repeat(32)))
        val plan = SpendBuilder.buildSignedSpend(account, coins, 50_000, dest, 3)
        assertTrue(plan.signedTx.outputs[1].script.contentEquals(TxBuilder.p2pkhScript(account.child(1).child(3).pubKey)))
        assertFailsWith<IllegalArgumentException> { SpendBuilder.buildSignedSpend(account, coins, 50_000, dest, -1) }
    }

    // ── the signed spend must be exactly the reviewed one ──

    @Test
    fun the_estimate_matches_the_signed_spend_and_the_plan_verifies() {
        val coins = listOf(coinAt(0, 0, 100_000, "11".repeat(32)), coinAt(0, 1, 100_000, "22".repeat(32)))
        val est = SpendBuilder.estimate(coins, 120_000)
        val plan = SpendBuilder.buildSignedSpend(account, coins, 120_000, dest, change)
        assertEquals(est.feeSats, plan.feeSats)
        assertEquals(est.changeSats, plan.changeSats)
        assertEquals(est.inputCount, plan.inputCount)
        SpendBuilder.verifyPlanPayments(account, plan, listOf(TxBuilder.Output(dest, 120_000)), change, est.feeSats)    // does not throw
    }

    @Test
    fun the_change_and_the_coin_values_are_checked_against_the_review() {
        val coins = listOf(coinAt(0, 0, 100_000, "11".repeat(32)), coinAt(0, 1, 100_000, "22".repeat(32)))
        val plan = SpendBuilder.buildSignedSpend(account, coins, 120_000, dest, change)
        val values = coins.associate { (it.utxo.txidHex to it.utxo.vout) to it.utxo.valueSats }
        val pay = listOf(TxBuilder.Output(dest, 120_000))
        val inputs = values.keys.toSet()
        SpendBuilder.verifyPlanPayments(account, plan, pay, change, plan.feeSats, inputs, plan.changeSats, values)    // does not throw
        assertFailsWith<IllegalStateException> {
            SpendBuilder.verifyPlanPayments(account, plan, pay, change, plan.feeSats, inputs, plan.changeSats + 1, values)
        }
        val other = values.entries.associate { (k, v) -> k to v + 1 }
        assertFailsWith<IllegalStateException> {
            SpendBuilder.verifyPlanPayments(account, plan, pay, change, plan.feeSats, inputs, plan.changeSats, other)
        }
        assertFailsWith<IllegalStateException> {
            SpendBuilder.verifyPlanPayments(account, plan, pay, change, plan.feeSats, inputs, plan.changeSats, values.toList().drop(1).toMap())
        }
    }

    @Test
    fun a_plan_for_another_amount_address_change_or_fee_is_refused() {
        val coins = listOf(coinAt(0, 0, 100_000, "11".repeat(32)), coinAt(0, 1, 100_000, "22".repeat(32)))
        val plan = SpendBuilder.buildSignedSpend(account, coins, 120_000, dest, change)
        val other = TxBuilder.p2pkhScript(Bip32.fromSeed(ByteArray(32) { 7 }).pubKey)
        val otherChange = 1L
        assertFailsWith<IllegalStateException> { SpendBuilder.verifyPlanPayments(account, plan, listOf(TxBuilder.Output(dest, 1_000)), change, plan.feeSats) }
        assertFailsWith<IllegalStateException> { SpendBuilder.verifyPlanPayments(account, plan, listOf(TxBuilder.Output(other, 120_000)), change, plan.feeSats) }
        assertFailsWith<IllegalStateException> { SpendBuilder.verifyPlanPayments(account, plan, listOf(TxBuilder.Output(dest, 120_000)), otherChange, plan.feeSats) }
        assertFailsWith<IllegalStateException> { SpendBuilder.verifyPlanPayments(account, plan, listOf(TxBuilder.Output(dest, 120_000)), change, plan.feeSats + 1) }
    }

    @Test
    fun an_exact_spend_with_no_change_verifies() {
        // 1 sat of change would be left: it folds into the fee, so the payment has ONE output.
        val coins = listOf(coinAt(0, 0, 100_000, "11".repeat(32)))
        val est = SpendBuilder.estimate(coins, 99_886)
        val plan = SpendBuilder.buildSignedSpend(account, coins, 99_886, dest, change)
        assertEquals(1, plan.signedTx.outputs.size)
        assertEquals(0L, plan.changeSats)
        SpendBuilder.verifyPlanPayments(account, plan, listOf(TxBuilder.Output(dest, 99_886)), change, est.feeSats)
        assertEquals(listOf("11".repeat(32) to 0L), est.selected)
    }
}
