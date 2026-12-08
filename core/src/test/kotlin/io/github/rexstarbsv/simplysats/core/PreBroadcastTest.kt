// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * The pre-broadcast gate and the fee caps: a signed P2PKH spend passes; a bad
 * signature, a wrong key, an unsigned slot, a coin the phone cannot run, a missing or doubled coin and a fee above a
 * hard cap are each refused, naming the step; and the Broadcaster every app path uses runs the gate before it
 * contacts anyone.
 */
class PreBroadcastTest {

    private val key = Bip32.fromSeed(ByteArray(32) { 7 })
    private val other = Bip32.fromSeed(ByteArray(32) { 8 })
    private val lock = TxBuilder.p2pkhScript(key.pubKey)
    private val payee = TxBuilder.p2pkhScript(other.pubKey)

    private fun utxo(n: Int, sats: Long = 100_000L, script: ByteArray = lock) =
        TxBuilder.Utxo(Hex.encode(ByteArray(32) { (n + 1).toByte() }), n.toLong(), sats, script)

    private fun signed(pay: Long = 60_000L, change: Long = 39_000L, coins: List<TxBuilder.Utxo> = listOf(utxo(0))): Tx {
        val outs = buildList {
            add(TxBuilder.Output(payee, pay))
            if (change > 0) add(TxBuilder.Output(lock, change))
        }
        return TxBuilder.signP2pkh(TxBuilder.buildUnsigned(coins, outs), coins, coins.map { key })
    }

    private fun coinsOf(vararg u: TxBuilder.Utxo) = u.map { ExtendedFormat.Coin(it.valueSats, it.scriptPubKey) }

    @Test
    fun `a signed P2PKH spend passes, with its fee read from the coins`() {
        val tx = signed()
        val report = PreBroadcast.check(tx, coinsOf(utxo(0)))
        assertEquals(1_000L, report.fee)
        assertEquals(tx.serialize().size, report.size)
        assertEquals(1, report.signatures)
    }

    @Test
    fun `a corrupted signature is refused as a signature`() {
        val tx = signed()
        val script = tx.inputs[0].script.copyOf()
        script[10] = (script[10].toInt() xor 0x01).toByte()       // inside r
        val e = assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(tx.withInputScript(0, script), coinsOf(utxo(0))) }
        assertEquals(PreBroadcast.Check.SIGNATURE, e.check)
        assertEquals(0, e.inputIndex)
    }

    @Test
    fun `a signature over another value is refused, since the sighash commits to it`() {
        val e = assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(signed(), coinsOf(utxo(0, sats = 100_001L))) }
        assertEquals(PreBroadcast.Check.SIGNATURE, e.check)
    }

    @Test
    fun `an unsigned slot, a foreign key and an odd unlocking script are refused as scripts`() {
        val tx = signed()
        val unsigned = tx.withInputScript(0, ByteArray(0))
        assertEquals(PreBroadcast.Check.SCRIPT,
            assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(unsigned, coinsOf(utxo(0))) }.check)
        val otherCoin = utxo(0, script = payee)                     // the coin is someone else's key
        assertEquals(PreBroadcast.Check.SCRIPT,
            assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(tx, coinsOf(otherCoin)) }.check)
        val extra = tx.withInputScript(0, tx.inputs[0].script + byteArrayOf(0x51))     // OP_1 after the pushes
        assertEquals(PreBroadcast.Check.SCRIPT,
            assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(extra, coinsOf(utxo(0))) }.check)
    }

    @Test
    fun `a coin whose script the phone cannot run is refused, not passed`() {
        val tx = signed()
        val e = assertFailsWith<PreBroadcast.Refused> {
            PreBroadcast.check(tx, listOf(ExtendedFormat.Coin(100_000L, byteArrayOf(0x51))))
        }
        assertEquals(PreBroadcast.Check.SCRIPT, e.check)
        assertEquals(0, e.inputIndex)
    }

    @Test
    fun `another sighash type is refused, the phone cannot check it`() {
        val u = utxo(0)
        val unsigned = TxBuilder.buildUnsigned(listOf(u), listOf(TxBuilder.Output(payee, 99_000L)))
        val digest = Bip143.sighash(unsigned, 0, u.valueSats, u.scriptPubKey, 0xC1L)
        val sig = Secp256k1.signDer(key.privKey!!, digest) + byteArrayOf(0xC1.toByte())
        val tx = unsigned.withInputScript(0, TxBuilder.p2pkhUnlockingScript(sig, key.pubKey))
        assertEquals(PreBroadcast.Check.SIGNATURE,
            assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(tx, coinsOf(u)) }.check)
    }

    @Test
    fun `a missing coin or a coin spent twice is refused as a coin`() {
        val two = signed(coins = listOf(utxo(0), utxo(1)), pay = 150_000L, change = 49_000L)
        assertEquals(PreBroadcast.Check.COIN,
            assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(two, coinsOf(utxo(0))) }.check)
        val doubled = Tx(two.version, listOf(two.inputs[0], two.inputs[0]), two.outputs, two.locktime)
        assertEquals(PreBroadcast.Check.COIN,
            assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(doubled, coinsOf(utxo(0), utxo(0))) }.check)
    }

    @Test
    fun `a fee above the hard rate cap, or a spend of more than its coins hold, is refused as a fee`() {
        // 100,000 in, 5,000 out: 95,000 of fee on ~190 bytes is far above 50 satoshis per byte.
        val greedy = signed(pay = 5_000L, change = 0L)
        val e = assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(greedy, coinsOf(utxo(0))) }
        assertEquals(PreBroadcast.Check.FEE, e.check)
        assertEquals(FeePolicy.Reason.RATE, e.feeReason)
        // A fee of exactly 50 satoshis per byte passes (integer arithmetic).
        // (A signature's length varies by a byte, so the size is found where the payment's own size settles.)
        var size = greedy.serialize().size
        var atCap = signed(pay = 100_000L - 50L * size, change = 0L)
        while (atCap.serialize().size != size) {
            size = atCap.serialize().size
            atCap = signed(pay = 100_000L - 50L * size, change = 0L)
        }
        assertEquals(50L * size, PreBroadcast.check(atCap, coinsOf(utxo(0))).fee)
        // One satoshi more on the same transaction (its signature is not checked before the fee would be, so the
        // one-satoshi richer coin is judged by fee only once its signature is made over that value).
        val overCoin = utxo(0, sats = 100_001L)
        val over = TxBuilder.signP2pkh(TxBuilder.buildUnsigned(listOf(overCoin), atCap.outputs.map { TxBuilder.Output(it.script, it.value) }),
            listOf(overCoin), listOf(key))
        if (over.serialize().size == size) {
            assertEquals(PreBroadcast.Check.FEE,
                assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(over, coinsOf(overCoin)) }.check)
        }
        // Outputs worth more than the coins: a negative fee.
        val small = utxo(0, sats = 1_000L)
        val negative = assertFailsWith<PreBroadcast.Refused> { PreBroadcast.check(signed(coins = listOf(small)), coinsOf(small)) }
        assertEquals(PreBroadcast.Check.FEE, negative.check)
        assertEquals(FeePolicy.Reason.NEGATIVE, negative.feeReason)
    }

    @Test
    fun `the fee caps and the fee-share warning hold their numbers`() {
        FeePolicy.checkFee(50L * 200, 200)
        assertEquals(FeePolicy.Reason.RATE, assertFailsWith<FeePolicy.FeeRefused> { FeePolicy.checkFee(50L * 200 + 1, 200) }.reason)
        FeePolicy.checkFee(10_000_000L, 1_000_000)
        assertEquals(FeePolicy.Reason.ABSOLUTE,
            assertFailsWith<FeePolicy.FeeRefused> { FeePolicy.checkFee(10_000_001L, 1_000_000) }.reason)
        assertEquals(FeePolicy.Reason.NEGATIVE, assertFailsWith<FeePolicy.FeeRefused> { FeePolicy.checkFee(-1L, 200) }.reason)
        assertNull(FeePolicy.shareWarning(113L, 545L))                       // under the dust threshold: not judged
        assertNull(FeePolicy.shareWarning(113L, 1_131L))                     // 9 percent
        assertEquals(FeePolicy.ShareWarning.Percent(10L), FeePolicy.shareWarning(113L, 1_130L))
        assertEquals(FeePolicy.ShareWarning.MoreThanAmount, FeePolicy.shareWarning(600L, 600L))
    }

    @Test
    fun `the Broadcaster runs the gate before it contacts any service`() {
        var asked = 0
        val net = object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport {
            override fun open(endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint,
                              circuit: io.github.rexstarbsv.simplysats.core.electrum.Circuit): io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection {
                asked++
                throw java.io.IOException("no route")
            }
        }
        val ops = listOf("a", "b").map { io.github.rexstarbsv.simplysats.core.electrum.Operator(it, listOf(io.github.rexstarbsv.simplysats.core.electrum.Endpoint("$it.invalid", 50002))) }
        val b = Broadcaster(net, ops)
        val unsigned = signed().withInputScript(0, ByteArray(0))
        assertFailsWith<PreBroadcast.Refused> { b.send(unsigned, coinsOf(utxo(0))) }
        assertEquals(0, asked)
    }
}
