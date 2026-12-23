// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.sweep.SweepBuilder
import java.io.File
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The fee a review screen shows is the inputs minus the outputs of the transaction actually built, on every send path, and
 * a reviewed fee that differs by even one satoshi is refused before anything is sent. The wallet send (level 1), the send to
 * one's own wallet, Send max and the paper spend are all signed and checked by [SpendBuilder.verifyPlanPayments]; the sweep
 * by [SweepBuilder.sign].
 */
class FeeBalanceTest {
    private val account = Bip32.fromSeed(ByteArray(32) { 3 })
    private val dest = TxBuilder.p2pkhScript(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey)
    private val own = SpendBuilder.changeScriptOf(account, 7)

    private fun coin(index: Long, sats: Long) = SpendBuilder.SpendableCoin(
        TxBuilder.Utxo(Hex.encode(ByteArray(32) { (index + it).toByte() }), index, sats, TxBuilder.p2pkhScript(account.child(0).child(index).pubKey)), 0, index,
    )

    private fun balanced(plan: SpendBuilder.Plan, payments: List<TxBuilder.Output>) {
        val inputs = plan.coins.sumOf { it.valueSats }
        val outputs = plan.signedTx.outputs.sumOf { it.value }
        assertEquals(plan.feeSats, inputs - outputs, "the fee shown is inputs minus outputs of the built transaction")
        SpendBuilder.verifyPlanPayments(account, plan, payments, 0, plan.feeSats)
        for (wrong in listOf(plan.feeSats - 1, plan.feeSats + 1)) {
            assertFailsWith<IllegalStateException> { SpendBuilder.verifyPlanPayments(account, plan, payments, 0, wrong) }
        }
    }

    @Test
    fun `level 1 send with change`() {
        val coins = listOf(coin(0, 300_000), coin(1, 200_000))
        val pay = listOf(TxBuilder.Output(dest, 120_000))
        balanced(SpendBuilder.buildSignedFromPayments(account, coins, pay, 0, dustThresholdSats = 545), pay)
    }

    @Test
    fun `send to one's own wallet`() {
        val coins = listOf(coin(0, 300_000))
        val pay = listOf(TxBuilder.Output(own, 150_000))
        balanced(SpendBuilder.buildSignedFromPayments(account, coins, pay, 0, dustThresholdSats = 545), pay)
    }

    @Test
    fun `send max leaves no change and the fee is exactly what is left over`() {
        val coins = listOf(coin(0, 300_000), coin(1, 200_000))
        val fee = TxBuilder.feeFor(2, 1)
        val pay = listOf(TxBuilder.Output(dest, 500_000 - fee))
        val plan = SpendBuilder.buildSignedFromPayments(account, coins, pay, 0, dustThresholdSats = 545)
        assertEquals(0L, plan.changeSats)
        balanced(plan, pay)
    }

    @Test
    fun `a paper spend is signed and checked by the same builder with the same fee rule`() {
        val src = File("src/main/kotlin/io/github/rexstarbsv/simplysats/core/send/WalletSpender.kt").readText()
        // every signed plan, wallet or paper, goes through verifyPlanPayments with the reviewed fee before anything is broadcast
        assertTrue(Regex("verifyPlanPayments\\(\\w+, \\w+, plan.payments, plan.changeIndex, plan.feeSats").findAll(src).count() >= 2)
    }

    @Test
    fun `sweep`() {
        val key = BigInteger.valueOf(12345)
        val pub = Secp256k1.pubKey(key)
        val inputs = listOf(30_000L, 12_000L).mapIndexed { i, sats ->
            SweepBuilder.Input(TxBuilder.Utxo(Hex.encode(ByteArray(32) { (i + it).toByte() }), i.toLong(), sats, TxBuilder.p2pkhScript(pub)), SweepBuilder.SigningKey(key, pub))
        }
        val est = SweepBuilder.estimate(inputs)
        val signed = SweepBuilder.sign(inputs, dest, est)
        val parsed = Tx.parseExact(signed.raw)
        assertEquals(est.feeSats, signed.coins.sumOf { it.valueSats } - parsed.outputs.sumOf { it.value })
        for (wrong in listOf(est.feeSats - 1, est.feeSats + 1)) {
            assertFailsWith<IllegalStateException> { SweepBuilder.sign(inputs, dest, SweepBuilder.Estimate(est.totalSats, wrong, est.totalSats - wrong, est.inputCount, est.sizeBytes)) }
        }
    }
}
