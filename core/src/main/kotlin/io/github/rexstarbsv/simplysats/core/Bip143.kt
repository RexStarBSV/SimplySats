// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.MessageDigest

/**
 * BIP143 sighash preimage (BSV: SIGHASH_ALL | SIGHASH_FORKID = 0x41). Returns the 32-byte digest
 * that ECDSA signs, identical to bitcoinx `tx.signature_hash(index, value, script, 0x41)`.
 *
 * For SIGHASH_ALL (no ANYONECANPAY / SINGLE / NONE) the prevouts/sequence/outputs hashes cover the
 * whole transaction:
 *   preimage = version(4) || sha256d(prevouts) || sha256d(sequences) || outpoint(36) ||
 *              varbytes(scriptCode) || value(8) || sequence(4) || sha256d(outputs) ||
 *              locktime(4) || sighashType(4)
 *   sighash  = sha256d(preimage)
 */
object Bip143 {
    const val SIGHASH_ALL_FORKID = 0x41L

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun sha256d(b: ByteArray) = sha256(sha256(b))

    fun sighash(tx: Tx, index: Int, value: Long, scriptCode: ByteArray,
                flag: Long = SIGHASH_ALL_FORKID): ByteArray = sha256d(preimage(tx, index, value, scriptCode, flag))

    /** The BIP143 (FORKID) preimage itself, unhashed. */
    fun preimage(tx: Tx, index: Int, value: Long, scriptCode: ByteArray,
                 flag: Long = SIGHASH_ALL_FORKID): ByteArray {
        val prevouts = concat(tx.inputs.map { it.prevHash + LE.u32(it.prevIndex) })
        val sequences = concat(tx.inputs.map { LE.u32(it.sequence) })
        val outputs = concat(tx.outputs.map { LE.i64(it.value) + LE.varbytes(it.script) })

        val inp = tx.inputs[index]
        val preimage = concat(listOf(
            LE.u32(tx.version),
            sha256d(prevouts),
            sha256d(sequences),
            inp.prevHash + LE.u32(inp.prevIndex),
            LE.varbytes(scriptCode),
            LE.i64(value),
            LE.u32(inp.sequence),
            sha256d(outputs),
            LE.u32(tx.locktime),
            LE.u32(flag),
        ))
        return preimage
    }

    private fun concat(parts: List<ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }
}
