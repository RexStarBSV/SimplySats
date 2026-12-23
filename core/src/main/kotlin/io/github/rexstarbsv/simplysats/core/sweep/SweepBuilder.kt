// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Bip143
import io.github.rexstarbsv.simplysats.core.ExtendedFormat
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.PreBroadcast
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.TxBuilder
import java.math.BigInteger

/**
 * One transaction that moves every coin it is given to one output: all inputs in, one P2PKH output to the wallet.
 * Pure. The coins are P2PKH coins of keys the user holds (a paper key, or the keys of an old wallet); a coin of 1
 * satoshi or less is never an input (it may carry an ordinal, and is no use as a fee). The fee is the phone's fixed
 * rate on the size of the real transaction, so what the review shows is what is signed. The signed bytes are parsed
 * again and held to [PreBroadcast] and to the reviewed numbers before anything is sent.
 */
object SweepBuilder {
    /** The key that signs one input; [publicKey] is the encoding whose hash the coin's lock holds (33 bytes, or 65 for an uncompressed key). */
    class SigningKey(val privateKey: BigInteger, val publicKey: ByteArray) {
        override fun toString(): String = "SigningKey(hidden)"
    }

    class Input(val utxo: TxBuilder.Utxo, val key: SigningKey)

    /** The reviewed numbers: what comes in, what the network takes, what the wallet gets. */
    class Estimate(val totalSats: Long, val feeSats: Long, val outputSats: Long, val inputCount: Int, val sizeBytes: Int)

    /** The coins do not cover the fee with something left to keep. */
    class TooSmall(val totalSats: Long, val feeSats: Long) : IllegalArgumentException("the coins are too small for the fee")

    class Signed(val tx: Tx, val raw: ByteArray, val coins: List<ExtendedFormat.Coin>, val estimate: Estimate) {
        val txid: String get() = tx.txidHex()
    }

    /** Coins that are never swept: 1 satoshi or less (the same floor the send path keeps clear of, [TxBuilder.mayCarryAnOrdinal]). */
    fun spendable(sats: Long): Boolean = sats > 1L

    fun estimate(inputs: List<Input>, feePerKb: Long = TxBuilder.DEFAULT_FEE_PER_KB): Estimate {
        require(inputs.isNotEmpty()) { "nothing to sweep" }
        require(inputs.all { spendable(it.utxo.valueSats) && it.utxo.valueSats <= ExtendedFormat.MAX_SATS }) { "a coin is not spendable" }
        val total = inputs.sumOf { it.utxo.valueSats }
        require(total <= ExtendedFormat.MAX_SATS) { "more coins than there are" }
        val extra = inputs.count { it.key.publicKey.size == 65 } * 32
        val size = TxBuilder.estimateSizeBytes(inputs.size, 1, extra)
        val fee = (size * feePerKb + 999L) / 1000L
        val out = total - fee
        if (out <= 1L) throw TooSmall(total, fee)
        return Estimate(total, fee, out, inputs.size, size)
    }

    /** How the coins found are moved: one transaction per old address ([KEEP_APART], the default), or all in one ([ONE_PAYMENT]). */
    enum class Mode { KEEP_APART, ONE_PAYMENT }

    /** The coins of one old address: the lock script (hex) names the address. */
    class Group(val key: String, val inputs: List<Input>) {
        val totalSats: Long get() = inputs.sumOf { it.utxo.valueSats }
    }

    /** One transaction of a plan: its inputs and the numbers the review shows for it. */
    class Part(val inputs: List<Input>, val estimate: Estimate)

    /** A group whose coins do not cover their own fee: not swept, reported. */
    class Uncovered(val totalSats: Long, val feeSats: Long, val inputCount: Int)

    /**
     * What a mode makes of the coins. [parts] are the transactions, [uncovered] the groups too small for their own fee
     * (Keep apart only; never merged into another group). Keep apart is one round: every group that covers its fee is a part.
     */
    class Plan(val mode: Mode, val parts: List<Part>, val uncovered: List<Uncovered>) {
        val feeSats: Long get() = parts.sumOf { it.estimate.feeSats }
        val outputSats: Long get() = parts.sumOf { it.estimate.outputSats }
        val totalSats: Long get() = parts.sumOf { it.estimate.totalSats }
        val inputCount: Int get() = parts.sumOf { it.estimate.inputCount }
    }

    /** The inputs grouped by the old address that holds them, in a fixed order (by address, so the plan is the same every time). */
    fun groups(inputs: List<Input>): List<Group> =
        inputs.groupBy { Hex.encode(it.utxo.scriptPubKey) }.toSortedMap().map { (k, v) -> Group(k, v) }

    /**
     * Plans the sweep of [inputs]. [ONE_PAYMENT]: one transaction with every input (throws [TooSmall] as [estimate] does).
     * [KEEP_APART]: one transaction per group that covers its own fee, the biggest first, all in the one round; throws [TooSmall]
     * when no group covers its own fee.
     */
    fun plan(inputs: List<Input>, mode: Mode, feePerKb: Long = TxBuilder.DEFAULT_FEE_PER_KB): Plan {
        require(inputs.isNotEmpty()) { "nothing to sweep" }
        if (mode == Mode.ONE_PAYMENT) return Plan(mode, listOf(Part(inputs, estimate(inputs, feePerKb))), emptyList())
        val covered = ArrayList<Part>()
        val uncovered = ArrayList<Uncovered>()
        for (g in groups(inputs)) {
            try {
                covered += Part(g.inputs, estimate(g.inputs, feePerKb))
            } catch (e: TooSmall) {
                uncovered += Uncovered(e.totalSats, e.feeSats, g.inputs.size)
            }
        }
        if (covered.isEmpty()) {
            val u = uncovered.first()
            throw TooSmall(uncovered.sumOf { it.totalSats }, u.feeSats)
        }
        return Plan(mode, covered.sortedByDescending { it.estimate.outputSats }, uncovered)
    }

    /** Builds, signs and checks the sweep of [inputs] to [destScript]; [expected] (the reviewed numbers) must come out the same. */
    fun sign(inputs: List<Input>, destScript: ByteArray, expected: Estimate? = null, feePerKb: Long = TxBuilder.DEFAULT_FEE_PER_KB): Signed {
        val sorted = inputs.sortedWith(compareBy({ it.utxo.txidHex }, { it.utxo.vout }))
        val est = estimate(sorted, feePerKb)
        if (expected != null) check(est.feeSats == expected.feeSats && est.outputSats == expected.outputSats && est.totalSats == expected.totalSats) {
            "the sweep differs from the one reviewed"
        }
        val unsigned = TxBuilder.buildUnsigned(sorted.map { it.utxo }, listOf(TxBuilder.Output(destScript, est.outputSats)))
        var tx = unsigned
        for ((i, input) in sorted.withIndex()) {
            val hash = Bip143.sighash(unsigned, i, input.utxo.valueSats, input.utxo.scriptPubKey)
            val sig = Secp256k1.signDer(input.key.privateKey, hash) + byteArrayOf(TxBuilder.SIGHASH_FLAG.toByte())
            tx = tx.withInputScript(i, TxBuilder.p2pkhUnlockingScript(sig, input.key.publicKey))
        }
        val raw = tx.serialize()
        val parsed = Tx.parseExact(raw)
        val coins = sorted.map { ExtendedFormat.Coin(it.utxo.valueSats, it.utxo.scriptPubKey) }
        PreBroadcast.check(parsed, coins)
        check(parsed.outputs.size == 1 && parsed.outputs[0].value == est.outputSats && parsed.outputs[0].script.contentEquals(destScript)) {
            "the signed sweep does not pay the reviewed amount to the wallet"
        }
        check(parsed.inputs.size == sorted.size && coins.sumOf { it.valueSats } - parsed.outputs[0].value == est.feeSats) {
            "the signed sweep does not carry the reviewed fee"
        }
        check(Hex.encode(parsed.serialize()) == Hex.encode(raw)) { "the signed bytes do not read back the same" }
        return Signed(parsed, raw, coins, est)
    }
}
