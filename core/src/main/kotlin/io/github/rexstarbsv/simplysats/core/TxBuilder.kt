// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * Building and signing a spend, coin selection, fee, change, assembly, BIP143 sighash, and the
 * P2PKH unlocking scripts. Pure logic: the ONLY parts of spending that need the network are
 * *fetching* the UTXOs and *broadcasting* the result, so everything here is testable offline and is
 * pinned byte-for-byte against bitcoinx.
 */
object TxBuilder {

    const val SIGHASH_FLAG = 0x41

    /** BSV default relay fee, in satoshis per 1000 bytes (0.5 sat/byte). */
    const val DEFAULT_FEE_PER_KB = 500L

    /** An output below this many satoshis is dust: never made as a payment, and a remainder below it goes to the fee. */
    const val DUST_SATS = 546L

    /** A P2PKH input: 32 prevhash + 4 vout + 1 len + ~107 scriptSig + 4 sequence. */
    private const val P2PKH_INPUT_BYTES = 148

    /** A P2PKH output: 8 value + 1 len + 25 script. */
    private const val P2PKH_OUTPUT_BYTES = 34

    data class Utxo(
        val txidHex: String,          // DISPLAY (big-endian) txid
        val vout: Long,
        val valueSats: Long,
        val scriptPubKey: ByteArray,  // also the scriptCode for a P2PKH sighash
    )

    data class Output(val scriptPubKey: ByteArray, val valueSats: Long)

    data class Selection(val utxos: List<Utxo>, val feeSats: Long, val changeSats: Long) {
        val inputTotalSats: Long get() = utxos.sumOf { it.valueSats }
    }

    class InsufficientFunds(message: String) : Exception(message)

    // ── scripts ──────────────────────────────────────────────────────────────────────────────────

    /** The standard P2PKH locking script: OP_DUP OP_HASH160 <h160(pubkey)> OP_EQUALVERIFY OP_CHECKSIG. */
    fun p2pkhScript(pubkey: ByteArray): ByteArray =
        byteArrayOf(0x76, 0xa9.toByte(), 0x14) + Address.hash160(pubkey) +
            byteArrayOf(0x88.toByte(), 0xac.toByte())

    /**
     * True for a coin that may carry a 1Sat Ordinal or a token, which this wallet never pays away.
     * Ordinals ride on single satoshis. A freshly inscribed coin carries its envelope in its lock,
     * beside a P2PKH lock; once it is sent on, an ordinal is a plain P2PKH output of 1 satoshi, which
     * only an indexer can tell from an ordinary coin. So every coin of 1 satoshi or less is kept, and
     * every lock that holds a P2PKH lock and more besides: keeping an ordinary coin costs a satoshi,
     * and spending an ordinal as a fee or as change loses it. The satoshi floor here is the same one
     * the sweep path keeps clear of ([io.github.rexstarbsv.simplysats.core.sweep.SweepBuilder.spendable]).
     */
    fun mayCarryAnOrdinal(utxo: Utxo): Boolean =
        utxo.valueSats <= 1L || (utxo.scriptPubKey.size > 25 && holdsP2pkh(utxo.scriptPubKey))

    /** Whether a P2PKH lock (OP_DUP OP_HASH160 <20 bytes> OP_EQUALVERIFY OP_CHECKSIG) sits anywhere in [script]. */
    private fun holdsP2pkh(script: ByteArray): Boolean =
        (0..script.size - 25).any { i ->
            script[i] == 0x76.toByte() && script[i + 1] == 0xa9.toByte() && script[i + 2] == 0x14.toByte() &&
                script[i + 23] == 0x88.toByte() && script[i + 24] == 0xac.toByte()
        }

    // ── fee + selection ──────────────────────────────────────────────────────────────────────────

    /**
     * The size of a transaction of [nIn] inputs of [inputBytes] each and [nOut] P2PKH outputs. [inputBytes] is the
     * P2PKH input by default.
     */
    fun estimateSizeBytes(nIn: Int, nOut: Int, extraBytes: Int = 0, inputBytes: Int = P2PKH_INPUT_BYTES): Int =
        4 + varintLen(nIn) + nIn * inputBytes + varintLen(nOut) + nOut * P2PKH_OUTPUT_BYTES + 4 + extraBytes

    /** Fee for a tx of this shape, rounded UP so we never under-pay. [extraBytes]: what its outputs take beyond P2PKH
     *  outputs ([extraOutputBytes]). */
    fun feeFor(nIn: Int, nOut: Int, feePerKb: Long = DEFAULT_FEE_PER_KB, extraBytes: Int = 0,
               inputBytes: Int = P2PKH_INPUT_BYTES): Long {
        val size = estimateSizeBytes(nIn, nOut, extraBytes, inputBytes).toLong()
        return (size * feePerKb + 999L) / 1000L
    }

    /** One output's serialised size (8 value + varint + script). */
    fun outputBytes(script: ByteArray): Int = 8 + varintLen(script.size) + script.size

    /** What [payment] (counted as one P2PKH output by [estimateSizeBytes]) and the [also] outputs (not counted there)
     *  take beyond that. */
    fun extraOutputBytes(payment: ByteArray, also: List<ByteArray> = emptyList()): Int =
        outputBytes(payment) - P2PKH_OUTPUT_BYTES + also.sumOf { outputBytes(it) }

    /**
     * Pick coins to cover [sendSats] plus fee by BRC-221's deterministic selection
     * ([CoinSelection]): keyed by [walletSecret] (the account's, or empty for the degraded, unkeyed mode), the same
     * whatever order the coins are listed in, a key's coins (one address's) spent together, and the selected coins
     * in the canonical order of their outpoints. Returns the selection with its fee and change. If the change would
     * be at or below [dustThresholdSats] it is folded into the fee and a change output is omitted (change = 0),
     * because paying a fee is better than creating an output that costs more to spend than it holds. A change of
     * 1 satoshi goes to the fee whatever the threshold, because a coin of 1 satoshi is kept as a possible ordinal
     * ([mayCarryAnOrdinal]).
     *
     * The change is one change output of the exact remainder.
     *
     * A coin that may carry an ordinal is never selected, so it is never spent as a fee or as change.
     *
     * Throws [InsufficientFunds] rather than silently under-funding.
     */
    fun selectCoins(
        available: List<Utxo>,
        sendSats: Long,
        feePerKb: Long = DEFAULT_FEE_PER_KB,
        dustThresholdSats: Long = 0,
        walletSecret: ByteArray = ByteArray(0),
        extraBytes: Int = 0,
        inputBytes: Int = P2PKH_INPUT_BYTES,
    ): Selection {
        require(sendSats in 1..ExtendedFormat.MAX_SATS) { "amount must be greater than zero and not more than all the coins there are" }
        require(available.all { it.valueSats in 0..ExtendedFormat.MAX_SATS }) { "a coin has a value out of range" }
        val candidates = available.filterNot(::mayCarryAnOrdinal).map {
            CoinSelection.Candidate(outpointBytes(it), it.valueSats, Hex.encode(it.scriptPubKey), inputBytes, it)
        }
        val have = candidates.sumOf { it.value }
        // The transaction with its one payment and no inputs or change (the base size); each coin adds its
        // own size. The fee of a size is the phone's rate, rounded up, as [feeFor].
        val baseSize = estimateSizeBytes(0, 1, extraBytes)
        val chosen = try {
            CoinSelection.select(candidates, listOf(sendSats), baseSize, { size -> (size * feePerKb + 999L) / 1000L },
                walletSecret).map { it.item }
        } catch (e: CoinSelection.NotEnoughFunds) {
            throw InsufficientFunds("not enough coins: have $have sats, need $sendSats plus fee")
        }
        val total = chosen.sumOf { it.valueSats }
        val feeWithChange = feeFor(chosen.size, 2, feePerKb, extraBytes, inputBytes)
        val change = total - sendSats - feeWithChange
        if (change > maxOf(dustThresholdSats, 1L)) return Selection(chosen, feeWithChange, change)
        // No change output: everything above the send becomes fee. Sufficiency above already covers the fee of
        // this one-output shape.
        val feeNoChange = feeFor(chosen.size, 1, feePerKb, extraBytes, inputBytes)
        if (total < sendSats + feeNoChange) {
            throw InsufficientFunds("not enough coins: have $have sats, need $sendSats plus fee")
        }
        return Selection(chosen, total - sendSats, 0)
    }

    /** A coin's 36-byte outpoint: its txid in internal byte order, then its index little-endian (BRC-221's B). */
    fun outpointBytes(utxo: Utxo): ByteArray = Hex.decode(utxo.txidHex).reversedArray() + LE.u32(utxo.vout)

    // ── assembly ─────────────────────────────────────────────────────────────────────────────────

    /**
     * The unsigned transaction: inputs with EMPTY unlocking scripts (they are filled at signing),
     * final sequence, version 1, locktime 0. The sighash commits to the outputs and the prevouts, so
     * this is the exact shape the signatures will cover.
     */
    fun buildUnsigned(utxos: List<Utxo>, outputs: List<Output>): Tx {
        require(utxos.isNotEmpty()) { "a spend needs at least one input" }
        require(outputs.isNotEmpty()) { "a spend needs at least one output" }
        // Selection never offers a coin that may carry an ordinal, but a hand-picked one reaches here as it is.
        val kept = utxos.firstOrNull(::mayCarryAnOrdinal)
        require(kept == null) {
            "input ${kept?.txidHex}:${kept?.vout} may carry a 1Sat Ordinal or a token: the wallet does " +
                "not spend it in a payment"
        }
        val ins = utxos.map {
            Tx.Input(Hex.decode(it.txidHex).reversedArray(), it.vout, ByteArray(0), 0xffffffffL)
        }
        val outs = outputs.map { Tx.Output(it.valueSats, it.scriptPubKey) }
        return Tx(1L, ins, outs, 0L)
    }

    // ── signing ──────────────────────────────────────────────────────────────────────────────────

    /** The BIP143 sighash for input [index], using that UTXO's script as the scriptCode (P2PKH). */
    fun sighashFor(unsigned: Tx, index: Int, utxo: Utxo): ByteArray =
        Bip143.sighash(unsigned, index, utxo.valueSats, utxo.scriptPubKey)

    /** DER signature + the BSV sighash flag byte, the form that goes in an unlocking script. */
    fun signHash(hash32: ByteArray, key: Bip32): ByteArray =
        Secp256k1.signDer(requireNotNull(key.privKey) { "signing needs a private key" }, hash32) +
            byteArrayOf(SIGHASH_FLAG.toByte())

    /** A P2PKH unlocking script: `<sig+flag> <pubkey>`. */
    fun p2pkhUnlockingScript(sigWithFlag: ByteArray, pubkey: ByteArray): ByteArray =
        push(sigWithFlag) + push(pubkey)

    /**
     * Sign every input of [unsigned] as P2PKH with the matching key, returning the broadcastable
     * transaction. [spending] and [keys] are parallel to the inputs.
     */
    fun signP2pkh(unsigned: Tx, spending: List<Utxo>, keys: List<Bip32>): Tx {
        require(spending.size == unsigned.inputs.size && keys.size == spending.size) {
            "one UTXO and one key per input"
        }
        var tx = unsigned
        for (i in spending.indices) {
            // Each sighash is computed over the UNSIGNED tx: BIP143 commits to the prevouts,
            // sequences and outputs, never to the other inputs' unlocking scripts.
            val sig = signHash(sighashFor(unsigned, i, spending[i]), keys[i])
            tx = tx.withInputScript(i, p2pkhUnlockingScript(sig, keys[i].pubKey))
        }
        return tx
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────────

    private fun push(b: ByteArray): ByteArray {
        require(b.size < 0x4c) { "push too large for a single-byte opcode" }
        return byteArrayOf(b.size.toByte()) + b
    }

    private fun varintLen(n: Int): Int = when {
        n < 0xfd -> 1
        n <= 0xffff -> 3
        else -> 5
    }
}
