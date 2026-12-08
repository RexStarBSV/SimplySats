// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * What a scan keeps of a transaction too long to hold: its length, the outputs that pay the scripts asked about and the inputs
 * whose parent is one of the txids listed in the pass, each at its real position. Every other input and output reads as a blank
 * (an output of no value and no script, an input from a made-up outpoint), so counts and positions are the real ones and the
 * blanks match nothing the wallet owns. The bytes were hashed to the txid while they streamed past and are not kept: it cannot be
 * serialised, relayed or put in a BEEF ([whole] is false). [ownedAtRead] and [listedAtRead] say what was looked for: a later pass
 * that asks about more scripts, or lists a transaction since that could be a parent of this one, must read it again ([covers]).
 */
class SparseTx(
    version: Long, inputCount: Long, outputCount: Long, locktime: Long,
    inputs: Map<Long, Input>, outputs: Map<Long, Output>,
    override val sizeBytes: Int, val txid: String,
    private val ownedAtRead: Set<String>, private val listedAtRead: Set<String>,
    /** Outputs to the account's scripts that were left out (the smallest, past the most a summary keeps), and what they add up to. */
    val droppedOutputs: Int = 0, val droppedSats: Long = 0,
) : Tx(version, Blanks(inputCount, inputs, BLANK_INPUT), Blanks(outputCount, outputs, BLANK_OUTPUT), locktime) {
    private val kept = inputs.size + outputs.size

    /** How many inputs and outputs this summary holds. */
    val keptCount: Int get() = kept

    override val heldBytes: Int get() = 128 + kept * 96
    override val whole: Boolean get() = false
    override fun serialize(): ByteArray = throw IllegalStateException("the bytes of a long transaction are not kept")
    override fun txidHex(): String = txid

    /** True when a read for [owned] scripts (hex) and [listed] txids would find in this what this holds: nothing newer is asked. */
    fun covers(owned: Set<String>, listed: Set<String>, heights: Map<String, Int> = emptyMap()): Boolean {
        if (!ownedAtRead.containsAll(owned)) return false
        val mine = heights[txid] ?: 0
        for (t in listed) {
            if (t in listedAtRead) continue
            // a transaction listed since can only be spent by this one if it is mined at or below this one's height (any, while this one is in the mempool)
            val h = heights[t] ?: return false
            if (mine <= 0 || h in 1..mine) return false
        }
        return true
    }

    /** A list of [size] entries of which only [real] are not [blank]: no memory for the blanks. */
    private class Blanks<T>(override val size: Int, private val real: Map<Long, T>, private val blank: T) : AbstractList<T>() {
        constructor(size: Long, real: Map<Long, T>, blank: T) : this(size.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), real, blank)
        override fun get(index: Int): T = real[index.toLong()] ?: blank
    }

    private companion object {
        val BLANK_INPUT = Input(ByteArray(32) { 1 }, 0, ByteArray(0), 0)
        val BLANK_OUTPUT = Output(0, ByteArray(0))
    }
}
