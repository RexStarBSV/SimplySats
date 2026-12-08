// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Header parsing + PoW + linkage, pinned to REAL BSV mainnet headers (blocks 0-3). Getting the
 * block hash or the bits→target decode wrong would make the wallet accept a chain a node rejects, so
 * these assert exact values against the canonical genesis (hash 000000000019d6…, target
 * 00000000ffff0000…).
 */
class BlockHeaderTest {

    private val vectors: Map<String, Any?> = loadVectors()

    @Suppress("UNCHECKED_CAST")
    private fun hdrVec(): Map<String, Any?> = vectors["headers"] as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun headerRecords(): List<Map<String, Any?>> =
        hdrVec()["headers"] as List<Map<String, Any?>>

    private fun headers(): List<BlockHeader> = headerRecords().map { BlockHeader.fromHex(it["hex"] as String) }

    // ── parsing + hashing against real headers ───────────────────────────────────────────────────

    @Test
    fun every_header_hashes_to_its_canonical_block_hash() {
        for (r in headerRecords()) {
            val h = BlockHeader.fromHex(r["hex"] as String)
            assertEquals(r["hash"], h.hashHex(), "block ${r["height"]} hash")
        }
    }

    @Test
    fun the_genesis_hash_is_the_well_known_constant() {
        assertEquals(
            "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f",
            headers().first().hashHex(),
        )
    }

    @Test
    fun bits_decode_to_the_canonical_genesis_target() {
        val genesis = headers().first()
        val expected = BigInteger(hdrVec()["genesis_target_hex"] as String, 16)
        assertEquals(expected, genesis.target())
        // and the well-known difficulty-1 target shape
        assertEquals(
            BigInteger("00000000ffff0000000000000000000000000000000000000000000000000000", 16),
            genesis.target(),
        )
    }

    @Test
    fun genesis_work_is_difficulty_one() {
        assertEquals(BigInteger(hdrVec()["genesis_work"] as String), headers().first().work())
    }

    @Test
    fun every_real_header_meets_its_proof_of_work() {
        for (h in headers()) assertTrue(h.meetsProofOfWork(), "PoW ${h.hashHex()}")
    }

    // ── linkage ──────────────────────────────────────────────────────────────────────────────────

    @Test
    fun each_header_links_to_the_previous_by_prev_hash() {
        val hs = headers()
        for (i in 1 until hs.size) {
            assertTrue(hs[i].prevHash.contentEquals(hs[i - 1].hash()),
                "block $i does not link to ${i - 1}")
        }
    }

    // ── the chain ────────────────────────────────────────────────────────────────────────────────

    @Test
    fun the_real_headers_accumulate_the_expected_work() {
        assertEquals(BigInteger(hdrVec()["chain_total_work"] as String), headers().fold(BigInteger.ZERO) { a, h -> a + h.work() })
    }

    // ── fail-closed ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun a_tampered_header_fails_proof_of_work() {
        val bad = BlockHeader.fromHex(hdrVec()["pow_fail_hex"] as String)
        assertFalse(bad.meetsProofOfWork())
    }

    @Test
    fun a_wrong_length_header_is_rejected() {
        assertFailsWith<IllegalArgumentException> { BlockHeader(ByteArray(79)) }
        assertFailsWith<IllegalArgumentException> { BlockHeader(ByteArray(81)) }
    }

    // ── plumbing ─────────────────────────────────────────────────────────────────────────────────

    private fun loadVectors(): Map<String, Any?> {
        val text = this::class.java.getResourceAsStream("/vectors.json")!!
            .readBytes().toString(Charsets.UTF_8)
        @Suppress("UNCHECKED_CAST")
        return JsonReader.parseObject(text)
    }
}
