// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.ledger.Notice

/**
 * What the progress line of a scan, restore or long read shows. Pure: built from the status and the clock, nothing here asks the
 * network anything. A pass shorter than [SHOW_AFTER_MS] shows nothing ([Idle]).
 */
sealed interface ScanUi {
    /** Nothing to show: no pass, or one under three seconds. */
    data object Idle : ScanUi

    /** "Reading address [read] of about [total]": the bar is filled [read] over [total]. */
    data class Determinate(val read: Int, val total: Int, val setAside: Int) : ScanUi

    /** Not known how long it is: an indeterminate bar and the time so far. [read] addresses are read when that is known (0: not). */
    data class Indeterminate(val elapsedSeconds: Int, val read: Int, val setAside: Int) : ScanUi

    /** "Reading a large transaction: [megabytes] MB from server [server]". */
    data class LongRead(val megabytes: Int, val server: Int, val setAside: Int) : ScanUi

    /** "Waiting for a server: [seconds] s": a request has gone out and nothing has come back. */
    data class Stalled(val seconds: Int, val setAside: Int) : ScanUi

    /** The user called it off: it stopped incomplete, nothing was blamed or lost. */
    data object Cancelled : ScanUi

    /** Finished cleanly just now. */
    data object Done : ScanUi

    /** Finished, with [setAside] places or transactions set aside and listed. */
    data class Partial(val setAside: Int) : ScanUi
}

const val SHOW_AFTER_MS = 3_000L

/** From this long with no answer a running pass says it is waiting for a server. */
const val STALLED_AFTER_MS = 5_000L

/** How long "done" is shown. */
const val DONE_SHOWN_MS = 5_000L

/** True while the progress line asks for a Cancel button: a pass that is running. Cancelling is always safe (it ends incomplete). */
val ScanUi.cancellable: Boolean get() = this is ScanUi.Determinate || this is ScanUi.Indeterminate || this is ScanUi.LongRead || this is ScanUi.Stalled

fun scanUi(status: LedgerStatus?, nowMillis: Long): ScanUi {
    val p = status?.progress ?: return ScanUi.Idle
    val setAside = (status.setAsideHistory + status.setAsideCrowded + status.setAsideLong + status.setAsideBudget)
    if (status.running) {
        val elapsed = nowMillis - p.startedMillis
        if (elapsed < SHOW_AFTER_MS) return ScanUi.Idle
        return when {
            p.waitingMs >= STALLED_AFTER_MS -> ScanUi.Stalled((p.waitingMs / 1000).toInt(), setAside)
            p.longReadBytes > 0 -> ScanUi.LongRead((p.longReadBytes / 1_000_000).toInt(), maxOf(p.server, 1), setAside)
            p.wanted > 0 && p.read > 0 -> ScanUi.Determinate(minOf(p.read, p.wanted), p.wanted, setAside)
            else -> ScanUi.Indeterminate((elapsed / 1000).toInt(), p.read, setAside)
        }
    }
    return when {
        p.cancelled -> ScanUi.Cancelled
        status.notice == Notice.PARTIAL && setAside > 0 -> ScanUi.Partial(setAside)
        p.finishedMillis > 0 && nowMillis - p.finishedMillis < DONE_SHOWN_MS && status.notice == Notice.NONE -> ScanUi.Done
        else -> ScanUi.Idle
    }
}

/**
 * The text a screen reader is given, changed at most every ten seconds so it never talks over the person: the same seconds
 * bucket gives the same text. Null when nothing is shown.
 */
fun ScanUi.announcement(nowMillis: Long): Pair<Long, ScanUi>? = when (this) {
    ScanUi.Idle -> null
    else -> (nowMillis / ANNOUNCE_EVERY_MS) to this
}

const val ANNOUNCE_EVERY_MS = 10_000L
