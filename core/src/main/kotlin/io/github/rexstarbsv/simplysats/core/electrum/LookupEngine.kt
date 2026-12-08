// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Transport
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Random

enum class FailReason { UNREACHABLE, TIMEOUT, MALFORMED, REFUSED, LIMIT, DEADLINE, INCONSISTENT, FORGED, BLOCKED, PIN_MISMATCH, STALE }

sealed interface OperatorAnswer {
    val operatorId: String

    /** What one operator reported. [deposits] is empty unless the engine was given a proof checker. */
    class Answered(
        override val operatorId: String,
        val history: List<HistoryEntry>,
        val unspent: List<UnspentEntry>,
        val deposits: List<DepositState>,
    ) : OperatorAnswer

    /** Nothing from this operator is used for this address. The pass is incomplete. */
    class Failed(override val operatorId: String, val reason: FailReason) : OperatorAnswer

    /**
     * The address lists more transactions than a reply may hold, so its history was not read. [unspent] is what this operator lists
     * as unspent there, read instead, or null when that list is over the caps too ([BusyWhy.BOTH_TOO_LONG]) or was not asked this pass
     * ([BusyWhy.BUDGET]). The address is used; nothing more is known of it from this operator.
     */
    class Busy(override val operatorId: String, val unspent: List<UnspentEntry>?, val why: BusyWhy) : OperatorAnswer
}

enum class BusyWhy { LISTED, BOTH_TOO_LONG, BUDGET }

sealed interface UnspentAnswer {
    val operatorId: String

    /** What one operator lists as unspent at an address. A claim: it is held against the coins the wallet means to spend. */
    class Listed(override val operatorId: String, val coins: List<UnspentEntry>) : UnspentAnswer
    class Failed(override val operatorId: String, val reason: FailReason) : UnspentAnswer
}

class UnspentReport(val answers: Map<String, List<UnspentAnswer>>, val deferred: List<Deferral>)

/**
 * One address across the operators that answered. [omitted] maps an operator to the txids another reported and it did not.
 * [heights] gives, for every txid any operator listed, the lowest mined height an operator gave it (0 or below: not mined).
 */
class Merged(val used: Boolean, val txids: Set<String>, val omitted: Map<String, Set<String>>, val heights: Map<String, Int> = emptyMap())

/**
 * How many blocks under the phone's own header tip a transaction must be mined before an operator that left it out can be
 * named for it: an operator one or a few blocks behind is late, not hiding. Mempool lines name nobody.
 */
const val LAG_BLOCKS = 6

/** Where an address was asked: the operator and the circuit of its bucket. */
class Placement(val operatorId: String, val circuit: Circuit)

class LookupReport(
    val purpose: Purpose,
    val answers: Map<String, List<OperatorAnswer>>,
    val deferred: List<Deferral>,
    /** Operators caught sending data that cannot be true. */
    val flagged: Set<String>,
    val placements: Map<String, List<Placement>> = emptyMap(),
) {
    /** True only when every planned operator answered for every address. Otherwise no total may be drawn from it. */
    val complete: Boolean
        get() = deferred.isEmpty() && answers.values.all { l -> l.isNotEmpty() && l.all { it is OperatorAnswer.Answered || it is OperatorAnswer.Busy } }

    /** True when every operator that answered for [address] lists at least one transaction for it, and at least one answered. */
    fun usedByAll(address: String): Boolean {
        val ok = answers[address].orEmpty().filter { it is OperatorAnswer.Answered || it is OperatorAnswer.Busy }
        return ok.isNotEmpty() && ok.all { it is OperatorAnswer.Busy || (it as OperatorAnswer.Answered).history.isNotEmpty() }
    }

    /** This report and any [more] (a routine pass and a later second-source pass, say) read together for one address. */
    fun merged(address: String, vararg more: LookupReport): Merged {
        val ok = (listOf(this) + more).flatMap { it.answers[address].orEmpty() }.filterIsInstance<OperatorAnswer.Answered>()
        val all = ok.flatMap { a -> a.history.map { it.txid } }.toSet()
        val omitted = ok.mapNotNull { a ->
            val have = a.history.map { it.txid }.toSet()
            (all - have).takeIf { it.isNotEmpty() }?.let { a.operatorId to it }
        }.toMap()
        val heights = HashMap<String, Int>()
        // the lowest height any reporter gave (a mined one beats a mempool one): a reporter that lists a transaction at the tip cannot shield an omitter
        for (a in ok) for (h in a.history) heights.merge(h.txid, h.height) { x, y -> if (x <= 0) y else if (y <= 0) x else minOf(x, y) }
        val busy = (listOf(this) + more).any { r -> r.answers[address].orEmpty().any { it is OperatorAnswer.Busy } }
        return Merged(all.isNotEmpty() || busy, all, omitted, heights)
    }

    /**
     * What [merged] says an operator left out, cut to the lines that may name it: mined at a height from 1 to [tip] less [lag],
     * the tip being the phone's own held header tip and not any operator's claim. A line in the mempool, or newer than that,
     * is a transaction an honest operator may not have seen yet. Operator to the txids that may name it.
     */
    fun blamable(address: String, tip: Int, lag: Int, vararg more: LookupReport): Map<String, Set<String>> {
        val m = merged(address, *more)
        val deepest = tip.toLong() - lag
        return m.omitted.mapNotNull { (op, txids) ->
            txids.filter { t -> (m.heights[t] ?: 0).let { it >= 1 && it <= deepest } }.toSet().takeIf { it.isNotEmpty() }?.let { op to it }
        }.toMap()
    }
}

class EngineConfig(
    val limits: ElectrumClient.Limits = ElectrumClient.Limits(),
    val passDeadlineMs: Long = 600_000,
    val maxRequestsPerOperatorPerPass: Int = 4_000,
    /** Bytes of replies one pass may read, whatever its requests: a pass that reads more ends with a limit failure. */
    val maxBytesPerPass: Long = 64L shl 20,
    /**
     * Time spent on attempts that got no answer at all (an open or a request that timed out or broke), counted from the
     * last reply, after which the pass asks nothing more and ends incomplete. A paced wait is not counted.
     */
    val stallMs: Long = 90_000,
    val rateMaxRequests: Int = 30,
    val rateWindowMs: Long = 10_000,
    val jitterMinMs: Long = 50,
    val jitterMaxMs: Long = 700,
    val maxHistoryForProofs: Int = 100,
    /** Ask `listunspent` too and hold it against the history. A scan that reads whole transactions leaves it off. */
    val withUnspent: Boolean = true,
    /**
     * Bytes of replies one pass may read for transactions too long to hold, over and above [maxBytesPerPass] (which they never count
     * against): past it the transaction being read is cut and left for a later pass.
     */
    val maxBigBytesPerPass: Long = 128L shl 20,
    /** A transaction reply over this many bytes counts as big: the first bytes of it are then moved from the pass's own budget to the big one. */
    val bigReplyBytes: Long = 6_000_256,
    /**
     * Bytes of replies one pass may read for addresses too busy to list (the history that was too long to read, and the unspent
     * lists asked instead), which count against this and never against [maxBytesPerPass]. Past it a busy address is left for a later pass.
     */
    val maxBusyBytesPerPass: Long = 16L shl 20,
    /**
     * A streamed reply must keep this many bytes a second of the transaction it carries (decoded: half the hex on the wire) once [streamGraceMs]
     * have passed, or it is ended: a trickle does not hold a fetch for minutes. 8 KB/s decoded is 16 KB/s on the wire, which a slow onion circuit meets;
     * a 32 MB transaction at that rate takes 67 minutes. The Tor transport ends every streamed read at 1,280 s (64 MB / 50 KB/s), so the least rate that finishes a 32 MB transaction is 25 KB/s of transaction (50 KB/s on the wire); [maxLongReadMsPerRead] is not reached there.
     */
    val minStreamBytesPerSecond: Long = 8_000,
    val streamGraceMs: Long = 30_000,
    /** The most time one pass spends on replies too long to hold (one hour; one operator at most half of it), and the most one such read may take (half an hour). Time spent on them does not count against the pass deadline. */
    val maxLongReadMsPerPass: Long = 3_600_000,
    val maxLongReadMsPerRead: Long = 1_800_000,
)

/** What [RestoreScan] asks of an engine: one round of addresses under a purpose. */
fun interface Lookups {
    fun lookup(addresses: List<String>, purpose: Purpose): LookupReport
}

/**
 * Runs a [Plan] over a transport. Each bucket gets its own connection and circuit, buckets start at the planned
 * random offsets, and every request is preceded by a random pause and held to a per-operator rate. Time and sleeping
 * are injected so tests run on a fake clock. With a [checker] it also fetches each transaction and merkle proof on
 * the same connection and holds every claim against them. A [Pass] shares the limits between several rounds and the
 * follow-up calls that go with them.
 */
class LookupEngine(
    private val transport: ElectrumTransport,
    val spreader: Spreader,
    private val config: EngineConfig = EngineConfig(),
    private val clock: () -> Long,
    private val sleeper: (Long) -> Unit,
    private val random: Random = SecureRandom(),
    private val checker: MerkleProofChecker? = null,
    /** The version byte of the addresses asked about: mainnet unless a regtest or test chain says otherwise. */
    private val version: Int = Address.P2PKH_MAINNET,
) : Lookups {
    private class Budget {
        var requests = 0
        val stamps = ArrayDeque<Long>()
    }

    private class Abandon(val reason: FailReason) : Exception(reason.name)

    private val bytes = java.util.concurrent.atomic.AtomicLong()
    private val bigBytes = java.util.concurrent.atomic.AtomicLong()
    private val allBytes = java.util.concurrent.atomic.AtomicLong()

    /** Asked inside every streamed read: true when the user has called the scan off. A read then ends and nothing is blamed. */
    @Volatile var cancelCheck: () -> Boolean = { false }

    /** What the engine is doing now, for a progress line: when the request in flight was sent (0: none), and the long read in progress (bytes so far, 0: none). */
    @Volatile var requestSentAtMs: Long = 0
        private set
    @Volatile var longReadBytes: Long = 0
        private set
    /** The operator the last connection was opened to: the "server" of a progress line. */
    @Volatile var lastOperatorId: String = ""
        private set

    /** The bytes of replies that count against a pass's own budget: not those of busy addresses or of transactions too long to hold ([bigBytesRead], [allBytesRead] has them all). */
    val bytesRead: Long get() = bytes.get()

    /** Every byte of every reply, busy and long ones included: the figure for "data used". [bytesRead] is what counts against a pass's own budget. */
    val allBytesRead: Long get() = allBytes.get()

    /** The bytes of replies read for transactions too long to hold, in all passes. */
    val bigBytesRead: Long get() = bigBytes.get()

    /** A circuit no bucket has used. */
    fun freshCircuit(traffic: Traffic): Circuit = Circuit(traffic, Hex.encode(ByteArray(16).also { random.nextBytes(it) }))

    /** One round in a pass of its own. */
    override fun lookup(addresses: List<String>, purpose: Purpose): LookupReport {
        val pass = Pass()
        try {
            return pass.lookup(addresses, purpose)
        } finally {
            pass.close()
        }
    }

    /** A pass. With [unbounded] the deadline is not applied: a restore or an import reads a wallet of any size, and ends at the user's cancel, the request cap or a server's own failure. */
    fun newPass(unbounded: Boolean = false): Pass = Pass(unbounded)

    /**
     * One pass: the rate limits, request caps and deadline are shared by every round and every follow-up call (a
     * transaction, a proof) made in it, and at most one connection is kept open, the last one used.
     */
    inner class Pass internal constructor(private val unbounded: Boolean = false) {
        private val budgets = HashMap<String, Budget>()
        private val start = clock()
        private var passBytes = 0L
        private var passBigBytes = 0L
        private var passBusyBytes = 0L
        private var passLongMs = 0L
        private val bigBytesBy = HashMap<String, Long>()
        private val silent = HashMap<String, Int>()

        /** How many streamed reads of this pass an operator left without a single byte. */
        fun silentReads(operatorId: String): Int = silent[operatorId] ?: 0
        private val longMsBy = HashMap<String, Long>()

        /** Time since the pass began, less what long reads took: they have their own allowance and never end the pass by the clock. */
        private fun passElapsed(extraLong: Long = 0L): Long = clock() - start - passLongMs - extraLong

        /** Time this pass has spent on long reads, for a scan to leave out of its own deadline. */
        val longReadMs: Long get() = passLongMs
        private var held: Held? = null
        private var deadMs = 0L

        /** True while a connection's version line is read: that reply proves a socket, not that the operator serves data, so it does not clear the stall clock. */
        private var handshaking = false

        /** True once the operators stopped answering for [EngineConfig.stallMs]: nothing more is asked in this pass, and nobody is blamed. */
        val stalled: Boolean get() = deadMs >= config.stallMs

        private fun guardStall() { if (stalled) throw NoAnswer() }

        /** Runs [block], an attempt on the network: the time of one that fails without an answer counts toward the stall bound, any reply ends it. */
        private fun <T> attempt(resetOnSuccess: Boolean = !handshaking, block: () -> T): T {
            guardStall()
            val t0 = clock()
            try {
                val r = block()
                if (resetOnSuccess) deadMs = 0
                return r
            } catch (x: ElectrumException) {
                deadMs = 0
                throw x
            } catch (x: IOException) {
                deadMs += (clock() - t0).coerceAtLeast(0)
                throw x
            }
        }

        /** Operators one of whose endpoints showed a key that is not its pin, though another endpoint served: flagged all the same. */
        private val pinMismatched = LinkedHashSet<String>()

        private inner class Held(val key: String, val conn: ElectrumConnection, val client: ElectrumClient)

        /** [busy] are addresses known to list more than a reply holds: their unspent list is asked, not their history. */
        fun lookup(addresses: List<String>, purpose: Purpose, busy: Set<String> = emptySet()): LookupReport {
            val scripts = addresses.distinct().associateWith {
                Address.scriptForP2pkhAddress(it, version) ?: throw IllegalArgumentException("not a P2PKH address")
            }
            val plan = spreader.plan(scripts.keys.toList(), purpose)
            val answers = LinkedHashMap<String, MutableList<OperatorAnswer>>()
            val flagged = LinkedHashSet<String>()
            val placements = LinkedHashMap<String, MutableList<Placement>>()
            var previousEnd = clock()
            for (batch in plan.batches) {
                waitGap(previousEnd, batch)
                for (a in batch.addresses) placements.getOrPut(a) { ArrayList() } += Placement(batch.operator.id, batch.circuit)
                runBatch(batch, scripts, answers, flagged, busy)
                previousEnd = clock()
            }
            return LookupReport(purpose, answers, plan.deferred, flagged + pinMismatched, placements)
        }

        /**
         * What [purpose]'s operator says is unspent at each of [addresses] (`listunspent` only), planned, spread over
         * buckets and paced as [lookup] is. Nothing from a failed or deferred address is a statement.
         */
        fun unspent(
            addresses: List<String>, purpose: Purpose, rank: Int = 1, avoid: ((String) -> Set<String>)? = null,
            tipCheck: ((ServerTip) -> Boolean)? = null,
        ): UnspentReport {
            val scripts = addresses.distinct().associateWith {
                Address.scriptForP2pkhAddress(it, version) ?: throw IllegalArgumentException("not a P2PKH address")
            }
            val plan = spreader.plan(scripts.keys.toList(), purpose, rank, avoid)
            val answers = LinkedHashMap<String, MutableList<UnspentAnswer>>()
            var previousEnd = clock()
            for (batch in plan.batches) {
                waitGap(previousEnd, batch)
                val opId = batch.operator.id
                fun record(address: String, a: UnspentAnswer) { answers.getOrPut(address) { ArrayList() } += a }
                var client = try {
                    acquire(batch.operator, batch.circuit)
                } catch (x: IOException) {
                    for (a in batch.addresses) record(a, UnspentAnswer.Failed(opId, reasonOf(x)))
                    previousEnd = clock()
                    continue
                }
                var broke = false
                for ((i, address) in batch.addresses.withIndex()) {
                    try {
                        record(address, UnspentAnswer.Listed(opId, client.unspent(Scripthash.ofScript(scripts.getValue(address)))))
                    } catch (x: HistoryTooLong) {
                        // this address only: said as a failure of its own, the rest of the bucket is asked
                        record(address, UnspentAnswer.Failed(opId, FailReason.LIMIT))
                        if (!x.inStep) {
                            drop()
                            try { client = acquire(batch.operator, batch.circuit) } catch (e: IOException) {
                                for (j in i + 1 until batch.addresses.size) record(batch.addresses[j], UnspentAnswer.Failed(opId, reasonOf(e)))
                                broke = true
                                break
                            }
                        }
                    } catch (x: ServerRefused) {
                        record(address, UnspentAnswer.Failed(opId, FailReason.REFUSED))
                    } catch (x: IOException) {
                        drop()
                        for (j in i until batch.addresses.size) record(batch.addresses[j], UnspentAnswer.Failed(opId, reasonOf(x)))
                        broke = true
                        break
                    }
                }
                if (tipCheck != null && broke) {
                    // the lists given before the break were never held against the operator's tip: an operator must not skip the check by closing the stream
                    for (a in batch.addresses) answers[a]?.let { l ->
                        if (l.lastOrNull() is UnspentAnswer.Listed) l[l.lastIndex] = UnspentAnswer.Failed(opId, FailReason.STALE)
                    }
                }
                if (tipCheck != null && !broke) {
                    // asked last, on the connection that gave the lists: that operator's view at that moment. It catches an operator
                    // that lags, not one that lies about its tip, and not a spend that is only in the mempool.
                    val ok = try { tipCheck(client.tip()) } catch (x: IOException) { false }
                    // headers.subscribe leaves the session subscribed: the next block would arrive as an unsolicited line and fail the
                    // next call's id check, so this connection is not used again
                    drop()
                    if (!ok) for (a in batch.addresses) answers[a]?.let { l ->
                        if (l.lastOrNull() is UnspentAnswer.Listed) l[l.lastIndex] = UnspentAnswer.Failed(opId, FailReason.STALE)
                    }
                }
                previousEnd = clock()
            }
            return UnspentReport(answers, plan.deferred)
        }

        /** The bucket's random gap, waited from the end of the one before it: a long bucket never shortens the gap after it. */
        private fun waitGap(previousEnd: Long, batch: Batch) {
            val wait = previousEnd + batch.gapMs - clock()
            if (wait > 0) sleeper(wait)
        }

        /** Runs [block] on a connection to [operator] under [circuit]; the one kept open is reused when it is the same. */
        fun <T> withClient(operator: Operator, circuit: Circuit, block: (ElectrumClient) -> T): T {
            val client = acquire(operator, circuit)
            try {
                return block(client)
            } catch (x: ServerRefused) {
                throw x
            } catch (x: IOException) {
                drop()
                throw x
            }
        }

        fun close() = drop()

        private fun drop() {
            val h = held ?: return
            held = null
            try { h.conn.close() } catch (_: IOException) {}
        }

        private fun acquire(operator: Operator, circuit: Circuit): ElectrumClient {
            val key = operator.id + "/" + circuit.token
            held?.let { if (it.key == key) return it.client }
            drop()
            var conn: ElectrumConnection? = null
            var failure: IOException = IOException("no route")
            for (e in operator.endpoints) {
                try {
                    // a connection that opens is not a reply: only data is, so a network that connects and then says nothing still runs the stall clock
                    conn = attempt(resetOnSuccess = false) { transport.open(e, circuit) }
                    break
                } catch (x: IOException) {
                    if (x is Transport.PinMismatch) pinMismatched += operator.id
                    if (failure !is Transport.PinMismatch) failure = x
                }
            }
            if (conn == null) throw failure
            val client = ElectrumClient(paced(conn, budgets.getOrPut(operator.id) { Budget() }, operator.id), config.limits)
            try {
                handshaking = true
                client.serverVersion()
            } catch (x: IOException) {
                try { conn.close() } catch (_: IOException) {}
                throw x
            } finally {
                handshaking = false
            }
            lastOperatorId = operator.id
            held = Held(key, conn, client)
            return client
        }

        private fun runBatch(
            batch: Batch,
            scripts: Map<String, ByteArray>,
            answers: MutableMap<String, MutableList<OperatorAnswer>>,
            flagged: MutableSet<String>,
            knownBusy: Set<String>,
        ) {
            val opId = batch.operator.id
            fun record(address: String, a: OperatorAnswer) { answers.getOrPut(address) { ArrayList() } += a }
            fun failRest(from: Int, reason: FailReason) {
                for (i in from until batch.addresses.size) record(batch.addresses[i], OperatorAnswer.Failed(opId, reason))
            }

            var client = try {
                acquire(batch.operator, batch.circuit)
            } catch (x: IOException) {
                if (x is Transport.PinMismatch) flagged += opId
                failRest(0, reasonOf(x))
                return
            }
            /** What the bytes read since [from] cost the busy share of the pass and not the pass's own. */
            fun moveToBusy(from: Long) {
                val d = passBytes - from
                if (d > 0) { passBytes -= d; passBusyBytes += d; bytes.addAndGet(-d) }
            }
            /** The unspent list of a busy address, read instead of its history, as far as the busy share of the pass allows. */
            fun busyRead(script: ByteArray): Pair<OperatorAnswer, Boolean> {
                if (passBusyBytes >= config.maxBusyBytesPerPass) return OperatorAnswer.Busy(opId, null, BusyWhy.BUDGET) to false
                val from = passBytes
                try {
                    return OperatorAnswer.Busy(opId, client.unspent(Scripthash.ofScript(script)), BusyWhy.LISTED) to false
                } catch (x: HistoryTooLong) {
                    return OperatorAnswer.Busy(opId, null, BusyWhy.BOTH_TOO_LONG) to !x.inStep
                } finally {
                    moveToBusy(from)
                }
            }
            for ((i, address) in batch.addresses.withIndex()) {
                val from = passBytes
                try {
                    var cut = false
                    if (address in knownBusy) {
                        val (a, c) = busyRead(scripts.getValue(address))
                        record(address, a); cut = c
                    } else {
                        try {
                            record(address, lookupOne(client, opId, scripts.getValue(address)))
                        } catch (x: HistoryTooLong) {
                            // this address only: the rest of the bucket goes on
                            moveToBusy(from)
                            if (!x.inStep) { drop(); client = try { acquire(batch.operator, batch.circuit) } catch (e: IOException) { failRest(i, reasonOf(e)); return } }
                            val (a, c) = busyRead(scripts.getValue(address))
                            record(address, a); cut = c
                        }
                    }
                    if (cut) { drop(); client = try { acquire(batch.operator, batch.circuit) } catch (e: IOException) { failRest(i + 1, reasonOf(e)); return } }
                } catch (x: Abandon) {
                    if (x.reason == FailReason.FORGED) flagged += opId
                    drop()
                    failRest(i, x.reason)
                    return
                } catch (x: ServerRefused) {
                    record(address, OperatorAnswer.Failed(opId, FailReason.REFUSED))
                } catch (x: IOException) {
                    if (x is ProtocolViolation) flagged += opId
                    drop()
                    failRest(i, reasonOf(x))
                    return
                }
            }
        }

        private fun paced(inner: ElectrumConnection, budget: Budget, operatorId: String) = object : ElectrumConnection {
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                guardStall()
                if (!unbounded && passElapsed() > config.passDeadlineMs) throw DeadlineExceeded()
                if (budget.requests >= config.maxRequestsPerOperatorPerPass) throw LimitExceeded("too many requests")
                if (passBytes >= config.maxBytesPerPass) throw LimitExceeded("too many bytes")
                budget.requests++
                val span = config.jitterMaxMs - config.jitterMinMs + 1
                sleeper(config.jitterMinMs + (random.nextLong() and Long.MAX_VALUE) % span)
                val now = clock()
                while (budget.stamps.isNotEmpty() && budget.stamps.first() <= now - config.rateWindowMs) budget.stamps.removeFirst()
                if (budget.stamps.size >= config.rateMaxRequests) sleeper(budget.stamps.first() + config.rateWindowMs - now)
                budget.stamps.addLast(clock())
                if (!unbounded && passElapsed() > config.passDeadlineMs) throw DeadlineExceeded()
                requestSentAtMs = clock()
                val reply = attempt { try { inner.exchange(request, timeoutMs, maxResponseBytes) } finally { requestSentAtMs = 0 } }
                // a connection that keeps to its cap never hands over more than it: what is counted is what it would have read
                val read = minOf(reply.size.toLong(), maxResponseBytes.toLong()) + 1L
                bytes.addAndGet(read)
                allBytes.addAndGet(read)
                passBytes += read
                return reply
            }

            override fun exchangeStream(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): java.io.InputStream {
                guardStall()
                if (!unbounded && passElapsed() > config.passDeadlineMs) throw DeadlineExceeded()
                if (budget.requests >= config.maxRequestsPerOperatorPerPass) throw LimitExceeded("too many requests")
                if (passBytes >= config.maxBytesPerPass) throw LimitExceeded("too many bytes")
                budget.requests++
                val span = config.jitterMaxMs - config.jitterMinMs + 1
                sleeper(config.jitterMinMs + (random.nextLong() and Long.MAX_VALUE) % span)
                val now = clock()
                while (budget.stamps.isNotEmpty() && budget.stamps.first() <= now - config.rateWindowMs) budget.stamps.removeFirst()
                if (budget.stamps.size >= config.rateMaxRequests) sleeper(budget.stamps.first() + config.rateWindowMs - now)
                budget.stamps.addLast(clock())
                if (!unbounded && passElapsed() > config.passDeadlineMs) throw DeadlineExceeded()
                requestSentAtMs = clock()
                val t0 = clock()
                // opening the stream is not a reply: only bytes of it are (see counted), so a stream that never sends one adds its wait to the stall time
                return counted(operatorId, try { inner.exchangeStream(request, timeoutMs, maxResponseBytes) } catch (e: java.io.IOException) {
                    requestSentAtMs = 0
                    if (e !is ElectrumException) deadMs += (clock() - t0).coerceAtLeast(0)
                    throw e
                })
            }

            override fun close() = inner.close()
        }

        /**
         * Counts a streamed reply as it is read. Up to [EngineConfig.bigReplyBytes] it is counted like any reply; past that it is a
         * transaction too long to hold, and everything of it moves to the big budget, which it may not overrun ([BigBudgetSpent]).
         */
        private fun counted(operatorId: String, inner: java.io.InputStream): java.io.InputStream = object : java.io.InputStream() {
            var n = 0L
            var big = false
            var done = false
            val startMs = clock()
            var lastByteMs = startMs

            private fun add(k: Int) {
                requestSentAtMs = 0
                // bytes arriving are an answer for the stall rule, so one slow transaction never stalls the pass: the floor below cuts it, it is read from another operator or set aside, and the rest of the pass goes on
                if (k > 0) { deadMs = 0; lastByteMs = clock() }
                allBytes.addAndGet(k.toLong())
                n += k
                if (!big && n > config.bigReplyBytes) {
                    big = true
                    bytes.addAndGet(-(n - k)); passBytes -= (n - k)
                    bigBytes.addAndGet(n - k); passBigBytes += (n - k)
                }
                val elapsed = clock() - startMs
                if (big) {
                    bigBytes.addAndGet(k.toLong()); passBigBytes += k; longReadBytes = n
                    val mine = (bigBytesBy[operatorId] ?: 0L) + k
                    bigBytesBy[operatorId] = mine
                    // one operator may spend only half of the shares (when there is another to ask): a liar cannot burn them all, and what it spent rotates to the next
                    val ops = spreader.operators.size
                    if (passBigBytes > config.maxBigBytesPerPass) throw BigBudgetSpent()
                    if (ops > 1 && mine > config.maxBigBytesPerPass / 2) throw LongReadCut(n)
                    if (elapsed > config.maxLongReadMsPerRead) throw LongReadCut(n)
                    if (ops > 1 && (longMsBy[operatorId] ?: 0L) + elapsed > config.maxLongReadMsPerPass / 2) throw LongReadCut(n)
                    if (passLongMs + elapsed > config.maxLongReadMsPerPass) throw BigBudgetSpent()
                }
                else { bytes.addAndGet(k.toLong()); passBytes += k }
                // a stream that has not kept the slowest link's rate (decoded bytes) after the grace is a cut read; so is one that outlives the pass or is called off, as a pass's own end
                if (elapsed > config.streamGraceMs && n / 2 < (elapsed - config.streamGraceMs) * config.minStreamBytesPerSecond / 1000) throw TooSlow()
                if (cancelCheck()) throw DeadlineExceeded()
                if (!unbounded && passElapsed(if (big) elapsed else 0L) > config.passDeadlineMs) throw DeadlineExceeded()
            }

            /**
             * A long reply that stalls, is cut or is too slow is [LongReadCut]: the source tries another operator for it, and only a
             * contradiction by that operator counts against the first. The pass's share spent, its deadline, or a cancel leave it for a later pass.
             */
            private fun <T> guard(f: () -> T): T = try { f() } catch (e: java.io.IOException) {
                // time with no byte (a stream that broke or timed out) counts toward the stall bound; a cut at the floor, our own ends and a server's word count for nothing
                if (e !is TooSlow && e !is BigBudgetSpent && e !is DeadlineExceeded && e !is LimitExceeded && e !is ElectrumException) deadMs += (clock() - lastByteMs).coerceAtLeast(0)
                if (n == 0L && e !is BigBudgetSpent && e !is DeadlineExceeded) silent.merge(operatorId, 1, Int::plus)
                if (e is TooSlow) { longReadBytes = 0; throw LongReadCut(n) }          // a rate cut is a cut, long or short: the next operator is asked
                if (big) {
                    longReadBytes = 0
                    if (e is BigBudgetSpent) throw e
                    if (e is DeadlineExceeded) throw BigBudgetSpent()
                    throw LongReadCut(n)
                }
                throw e
            }

            override fun read(): Int {
                val b = guard { inner.read().also { if (it >= 0) add(1) } }
                if (b < 0) end()
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val k = guard { inner.read(b, off, len).also { if (it > 0) add(it) } }
                if (k < 0) end()
                return k
            }

            private fun end() {
                if (done) return
                done = true
                if (big) { bigBytes.incrementAndGet(); passBigBytes++; passLongMs += clock() - startMs; longMsBy.merge(operatorId, clock() - startMs, Long::plus); longReadBytes = 0 } else { bytes.incrementAndGet(); passBytes++ }
            }

            override fun close() { if (!done && big) { passLongMs += clock() - startMs; longMsBy.merge(operatorId, clock() - startMs, Long::plus); longReadBytes = 0 }; inner.close() }
        }
    }

    private fun lookupOne(client: ElectrumClient, opId: String, script: ByteArray): OperatorAnswer {
        val sh = Scripthash.ofScript(script)
        val history = client.history(sh)
        val unspent = if (config.withUnspent) client.unspent(sh) else emptyList()
        if (unspentNotInHistory(history, unspent)) throw Abandon(FailReason.INCONSISTENT)
        val chk = checker ?: return OperatorAnswer.Answered(opId, history, unspent, emptyList())
        if (history.size > config.maxHistoryForProofs) throw LimitExceeded("too many lines to prove")
        val deposits = history.map { DepositCheck.check(client, it, script, chk) }
        if (deposits.any { it is DepositState.BadSource }) throw Abandon(FailReason.FORGED)
        if (unspentNotPaid(deposits, unspent)) throw Abandon(FailReason.FORGED)
        return OperatorAnswer.Answered(opId, history, unspent, deposits)
    }

    /** No operator answered for the stall bound. A timeout, so the pass is incomplete and no operator is blamed. */
    private class NoAnswer : SocketTimeoutException("no answer from the network")

    private fun reasonOf(x: IOException): FailReason = when (x) {
        is ProtocolViolation -> FailReason.MALFORMED
        is ServerRefused -> FailReason.REFUSED
        is LimitExceeded -> FailReason.LIMIT
        is DeadlineExceeded -> FailReason.DEADLINE
        is Transport.EgressBlocked -> FailReason.BLOCKED
        is Transport.PinMismatch -> FailReason.PIN_MISMATCH
        is SocketTimeoutException -> FailReason.TIMEOUT
        else -> FailReason.UNREACHABLE
    }
}

class ChainScan(
    /** The highest index any operator reported use for, or null when none. Meaningful only when [complete]. */
    val lastUsed: Int?,
    val scanned: Int,
    val complete: Boolean,
    val flagged: Set<String>,
    /** Operators that left out a mined line another reported, at least [LAG_BLOCKS] under the phone's tip: still to be held against a proof. */
    val disagreeing: Set<String>,
    /** True when the scan stopped because one operator's word alone had carried it [RestoreScan.unprovenWindows] windows on: nobody is blamed. */
    val unproven: Boolean = false,
    /** For each operator in [disagreeing], the txids it left out: the ledger names it only when one of them is proven. */
    val omissions: Map<String, Set<String>> = emptyMap(),
)

/**
 * A restore scan of one chain: two operators per address, on until [gapLimit] unused addresses follow the last used one.
 * One operator's word alone widens the search, but never past [unprovenWindows] windows beyond the last address both
 * operators list: such a scan ends incomplete and blames neither, since without a proof an invented line and an omission
 * look alike.
 */
class RestoreScan(
    private val engine: Lookups,
    private val gapLimit: Int = 20,
    private val maxIndex: Int = 100_000,
    private val unprovenWindows: Int = 3,
    /** The phone's own held header tip. With none given nobody is named: an operator is never named against a tip not known. */
    private val tip: () -> Int = { 0 },
    private val lag: Int = LAG_BLOCKS,
) {
    /** [onChecked] hears, after every batch the sources answered, how many addresses of this chain have been read so far. */
    fun scanChain(onChecked: (Int) -> Unit = {}, cancelled: () -> Boolean = { false }, address: (Int) -> String): ChainScan {
        var lastUsed = -1
        var lastBoth = -1
        var end = 0
        val flagged = LinkedHashSet<String>()
        val disagreeing = LinkedHashSet<String>()
        val omissions = LinkedHashMap<String, MutableSet<String>>()
        fun result(complete: Boolean, unproven: Boolean = false) = ChainScan(lastUsed.takeIf { it >= 0 }, end, complete, flagged, disagreeing, unproven, omissions)
        while (end < lastUsed + 1 + gapLimit) {
            if (cancelled()) return result(false)
            val target = lastUsed + 1 + gapLimit
            if (target > maxIndex) return result(false)
            val addrs = (end until target).map(address)
            val report = engine.lookup(addrs, Purpose.RESTORE)
            flagged += report.flagged
            if (!report.complete) return result(false)
            val deepTip = tip()
            for ((i, a) in addrs.withIndex()) {
                val m = report.merged(a)
                for ((op, txids) in report.blamable(a, deepTip, lag)) { disagreeing += op; omissions.getOrPut(op) { LinkedHashSet() } += txids }
                if (m.used) lastUsed = maxOf(lastUsed, end + i)
                if (report.usedByAll(a)) lastBoth = maxOf(lastBoth, end + i)
            }
            end = target
            onChecked(end)
            if (lastUsed > lastBoth && end - (lastBoth + 1) >= unprovenWindows * gapLimit) {
                disagreeing.clear()
                omissions.clear()
                return result(false, unproven = true)
            }
        }
        return result(true)
    }
}

/** True when some unspent line has no history line at its txid and height. */
internal fun unspentNotInHistory(history: List<HistoryEntry>, unspent: List<UnspentEntry>): Boolean {
    val seen = HashSet<Pair<String, Int>>(history.size * 2)
    for (h in history) seen.add(h.txid to h.height)
    return unspent.any { (it.txid to it.height) !in seen }
}

/** True when the first deposit at some unspent line's txid does not pay that output. Throws when a txid has no deposit. */
internal fun unspentNotPaid(deposits: List<DepositState>, unspent: List<UnspentEntry>): Boolean {
    val first = HashMap<String, DepositState>(deposits.size * 2)
    for (d in deposits) first.putIfAbsent(d.txid, d)
    for (u in unspent) {
        val paid = when (val d = first.getValue(u.txid)) {
            is DepositState.Proven -> d.paid
            is DepositState.Reported -> d.paid
            else -> emptyList()
        }
        if (paid != null && paid.none { it.vout == u.vout && it.value == u.value }) return true
    }
    return false
}
