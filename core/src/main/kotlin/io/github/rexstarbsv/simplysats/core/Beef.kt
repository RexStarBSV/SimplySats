// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * BRC-62 BEEF (Background Evaluation Extended Format), the envelope a payment is handed over in: its raw
 * transaction(s) plus the BUMP merkle proofs that anchor them to blocks. The app builds it ([build], by
 * [PaymentBeef]); [parse] and [verifyTxInclusion] read one back and are used by the tests that check what was built.
 *
 * Wire: u32 version magic, varint BUMP count, the BUMPs (BRC-74, no length
 * prefix, self-delimiting), varint tx count, then per tx a raw transaction followed by a has-BUMP
 * byte (0x01 → a varint BUMP index; 0x00 → no proof, an ancestor). V2 puts the bump index BEFORE the
 * rawtx and allows txid-only refs; only the raw+proof V1/V2 forms carry a verifiable tx here.
 */
object Beef {
    const val MAGIC_LEGACY_V1 = 0x0100BEEFL   // our historical on-wire form (ef be 00 01)
    const val MAGIC_V1 = 0xEFBE0001L          // standard BRC-62 V1 (01 00 be ef)
    const val MAGIC_V2 = 0xEFBE0002L          // standard V2 (a common SDK default)

    class BeefError(message: String) : Exception(message)

    /** One transaction in the envelope. [bumpIndex] is null when the tx carries no proof (an ancestor). */
    data class Entry(val rawTx: ByteArray, val txid: String, val bumpIndex: Int?)

    data class Envelope(val version: Long, val bumps: List<Bump.Path>, val txs: List<Entry>) {
        /** The txs that carry a merkle proof, the ones inclusion can be checked for. */
        val provenTxs: List<Entry> get() = txs.filter { it.bumpIndex != null }
    }

    fun parse(bytes: ByteArray): Envelope {
        val r = WireReader(bytes)
        val version = r.u32le()
        if (version != MAGIC_LEGACY_V1 && version != MAGIC_V1 && version != MAGIC_V2) {
            throw BeefError("not a BEEF envelope (unknown version magic 0x%08x)".format(version))
        }
        val v2 = version == MAGIC_V2
        val nBumps = r.varint().toInt()
        require(nBumps in 0..100_000) { "unreasonable BUMP count" }
        val bumps = (0 until nBumps).map { Bump.parse(r) }

        val nTx = r.varint().toInt()
        require(nTx in 0..1_000_000) { "unreasonable tx count" }
        val txs = ArrayList<Entry>(nTx)
        repeat(nTx) {
            if (v2) {
                // V2: format byte, then (per format) an optional bump index, then the rawtx.
                val format = r.u8()
                val bumpIndex = if (format == 1 || format == 2) r.varint().toInt() else null
                if (format == 2) {
                    // txid-only reference (no rawtx), recorded but not verifiable here.
                    val txid = Hex.encode(r.bytes(32).reversedArray())
                    txs.add(Entry(ByteArray(0), txid, bumpIndex))
                } else {
                    val (raw, txid) = readRawTx(r)
                    txs.add(Entry(raw, txid, bumpIndex))
                }
            } else {
                val (raw, txid) = readRawTx(r)
                val hasBump = r.u8()
                val bumpIndex = if (hasBump == 1) r.varint().toInt() else null
                txs.add(Entry(raw, txid, bumpIndex))
            }
        }
        return Envelope(version, bumps, txs)
    }

    /**
     * Serialize an envelope back to its BEEF wire form, the exact inverse of [parse] (V1 / legacy and
     * V2). Used to build the BEEF that packages a sent payment for offline SPV verification.
     */
    fun build(env: Envelope): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(LE.u32(env.version))
        out.write(LE.varint(env.bumps.size.toLong()))
        for (b in env.bumps) out.write(Bump.build(b))
        out.write(LE.varint(env.txs.size.toLong()))
        val v2 = env.version == MAGIC_V2
        for (tx in env.txs) {
            if (v2) {
                when {
                    tx.rawTx.isEmpty() -> {                         // format 2: txid-only reference
                        out.write(2)
                        out.write(LE.varint((tx.bumpIndex ?: error("a txid-only BEEF entry needs a bump index")).toLong()))
                        out.write(Hex.decode(tx.txid).reversedArray())   // internal byte order
                    }
                    tx.bumpIndex != null -> {                      // format 1: bump index, then rawtx
                        out.write(1); out.write(LE.varint(tx.bumpIndex.toLong())); out.write(tx.rawTx)
                    }
                    else -> { out.write(0); out.write(tx.rawTx) }  // format 0: rawtx, no proof
                }
            } else {
                out.write(tx.rawTx)
                if (tx.bumpIndex != null) { out.write(1); out.write(LE.varint(tx.bumpIndex.toLong())) } else out.write(0)
            }
        }
        return out.toByteArray()
    }

    /**
     * Verify that [displayTxid] is present in [env] with a proof that binds it to [header] (which the
     * caller resolved from the proof's block height against the accepted [HeaderStore]). This is the
     * inclusion check for one payment tx. A 64-byte transaction is never proven (the 64-byte leaf,
     * [Tx.MERKLE_AMBIGUOUS_SIZE]); a txid-only entry proves its txid, not any bytes.
     */
    fun verifyTxInclusion(env: Envelope, displayTxid: String, header: BlockHeader): Boolean {
        val entry = env.txs.firstOrNull { it.txid == displayTxid && it.bumpIndex != null } ?: return false
        // The 64-byte leaf (CVE-2017-12842 class): its txid may be an inner node the BUMP folds up from.
        if (entry.rawTx.size == Tx.MERKLE_AMBIGUOUS_SIZE) return false
        val bump = env.bumps.getOrNull(entry.bumpIndex!!) ?: return false
        return Bump.verifyInclusion(bump, displayTxid, header)
    }

    // ── raw-tx walk: advance past one transaction and return its bytes + txid ─────────────────────

    private fun readRawTx(r: WireReader): Pair<ByteArray, String> {
        val start = r.pos
        r.skip(4)                                   // version
        val nIn = r.varint()
        repeat(nIn.toInt()) {
            r.skip(36)                              // prevHash(32) + prevIndex(4)
            r.skip(r.varint().toInt())              // scriptSig
            r.skip(4)                               // sequence
        }
        val nOut = r.varint()
        repeat(nOut.toInt()) {
            r.skip(8)                               // value
            r.skip(r.varint().toInt())              // scriptPubKey
        }
        r.skip(4)                                   // locktime
        val raw = r.slice(start, r.pos)
        return raw to Hex.encode(sha256d(raw).reversedArray())
    }

    private fun sha256d(b: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(md.digest(b))
    }
}
