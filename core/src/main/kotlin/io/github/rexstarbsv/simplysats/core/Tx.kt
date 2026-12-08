// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * Minimal transaction parsing, just enough to compute the BIP143 sighash and derive the true
 * output summary. Parses the STANDARD bitcoin serialisation (version | vin | vout | locktime);
 * scriptSig contents are irrelevant to the sighash (the committed script is the input's script
 * code), so placeholder unlocking scripts in an incomplete tx do not matter here.
 */
open class Tx(
    val version: Long,
    val inputs: List<Input>,
    val outputs: List<Output>,
    val locktime: Long,
) {
    class Input(val prevHash: ByteArray, val prevIndex: Long, val script: ByteArray, val sequence: Long)
    class Output(val value: Long, val script: ByteArray)

    /**
     * The standard bitcoin serialisation, the exact bytes that are broadcast and that the txid
     * hashes. Round-trips [parse]: `parse(hex).serialize()` reproduces the input byte-for-byte.
     */
    open fun serialize(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(LE.u32(version))
        out.write(LE.varint(inputs.size.toLong()))
        for (i in inputs) {
            out.write(i.prevHash)
            out.write(LE.u32(i.prevIndex))
            out.write(LE.varbytes(i.script))
            out.write(LE.u32(i.sequence))
        }
        out.write(LE.varint(outputs.size.toLong()))
        for (o in outputs) {
            out.write(LE.i64(o.value))
            out.write(LE.varbytes(o.script))
        }
        out.write(LE.u32(locktime))
        return out.toByteArray()
    }

    /** The length of the serialisation in bytes. */
    open val sizeBytes: Int get() = serialize().size

    /** What holding this object costs in memory, for a pass's held-bytes cap: the serialisation, unless only a summary of it is held. */
    open val heldBytes: Int get() = sizeBytes

    /** False for a [SparseTx]: its bytes were read once and are not kept, so nothing can serialise, relay or prove it from here. */
    open val whole: Boolean get() = true

    fun toHex(): String = Hex.encode(serialize())

    /** The DISPLAY txid (big-endian hex), sha256d of the serialisation, reversed. */
    open fun txidHex(): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return Hex.encode(md.digest(md.digest(serialize())).reversedArray())
    }

    /** A copy with input [index]'s unlocking script replaced, how signing fills each slot. */
    fun withInputScript(index: Int, script: ByteArray): Tx {
        val ins = inputs.toMutableList()
        val old = ins[index]
        ins[index] = Input(old.prevHash, old.prevIndex, script, old.sequence)
        return Tx(version, ins, outputs, locktime)
    }

    class TxError(message: String) : Exception(message)

    companion object {
        /** No coin, and no output, holds more than the 21 million coins there are. */
        const val MAX_SATS = 21_000_000L * 100_000_000L

        /**
         * The one transaction size a merkle proof never anchors: 64 bytes, an inner node's two children.
         * A header does not say how tall its block's tree is, so a 64-byte "transaction" whose bytes are
         * two sibling inner nodes L ‖ R has their parent, a real inner node, as its txid, and a path
         * from there folds to the real root (the 64-byte leaf, the CVE-2017-12842 class: a miner can
         * grind L ‖ R into a transaction anyone can spend). [readsAsWhole] guards the other direction,
         * a folded pair read as a transaction; this is the leaf's guard, checked wherever a proof would
         * anchor a transaction's bytes.
         */
        const val MERKLE_AMBIGUOUS_SIZE = 64

        /**
         * Read [raw] as one whole transaction, for bytes from a backend: every count
         * and length held to what the bytes can hold (by division, so no product can wrap), every
         * count in the one encoding consensus accepts, every value and their total in range, and
         * nothing left over, so a transaction is the bytes its txid hashes. Throws [TxError], never
         * anything else.
         */
        fun parseExact(raw: ByteArray): Tx = read(raw, shortestCounts = true)

        /**
         * Whether [raw] reads as one whole transaction, for the merkle guard ([Tsc.root]): the reading of
         * [parseExact], but lenient about a count written in a longer form than it needs. A guard refuses
         * what some node might take as a transaction, and refusing one more pair costs about 2^-60 a
         * level, where missing one costs a false proof.
         */
        fun readsAsWhole(raw: ByteArray): Boolean = try {
            read(raw, shortestCounts = false)
            true
        } catch (e: TxError) {
            false
        }

        private fun read(raw: ByteArray, shortestCounts: Boolean): Tx {
            var pos = 0
            fun need(n: Long) { if (n < 0 || n > raw.size - pos) throw TxError("the transaction ends early") }
            fun take(n: Int): ByteArray { need(n.toLong()); return raw.copyOfRange(pos, pos + n).also { pos += n } }
            fun le(n: Int): Long {
                need(n.toLong())
                var v = 0L
                for (i in 0 until n) v = v or ((raw[pos + i].toLong() and 0xffL) shl (8 * i))
                pos += n
                return v
            }
            fun varint(): Long {
                val (v, least) = when (val first = le(1)) {
                    0xfdL -> le(2) to 0xfdL
                    0xfeL -> le(4) to 0x10000L
                    0xffL -> le(8) to 0x100000000L
                    else -> return first
                }
                if (v < 0) throw TxError("a count is out of range")
                if (shortestCounts && v < least) throw TxError("a count is not in its shortest form")
                return v
            }
            fun room(count: Long, each: Int) { if (count > (raw.size - pos) / each) throw TxError("the transaction ends early") }
            val version = le(4)
            val nIn = varint()
            room(nIn, 41)                                               // an input is at least 41 bytes
            if (nIn == 0L) throw TxError("a transaction has at least one input")
            val inputs = ArrayList<Input>(nIn.toInt())
            repeat(nIn.toInt()) {
                val prevHash = take(32)
                val prevIndex = le(4)
                val scriptLen = varint()
                need(scriptLen)
                val script = take(scriptLen.toInt())
                inputs.add(Input(prevHash, prevIndex, script, le(4)))
            }
            val nOut = varint()
            room(nOut, 9)                                               // an output is at least 9 bytes
            if (nOut == 0L) throw TxError("a transaction has at least one output")
            val outputs = ArrayList<Output>(nOut.toInt())
            var total = 0L
            repeat(nOut.toInt()) {
                val value = le(8)
                if (value !in 0..MAX_SATS) throw TxError("an output's value is out of range")
                total += value                                           // both at most 21M coins: no overflow
                if (total > MAX_SATS) throw TxError("the outputs add up to more coins than there are")
                val scriptLen = varint()
                need(scriptLen)
                outputs.add(Output(value, take(scriptLen.toInt())))
            }
            val locktime = le(4)
            if (pos != raw.size) throw TxError("bytes follow the transaction")
            return Tx(version, inputs, outputs, locktime)
        }
    }
}

/** Little-endian encoders shared by the sighash + transaction building. */
object LE {
    fun u32(v: Long): ByteArray = ByteArray(4) { ((v ushr (8 * it)) and 0xffL).toByte() }
    fun i64(v: Long): ByteArray = ByteArray(8) { ((v ushr (8 * it)) and 0xffL).toByte() }
    /** [v] is read as an unsigned 64-bit number: a Long with bit 63 set takes the nine-byte form. */
    fun varint(v: Long): ByteArray = when {
        java.lang.Long.compareUnsigned(v, 0xfdL) < 0 -> byteArrayOf(v.toByte())
        java.lang.Long.compareUnsigned(v, 0xffffL) <= 0 -> byteArrayOf(0xfd.toByte()) + u16(v)
        java.lang.Long.compareUnsigned(v, 0xffffffffL) <= 0 -> byteArrayOf(0xfe.toByte()) + u32(v)
        else -> byteArrayOf(0xff.toByte()) + i64(v)
    }
    fun varbytes(b: ByteArray): ByteArray = varint(b.size.toLong()) + b
    private fun u16(v: Long): ByteArray = ByteArray(2) { ((v ushr (8 * it)) and 0xffL).toByte() }
}
