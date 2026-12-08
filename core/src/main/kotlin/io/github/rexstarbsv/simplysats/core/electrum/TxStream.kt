// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.SparseTx
import io.github.rexstarbsv.simplysats.core.Tx
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * What a streamed transaction is read for: the account's output scripts (hex) and the txids listed in the pass. Outputs that pay
 * those scripts and inputs that spend one of those parents are kept, at their real positions, when the transaction is too long to hold.
 */
class TxInterest(val owned: Set<String>, val listed: Set<String>)

/**
 * Reads the reply to `blockchain.transaction.get` as it arrives: the hex is decoded a chunk at a time, hashed (SHA-256 twice) to
 * the txid while it streams past, and read by a state machine that enforces every rule [Tx.parseExact] does, so that what is
 * accepted is exactly what that would accept. At most [holdLimit] bytes are kept; a transaction within it is returned whole as
 * [Tx.parseExact] gives it. A longer one is returned as a [SparseTx] and its bytes are gone. Memory is bounded by [holdLimit] and
 * the interest, whatever the length. Throws [ProtocolViolation] for anything the protocol or a transaction does not allow.
 */
/** The most matching inputs and outputs a summary keeps: about 1 MiB of heap, whatever the transaction pays the wallet. */
const val MAX_KEPT = 10_000

internal class TxStream(
    private val expectedTxid: String, private val id: Long, private val interest: TxInterest,
    private val holdLimit: Int, private val maxTxBytes: Int,
) {
    private val sha = MessageDigest.getInstance("SHA-256")
    private var hold: ByteArrayOutputStream? = ByteArrayOutputStream()
    private var total = 0L

    // the parse
    private enum class S { VERSION, N_IN, IN_PREV, IN_INDEX, IN_SCRIPT_LEN, IN_SCRIPT, IN_SEQ, N_OUT, OUT_VALUE, OUT_SCRIPT_LEN, OUT_SCRIPT, LOCKTIME, DONE }
    private var state = S.VERSION
    private val field = ByteArray(32)
    private var have = 0
    private var skip = 0L
    private var varFirst = -1
    private var varNeed = 0
    private var varLeast = 0L
    private var inCount = 0L
    private var outCount = 0L
    private var at = 0L                      // the input or output being read
    private var version = 0L
    private var locktime = 0L
    private var prevHash: ByteArray? = null
    private var prevIndex = 0L
    private var wantInput = false
    private var value = 0L
    private var sum = 0L
    private var scriptLen = 0L
    private var scriptBuf: ByteArray? = null
    private var inputOverflow = false
    private var droppedOutputs = 0
    private var droppedSats = 0L
    private val smallest = java.util.PriorityQueue<Pair<Long, Long>>(compareBy { it.first })         // (value, position) of the outputs kept
    private val inputs = LinkedHashMap<Long, Tx.Input>()
    private val outputs = LinkedHashMap<Long, Tx.Output>()
    private var firstInputCoinbase = false

    private fun bad(): Nothing = throw ProtocolViolation("the transaction is malformed")

    /** Reads the line from [stream] (the whole reply to the request with [id]) and returns the transaction. */
    fun read(stream: InputStream): Tx {
        val head = ByteArrayOutputStream()
        if (!envelopeUpToResult(stream, head)) {
            // no string result: whatever it is, it is small; the envelope check turns it into the refusal or the violation it is
            head.write(rest(stream, 65_536))
            envelope(head.toByteArray(), requireString = true)
            bad()
        }
        val left = hexBody(stream)
        val tail = ByteArrayOutputStream()
        tail.write('"'.code)
        tail.write(left)
        tail.write(rest(stream, 1_024))
        envelope(head.toByteArray() + tail.toByteArray(), requireString = false)
        return finish()
    }

    // ---- the JSON envelope ----

    /** Reads up to and including the opening quote of the value of "result" into [head]; false when the line ends or the value is no string. */
    private fun envelopeUpToResult(stream: InputStream, head: ByteArrayOutputStream): Boolean {
        var inString = false
        var escaped = false
        var depth = 0
        val str = StringBuilder()
        var lastKey: String? = null
        var sawColonAfterResult = false
        while (true) {
            val b = stream.read()
            if (b < 0) return false
            head.write(b)
            if (head.size() > 4_096) bad()
            val c = b.toChar()
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') { inString = false; lastKey = if (depth == 1) str.toString() else null }
                else if (str.length < 64) str.append(c)
                continue
            }
            when {
                c == '"' -> {
                    if (sawColonAfterResult) return true
                    inString = true; str.setLength(0)
                }
                c == '{' || c == '[' -> depth++
                c == '}' || c == ']' -> depth--
                c == ':' -> sawColonAfterResult = depth == 1 && lastKey == "result"
                c == ' ' || c == '\t' || c == '\r' -> {}
                c == ',' -> { lastKey = null; sawColonAfterResult = false }
                else -> if (sawColonAfterResult) return false           // a number, null, object: not a transaction
            }
        }
    }

    private fun rest(stream: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = stream.read()
            if (b < 0) return out.toByteArray()
            if (out.size() >= limit) bad()
            out.write(b)
        }
    }

    private fun envelope(bytes: ByteArray, requireString: Boolean) {
        val msg = try { Json.parse(bytes, 1_000) } catch (e: Json.JsonException) { throw ProtocolViolation("the reply is not valid JSON") }
        val o = msg as? Map<*, *> ?: bad()
        if (!setOf("jsonrpc", "id", "result", "error").containsAll(o.keys)) bad()
        if (o.containsKey("jsonrpc") && o["jsonrpc"] != "2.0") bad()
        if (o["id"] != id) bad()
        if (o.containsKey("error")) {
            if (o.containsKey("result")) bad()
            val e = o["error"] as? Map<*, *> ?: bad()
            throw ServerRefused(e["code"] as? Long ?: bad(), (e["message"] as? String)?.take(2_000))
        }
        if (!o.containsKey("result")) bad()
        if (!requireString && o["result"] != "") bad()
        if (requireString) bad()                                          // a result that is not a string is not a transaction
    }

    // ---- the hex ----

    /** Reads the hex up to its closing quote and returns what followed the quote in the last chunk read. */
    private fun hexBody(stream: InputStream): ByteArray {
        val chunk = ByteArray(8_192)
        val out = ByteArray(4_096)
        var n = 0
        var high = -1
        while (true) {
            val k = stream.read(chunk, 0, chunk.size)
            if (k < 0) bad()                                              // the line ended inside the string
            var closed = false
            var i = 0
            while (i < k) {
                val c = chunk[i++].toInt() and 0xff
                if (c == '"'.code) { closed = true; break }
                val v = when (c) {
                    in '0'.code..'9'.code -> c - '0'.code
                    in 'a'.code..'f'.code -> c - 'a'.code + 10
                    in 'A'.code..'F'.code -> c - 'A'.code + 10
                    else -> bad()
                }
                if (high < 0) high = v
                else { out[n++] = ((high shl 4) or v).toByte(); high = -1; if (n == out.size) { feed(out, n); n = 0 } }
            }
            if (closed) {
                if (high >= 0) bad()
                if (n > 0) feed(out, n)
                return chunk.copyOfRange(i, k)
            }
        }
    }

    // ---- the transaction ----

    private fun feed(b: ByteArray, n: Int) {
        sha.update(b, 0, n)
        total += n
        if (total > maxTxBytes) throw TxTooLarge()
        hold?.let { h -> if (total > holdLimit) hold = null else h.write(b, 0, n) }
        var i = 0
        while (i < n) i = step(b, i, n)
    }

    /** Fills [field] to [want] bytes from [b]; returns the new position and whether the field is complete. */
    private fun fill(b: ByteArray, i: Int, n: Int, want: Int): Int {
        val take = minOf(want - have, n - i)
        System.arraycopy(b, i, field, have, take)
        have += take
        return i + take
    }

    private fun le(want: Int): Long { var v = 0L; for (k in 0 until want) v = v or ((field[k].toLong() and 0xffL) shl (8 * k)); return v }

    /** One byte of a count; true when the count in [varValue] is whole. Shortest form and range as [Tx.parseExact]. */
    private var varValue = 0L
    private fun varint(b: ByteArray, i: Int, n: Int): Int {
        var p = i
        if (varFirst < 0) {
            varFirst = b[p++].toInt() and 0xff
            when (varFirst) {
                0xfd -> { varNeed = 2; varLeast = 0xfdL }
                0xfe -> { varNeed = 4; varLeast = 0x10000L }
                0xff -> { varNeed = 8; varLeast = 0x100000000L }
                else -> { varValue = varFirst.toLong(); varNeed = 0 }
            }
            have = 0
        }
        if (varNeed > 0) {
            p = fill(b, p, n, varNeed)
            if (have < varNeed) return p
            val v = le(varNeed)
            if (v < 0) bad()
            if (v < varLeast) bad()
            varValue = v
        }
        varFirst = -1
        return p
    }

    private fun varDone() = varFirst < 0

    private fun step(b: ByteArray, i0: Int, n: Int): Int {
        var i = i0
        when (state) {
            S.VERSION -> { i = fill(b, i, n, 4); if (have == 4) { version = le(4); have = 0; state = S.N_IN } }
            S.N_IN -> { i = varint(b, i, n); if (varDone()) { if (varValue == 0L) bad(); inCount = varValue; at = 0; have = 0; state = S.IN_PREV } }
            S.IN_PREV -> { i = fill(b, i, n, 32); if (have == 32) { prevHash = field.copyOf(32); have = 0; state = S.IN_INDEX } }
            S.IN_INDEX -> {
                i = fill(b, i, n, 4)
                if (have == 4) {
                    prevIndex = le(4); have = 0
                    val h = prevHash!!
                    wantInput = Hex.encode(h.reversedArray()) in interest.listed
                    if (inCount == 1L && prevIndex == 0xffffffffL && h.all { it == 0.toByte() }) firstInputCoinbase = true
                    state = S.IN_SCRIPT_LEN
                }
            }
            S.IN_SCRIPT_LEN -> { i = varint(b, i, n); if (varDone()) { skip = varValue; state = if (skip == 0L) S.IN_SEQ else S.IN_SCRIPT } }
            S.IN_SCRIPT -> { val t = minOf(skip, (n - i).toLong()).toInt(); i += t; skip -= t; if (skip == 0L) { have = 0; state = S.IN_SEQ } }
            S.IN_SEQ -> {
                i = fill(b, i, n, 4)
                if (have == 4) {
                    have = 0
                    if (wantInput || firstInputCoinbase) { if (inputs.size < MAX_KEPT) inputs[at] = Tx.Input(prevHash!!, prevIndex, ByteArray(0), le4()) else inputOverflow = true }
                    at++
                    if (at == inCount) { state = S.N_OUT } else { state = S.IN_PREV }
                }
            }
            S.N_OUT -> { i = varint(b, i, n); if (varDone()) { if (varValue == 0L) bad(); outCount = varValue; at = 0; have = 0; sum = 0; state = S.OUT_VALUE } }
            S.OUT_VALUE -> {
                i = fill(b, i, n, 8)
                if (have == 8) {
                    value = le(8); have = 0
                    if (value !in 0..Tx.MAX_SATS) bad()
                    sum += value
                    if (sum > Tx.MAX_SATS) bad()
                    state = S.OUT_SCRIPT_LEN
                }
            }
            S.OUT_SCRIPT_LEN -> {
                i = varint(b, i, n)
                if (varDone()) {
                    scriptLen = varValue
                    have = 0
                    if (scriptLen == 25L) { scriptBuf = ByteArray(25); state = S.OUT_SCRIPT }
                    else { scriptBuf = null; skip = scriptLen; state = if (skip == 0L) afterOutput() else S.OUT_SCRIPT }
                }
            }
            S.OUT_SCRIPT -> {
                val sb = scriptBuf
                if (sb != null) {
                    val take = minOf(25 - have, n - i)
                    System.arraycopy(b, i, sb, have, take); have += take; i += take
                    if (have == 25) { have = 0; if (Hex.encode(sb) in interest.owned) keepOutput(Tx.Output(value, sb)); state = afterOutput() }
                } else {
                    val t = minOf(skip, (n - i).toLong()).toInt(); i += t; skip -= t
                    if (skip == 0L) state = afterOutput()
                }
            }
            S.LOCKTIME -> { i = fill(b, i, n, 4); if (have == 4) { locktime = le(4); have = 0; state = S.DONE } }
            S.DONE -> bad()                                              // bytes follow the transaction
        }
        return i
    }

    private fun le4(): Long = le(4)

    /**
     * At most [MAX_KEPT] outputs are kept, the largest by value: memory does not grow with how many pay the wallet, and what is dropped
     * is only dust the summary counts and names. More matching inputs than that is refused at the end (a spend could hide among them).
     */
    private fun keepOutput(o: Tx.Output) {
        if (outputs.size < MAX_KEPT) { outputs[at] = o; smallest.add(o.value to at); return }
        val (minValue, minAt) = smallest.peek()
        droppedOutputs++
        if (o.value > minValue) {
            smallest.poll(); outputs.remove(minAt); droppedSats += minValue
            outputs[at] = o; smallest.add(o.value to at)
        } else droppedSats += o.value
    }

    private fun afterOutput(): S {
        at++
        have = 0
        return if (at == outCount) S.LOCKTIME else S.OUT_VALUE
    }

    private fun finish(): Tx {
        if (state != S.DONE) bad()                                         // the transaction ended early
        val d = sha.digest().let { MessageDigest.getInstance("SHA-256").digest(it) }
        if (Hex.encode(d.reversedArray()) != expectedTxid) throw ProtocolViolation("the transaction does not match its id")
        val held = hold
        if (inputOverflow && held == null) throw TxTooLarge(verified = true)        // the real transaction, with more matching inputs than a summary keeps
        if (held != null) return try { Tx.parseExact(held.toByteArray()) } catch (e: Exception) { bad() }
        return SparseTx(version, inCount, outCount, locktime, inputs, outputs, total.toInt(), expectedTxid, interest.owned, interest.listed, droppedOutputs, droppedSats)
    }
}
