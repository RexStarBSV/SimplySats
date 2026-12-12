// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.ledger

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.HeaderFeed
import io.github.rexstarbsv.simplysats.core.HeaderStore
import io.github.rexstarbsv.simplysats.core.HeaderSync
import io.github.rexstarbsv.simplysats.core.OlderHeaders
import io.github.rexstarbsv.simplysats.core.vault.VaultFiles
import java.io.IOException

/** Whether the header store could be started: a network whose checkpoint pack the app does not ship has none, and says so. */
sealed interface HeaderStart {
    class Ready(val store: HeaderStore, val older: OlderHeaders?) : HeaderStart
    data object CheckpointMissing : HeaderStart
}

/**
 * What a header sync did. A sync is never refused for a wrong device clock: headers that pass the work bounds
 * (proof-of-work, median-time, difficulty) are always taken, and [Synced.clock] carries whether the device clock
 * looks [ClockState.BEHIND] the chain (headers dated past it) or [ClockState.AHEAD] of it (the held tip older than a
 * day), so the caller can tell the user without hiding their confirmations.
 */
sealed interface SyncOutcome {
    class Synced(val tipHeight: Int, val reorganizedFrom: Int?, val clock: ClockState = ClockState.OK) : SyncOutcome
    data object NoSource : SyncOutcome
}

/**
 * How the device clock compares to the chain. [BEHIND]/[AHEAD] are hints only and never a gate: confirmations
 * still show. [FAR_BEHIND] is different in kind: the clock is so far behind real time that the time-derived
 * fetch ceiling falls below the real tip, so no source can extend the chain until the clock is set. Nothing is
 * refused on trust (the chain is still the authority); the caller asks the user to set the clock and retry.
 */
enum class ClockState { OK, BEHIND, AHEAD, FAR_BEHIND }

/** The phone's clock against the chain's: a held tip more than a day old marks the clock ahead. The two-hour future rule lives in [HeaderStore.offer], which flags it, never refuses. */
object ClockCheck {
    const val MAX_TIP_AGE_SECONDS = 24 * 60 * 60L

    /** True when the tip is so old that this phone's date is more likely wrong than the chain stopped. */
    fun aheadOf(tipTimeSeconds: Long, nowSeconds: Long): Boolean = nowSeconds - tipTimeSeconds > MAX_TIP_AGE_SECONDS
}

/**
 * The header chain the wallet holds: the checkpoint pack and what was synced above it, kept in a file beside the
 * vault ([files]) so a start does not fetch it all again. A network with no pack in the app (mainnet until it is
 * produced) starts as [HeaderStart.CheckpointMissing], never as a crash and never with invented data.
 */
class HeaderService(
    private val chain: Chain,
    private val files: VaultFiles,
    private val feeds: () -> List<HeaderFeed>,
    private val startStore: () -> HeaderStore = chain::startStore,
    private val ladder: () -> List<ByteArray>? = chain::ladder,
    /** Whether a tip more than a day old means this phone's clock is off. A regtest chain is dated however its maker likes. */
    private val checkTipAge: Boolean = chain != Chain.REGTEST,
) {
    private companion object {
        /** The most older segments kept on disk (about 80 KB each). */
        const val MAX_SAVED_SEGMENTS = 64
    }

    @Volatile private var started: HeaderStart? = null
    private val startLock = Any()
    private val syncLock = Any()

    private fun path() = "headers/${chain.name.lowercase()}"

    /** The store, made once; never waits for a sync, so a screen can ask whether a checkpoint is missing. */
    fun start(): HeaderStart = started ?: synchronized(startLock) { started ?: build().also { started = it } }

    /** Builds the store now, for a caller off the main thread to run early: the saved headers are checked once, here, not at the first screen. */
    fun warmUp() { start() }

    private fun build(): HeaderStart {
        return try {
            val store = startStore()
            files.read(path())?.takeIf { it.size % 80 == 0 }?.let { bytes ->
                store.restore((0 until bytes.size / 80).map { BlockHeader(bytes.copyOfRange(80 * it, 80 * it + 80)) })
            }
            val older = try { ladder()?.let { OlderHeaders(it, store, disk = segmentDisk()) } } catch (e: IllegalStateException) { null } catch (e: IllegalArgumentException) { null }
            HeaderStart.Ready(store, older)
        } catch (e: IllegalStateException) {
            HeaderStart.CheckpointMissing
        }
    }

    private fun segmentName(start: Int) = "headers/${chain.name.lowercase()}-older-$start"

    /** Older segments kept beside the header file: public chain data, checked against the shipped ladder every time they are read. */
    private fun segmentDisk() = object : OlderHeaders.Disk {
        override fun load(start: Int): ByteArray? = files.read(segmentName(start))

        override fun save(start: Int, bytes: ByteArray) {
            val prefix = "${chain.name.lowercase()}-older-"
            if (files.names("headers").count { it.startsWith(prefix) } >= MAX_SAVED_SEGMENTS && files.read(segmentName(start)) == null) return
            files.write(segmentName(start), bytes)
        }
    }

    /** The feed the older headers are asked of, with the others to fall back on. */
    fun olderFeeds(): List<HeaderFeed> = feeds()

    /** One pass over every header source. Nothing new is taken when none answers. */
    fun sync(nowSeconds: Long): SyncOutcome = synchronized(syncLock) { syncOnce(nowSeconds) }

    private fun syncOnce(nowSeconds: Long): SyncOutcome {
        val ready = start() as? HeaderStart.Ready ?: return SyncOutcome.NoSource
        val store = ready.store
        val result = try {
            HeaderSync.catchUpAny(store, feeds(), nowSeconds)
        } catch (e: IOException) {
            return SyncOutcome.NoSource
        } catch (e: IllegalArgumentException) {
            return SyncOutcome.NoSource
        }
        if (result.result.changed) {
            val above = store.headersFrom(store.checkpointHeight + 1)
            files.write(path(), BlockHeader.joined(above))
        }
        // BEHIND reflects the held chain, not just this pass: a future header taken this pass (aheadOfClock), or a held
        // tip still dated past the clock (covers a take-then-fail that lost the flag, and a nothing-new sync).
        val clock = when {
            result.result.clockFarBehind -> ClockState.FAR_BEHIND
            result.result.aheadOfClock || store.tip.time > nowSeconds + HeaderStore.MAX_FUTURE_SECONDS -> ClockState.BEHIND
            checkTipAge && ClockCheck.aheadOf(store.tip.time, nowSeconds) && store.tipHeight > store.checkpointHeight -> ClockState.AHEAD
            else -> ClockState.OK
        }
        return SyncOutcome.Synced(store.tipHeight, if (result.result.reorganized) result.result.fromHeight else null, clock)
    }
}
