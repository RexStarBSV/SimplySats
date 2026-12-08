// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.IOException

/**
 * The pre-broadcast gate: nothing leaves the phone until it has checked it itself. A refusal is [Refused]:
 * nothing was sent, and every caller gives the coins back.
 *
 * What it checks, in order:
 *  1. THE COINS: one known coin (value and locking script) per input, each within the 21 million coins, and no coin
 *     spent twice. The caller passes the coins it spends: the wallet's own (from its scan), or a payment's proven
 *     parents (from its BEEF). A transaction without them is never sent.
 *  2. THE SCRIPTS AND SIGNATURES, on every input. The phone's core has no script interpreter, so this checks the
 *     one lock the phone builds and accepts: P2PKH. The unlocking script must be exactly a signature and a public
 *     key (two direct pushes); the key a valid encoding that hashes to the coin's hash160; the signature strict DER
 *     with a low S, of type ALL|FORKID, and it must verify over the BIP143 (FORKID) sighash with the coin's value
 *     and script. An input whose coin is NOT P2PKH, or whose signature has another sighash type, is REFUSED: this
 *     phone cannot run it, so it does not send it. Version 2 transactions are held to the same shape, although
 *     Chronicle relaxes some of these rules for them: a refusal here sends nothing.
 *  3. THE FEE, read from the coins and the outputs, through [FeePolicy.checkFee]: the hard caps, always.
 */
object PreBroadcast {

    /** The step that refused. */
    enum class Check { UNREADABLE, COIN, SCRIPT, SIGNATURE, FEE }

    /**
     * The phone's own check refused the transaction: NOTHING was sent. [check] names the step, [inputIndex] the
     * input where there is one, [feeReason] the cap for a [Check.FEE] refusal. The message is English, for the log;
     * the app shows a translated sentence chosen by [check].
     */
    class Refused(val check: Check, val inputIndex: Int?, detail: String, val feeReason: FeePolicy.Reason? = null) :
        IOException("the transaction was not sent: it failed the wallet's own check before sending: $detail")

    /** What the gate checked: the inputs, the signatures verified, and the fee and size it judged. */
    data class Report(val inputs: Int, val signatures: Int, val fee: Long, val size: Int)

    /**
     * Check [tx], spending [coins] (one per input, in input order), before it is sent; throw [Refused] on any failure.
     */
    fun check(tx: Tx, coins: List<ExtendedFormat.Coin>): Report {
        val raw = try { tx.serialize() } catch (e: Exception) {
            throw Refused(Check.UNREADABLE, null, "it could not be serialised (${e.javaClass.simpleName})")
        }
        if (tx.inputs.isEmpty()) throw Refused(Check.UNREADABLE, null, "it has no inputs")
        if (tx.outputs.isEmpty()) throw Refused(Check.UNREADABLE, null, "it has no outputs")

        // 1. The coins.
        if (coins.size != tx.inputs.size) {
            throw Refused(Check.COIN, null, "the wallet does not know the coin every input spends, so it cannot check it " +
                "(${coins.size} coins for ${tx.inputs.size} inputs)")
        }
        val seen = HashSet<String>()
        var valueIn = 0L
        for ((i, input) in tx.inputs.withIndex()) {
            if (!seen.add(Hex.encode(input.prevHash) + ":" + input.prevIndex)) {
                throw Refused(Check.COIN, i, "input $i spends a coin another input spends")
            }
            val value = coins[i].valueSats
            if (value !in 0..ExtendedFormat.MAX_SATS) throw Refused(Check.COIN, i, "input $i's coin has a value out of range")
            valueIn += value
            if (valueIn > ExtendedFormat.MAX_SATS) throw Refused(Check.COIN, i, "the coins add up to more coins than there are")
        }
        var valueOut = 0L
        for (o in tx.outputs) {
            if (o.value !in 0..ExtendedFormat.MAX_SATS) throw Refused(Check.UNREADABLE, null, "an output's value is out of range")
            valueOut += o.value
            if (valueOut > ExtendedFormat.MAX_SATS) throw Refused(Check.UNREADABLE, null, "the outputs add up to more coins than there are")
        }

        // 2. Every input's script and signature.
        for (i in tx.inputs.indices) {
            checkP2pkhInput(tx, i, coins[i])
        }

        // 3. The fee, from the coins and the outputs.
        val fee = valueIn - valueOut
        try {
            FeePolicy.checkFee(fee, raw.size)
        } catch (e: FeePolicy.FeeRefused) {
            throw Refused(Check.FEE, null, e.message ?: "the fee", e.reason)
        }
        return Report(tx.inputs.size, tx.inputs.size, fee, raw.size)
    }

    private fun checkP2pkhInput(tx: Tx, index: Int, coin: ExtendedFormat.Coin) {
        val lock = coin.lockingScript
        if (!isP2pkh(lock)) {
            throw Refused(Check.SCRIPT, index, "input $index spends a coin whose script this phone cannot run " +
                "(it checks P2PKH only)")
        }
        val pushes = directPushes(tx.inputs[index].script)
        if (pushes == null || pushes.size != 2) {
            throw Refused(Check.SCRIPT, index, "input $index is not signed as a P2PKH coin needs (a signature and a public key)")
        }
        val (sigWithType, pubkey) = pushes
        val strictKey = (pubkey.size == 33 && (pubkey[0] == 0x02.toByte() || pubkey[0] == 0x03.toByte())) ||
            (pubkey.size == 65 && pubkey[0] == 0x04.toByte())
        if (!strictKey) throw Refused(Check.SCRIPT, index, "input $index's public key is not a valid public key encoding")
        if (!Address.hash160(pubkey).contentEquals(lock.copyOfRange(3, 23))) {
            throw Refused(Check.SCRIPT, index, "input $index's public key is not the key of the coin it spends")
        }
        val type = sigWithType.last().toLong() and 0xffL
        if (type != Bip143.SIGHASH_ALL_FORKID) {
            throw Refused(Check.SIGNATURE, index, "input $index's signature is of a type this phone cannot check")
        }
        val der = sigWithType.copyOfRange(0, sigWithType.size - 1)
        val digest = Bip143.sighash(tx, index, coin.valueSats, lock, type)
        if (!Secp256k1.verifyDerStrict(pubkey, digest, der)) {
            throw Refused(Check.SIGNATURE, index, "input $index's signature does not verify for the coin it spends")
        }
    }

    /** OP_DUP OP_HASH160 PUSH(20) <hash160> OP_EQUALVERIFY OP_CHECKSIG, exactly. */
    internal fun isP2pkh(script: ByteArray): Boolean =
        script.size == 25 && script[0] == 0x76.toByte() && script[1] == 0xa9.toByte() && script[2] == 0x14.toByte() &&
            script[23] == 0x88.toByte() && script[24] == 0xac.toByte()

    /** [script] read as direct pushes only (opcodes 0x01..0x4b), or null if it holds anything else. */
    private fun directPushes(script: ByteArray): List<ByteArray>? {
        if (script.isEmpty()) return null
        val out = ArrayList<ByteArray>()
        var pos = 0
        while (pos < script.size) {
            val n = script[pos].toInt() and 0xff
            if (n !in 1..0x4b || n > script.size - pos - 1) return null
            out.add(script.copyOfRange(pos + 1, pos + 1 + n))
            pos += 1 + n
        }
        return out
    }
}
