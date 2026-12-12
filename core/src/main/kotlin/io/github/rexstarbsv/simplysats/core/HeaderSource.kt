// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * What the header sync reads from any header source: a claimed tip height and batches of headers
 * rebuilt on a parent. Every kind of source (JungleBus, an ElectrumX server, an Anvil node) is untrusted:
 * what it sends is a candidate and [HeaderStore] decides. Every failure is an IOException.
 */
interface HeaderFeed {
    /** The bytes of every reply body read so far. */
    val bytesRead: Long

    /** The height the source says its chain has reached. */
    fun tipHeight(): Int

    /** Up to [limit] headers from [start], rebuilt on [parent] (the header held at `start - 1`). */
    fun batch(start: Int, parent: BlockHeader, limit: Int = HeaderSource.BATCH): List<BlockHeader> =
        batchOn(start, parent.hash(), limit)

    /** As [batch], on the header whose hash is [parentHash] (internal order). Throws ParentMismatch when the first does not build on it. */
    fun batchOn(start: Int, parentHash: ByteArray, limit: Int = HeaderSource.BATCH,
                kind: EgressPolicy.TrafficKind = EgressPolicy.TrafficKind.NON_LINKING): List<BlockHeader>

    /**
     * This feed with the headers a proof asks for sent on a circuit group of their own named by [tag] (a [TorGroups.tag]), the
     * byte count shared with this feed. A feed that has no groups answers itself.
     */
    fun withIdentity(tag: String): HeaderFeed = this
}

/**
 * Block headers from a source that speaks the JungleBus block-header API, a bulk header source that Tor
 * reaches:
 *  - `GET /v1/block_header/tip` -> `{"height": <int>, ...}`
 *  - `GET /v1/block_header/list/<start>?limit=<n>` -> `[{"hash", "height", "version", "merkleroot",
 *    "time", "bits", "nonce"}, ...]`: no previous hash, so each header is rebuilt from its fields and
 *    the hash before it, and kept only if its double-SHA256 is the `hash` the source gave and the
 *    heights run on without a gap. `bits` may be hex text or a number.
 * A source is untrusted: what it says is a candidate; [HeaderStore] decides (proof-of-work, linkage,
 * time, the difficulty rule, most work). Everything a source can get wrong is an IOException
 * ([HeaderSourceError], or the transport's own). [bytesRead] counts every reply's body.
 */
class HeaderSource private constructor(
    private val transport: Transport, private val route: () -> Route, private val identity: String, private val read: AtomicLong,
) : HeaderFeed {

    constructor(transport: Transport, route: () -> Route) : this(transport, route, "", AtomicLong())

    override fun withIdentity(tag: String): HeaderFeed = HeaderSource(transport, route, tag, read)

    /** The bytes of every reply body read so far. */
    override val bytesRead: Long get() = read.get()

    class HeaderSourceError(message: String) : IOException(message)

    /** The first header of a batch was not built on the parent asked about: the source's chain differs there. */
    class ParentMismatch(message: String) : IOException(message)

    /** The height the source says its chain has reached. */
    override fun tipHeight(): Int {
        val reply = get("/v1/block_header/tip", 64 * 1024, EgressPolicy.TrafficKind.NON_LINKING)
        val height = ((json(reply, 64 * 1024) as? Map<*, *>)?.get("height") as? Long)
            ?: throw HeaderSourceError("the header source's tip names no height")
        if (height < 0 || height > Int.MAX_VALUE) throw HeaderSourceError("the header source's tip height is not one")
        return height.toInt()
    }

    /**
     * Up to [limit] headers from [start], rebuilt on [parent] (the header held at `start - 1`).
     * Throws [ParentMismatch] when the first one does not rebuild on [parent].
     */
    override fun batch(start: Int, parent: BlockHeader, limit: Int): List<BlockHeader> = batchOn(start, parent.hash(), limit)

    /**
     * As [batch], rebuilt on the header whose hash is [parentHash] (internal order), held or not, sent
     * as [kind] traffic (headers asked for a proof are [EgressPolicy.TrafficKind.PROOF_HEADERS]).
     */
    override fun batchOn(start: Int, parentHash: ByteArray, limit: Int,
                kind: EgressPolicy.TrafficKind): List<BlockHeader> {
        require(limit in 1..BATCH) { "a batch is 1 to $BATCH headers" }
        require(parentHash.size == 32) { "a header's hash is 32 bytes" }
        val reply = get("/v1/block_header/list/$start?limit=$limit", 2 * 1024 * 1024, kind)
        // A row is eight values; more than twice that per header asked for is not a header list.
        val rows = json(reply, 2 * 1024 * 1024, limit * 16 + 1) as? List<*>
            ?: throw HeaderSourceError("the header source's list is not a list")
        if (rows.size > limit) throw HeaderSourceError("the header source sent more headers than were asked for")
        val out = ArrayList<BlockHeader>(rows.size)
        var prevHash = parentHash
        for ((i, row) in rows.withIndex()) {
            val entry = row as? Map<*, *> ?: throw HeaderSourceError("header entry $i is not an object")
            if ((entry["height"] as? Long) != (start + i).toLong()) {
                throw HeaderSourceError("the header source's batch is not contiguous at index $i")
            }
            val header = rebuild(entry, prevHash)
            val want = (entry["hash"] as? String)?.lowercase()
                ?: throw HeaderSourceError("header ${start + i} carries no hash to check against")
            if (header.hashHex() != want) {
                if (i == 0) {
                    // Either the source's chain differs at `start - 1`, or it writes headers in a form
                    // this reader does not rebuild. The next entry tells them apart: rebuilt on the
                    // hash the source gave for this one, it matches when the form is right.
                    if (rows.size > 1 && !rebuildsOn(rows[1], start + 1, want)) {
                        throw HeaderSourceError("the header source's headers do not rebuild to the hashes it gives")
                    }
                    throw ParentMismatch("the header source's header $start is built on another block than the one held at ${start - 1}")
                }
                throw HeaderSourceError("header ${start + i} does not rebuild to the hash the source gave")
            }
            out.add(header)
            prevHash = header.hash()
        }
        return out
    }

    /** Whether [row], at [height], rebuilds to the hash it gives on [parentHex] (display order). */
    private fun rebuildsOn(row: Any?, height: Int, parentHex: String): Boolean {
        val entry = row as? Map<*, *> ?: return false
        if ((entry["height"] as? Long) != height.toLong() || !HASH_HEX.matches(parentHex)) return false
        val want = (entry["hash"] as? String)?.lowercase() ?: return false
        return try {
            rebuild(entry, Hex.decode(parentHex).reversedArray()).hashHex() == want
        } catch (e: HeaderSourceError) {
            false
        }
    }

    private fun identityFor(kind: EgressPolicy.TrafficKind) = if (kind == EgressPolicy.TrafficKind.PROOF_HEADERS) identity else ""

    private fun json(text: String, maxLength: Int, maxValues: Int = Int.MAX_VALUE): Any? = try {
        JsonReader.parse(text, maxLength, maxValues)
    } catch (e: JsonReader.JsonError) {
        throw HeaderSourceError("the header source's reply is not JSON this wallet reads (${e.message})")
    }

    private fun get(path: String, maxBody: Int, kind: EgressPolicy.TrafficKind): String {
        val response = transport.send(kind, route(), "GET", path,
            mapOf("Accept" to "application/json"), null, Http.Limits(maxBodyBytes = maxBody), identity = identityFor(kind))
        read.addAndGet(response.body.size.toLong())
        if (!response.ok) throw HeaderSourceError("the header source answered ${response.status}")
        return response.text()
    }

    private fun rebuild(entry: Map<*, *>, prevHash: ByteArray): BlockHeader {
        fun u32(name: String): Long {
            val v = entry[name] as? Long ?: throw HeaderSourceError("header field $name is not a whole number")
            if (v < 0 || v > 0xffffffffL) throw HeaderSourceError("header field $name is out of range")
            return v
        }
        val bits = when (val b = entry["bits"]) {
            is Long -> b
            is String -> b.toLongOrNull(16) ?: throw HeaderSourceError("header bits are not hex")
            else -> throw HeaderSourceError("header bits are missing")
        }
        if (bits < 0 || bits > 0xffffffffL) throw HeaderSourceError("header bits are out of range")
        val root = entry["merkleroot"] as? String ?: throw HeaderSourceError("header merkle root is missing")
        if (!root.matches(Regex("^[0-9a-fA-F]{64}$"))) throw HeaderSourceError("header merkle root is not 32 bytes of hex")
        val raw = ByteArray(80)
        putLe(raw, 0, u32("version"))
        System.arraycopy(prevHash, 0, raw, 4, 32)
        System.arraycopy(Hex.decode(root.lowercase()).reversedArray(), 0, raw, 36, 32)
        putLe(raw, 68, u32("time"))
        putLe(raw, 72, bits)
        putLe(raw, 76, u32("nonce"))
        return BlockHeader(raw)
    }

    private fun putLe(dst: ByteArray, off: Int, v: Long) {
        for (i in 0 until 4) dst[off + i] = ((v ushr (8 * i)) and 0xff).toByte()
    }

    companion object {
        /** Measured to work at 5,000, kept lower so one slow circuit costs less. */
        const val BATCH = 2000

        private val HASH_HEX = Regex("^[0-9a-f]{64}$")
    }
}

/**
 * Bring a [HeaderStore] up to a header source's tip. Each pass asks from a few headers
 * below the store's tip, so a source whose chain changed there is seen; when its chain differs
 * further down, it steps back, never below the checkpoint. The source's claimed tip is held to what
 * time allows since the checkpoint, so a source cannot send the sync chasing a
 * height that cannot exist.
 *
 * A branch that departs from the chain held is taken only once it carries more work, which can take
 * more than one batch (a deep change of chain, or a source that answers in short pages): the sync
 * reads on, and offers the branch whole each time, up to [MAX_BRANCH] headers. A branch with less
 * work as far as the source has it is left, and the pass says so ([Result.lighter]).
 */
object HeaderSync {

    /** How far below the tip each pass starts, to see a change of chain there. */
    const val OVERLAP = 6

    /** The longest branch read while it carries less work than the chain held: past it, the pass stops. */
    const val MAX_BRANCH = 10 * HeaderSource.BATCH

    /**
     * [lighter]: the source's chain departs from the one held and, as far as it was read, carries
     * less work; the store kept its own.
     */
    data class Result(val fromHeight: Int, val tipHeight: Int, val changed: Boolean, val reorganized: Boolean,
                      val lighter: Boolean = false, val aheadOfClock: Boolean = false,
                      /** No source could help because this device's clock is far behind the chain: set the clock and retry. */
                      val clockFarBehind: Boolean = false)

    /**
     * One pass, with [nowSeconds] this device's clock. Throws an IOException for anything the source
     * sent that is refused; what was taken before that stays, and what was refused changes nothing.
     */
    fun catchUp(store: HeaderStore, source: HeaderFeed, nowSeconds: Long, maxBatches: Int = 1000,
                stop: () -> Boolean = { false }): Result =
        try {
            pass(store, source, nowSeconds, maxBatches, stop)
        } catch (e: HeaderStore.HeaderStoreError) {
            throw HeaderSource.HeaderSourceError("the header source sent a header that is refused: ${e.message}")
        }

    /**
     * What [catchUpAny] did: the [result] of the source that settled the pass ([winner], an index into the
     * sources given; the first that extended the chain, else the first that answered), and one line for
     * each source that failed or that disagreed ([notes], also sent to the log given).
     */
    data class AnyResult(val result: Result, val winner: Int, val notes: List<String>,
                         /** Indexes of the sources that failed outright this pass (down, refused, bad proof-of-work). */
                         val failed: List<Int> = emptyList())

    /**
     * One pass over several header sources, in the order given. Each source is untrusted exactly as
     * one source is: every header it sends is rebuilt, proof-of-work- and difficulty-checked by [store], and
     * moves the chain only if it makes the most-work chain from the checkpoint. Every source is asked each
     * pass (a lagging or lying first source cannot hold the store back); the first to extend the chain is
     * the [AnyResult.winner], and the results are merged. A source that fails (down, refused,
     * bad proof-of-work) or serves a chain that is valid but carries less work, or that ends below the
     * tip held, is logged through [log] and the next is tried. Disagreement changes nothing trusted:
     * the store alone decides. Throws the first source's IOException only when every source failed.
     */
    fun catchUpAny(store: HeaderStore, sources: List<HeaderFeed>, nowSeconds: Long, maxBatches: Int = 1000,
                   stop: () -> Boolean = { false }, log: (String) -> Unit = {}): AnyResult {
        require(sources.isNotEmpty()) { "at least one header source" }
        val notes = ArrayList<String>()
        fun note(m: String) { notes.add(m); log(m) }
        var firstOk: Pair<Int, Result>? = null
        var winner = -1
        var firstError: java.io.IOException? = null
        val failed = ArrayList<Int>()
        var changed = false; var reorganized = false; var lighter = false; var aheadOfClock = false; var clockFarBehind = false; var served = false
        var from = Int.MAX_VALUE
        val tipBefore = store.tipHeight
        val hashBefore = store.tip.hash().toList()
        // The hashes below the tip as held, so the true fork height is known even when the source that caused a
        // reorganisation fails later in the same pass and its own Result is lost (a caller needs the true depth).
        val windowFrom = maxOf(store.checkpointHeight, tipBefore - MAX_BRANCH)
        val heldBefore = (windowFrom..tipBefore).map { store.header(it)?.hash()?.toList() }
        for ((i, source) in sources.withIndex()) {
            if (stop()) break
            val r = try {
                catchUp(store, source, nowSeconds, maxBatches, stop)
            } catch (e: java.io.IOException) {
                note("header source ${i + 1} failed (${e.javaClass.simpleName}: ${e.message})")
                if (firstError == null) firstError = e
                failed.add(i)
                continue
            }
            if (r.aheadOfClock) aheadOfClock = true
            if (r.clockFarBehind) clockFarBehind = true else served = true   // a source that ran under the time-ceiling
            if (r.changed) {
                if (winner < 0) winner = i
                changed = true; from = minOf(from, r.fromHeight)
            }
            if (r.reorganized) reorganized = true
            if (r.lighter) { lighter = true; note("header source ${i + 1} serves a valid chain with less work than the one held; kept ours") }
            if (firstOk == null) firstOk = i to r
        }
        // A source that took a change and then failed still moved the store: see it from the tip itself.
        val moved = store.tip.hash().toList() != hashBefore
        if (moved && !changed) { changed = true; from = minOf(from, tipBefore) }
        if (moved && tipBefore <= store.tipHeight && store.header(tipBefore)?.hash()?.toList() != hashBefore) {
            reorganized = true
            // First height whose header is no longer the one held: scan down from the old tip to the last match.
            var h = tipBefore
            while (h > windowFrom && store.header(h)?.hash()?.toList() != heldBefore[h - windowFrom]) h--
            val fork = if (store.header(h)?.hash()?.toList() == heldBefore[h - windowFrom]) h + 1 else windowFrom
            from = minOf(from, fork)
        }
        if (winner < 0) winner = firstOk?.first ?: 0
        if (firstOk == null && firstError != null) throw firstError
        if (firstOk == null) return AnyResult(Result(store.tipHeight, store.tipHeight, false, false), 0, notes, failed)
        // Conclude FAR_BEHIND (the "set your clock" state) only when the clock, not one bad source, is the cause: a source
        // tripped the time-ceiling (flagged in pass()) and no source served the chain under this clock. A single over-claiming
        // source among serving ones never forces it. The milder BEHIND state (held tip merely dated past the clock, the chain
        // still usable) is decided separately by HeaderService from store.tip.time; flagging it here would wrongly escalate it.
        val clockBehind = clockFarBehind && !served
        val res = Result(if (changed) from else firstOk.second.fromHeight, store.tipHeight, changed, reorganized, lighter && !changed, aheadOfClock, clockBehind)
        return AnyResult(res, winner, notes, failed)
    }

    /** [stop] is asked before each batch: true ends the pass where it is (what was taken stays). */
    private fun pass(store: HeaderStore, source: HeaderFeed, nowSeconds: Long, maxBatches: Int, stop: () -> Boolean): Result {
        val claimed = source.tipHeight()
        val ceiling = store.checkpointHeight + ((nowSeconds - store.header(store.checkpointHeight)!!.time) / 600).coerceAtLeast(0) + 10_000
        if (claimed > ceiling) {
            // The source answered, so this is never a dead network: the ceiling blends the checkpoint's time with THIS
            // device's clock, so a clock set far behind real time pulls it below the real tip and an honest source trips it.
            // Take nothing and FLAG it (clockFarBehind) for any source height that is still a plausible chain height, so the
            // caller can ask the user to set the clock; only an impossible over-claim (a fetch-flood) is refused with an error.
            // Both paths take nothing, so a flood is never acted on. Whether the flag becomes a user notice is decided by
            // catchUpAny across all sources: one over-claiming source cannot force it while another serves under this clock.
            // The claimed height, anchored at the checkpoint's time, implies a real time; a clock set behind by a realistic
            // amount (up to ~50 years, e.g. a dead RTC or a wrong year) still implies a time within that window of this
            // device's clock, so flag it. A height implying a time much further ahead is a source over-claiming (a fetch-flood).
            val impliedRealSeconds = store.header(store.checkpointHeight)!!.time + (claimed.toLong() - store.checkpointHeight) * 600L
            if (store.tip.time > nowSeconds + HeaderStore.MAX_FUTURE_SECONDS || impliedRealSeconds <= nowSeconds + 50L * 365L * 86_400L) {
                return Result(store.tipHeight, store.tipHeight, changed = false, reorganized = false, clockFarBehind = true)
            }
            throw HeaderSource.HeaderSourceError("the header source claims height $claimed, past what time allows ($ceiling) and beyond any plausible chain")
        }
        val before = store.tipHeight
        var lowest = Int.MAX_VALUE
        var reorganized = false
        var start = maxOf(store.checkpointHeight + 1, store.tipHeight + 1 - OVERLAP)
        var stepBack = OVERLAP
        var batches = 0
        var aheadOfClock = false
        // A branch read so far that does not yet carry more work than the chain held: the next batch
        // continues it (the next ask is never made of a parent the store never held).
        var branch: List<BlockHeader> = emptyList()
        var branchStart = 0
        while (start <= claimed && batches < maxBatches && !stop()) {
            batches++
            val parent = branch.lastOrNull() ?: store.header(start - 1)!!
            val headers = try {
                source.batch(start, parent, minOf(HeaderSource.BATCH, claimed - start + 1))
            } catch (e: HeaderSource.ParentMismatch) {
                if (branch.isNotEmpty()) throw HeaderSource.HeaderSourceError("the header source's chain changed while it was read")
                if (start - 1 <= store.checkpointHeight) {
                    throw HeaderSource.HeaderSourceError("the header source's chain does not hold the checkpoint")
                }
                stepBack *= 2
                start = maxOf(store.checkpointHeight + 1, start - stepBack)
                continue
            }
            if (headers.isEmpty()) break
            val offeredFrom = if (branch.isEmpty()) start else branchStart
            val offered = branch + headers
            val outcome = store.offer(offeredFrom, offered, nowSeconds)
            if (outcome.aheadOfClock) aheadOfClock = true
            start += headers.size
            branch = emptyList()
            when (outcome.change) {
                HeaderStore.Change.LIGHTER -> {
                    if (offered.size > MAX_BRANCH) throw HeaderSource.HeaderSourceError("the header source's chain " +
                        "departs from the one held at ${outcome.fromHeight} and, over $MAX_BRANCH headers, carries less work")
                    branch = offered
                    branchStart = offeredFrom
                }
                HeaderStore.Change.NOTHING_NEW -> {}
                HeaderStore.Change.EXTENDED, HeaderStore.Change.REORGANIZED -> {
                    lowest = minOf(lowest, outcome.fromHeight)
                    if (outcome.change == HeaderStore.Change.REORGANIZED) reorganized = true
                }
            }
        }
        val changed = lowest != Int.MAX_VALUE
        return Result(if (changed) lowest else before, store.tipHeight, changed, reorganized, lighter = branch.isNotEmpty(), aheadOfClock = aheadOfClock)
    }
}
