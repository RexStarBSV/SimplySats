// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Beef
import io.github.rexstarbsv.simplysats.core.Bump
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Tsc
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan

/**
 * The BEEF (BRC-62) of a payment, built from what the wallet already holds. A payment spends proven coins only, so every
 * input's ancestry ends at once: each parent transaction comes with the merkle proof (as a BUMP, BRC-74) that folded for it
 * at a header this wallet holds, and the payment follows them, unproven. It is built only when every parent has its
 * proof, the proof folds again now to the header held at its height, and the BUMP binds the parent's txid to that root;
 * otherwise it is not built (null) and the caller sends the raw transaction instead. Nothing is fetched here.
 */
object PaymentBeef {
    /** A BEEF larger than this is not sent. */
    const val MAX_BYTES = 2 * 1024 * 1024

    /** True when every parent in [txids] has a proof that folds now, so [build] would not give up on a parent. */
    fun canProve(txids: Collection<String>, held: (String) -> WatchOnlyScan.HeldProof?, header: (Int) -> BlockHeader?): Boolean =
        txids.distinct().all { proven(it, held, header) != null }

    private fun proven(txid: String, held: (String) -> WatchOnlyScan.HeldProof?, header: (Int) -> BlockHeader?): Pair<WatchOnlyScan.HeldProof, Bump.Path>? {
        val h = held(txid) ?: return null
        if (h.tx.txidHex() != txid) return null
        if (h.tx.serialize().size == Tx.MERKLE_AMBIGUOUS_SIZE) return null
        val block = header(h.height) ?: return null
        if (!Tsc.verify(txid, h.proof, block)) return null
        val bump = try { Bump.fromTsc(txid, h.proof, h.height.toLong()) } catch (e: IllegalArgumentException) { return null }
        if (!Bump.verifyInclusion(bump, txid, block)) return null
        return h to bump
    }

    fun build(payment: Tx, held: (String) -> WatchOnlyScan.HeldProof?, header: (Int) -> BlockHeader?): ByteArray? {
        val parents = payment.inputs.map { Hex.encode(it.prevHash.reversedArray()) }.distinct().sorted()
        val bumps = ArrayList<Bump.Path>()
        val entries = ArrayList<Beef.Entry>()
        for (txid in parents) {
            val (h, bump) = proven(txid, held, header) ?: return null
            entries += Beef.Entry(h.tx.serialize(), txid, bumps.size)
            bumps += bump
        }
        val raw = payment.serialize()
        entries += Beef.Entry(raw, payment.txidHex(), null)
        val out = Beef.build(Beef.Envelope(Beef.MAGIC_V1, bumps, entries))
        return if (out.size <= MAX_BYTES) out else null
    }
}
