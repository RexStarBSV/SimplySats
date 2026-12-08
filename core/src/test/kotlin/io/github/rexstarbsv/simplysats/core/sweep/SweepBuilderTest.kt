// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.PreBroadcast
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.TxBuilder
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SweepBuilderTest {
    private val key = BigInteger(1, ByteArray(32) { (it * 7 + 3).toByte() })
    private val compressed = Secp256k1.pubKey(key)
    private val uncompressed = Secp256k1.mulG(key).getEncoded(false)
    private val dest = TxBuilder.p2pkhScript(Secp256k1.pubKey(BigInteger.valueOf(77)))

    private fun input(n: Int, sats: Long, pub: ByteArray = compressed) = SweepBuilder.Input(
        TxBuilder.Utxo(Hex.encode(ByteArray(32) { (n + it).toByte() }), n.toLong(), sats, TxBuilder.p2pkhScript(pub)),
        SweepBuilder.SigningKey(key, pub),
    )

    @Test
    fun `the fee is the size at half a satoshi a byte, and the signed bytes carry exactly the reviewed numbers`() {
        val inputs = listOf(input(0, 30_000), input(1, 12_000), input(2, 5_000, uncompressed))
        val est = SweepBuilder.estimate(inputs)
        assertEquals(47_000L, est.totalSats)
        assertEquals((TxBuilder.estimateSizeBytes(3, 1, 32) * 500L + 999) / 1000, est.feeSats)
        val signed = SweepBuilder.sign(inputs, dest, est)
        val parsed = Tx.parseExact(signed.raw)
        assertEquals(1, parsed.outputs.size)
        assertEquals(est.outputSats, parsed.outputs[0].value)
        assertEquals(Hex.encode(dest), Hex.encode(parsed.outputs[0].script))
        assertEquals(est.totalSats, signed.coins.sumOf { it.valueSats })
        assertTrue(signed.raw.size <= est.sizeBytes, "the estimate is never below the real size")
        assertEquals(parsed.txidHex(), signed.txid)
        PreBroadcast.check(parsed, signed.coins)
        // a different reviewed number is refused
        assertFailsWith<IllegalStateException> { SweepBuilder.sign(inputs, dest, SweepBuilder.Estimate(est.totalSats, est.feeSats + 1, est.outputSats - 1, 3, est.sizeBytes)) }
    }

    @Test
    fun `an amount too small for the fee is refused with the numbers, at the edge`() {
        // one input, one output: 4 + 1 + 148 + 1 + 34 + 4 = 192 bytes, a fee of 96
        for (sats in listOf(1L + 1, 50L, 96L, 97L)) {
            val e = assertFailsWith<SweepBuilder.TooSmall> { SweepBuilder.estimate(listOf(input(0, sats))) }
            assertEquals(sats, e.totalSats); assertEquals(96L, e.feeSats)
        }
        assertEquals(2L, SweepBuilder.estimate(listOf(input(0, 98))).outputSats)
        assertEquals(97L, SweepBuilder.estimate(listOf(input(0, 193))).outputSats)
    }

    @Test
    fun `a coin of 1 satoshi or less is never an input`() {
        assertFailsWith<IllegalArgumentException> { SweepBuilder.estimate(listOf(input(0, 1), input(1, 50_000))) }
        assertFailsWith<IllegalArgumentException> { SweepBuilder.estimate(listOf(input(0, 0))) }
        assertTrue(!SweepBuilder.spendable(1) && SweepBuilder.spendable(2))
        assertFailsWith<IllegalArgumentException> { SweepBuilder.estimate(emptyList()) }
    }

    @Test
    fun `the signing key is hidden and the signature checks for both key encodings`() {
        assertEquals("SigningKey(hidden)", input(0, 5_000).key.toString())
        for (pub in listOf(compressed, uncompressed)) {
            val s = SweepBuilder.sign(listOf(input(3, 9_000, pub)), dest)
            PreBroadcast.check(Tx.parseExact(s.raw), s.coins)
            assertEquals(Address.p2pkh(pub, 0), Address.addressOfP2pkhScript(s.coins[0].lockingScript, 0))
        }
    }
}
