// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import io.github.rexstarbsv.simplysats.core.vm.SendOutcome
import io.github.rexstarbsv.simplysats.core.vm.SpendReport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Which wallets have a payment going out, and the last outcome of each, for the life of the process. A send runs
 * to its end even when Android rebuilds the screen (it is NonCancellable), but its screen state does not survive the rebuild: the new screen would never say "Sent"
 * or "It may have gone out", and would offer a second payment while the first is still going out. The new
 * screen reads both from here. In memory only: after the process dies, the next sync shows the payment.
 */
object SpendOutcomes {

    enum class Kind { SENT, SENT_HOST_UNCONFIRMED, MAYBE_SENT, FAILED }

    data class Outcome(val kind: Kind, val message: String, val atMs: Long)

    private val _inFlight = MutableStateFlow<Set<String>>(emptySet())
    private val _last = MutableStateFlow<Map<String, Outcome>>(emptyMap())

    val inFlight: StateFlow<Set<String>> = _inFlight.asStateFlow()
    val last: StateFlow<Map<String, Outcome>> = _last.asStateFlow()

    /** A payment from [accountId] starts going out: any earlier outcome is history now. */
    fun started(accountId: String) {
        _last.update { it - accountId }
        _inFlight.update { it + accountId }
    }

    /** It ended with [kind]; the screen showing [accountId] (this one or a rebuilt one) shows [message]. */
    fun finished(accountId: String, kind: Kind, message: String, nowMs: Long = System.currentTimeMillis()) {
        _last.update { it + (accountId to Outcome(kind, message, nowMs)) }
        _inFlight.update { it - accountId }
    }

    /** It stopped without an outcome to show (a wrong password: the same screen asks again). */
    fun stopped(accountId: String) = _inFlight.update { it - accountId }

    /** The user has seen the outcome. */
    fun acknowledge(accountId: String) = _last.update { it - accountId }

    /** The outcome to show for [accountId], if it is recent ([MAX_AGE_MS]). */
    fun shownFor(accountId: String, nowMs: Long = System.currentTimeMillis()): Outcome? =
        _last.value[accountId]?.takeIf { nowMs - it.atMs in 0..MAX_AGE_MS }

    const val MAX_AGE_MS = 15 * 60 * 1000L
}

/** The send screen's view model reports through this: the record above is what a rebuilt screen reads back. */
object SpendOutcomesReport : SpendReport {
    override fun started(walletId: String) = SpendOutcomes.started(walletId)

    override fun finished(walletId: String, outcome: SendOutcome, detail: String) = SpendOutcomes.finished(
        walletId,
        when (outcome) {
            SendOutcome.SENT -> SpendOutcomes.Kind.SENT
            SendOutcome.SENT_HOST_UNCONFIRMED -> SpendOutcomes.Kind.SENT_HOST_UNCONFIRMED
            SendOutcome.MAY_HAVE_GONE_OUT -> SpendOutcomes.Kind.MAYBE_SENT
            SendOutcome.FAILED -> SpendOutcomes.Kind.FAILED
        },
        detail,
    )

    override fun stopped(walletId: String) = SpendOutcomes.stopped(walletId)

    fun outcomeOf(kind: SpendOutcomes.Kind): SendOutcome = when (kind) {
        SpendOutcomes.Kind.SENT -> SendOutcome.SENT
        SpendOutcomes.Kind.SENT_HOST_UNCONFIRMED -> SendOutcome.SENT_HOST_UNCONFIRMED
        SpendOutcomes.Kind.MAYBE_SENT -> SendOutcome.MAY_HAVE_GONE_OUT
        SpendOutcomes.Kind.FAILED -> SendOutcome.FAILED
    }
}

/**
 * Runs a payment to its end in a scope of the process, not of the screen: a screen Android rebuilds (or leaves) while a
 * payment is being signed and sent does not cancel it half way.
 */
object SpendRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun launch(work: () -> Unit) {
        scope.launch { work() }
    }
}

/**
 * A screen rebuilt while its payment goes out (Android recreated the window) shows the outcome kept under [key]
 * instead of a blank form. [canRestore] says whether the screen is still at its first step (an outcome is never
 * put over a screen that has moved on); [apply] puts the outcome on screen. Returns whether a payment under [key]
 * is still going out.
 */
@Composable
fun RestoreSpendOutcome(key: String, canRestore: Boolean, apply: (SpendOutcomes.Outcome) -> Unit): Boolean {
    val inFlight by SpendOutcomes.inFlight.collectAsState()
    val outcomes by SpendOutcomes.last.collectAsState()
    val canNow by rememberUpdatedState(canRestore)
    val applyNow by rememberUpdatedState(apply)
    LaunchedEffect(outcomes[key]) {
        val o = SpendOutcomes.shownFor(key) ?: return@LaunchedEffect
        if (canNow) applyNow(o)
    }
    return key in inFlight
}
