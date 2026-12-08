// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests written for the survivors of the hand-written mutants in tools/mutants: each one fails on its mutant (the id is in
 * the name) and passes on the real code.
 */
class MutationGapsTest {

    private val account = Bip32.fromSeed(ByteArray(32) { 3 })
    private val dest = TxBuilder.p2pkhScript(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey)

    private fun coinAt(chain: Long, index: Long, sats: Long, txid: String): SpendBuilder.SpendableCoin {
        val script = TxBuilder.p2pkhScript(account.child(chain).child(index).pubKey)
        return SpendBuilder.SpendableCoin(TxBuilder.Utxo(txid, 0, sats, script), chain, index)
    }

    @Test
    fun `KEY12 an address whose payload is longer than 21 bytes is never a destination`() {
        val longer = Base58.encodeCheck(byteArrayOf(0) + ByteArray(21) { 7 })
        assertNull(Address.scriptForP2pkhAddress(longer, Address.P2PKH_MAINNET))
        val exact = Base58.encodeCheck(byteArrayOf(0) + ByteArray(20) { 7 })
        assertNotNull(Address.scriptForP2pkhAddress(exact, Address.P2PKH_MAINNET))
        val shorter = Base58.encodeCheck(byteArrayOf(0) + ByteArray(19) { 7 })
        assertNull(Address.scriptForP2pkhAddress(shorter, Address.P2PKH_MAINNET))
    }

    @Test
    fun `SPEND02 the coin selection plans with a fee that rounds up, so a coin one satoshi short is not chosen alone`() {
        val p2pkh = TxBuilder.p2pkhScript(account.child(0).child(0).pubKey)
        val send = 10_000L
        val feePerKb = 501L
        // one input: 44 + 148 = 192 bytes, 96.19 satoshis: 97 rounded up, 96 rounded down
        val short = TxBuilder.Utxo("aa".repeat(32), 0, send + 96, p2pkh)
        // coins on one script are taken together, so the small one sits on another address
        val small = TxBuilder.Utxo("bb".repeat(32), 0, 200, TxBuilder.p2pkhScript(account.child(0).child(1).pubKey))
        val chosen = TxBuilder.selectCoins(listOf(short, small), send, feePerKb)
        assertEquals(2, chosen.utxos.size, "the coin that is one satoshi short of the fee is not enough alone")
        assertTrue(chosen.inputTotalSats >= send + chosen.feeSats)
    }

    @Test
    fun `SPEND06 a plan whose coins hold more than its outputs and fee is refused`() {
        val coins = listOf(coinAt(0, 0, 100_000, "11".repeat(32)), coinAt(0, 1, 100_000, "22".repeat(32)))
        val plan = SpendBuilder.buildSignedSpend(account, coins, 120_000, dest, 0)
        val pay = listOf(TxBuilder.Output(dest, 120_000))
        SpendBuilder.verifyPlanPayments(account, plan, pay, 0, plan.feeSats)
        val richer = plan.copy(coins = plan.coins.mapIndexed { i, c ->
            if (i == 0) ExtendedFormat.Coin(c.valueSats + 1, c.lockingScript) else c
        })
        assertFailsWith<IllegalStateException> { SpendBuilder.verifyPlanPayments(account, richer, pay, 0, plan.feeSats) }
    }

    @Test
    fun `SPEND09 the signed inputs must be the reviewed ones, not only as many`() {
        val coins = listOf(coinAt(0, 0, 100_000, "11".repeat(32)), coinAt(0, 1, 100_000, "22".repeat(32)))
        val plan = SpendBuilder.buildSignedSpend(account, coins, 120_000, dest, 0)
        val pay = listOf(TxBuilder.Output(dest, 120_000))
        val reviewed = coins.map { it.utxo.txidHex to it.utxo.vout }.toSet()
        SpendBuilder.verifyPlanPayments(account, plan, pay, 0, plan.feeSats, reviewed)
        val swapped = reviewed.toList().let { l -> setOf(l[0], l[1].first to l[1].second + 1) }
        assertEquals(reviewed.size, swapped.size)
        assertFailsWith<IllegalStateException> { SpendBuilder.verifyPlanPayments(account, plan, pay, 0, plan.feeSats, swapped) }
    }

    @Test
    fun `SPEND15 the most that can be sent is every coin minus the fee of a one-output payment`() {
        val coins = listOf(coinAt(0, 0, 100_000, "11".repeat(32)), coinAt(0, 1, 100_000, "22".repeat(32)))
        assertEquals(200_000L - TxBuilder.feeFor(2, 1), SpendBuilder.maxAmount(coins))
        val extra = TxBuilder.extraOutputBytes(dest)
        assertEquals(200_000L - TxBuilder.feeFor(2, 1, TxBuilder.DEFAULT_FEE_PER_KB, extra), SpendBuilder.maxAmount(coins, dest))
        val plan = SpendBuilder.buildSignedSpend(account, coins, SpendBuilder.maxAmount(coins, dest), dest, 0)
        assertEquals(0L, plan.changeSats, "sending the most leaves no change")
        assertEquals(200_000L, plan.signedTx.outputs.sumOf { it.value } + plan.feeSats)
    }

    @Test
    fun `VAULT02 the seed key derivation cost has a floor of two passes`() {
        val atFloor = SeedPassphraseWrap.Params(SeedEnvelope.MIN_MEMORY_KIB, SeedEnvelope.MIN_ITERATIONS, SeedEnvelope.MIN_PARALLELISM)
        SeedEnvelope.requireAcceptableParams(atFloor)
        assertEquals(2, SeedEnvelope.MIN_ITERATIONS)
        assertFailsWith<IllegalArgumentException> { SeedEnvelope.requireAcceptableParams(atFloor.copy(iterations = 1)) }
        assertFailsWith<IllegalArgumentException> { SeedEnvelope.requireAcceptableParams(atFloor.copy(iterations = 0)) }
        assertFailsWith<IllegalArgumentException> { SeedEnvelope.requireAcceptableParams(atFloor.copy(memoryKiB = SeedEnvelope.MIN_MEMORY_KIB - 1)) }
    }

    @Test
    fun `VAULT05 a new vault is made with the pinned Argon2id cost`() {
        assertEquals(65536, PassphraseKdf.DEFAULT_MEMORY_KIB)
        assertEquals(3, PassphraseKdf.DEFAULT_ITERATIONS)
        assertEquals(1, PassphraseKdf.DEFAULT_PARALLELISM)
        val defaults = SeedPassphraseWrap.Params()
        assertEquals(SeedPassphraseWrap.Params(65536, 3, 1), defaults)
        val salt = ByteArray(16) { it.toByte() }
        assertTrue(PassphraseKdf.deriveKey("a long enough passphrase", salt)
            .contentEquals(PassphraseKdf.deriveKey("a long enough passphrase", salt, 65536, 3, 1)))
    }
}

class MutationGapsLedgerTest {

    @Test
    fun `SPEND17 a change index held by one payment cannot be reserved by another`() {
        SendFlowRig().use { r ->
            r.fund(0, 500_000)
            r.fund(1, 500_000)
            val coins = r.ledger.snapshot().state.coins.map { it.txid to it.vout }
            assertEquals(2, coins.size)
            val first = r.ledger.reserve(listOf(coins[0]), 0L, 100L, -1, 1)
            assertNotNull(first)
            assertNull(r.ledger.reserve(listOf(coins[1]), 0L, 100L, -1, 1), "change index 0 is held by the first payment")
            assertNotNull(r.ledger.reserve(listOf(coins[1]), 1L, 100L, -1, 1))
        }
    }
}
