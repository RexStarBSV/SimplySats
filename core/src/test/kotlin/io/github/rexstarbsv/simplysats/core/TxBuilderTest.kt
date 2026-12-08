// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Building + signing a spend, pinned byte-for-byte to bitcoinx. A wrong serialisation, sighash or
 * signature produces a transaction the network rejects — or worse, one that pays the wrong place — so
 * the whole chain (unsigned bytes → sighash → signature → raw tx → txid) is asserted exactly.
 */
class TxBuilderTest {

    private val vectors: Map<String, Any?> = loadVectors()

    @Suppress("UNCHECKED_CAST")
    private fun tb(): Map<String, Any?> = vectors["txbuild"] as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun utxoVec(): Map<String, Any?> = tb()["utxo"] as Map<String, Any?>

    private fun utxo() = TxBuilder.Utxo(
        txidHex = utxoVec()["txid"] as String,
        vout = (utxoVec()["vout"] as Number).toLong(),
        valueSats = (utxoVec()["value"] as Number).toLong(),
        scriptPubKey = Hex.decode(utxoVec()["script_pubkey"] as String),
    )

    @Suppress("UNCHECKED_CAST")
    private fun outputs(): List<TxBuilder.Output> =
        (tb()["outputs"] as List<Map<String, Any?>>).map {
            TxBuilder.Output(Hex.decode(it["script"] as String), (it["value"] as Number).toLong())
        }

    private fun spendKey(): Bip32 {
        // A raw private key, wrapped as a Bip32 node so the signing API is uniform.
        val d = java.math.BigInteger(tb()["spend_privkey_hex"] as String, 16)
        return Bip32(d, Secp256k1.pubKey(d), ByteArray(32), 0, ByteArray(4), 0L)
    }

    // ── serialisation round-trip (free, strong: uses an already-pinned tx) ────────────────

    @Test
    fun serialize_round_trips_a_pinned_transaction() {
        @Suppress("UNCHECKED_CAST")
        val hex = (vectors["roundtrip_tx"] as Map<String, Any?>)["tx_hex"] as String
        assertEquals(hex, txFromHex(hex).toHex())
    }

    // ── the full build → sign → serialise chain, byte-exact vs bitcoinx ──────────────────────────

    @Test
    fun the_unsigned_transaction_matches_bitcoinx() {
        val unsigned = TxBuilder.buildUnsigned(listOf(utxo()), outputs())
        assertEquals(tb()["unsigned_hex"], unsigned.toHex())
    }

    @Test
    fun the_bip143_sighash_matches_bitcoinx() {
        val unsigned = TxBuilder.buildUnsigned(listOf(utxo()), outputs())
        assertEquals(tb()["sighash"], Hex.encode(TxBuilder.sighashFor(unsigned, 0, utxo())))
    }

    @Test
    fun the_signature_matches_bitcoinx_deterministically() {
        // RFC6979 — the same key over the same hash must give the identical DER signature.
        val unsigned = TxBuilder.buildUnsigned(listOf(utxo()), outputs())
        val sig = TxBuilder.signHash(TxBuilder.sighashFor(unsigned, 0, utxo()), spendKey())
        assertEquals(tb()["signature_with_flag"], Hex.encode(sig))
    }

    @Test
    fun the_unlocking_script_matches_bitcoinx() {
        val unsigned = TxBuilder.buildUnsigned(listOf(utxo()), outputs())
        val sig = TxBuilder.signHash(TxBuilder.sighashFor(unsigned, 0, utxo()), spendKey())
        assertEquals(tb()["script_sig"],
            Hex.encode(TxBuilder.p2pkhUnlockingScript(sig, spendKey().pubKey)))
    }

    @Test
    fun the_signed_transaction_and_txid_match_bitcoinx() {
        val unsigned = TxBuilder.buildUnsigned(listOf(utxo()), outputs())
        val signed = TxBuilder.signP2pkh(unsigned, listOf(utxo()), listOf(spendKey()))
        assertEquals(tb()["raw_tx_hex"], signed.toHex())
        assertEquals(tb()["txid"], signed.txidHex())
    }

    @Test
    fun the_p2pkh_script_matches_the_utxos_own_script() {
        // p2pkhScript(pubkey) must reproduce the script the vector's UTXO is locked with.
        assertEquals(utxoVec()["script_pubkey"],
            Hex.encode(TxBuilder.p2pkhScript(Hex.decode(tb()["spend_pubkey"] as String))))
    }

    // ── coin selection + fee ─────────────────────────────────────────────────────────────────────

    /** A coin of its own key (its own 25-byte script), so each is a group of one in BRC-221's selection. */
    private fun coin(v: Long, n: Int) = TxBuilder.Utxo("%064x".format(n), 0, v, ByteArray(25) { n.toByte() })

    @Test
    fun selection_covers_the_amount_plus_fee_and_returns_change() {
        val s = TxBuilder.selectCoins(listOf(coin(100_000, 1)), sendSats = 60_000)
        assertEquals(1, s.utxos.size)
        assertEquals(100_000, s.inputTotalSats)
        // inputs = send + fee + change, exactly — no satoshis invented or lost
        assertEquals(s.inputTotalSats, 60_000 + s.feeSats + s.changeSats)
        assertTrue(s.feeSats > 0)
    }

    @Test
    fun selection_prefers_one_coin_that_covers_it() {
        // BRC-221 with its privacy objective: an input past the first costs more than any change here.
        val s = TxBuilder.selectCoins(listOf(coin(10_000, 1), coin(90_000, 2), coin(50_000, 3)),
            sendSats = 60_000)
        assertEquals(1, s.utxos.size)          // the 90k alone covers it, with change under 1.5x the payment
        assertEquals(90_000, s.utxos.first().valueSats)
    }

    @Test
    fun selection_accumulates_several_coins_when_needed() {
        val s = TxBuilder.selectCoins(listOf(coin(30_000, 1), coin(30_000, 2), coin(30_000, 3)),
            sendSats = 70_000)
        assertEquals(3, s.utxos.size)
        assertEquals(s.inputTotalSats, 70_000 + s.feeSats + s.changeSats)
    }

    @Test
    fun dust_change_is_folded_into_the_fee_instead_of_a_dust_output() {
        // Ask for almost the whole coin so the change would be tiny.
        val fee2 = TxBuilder.feeFor(1, 2)
        val send = 100_000 - fee2 - 5           // change would be 5 sats
        val s = TxBuilder.selectCoins(listOf(coin(100_000, 1)), sendSats = send,
            dustThresholdSats = 100)
        assertEquals(0, s.changeSats)           // no dust output
        assertEquals(s.inputTotalSats, send + s.feeSats)
    }

    @Test
    fun insufficient_funds_is_refused_not_under_funded() {
        assertFailsWith<TxBuilder.InsufficientFunds> {
            TxBuilder.selectCoins(listOf(coin(1_000, 1)), sendSats = 60_000)
        }
    }

    // ── coins that may carry an ordinal ──────────────────────────────────────────────────────────

    private val p2pkh = byteArrayOf(0x76, 0xa9.toByte(), 0x14) + ByteArray(20) { 0x11 } +
        byteArrayOf(0x88.toByte(), 0xac.toByte())

    /** A P2PKH lock followed by an inscription envelope: OP_FALSE OP_IF "ord" OP_ENDIF. */
    private val inscribed = p2pkh + byteArrayOf(0x00, 0x63, 0x03, 'o'.code.toByte(), 'r'.code.toByte(),
        'd'.code.toByte(), 0x68)

    private fun coin(v: Long, n: Int, script: ByteArray) = TxBuilder.Utxo("%064x".format(n), 0, v, script)

    @Test
    fun a_coin_of_one_satoshi_or_under_an_inscribed_lock_may_carry_an_ordinal() {
        assertTrue(TxBuilder.mayCarryAnOrdinal(coin(1, 1, p2pkh)))
        assertTrue(TxBuilder.mayCarryAnOrdinal(coin(5_000, 2, inscribed)))
        assertTrue(!TxBuilder.mayCarryAnOrdinal(coin(5_000, 3, p2pkh)))
        // A lock that holds no P2PKH lock (bare 1-of-1 multisig here) is not an inscription.
        val multisig = byteArrayOf(0x51, 0x21) + ByteArray(33) { 0x02 } + byteArrayOf(0x51, 0xae.toByte())
        assertTrue(!TxBuilder.mayCarryAnOrdinal(coin(5_000, 4, multisig)))
    }

    @Test
    fun selection_never_spends_a_coin_that_may_carry_an_ordinal() {
        val ordinary = coin(100_000, 3, p2pkh)
        val s = TxBuilder.selectCoins(
            listOf(coin(1, 1, p2pkh), coin(200_000, 2, inscribed), ordinary), sendSats = 60_000)
        assertEquals(listOf(ordinary), s.utxos)
        // Kept coins do not count toward the funds either.
        assertFailsWith<TxBuilder.InsufficientFunds> {
            TxBuilder.selectCoins(listOf(coin(1, 1, p2pkh), coin(200_000, 2, inscribed)), sendSats = 60_000)
        }
    }

    @Test
    fun a_change_of_one_satoshi_goes_to_the_fee() {
        // The wallet's own change must never look like a kept coin.
        val send = 100_000 - TxBuilder.feeFor(1, 2) - 1   // change would be 1 sat
        val s = TxBuilder.selectCoins(listOf(coin(100_000, 1, p2pkh)), sendSats = send)
        assertEquals(0, s.changeSats)
        assertEquals(s.inputTotalSats, send + s.feeSats)
    }

    @Test
    fun the_builder_refuses_a_hand_picked_coin_that_may_carry_an_ordinal() {
        val out = listOf(TxBuilder.Output(p2pkh, 500))
        for (kept in listOf(coin(1, 1, p2pkh), coin(5_000, 2, inscribed))) {
            val e = assertFailsWith<IllegalArgumentException> { TxBuilder.buildUnsigned(listOf(kept), out) }
            assertTrue("may carry a 1Sat Ordinal" in e.message.orEmpty())
        }
        TxBuilder.buildUnsigned(listOf(coin(5_000, 3, p2pkh)), out)   // an ordinary coin still builds
    }

    @Test
    fun the_fee_rises_with_size_and_is_rounded_up() {
        assertTrue(TxBuilder.feeFor(2, 2) > TxBuilder.feeFor(1, 2))
        assertTrue(TxBuilder.feeFor(1, 2) > TxBuilder.feeFor(1, 1))
        // never rounds down to zero for a real tx
        assertTrue(TxBuilder.feeFor(1, 1, feePerKb = 1) >= 1)
    }

    @Test
    fun a_spend_with_no_inputs_or_no_outputs_is_refused() {
        assertFailsWith<IllegalArgumentException> {
            TxBuilder.buildUnsigned(emptyList(), outputs())
        }
        assertFailsWith<IllegalArgumentException> {
            TxBuilder.buildUnsigned(listOf(utxo()), emptyList())
        }
    }

    // ── plumbing ─────────────────────────────────────────────────────────────────────────────────

    private fun loadVectors(): Map<String, Any?> {
        val text = this::class.java.getResourceAsStream("/vectors.json")!!
            .readBytes().toString(Charsets.UTF_8)
        @Suppress("UNCHECKED_CAST")
        return JsonReader.parseObject(text)
    }
}

class TxBuilderSelectionKeysTest {
    @Test
    fun a_keys_coins_are_spent_together_and_the_secret_keeps_it_order_independent() {
        val a = ByteArray(25) { 1 }
        val b = ByteArray(25) { 2 }
        val coins = listOf(TxBuilder.Utxo("%064x".format(1), 0, 30_000, a), TxBuilder.Utxo("%064x".format(2), 0, 30_000, a),
            TxBuilder.Utxo("%064x".format(3), 0, 100_000, b))
        val secret = ByteArray(32) { it.toByte() }
        val s = TxBuilder.selectCoins(coins, sendSats = 20_000, walletSecret = secret)
        // Either key alone covers it; whichever is chosen is chosen whole.
        val scripts = s.utxos.map { Hex.encode(it.scriptPubKey) }.toSet()
        assertEquals(1, scripts.size)
        if (scripts.single() == Hex.encode(a)) assertEquals(2, s.utxos.size)
        for (order in listOf(listOf(2, 1, 0), listOf(1, 2, 0), listOf(0, 2, 1))) {
            val again = TxBuilder.selectCoins(order.map { coins[it] }, sendSats = 20_000, walletSecret = secret)
            assertEquals(s.utxos.map { it.txidHex }, again.utxos.map { it.txidHex })
        }
    }
}
