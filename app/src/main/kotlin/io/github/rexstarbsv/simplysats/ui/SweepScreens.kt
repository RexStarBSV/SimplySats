// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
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
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import io.github.rexstarbsv.simplysats.core.vm.SweepState
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel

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
)

private val SWEEP_KEEP_ON = setOf(SweepPhase.INPUT, SweepPhase.PASSPHRASE, SweepPhase.DECRYPTING, SweepPhase.LOOKING, SweepPhase.SENDING, SweepPhase.UNSEEN)
private val IMPORT_KEEP_ON = setOf(ImportPhase.INPUT, ImportPhase.CONFIRM, ImportPhase.SCANNING, ImportPhase.SENDING, ImportPhase.UNSEEN)

@Composable
fun SweepScreen(vm: SweepViewModel, unit: AmountUnit, onBack: () -> Unit, onDone: () -> Unit) {
    val st = vm.observe()
    DisposableEffect(vm) { onDispose { vm.wipe() } }
    if (st.phase in SWEEP_KEEP_ON) KeepScreenOn()
    val offMain = rememberOffMain()
    val haptic = rememberHaptic()
    LaunchedEffect(st.phase) {
        if (st.phase == SweepPhase.DONE) haptic(Tap.Confirm) else if (st.phase == SweepPhase.UNSEEN) haptic(Tap.Reject)
    }
    var scanning by remember { mutableStateOf(false) }
    if (scanning) {
        QrScanScreen(onResult = { vm.setKey(it); scanning = false }, onCancel = { scanning = false })
        return
    }
    val actions = SweepActions(
        setKey = vm::setKey, setPassphrase = vm::setPassphrase,
        lookup = { offMain { vm.lookup() } }, confirm = { offMain { vm.confirm() } }, retry = { offMain { vm.retry() } },
        scan = { scanning = true }, done = onDone, canSweep = vm.canSweep,
    )
    ScreenScaffold(stringResource(R.string.more_sweep), onBack) { SweepBody(st, unit, actions) }
    if (st.phase == SweepPhase.PASSPHRASE) PassphraseDialog(actions, st.error == SweepError.WRONG_PASSPHRASE) { vm.setKey(st.key) }
}

@Composable
fun PassphraseDialog(a: SweepActions, wrong: Boolean, onCancel: () -> Unit) {
    var pass by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { },
        title = { Text(stringResource(R.string.sweep_passphrase_title)) },
        text = {
            val passFocus = rememberFieldFocus(true)
            DialogColumn(0.dp) {
                AppField(pass, { pass = it; a.setPassphrase(it) }, stringResource(R.string.passphrase), password = true, focus = passFocus,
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
            st.txid?.let { Fact(stringResource(R.string.sweep_txid), it, mono = true) }
            Muted(stringResource(R.string.sweep_keep_paper))
            PinnedBottom {
                WarningCard(stringResource(R.string.sweep_online_warning))
                AppButton(stringResource(R.string.done), a.done, Modifier.fillMaxWidth())
            }
        }
        SweepPhase.UNSEEN -> {
            WarningCard(stringResource(R.string.sweep_unseen))
            st.txid?.let { Fact(stringResource(R.string.sweep_txid), it, mono = true) }
            ErrorText(sweepErrorText(st.error, st, unit))
            PinnedBottom {
                AppButton(stringResource(R.string.sweep_retry), a.retry, Modifier.fillMaxWidth())
                QuietButton(stringResource(R.string.sweep_leave), a.done, Modifier.fillMaxWidth())
            }
        }
        SweepPhase.REVIEW -> {
            InfoCard {
                if (st.paperAddresses.size == 1) Fact(stringResource(R.string.sweep_paper_address), st.paperAddresses[0], mono = true)
                else Fact(stringResource(R.string.sweep_paper_addresses), st.paperAddresses.joinToString("\n"), mono = true)
                Fact(stringResource(R.string.sweep_proven), amountWithUnit(st.provenSats, unit))
                Muted(stringResource(R.string.sweep_sources, st.sourcesAnswered, st.sourcesAsked))
                Fact(stringResource(R.string.confirm_fee), amountWithUnit(st.feeSats, unit))
                Fact(stringResource(R.string.sweep_receives), amountWithUnit(st.outputSats, unit))
                Fact(stringResource(R.string.sweep_receive), st.receiveAddress, mono = true)
                st.receiveSeal?.let { SealLine(it, 32.dp, subject = st.receiveAddress) }
            }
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
            AppField(st.key, a.setKey, stringResource(R.string.sweep_key), mono = true, kind = FieldKind.SECRET_KEY)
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
    SweepError.NOTHING_FOUND -> stringResource(R.string.sweep_no_coins, st.sourcesAnswered, st.sourcesAsked)
    SweepError.ONLY_REPORTED -> stringResource(R.string.sweep_only_reported)
    SweepError.TOO_SMALL -> stringResource(R.string.error_sweep_too_small, amountWithUnit(st.provenSats, unit), amountWithUnit(st.feeSats, unit))
    else -> commonSweepError(e)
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
        SweepError.COPY_REFUSED -> R.string.error_copy_refused
        else -> R.string.error_sweep_incomplete
    },
)

// ── Import from SimplyCash ──────────────────────────────────────────────────────────────────────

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
)

@Composable
fun ImportScreen(vm: ImportViewModel, unit: AmountUnit, onBack: () -> Unit, onDone: () -> Unit) {
    val st = vm.observe()
    DisposableEffect(vm) { onDispose { vm.wipe() } }
    if (st.phase in IMPORT_KEEP_ON) KeepScreenOn()
    val offMain = rememberOffMain()
    val haptic = rememberHaptic()
    LaunchedEffect(st.phase) {
        if (st.phase == ImportPhase.DONE) haptic(Tap.Confirm) else if (st.phase == ImportPhase.UNSEEN) haptic(Tap.Reject)
    }
    val actions = ImportActions(
        setBox = vm::setBox, setPath = vm::setPath, setPassphrase = vm::setPassphrase, read = vm::read, acknowledge = vm::acknowledge,
        scan = { offMain { vm.scan() } }, deeper = { offMain { vm.scanDeeper() } }, confirm = { offMain { vm.confirm() } },
        retry = { offMain { vm.retry() } }, done = onDone, canScan = vm.canScan, canSweep = vm.canSweep,
    )
    ScreenScaffold(stringResource(R.string.more_import), onBack) { ImportBody(st, unit, actions) }
}

@Composable
fun ImportBody(st: ImportState, unit: AmountUnit, a: ImportActions) {
    when (st.phase) {
        ImportPhase.INPUT -> {
            WarningCard(stringResource(R.string.import_new_words_notice))
            Body(stringResource(R.string.import_intro))
            AppField(st.box, a.setBox, stringResource(R.string.import_box), mono = true, kind = FieldKind.WORD)
            AppField(st.pathField, a.setPath, stringResource(R.string.import_path), mono = true)
            AppField(st.passphraseField, a.setPassphrase, stringResource(R.string.import_passphrase), kind = FieldKind.PASSPHRASE)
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
                    if (st.list != Bip39List.ENGLISH) Muted(stringResource(R.string.import_list_line, stringResource(listName(st.list))))
                    if (st.completed) Muted(stringResource(R.string.import_completed))
                    for (r in st.alsoReadAs) Body(stringResource(R.string.import_also_read, stringResource(listName(r.lists.first())), r.words))
                    Body(stringResource(R.string.import_path_line, st.path))
                    if (st.hasPassphrase) Muted(stringResource(R.string.import_has_passphrase))
                    if (st.alsoTrimmed) Muted(stringResource(R.string.import_also_trimmed))
                }
            }
            if (st.depthWarning) WarningCard(stringResource(R.string.import_depth_warning))
            if (st.pathMWarning) WarningCard(stringResource(R.string.import_path_m_warning))
            if ((st.depthWarning || st.pathMWarning) && !st.acknowledged) QuietButton(stringResource(R.string.import_ack), a.acknowledge)
            ErrorText(importErrorText(st, unit))
            PinnedBottom {
                AppButton(stringResource(R.string.import_scan), a.scan, Modifier.fillMaxWidth(), a.canScan)
                QuietButton(stringResource(R.string.cancel), { a.setBox(st.box) }, Modifier.fillMaxWidth())
            }
        }
        ImportPhase.SCANNING -> {
            Working(stringResource(R.string.import_scanning))
            Muted(stringResource(R.string.import_gap, st.gap))
        }
        ImportPhase.SENDING -> Working(stringResource(R.string.sweep_sending))
        ImportPhase.DONE -> {
            Heading(stringResource(R.string.sweep_done))
            st.txid?.let { Fact(stringResource(R.string.sweep_txid), it, mono = true) }
            Muted(stringResource(R.string.sweep_keep_paper))
            Muted(stringResource(R.string.import_found_note))
            if (st.showNextStep) {
                Heading(stringResource(R.string.import_next_title))
                InfoCard { Body(stringResource(R.string.import_next_body)) }
            }
            PinnedBottom { AppButton(stringResource(R.string.done), a.done, Modifier.fillMaxWidth()) }
        }
        ImportPhase.UNSEEN -> {
            WarningCard(stringResource(R.string.sweep_unseen))
            st.txid?.let { Fact(stringResource(R.string.sweep_txid), it, mono = true) }
            ErrorText(importErrorText(st, unit))
            PinnedBottom {
                AppButton(stringResource(R.string.sweep_retry), a.retry, Modifier.fillMaxWidth())
                QuietButton(stringResource(R.string.sweep_leave), a.done, Modifier.fillMaxWidth())
            }
        }
        ImportPhase.RESULT -> {
            Heading(stringResource(R.string.import_sets_title))
            Muted(stringResource(R.string.import_gap, st.gap))
            st.branches.forEach { BranchRow(it, unit) }
            if (st.incomplete) WarningCard(stringResource(R.string.import_incomplete))
            ErrorText(importErrorText(st, unit))
            if (st.provenSats > 0 && st.outputSats > 0) {
                InfoCard {
                    Fact(stringResource(R.string.sweep_proven), amountWithUnit(st.provenSats, unit))
                    Fact(stringResource(R.string.confirm_fee), amountWithUnit(st.feeSats, unit))
                    Fact(stringResource(R.string.sweep_receives), amountWithUnit(st.outputSats, unit))
                    Fact(stringResource(R.string.sweep_receive), st.receiveAddress, mono = true)
                    st.receiveSeal?.let { SealLine(it, 32.dp, subject = st.receiveAddress) }
                }
                Muted(stringResource(R.string.import_found_note))
            } else if (!st.incomplete && st.error == null) {
                Body(stringResource(R.string.import_nothing))
                if (!st.isKey) {
                    Body(stringResource(R.string.import_path_line, st.path))
                    Muted(stringResource(if (st.hasPassphrase) R.string.import_has_passphrase else R.string.import_no_passphrase))
                }
            }
            if (st.leftSats > 0) Muted(stringResource(R.string.import_left_total, amountWithUnit(st.leftSats, unit)))
            Muted(stringResource(R.string.import_ios_note))
            val canSweepNow = st.provenSats > 0 && st.outputSats > 0
            if (canSweepNow && !a.canSweep) ErrorText(stringResource(R.string.error_no_route))
            if (canSweepNow || st.canScanDeeper) {
                PinnedBottom {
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
            ImportKeys.PathKind.HANDLE -> R.string.import_set_handle
            ImportKeys.PathKind.KEY -> R.string.import_set_key
        },
    )
    val derivation = stringResource(if (b.standard) R.string.import_standard else R.string.import_old)
    val passphrase = stringResource(if (b.trimmedPassphrase) R.string.import_trimmed else R.string.import_exact)
    InfoCard {
        Body(stringResource(R.string.import_set, kind, derivation, passphrase))
        b.list?.let { Muted(stringResource(R.string.import_set_list, stringResource(listName(it)))) }
        if (b.read) Muted(stringResource(R.string.import_found_left, amountWithUnit(b.foundSats, unit), amountWithUnit(b.leftSats, unit)))
        else ErrorText(stringResource(R.string.import_unreadable))
    }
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
    },
)

@Composable
private fun importErrorText(st: ImportState, unit: AmountUnit): String? = when (val e = st.error) {
    null -> null
    SweepError.TOO_SMALL -> stringResource(R.string.error_sweep_too_small, amountWithUnit(st.provenSats, unit), amountWithUnit(st.feeSats, unit))
    else -> commonSweepError(e)
}
