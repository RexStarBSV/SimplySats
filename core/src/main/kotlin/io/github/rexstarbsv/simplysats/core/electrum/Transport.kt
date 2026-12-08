// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import java.io.Closeable
import java.io.IOException

/** Why a connection is opened. Each kind gets its own credential, so Tor never mixes them on one circuit. */
enum class Traffic { LOOKUP, RESTORE, PRE_SPEND, SECOND_SOURCE, BROADCAST, SWEEP }

class Endpoint(val host: String, val port: Int, val tls: Boolean = true, pins: List<String> = emptyList()) {
    /** SHA-256 pins (lower-case hex) of the server certificate's SubjectPublicKeyInfo. With any, only a certificate with a matching key is accepted. */
    val pins: List<String> = pins.map { it.lowercase() }.distinct()

    init {
        require(this.pins.all { PIN.matches(it) }) { "a pin is 64 hex characters" }
        require(this.pins.isEmpty() || tls) { "a pin needs TLS" }
        require(host.isNotEmpty() && host.length <= 253 && host.none { it.isWhitespace() || it == '/' || it == ':' || it == '@' }) {
            "bad host"
        }
        require(port in 1..65535) { "bad port" }
    }

    val onion: Boolean get() = host.endsWith(".onion")

    private companion object {
        val PIN = Regex("^[0-9a-f]{64}$")
    }
}

/** The isolation token of one bucket. The transport turns it into the SOCKS credential, a new token a new circuit. */
class Circuit(val traffic: Traffic, val token: String)

/**
 * What the Tor transport implements. [open] connects through the proxy by host name (never a local name lookup) using
 * [Circuit.token] as the proxy credential. [ElectrumConnection.exchange] sends one request as a single line (the
 * transport adds the newline), reads one line back without its newline, and gives up after [timeoutMs] with a
 * SocketTimeoutException. A line longer than the byte limit is an IOException. Nothing here logs.
 */
interface ElectrumTransport {
    @Throws(IOException::class)
    fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection
}

interface ElectrumConnection : Closeable {
    @Throws(IOException::class)
    fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray

    /**
     * As [exchange], but the reply line is handed over as a stream, read as it arrives and never held whole: it ends (-1) at the line
     * end, a line over [maxResponseBytes] is [ReplyTooLarge], no byte for [timeoutMs] ends it, and the whole read is held to the time a
     * link of [MIN_STREAM_BYTES_PER_SECOND] needs for [maxResponseBytes] (never less than [timeoutMs]). The caller reads it to its end
     * or drops the connection. A connection that cannot stream gives the line it read whole.
     */
    @Throws(IOException::class)
    fun exchangeStream(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): java.io.InputStream {
        val line = exchange(request, timeoutMs, maxResponseBytes)
        if (line.size > maxResponseBytes) throw ReplyTooLarge()
        return java.io.ByteArrayInputStream(line)
    }
}

open class ElectrumException(message: String) : IOException(message)

/** The reply is not what the protocol allows. The server is faulty or lying; nothing from it is used. */
class ProtocolViolation(message: String) : ElectrumException(message)

/** The server answered with a JSON-RPC error. Not a lie: it declined. */
class ServerRefused(val code: Long, val said: String? = null) : ElectrumException("the server refused")

open class LimitExceeded(message: String) : ElectrumException(message)

/** A reply holds more JSON values than an honest one of its kind can. In step: the whole line was read. */
class ReplyTooManyValues : LimitExceeded("reply holds too many values")

/**
 * An address lists more transactions or unspent outputs than a reply may hold: over the line cap, over the reply's byte cap, or over
 * its value cap. A fact about the address, not about the operator. [inStep] is false when the line was cut mid-read (the connection is
 * out of step and is dropped), true when it was read whole.
 */
class HistoryTooLong(val inStep: Boolean) : LimitExceeded("too many lines")

/** A reply line is longer than the cap given for that call. Of itself a fact about the reply, not about a request or a pass. */
class ReplyTooLarge : LimitExceeded("reply too large")

/** The pass has read as many bytes of transactions too long to hold as it may: this one is left for a later pass. Not a fact about the transaction. */
class BigBudgetSpent : LimitExceeded("too many bytes of long transactions")

/** A long reply was cut, stalled or fell below the slowest link waited for, after [received] bytes. Of itself a fact about that read, not yet about the operator. */
class LongReadCut(val received: Long) : LimitExceeded("a long reply did not arrive")

/** Internal: a streamed read fell below the slowest rate waited for. Becomes a [LongReadCut]. */
internal class TooSlow : java.io.IOException("too slow")

/** One transaction is longer than the wallet reads. A fact about its txid, not about the operator that sent it: no one is marked. */
class TxTooLarge(
    /** True when the bytes hashed to the txid and it is the transaction itself that is too much to keep (too many outputs); false when only a length was claimed by the reply. */
    val verified: Boolean = false,
) : LimitExceeded("transaction too large")

class DeadlineExceeded : ElectrumException("the pass ran out of time")

/** The slowest link a streamed reply is waited for: the whole read may take as long as this rate needs for the largest reply allowed. */
const val MIN_STREAM_BYTES_PER_SECOND = 50_000L
