// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.print.QrScanProfile
import io.github.rexstarbsv.simplysats.core.DiceOnly
import io.github.rexstarbsv.simplysats.core.SeedOrigin
import io.github.rexstarbsv.simplysats.core.backup.PickerGuard
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vm.OpenPhase
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.ScanProgress
import io.github.rexstarbsv.simplysats.core.vm.EnrolStep
import io.github.rexstarbsv.simplysats.core.vm.NEW_WORD_COUNTS
import io.github.rexstarbsv.simplysats.core.vm.RESTORE_WORD_COUNTS
import io.github.rexstarbsv.simplysats.core.vm.Discard
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupState
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun setupError(e: SetupError?, waitSeconds: Int = 0, diceNeeded: Int = 0, room: Int = 0): String? = when (e) {
    SetupError.WALLET_LIMIT -> stringResource(R.string.error_wallet_limit)
    SetupError.FILE_TOO_MANY -> stringResource(R.string.error_file_too_many, room)
    SetupError.DICE_TOO_FEW -> stringResource(R.string.error_dice_few, diceNeeded)
    SetupError.PIN_SHORT -> stringResource(R.string.error_pin_short)
    SetupError.STORAGE_LOST -> stringResource(R.string.error_storage_lost)
    SetupError.STORAGE_NEWER -> stringResource(R.string.error_storage_newer)
    SetupError.STORAGE_BUSY -> stringResource(R.string.error_storage_busy)
    SetupError.PIN_NOT_DIGITS -> stringResource(R.string.error_pin_digits)
    SetupError.LOCK_TOO_LONG -> stringResource(R.string.error_lock_long)
    SetupError.LOCK_WRONG -> stringResource(R.string.error_lock_wrong)
    SetupError.LOCK_THROTTLED -> pluralText(R.plurals.error_throttled, waitSeconds)
    SetupError.KEYS_NEED_NEWER_ANDROID -> stringResource(R.string.error_keys_newer_android)
    SetupError.COPY_REFUSED -> stringResource(R.string.error_copy_refused)
    SetupError.GATE_PASSPHRASE_WRONG -> stringResource(R.string.error_gate_passphrase)
    SetupError.WALLET_LOST_LOCK_SET -> stringResource(R.string.error_wallet_lost_lock_set)
    SetupError.WORDS_INVALID -> stringResource(R.string.error_words_invalid)
    SetupError.DUPLICATE -> stringResource(R.string.error_wallet_duplicate)
    SetupError.SAVE_FAILED -> stringResource(R.string.error_save_failed)
    SetupError.WORDS_INCOMPLETE -> stringResource(R.string.error_words_incomplete)
    SetupError.WORD_UNKNOWN -> stringResource(R.string.error_word_unknown)
    SetupError.MISMATCH -> stringResource(R.string.error_gate_mismatch)
    SetupError.PASSPHRASE_EMPTY -> stringResource(R.string.error_passphrase_empty)
    SetupError.PASSPHRASE_MISMATCH -> stringResource(R.string.error_passphrase_mismatch)
    SetupError.PASSWORD_SHORT -> stringResource(R.string.error_password_short)
    SetupError.PASSWORD_DIGITS_SHORT -> stringResource(R.string.error_password_digits_short)
    SetupError.PASSWORD_COMMON -> stringResource(R.string.bf_problem_common)
    SetupError.PASSWORD_SEQUENCE -> stringResource(R.string.bf_problem_sequence)
    SetupError.PIN_COMMON -> stringResource(R.string.pin_problem_common)
    SetupError.PIN_SEQUENCE -> stringResource(R.string.pin_problem_sequence)
    SetupError.PASSWORD_MISMATCH -> stringResource(R.string.error_password_mismatch)
    SetupError.XPUB_INVALID -> stringResource(R.string.error_xpub)
    SetupError.RADIOS_ON -> stringResource(R.string.error_radios_on)
    null -> null
}

/**
 * The second line under a refused phrase: what the words actually are. Shown only beside
 * [SetupError.WORDS_INVALID], so a hint left over from an earlier attempt cannot appear against a
 * later one. Returns null when nothing is recognised, leaving the plain message alone.
 */
@Composable
private fun repairLines(repairs: List<SeedOrigin.Repair>): String {
    val lines = ArrayList<String>(repairs.size)
    for (r in repairs) {
        lines += when (r) {
            is SeedOrigin.Repair.OneWord -> stringResource(R.string.seed_origin_repair_word, r.position)
            is SeedOrigin.Repair.SwapAdjacent -> stringResource(R.string.seed_origin_repair_swap, r.first, r.first + 1)
        }
    }
    return lines.joinToString("\n")
}

@Composable
private fun badChecksumHint(words: Int, repairs: List<SeedOrigin.Repair>): String =
    if (repairs.isEmpty()) {
        stringResource(R.string.seed_origin_bad_checksum, words)
    } else {
        stringResource(R.string.seed_origin_bad_checksum_repairs, words, repairLines(repairs))
    }

/**
 * The second line under a refused phrase: what the words actually are. Shown beside the two refusals a
 * phrase can draw, WORDS_INVALID and WORD_UNKNOWN, because the hints that matter most for an
 * unfamiliar phrase (another language, a four-letter backup, a key pasted by mistake) are refused as
 * WORD_UNKNOWN and would otherwise never be reachable from this screen at all. Returns null when
 * nothing is recognised, leaving the plain message alone.
 */
@Composable
private fun seedOriginHint(e: SetupError?, hint: SeedOrigin?): String? {
    if ((e != SetupError.WORDS_INVALID && e != SetupError.WORD_UNKNOWN && e != SetupError.WORDS_INCOMPLETE) || hint == null) return null
    return when (hint) {
        is SeedOrigin.ElectrumSeed -> stringResource(R.string.seed_origin_electrum, hint.kind)
        is SeedOrigin.ElectrumOrBip39 ->
            stringResource(R.string.seed_origin_electrum_or_bip39, hint.kind) +
                if (hint.repairs.isEmpty()) "" else "\n\n" + badChecksumHint(hint.words, hint.repairs)
        is SeedOrigin.ElectrumOldHex -> stringResource(R.string.seed_origin_electrum_hex)
        is SeedOrigin.ElectrumOldWords -> stringResource(R.string.seed_origin_electrum_old)
        is SeedOrigin.Bip39OtherLanguage -> stringResource(R.string.seed_origin_other_language, hint.language)
        is SeedOrigin.Bip39BadChecksum -> badChecksumHint(hint.words, hint.repairs)
        is SeedOrigin.Bip39Abbreviated -> stringResource(R.string.seed_origin_abbreviated)
        is SeedOrigin.Slip39Share -> stringResource(R.string.seed_origin_slip39, hint.words)
        is SeedOrigin.MasterKeyXprv -> stringResource(R.string.seed_origin_xprv)
        is SeedOrigin.WatchKeyXpub -> stringResource(R.string.seed_origin_xpub)
        is SeedOrigin.WifKey -> stringResource(R.string.seed_origin_wif)
        is SeedOrigin.Bip38Key -> stringResource(R.string.seed_origin_bip38)
        is SeedOrigin.MiniKey -> stringResource(R.string.seed_origin_minikey)
        is SeedOrigin.RawHex -> stringResource(R.string.seed_origin_rawhex)
        // A phrase this wallet restores, and a phrase nothing recognises, both add no second line.
        is SeedOrigin.Bip39English, is SeedOrigin.Unrecognised -> null
    }
}

/**
 * Asked before anything the user typed is destroyed. Four controls used to do it silently and none of
 * them looks destructive: re-selecting the level already chosen, changing level, stepping back from the
 * words, and the system Back gesture at a step whose top bar shows no arrow. Staying is the default
 * action: the dismiss and the outside tap both keep the words.
 */
@Composable
private fun DiscardDialog(vm: SetupViewModel, what: Discard) {
    val body = when (what) {
        is Discard.ChangeLevel -> stringResource(R.string.discard_level)
        is Discard.BackFromWords -> stringResource(R.string.discard_back_words)
        is Discard.LeaveSetup -> stringResource(R.string.discard_leave_setup)
        is Discard.WatchOnly -> stringResource(R.string.discard_watch_only)
    }
    val go = if (what is Discard.LeaveSetup) R.string.discard_leave else R.string.discard_clear
    AlertDialog(
        onDismissRequest = { vm.cancelDiscard() },
        title = { Text(stringResource(R.string.discard_title)) },
        text = { DialogColumn { Text(body) } },
        confirmButton = { QuietButton(stringResource(go), { vm.confirmDiscard() }) },
        dismissButton = { QuietButton(stringResource(R.string.discard_stay), { vm.cancelDiscard() }) },
    )
}

@Composable
fun SetupScreen(vm: SetupViewModel, picker: PickerGuard, canLeave: Boolean, onBack: () -> Unit) {
    HideKeyboardOnLeave()
    val st = vm.observe()
    st.pendingDiscard?.let { DiscardDialog(vm, it) }
    if (st.scanningXpub && st.step == SetupStep.WATCH) {
        QrScanScreen(onResult = { vm.scannedXpub(it) }, onCancel = { vm.scanXpub(false) }, title = R.string.scan_title_xpub, largestCodeBytes = QrScanProfile.XPUB_CODE_BYTES)
        return
    }
    val back: (() -> Unit)? = if (st.step != SetupStep.CHOOSE || canLeave) onBack else null
    val noBack = st.step == SetupStep.PASSWORD || st.step == SetupStep.STRENGTHEN || st.step == SetupStep.RESTORE_SCAN || st.step == SetupStep.DONE
    // Level 2: the radios are read twice a second wherever words are shown or typed, and the screen is covered while one is on.
    if (st.level == ColdLevel.TWO && (st.step == SetupStep.NEW_OPTIONS || st.step in RADIO_STEPS)) RadioTicker { vm.radioTick() }
    // The camera steps of the signer enrolment lay out their own text region (see ScanLayout), so the host does not scroll then.
    val signerScan = st.step == SetupStep.SIGNER && vm.signer.observe().step == EnrolStep.SCAN
    if (st.step in KEEP_ON_STEPS) KeepScreenOn()
    ScreenScaffold(stringResource(setupTitle(st.step)), if (noBack) null else back, scroll = !signerScan, cameraBar = signerScan) {
        if (st.covered) {
            // the cover hides the level list, so a phone that cannot hold level 1 says it here too
            if (st.keysRefusedHere && st.step == SetupStep.RESTORE_WORDS) WarningCard(stringResource(R.string.setup_keys_refused_here))
            RadioCover(st.radiosOn)
            return@ScreenScaffold
        }
        if (st.radiosMayComeBack && st.step != SetupStep.DONE) Muted(stringResource(R.string.radio_may_return))
        when (st.step) {
            SetupStep.CHOOSE -> Choose(vm, st.stopped, st.error, st.listsNotSaved)
            SetupStep.NEW_OPTIONS -> NewOptions(vm, st)
            SetupStep.DICE_INFO -> DiceInfo()
            SetupStep.PASSPHRASE -> PassphraseStep(vm, st)
            SetupStep.WORDS -> ShowWords(vm, st)
            SetupStep.GATE -> Gate(vm, st)
            SetupStep.PASSWORD -> PasswordStep(vm, st)
            SetupStep.STRENGTHEN -> StrengthenStep(vm, st)
            SetupStep.RESTORE_WORDS -> RestoreWords(vm, st)
            SetupStep.RESTORE_SEAL -> RestoreSeal(vm, st)
            SetupStep.RESTORE_SCAN -> RestoreScan(vm, st)
            SetupStep.WATCH -> Watch(vm, st) { vm.scanXpub(true) }
            SetupStep.SIGNER -> SignerEnrolScreen(vm.signer)
            SetupStep.FILE -> RestoreFile(vm, st, picker)
            SetupStep.FILE_PASSPHRASE -> FilePassphrase(vm, st)
            SetupStep.DONE -> if (st.fileNoWordShape.isNotEmpty() || st.fileSkipped > 0 || st.fileFailed > 0 || st.listsNotSaved) {
                if (st.listsNotSaved) ErrorText(stringResource(R.string.setup_lists_not_saved))
                if (st.fileSkipped > 0 || st.fileFailed > 0) Body(stringResource(R.string.setup_file_counts, st.fileSaved, st.fileSkipped))
                if (st.fileFailed > 0) {
                    Body(stringResource(R.string.setup_file_failed, st.fileFailed))
                    ErrorText(setupError(st.fileFailReason))
                }
                if (st.fileNoWordShape.isNotEmpty()) Body(stringResource(R.string.setup_file_noshape, st.fileNoWordShape.joinToString(", ")))
                PinnedBottom { AppButton(stringResource(R.string.done), { vm.noShapeNoted() }, Modifier.fillMaxWidth()) }
            }
        }
    }
}

/** The words shown or typed back and the restore scan are lost when the screen goes off, so the screen stays on for them. */
private val KEEP_ON_STEPS = setOf(SetupStep.WORDS, SetupStep.GATE, SetupStep.RESTORE_WORDS, SetupStep.RESTORE_SEAL, SetupStep.RESTORE_SCAN, SetupStep.PASSWORD, SetupStep.STRENGTHEN)

private val RADIO_STEPS = setOf(SetupStep.PASSPHRASE, SetupStep.WORDS, SetupStep.GATE, SetupStep.RESTORE_WORDS, SetupStep.RESTORE_SEAL)

private fun setupTitle(s: SetupStep): Int = when (s) {
    SetupStep.CHOOSE -> R.string.setup_title
    SetupStep.NEW_OPTIONS, SetupStep.PASSPHRASE -> R.string.setup_new
    SetupStep.DICE_INFO -> R.string.dice_info_title
    SetupStep.WORDS -> R.string.setup_words_title
    SetupStep.GATE -> R.string.setup_gate_title
    SetupStep.PASSWORD -> R.string.setup_password_title
    SetupStep.STRENGTHEN -> R.string.setup_strengthen_title
    SetupStep.RESTORE_WORDS, SetupStep.RESTORE_SEAL, SetupStep.RESTORE_SCAN -> R.string.setup_restore
    SetupStep.WATCH -> R.string.setup_watch
    SetupStep.SIGNER -> R.string.setup_signer_title
    SetupStep.FILE, SetupStep.FILE_PASSPHRASE -> R.string.setup_file_title
    SetupStep.DONE -> R.string.setup_title
}

@Composable
private fun Choice(title: String, body: String, onClick: () -> Unit) {
    InfoCard {
        Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Muted(body)
        }
    }
}

@Composable
private fun Choose(vm: SetupViewModel, stopped: Boolean, error: SetupError?, listsNotSaved: Boolean) {
    VersionLabel()
    if (stopped) Body(stringResource(R.string.setup_stopped))
    var noteClosed by remember { mutableStateOf(0) }
    val halfway = remember(noteClosed) { vm.interrupted }
    halfway?.let { n ->
        WarningCard(if (n.saved >= n.total) stringResource(R.string.setup_file_interrupted_all) else stringResource(R.string.setup_file_interrupted, n.saved, n.total))
        QuietButton(stringResource(R.string.close), { vm.clearInterrupted(); noteClosed++ }, Modifier.fillMaxWidth())
    }
    // at the limit nothing new can be made or typed: said first, and only the restore of a file is left (it can still bring
    // back the notes, the address book and the frozen coins, and wallets that are not here yet if the person makes room)
    if (vm.walletRoom() <= 0) {
        WarningCard(stringResource(R.string.error_wallet_limit))
        if (vm.damagedCount() > 0) Muted(stringResource(R.string.error_wallet_limit_damaged))
        Choice(stringResource(R.string.setup_file), stringResource(R.string.setup_file_body)) { vm.chooseFile() }
        // the limit is stated once: by the card above, not again as an error
        if (listsNotSaved) ErrorText(stringResource(R.string.setup_lists_not_saved))
        ErrorText(setupError(error.takeIf { it != SetupError.WALLET_LIMIT }))
        return
    }
    Body(stringResource(R.string.setup_intro))
    Choice(stringResource(R.string.setup_new), stringResource(R.string.setup_new_body)) { vm.chooseNew() }
    Choice(stringResource(R.string.setup_restore), stringResource(R.string.setup_restore_body)) { vm.chooseRestore() }
    Choice(stringResource(R.string.more_import), stringResource(R.string.setup_import_body)) { vm.chooseImport() }
    Choice(stringResource(R.string.setup_file), stringResource(R.string.setup_file_body)) { vm.chooseFile() }
    if (LocalLevel3.current) Choice(stringResource(R.string.setup_signer), stringResource(R.string.setup_signer_body)) { vm.chooseSigner() }
    Choice(stringResource(R.string.setup_watch), stringResource(R.string.setup_watch_body)) { vm.chooseWatch() }
    if (listsNotSaved) ErrorText(stringResource(R.string.setup_lists_not_saved))
    ErrorText(setupError(error))
}

@Composable
private fun LevelPicker(vm: SetupViewModel, st: SetupState, levels: List<ColdLevel>) {
    val level3 = LocalLevel3.current
    // B4: this depends only on the Android version, so it is said before anything is chosen or typed.
    if (st.keysRefusedHere) WarningCard(stringResource(R.string.setup_keys_refused_here))
    levels.forEach { l ->
        if (l == ColdLevel.THREE && !level3) {
            // switched off in this build: shown greyed out and disabled, with no description of it
            Row(Modifier.fillMaxWidth().alpha(0.38f), verticalAlignment = Alignment.Top) {
                RadioButton(selected = false, onClick = null, enabled = false)
                Column(Modifier.padding(top = 10.dp)) {
                    Text(levelName(l), color = MaterialTheme.colorScheme.onBackground)
                    Muted(stringResource(R.string.level_three_not_yet))
                }
            }
            return@forEach
        }
        if (l == ColdLevel.ONE && st.keysRefusedHere) {
            // a phone before Android 11: the card above the list says why
            Row(Modifier.fillMaxWidth().alpha(0.38f), verticalAlignment = Alignment.Top) {
                // the same room as the other choices, so the names line up
                RadioButton(selected = false, onClick = null, modifier = Modifier.minimumInteractiveComponentSize(), enabled = false)
                Column(Modifier.padding(top = 10.dp)) {
                    Text(levelName(l), color = MaterialTheme.colorScheme.onBackground)
                    Muted(levelShort(l))
                }
            }
            return@forEach
        }
        Row(Modifier.fillMaxWidth().clickable { vm.setLevel(l) }, verticalAlignment = Alignment.Top) {
            RadioButton(selected = st.level == l, onClick = { vm.setLevel(l) })
            Column(Modifier.padding(top = 10.dp)) {
                Text(levelName(l), color = MaterialTheme.colorScheme.onBackground)
                Muted(if (st.level == l) levelBlurb(l) else levelShort(l))
            }
        }
    }
}

@Composable
private fun WordCountPicker(vm: SetupViewModel, st: SetupState) {
    val counts = if (st.step == SetupStep.RESTORE_WORDS) RESTORE_WORD_COUNTS else NEW_WORD_COUNTS
    Segmented(counts.map { stringResource(R.string.words_n, it) }, counts.indexOf(st.wordCount).coerceAtLeast(0)) {
        vm.setWordCount(counts[it])
    }
}

@Composable
private fun NewOptions(vm: SetupViewModel, st: SetupState) {
    // Next works only once the text of the chosen level (its description, warning and instructions) has been scrolled into view.
    var seen by remember(st.level) { mutableStateOf(false) }
    Heading(stringResource(R.string.setup_level_heading))
    LevelPicker(vm, st, ColdLevel.values().toList())
    if (st.level != ColdLevel.THREE) {
        // what belongs to the chosen level sits right under the choice, before the number of words and the dice
        if (st.level == ColdLevel.TWO && vm.oldPhoneWarning) WarningCard(stringResource(R.string.old_phone_warning))
        if (st.level == ColdLevel.TWO) LevelTwoRadios(st)
        SeenMarker(st.level) { seen = true }
        Heading(stringResource(R.string.setup_words_heading))
        WordCountPicker(vm, st)
        DiceHeading(vm)
        Segmented(
            listOf(stringResource(R.string.setup_dice_mixed), stringResource(R.string.setup_dice_only)),
            if (st.diceOnly) 1 else 0,
        ) { vm.setDiceOnly(it == 1) }
        Muted(stringResource(if (st.diceOnly) R.string.setup_dice_only_hint else R.string.setup_dice_hint))
        AppField(
            st.dice, { vm.setDice(it) },
            stringResource(if (st.diceOnly) R.string.setup_dice_only_field else R.string.setup_dice),
            kind = FieldKind.DICE,
        )
        if (st.diceOnly) Muted(stringResource(R.string.setup_dice_count, st.diceCount, st.diceNeeded))
    } else {
        Body(stringResource(R.string.setup_level_three_note))
        SeenMarker(st.level) { seen = true }
    }
    ErrorText(setupError(st.error, diceNeeded = st.diceNeeded))
    PinnedBottom {
        WatchInstead(vm, st)
        if (!seen) Muted(stringResource(R.string.setup_read_first))
        AppButton(stringResource(R.string.next), { vm.nextFromOptions() }, Modifier.fillMaxWidth(), enabled = seen)
    }
}

@Composable
private fun DiceHeading(vm: SetupViewModel) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Heading(stringResource(R.string.setup_dice_heading))
        IconButton(onClick = { vm.openDiceInfo() }) {
            Icon(Icons.Default.Info, contentDescription = stringResource(R.string.dice_info_button))
        }
    }
}

@Composable
private fun DiceInfo() {
    Body(stringResource(R.string.dice_info_intro))
    Heading(stringResource(R.string.dice_info_mixed_head))
    Body(stringResource(R.string.dice_info_mixed_1))
    Body(stringResource(R.string.dice_info_mixed_2))
    Heading(stringResource(R.string.dice_info_only_head))
    Body(stringResource(R.string.dice_info_only_1))
    Body(
        stringResource(
            R.string.dice_info_only_2, DiceOnly.bitsPerRollText,
            DiceOnly.minRolls(24), DiceOnly.strengthBits(24), DiceOnly.minRolls(12), DiceOnly.strengthBits(12),
        ),
    )
    Heading(stringResource(R.string.dice_info_wrong_head))
    Body(stringResource(R.string.dice_info_wrong_1))
    Body(stringResource(R.string.dice_info_wrong_2))
    Body(stringResource(R.string.dice_info_wrong_3))
    Heading(stringResource(R.string.dice_info_check_head))
    Body(stringResource(R.string.dice_info_check, DiceOnly.hexChars(24), DiceOnly.hexChars(12)))
    Body(stringResource(R.string.dice_info_closing))
}

@Composable
private fun LevelTwoRadios(st: SetupState, restoring: Boolean = false) {
    Heading(stringResource(R.string.radio_title))
    // C9: radio_body is the spend-from-paper text and says leaving "cancels this payment". There is no
    // payment in a restore, so the one warning that matters read as not applying, while leaving for the
    // Settings app really does end the setup.
    Muted(stringResource(if (restoring) R.string.radio_body_restore else R.string.radio_body))
    Muted(stringResource(R.string.setup_level_two_radios))
    RadioStatus(st.radiosOn)
}

/** On an Android before 11 the way out of a refused level 1 wallet: watch only. */
@Composable
private fun WatchInstead(vm: SetupViewModel, st: SetupState) {
    if (st.error == SetupError.KEYS_NEED_NEWER_ANDROID) {
        AppButton(stringResource(R.string.setup_use_watch), { vm.useWatchOnly() }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun PassphraseStep(vm: SetupViewModel, st: SetupState) {
    Heading(stringResource(R.string.setup_passphrase_heading))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Body(stringResource(R.string.setup_passphrase_toggle))
        Switch(checked = st.usePassphrase, onCheckedChange = { vm.setUsePassphrase(it) })
    }
    if (st.usePassphrase) {
        WarningCard(stringResource(R.string.setup_passphrase_warning))
        AppField(st.passphrase, { vm.setPassphrase(it) }, stringResource(R.string.passphrase), password = true, kind = FieldKind.PASSPHRASE, keepWhenHidden = true)
        AppField(st.passphraseConfirm, { vm.setPassphraseConfirm(it) }, stringResource(R.string.passphrase_again), password = true, kind = FieldKind.PASSPHRASE, keepWhenHidden = true)
        if (st.passphraseEdgeSpace) WarningCard(stringResource(R.string.setup_passphrase_edge_space))
        Muted(stringResource(R.string.setup_passphrase_strong))
    } else {
        Muted(stringResource(R.string.setup_passphrase_off))
    }
    ErrorText(setupError(st.error))
    PinnedBottom { AppButton(stringResource(R.string.next), { vm.nextFromPassphrase() }, Modifier.fillMaxWidth()) }
}

@Composable
private fun ShowWords(vm: SetupViewModel, st: SetupState) {
    if (st.fromFile) {
        Muted(stringResource(R.string.setup_file_count, st.fileIndex, st.fileTotal, st.fileName))
        WarningCard(stringResource(R.string.setup_file_words_note))
    }
    Body(stringResource(R.string.setup_words_body, st.shownWords.size))
    NumberedWords(st.shownWords)
    WarningCard(stringResource(R.string.data_wipe_notice))
    InfoCard {
        Fact(stringResource(R.string.setup_path_label), st.pathLine, mono = true)
        // A wallet with a 25th word must NOT be told to write its seal beside the words. That seal is
        // derived WITH the 25th word, so a copy sitting next to the words is exactly the artefact
        // PrintId refuses to print: it lets anyone holding the paper test 25th-word guesses offline.
        // It also cannot be matched later, because the restore check for such a wallet shows an
        // address seal instead and never this one (sweep finding A2).
        if (st.usePassphrase) {
            Muted(stringResource(R.string.setup_seal_hint_passphrase))
        } else {
            st.seal?.let { SealLine(it, SealSizes.ADDRESS) }
            Muted(stringResource(R.string.setup_seal_hint))
        }
    }
    if (st.diceDigest.isNotEmpty()) {
        InfoCard {
            Heading(stringResource(R.string.setup_dice_verify_title))
            Muted(stringResource(R.string.setup_dice_verify_body, st.shownWords.size, if (st.shownWords.size == 24) 64 else 32))
            Fact(stringResource(R.string.setup_dice_verify_digest), st.diceDigest, mono = true)
        }
    }
    PinnedBottom {
        if (st.passphrase.isNotEmpty() && st.usePassphrase) WarningCard(stringResource(R.string.setup_passphrase_remember))
        AppButton(stringResource(R.string.setup_written), { vm.nextFromWords() }, Modifier.fillMaxWidth())
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun WordFields(vm: SetupViewModel, st: SetupState) {
    val focuses = remember { mutableListOf<FieldFocus>() }
    while (focuses.size < st.typed.size) focuses.add(FieldFocus())
    // Taking focus scrolls to word 1, past the card that says this phone cannot hold level 1: there the page stays at its top.
    val cardFirst = st.keysRefusedHere && st.step == SetupStep.RESTORE_WORDS
    if (focuses.isNotEmpty() && !cardFirst) AutoFocusEffect(focuses[0])

    // The word being typed goes to the TOP of the screen, not merely into view. Twelve or
    // twenty-four fields do not fit on a phone, so the one in hand kept ending up on the last
    // visible line with its suggestions behind the keyboard (operator, 2026-12-15). Asking for a
    // rectangle a screen tall, measured from the row, makes the scroller put the row's top at the
    // viewport's top rather than just scrolling until it is barely visible.
    val requesters = remember { mutableListOf<BringIntoViewRequester>() }
    while (requesters.size < st.typed.size) requesters.add(BringIntoViewRequester())
    val scope = rememberCoroutineScope()
    fun toTop(i: Int) {
        if (i !in requesters.indices) return
        scope.launch {
            // The suggestions of the word just finished close first: measured before that, the page went one row too far and
            // hid the field being typed in.
            repeat(2) { withFrameNanos {} }
            runCatching { requesters[i].bringIntoView(Rect(0f, 0f, 1f, 4000f)) }
        }
    }
    st.typed.forEachIndexed { i, _ ->
        // Set on every composition: the list is rebuilt when the word count changes, and a stale
        // callback would scroll to the wrong row.
        focuses[i].onFocused = { toTop(i) }
    }

    st.typed.forEachIndexed { i, word ->
        Row(
            Modifier.fillMaxWidth().bringIntoViewRequester(requesters[i]),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("${i + 1}.", Modifier.padding(end = 4.dp), color = MaterialTheme.colorScheme.onBackground)
            // C7: the refusal knew which word was not on the list and threw the index away, so nothing
            // on a 24-field screen pointed at word 17, and a word holding an invisible character looked
            // perfectly correct. The field itself is marked now.
            val notOnList = when {
                (i + 1) in st.unknownWords -> stringResource(R.string.word_not_on_list)
                (i + 1) in st.wrongWords -> stringResource(R.string.word_check_this)
                else -> null
            }
            AppField(
                word, { vm.setWord(i, it) }, stringResource(R.string.word_n, i + 1),
                modifier = Modifier.weight(1f), mono = true, kind = FieldKind.WORD, keepWhenHidden = true, focus = focuses[i], error = notOnList,
            )
        }
        WordSuggestions(vm.suggestions(i)) {
            vm.setWord(i, it)
            // Taking a suggestion moves to the next word, as before, and now brings
            // that one to the top too rather than leaving the reader looking at the
            // word they have just finished.
            if (i + 1 < focuses.size) { focuses[i + 1].request(); toTop(i + 1) } else toTop(i)
        }
    }
}

@Composable
private fun Gate(vm: SetupViewModel, st: SetupState) {
    Body(stringResource(R.string.setup_gate_body))
    WordFields(vm, st)
    if (st.usePassphrase) {
        AppField(st.typedPassphrase, { vm.setTypedPassphrase(it) }, stringResource(R.string.passphrase), password = true, kind = FieldKind.PASSPHRASE, keepWhenHidden = true,
            error = if (st.wrongPassphrase) stringResource(R.string.word25_check) else null)
    }
    ErrorText(setupError(st.error))
    PinnedBottom {
        Muted(stringResource(R.string.setup_gate_no_skip))
        AppButton(stringResource(R.string.setup_gate_check), { vm.submitGate() }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun PasswordStep(vm: SetupViewModel, st: SetupState) {
    val err = setupError(st.error, st.waitSeconds)
    val offMain = rememberOffMain()
    val focus = rememberFieldFocus(true)
    if (st.saving) {
        SetupSavingPanel(st)
        return
    }
    if (vm.lockIsSet) {
        val pin = vm.existingLockKind == LockKind.PIN
        val several = st.fromFile && st.fileTotal > 1
        Body(
            stringResource(
                when {
                    st.fromFile && pin -> R.string.setup_password_file_pin
                    st.fromFile -> R.string.setup_password_file_password
                    else -> R.string.setup_password_enter_body
                },
            ),
        )
        AppField(st.password, { vm.setPassword(it) }, stringResource(R.string.pin_or_password), password = !pin, numeric = pin, focus = focus)
        ErrorText(err)
        PinnedBottom {
            AppButton(
                if (several) stringResource(R.string.setup_password_save_n, st.fileTotal - st.fileIndex + 1) else stringResource(R.string.setup_password_save),
                { offMain { vm.submitPassword() } }, Modifier.fillMaxWidth(),
            )
        }
        return
    }
    val pin = st.lockKind == LockKind.PIN
    Body(stringResource(if (st.level == ColdLevel.ONE) R.string.setup_password_body_keys else R.string.setup_password_body))
    Segmented(
        listOf(stringResource(R.string.lock_kind_pin), stringResource(R.string.lock_kind_password)),
        if (pin) 0 else 1,
    ) { vm.setLockKind(if (it == 0) LockKind.PIN else LockKind.PASSWORD) }
    AppField(st.password, { vm.setPassword(it) }, stringResource(if (pin) R.string.pin else R.string.password), password = !pin, numeric = pin, focus = focus)
    AppField(
        st.passwordConfirm, { vm.setPasswordConfirm(it) },
        stringResource(if (pin) R.string.pin_again else R.string.password_again), password = !pin, numeric = pin,
    )
    Muted(stringResource(R.string.setup_password_hint))
    if (st.fromFile) Muted(stringResource(R.string.setup_password_file_new))
    if (vm.fingerprintOffered) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Body(stringResource(R.string.setup_fingerprint_toggle), Modifier.weight(1f))
            Switch(checked = st.useFingerprint, onCheckedChange = { vm.setUseFingerprint(it) })
        }
        Muted(stringResource(R.string.setup_fingerprint_hint))
    }
    ErrorText(err)
    PinnedBottom { AppButton(stringResource(R.string.setup_password_set), { offMain { vm.submitPassword() } }, Modifier.fillMaxWidth()) }
}

/** The save is under way (a slow lock check for each wallet): no fields and no button, only what is happening and how far it has got. */
@Composable
fun SetupSavingPanel(st: SetupState) {
    if (st.fromFile && st.fileTotal > 1) {
        Body(stringResource(R.string.setup_saving_file, st.fileIndex, st.fileTotal, st.fileName))
        LinearProgressIndicator(
            progress = (st.fileIndex - 1).coerceAtLeast(0).toFloat() / st.fileTotal,
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.primaryContainer,
        )
    } else {
        Body(stringResource(R.string.setup_saving_wallet))
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.primaryContainer,
        )
    }
}

/** A password or PIN stronger than the lock set so far: needed before the words of a level 1 wallet go on this phone. */
@Composable
private fun StrengthenStep(vm: SetupViewModel, st: SetupState) {
    if (st.saving) {
        SetupSavingPanel(st)
        return
    }
    val offMain = rememberOffMain()
    val focus = rememberFieldFocus(true)
    val pin = st.lockKind == LockKind.PIN
    Body(stringResource(R.string.setup_strengthen_body))
    Segmented(
        listOf(stringResource(R.string.lock_kind_pin), stringResource(R.string.lock_kind_password)),
        if (pin) 0 else 1,
    ) { vm.setLockKind(if (it == 0) LockKind.PIN else LockKind.PASSWORD) }
    AppField(st.password, { vm.setPassword(it) }, stringResource(if (pin) R.string.pin else R.string.password), password = !pin, numeric = pin, focus = focus)
    AppField(
        st.passwordConfirm, { vm.setPasswordConfirm(it) },
        stringResource(if (pin) R.string.pin_again else R.string.password_again), password = !pin, numeric = pin,
    )
    Muted(stringResource(R.string.setup_password_hint))
    ErrorText(setupError(st.error, st.waitSeconds))
    PinnedBottom { AppButton(stringResource(R.string.setup_strengthen_set), { offMain { vm.submitStronger() } }, Modifier.fillMaxWidth()) }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RestoreWords(vm: SetupViewModel, st: SetupState) {
    // for level 2 the old-phone warning and the radio instructions end the page; Next works once they have been in view
    var seen by remember(st.level) { mutableStateOf(st.level != ColdLevel.TWO) }
    Body(stringResource(R.string.restore_body))
    Muted(stringResource(R.string.restore_no_move))
    LevelPicker(vm, st, listOf(ColdLevel.ONE, ColdLevel.TWO))
    WordCountPicker(vm, st)
    WordFields(vm, st)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Body(stringResource(R.string.restore_passphrase_toggle))
        Switch(checked = st.usePassphrase, onCheckedChange = { vm.setUsePassphrase(it) })
    }
    if (st.usePassphrase) {
        AppField(st.passphrase, { vm.setPassphrase(it) }, stringResource(R.string.passphrase), password = true, kind = FieldKind.PASSPHRASE, keepWhenHidden = true)
        AppField(st.passphraseConfirm, { vm.setPassphraseConfirm(it) }, stringResource(R.string.restore_passphrase_again), password = true, kind = FieldKind.PASSPHRASE, keepWhenHidden = true)
        if (st.passphraseEdgeSpace) WarningCard(stringResource(R.string.setup_passphrase_edge_space))
    }
    if (st.level == ColdLevel.TWO && vm.oldPhoneWarning) WarningCard(stringResource(R.string.old_phone_warning))
    if (st.level == ColdLevel.TWO) {
        LevelTwoRadios(st, restoring = true)
        SeenMarker(st.level) { seen = true }
    }
    // A recognised origin REPLACES the generic line. Printing "Check every word." above "checking the
    // words again will not help" left the screen contradicting itself.
    val origin = seedOriginHint(st.error, st.originHint)
    // C4: Next is pinned out of this scrolling column, and the error is its last item, below every word
    // row, the 25th-word switch and the radio block. On a 24-field screen the message was off-view, so
    // the tap looked like it did nothing, for every refusal alike. The error is scrolled to when it
    // appears; setWord clears it, so each press re-raises and re-scrolls.
    val errorSpot = remember { BringIntoViewRequester() }
    val errorScope = rememberCoroutineScope()
    LaunchedEffect(st.error, st.originHint) {
        if (st.error != null) errorScope.launch { runCatching { errorSpot.bringIntoView() } }
    }
    Box(Modifier.fillMaxWidth().bringIntoViewRequester(errorSpot)) {
        if (origin == null) ErrorText(setupError(st.error)) else WarningCard(origin)
    }
    PinnedBottom {
        WatchInstead(vm, st)
        if (!seen) Muted(stringResource(R.string.setup_read_first))
        AppButton(stringResource(R.string.next), { vm.submitRestoreWords() }, Modifier.fillMaxWidth(), enabled = seen)
    }
}

@Composable
private fun RestoreSeal(vm: SetupViewModel, st: SetupState) {
    if (st.usePassphrase) {
        PassphraseCheck(st)
    } else {
        Body(stringResource(R.string.restore_seal_body))
        st.seal?.let {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SealView(it, 120.dp)
                Text(it.code, Modifier.copySealCode(it), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
            }
        }
    }
    PinnedBottom {
        AppButton(stringResource(if (st.usePassphrase) R.string.setup_pass_check_ok else R.string.restore_seal_match), { vm.confirmRestoreSeal() }, Modifier.fillMaxWidth())
        QuietButton(stringResource(R.string.restore_seal_nomatch), { vm.back() }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun RestoreScan(vm: SetupViewModel, st: SetupState) {
    LaunchedEffect(st.scanPercent) {
        if (st.scanPercent < 100) withContext(Dispatchers.IO) { vm.runRestoreScan() } else if (st.scanNotice == null && !st.scanHold) vm.finishScan()
    }
    Body(stringResource(if (st.scanSingleSource) R.string.restore_scan_body_any else R.string.restore_scan_body))
    if (st.scanPercent < 100) Muted(stringResource(R.string.restore_scan_wait))
    if (st.scanPercent < 100) Muted(stringResource(R.string.idle_scan_note))
    if (st.scanPercent >= 100 && st.scanSources > 0) {
        if (st.scanHold) Body(stringResource(R.string.restore_scan_done))
        Muted(androidx.compose.ui.platform.LocalContext.current.resources.getQuantityString(R.plurals.restore_sources_asked, st.scanSources, st.scanSources))
    }
    if (st.scanPercent < 100) {
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.primaryContainer,
        )
    }
    LaunchedEffect(st.scanRunning) {
        while (st.scanRunning) {
            withContext(Dispatchers.IO) { vm.refreshScanProgress() }
            kotlinx.coroutines.delay(SCAN_PROGRESS_MS)
        }
    }
    if (st.scanRunning && st.scanProgress.started) Muted(scanProgressText(st.scanProgress))
    var progressNow by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(st.scanRunning) {
        while (st.scanRunning) { kotlinx.coroutines.delay(1_000); progressNow = System.currentTimeMillis() }
    }
    if (st.scanRunning) ScanProgressLine(vm.scanUi(progressNow), progressNow, { vm.cancelRestoreScan() }, {})
    st.scanNotice?.let { n ->
        Muted(noticeText(LedgerStatus(n, null, false)) ?: "")
    }
    if (st.scanHold || st.scanNotice != null) {
        PinnedBottom {
            if (st.scanHold) AppButton(stringResource(R.string.next), { vm.finishScan() }, Modifier.fillMaxWidth())
            if (st.scanNotice != null) {
                AppButton(stringResource(R.string.restore_scan_retry), { vm.retryRestoreScan() }, Modifier.fillMaxWidth())
                QuietButton(stringResource(R.string.restore_scan_continue), { vm.continueAnyway() }, Modifier.fillMaxWidth())
            }
        }
    }
}

/** How often the progress line reads the scan's counters. */
private const val SCAN_PROGRESS_MS = 2_000L

/** "Checked 340 addresses, 4 min": the counts are the scan's own, the time since it started. */
@Composable
fun scanProgressText(p: ScanProgress): String {
    val resources = androidx.compose.ui.platform.LocalContext.current.resources
    val time = ageText(p.elapsedSeconds * 1000L)
    return if (p.split) resources.getQuantityString(R.plurals.restore_scan_progress_split, p.total, p.total, p.receive, p.change, time)
    else resources.getQuantityString(R.plurals.restore_scan_progress, p.total, p.total, time)
}

@Composable
private fun RestoreFile(vm: SetupViewModel, st: SetupState, picker: PickerGuard) {
    val offMain = rememberOffMain()
    // bringing back only the lists writes one sealed file per wallet: it runs off the main thread and shows the working state
    if (st.saving) {
        SetupSavingPanel(st)
        return
    }
    Body(stringResource(R.string.setup_file_body))
    OpenFlow(vm.opener, picker, selectable = true) { open ->
        val room = vm.walletRoom()
        val fits = vm.fileAdditions() <= room
        val listsOnly = vm.listsOnlyRestore
        // the room is said while the ticks are made, before anything is written
        if (!fits) ErrorText(setupError(SetupError.FILE_TOO_MANY, room = room))
        ErrorText(setupError(st.error.takeIf { it != SetupError.FILE_TOO_MANY }))
        if (listsOnly) Muted(stringResource(if (vm.listsOnlyPartly) R.string.setup_file_lists_only_full else R.string.setup_file_lists_only))
        AppButton(stringResource(R.string.setup_file_restore), { offMain { vm.restoreChosen() } }, Modifier.fillMaxWidth(), (open.selected.isNotEmpty() && fits) || listsOnly)
    }
    if (vm.opener.state.phase != OpenPhase.SHOWN) ErrorText(setupError(st.error))
}

/** A wallet from the file with a 25th word: typed twice, then its seal, then the words are shown once and the gate follows. */
@Composable
private fun FilePassphrase(vm: SetupViewModel, st: SetupState) {
    Muted(stringResource(R.string.setup_file_count, st.fileIndex, st.fileTotal, st.fileName))
    val seal = st.seal
    if (seal == null) {
        Body(stringResource(R.string.setup_file_pass_body))
        AppField(st.passphrase, { vm.setPassphrase(it) }, stringResource(R.string.passphrase), password = true, kind = FieldKind.PASSPHRASE, keepWhenHidden = true)
        AppField(st.passphraseConfirm, { vm.setPassphraseConfirm(it) }, stringResource(R.string.restore_passphrase_again), password = true, kind = FieldKind.PASSPHRASE, keepWhenHidden = true)
        if (st.passphraseEdgeSpace) WarningCard(stringResource(R.string.setup_passphrase_edge_space))
        ErrorText(setupError(st.error))
        PinnedBottom { AppButton(stringResource(R.string.setup_file_pass_show), { vm.submitFilePassphrase() }, Modifier.fillMaxWidth()) }
    } else {
        PassphraseCheck(st)
        PinnedBottom {
            AppButton(stringResource(R.string.setup_pass_check_ok), { vm.confirmFilePassphrase() }, Modifier.fillMaxWidth())
            QuietButton(stringResource(R.string.setup_file_seal_retype), { vm.back() }, Modifier.fillMaxWidth())
        }
    }
}

/** A wallet with a 25th word has no seal on paper: say that nothing here confirms the word, and show the first address and its seal. */
@Composable
private fun PassphraseCheck(st: SetupState) {
    Body(stringResource(R.string.setup_pass_check_body))
    val address = st.receiveAddress
    val seal = st.addressSeal
    if (address != null && seal != null) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SealView(seal, 120.dp)
            Text(seal.code, Modifier.copySealCode(seal), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
            Muted(stringResource(R.string.setup_pass_check_address))
            Text(address, Modifier.copyFullAddress(address), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onBackground)
        }
    }
}

@Composable
private fun Watch(vm: SetupViewModel, st: SetupState, onScan: () -> Unit) {
    Body(stringResource(R.string.watch_body))
    AppField(st.xpub, { vm.setXpub(it) }, stringResource(R.string.watch_xpub), mono = true, kind = FieldKind.ADDRESS, wrap = true)
    QuietButton(stringResource(R.string.sweep_scan), onScan)
    ErrorText(setupError(st.error))
    PinnedBottom { AppButton(stringResource(R.string.next), { vm.submitWatch() }, Modifier.fillMaxWidth(), st.xpub.isNotEmpty()) }
}
