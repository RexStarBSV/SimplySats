// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors
import androidx.compose.material3.Text
import io.github.rexstarbsv.simplysats.core.vm.OwnWallets
import io.github.rexstarbsv.simplysats.core.model.Amounts
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.app.RestoreSpendOutcome
import io.github.rexstarbsv.simplysats.app.SpendOutcomes
import io.github.rexstarbsv.simplysats.app.SpendOutcomesReport
import io.github.rexstarbsv.simplysats.app.SpendRunner
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FeeRate
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.model.QuoteOutput
import io.github.rexstarbsv.simplysats.core.model.SkipReason
import io.github.rexstarbsv.simplysats.core.model.SkippedCoin
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.vm.AddressBookViewModel
import io.github.rexstarbsv.simplysats.core.vm.SendError
import io.github.rexstarbsv.simplysats.core.vm.SendOutcome
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendState
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import kotlinx.coroutines.delay

@Composable
private fun sendErrorText(st: SendState): String? = when (st.error) {
    SendError.OWN_WALLET_NO_ADDRESS -> stringResource(R.string.error_own_wallet_no_address)
    SendError.OWN_WALLET_SCAN_WAIT -> stringResource(R.string.receive_held_neutral)
    SendError.ADDRESS_INVALID -> stringResource(R.string.error_address)
    SendError.PEERPAY_CODE -> stringResource(R.string.error_peerpay_code)
    SendError.PUBLIC_KEY -> stringResource(R.string.error_public_key)
    SendError.PAYMAIL_REFUSED -> stringResource(payMailProblemText(st.payMailProblem))
    SendError.PAYMAIL_TOR_REFUSED -> stringResource(R.string.paymail_tor_refused)
    SendError.HOST_REJECTED -> stringResource(R.string.error_host_rejected)
    SendError.AMOUNT_INVALID -> stringResource(R.string.error_amount)
    SendError.AMOUNT_COMMA -> stringResource(R.string.error_amount_comma)
    SendError.AMOUNT_DECIMALS -> stringResource(R.string.error_amount_decimals)
    SendError.AMOUNT_WHOLE -> stringResource(R.string.error_amount_whole)
    SendError.INSUFFICIENT -> stringResource(R.string.error_insufficient_numbers, amountWithUnit(st.spendableSats, st.unit), amountWithUnit(st.wantedSats, st.unit))
    SendError.DUST -> stringResource(R.string.error_dust, amountWithUnit(TxBuilder.DUST_SATS, st.unit))
    SendError.COIN_SPENT -> stringResource(R.string.error_coin_spent)
    SendError.CANNOT_CHECK -> stringResource(R.string.error_cannot_check)
    SendError.CHANGE_BLOCKED -> stringResource(R.string.error_change_blocked)
    SendError.NOT_SUPPORTED -> stringResource(R.string.error_not_supported)
    SendError.ONE_SOURCE_UNTICKED -> stringResource(R.string.error_one_source_untick)
    SendError.HOST_NOT_TOLD_UNTICKED -> stringResource(R.string.error_host_not_told_untick)
    SendError.HELD_UNTICKED -> stringResource(R.string.error_host_not_told_untick)
    SendError.PASSWORD_WRONG -> stringResource(R.string.error_password_wrong)
    SendError.PASSPHRASE_WRONG -> stringResource(R.string.error_passphrase_wrong)
    SendError.THROTTLED -> pluralText(R.plurals.error_throttled, st.waitSeconds)
    SendError.STALE -> stringResource(R.string.error_stale)
    SendError.REFUSED -> stringResource(R.string.error_refused)
    SendError.REJECTED -> stringResource(R.string.error_rejected)
    SendError.BROADCAST_FAILED -> stringResource(R.string.error_broadcast)
    SendError.STORAGE -> stringResource(R.string.error_storage_lost)
    SendError.RADIOS_ON -> stringResource(R.string.error_radios_on)
    SendError.COPY_REFUSED -> stringResource(R.string.error_copy_refused)
    SendError.HISTORY_UNAVAILABLE -> stringResource(R.string.history_unavailable_why)
    SendError.PAPER_MISMATCH -> stringResource(R.string.error_paper_mismatch)
    SendError.PAPER_INCOMPLETE -> stringResource(R.string.error_paper_incomplete)
    SendError.SIGNER_PARENTS -> stringResource(R.string.error_signer_parents, skippedLines(st.skipped).joinToString("\n"))
    SendError.REQUEST_TOO_BIG -> stringResource(R.string.error_request_too_big, st.tooBigFrames, WalletSpender.MAX_REQUEST_FRAMES)
    SendError.ANSWER_BAD -> stringResource(R.string.error_answer_bad, signerProblemText(st.answerProblem))
    SendError.FRAME_BAD -> stringResource(R.string.error_frame_bad, frameProblemText(st.frameProblem))
    null -> null
}

/** The warning and the tick of a payment of held coins: the check before spending could not run for them. Per review, off every time, needed to go on. */
@Composable
private fun HeldTick(ticked: Boolean, onTick: (Boolean) -> Unit) {
    WarningCard(stringResource(R.string.held_spend_note))
    TickRow(ticked, onTick, stringResource(R.string.held_spend_tick))
}

/**
 * The fee rate for this payment on its review: a plain three-way choice. Changing it re-plans the payment at the new rate,
 * reusing the same outputs (and, for a PayMail payment, the host's offer, so the host is not asked again). [enabled] is off
 * while a re-plan is running.
 */
@Composable
private fun FeeRateRow(current: FeeRate, enabled: Boolean, onPick: (FeeRate) -> Unit) {
    val rates = FeeRate.entries
    Muted(stringResource(R.string.send_fee_rate))
    Segmented(rates.map { feeRateName(it).substringBefore(" (").trim() }, rates.indexOf(current).coerceAtLeast(0)) {
        if (enabled && rates[it] != current) onPick(rates[it])
    }
}

/** The warning and the tick of a payment the PayMail host is not told of: per review, off every time, needed to go on. */
@Composable
private fun HostNotToldTick(ticked: Boolean, onTick: (Boolean) -> Unit) {
    WarningCard(stringResource(R.string.paymail_basic_warning))
    TickRow(ticked, onTick, stringResource(R.string.paymail_basic_tick))
}

/** Coins a signer request leaves out, one line each: the coin named by its txid and index and its amount, and why. */
@Composable
private fun skippedLines(coins: List<SkippedCoin>): List<String> = coins.map { c ->
    val name = c.txid.take(8) + ":" + c.vout
    val sats = c.sats.toString() + " sats"
    when (c.reason) {
        SkipReason.PARENT_TOO_BIG -> stringResource(R.string.confirm_skipped_big, name, sats, c.parentBytes, WalletSpender.MAX_PARENT_BYTES)
        SkipReason.PARENT_NOT_HELD -> stringResource(R.string.confirm_skipped_held, name, sats)
    }
}

private fun payMailProblemText(p: PayMailProblem?): Int = when (p) {
    PayMailProblem.BAD_NAME -> R.string.error_address
    PayMailProblem.DNS_NEEDS_TOR -> R.string.paymail_dns_needs_tor
    PayMailProblem.DNS_LOOKUP_FAILED -> R.string.paymail_dns_failed
    PayMailProblem.DNS_TARGET_REFUSED -> R.string.paymail_dns_refused
    PayMailProblem.NOT_PAYMAIL -> R.string.paymail_not_paymail
    PayMailProblem.NO_P2P_DESTINATION -> R.string.paymail_no_destination
    PayMailProblem.NO_RECEIVE_ROUTE -> R.string.paymail_no_receive
    PayMailProblem.NOT_PLAIN_ADDRESS -> R.string.paymail_not_plain
    PayMailProblem.BAD_TEMPLATE -> R.string.paymail_bad_template
    PayMailProblem.BAD_REDIRECT, PayMailProblem.TOO_MANY_REDIRECTS -> R.string.paymail_redirect
    PayMailProblem.TOO_BIG -> R.string.paymail_too_big
    PayMailProblem.TOO_SLOW -> R.string.paymail_too_slow
    PayMailProblem.UNREACHABLE, PayMailProblem.NO_ROUTE -> R.string.paymail_unreachable
    PayMailProblem.HOST_DECLINED -> R.string.paymail_declined
    PayMailProblem.ONION_NEEDS_TOR -> R.string.paymail_onion_needs_tor
    PayMailProblem.ONION_NOT_ANSWERING -> R.string.paymail_onion_not_answering
    PayMailProblem.WRONG_SUM -> R.string.paymail_wrong_sum
    PayMailProblem.DUST_OUTPUT -> R.string.paymail_dust_output
    PayMailProblem.TOO_MANY_OUTPUTS -> R.string.paymail_too_many_outputs
    PayMailProblem.NEEDS_AMOUNT -> R.string.paymail_needs_amount
    PayMailProblem.BAD_ANSWER, null -> R.string.paymail_bad_answer
}

/**
 * One line per wallet in the picker: its name, what it means to send there, and the figure last seen.
 *
 * The figure is what the app last saw, NOT what is there now: going online refreshes only the wallet in
 * use, so another wallet's balance is as old as the last time it was open. Saying when it was seen is
 * the difference between context and a wrong number.
 */
@Composable
private fun ownWalletLabel(d: OwnWallets.Destination): String {
    val what = when {
        d.watchOnly -> stringResource(R.string.own_wallet_watch_only)
        d.level == ColdLevel.TWO -> stringResource(R.string.own_wallet_level_two)
        else -> ""
    }
    val seen = if (d.neverScanned) stringResource(R.string.own_wallet_never_seen)
    else stringResource(R.string.own_wallet_last_seen, Amounts.format(d.provenSats, AmountUnit.BSV))
    return listOf(d.name, what, seen).filter { it.isNotEmpty() }.joinToString("\n")
}

@Composable
fun SendScreen(vm: SendViewModel, walletId: String, onHistory: () -> Unit, onNewWallet: () -> Unit, addressBook: AddressBookViewModel? = null, onBack: () -> Unit) {
    val st = vm.observe()
    val offMain = rememberOffMain()
    val haptic = rememberHaptic()
    LaunchedEffect(st.phase, st.outcome) {
        if (st.phase == SendPhase.DONE) {
            haptic(if (st.outcome == SendOutcome.SENT || st.outcome == SendOutcome.SENT_HOST_UNCONFIRMED) Tap.Confirm else Tap.Reject)
        }
    }
    val clipboard = LocalClipboardManager.current
    val maxLabel = vm.maxSats?.let { amountWithUnit(it, st.unit) } ?: stringResource(R.string.figure_unavailable)

    // A screen rebuilt while a payment went out shows what became of it, and does not offer a second payment.
    val goingOut = RestoreSpendOutcome(walletId, st.phase == SendPhase.EDIT && !st.working) { o ->
        vm.restoreOutcome(SpendOutcomesReport.outcomeOf(o.kind), o.message)
    }
    val busy = st.working || goingOut
    if (busy) KeepScreenOn()

    LaunchedEffect(st.phase, st.answerScanning) {
        while (st.phase == SendPhase.REQUEST && !st.answerScanning) {
            delay(AnimatedQr.FRAME_DISPLAY_MS)
            vm.tickFrame()
        }
    }

    ScreenScaffold(stringResource(R.string.send), onBack, scroll = !(st.phase == SendPhase.REQUEST && st.answerScanning), cameraBar = st.phase == SendPhase.REQUEST && st.answerScanning) {
        when (st.phase) {
            SendPhase.REQUEST -> RequestLoop(vm)
            SendPhase.PAPER, SendPhase.PAPER_WORDS, SendPhase.SIGNED -> PaperSteps(vm)
            SendPhase.DONE -> SendDone(st, walletId, onHistory, onNewWallet)
            else -> {
                AppField(
                    st.input, { vm.setInput(it) }, stringResource(R.string.send_address_label), mono = true, kind = FieldKind.ADDRESS,
                    trailing = { QuietButton(stringResource(R.string.paste), { clipboard.getText()?.text?.let { vm.setInput(it) } }) },
                )
                Muted(stringResource(R.string.send_address_hint))

                // Sending to another wallet of this app without the address going through the
                // clipboard: clipboard-replacement malware swaps an address between the copy and the
                // paste, and nobody verifies thirty-four characters. The review names the wallet.
                // the other wallets' histories are read away from the drawing thread; until then the line says Loading
                LaunchedEffect(st.phase) { if (st.phase == SendPhase.EDIT) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { vm.loadOwnDestinations() } }
                val own = st.ownList.orEmpty()
                if (st.ownList == null && vm.hasOtherWallets()) Muted(stringResource(R.string.figure_loading))
                if (own.isNotEmpty()) {
                    var pickingOwn by remember { mutableStateOf(false) }
                    QuietButton(stringResource(R.string.send_own_wallet), { pickingOwn = true }, enabled = !st.working)
                    if (pickingOwn) {
                        ChoiceDialog(
                            title = stringResource(R.string.own_wallet_title),
                            options = own.map { d -> (d as OwnWallets.Destination?) to ownWalletLabel(d) },
                            selected = null,
                            onSelect = { d -> if (!st.working) d?.let { offMain { vm.chooseOwnWallet(it) } } },
                            onDismiss = { pickingOwn = false },
                        )
                    }
                }
                st.pendingOwnDestination?.let { d ->
                    val from = st.fromName
                    AlertDialog(
                        onDismissRequest = { vm.cancelOwnWallet() },
                        title = { Text(stringResource(R.string.own_wallet_link_title)) },
                        text = { DialogColumn { Text(stringResource(R.string.own_wallet_link_body, from, d.name)) } },
                        confirmButton = { QuietButton(stringResource(R.string.own_wallet_understand), { offMain { vm.confirmOwnWallet() } }) },
                        dismissButton = { QuietButton(stringResource(R.string.back), { vm.cancelOwnWallet() }) },
                    )
                }
                st.ownDestination?.let { d ->
                    val from = st.fromName
                    InfoCard {
                        Fact(stringResource(R.string.own_wallet_title), d.name)
                        SealLine(d.seal, SealSizes.CONFIRM)
                        Muted(st.input)
                        Muted(stringResource(R.string.own_wallet_link_short, from, d.name))
                        if (st.ownAddressUnrefreshed) WarningCard(stringResource(R.string.own_wallet_offline, d.name))
                        Muted(stringResource(R.string.own_wallet_both_online, d.name))
                    }
                }
                val payees = addressBook?.observe()?.payees.orEmpty()
                if (payees.isNotEmpty()) {
                    var picking by remember { mutableStateOf(false) }
                    QuietButton(stringResource(R.string.send_from_address_book), { picking = true })
                    if (picking) {
                        ChoiceDialog(
                            title = stringResource(R.string.send_from_address_book),
                            options = payees.map { (it as io.github.rexstarbsv.simplysats.core.backup.BackupPayee?) to (it.label.ifEmpty { it.value }) },
                            selected = null,
                            onSelect = { p -> p?.let { vm.setInput(it.value) } },
                            onDismiss = { picking = false },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppField(
                        st.amountText, { vm.setAmount(it) }, stringResource(R.string.amount_in, unitName(st.unit)),
                        modifier = Modifier.weight(1f), keyboard = KeyboardType.Decimal,
                    )
                    QuietButton(unitName(st.unit), { vm.toggleUnit() })
                }
                QuietButton(stringResource(R.string.send_max, maxLabel), { vm.sendMax() }, enabled = !busy)
                if (vm.heldSats > 0) {
                    TickRow(st.spendHeld, { vm.setSpendHeld(it) }, stringResource(R.string.held_spend_anyway, amountWithUnit(vm.heldSats, st.unit)))
                }
                if (vm.historyUnavailable) HistoryUnavailableNote(onRetry = { vm.retryHistory() })
                else ErrorText(sendErrorText(st))
                if (!vm.canSend) ErrorText(stringResource(R.string.error_no_route))
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Muted(stringResource(if (goingOut && !st.working) R.string.send_working_send else R.string.send_working_check))
                }
                PinnedBottom {
                    if (st.error == SendError.PAYMAIL_TOR_REFUSED) {
                        WarningCard(stringResource(R.string.paymail_direct_warning))
                        AppButton(stringResource(R.string.paymail_direct_once), { offMain { vm.sendWithoutTor() } }, Modifier.fillMaxWidth(), !busy)
                    }
                    AppButton(
                        stringResource(when (st.level) {
                            ColdLevel.TWO -> R.string.send_from_paper
                            ColdLevel.THREE -> R.string.send_to_signer
                            ColdLevel.ONE -> R.string.send
                        }),
                        { offMain { vm.send() } }, Modifier.fillMaxWidth(), vm.canSend && !busy,
                    )
                }
            }
        }
    }

    val quote = st.quote
    if (quote != null && st.phase == SendPhase.CONFIRM) {
        AlertDialog(
            onDismissRequest = { vm.cancel() },
            title = { Text(stringResource(R.string.confirm_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.verticalScroll(rememberProbedScroll("SendScreens1"))) {
                    QuoteRows(quote, st.unit)
                    FeeRateRow(st.feeRate, enabled = !st.working) { offMain { vm.setFeeRate(it) } }
                    if (st.working) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (st.level == ColdLevel.THREE) {
                        // the signer shows the true payment, but it cannot tell whose an address is
                        WarningCard(stringResource(R.string.paymail_level3_note))
                        if (quote.skipped.isNotEmpty()) {
                            Heading(stringResource(R.string.confirm_skipped_title))
                            skippedLines(quote.skipped).forEach { Muted(it) }
                        }
                    }
                    if (quote.oneSourceOnly) OneSourceTick(st.oneSourceTick) { vm.setOneSourceTick(it) }
                    if (quote.hostNotTold) HostNotToldTick(st.hostNotToldTick) { vm.setHostNotToldTick(it) }
                    if (quote.heldCoins) HeldTick(st.heldTick) { vm.setHeldTick(it) }
                    ErrorText(sendErrorText(st))
                }
            },
            confirmButton = {
                QuietButton(
                    stringResource(if (st.level == ColdLevel.THREE) R.string.confirm_show_request else R.string.confirm_send), { vm.confirm() },
                    enabled = !st.working && (!quote.hostNotTold || st.hostNotToldTick) && (!quote.heldCoins || st.heldTick),
                )
            },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { vm.cancel() }) },
        )
    }
    if (quote != null && st.phase == SendPhase.CONFIRM_SCRIPTS) {
        AlertDialog(
            onDismissRequest = { vm.cancel() },
            title = { Text(stringResource(R.string.confirm_scripts_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.verticalScroll(rememberProbedScroll("SendScreens2"))) {
                    WarningCard(stringResource(R.string.confirm_scripts_body))
                    quote.outputs.filter { !it.isAddress }.forEach { OutputRow(stringResource(R.string.confirm_to), it, st.unit) }
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.confirm_scripts_yes), { vm.confirmScripts() }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { vm.cancel() }) },
        )
    }
    if (st.phase == SendPhase.UNLOCK) {
        AlertDialog(
            onDismissRequest = { vm.cancel() },
            title = { Text(stringResource(R.string.unlock_title)) },
            text = {
                DialogColumn {
                    AppField(st.password, { vm.setPassword(it) }, stringResource(R.string.pin_or_password), password = true, keepWhenHidden = true)
                    if (vm.needsPassphrase) {
                        AppField(st.passphrase, { vm.setPassphrase(it) }, stringResource(R.string.passphrase), password = true, kind = FieldKind.PASSPHRASE, keepWhenHidden = true)
                    }
                    ErrorText(sendErrorText(st))
                    if (st.working) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Muted(stringResource(R.string.send_working_send))
                    }
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.unlock), { SpendRunner.launch { vm.unlock() } }, enabled = !st.working) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { vm.cancel() }, enabled = !st.working) },
        )
    }
}

@Composable
private fun SendDone(st: SendState, walletId: String, onHistory: () -> Unit, onNewWallet: () -> Unit) {
    val maybe = st.outcome == SendOutcome.MAY_HAVE_GONE_OUT
    val hostUnconfirmed = st.outcome == SendOutcome.SENT_HOST_UNCONFIRMED
    Heading(stringResource(when { maybe -> R.string.send_maybe_title; hostUnconfirmed -> R.string.send_host_unconfirmed_title; else -> R.string.send_sent_title }))
    if (maybe) WarningCard(if (st.error == SendError.HOST_REJECTED || st.error == SendError.REJECTED) sendErrorText(st).orEmpty() else stringResource(R.string.send_maybe_body))
    else if (hostUnconfirmed) WarningCard(stringResource(R.string.send_host_unconfirmed_body))
    else Body(stringResource(R.string.send_sent_body))
    if (st.txid.isNotEmpty()) Text(st.txid, style = MaterialTheme.typography.bodyMedium, color = LocalSatsColors.current.muted)
    if (st.level == ColdLevel.TWO) {
        // the words were typed on an everyday phone: said plainly, and the move is offered, never forced
        InfoCard {
            Heading(stringResource(R.string.paper_after_title))
            Body(stringResource(R.string.paper_after_body))
            AppButton(stringResource(R.string.paper_new_wallet), { SpendOutcomes.acknowledge(walletId); onNewWallet() }, Modifier.fillMaxWidth())
        }
    }
    st.bridge?.let { Muted(bridgeSendText(it)) }
    PinnedBottom { AppButton(stringResource(R.string.send_open_history), { SpendOutcomes.acknowledge(walletId); onHistory() }, Modifier.fillMaxWidth()) }
}

/**
 * The review of a payment, the same rows at every level: the PayMail claim, every output with its seal, the fee, the
 * change with its seal, the "remainder went to the fee" line and the total. The level 1 confirm and the level 2 paper
 * review both show this and nothing else, so they cannot drift apart.
 */
@Composable
fun QuoteRows(quote: io.github.rexstarbsv.simplysats.core.model.Quote, unit: io.github.rexstarbsv.simplysats.core.model.AmountUnit) {
    quote.payMail?.let { Muted(stringResource(R.string.confirm_paymail_claim, it)) }
    if (quote.hostOnion) Muted(stringResource(R.string.paymail_onion_label))
    quote.hostDns?.let { Muted(stringResource(R.string.paymail_dns_label, it)) }
    quote.outputs.forEach { OutputRow(stringResource(R.string.confirm_to), it, unit) }
    Fact(stringResource(R.string.confirm_fee), amountWithUnit(quote.fee, unit))
    FiatBeside(quote.fee, withRate = true)
    quote.feeSharePercent?.let { WarningCard(stringResource(R.string.send_fee_warning, it.toInt())) }
    quote.change?.let { OutputRow(stringResource(R.string.confirm_change), it, unit) }
    if (quote.dustToFee > 0) Muted(stringResource(R.string.confirm_dust_to_fee, amountWithUnit(quote.dustToFee, unit)))
    Fact(stringResource(R.string.confirm_total), amountWithUnit(quote.total, unit))
    FiatBeside(quote.total, withRate = true)
}

@Composable
private fun OutputRow(label: String, o: QuoteOutput, unit: io.github.rexstarbsv.simplysats.core.model.AmountUnit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Muted(label)
        if (o.isAddress) {
            Text(o.address, Modifier.copyFullAddress(o.address), fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
        } else {
            Text(stringResource(R.string.confirm_not_an_address), color = MaterialTheme.colorScheme.onSurface)
            Text(o.scriptHex.orEmpty(), fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
        }
        o.seal?.let {
            SealLine(it, SealSizes.CONFIRM, subject = o.address)
        }
        Text(amountWithUnit(o.sats, unit), color = MaterialTheme.colorScheme.onSurface)
        FiatBeside(o.sats, withRate = true)
    }
}

@Composable
private fun PaperSteps(vm: SendViewModel) {
    val st = vm.observe()
    val offMain = rememberOffMain()
    KeepScreenOn()
    if (st.phase != SendPhase.SIGNED) RadioTicker { vm.radioTick() }
    val canBroadcast by produceState(false, st) {
        while (true) {
            value = vm.canBroadcastPaper
            delay(700)
        }
    }
    PaperBody(
        st, vm.paperWordCount, vm.paperNeedsPassphrase, vm.oldPhoneWarning, canBroadcast,
        onWordCount = { vm.setPaperWordCount(it) },
        onUses25 = { vm.setPaperUses25(it) },
        onNext = { vm.paperNext() },
        onWord = { i, text -> vm.setPaperWord(i, text.toCharArray()) },
        onPassphrase = { text -> vm.setPaperPassphrase(text.toCharArray()) },
        onSign = { offMain { vm.signPaper() } },
        onSend = { SpendRunner.launch { vm.broadcastPaper() } },
        onCancel = { vm.cancel() },
        onTick = { vm.setOneSourceTick(it) },
        onHostTick = { vm.setHostNotToldTick(it) },
        onHeldTick = { vm.setHeldTick(it) },
        onFeeRate = { offMain { vm.setFeeRate(it) } },
    )
}

/** How many screens currently want the display kept on. The window flag is one bit, shared by all of them. */
private val keepScreenOnHolders = java.util.concurrent.atomic.AtomicInteger(0)

/**
 * The screen stays on while the paper steps are shown, so a timeout does not end a plan or a signed payment.
 *
 * Counted, because the flag is a single bit on one window and two screens can want it at once. The restore
 * scan and the Tor starting panel do exactly that: the panel calls this too, and when Tor was ready its
 * onDispose cleared the flag the setup screen was still relying on. The setup screen's own effect is keyed
 * on the activity window, which had not changed, so it never re-ran. The display then slept mid-scan and a
 * seal-confirmed restore was abandoned with "the app left the screen", which the user never did. A USB test
 * phone with stay-awake on can never show it (B2).
 */
@Composable
internal fun KeepScreenOn() {
    val window = (androidx.compose.ui.platform.LocalContext.current as? android.app.Activity)?.window
    androidx.compose.runtime.DisposableEffect(window) {
        io.github.rexstarbsv.simplysats.app.ScreenGuard.holdIdle()
        if (keepScreenOnHolders.incrementAndGet() == 1) {
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            io.github.rexstarbsv.simplysats.app.ScreenGuard.releaseIdle()
            if (keepScreenOnHolders.decrementAndGet() <= 0) {
                keepScreenOnHolders.set(0)
                window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }
}

/**
 * The three level 2 steps over a state: turn the radios off, type the words, signed and waiting for the network.
 * The words typed live in this screen's text fields only until the phase changes (the fields are dropped with the
 * composition, never saved) and in the view model's char arrays; a text field can only hand over a String, which lives
 * until the garbage collector takes it. The state itself never holds a word.
 */
@Composable
fun PaperBody(
    st: SendState,
    wordCount: Int,
    needsPassphrase: Boolean,
    oldPhone: Boolean,
    canBroadcast: Boolean,
    onNext: () -> Unit,
    onWord: (Int, String) -> Unit,
    onPassphrase: (String) -> Unit,
    onSign: () -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onTick: (Boolean) -> Unit = {},
    onHostTick: (Boolean) -> Unit = {},
    onHeldTick: (Boolean) -> Unit = {},
    onFeeRate: (FeeRate) -> Unit = {},
    onWordCount: ((Int) -> Unit)? = null,
    onUses25: ((Boolean) -> Unit)? = null,
) {
    Heading(stringResource(R.string.send_from_paper))
    when (st.phase) {
        SendPhase.PAPER -> {
            Body(stringResource(R.string.paper_body))
            if (oldPhone) WarningCard(stringResource(R.string.old_phone_warning))
            st.quote?.let { q -> InfoCard { QuoteRows(q, st.unit) } }
            FeeRateRow(st.feeRate, enabled = !st.working, onFeeRate)
            if (st.working) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (st.quote?.oneSourceOnly == true) OneSourceTick(st.oneSourceTick, onTick)
            if (st.quote?.hostNotTold == true) HostNotToldTick(st.hostNotToldTick, onHostTick)
            if (st.quote?.heldCoins == true) HeldTick(st.heldTick, onHeldTick)
            Muted(stringResource(R.string.paper_plan_note))
            Heading(stringResource(R.string.radio_title))
            Muted(stringResource(R.string.radio_body))
            RadioStatus(st.radiosOn)
            ErrorText(sendErrorText(st))
            PinnedBottom {
                AppButton(
                    stringResource(R.string.paper_radios_done), onNext, Modifier.fillMaxWidth(),
                    st.radiosOn.isEmpty() && (st.quote?.hostNotTold != true || st.hostNotToldTick) && (st.quote?.heldCoins != true || st.heldTick),
                )
                QuietButton(stringResource(R.string.back), onCancel, Modifier.fillMaxWidth())
            }
        }
        SendPhase.PAPER_WORDS -> {
            if (st.radiosOn.isNotEmpty()) {
                RadioCover(st.radiosOn)
                return
            }
            // typed text lives here only until this step ends; a new attempt starts with empty fields
            var attempt by remember { mutableStateOf(0) }
            val words = remember(attempt, wordCount) { mutableStateListOf<String>().also { l -> repeat(wordCount) { l.add("") } } }
            var passphrase by remember(attempt, needsPassphrase) { mutableStateOf("") }
            Body(stringResource(R.string.paper_words_body, wordCount))
            if (onWordCount != null && onUses25 != null) {
                Muted(stringResource(R.string.paper_shape_note))
                val counts = io.github.rexstarbsv.simplysats.core.vm.RESTORE_WORD_COUNTS
                Segmented(counts.map { stringResource(R.string.words_n, it) }, counts.indexOf(wordCount).coerceAtLeast(0)) { onWordCount(counts[it]) }
                Segmented(listOf(stringResource(R.string.cl_no_25th), stringResource(R.string.cl_yes_25th)), if (needsPassphrase) 1 else 0) { onUses25(it == 1) }
            }
            for (i in 0 until wordCount) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${i + 1}.", Modifier.padding(end = 4.dp), color = MaterialTheme.colorScheme.onBackground)
                    AppField(
                        words[i], { words[i] = it; onWord(i, it) }, stringResource(R.string.word_n, i + 1),
                        modifier = Modifier.weight(1f), mono = true, kind = FieldKind.WORD, hideable = true,
                    )
                }
            }
            if (needsPassphrase) {
                Muted(stringResource(R.string.paper_passphrase_body))
                AppField(passphrase, { passphrase = it; onPassphrase(it) }, stringResource(R.string.passphrase), password = true, kind = FieldKind.PASSPHRASE)
            }
            ErrorText(sendErrorText(st))
            if (st.working) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Muted(stringResource(R.string.paper_signing))
            }
            PinnedBottom {
                AppButton(stringResource(R.string.paper_sign), { attempt++; onSign() }, Modifier.fillMaxWidth(), !st.working)
                QuietButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth(), enabled = !st.working)
            }
        }
        else -> {
            Heading(stringResource(R.string.paper_signed_title))
            Body(stringResource(R.string.paper_signed_body))
            if (!canBroadcast) Muted(stringResource(R.string.paper_waiting_network))
            if (st.working) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Muted(stringResource(R.string.send_working_send))
            }
            ErrorText(sendErrorText(st))
            PinnedBottom {
                AppButton(stringResource(R.string.paper_send_now), onSend, Modifier.fillMaxWidth(), canBroadcast && !st.working)
                QuietButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth(), enabled = !st.working)
            }
        }
    }
}

@Composable
private fun RequestLoop(vm: SendViewModel) {
    val st = vm.observe()
    // The last frame runs the check and the broadcast, so it runs in the process's own scope, like every send.
    RequestBody(st, onScan = { vm.startScanning() }, onLoop = { vm.stopScanning() }, onCancel = { vm.cancel() }, pinScan = true,
        scan = { QrFrameScanner { text -> SpendRunner.launch { vm.answerFrame(text) } } })
}

/** Level 3 after the review: the request as an animated QR for the signer, then the camera for its answer. */
@Composable
fun RequestBody(st: SendState, onScan: () -> Unit, onLoop: () -> Unit, onCancel: () -> Unit, pinScan: Boolean = false, scan: @Composable () -> Unit) {
    if (!st.answerScanning) {
        Body(stringResource(R.string.request_scan_with_signer))
        if (st.quote?.payMail != null) WarningCard(stringResource(R.string.paymail_level3_note))
        FrameLoop(st.frames, st.frame)
        Muted(stringResource(R.string.request_answer_hint))
        PinnedBottom {
            AppButton(stringResource(R.string.request_scan_answer), onScan, Modifier.fillMaxWidth())
            QuietButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth())
        }
    } else {
        val top: @Composable ColumnScope.() -> Unit = {
            Heading(stringResource(R.string.request_scanning_title))
            Body(stringResource(R.string.request_scanning_body))
            FrameProgress(st.answerHave, st.answerTotal)
            ErrorText(sendErrorText(st))
        }
        val middle: @Composable ColumnScope.() -> Unit = {
            if (st.working) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Muted(stringResource(R.string.request_checking_answer))
            } else {
                scan()
            }
        }
        val bottom: @Composable ColumnScope.() -> Unit = {
            QuietButton(stringResource(R.string.request_back_to_loop), onLoop, enabled = !st.working)
            QuietButton(stringResource(R.string.cancel), onCancel, enabled = !st.working)
        }
        if (pinScan) ScanLayout(top, middle, bottom) else ScanInline(top, middle, bottom)
    }
}

