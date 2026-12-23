// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Broadcaster
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan
import io.github.rexstarbsv.simplysats.core.bridgeGotIt
import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy
import io.github.rexstarbsv.simplysats.core.bridge.BroadcastExtra
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumAddressSource
import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.electrum.NotEnoughOperators
import io.github.rexstarbsv.simplysats.core.electrum.Purpose
import io.github.rexstarbsv.simplysats.core.electrum.ServerRefused
import io.github.rexstarbsv.simplysats.core.electrum.Traffic
import io.github.rexstarbsv.simplysats.core.ledger.ClockState
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.HeaderStart
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.SyncOutcome
import java.io.IOException
import java.security.SecureRandom

/** What a scan for a sweep gave: every coin the sources list at the keys, each with the state the proof here gave it. */
sealed interface ScanOutcome {
    /** [asked] operators were asked, [answered] of them read every address they were given. */
    class Done(val coins: List<WatchOnlyScan.Coin>, val asked: Int, val answered: Int,
               /** The proven depth reached on each chain, to give back as `known` to a deeper scan. */
               val known: Pair<Long, Long> = -1L to -1L,
               /** Coins the sources listed and the scan left unread (a long transaction's smallest outputs, a crowded address's small coins): how many and what they add up to. They are left behind, and the sweep says so. */
               val notListedCount: Int = 0, val notListedSats: Long = 0) : ScanOutcome

    /**
     * Nothing complete: [coins] are the proven ones at addresses whose whole history was read, for a caller that says the
     * scan is not finished; [known] is the depth reached, so the next try continues from there.
     */
    class Unavailable(val notice: Notice, val known: Pair<Long, Long> = -1L to -1L,
                      val coins: List<WatchOnlyScan.Coin> = emptyList()) : ScanOutcome
}

sealed interface BroadcastOutcome {
    data object Accepted : BroadcastOutcome

    /** The network answered that it will not take the transaction. */
    data object Rejected : BroadcastOutcome

    /** No answer came back: the transaction may or may not have been taken. */
    data object Lost : BroadcastOutcome
}

/** The sweep cannot start: no route, no headers, or the header chain's checkpoint is missing. */
class SweepUnavailable(val notice: Notice) : IOException("the sweep cannot start")

/** One sweep's own view of the network: its own engine and spreader secret, never the wallet's, on circuits of the sweep kind. */
interface SweepSession : AutoCloseable {
    val chain: Chain

    /** Coins at the public keys (a paper key: both encodings for an uncompressed WIF). */
    fun scanKeys(pubKeys: List<ByteArray>): ScanOutcome

    /**
     * Coins at chains 0 and 1 of an account node, [gap] unused addresses past the last used on each, continuing from the
     * depth [known] (receive, change) an earlier try of the same account reached.
     */
    fun scanAccount(xpub: String, gap: Int, known: Pair<Long, Long> = -1L to -1L): ScanOutcome

    fun broadcast(raw: ByteArray, txid: String): BroadcastOutcome

    /** Whether any source has the transaction (the mempool included). */
    fun seen(txid: String): Boolean

    override fun close() {}
}

interface SweepNetwork {
    val chain: Chain

    /** Throws [SweepUnavailable]. */
    fun open(): SweepSession
}

object NoSweepNetwork : SweepNetwork {
    override val chain: Chain = Chain.MAINNET
    override fun open(): SweepSession = throw SweepUnavailable(Notice.NO_ROUTE)
}

/**
 * The sweep over the wallet's header chain ([headers]) and a lookup engine of its own ([newEngine], given a fresh
 * random secret and the address version): the same sources, the same proofs ([WatchOnlyScan]), other circuits.
 */
class LedgerSweepNetwork(
    override val chain: Chain,
    private val headers: HeaderService,
    private val newEngine: (secret: ByteArray, addressVersion: Int) -> LookupEngine,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    /** The user's relay bridge, read at each broadcast: the sweep goes to it as well as to the operators, never instead. */
    private val extra: () -> BroadcastExtra? = { null },
    /** What the bridge answered, for the log. */
    private val onBridge: (BridgeBroadcast) -> Unit = {},
    /** The user's minimum sources, 1 or 2, read at each broadcast and check. */
    private val minSources: () -> Int = { 2 },
) : SweepNetwork {
    @Volatile var cancelled = false

    override fun open(): SweepSession {
        val start = headers.start() as? HeaderStart.Ready ?: throw SweepUnavailable(Notice.CHECKPOINT_MISSING)
        when (val s = headers.sync(clock() / 1000)) {
            SyncOutcome.NoSource -> throw SweepUnavailable(Notice.NO_HEADERS)
            is SyncOutcome.Synced -> when (s.clock) {
                // A sweep is a one-shot spend: a wrong clock pauses it (a read still flows), told as before.
                ClockState.FAR_BEHIND -> throw SweepUnavailable(Notice.CLOCK_FAR_BEHIND)
                ClockState.BEHIND -> throw SweepUnavailable(Notice.CLOCK_BEHIND)
                ClockState.AHEAD -> throw SweepUnavailable(Notice.CLOCK_AHEAD)
                ClockState.OK -> {}
            }
        }
        val secret = ByteArray(32).also { random.nextBytes(it) }
        val engine = newEngine(secret, chain.addressVersion)
        secret.fill(0)
        return Session(start, engine)
    }

    private inner class Session(val start: HeaderStart.Ready, val engine: LookupEngine) : SweepSession {
        override val chain: Chain get() = this@LedgerSweepNetwork.chain

        private fun scan(purpose: Purpose, xpub: String?, keys: List<ByteArray>?, gap: Int, known: Pair<Long, Long> = -1L to -1L): ScanOutcome {
            val source = ElectrumAddressSource(engine, purpose)
            val feeds = headers.olderFeeds()
            val older = start.older?.let { o -> feeds.firstOrNull()?.let { o to it } }
            val scan = try {
                WatchOnlyScan(source, start.store, xpub, chain.addressVersion, gap, random, older = older,
                    olderFallbacks = { headers.olderFeeds().drop(1) }, knownUsed = known, cancelled = { cancelled }, fixedKeys = keys)
            } catch (e: IllegalArgumentException) {
                return ScanOutcome.Unavailable(Notice.INCOMPLETE)
            }
            return try {
                when (val r = scan.pass()) {
                    // a sweep never moves less than the key holds without saying so: a pass that could not read an address or a transaction is a pass
                    // that could not read everything; coins that were only left unread (listed, not read) are left behind and named
                    // a pass that went quiet during its proofs holds coins it could not prove for want of an answer: not "not proven here"
                    is WatchOnlyScan.Complete -> if (source.stalled) ScanOutcome.Unavailable(Notice.NO_ANSWER, r.knownReceive to r.knownChange, r.coins.filter { it.state == WatchOnlyScan.State.CONFIRMED }) else {
                        val unread = r.setAside.filter { it.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ }
                        if (r.setAside.size > unread.size) ScanOutcome.Unavailable(Notice.INCOMPLETE, r.knownReceive to r.knownChange, r.coins.filter { it.state == WatchOnlyScan.State.CONFIRMED })
                        else ScanOutcome.Done(r.coins, source.sourcesAsked, source.sourcesAnswered, r.knownReceive to r.knownChange, unread.sumOf { it.unread }, unread.sumOf { it.unreadSats })
                    }
                    is WatchOnlyScan.Incomplete -> ScanOutcome.Unavailable(Notice.INCOMPLETE, r.knownReceive to r.knownChange, r.provenCoins)
                }
            } catch (e: NotEnoughOperators) {
                ScanOutcome.Unavailable(Notice.NOT_ENOUGH_SOURCES)
            } catch (e: Transport.EgressBlocked) {
                ScanOutcome.Unavailable(Notice.NO_ROUTE)
            } catch (e: IOException) {
                ScanOutcome.Unavailable(Notice.INCOMPLETE)
            }
        }

        override fun scanKeys(pubKeys: List<ByteArray>): ScanOutcome = scan(Purpose.SWEEP_KEY, null, pubKeys, pubKeys.size)

        override fun scanAccount(xpub: String, gap: Int, known: Pair<Long, Long>): ScanOutcome = scan(Purpose.SWEEP_IMPORT, xpub, null, gap, known)

        private val refusedBy = HashSet<String>()

        /** Operators in random order, each on a circuit of its own, until two different ones have taken it (one when only one is in use or the minimum is one); an operator that says it already knew it counts only beside one that took it, never alone; a refusal is told from a lost answer. */
        override fun broadcast(raw: ByteArray, txid: String): BroadcastOutcome {
            val bridge = extra()?.let { x ->
                java.util.concurrent.FutureTask<BridgeBroadcast?> {
                    try { x.send(Hex.encode(raw), txid) } catch (e: Exception) { BridgeBroadcast.Failed(BridgeWhy.UNREACHABLE) }
                }.also { Thread(it, "relay-bridge").apply { isDaemon = true }.start() }
            }
            val outcome = try { viaOperators(raw, txid) } catch (e: SweepUnavailable) {
                // No operator could be reached, but the bridge may have taken it: that is not "no route".
                val note = bridge?.get()
                if (note != null) onBridge(note)
                if (bridgeGotIt(note)) return BroadcastOutcome.Lost
                throw e
            }
            val note = bridge?.get()
            if (note != null) onBridge(note)
            // The bridge took it although the operators did not: it is out, so "not taken" would be wrong.
            return if (bridgeGotIt(note) && outcome == BroadcastOutcome.Rejected) BroadcastOutcome.Lost else outcome
        }

        private fun viaOperators(raw: ByteArray, txid: String): BroadcastOutcome {
            val pass = engine.newPass()
            var lost = false
            var refused = false
            var taken = 0
            var knew = 0
            val ops = engine.spreader.operators
            val need = if (minSources() == 1) 1 else minOf(2, ops.size)
            try {
                for (op in ops.shuffled(random)) {
                    val circuit = engine.freshCircuit(Traffic.SWEEP)
                    try {
                        pass.withClient(op, circuit) { it.broadcast(raw, txid) }
                        taken++
                        if (taken + knew >= need) return BroadcastOutcome.Accepted
                    } catch (e: Transport.EgressBlocked) {
                        // An earlier answer was lost, or one source refused it after seeing it: the transaction may be out, so it is not "not sent".
                        if (lost || taken > 0 || refused) return BroadcastOutcome.Lost
                        throw SweepUnavailable(Notice.NO_ROUTE)
                    } catch (e: ServerRefused) {
                        if (Broadcaster.saysAlreadyKnown(e.said?.toString())) {
                            knew++
                            lost = true
                            if (taken > 0 && taken + knew >= need) return BroadcastOutcome.Accepted
                        } else {
                            refused = true
                            refusedBy += op.id
                        }
                    } catch (e: IOException) {
                        lost = true
                    }
                }
            } finally {
                pass.close()
            }
            // A refusal after a lost answer may only mean the first server took it: that is not a refusal.
            return if (taken > 0 || lost || !refused) BroadcastOutcome.Lost else BroadcastOutcome.Rejected
        }

        /** True when two different operators (one when one is in use), none of them one that refused it, serve the bytes back. */
        override fun seen(txid: String): Boolean {
            val pass = engine.newPass()
            val need = if (minSources() == 1) 1 else minOf(2, engine.spreader.operators.size)
            var have = 0
            try {
                for (op in engine.spreader.operators.shuffled(random)) {
                    if (op.id in refusedBy) continue
                    val circuit = engine.freshCircuit(Traffic.SWEEP)
                    try {
                        val raw = pass.withClient(op, circuit) { it.transaction(txid) }
                        if (Hex.encode(io.github.rexstarbsv.simplysats.core.Merkle.sha256d(raw).reversedArray()) == txid && ++have >= need) return true
                    } catch (e: IOException) {
                        continue
                    }
                }
            } finally {
                pass.close()
            }
            return false
        }

        override fun close() {}
    }
}
