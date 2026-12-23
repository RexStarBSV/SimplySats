// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.vm.ChangeLevelViewModel
import io.github.rexstarbsv.simplysats.core.vm.LevelError
import io.github.rexstarbsv.simplysats.core.vm.LevelState
import io.github.rexstarbsv.simplysats.core.vm.LevelStep
import io.github.rexstarbsv.simplysats.core.vm.LevelTarget
import io.github.rexstarbsv.simplysats.core.vm.RESTORE_WORD_COUNTS

@Composable
private fun levelError(e: LevelError?, waitSeconds: Int): String? = when (e) {
    null -> null
    LevelError.WORDS_INCOMPLETE -> stringResource(R.string.error_words_incomplete)
    LevelError.WORD_UNKNOWN -> stringResource(R.string.error_word_unknown)
    LevelError.MISMATCH -> stringResource(R.string.cl_error_mismatch)
    LevelError.PASSPHRASE_EMPTY -> stringResource(R.string.error_passphrase_empty)
    LevelError.NEEDS_NEWER_ANDROID -> stringResource(R.string.cl_error_android)
    LevelError.SECRET_EMPTY, LevelError.WRONG_SECRET -> stringResource(R.string.error_password_wrong)
    LevelError.THROTTLED -> pluralText(R.plurals.error_throttled, waitSeconds)
    LevelError.LOCK_WEAK -> stringResource(R.string.cl_error_lock_weak)
    LevelError.LOCK_MISMATCH -> stringResource(R.string.cl_error_lock_mismatch)
    LevelError.NOT_THIS_LEVEL -> stringResource(R.string.cl_error_not_this_level)
    LevelError.WRONG_XPUB -> stringResource(R.string.cl_error_wrong_xpub)
    LevelError.NOT_PROVEN -> stringResource(R.string.cl_error_not_proven)
    LevelError.DELETION -> stringResource(R.string.cl_error_deletion)
    LevelError.STORAGE -> stringResource(R.string.cl_error_storage)
    LevelError.FAILED -> stringResource(R.string.cl_error_failed)
    LevelError.RADIOS_ON -> stringResource(R.string.cl_error_radios)
    LevelError.COPY_REFUSED -> stringResource(R.string.error_copy_refused)
}

@Composable
private fun TargetCard(title: String, body: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
        Muted(body)
    }
    Divider()
}

@Composable
private fun targetTitle(t: LevelTarget): String = stringResource(
    when (t) {
        LevelTarget.TWO -> R.string.cl_to_two
        LevelTarget.ONE -> R.string.cl_to_one
        LevelTarget.SIGNER_SAME -> R.string.cl_to_same
        LevelTarget.SIGNER_FRESH -> R.string.cl_to_fresh
    },
)

@Composable
private fun targetBody(t: LevelTarget): String = stringResource(
    when (t) {
        LevelTarget.TWO -> R.string.cl_to_two_body
        LevelTarget.ONE -> R.string.cl_to_one_body
        LevelTarget.SIGNER_SAME -> R.string.cl_to_same_body
        LevelTarget.SIGNER_FRESH -> R.string.cl_to_fresh_body
    },
)

/** "Change cold level": the choice, the review, the words or the pairing, then the typed PIN or password. */
@Composable
fun ChangeLevelScreen(vm: ChangeLevelViewModel, onFresh: () -> Unit, onDone: () -> Unit, onBack: () -> Unit) {
    val st = vm.observe()
    val offMain = rememberOffMain()
    val wallet = vm.wallet
    if (st.step == LevelStep.WORDS || st.working) KeepScreenOn()
    ScreenScaffold(stringResource(R.string.cl_title), { if (!vm.back()) onBack() }, scroll = st.step != LevelStep.PAIR, cameraBar = st.step == LevelStep.PAIR && vm.pairing.observe().step == io.github.rexstarbsv.simplysats.core.vm.EnrolStep.SCAN) {
        when (st.step) {
            LevelStep.CHOOSE -> {
                Body(stringResource(R.string.cl_choose_body, wallet.level.number))
                vm.options().forEach { t -> TargetCard(targetTitle(t), targetBody(t)) { vm.choose(t) } }
                ErrorText(levelError(st.error, st.waitSeconds))
            }
            LevelStep.REVIEW -> Review(vm, st, wallet)
            LevelStep.DETAILS -> {
                Body(stringResource(R.string.cl_details_body))
                Segmented(RESTORE_WORD_COUNTS.map { stringResource(R.string.words_n, it) }, RESTORE_WORD_COUNTS.indexOf(st.wordCount).coerceAtLeast(0)) {
                    vm.setWordCount(RESTORE_WORD_COUNTS[it])
                }
                Segmented(listOf(stringResource(R.string.cl_no_25th), stringResource(R.string.cl_yes_25th)), if (st.usesPassphrase) 1 else 0) {
                    vm.setUsesPassphrase(it == 1)
                }
                PinnedBottom { AppButton(stringResource(R.string.cl_continue), { vm.submitDetails() }, Modifier.fillMaxWidth()) }
            }
            LevelStep.WORDS -> Words(vm, st)
            LevelStep.PAIR -> {
                if (vm.pairing.observe().step != io.github.rexstarbsv.simplysats.core.vm.EnrolStep.INVITE) Body(stringResource(R.string.cl_pair_body))
                if (st.error == LevelError.WRONG_XPUB || st.error == LevelError.NOT_PROVEN) ErrorText(levelError(st.error, 0))
                if (vm.pairing.observe().wrongWallet) ErrorText(stringResource(R.string.cl_error_wrong_wallet))
                SignerEnrolScreen(vm.pairing, showLabel = false, inviteNote = stringResource(R.string.cl_pair_short))
            }
            LevelStep.SECRET -> {
                Body(stringResource(R.string.cl_secret_body))
                AppField(st.secret, { vm.setSecret(it) }, stringResource(R.string.pin_or_password), password = true, kind = FieldKind.PASSWORD)
                ErrorText(levelError(st.error, st.waitSeconds))
                PinnedBottom { AppButton(stringResource(R.string.cl_make_change), { offMain { vm.confirm() } }, Modifier.fillMaxWidth(), !st.working) }
            }
            LevelStep.STRENGTHEN -> {
                val pin = st.lockKind == LockKind.PIN
                Body(stringResource(R.string.setup_strengthen_body))
                Segmented(listOf(stringResource(R.string.lock_kind_pin), stringResource(R.string.lock_kind_password)), if (pin) 0 else 1) {
                    vm.setLockKind(if (it == 0) LockKind.PIN else LockKind.PASSWORD)
                }
                AppField(st.newSecret, { vm.setNewSecret(it) }, stringResource(if (pin) R.string.pin else R.string.password), password = !pin, numeric = pin)
                AppField(
                    st.newSecretConfirm, { vm.setNewSecretConfirm(it) },
                    stringResource(if (pin) R.string.pin_again else R.string.password_again), password = !pin, numeric = pin,
                )
                Muted(stringResource(R.string.setup_password_hint))
                ErrorText(levelError(st.error, st.waitSeconds))
                PinnedBottom { AppButton(stringResource(R.string.setup_strengthen_set), { offMain { vm.submitStronger() } }, Modifier.fillMaxWidth()) }
            }
            LevelStep.FRESH -> {
                Body(stringResource(R.string.cl_fresh_body))
                Body(stringResource(R.string.cl_fresh_steps))
                var unavailable by remember { mutableStateOf(false) }
                val level3 = LocalLevel3.current
                PinnedBottom { AppButton(stringResource(R.string.cl_fresh_go), { if (level3) onFresh() else unavailable = true }, Modifier.fillMaxWidth()) }
                if (unavailable) {
                    AlertDialog(
                        onDismissRequest = { unavailable = false },
                        text = { DialogColumn { Text(stringResource(R.string.not_available_here)) } },
                        confirmButton = { QuietButton(stringResource(R.string.close), { unavailable = false }) },
                    )
                }
            }
            LevelStep.DONE -> {
                val done = st.done
                Heading(stringResource(R.string.cl_done_title))
                Body(stringResource(doneText(vm, done)))
                PinnedBottom { AppButton(stringResource(R.string.cl_done_button), onDone, Modifier.fillMaxWidth()) }
            }
        }
    }
}

private fun doneText(vm: ChangeLevelViewModel, done: WalletInfo?): Int = when (done?.level) {
    ColdLevel.ONE -> R.string.cl_done_one
    ColdLevel.THREE -> R.string.cl_done_three
    else -> if (vm.cameFromSigner) R.string.cl_done_two_from_three else R.string.cl_done_two
}

@Composable
private fun Review(vm: ChangeLevelViewModel, st: LevelState, wallet: WalletInfo) {
    val target = st.target ?: return
    val fromThree = wallet.level == ColdLevel.THREE
    val colder = target == LevelTarget.TWO && !fromThree
    val lines = when (target) {
        LevelTarget.TWO -> if (fromThree) R.string.cl_review_32 else R.string.cl_review_12
        LevelTarget.ONE -> if (fromThree) R.string.cl_review_31 else R.string.cl_review_21
        LevelTarget.SIGNER_SAME -> R.string.cl_review_same
        LevelTarget.SIGNER_FRESH -> R.string.cl_review_fresh
    }
    Heading(targetTitle(target))
    Body(stringResource(lines))
    Muted(stringResource(R.string.cl_no_coin_moves))
    if (fromThree && wallet.signer && target == LevelTarget.TWO) Muted(stringResource(R.string.cl_signer_holds_words))
    val freshOffered = LevelTarget.SIGNER_FRESH in vm.options()
    PinnedBottom {
        if (target == LevelTarget.ONE) WarningCard(stringResource(R.string.cl_warm_warning))
        if (target == LevelTarget.SIGNER_SAME) {
            WarningCard(stringResource(if (wallet.level == ColdLevel.ONE) R.string.cl_same_warning_one else R.string.cl_same_warning_two))
            if (freshOffered) QuietButton(stringResource(R.string.cl_use_fresh), { vm.useFreshWords() }, Modifier.fillMaxWidth())
        }
        if (colder) {
            WarningCard(stringResource(R.string.cl_not_fully_cold))
            if (freshOffered) QuietButton(stringResource(R.string.cl_use_fresh), { vm.useFreshWords() }, Modifier.fillMaxWidth())
        }
        AppButton(stringResource(R.string.cl_continue), { vm.confirmReview() }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun Words(vm: ChangeLevelViewModel, st: LevelState) {
    RadioTicker { vm.radioTick() }
    if (st.radiosOn.isNotEmpty()) {
        RadioCover(st.radiosOn)
        return
    }
    Body(stringResource(R.string.cl_words_body))
    if (vm.wallet.level != ColdLevel.ONE) {
        Muted(stringResource(R.string.cl_words_shape))
        Segmented(RESTORE_WORD_COUNTS.map { stringResource(R.string.words_n, it) }, RESTORE_WORD_COUNTS.indexOf(st.wordCount).coerceAtLeast(0)) {
            vm.setWordCount(RESTORE_WORD_COUNTS[it])
        }
        Segmented(listOf(stringResource(R.string.cl_no_25th), stringResource(R.string.cl_yes_25th)), if (st.usesPassphrase) 1 else 0) {
            vm.setUsesPassphrase(it == 1)
        }
    }
    st.typed.forEachIndexed { i, word ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${i + 1}.", Modifier.padding(end = 4.dp), color = MaterialTheme.colorScheme.onBackground)
            AppField(word, { vm.setWord(i, it) }, stringResource(R.string.word_n, i + 1), modifier = Modifier.weight(1f), mono = true, kind = FieldKind.WORD, keepWhenHidden = true)
        }
        WordSuggestions(vm.suggestions(i)) { vm.setWord(i, it) }
    }
    if (st.usesPassphrase) AppField(st.typedPassphrase, { vm.setTypedPassphrase(it) }, stringResource(R.string.passphrase), password = true, kind = FieldKind.PASSPHRASE, keepWhenHidden = true)
    ErrorText(levelError(st.error, st.waitSeconds))
    PinnedBottom { AppButton(stringResource(R.string.setup_gate_check), { vm.submitWords() }, Modifier.fillMaxWidth()) }
}
