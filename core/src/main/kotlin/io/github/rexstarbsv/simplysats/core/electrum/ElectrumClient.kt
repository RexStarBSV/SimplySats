// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.Merkle
import io.github.rexstarbsv.simplysats.core.Tx

/**
 * What every Electrum-protocol connection of this app says in `server.version`: the name and protocol version Electrum's own
 * desktop client sends, which many clients and wallets built on its protocol also send, so the app is not told apart by its name.
 */
object ClientId {
    const val NAME = "electrum/4.5.8"
    const val PROTOCOL = "1.4"
    const val PARAMS = "[\"$NAME\",\"$PROTOCOL\"]"
}

/** A history line a server reports. A claim: height 0 or below means unconfirmed. */
class HistoryEntry(val txid: String, val height: Int, val fee: Long?)

/** An unspent output a server reports. A claim, and one that can never be proven. */
class UnspentEntry(val txid: String, val vout: Int, val height: Int, val value: Long)

/** A merkle branch a server reports for [txid] in the block at [height]. Hashes are in internal byte order. */
class MerkleClaim(val txid: ByteArray, val height: Int, val position: Long, val branch: List<ByteArray>)

/** The server's own tip: its height and the 80 bytes of its header. A claim until held against the chain. */
class ServerTip(val height: Int, val header: ByteArray)

/**
 * One ElectrumX connection. Every reply is parsed strictly and anything outside the protocol throws
 * [ProtocolViolation]; nothing is repaired or guessed. Exception messages never carry server text, a host, an
 * address or a txid.
 */
class ElectrumClient(private val conn: ElectrumConnection, private val limits: Limits = Limits()) {
    class Limits(
        val timeoutMs: Long = 20_000,
        val maxResponseBytes: Int = 8_000_000,
        val maxHistory: Int = 10_000,
        val maxTxBytes: Int = 3_000_000,
        /** The longest transaction read at all: one over [maxTxBytes] is read as a stream and only what the wallet needs of it is kept. */
        val maxStreamedTxBytes: Int = 32_000_000,
        val maxMerkleDepth: Int = 40,
    )

    private var nextId = 1L

    fun serverVersion() {
        val r = list(call("server.version", ClientId.PARAMS), 2)
        if (r[0] !is String) bad()
        val v = r[1] as? String ?: bad()
        if (!VERSION.matches(v)) bad()
    }

    fun tip(): ServerTip {
        val o = obj(call("blockchain.headers.subscribe", "[]"), setOf("height", "hex"), emptySet())
        return ServerTip(int(o["height"], 0, MAX_HEIGHT).toInt(), headerHex(o["hex"]))
    }

    fun blockHeader(height: Int): ByteArray {
        require(height >= 0) { "a height is not negative" }
        return headerHex(call("blockchain.block.header", "[$height]"))
    }

    /** Up to [count] raw 80-byte headers from [start], as the server sends them (the caller links and checks them). */
    fun blockHeaders(start: Int, count: Int): ByteArray {
        require(start >= 0 && count in 1..MAX_HEADERS) { "a range of headers" }
        val o = obj(call("blockchain.block.headers", "[$start,$count]"), setOf("count", "hex"), setOf("max"))
        val n = int(o["count"], 1, count.toLong()).toInt()
        val hex = o["hex"] as? String ?: bad()
        if (hex.length != n * 160 || !LOWER_HEX.matches(hex)) bad()
        return Hex.decode(hex)
    }

    private fun headerHex(v: Any?): ByteArray {
        val s = v as? String ?: bad()
        if (!HEADER_HEX.matches(s)) bad()
        return Hex.decode(s)
    }

    /** A list reply that is too long for an address is [HistoryTooLong]: of that address, not of the reply's sender. */
    private fun listCall(method: String, scripthash: String): List<Any?> {
        val r = try {
            call(method, "[${hash(scripthash)}]")
        } catch (e: ReplyTooLarge) {
            throw HistoryTooLong(inStep = false)
        } catch (e: ReplyTooManyValues) {
            throw HistoryTooLong(inStep = true)
        }
        return list(r)
    }

    fun history(scripthash: String): List<HistoryEntry> {
        val rows = listCall("blockchain.scripthash.get_history", scripthash)
        if (rows.size > limits.maxHistory) throw HistoryTooLong(inStep = true)
        val seen = HashSet<String>()
        return rows.map { row ->
            val o = obj(row, setOf("height", "tx_hash"), setOf("fee"))
            val e = HistoryEntry(hexHash(o["tx_hash"]), int(o["height"], -1, MAX_HEIGHT).toInt(), o["fee"]?.let { int(it, 0, MAX_SATS) })
            if (e.fee != null && e.height > 0) bad()
            if (!seen.add(e.txid)) bad()
            e
        }
    }

    fun unspent(scripthash: String): List<UnspentEntry> {
        val rows = listCall("blockchain.scripthash.listunspent", scripthash)
        if (rows.size > limits.maxHistory) throw HistoryTooLong(inStep = true)
        val seen = HashSet<Pair<String, Int>>()
        return rows.map { row ->
            val o = obj(row, setOf("height", "tx_hash", "tx_pos", "value"), emptySet())
            val e = UnspentEntry(hexHash(o["tx_hash"]), int(o["tx_pos"], 0, Int.MAX_VALUE.toLong()).toInt(),
                int(o["height"], -1, MAX_HEIGHT).toInt(), int(o["value"], 0, MAX_SATS))
            if (!seen.add(e.txid to e.vout)) bad()
            e
        }
    }

    /** The raw transaction, checked to parse as exactly one transaction and to hash to [txid]. */
    fun transaction(txid: String): ByteArray {
        // a transaction over the cap is refused after at most this many bytes of its reply, not after the whole 8 MB reply cap
        val reply = try {
            call("blockchain.transaction.get", "[${hash(txid)},false]", limits.maxTxBytes.toLong() * 2 + TX_ENVELOPE)
        } catch (e: ReplyTooLarge) {
            throw TxTooLarge()
        }
        val r = reply as? String ?: bad()
        if (r.length > limits.maxTxBytes * 2) throw TxTooLarge()
        val raw = try { Hex.decode(r) } catch (e: IllegalArgumentException) { bad() }
        try { Tx.parseExact(raw) } catch (e: Exception) { bad() }
        if (Hex.encode(Merkle.sha256d(raw).reversedArray()) != txid) throw ProtocolViolation("the transaction does not match its id")
        return raw
    }

    /**
     * The transaction [txid] as the wallet needs it: whole when it is within [Limits.maxTxBytes], else the [SparseTx] of what [interest]
     * asked for. Read as a stream with bounded memory, hashed to the txid as it arrives, and held to every rule [Tx.parseExact] has.
     * Throws [TxTooLarge] over [Limits.maxStreamedTxBytes].
     */
    fun transactionStreamed(txid: String, interest: TxInterest): Tx {
        val id = nextId++
        val request = """{"jsonrpc":"2.0","id":$id,"method":"blockchain.transaction.get","params":[${hash(txid)},false]}"""
        val cap = (limits.maxStreamedTxBytes.toLong() * 2 + TX_ENVELOPE).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        var stream: java.io.InputStream? = null
        try {
            stream = conn.exchangeStream(request.toByteArray(Charsets.UTF_8), limits.timeoutMs, cap)
            return TxStream(txid, id, interest, limits.maxTxBytes, limits.maxStreamedTxBytes).read(stream)
        } catch (e: ReplyTooLarge) {
            throw TxTooLarge()
        } finally {
            try { stream?.close() } catch (_: java.io.IOException) {}
        }
    }

    /** Hands a signed transaction to the server. What comes back is the server's claim of its txid, for the caller to compare. */
    fun broadcast(rawHex: String): Any? {
        require(rawHex.isNotEmpty() && rawHex.all { it in '0'..'9' || it in 'a'..'f' }) { "not lower case hex" }
        return call("blockchain.transaction.broadcast", "[\"$rawHex\"]")
    }

    fun merkle(txid: String, height: Int): MerkleClaim {
        require(height > 0) { "a merkle proof needs a mined height" }
        val o = obj(call("blockchain.transaction.get_merkle", "[${hash(txid)},$height]"), setOf("block_height", "merkle", "pos"), emptySet())
        if (int(o["block_height"], 1, MAX_HEIGHT) != height.toLong()) bad()
        val branch = list(o["merkle"]).map { Hex.decode(hexHash(it)).reversedArray() }
        if (branch.size > limits.maxMerkleDepth) throw LimitExceeded("merkle branch too deep")
        // A position is a 64-bit number (a block of more than 2^31 transactions has them); JSON numbers past 2^63-1 are refused by the parser.
        // The branch must be deep enough to hold it: a position of 2^depth or more is not in a tree of that depth. maxMerkleDepth is far under 64.
        val pos = int(o["pos"], 0, Long.MAX_VALUE)
        if (branch.size < 63 && pos ushr branch.size != 0L) bad()
        return MerkleClaim(Hex.decode(txid).reversedArray(), height, pos, branch)
    }

    /**
     * Sends [raw] and returns when the server answers with [txid]: any other answer is off the protocol. A refusal is
     * [ServerRefused]; a lost answer is an I/O exception, and the transaction may have been taken all the same.
     */
    fun broadcast(raw: ByteArray, txid: String) {
        if (raw.size > limits.maxTxBytes) throw LimitExceeded("transaction too large")
        val r = call("blockchain.transaction.broadcast", "[\"${Hex.encode(raw)}\"]") as? String ?: bad()
        if (r != txid) bad()
    }

    /** Largest honest reply is an unspent list: 5 values a row (object, four members) at most maxHistory rows, plus the envelope; twice that. */
    private fun maxReplyValues() = (limits.maxHistory.toLong() * 10 + 1_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    private fun call(method: String, params: String, maxBytes: Long = limits.maxResponseBytes.toLong()): Any? {
        val id = nextId++
        val cap = minOf(maxBytes, limits.maxResponseBytes.toLong()).toInt()
        val request = """{"jsonrpc":"2.0","id":$id,"method":"$method","params":$params}"""
        val raw = conn.exchange(request.toByteArray(Charsets.UTF_8), limits.timeoutMs, cap)
        if (raw.size > cap) throw ReplyTooLarge()
        val msg = try { Json.parse(raw, maxReplyValues()) }
        catch (e: Json.TooManyValues) { throw ReplyTooManyValues() }
        catch (e: Json.JsonException) { throw ProtocolViolation("the reply is not valid JSON") }
        val o = msg as? Map<*, *> ?: bad()
        if (!setOf("jsonrpc", "id", "result", "error").containsAll(o.keys)) bad()
        if (o.containsKey("jsonrpc") && o["jsonrpc"] != "2.0") bad()
        if (o["id"] != id) bad()
        if (o.containsKey("error")) {
            if (o.containsKey("result")) bad()
            val e = o["error"] as? Map<*, *> ?: bad()
            throw ServerRefused(e["code"] as? Long ?: bad(), (e["message"] as? String)?.take(MAX_SAID))
        }
        if (!o.containsKey("result")) bad()
        return o["result"]
    }

    private fun bad(): Nothing = throw ProtocolViolation("the reply is malformed")

    private fun list(v: Any?, size: Int? = null): List<Any?> {
        val l = v as? List<*> ?: bad()
        if (size != null && l.size != size) bad()
        return l
    }

    private fun obj(v: Any?, required: Set<String>, optional: Set<String>): Map<String, Any?> {
        val m = v as? Map<*, *> ?: bad()
        if (!m.keys.containsAll(required) || !(required + optional).containsAll(m.keys)) bad()
        @Suppress("UNCHECKED_CAST")
        return m as Map<String, Any?>
    }

    private fun int(v: Any?, min: Long, max: Long): Long {
        val n = v as? Long ?: bad()
        if (n < min || n > max) bad()
        return n
    }

    private fun hexHash(v: Any?): String {
        val s = v as? String ?: bad()
        if (!HASH.matches(s)) bad()
        return s
    }

    private fun hash(s: String): String {
        require(HASH.matches(s)) { "not a 32 byte lowercase hex hash" }
        return "\"$s\""
    }

    private companion object {
        val HASH = Regex("[0-9a-f]{64}")
        val VERSION = Regex("1\\.4(\\.[0-9]{1,4})?")
        val LOWER_HEX = Regex("[0-9a-f]*")
        val HEADER_HEX = Regex("[0-9a-f]{160}")
        const val MAX_HEADERS = 2016
        const val MAX_HEIGHT = 100_000_000L
        const val MAX_SATS = 2_100_000_000_000_000L
        const val MAX_SAID = 2_000
        /** The envelope of a transaction reply around its hex: the most it can add. */
        const val TX_ENVELOPE = 256L
    }
}
