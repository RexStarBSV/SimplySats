// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.rexstarbsv.simplysats.core.model.Age
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.GapNotice
import io.github.rexstarbsv.simplysats.core.model.GapStatus
import io.github.rexstarbsv.simplysats.core.tor.TorProblem
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors

/** Why the built-in Tor could not start, when the phone can tell; null otherwise. The app root provides it. */
val LocalTorProblem = compositionLocalOf<TorProblem?> { null }

/**
 * The Tor problem WITHOUT the 5-second auto-timeout that [LocalTorProblem] carries. The Network
 * screen, which the user deliberately opens to diagnose and retry, reads this so it keeps showing
 * the reason and the Retry button for as long as the problem lasts.
 */
val LocalTorProblemRaw = compositionLocalOf<TorProblem?> { null }

/** The words for a Tor start that failed in a way the person can act on, or null for any other state. */
@Composable
fun torProblemText(problem: TorProblem? = LocalTorProblem.current): String? = when (problem) {
    TorProblem.NO_NETWORK -> stringResource(R.string.tor_no_network)
    TorProblem.BLOCKED -> stringResource(R.string.tor_blocked)
    TorProblem.OTHER, null -> null
}

@Composable
fun ageText(millis: Long): String {
    val seconds = millis / 1000
    return when {
        seconds < 90 -> stringResource(R.string.age_seconds, seconds.toInt())
        seconds < 90 * 60 -> stringResource(R.string.age_minutes, (seconds / 60).toInt())
        seconds < 36 * 3600 -> stringResource(R.string.age_hours, (seconds / 3600).toInt())
        else -> stringResource(R.string.age_days, (seconds / 86_400).toInt())
    }
}

/** A counted phrase in the right plural form of the current language. With no arguments the count itself is the one format argument. */
@Composable
fun pluralText(id: Int, count: Int, vararg args: Any): String {
    val formatArgs: Array<out Any> = if (args.isEmpty()) arrayOf(count) else args
    return LocalContext.current.resources.getQuantityString(id, count, *formatArgs)
}

/** "3 hours", "1 minute": the age of the last proven figures in words. */
@Composable
fun longAgeText(millis: Long): String {
    val age = Age.of(millis)
    val plural = when (age.unit) {
        Age.AgeUnit.SECONDS -> R.plurals.offline_age_seconds
        Age.AgeUnit.MINUTES -> R.plurals.offline_age_minutes
        Age.AgeUnit.HOURS -> R.plurals.offline_age_hours
        Age.AgeUnit.DAYS -> R.plurals.offline_age_days
    }
    return LocalContext.current.resources.getQuantityString(plural, age.count, age.count)
}

/** The Home line while offline: the last proven balance's age, or that nothing was checked yet. */
@Composable
fun OfflineLine(ageMillis: Long?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            if (ageMillis != null) stringResource(R.string.offline_line_age, longAgeText(ageMillis)) else stringResource(R.string.offline_line_never),
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = LocalSatsColors.current.warning,
        )
        Text(stringResource(R.string.offline_hint), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    }
}

/** What the last scan says besides the figures, or null when there is nothing to say. */
@Composable
fun noticeText(s: LedgerStatus): String? {
    val age = s.ageMillis?.let { ageText(it) }
    return when (s.notice) {
        Notice.NONE -> if (s.rebuilt) stringResource(R.string.notice_rebuilt) else null
        Notice.NO_ROUTE -> torProblemText() ?: stringResource(R.string.notice_no_route)
        Notice.NO_HEADERS -> if (age != null) stringResource(R.string.notice_no_headers, age) else stringResource(R.string.notice_no_headers_never)
        Notice.CLOCK_BEHIND, Notice.CLOCK_AHEAD -> stringResource(R.string.notice_clock)
        Notice.CLOCK_FAR_BEHIND -> stringResource(R.string.notice_clock_far_behind)
        Notice.CHECKPOINT_MISSING -> stringResource(R.string.notice_checkpoint)
        Notice.INCOMPLETE -> if (age != null) stringResource(R.string.notice_incomplete, age) else stringResource(R.string.notice_incomplete_never)
        Notice.NO_ANSWER -> stringResource(R.string.notice_no_answer)
        Notice.PARTIAL -> stringResource(R.string.notice_partial)
        Notice.NOT_ENOUGH_SOURCES -> stringResource(R.string.notice_not_enough)
        Notice.RESTORE_CHECKED -> stringResource(R.string.notice_restore_checked)
    }
}

/** The notice of the last scan, and the gap guard's words for the address on screen. */
@Composable
fun LedgerNotices(
    ledger: LedgerStatus?, gap: GapStatus?, onShowList: () -> Unit, modifier: Modifier = Modifier, onRetry: () -> Unit = {},
    /** Offline by choice: "no route" is then the app's own doing, and the offline line says it. */
    offline: Boolean = false,
    onReleaseHeld: (() -> Unit)? = null,
    onAcknowledgeUnread: (() -> Unit)? = null,
    unit: io.github.rexstarbsv.simplysats.core.model.AmountUnit = io.github.rexstarbsv.simplysats.core.model.AmountUnit.SATS,
    /** Opens a request for the address shown (the lowest reserved one while a gap is open), so a payment to it can be asked for. */
    onRequest: (() -> Unit)? = null,
) {
    var asking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val warning = LocalSatsColors.current.warning
    Column(modifier.padding(vertical = 4.dp)) {
        ledger?.let { st ->
            val routeShown = rememberTimedNotice(st.notice == Notice.NO_ROUTE, st.notice, st.running)
            val quiet = (offline && st.notice == Notice.NO_ROUTE) || (st.notice == Notice.NO_ROUTE && !routeShown)
            if (!quiet) noticeText(st)?.let { Text(it, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = warning) }
            if (!quiet && st.notice != Notice.NONE && st.notice != Notice.CHECKPOINT_MISSING && st.notice != Notice.RESTORE_CHECKED && !st.running) QuietButton(stringResource(R.string.retry), onRetry)
            SetAsideLines(st, unit, onAcknowledgeUnread)
            if (st.restorePending && st.notice != Notice.RESTORE_CHECKED) Text(stringResource(R.string.notice_restore_pending), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = warning)
            if (st.beyondWindowCoins > 0) Text(stringResource(R.string.notice_beyond_window, st.beyondWindowCoins), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = warning)
            if (st.sentNotSeen > 0) Text(stringResource(R.string.notice_sent_not_seen), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
            if (st.mayHaveGoneOut > 0) {
                Text(stringResource(R.string.notice_may_have_gone_out), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = warning)
                if (onReleaseHeld != null) QuietButton(stringResource(R.string.release_held), { asking = true })
            }
            if (st.badSources > 0) {
                Text(
                    pluralText(R.plurals.notice_bad_sources, st.badSources, st.badSources),
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = warning,
                )
            }
        }
        gap?.let { g ->
            val shown = g.primaryNotice()
            if (shown != GapNotice.NONE && shown != GapNotice.WAITING) {
                Text(gapNoticeText(g, shown), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = warning)
                if (shown == GapNotice.RESTORE_RISK && g.holes > 0 && !g.waiting && onRequest != null) QuietButton(stringResource(R.string.receive_gap_request), onRequest)
            }
            if (g.stopped) QuietButton(stringResource(R.string.guard_show_list), onShowList)
        }
    }
    if (asking && onReleaseHeld != null) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.release_held_title)) },
            text = { DialogColumn { Text(stringResource(R.string.release_held_body)) } },
            confirmButton = { QuietButton(stringResource(R.string.release_held_yes), { asking = false; onReleaseHeld() }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { asking = false }) },
        )
    }
}

/** One line per reason a pass set something aside, and the held coins: the list the progress line links to. */
@Composable
fun SetAsideLines(st: LedgerStatus, unit: io.github.rexstarbsv.simplysats.core.model.AmountUnit, onAcknowledge: (() -> Unit)? = null) {
    val warning = LocalSatsColors.current.warning
    val body = androidx.compose.material3.MaterialTheme.typography.bodyMedium
    if (st.setAsideHistory > 0) Text(stringResource(R.string.set_aside_history_too_long, st.setAsideHistory), style = body, color = warning)
    if (st.setAsideCrowded > 0) Text(stringResource(R.string.set_aside_too_many_tx, st.setAsideCrowded), style = body, color = warning)
    if (st.setAsideLong > 0) Text(stringResource(R.string.set_aside_tx_too_large, st.setAsideLong), style = body, color = warning)
    if (st.setAsideLong > 0 && st.setAsideLongBy.isNotEmpty()) Text(stringResource(R.string.set_aside_said_by, st.setAsideLongBy.sorted().joinToString(", ")), style = body, color = warning)
    if (st.setAsideBudget > 0) Text(stringResource(R.string.set_aside_busy_budget, st.setAsideBudget), style = body, color = warning)
    if (st.coinsUnread > 0) {
        Text(stringResource(R.string.set_aside_coins_unread, st.coinsUnread, amountWithUnit(st.coinsUnreadSats, unit)), style = body, color = warning)
        onAcknowledge?.let { QuietButton(stringResource(R.string.set_aside_ack), it) }
    }
    st.heldSinceMillis?.takeIf { st.heldCoins > 0 }?.let { since ->
        Text(stringResource(R.string.held_line, amountWithUnit(st.heldSats, unit), formatDateTime(since, currentLocale())), style = body, color = warning)
    }
}

/** The set-aside list in a dialog, from the progress line's link. */
@Composable
fun SetAsideListDialog(st: LedgerStatus, unit: io.github.rexstarbsv.simplysats.core.model.AmountUnit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.progress_list_title)) },
        text = { DialogColumn { SetAsideLines(st, unit) } },
        confirmButton = { QuietButton(stringResource(R.string.close), onClose) },
    )
}

/**
 * The gap-risk notice that is true for the state: an address to pay is shown (holes, not waiting), one is coming once the sweep
 * confirms (holes, waiting), a sweep is awaited (no holes, waiting), or the wallet cannot name one (no holes, nothing awaited).
 */
internal fun gapRiskText(holes: Boolean, waiting: Boolean): Int = when {
    holes && !waiting -> R.string.receive_gap_risk
    holes -> R.string.receive_gap_risk_none
    waiting -> R.string.receive_gap_risk_wait
    else -> R.string.receive_gap_risk_rebuilt
}

internal fun gapNoticeTextId(g: GapStatus): GapNotice? = g.primaryNotice().takeIf { it != GapNotice.NONE }

/** The words of the one gap notice [which] chosen by [GapStatus.primaryNotice]. */
@Composable
internal fun gapNoticeText(g: GapStatus, which: GapNotice): String = when (which) {
    GapNotice.MAY_BE_USED -> stringResource(R.string.gap_may_be_used)
    GapNotice.RESTORE_RISK -> stringResource(gapRiskText(g.holes > 0, g.waiting))
    GapNotice.HOLES -> stringResource(R.string.receive_holes_notice, g.holes)
    GapNotice.NEARING_LIMIT -> stringResource(R.string.gap_warn, g.remaining)
    GapNotice.WAITING -> stringResource(R.string.receive_waiting)
    GapNotice.NONE -> ""
}
