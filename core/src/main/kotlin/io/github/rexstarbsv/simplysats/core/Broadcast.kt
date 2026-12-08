// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy
import io.github.rexstarbsv.simplysats.core.bridge.BroadcastExtra
import io.github.rexstarbsv.simplysats.core.electrum.Circuit
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumClient
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.ProtocolViolation
import io.github.rexstarbsv.simplysats.core.electrum.ServerRefused
import io.github.rexstarbsv.simplysats.core.electrum.Traffic
import java.io.IOException
import java.security.SecureRandom
import java.util.Random

/**
 * Sending a signed transaction through the ElectrumX sources (`blockchain.transaction.broadcast`), and nothing else:
 * the app has no server of its own and no third-party broadcast host.
 *
 * The phone's own check ([PreBroadcast.check]) runs first. Then the transaction goes to two different operators, one
 * after the other, each over a connection and a Tor credential of its own (a fresh [Traffic.BROADCAST] circuit, so
 * never one that carried a lookup, and never shared between the two). Each answer is read by the same rules:
 *  - the server answers with the transaction's id: taken;
 *  - the server says it already holds the transaction ("txn-already-known" and the like): taken, never a refusal,
 *    because someone sent the same transaction first;
 *  - the server answers with a rejection (a JSON-RPC error of code 1 or 2, the node's judgement): refused, and
 *    final, the transaction is not sent to the next operator;
 *  - the server could not be reached: nothing was taken, the next operator is tried;
 *  - anything else, including an answer that says it did not understand the request (-32700, -32600, -32601, -32602)
 *    (the answer was lost or cut, is off the protocol, names another transaction, or is an error the
 *    node did not judge): unclear. The operator may hold the transaction, so the caller is told it may have gone out
 *    rather than that it did not.
 * What a server says in its reply is shown only as [said] leaves it.
 */
class Broadcaster internal constructor(
    private val transport: ElectrumTransport,
    private val operators: List<Operator>,
    private val random: Random,
    private val limits: ElectrumClient.Limits,
    /** The phone's own check before anything is sent ([PreBroadcast.check]). Only the tests of the routing rules,
     *  whose stand-in transactions are not signed, pass another; every caller outside them gets the real gate. */
    private val gate: (Tx, List<ExtendedFormat.Coin>) -> Unit,
) {

    constructor(transport: ElectrumTransport, operators: List<Operator>, random: Random = SecureRandom(),
                limits: ElectrumClient.Limits = ElectrumClient.Limits()) :
        this(transport, operators, random, limits, { tx, coins -> PreBroadcast.check(tx, coins) })

    /**
     * The user's relay bridge, when one is set: every transaction is also handed to it, at the same time as to the
     * operators and never instead of them. Its answer is only reported ([Sent.bridge]); it is not a judge, and a
     * failure of the bridge never changes what a send is. The one thing a bridge's success does: a transaction the
     * operators did not take (or refused), but the bridge did, is out, so that send is "may have gone out", never "not
     * sent" or a plain refusal. The wallet then keeps its coins held as a pending spend, flagged, like any other spend
     * that may have gone out.
     */
    @Volatile var extra: BroadcastExtra? = null

    /** The operators in use now, when they can change while the app runs (the user's own servers). Else the fixed list. */
    @Volatile var live: (() -> List<Operator>)? = null

    /** How many different operators a send needs: 2, or 1 when the user chose the minimum of sources 1. */
    @Volatile var minSources: () -> Int = { 2 }

    /** Taken by [via] (one or two operators): [status] is [ACCEPTED], or [ALREADY_KNOWN] when only that was said. */
    data class Sent(val txid: String, val via: List<String>, val status: String, val bridge: BridgeBroadcast? = null,
                    /** Operators one of whose endpoints showed a certificate that is not its pinned key, though the send went on: said, never hidden. */
                    val pinMismatch: Set<String> = emptySet(),
                    /** Every operator asked answered with the id or with "already known": none refused, failed, timed out or was blocked, and no endpoint showed a certificate that is not its pinned key. */
                    val everyAnswerTaken: Boolean = false,
                    /** What an operator that refused said after another had taken it: the send stands, but a node judged it, so the caller holds the coins. */
                    val verdict: String? = null) {
        /** A node judged the transaction. [ALREADY_KNOWN] is only a server's word that it holds it. */
        val judgedByNetwork: Boolean get() = status == ACCEPTED
    }

    /** The transaction was judged and refused: do not send it anywhere else. */
    class Refused(val by: String, val reason: String) : IOException("$by refused the transaction: $reason")

    /** Not accepted anywhere. [mayHaveGoneOut]: an operator may hold it, so check before sending again. */
    class NotSent(reason: String, val mayHaveGoneOut: Boolean) : IOException(reason)

    /**
     * Send [tx], spending [coins]. The phone's own check runs first: a [PreBroadcast.Refused] means nothing was sent.
     * Throws [Refused] on a verdict, [NotSent] when no operator took it.
     */
    fun send(tx: Tx, coins: List<ExtendedFormat.Coin>): Sent {
        gate(tx, coins)
        val txid = tx.txidHex()
        val hex = tx.toHex()
        val ops = live?.invoke() ?: operators
        val need = if (minSources() == 1) 1 else 2
        if (ops.map { it.id }.toSet().size < need) throw NotSent(
            if (need == 1) "an operator is needed to send" else "two different operators are needed to send", false)
        val bridge = extra?.let { x ->
            java.util.concurrent.FutureTask<BridgeBroadcast?> {
                try { x.send(hex, txid) } catch (e: Exception) { BridgeBroadcast.Failed(BridgeWhy.UNREACHABLE) }
            }.also { Thread(it, "relay-bridge").apply { isDaemon = true }.start() }
        }
        val sent = try {
            viaOperators(txid, hex, ops)
        } catch (e: NotSent) {
            val answer = bridge?.get()
            if (answer is BridgeBroadcast.Accepted && !e.mayHaveGoneOut) throw bridgeTookIt()
            if (!e.mayHaveGoneOut && bridgeGotIt(answer)) throw bridgeNotConfirmed()
            throw e
        } catch (e: Refused) {
            // a node of the operators judged it, but the bridge's node took it and may relay it: not a plain refusal
            if (bridge?.get() is BridgeBroadcast.Accepted) throw bridgeTookIt()
            throw e
        }
        return bridge?.get()?.let { sent.copy(bridge = it) } ?: sent
    }

    private fun bridgeTookIt() = NotSent("the operators did not take the transaction, but the relay bridge did: it has gone out, " +
        "so check before sending again", mayHaveGoneOut = true)

    /** The bridge was handed the transaction and did not confirm it: an untrusted bridge may still relay it. */
    private fun bridgeNotConfirmed() = NotSent("the relay bridge was given the transaction and did not confirm it: it may have gone out, " +
        "so check before sending again", mayHaveGoneOut = true)

    private fun viaOperators(txid: String, hex: String, ops: List<Operator>): Sent {
        val taken = ArrayList<Pair<String, String>>()
        val mismatched = LinkedHashSet<String>()
        var mayHave = false
        var allTaken = true
        var verdict: String? = null
        var lastWhy = "no operator took the transaction"
        for (op in ops.shuffled(random)) {
            if (taken.size == 2) break
            val r = attempt(op, hex, txid, mismatched)
            if (r !is Attempt.Ok) allTaken = false
            when (r) {
                is Attempt.Ok -> taken += op.id to r.status
                is Attempt.Verdict -> if (taken.isNotEmpty()) verdict = verdict ?: "${op.id} refused it (${r.reason})" else {
                    if (mayHave) throw NotSent("${op.id} refused it (${r.reason}), but another operator may have it: " +
                        "it may have gone out, so check before sending again", mayHaveGoneOut = true)
                    throw Refused(op.id, r.reason)
                }
                is Attempt.DidNotTake -> lastWhy = r.reason
                is Attempt.MayHave -> { mayHave = true; lastWhy = r.reason }
                is Attempt.Blocked -> if (taken.isEmpty()) throw NotSent(
                    if (mayHave) "an operator's answer was lost and the route cannot be used now (${r.reason}): it may have gone out, so check before sending again"
                    else r.reason, mayHaveGoneOut = mayHave)
            }
        }
        if (taken.isEmpty()) throw NotSent(
            if (mayHave) "an operator's answer was lost or unreadable ($lastWhy): it may have gone out, so check before sending again"
            else "no operator took the transaction ($lastWhy)", mayHave)
        val status = if (taken.any { it.second == ACCEPTED }) ACCEPTED else ALREADY_KNOWN
        return Sent(txid, taken.map { it.first }, status, pinMismatch = mismatched, everyAnswerTaken = allTaken && mismatched.isEmpty(), verdict = verdict)
    }

    private sealed interface Attempt {
        data class Ok(val status: String) : Attempt
        data class Verdict(val reason: String) : Attempt
        data class DidNotTake(val reason: String) : Attempt
        data class MayHave(val reason: String) : Attempt
        data class Blocked(val reason: String) : Attempt
    }

    private fun attempt(op: Operator, hex: String, txid: String, mismatched: MutableSet<String>): Attempt {
        val circuit = Circuit(Traffic.BROADCAST, Hex.encode(ByteArray(16).also { random.nextBytes(it) }))
        var conn: ElectrumConnection? = null
        var failure: IOException? = null
        for (e in op.endpoints) {
            try {
                conn = transport.open(e, circuit)
                break
            } catch (x: Transport.EgressBlocked) {
                return Attempt.Blocked(x.message ?: "the route is not allowed")
            } catch (x: IOException) {
                if (x is Transport.PinMismatch) mismatched += op.id
                failure = x
            }
        }
        if (conn == null) return Attempt.DidNotTake(said(failure?.message) ?: "it could not be reached")
        try {
            val client = ElectrumClient(conn, limits)
            try {
                client.serverVersion()
            } catch (x: IOException) {
                return Attempt.DidNotTake("it did not start the session")
            }
            return try {
                val answer = client.broadcast(hex)
                val theirs = (answer as? String)?.lowercase()
                when {
                    theirs == txid -> Attempt.Ok(ACCEPTED)
                    theirs == null -> Attempt.MayHave("the answer was not a transaction id")
                    else -> Attempt.MayHave("the answer named another transaction")
                }
            } catch (x: ServerRefused) {
                refusal(x)
            } catch (x: ProtocolViolation) {
                Attempt.MayHave("the answer was unreadable")
            } catch (x: IOException) {
                Attempt.MayHave("the answer was lost")
            }
        } finally {
            try { conn.close() } catch (_: IOException) {}
        }
    }

    private fun refusal(x: ServerRefused): Attempt {
        val said = x.said?.lowercase().orEmpty()
        if (ALREADY_KNOWN_SAID.any { it in said } && "conflict" !in said) return Attempt.Ok(ALREADY_KNOWN)
        val why = said(x.said) ?: "code ${x.code}"
        return when (x.code) {
            REJECTED_CODE, DAEMON_CODE -> Attempt.Verdict(why)
            else -> Attempt.MayHave(why)
        }
    }

    companion object {
        /** The most of a server's own words an error carries. */
        const val MAX_SAID = 200

        /**
         * What a server said, made fit for an error and a log line: one line of printable ASCII, at most [MAX_SAID]
         * characters. Line breaks and controls become a space, other letters `?`, so a reply cannot write lines of its
         * own into the log a tester sends, or flood it.
         */
        fun said(value: Any?): String? {
            val text = value?.toString() ?: return null
            val out = StringBuilder()
            var gap = false
            for (ch in text) {
                if (ch.isWhitespace() || ch.isISOControl()) { gap = true; continue }
                if (out.length >= MAX_SAID) { out.append("..."); break }
                if (gap && out.isNotEmpty()) out.append(' ')
                gap = false
                out.append(if (ch in '!'..'~') ch else '?')
            }
            return out.toString().ifEmpty { null }
        }

        /** The answer was the transaction's id: an operator's node took it. */
        const val ACCEPTED = "ACCEPTED"

        /** An operator said it already holds the transaction. Taken, but only a server's word. */
        const val ALREADY_KNOWN = "ALREADY_KNOWN"

        /** What servers and SV Node say when they already hold the transaction (matched without case). A
         *  conflicting transaction ("txn-mempool-conflict", a double spend) is a different answer and stays refused. */
        internal fun saysAlreadyKnown(said: String?): Boolean = said?.lowercase().orEmpty().let { w -> ALREADY_KNOWN_SAID.any { it in w } && "conflict" !in w }

        private val ALREADY_KNOWN_SAID = listOf("txn-already-known", "txn-already-in-mempool", "transaction already in the mempool",
            "transaction already in block chain", "transaction already known", "tx already known")

        /** ElectrumX's BAD_REQUEST and DAEMON_ERROR: the node judged the transaction and said no. */
        private const val REJECTED_CODE = 1L
        private const val DAEMON_CODE = 2L
    }
}

/** Every bridge answer but a failure before the request was sent means the bridge had the bytes. */
internal fun bridgeGotIt(a: BridgeBroadcast?): Boolean = when (a) {
    null -> false
    is BridgeBroadcast.Failed -> a.why != BridgeWhy.OFFLINE && a.why != BridgeWhy.NO_ROUTE && a.why != BridgeWhy.UNREACHABLE
    else -> true
}
