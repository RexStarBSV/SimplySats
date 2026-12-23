// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.print.QrScanProfile
import io.github.rexstarbsv.simplysats.core.Bip39List
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.vm.BranchResult
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportState
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import io.github.rexstarbsv.simplysats.core.vm.LeftCoin
import io.github.rexstarbsv.simplysats.core.vm.LeftWhy
import io.github.rexstarbsv.simplysats.core.sweep.SweepBuilder
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import io.github.rexstarbsv.simplysats.core.vm.SweepReview
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import io.github.rexstarbsv.simplysats.core.vm.SweepState
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel
import io.github.rexstarbsv.simplysats.core.vm.Unsent
import io.github.rexstarbsv.simplysats.core.vm.UnsentWhy

/** What the paper key screen can do. The screen runs the slow ones off the main thread. */
class SweepActions(
    val setKey: (String) -> Unit,
    val setPassphrase: (String) -> Unit,
    val lookup: () -> Unit,
    val confirm: () -> Unit,
    val retry: () -> Unit,
    val scan: () -> Unit,
    val done: () -> Unit,
    val canSweep: Boolean,
    val setMode: (SweepBuilder.Mode) -> Unit = {},
)

private val SWEEP_KEEP_ON = setOf(SweepPhase.INPUT, SweepPhase.PASSPHRASE, SweepPhase.DECRYPTING, SweepPhase.LOOKING, SweepPhase.SENDING, SweepPhase.UNSEEN)
private val IMPORT_KEEP_ON = setOf(ImportPhase.INPUT, ImportPhase.CONFIRM, ImportPhase.SCANNING, ImportPhase.SENDING, ImportPhase.UNSEEN)

@Composable
fun SweepScreen(vm: SweepViewModel, unit: AmountUnit, onBack: () -> Unit, onDone: () -> Unit) {
    HideKeyboardOnLeave()
    val st = vm.observe()
    val context = LocalContext.current
    val activity = remember(context) { generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull() }
    DisposableEffect(vm) { onDispose { if (activity?.isChangingConfigurations != true) vm.wipe() } }
    if (st.phase in SWEEP_KEEP_ON) KeepScreenOn()
    val offMain = rememberOffMain()
    val haptic = rememberHaptic()
    LaunchedEffect(st.phase) {
        if (st.phase == SweepPhase.DONE) haptic(Tap.Confirm) else if (st.phase == SweepPhase.UNSEEN) haptic(Tap.Reject)
    }
    var scanning by remember { mutableStateOf(false) }
    if (scanning) {
        QrScanScreen(onResult = { vm.setKey(it); scanning = false }, onCancel = { scanning = false }, largestCodeBytes = QrScanProfile.SWEEP_KEY_CODE_BYTES)
        return
    }
    val actions = SweepActions(
        setKey = vm::setKey, setPassphrase = vm::setPassphrase,
        lookup = { offMain { vm.lookup() } }, confirm = { offMain { vm.confirm() } }, retry = { offMain { vm.retry() } },
        scan = { scanning = true }, done = onDone, canSweep = vm.canSweep, setMode = vm::setMode,
    )
    ScreenScaffold(stringResource(R.string.more_sweep), onBack) { SweepBody(st, unit, actions) }
    if (st.phase == SweepPhase.PASSPHRASE) PassphraseDialog(actions, st.passphrase, st.error == SweepError.WRONG_PASSPHRASE) { vm.setKey(st.key) }
}

@Composable
fun PassphraseDialog(a: SweepActions, pass: String, wrong: Boolean, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = { },
        title = { Text(stringResource(R.string.sweep_passphrase_title)) },
        text = {
            val passFocus = rememberFieldFocus(true)
            DialogColumn(0.dp) {
                AppField(pass, a.setPassphrase, stringResource(R.string.passphrase), password = true, kind = FieldKind.PASSPHRASE, focus = passFocus, keepWhenHidden = true,
                    error = if (wrong) stringResource(R.string.error_sweep_passphrase) else null)
            }
        },
        confirmButton = { QuietButton(stringResource(R.string.sweep_lookup), { a.lookup() }) },
        dismissButton = { QuietButton(stringResource(R.string.cancel), onCancel) },
    )
}

@Composable
fun SweepBody(st: SweepState, unit: AmountUnit, a: SweepActions) {
    when (st.phase) {
        SweepPhase.DECRYPTING -> Working(stringResource(R.string.sweep_decrypting))
        SweepPhase.LOOKING -> {
            Working(stringResource(R.string.sweep_looking))
            st.paperAddresses.forEach { Fact(stringResource(R.string.sweep_paper_address), it, mono = true) }
        }
        SweepPhase.SENDING -> Working(stringResource(R.string.sweep_sending))
        SweepPhase.DONE -> {
            Heading(stringResource(R.string.sweep_done))
            SentList(st.txids, st.txid)
            if (st.anythingLeft) {
                StillLeft(st.stillSats, st.stillAddresses, unit)
                LeftList(st.left, unit)
                WarningCard(stringResource(R.string.sweep_still_keep))
            } else {
                Muted(stringResource(R.string.sweep_keep_paper))
            }
            PinnedBottom {
                WarningCard(stringResource(R.string.sweep_online_warning))
                AppButton(stringResource(R.string.done), a.done, Modifier.fillMaxWidth())
            }
        }
        SweepPhase.UNSEEN -> {
            WarningCard(stringResource(R.string.sweep_unseen))
            SentList(st.txids, st.txid)
            UnsentList(st.unsent, st.txids.size)
            ErrorText(sweepErrorText(st.error.takeUnless { it in PARTIAL_ERRORS }, st, unit))
            PinnedBottom {
                if (st.unsent.any { it.canSendAgain }) AppButton(stringResource(R.string.sweep_retry), a.retry, Modifier.fillMaxWidth())
                QuietButton(stringResource(R.string.sweep_leave), a.done, Modifier.fillMaxWidth())
            }
        }
        SweepPhase.REVIEW -> {
            InfoCard {
                if (st.paperAddresses.size == 1) Fact(stringResource(R.string.sweep_paper_address), st.paperAddresses[0], mono = true)
                else Fact(stringResource(R.string.sweep_paper_addresses), st.paperAddresses.joinToString("\n"), mono = true)
                Fact(stringResource(R.string.sweep_proven), amountWithUnit(st.provenSats, unit))
                if (st.sweptSats > 0 && st.sweptSats != st.provenSats) Fact(stringResource(R.string.sweep_swept_now), amountWithUnit(st.sweptSats, unit))
                Muted(pluralText(R.plurals.sweep_sources, st.sourcesAsked, st.sourcesAnswered, st.sourcesAsked))
            }
            st.review?.let { SweepReviewBlock(it, unit, a.setMode) }
            LeftList(st.left, unit)
            ErrorText(sweepErrorText(st.error, st, unit))
            if (!a.canSweep) ErrorText(stringResource(R.string.error_no_route))
            PinnedBottom {
                st.feeWarningPercent?.let { WarningCard(stringResource(R.string.sweep_fee_warning, it.toInt())) }
                WarningCard(stringResource(R.string.sweep_online_warning))
                AppButton(stringResource(R.string.more_sweep), a.confirm, Modifier.fillMaxWidth(), a.canSweep)
            }
        }
        SweepPhase.INPUT, SweepPhase.PASSPHRASE -> {
            Body(stringResource(R.string.sweep_intro))
            AppField(st.key, a.setKey, stringResource(R.string.sweep_key), mono = true, kind = FieldKind.SECRET_KEY, wrap = true, keepWhenHidden = true)
            QuietButton(stringResource(R.string.sweep_scan), a.scan)
            ErrorText(sweepErrorText(st.error, st, unit))
            if (st.error == SweepError.NOTHING_FOUND || st.error == SweepError.ONLY_REPORTED) LeftList(st.left, unit)
            PinnedBottom {
                Muted(stringResource(R.string.sweep_online_warning))
                AppButton(stringResource(R.string.sweep_lookup), a.lookup, Modifier.fillMaxWidth(), st.key.isNotEmpty())
            }
        }
    }
}

@Composable
private fun Working(text: String) {
    Body(text)
    LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
private fun LeftList(left: List<LeftCoin>, unit: AmountUnit) {
    if (left.isEmpty()) return
    InfoCard {
        Heading(stringResource(R.string.sweep_left_title))
        left.forEach { Body(stringResource(R.string.sweep_left_row, amountWithUnit(it.sats, unit), leftText(it.why))) }
    }
}

@Composable
private fun leftText(why: LeftWhy): String = stringResource(
    when (why) {
        LeftWhy.UNCONFIRMED -> R.string.left_unconfirmed
        LeftWhy.UNPROVEN -> R.string.left_unproven
        LeftWhy.IMMATURE -> R.string.left_immature
        LeftWhy.ONE_SAT -> R.string.left_one_sat
        LeftWhy.NOT_LISTED -> R.string.left_not_listed
    },
)

@Composable
fun sweepErrorText(e: SweepError?, st: SweepState, unit: AmountUnit): String? = when (e) {
    null -> null
    SweepError.KEY_INVALID -> stringResource(R.string.error_key)
    SweepError.OTHER_NETWORK -> stringResource(R.string.error_key_network)
    SweepError.DAMAGED -> stringResource(R.string.error_key_damaged)
    SweepError.WRONG_PASSPHRASE -> stringResource(R.string.error_sweep_passphrase)
    SweepError.NOTHING_FOUND -> pluralText(R.plurals.sweep_no_coins, st.sourcesAsked, st.sourcesAnswered, st.sourcesAsked)
    SweepError.ONLY_REPORTED -> stringResource(R.string.sweep_only_reported)
    SweepError.TOO_SMALL -> stringResource(R.string.error_sweep_too_small, amountWithUnit(st.provenSats, unit), amountWithUnit(st.feeSats, unit))
    else -> commonSweepError(e)
}

private val PARTIAL_ERRORS = setOf(SweepError.REJECTED, SweepError.CHECK_FAILED)

/** The transactions that went out: one id each, or the one id of a single payment. */
@Composable
private fun SentList(txids: List<String>, txid: String?) {
    when {
        txids.size > 1 -> {
            Heading(stringResource(R.string.sweep_sent_list_title))
            txids.forEachIndexed { i, id -> Fact((i + 1).toString(), id, mono = true) }
        }
        else -> (txids.firstOrNull() ?: txid)?.let { Fact(stringResource(R.string.sweep_txid), it, mono = true) }
    }
}

/** What a sweep leaves at the old addresses: how much, at how many. */
@Composable
private fun StillLeft(sats: Long, addresses: Int, unit: AmountUnit) {
    if (sats > 0) WarningCard(stringResource(R.string.sweep_still_at, amountWithUnit(sats, unit), addresses))
}

/** A batch that is not all out: how many went, then each transaction that did not, with why. Send again is offered only where it can help (see [Unsent.canSendAgain]). */
@Composable
private fun UnsentList(unsent: List<Unsent>, sent: Int) {
    val total = unsent.firstOrNull()?.total ?: return
    if (sent > 0) WarningCard(stringResource(R.string.sweep_partial, sent, total))
    unsent.forEach {
        WarningCard(stringResource(
            when (it.why) {
                UnsentWhy.REFUSED -> R.string.sweep_unsent_refused
                UnsentWhy.CHECK_FAILED -> R.string.sweep_unsent_check
                UnsentWhy.ANSWER_LOST -> R.string.sweep_unsent_lost
                UnsentWhy.NO_ROUTE -> R.string.sweep_unsent_route
                UnsentWhy.WAITING -> R.string.sweep_unsent_waiting
                UnsentWhy.BLOCKED -> R.string.sweep_unsent_blocked
            }, it.number, it.total))
    }
}

/**
 * The review of the sweep: the choice (Keep apart or One payment) with the fee of each, then each transaction of the chosen one with its
 * amount, its fee and the fresh address (with seal) it pays, then any group left out and why.
 */
@Composable
fun SweepReviewBlock(rv: SweepReview, unit: AmountUnit, setMode: (SweepBuilder.Mode) -> Unit) {
    val names = mapOf(SweepBuilder.Mode.KEEP_APART to stringResource(R.string.sweep_mode_apart), SweepBuilder.Mode.ONE_PAYMENT to stringResource(R.string.sweep_mode_one))
    if (rv.choiceShown) {
        Heading(stringResource(R.string.sweep_mode_title))
        val order = listOf(SweepBuilder.Mode.KEEP_APART, SweepBuilder.Mode.ONE_PAYMENT)
        Segmented(order.map { names.getValue(it) }, order.indexOf(rv.mode)) { setMode(order[it]) }
        rv.choices.forEach { c ->
            val name = names.getValue(c.mode)
            if (c.available) Muted(pluralText(R.plurals.sweep_choice_line, c.txCount, name, c.txCount, amountWithUnit(c.feeSats, unit)))
            else Muted(stringResource(R.string.sweep_choice_unavailable, name))
        }
        Muted(stringResource(if (rv.mode == SweepBuilder.Mode.KEEP_APART) R.string.sweep_mode_apart_help else R.string.sweep_mode_one_help))
    }
    InfoCard {
        Fact(stringResource(R.string.sweep_total_fee), amountWithUnit(rv.totalFeeSats, unit))
        Fact(stringResource(R.string.sweep_total_receives), amountWithUnit(rv.totalOutSats, unit))
        rv.lines.forEachIndexed { i, l ->
            if (rv.lines.size > 1) Fact(stringResource(R.string.sweep_tx_title, i + 1, rv.lines.size),
                stringResource(R.string.sweep_tx_line, amountWithUnit(l.inSats, unit), amountWithUnit(l.feeSats, unit), amountWithUnit(l.outSats, unit)))
            Fact(stringResource(if (rv.lines.size > 1) R.string.sweep_receive_fresh else R.string.sweep_receive), l.address, mono = true,
                copyText = l.address, copyLabel = stringResource(R.string.copy_address_label))
            l.seal?.let { SealLine(it, SealSizes.CONFIRM, subject = l.address) }
        }
    }
    rv.uncovered.forEach { WarningCard(stringResource(R.string.sweep_uncovered, amountWithUnit(it.sats, unit), amountWithUnit(it.feeSats, unit))) }
}

@Composable
fun commonSweepError(e: SweepError): String = stringResource(
    when (e) {
        SweepError.NO_ROUTE -> R.string.notice_no_route
        SweepError.NO_HEADERS -> R.string.error_sweep_no_headers
        SweepError.CLOCK -> R.string.notice_clock
        SweepError.CLOCK_SET -> R.string.notice_clock_far_behind
        SweepError.CHECKPOINT -> R.string.notice_checkpoint
        SweepError.NOT_ENOUGH_SOURCES -> R.string.notice_not_enough
        SweepError.REJECTED -> R.string.error_sweep_rejected
        SweepError.CHECK_FAILED -> R.string.error_sweep_check
        SweepError.NO_RECEIVE -> R.string.error_sweep_no_receive
        SweepError.RECEIVE_WAITING -> R.string.error_sweep_receive_waiting
        SweepError.SCAN_WAIT -> R.string.receive_scan_wait
        SweepError.SCAN_RETRY -> R.string.receive_scan_retry_away
        SweepError.ADDRESSES_CHANGED -> R.string.error_sweep_addresses_changed
        SweepError.COPY_REFUSED -> R.string.error_copy_refused
        else -> R.string.error_sweep_incomplete
    },
)

// ── Import from another wallet ──────────────────────────────────────────────────────────────────────

class ImportActions(
    val setBox: (String) -> Unit,
    val setPath: (String) -> Unit,
    val setPassphrase: (String) -> Unit,
    val read: () -> Unit,
    val acknowledge: () -> Unit,
    val scan: () -> Unit,
    val deeper: () -> Unit,
    val confirm: () -> Unit,
    val retry: () -> Unit,
    val done: () -> Unit,
    val canScan: Boolean,
    val canSweep: Boolean,
    val setMode: (SweepBuilder.Mode) -> Unit = {},
    val pick: (ImportKeys.Group) -> Unit = {},
)

@Composable
fun ImportScreen(vm: ImportViewModel, unit: AmountUnit, offline: Boolean, onBack: () -> Unit, onDone: () -> Unit) {
    HideKeyboardOnLeave()
    val st = vm.observe()
    val context = LocalContext.current
    val activity = remember(context) { generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull() }
    DisposableEffect(vm) { onDispose { if (activity?.isChangingConfigurations != true) vm.wipe() } }
    if (st.phase in IMPORT_KEEP_ON) KeepScreenOn()
    val offMain = rememberOffMain()
    val haptic = rememberHaptic()
    LaunchedEffect(st.phase) {
        if (st.phase == ImportPhase.DONE) haptic(Tap.Confirm) else if (st.phase == ImportPhase.UNSEEN) haptic(Tap.Reject)
    }
    val actions = ImportActions(
        setBox = vm::setBox, setPath = vm::setPath, setPassphrase = vm::setPassphrase, read = vm::read, acknowledge = vm::acknowledge,
        scan = { offMain { vm.scan() } }, deeper = { offMain { vm.scanDeeper() } }, confirm = { offMain { vm.confirm() } },
        retry = { offMain { vm.retry() } }, done = onDone, canScan = vm.canScan, canSweep = vm.canSweep, setMode = vm::setMode,
        pick = { g -> offMain { vm.pick(g) } },
    )
    ScreenScaffold(stringResource(R.string.more_import), onBack) { ImportBody(st, unit, actions, offline) }
}

@Composable
fun ImportBody(st: ImportState, unit: AmountUnit, a: ImportActions, offline: Boolean = false) {
    when (st.phase) {
        ImportPhase.INPUT -> {
            WarningCard(stringResource(R.string.import_new_words_notice))
            Body(stringResource(R.string.import_intro))
            AppField(st.box, a.setBox, stringResource(R.string.import_box), mono = true, kind = FieldKind.WORD, wrap = true, keepWhenHidden = true)
            AppField(st.pathField, a.setPath, stringResource(R.string.import_path), mono = true)
            FoldSection(stringResource(R.string.import_preset_one), st.pathField.ifBlank { stringResource(R.string.import_preset_all) }, startOpen = st.pathField.isNotBlank()) {
                Muted(stringResource(R.string.import_preset_title))
                QuietButton(stringResource(R.string.import_preset_145), { a.setPath("m/44'/145'/0'") }, Modifier.fillMaxWidth())
                QuietButton(stringResource(R.string.import_preset_0), { a.setPath("m/44'/0'/0'") }, Modifier.fillMaxWidth())
                QuietButton(stringResource(R.string.import_preset_236), { a.setPath("m/44'/236'/0'") }, Modifier.fillMaxWidth())
            }
            AppField(st.passphraseField, a.setPassphrase, stringResource(R.string.import_passphrase), kind = FieldKind.PASSPHRASE, keepWhenHidden = true)
            ErrorText(st.refused?.let { importRefusedText(it) })
            ErrorText(importErrorText(st, unit))
            PinnedBottom { AppButton(stringResource(R.string.import_read), a.read, Modifier.fillMaxWidth(), st.box.isNotBlank()) }
        }
        ImportPhase.CONFIRM -> {
            InfoCard {
                if (st.isKey) {
                    Body(stringResource(R.string.import_key_line))
                } else {
                    Body(stringResource(R.string.import_read_as, st.readAs))
                    val bip39 = ImportKeys.Group.BIP39 in st.readings
                    for (g in st.readings) Body(stringResource(R.string.import_reading_line, stringResource(groupName(g))))
                    if (st.readings.size > 1) WarningCard(stringResource(R.string.import_ambiguous))
                    if (ImportKeys.Group.ELECTRUM in st.readings && !bip39) Muted(stringResource(R.string.import_electrum_note))
                    if (ImportKeys.Group.ELECTRUM_OLD in st.readings && ImportKeys.Group.ELECTRUM !in st.readings && !bip39) Muted(stringResource(R.string.import_electrum_old_note))
                    if (st.list != Bip39List.ENGLISH && bip39) Muted(stringResource(R.string.import_list_line, stringResource(listName(st.list))))
                    if (st.completed) Muted(stringResource(R.string.import_completed))
                    for (r in st.alsoReadAs) Body(stringResource(R.string.import_also_read, stringResource(listName(r.lists.first())), r.words))
                    if (bip39) Body(if (st.pathTyped) stringResource(R.string.import_path_line, st.path) else stringResource(R.string.import_paths_line, ImportKeys.COMMON_PATHS.joinToString(", ")))
                    if (st.hasPassphrase) Muted(stringResource(R.string.import_has_passphrase))
                    if (st.alsoTrimmed) Muted(stringResource(R.string.import_also_trimmed))
                }
            }
            if (st.depthWarning) WarningCard(stringResource(R.string.import_depth_warning))
            if (st.pathMWarning) WarningCard(stringResource(R.string.import_path_m_warning))
            if ((st.depthWarning || st.pathMWarning) && !st.acknowledged) QuietButton(stringResource(R.string.import_ack), a.acknowledge)
            if (offline) Muted(stringResource(R.string.import_offline_note))
            ErrorText(importErrorText(st, unit))
            PinnedBottom {
                AppButton(stringResource(R.string.import_scan), a.scan, Modifier.fillMaxWidth(), a.canScan)
                QuietButton(stringResource(R.string.cancel), { a.setBox(st.box) }, Modifier.fillMaxWidth())
            }
        }
        ImportPhase.SCANNING -> {
            Working(stringResource(R.string.import_scanning))
            Muted(stringResource(R.string.idle_scan_note))
            Muted(pluralText(R.plurals.import_gap, st.gap, st.gap))
        }
        ImportPhase.SENDING -> Working(stringResource(R.string.sweep_sending))
        ImportPhase.DONE -> {
            Heading(stringResource(R.string.sweep_done))
            SentList(st.txids, st.txid)
            if (st.anythingLeft) {
                StillLeft(st.stillSats, st.stillAddresses, unit)
                if (st.branchLeftSats > 0) Muted(stringResource(R.string.import_left_total, amountWithUnit(st.branchLeftSats, unit)))
                if (st.otherReadingSats > 0) WarningCard(stringResource(R.string.import_other_reading_left, amountWithUnit(st.otherReadingSats, unit)))
                WarningCard(stringResource(R.string.sweep_still_keep))
            } else if (st.incomplete || st.capped) {
                WarningCard(stringResource(R.string.sweep_still_keep))
            } else {
                Muted(stringResource(R.string.sweep_keep_paper))
            }
            if (st.incomplete) WarningCard(stringResource(R.string.import_incomplete))
            if (st.capped) WarningCard(stringResource(R.string.import_capped))
            Muted(stringResource(R.string.import_found_note))
            if (st.showNextStep) {
                Heading(stringResource(R.string.import_next_title))
                InfoCard { Body(stringResource(R.string.import_next_body)) }
            }
            PinnedBottom { AppButton(stringResource(R.string.done), a.done, Modifier.fillMaxWidth()) }
        }
        ImportPhase.UNSEEN -> {
            WarningCard(stringResource(R.string.sweep_unseen))
            SentList(st.txids, st.txid)
            UnsentList(st.unsent, st.txids.size)
            ErrorText(importErrorText(if (st.error in PARTIAL_ERRORS) st.copy(error = null) else st, unit))
            PinnedBottom {
                if (st.unsent.any { it.canSendAgain }) AppButton(stringResource(R.string.sweep_retry), a.retry, Modifier.fillMaxWidth())
                QuietButton(stringResource(R.string.sweep_leave), a.done, Modifier.fillMaxWidth())
            }
        }
        ImportPhase.RESULT -> {
            Heading(stringResource(R.string.import_sets_title))
            Muted(pluralText(R.plurals.import_gap, st.gap, st.gap))
            st.branches.forEach { BranchRow(it, unit) }
            if (st.incomplete) WarningCard(stringResource(R.string.import_incomplete))
            if (st.capped) WarningCard(stringResource(R.string.import_capped))
            ErrorText(importErrorText(st, unit))
            if (st.provenSats > 0 && st.outputSats > 0) {
                InfoCard {
                    Fact(stringResource(R.string.sweep_proven), amountWithUnit(st.provenSats, unit))
                    if (st.sweptSats > 0 && st.sweptSats != st.provenSats) Fact(stringResource(R.string.sweep_swept_now), amountWithUnit(st.sweptSats, unit))
                }
                if (st.readings.size > 1) st.picked?.let { Body(stringResource(R.string.import_sweeping, stringResource(groupName(it)))) }
                st.review?.let { SweepReviewBlock(it, unit, a.setMode) }
                Muted(stringResource(R.string.import_found_note))
            } else if (st.choices.isNotEmpty() && st.picked == null) {
                Body(stringResource(R.string.import_pick_title))
            } else if (!st.incomplete && !st.capped && st.error == null) {
                Body(stringResource(R.string.import_nothing))
                if (!st.isKey && ImportKeys.Group.BIP39 in st.readings) {
                    Body(if (st.pathTyped) stringResource(R.string.import_path_line, st.path) else stringResource(R.string.import_paths_line, ImportKeys.COMMON_PATHS.joinToString(", ")))
                    Muted(stringResource(if (st.hasPassphrase) R.string.import_has_passphrase else R.string.import_no_passphrase))
                }
            }
            if (st.branchLeftSats > 0) Muted(stringResource(R.string.import_left_total, amountWithUnit(st.branchLeftSats, unit)))
            if (st.otherReadingSats > 0) WarningCard(stringResource(R.string.import_other_reading_left, amountWithUnit(st.otherReadingSats, unit)))
            Muted(stringResource(R.string.import_ios_note))
            val canSweepNow = st.provenSats > 0 && st.outputSats > 0
            if (canSweepNow && !a.canSweep) ErrorText(stringResource(R.string.error_no_route))
            val choosing = st.choices.isNotEmpty() && st.picked == null
            if (canSweepNow || st.canScanDeeper || choosing) {
                PinnedBottom {
                    if (choosing) for (c in st.choices) AppButton(stringResource(R.string.import_pick_button, stringResource(groupName(c.group)), amountWithUnit(c.sats, unit)), { a.pick(c.group) }, Modifier.fillMaxWidth())
                    if (canSweepNow) st.feeSharePercent?.let { WarningCard(stringResource(R.string.sweep_fee_warning, it.toInt())) }
                    if (canSweepNow) AppButton(stringResource(R.string.import_sweep), a.confirm, Modifier.fillMaxWidth(), a.canSweep)
                    if (st.canScanDeeper) QuietButton(stringResource(R.string.import_scan_deeper), a.deeper, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun BranchRow(b: BranchResult, unit: AmountUnit) {
    val kind = stringResource(
        when (b.path) {
            ImportKeys.PathKind.DEFAULT -> R.string.import_set_default
            ImportKeys.PathKind.CUSTOM -> R.string.import_set_custom
            ImportKeys.PathKind.COMMON -> R.string.import_set_path
            ImportKeys.PathKind.HANDLE -> R.string.import_set_handle
            ImportKeys.PathKind.KEY -> R.string.import_set_key
            ImportKeys.PathKind.ELECTRUM -> R.string.import_kind_electrum
            ImportKeys.PathKind.ELECTRUM_OLD -> R.string.import_kind_electrum_old
        },
    )
    val electrum = b.path == ImportKeys.PathKind.ELECTRUM || b.path == ImportKeys.PathKind.ELECTRUM_OLD
    val derivation = stringResource(if (b.standard) R.string.import_standard else R.string.import_old)
    val passphrase = stringResource(when {
        b.path == ImportKeys.PathKind.ELECTRUM -> R.string.import_passphrase_electrum
        b.path == ImportKeys.PathKind.ELECTRUM_OLD -> R.string.import_passphrase_none
        b.trimmedPassphrase -> R.string.import_trimmed
        else -> R.string.import_exact
    })
    InfoCard {
        if (electrum) Body(stringResource(R.string.import_set_electrum, kind, passphrase))
        else if (b.path == ImportKeys.PathKind.COMMON) Body(stringResource(R.string.import_set, stringResource(R.string.import_set_path, b.pathText.orEmpty()), derivation, passphrase))
        else Body(stringResource(R.string.import_set, kind, derivation, passphrase))
        b.list?.let { Muted(stringResource(R.string.import_set_list, stringResource(listName(it)))) }
        if (b.read) Muted(stringResource(R.string.import_found_left, amountWithUnit(b.foundSats, unit), amountWithUnit(b.leftSats, unit)))
        else ErrorText(stringResource(R.string.import_unreadable))
    }
}

private fun groupName(g: ImportKeys.Group): Int = when (g) {
    ImportKeys.Group.BIP39 -> R.string.import_kind_bip39
    ImportKeys.Group.ELECTRUM -> R.string.import_kind_electrum
    ImportKeys.Group.ELECTRUM_OLD -> R.string.import_kind_electrum_old
}

private fun listName(l: Bip39List): Int = when (l) {
    Bip39List.ENGLISH -> R.string.wordlist_english
    Bip39List.CHINESE_SIMPLIFIED -> R.string.wordlist_chinese_simplified
    Bip39List.CHINESE_TRADITIONAL -> R.string.wordlist_chinese_traditional
    Bip39List.CZECH -> R.string.wordlist_czech
    Bip39List.FRENCH -> R.string.wordlist_french
    Bip39List.ITALIAN -> R.string.wordlist_italian
    Bip39List.JAPANESE -> R.string.wordlist_japanese
    Bip39List.KOREAN -> R.string.wordlist_korean
    Bip39List.PORTUGUESE -> R.string.wordlist_portuguese
    Bip39List.SPANISH -> R.string.wordlist_spanish
}

@Composable
fun importRefusedText(why: ImportKeys.Why): String = stringResource(
    when (why) {
        ImportKeys.Why.EMPTY -> R.string.import_err_empty
        ImportKeys.Why.UNKNOWN_WORD -> R.string.import_err_word
        ImportKeys.Why.ACCENTS -> R.string.import_err_accents
        ImportKeys.Why.WORD_COUNT -> R.string.import_err_count
        ImportKeys.Why.CHECKSUM -> R.string.import_err_checksum
        ImportKeys.Why.BAD_PATH -> R.string.import_err_path
        ImportKeys.Why.PATH_RANGE -> R.string.import_err_range
        ImportKeys.Why.BAD_XPRV -> R.string.import_err_xprv
        ImportKeys.Why.XPUB -> R.string.import_err_xpub
        ImportKeys.Why.TWICE -> R.string.import_err_twice
        ImportKeys.Why.ELECTRUM_SEGWIT -> R.string.import_err_electrum_segwit
        ImportKeys.Why.ELECTRUM_TWO_FACTOR -> R.string.import_err_electrum_2fa
    },
)

@Composable
private fun importErrorText(st: ImportState, unit: AmountUnit): String? = when (val e = st.error) {
    null -> null
    SweepError.TOO_SMALL -> stringResource(R.string.error_sweep_too_small, amountWithUnit(st.provenSats, unit), amountWithUnit(st.feeSats, unit))
    else -> commonSweepError(e)
}
