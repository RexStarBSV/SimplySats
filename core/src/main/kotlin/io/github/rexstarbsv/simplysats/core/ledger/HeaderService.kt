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

/** What a header sync did. [ClockBehind] and [ClockAhead]: this phone's date is far from the headers'. */
sealed interface SyncOutcome {
    class Synced(val tipHeight: Int, val reorganizedFrom: Int?) : SyncOutcome
    data object NoSource : SyncOutcome
    data object ClockBehind : SyncOutcome
    data object ClockAhead : SyncOutcome
}

/** The phone's clock against the chain's: a header may not be dated more than two hours ahead of it, and blocks do not stop for a day. */
object ClockCheck {
    const val MAX_TIP_AGE_SECONDS = 24 * 60 * 60L

    /** True when the tip is so old that this phone's date is more likely wrong than the chain stopped. */
    fun aheadOf(tipTimeSeconds: Long, nowSeconds: Long): Boolean = nowSeconds - tipTimeSeconds > MAX_TIP_AGE_SECONDS

    /** True when a refused header's message says it was dated past this phone's clock. */
    fun isBehindMessage(message: String?): Boolean = message?.contains(HeaderStore.FUTURE_PHRASE) == true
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
            return if (ClockCheck.isBehindMessage(e.message)) SyncOutcome.ClockBehind else SyncOutcome.NoSource
        } catch (e: IllegalArgumentException) {
            return SyncOutcome.NoSource
        }
        if (ClockCheck.isBehindMessage(result.notes.firstOrNull { ClockCheck.isBehindMessage(it) }) && !result.result.changed) return SyncOutcome.ClockBehind
        if (result.result.changed) {
            val above = store.headersFrom(store.checkpointHeight + 1)
            files.write(path(), BlockHeader.joined(above))
        }
        if (checkTipAge && ClockCheck.aheadOf(store.tip.time, nowSeconds) && store.tipHeight > store.checkpointHeight) return SyncOutcome.ClockAhead
        return SyncOutcome.Synced(store.tipHeight, if (result.result.reorganized) result.result.fromHeight else null)
    }
}
