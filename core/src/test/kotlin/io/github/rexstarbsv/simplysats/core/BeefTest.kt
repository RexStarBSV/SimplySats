// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * BRC-62 BEEF envelope parsing + inclusion verification, pinned to a real V1 BEEF (block 170's raw
 * Satoshi→Hal tx + its BUMP) that round-trips through an independent BEEF parser. End-to-end: parse
 * the envelope, walk its raw tx to the right txid, fold its BUMP, and confirm inclusion against the
 * block-170 header — the whole "receive a payment and verify it without asking anyone" path.
 */
class BeefTest {

    private val vectors: Map<String, Any?> = loadVectors()

    @Suppress("UNCHECKED_CAST")
    private fun beef(): Map<String, Any?> = vectors["beef"] as Map<String, Any?>

    private fun envelope() = Beef.parse(Hex.decode(beef()["beef_hex"] as String))
    private fun halTxid() = beef()["txid"] as String

    private fun block170Header(): BlockHeader {
        @Suppress("UNCHECKED_CAST")
        val hex = ((vectors["merkle"] as Map<String, Any?>)["block170"] as Map<String, Any?>)["header_hex"] as String
        return BlockHeader.fromHex(hex)
    }

    // ── parse ────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun the_envelope_parses_to_its_bumps_and_txs() {
        val env = envelope()
        assertEquals(Beef.MAGIC_V1, env.version)
        assertEquals(1, env.bumps.size)
        assertEquals(1, env.txs.size)
        assertEquals(halTxid(), env.txs.first().txid)
        assertEquals(0, env.txs.first().bumpIndex)
    }

    @Test
    fun the_raw_tx_is_walked_to_the_correct_txid() {
        // The txid is computed from the walked raw-tx bytes — a wrong length walk would corrupt it.
        val env = envelope()
        assertEquals(halTxid(), env.txs.first().txid)
        assertEquals(beef()["raw_tx_hex"], Hex.encode(env.txs.first().rawTx))
    }

    // ── build (the inverse of parse) ───────────────────────────────────────────────────────────────

    @Test
    fun build_round_trips_the_v1_fixture_byte_for_byte() {
        // Reproducing the exact BEEF bytes parse read proves build inverts parse (and covers Bump.build,
        // since the fixture's single BUMP must serialize identically).
        val bytes = Hex.decode(beef()["beef_hex"] as String)
        assertEquals(Hex.encode(bytes), Hex.encode(Beef.build(Beef.parse(bytes))))
    }

    @Test
    fun build_round_trips_all_v2_entry_formats() {
        val env1 = envelope()
        val raw = env1.txs.first().rawTx
        val txid = env1.txs.first().txid
        val v2 = Beef.Envelope(
            version = Beef.MAGIC_V2,
            bumps = env1.bumps,
            txs = listOf(
                Beef.Entry(raw, txid, 0),              // format 1: proven rawtx
                Beef.Entry(raw, txid, null),           // format 0: ancestor rawtx, no proof
                Beef.Entry(ByteArray(0), txid, 0),     // format 2: txid-only reference
            ),
        )
        val bytes = Beef.build(v2)
        val reparsed = Beef.parse(bytes)
        assertEquals(Beef.MAGIC_V2, reparsed.version)
        assertEquals(3, reparsed.txs.size)
        assertEquals(Hex.encode(bytes), Hex.encode(Beef.build(reparsed)), "V2 serialization is a fixpoint")
        assertTrue(reparsed.txs[2].rawTx.isEmpty(), "format 2 is txid-only")
        assertEquals(txid, reparsed.txs[2].txid)
        assertEquals(0, reparsed.txs[2].bumpIndex)
    }

    @Test
    fun proven_txs_are_the_ones_carrying_a_bump() {
        assertEquals(1, envelope().provenTxs.size)
    }

    // ── inclusion (end to end) ───────────────────────────────────────────────────────────────────

    @Test
    fun the_payment_verifies_against_the_block_170_header() {
        assertTrue(Beef.verifyTxInclusion(envelope(), halTxid(), block170Header()))
    }

    // ── fail-closed ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun a_tx_not_in_the_envelope_does_not_verify() {
        assertFalse(Beef.verifyTxInclusion(envelope(), "00".repeat(32), block170Header()))
    }

    @Test
    fun the_payment_does_not_verify_against_a_different_block() {
        @Suppress("UNCHECKED_CAST")
        val genesis = BlockHeader.fromHex(
            ((vectors["headers"] as Map<String, Any?>)["headers"] as List<Map<String, Any?>>)
                .first()["hex"] as String)
        assertFalse(Beef.verifyTxInclusion(envelope(), halTxid(), genesis))
    }

    @Test
    fun a_bad_magic_is_refused() {
        val bytes = Hex.decode(beef()["beef_hex"] as String).copyOf()
        bytes[0] = 0x00   // corrupt the version magic
        assertFailsWith<Beef.BeefError> { Beef.parse(bytes) }
    }

    @Test
    fun a_truncated_envelope_is_refused() {
        val full = Hex.decode(beef()["beef_hex"] as String)
        var threw = false
        try { Beef.parse(full.copyOfRange(0, full.size - 10)) } catch (e: Exception) { threw = true }
        assertTrue(threw)
    }

    // ── plumbing ─────────────────────────────────────────────────────────────────────────────────

    private fun loadVectors(): Map<String, Any?> {
        val text = this::class.java.getResourceAsStream("/vectors.json")!!
            .readBytes().toString(Charsets.UTF_8)
        @Suppress("UNCHECKED_CAST")
        return JsonReader.parseObject(text)
    }
}
