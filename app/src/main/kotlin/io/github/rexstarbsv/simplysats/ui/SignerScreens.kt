// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.github.rexstarbsv.simplysats.core.print.QrFalseFinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.PairPart
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem
import io.github.rexstarbsv.simplysats.core.vm.EnrolState
import io.github.rexstarbsv.simplysats.core.vm.EnrolStep
import io.github.rexstarbsv.simplysats.core.vm.SignerEnrolViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Why a message of the signer was refused, in words. Never shows anything that was scanned. */
@Composable
fun signerProblemText(p: SignerProblem?): String = when (p) {
    null -> ""
    SignerProblem.NOT_JSON -> stringResource(R.string.signer_problem_not_json)
    SignerProblem.WRONG_VERSION -> stringResource(R.string.signer_problem_version)
    SignerProblem.WRONG_TYPE -> stringResource(R.string.signer_problem_type)
    SignerProblem.BAD_MEMBERS -> stringResource(R.string.signer_problem_members)
    SignerProblem.BAD_VALUE -> stringResource(R.string.signer_problem_value)
    SignerProblem.TOO_BIG -> stringResource(R.string.signer_problem_big)
    SignerProblem.WRONG_MODE -> stringResource(R.string.signer_problem_mode)
    SignerProblem.EXPORT_SIGNATURE -> stringResource(R.string.signer_problem_export_signature)
    SignerProblem.XPUB_NOT_ACCOUNT -> stringResource(R.string.signer_problem_xpub_account)
    SignerProblem.XPUB_KEY_MISMATCH -> stringResource(R.string.signer_problem_xpub_mismatch)
    SignerProblem.WRONG_INSTANCE -> stringResource(R.string.signer_problem_instance)
    SignerProblem.WRONG_ACCOUNT_REF -> stringResource(R.string.signer_problem_account_ref)
    SignerProblem.KEYCHECK_CHALLENGE -> stringResource(R.string.signer_problem_challenge)
    SignerProblem.KEYCHECK_KEY -> stringResource(R.string.signer_problem_key)
    SignerProblem.KEYCHECK_SIGNATURE -> stringResource(R.string.signer_problem_keycheck_signature)
    SignerProblem.WRONG_PROFILE -> stringResource(R.string.signer_problem_profile)
    SignerProblem.WRONG_SIGNER -> stringResource(R.string.signer_problem_signer)
    SignerProblem.SIGNATURE_COUNT -> stringResource(R.string.signer_problem_count)
    SignerProblem.SIGNATURE_INPUT -> stringResource(R.string.signer_problem_input)
    SignerProblem.SIGNATURE_KEY -> stringResource(R.string.signer_problem_signature_key)
    SignerProblem.SIGNATURE_INVALID -> stringResource(R.string.signer_problem_signature)
}

@Composable
fun frameProblemText(p: AnimatedQr.Problem?): String = when (p) {
    null -> ""
    AnimatedQr.Problem.MIXED -> stringResource(R.string.enrol_frame_mixed)
    AnimatedQr.Problem.CONFLICT -> stringResource(R.string.enrol_frame_conflict)
    AnimatedQr.Problem.BAD_HASH -> stringResource(R.string.enrol_frame_hash)
    AnimatedQr.Problem.BAD_FRAME, AnimatedQr.Problem.NOT_A_FRAME -> stringResource(R.string.enrol_frame_bad)
}

/** The progress of a code made of several frames: a bar and "read 3 of 8 frames". */
@Composable
fun FrameProgress(have: Int, total: Int) {
    if (total <= 0) {
        Muted(stringResource(R.string.enrol_scan_waiting))
        return
    }
    LinearProgressIndicator(progress = { have.toFloat() / total }, modifier = Modifier.fillMaxWidth())
    Muted(stringResource(R.string.enrol_scan_progress, have, total))
}

/** An animated QR: the current frame, as large as the room allows (never under 40 percent of the width), and "frame 3 of 8". */
@Composable
fun FrameLoop(frames: List<String>, frame: Int) {
    // Every frame is checked for a scanner-blind layout once, off the main thread, before it comes round.
    LaunchedEffect(frames) { withContext(Dispatchers.Default) { QrFalseFinder.warm(frames) { isActive } } }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (frames.isNotEmpty()) FitQr(frames[frame.coerceIn(0, frames.size - 1)], below = FRAME_COUNTER_DP.dp)
        Text(stringResource(R.string.request_frame, frame + 1, frames.size), color = MaterialTheme.colorScheme.onBackground)
        BatterySaverHint()
    }
}

/** The room a frame counter takes under a code: its line and the gap above it. */
private const val FRAME_COUNTER_DP = 32

/** The enrolment of an offline signer: the live screen, with the animated loop running and the camera for the scan. */
@Composable
fun SignerEnrolScreen(vm: SignerEnrolViewModel, showLabel: Boolean = true, inviteNote: String? = null) {
    val st = vm.observe()
    if (st.copyRefused) {
        ErrorText(stringResource(R.string.error_copy_refused))
        return
    }
    val offMain = rememberOffMain()
    val looping = st.step == EnrolStep.INVITE
    LaunchedEffect(st.step, st.frames.size) {
        while (looping && st.frames.size > 1) {
            delay(AnimatedQr.FRAME_DISPLAY_MS)
            vm.tickFrame()
        }
    }
    EnrolBody(
        st,
        onLabel = { vm.setLabel(it) },
        onInviteShown = { vm.inviteShown() },
        onBackToInvite = { vm.showInviteAgain() },
        onSeals = { d, w -> vm.setSealsMatch(d, w) },
        onConfirmSeals = { vm.confirmSeals() },
        onRestart = { vm.begin(st.label.ifEmpty { "Level 3 wallet" }) },
        scan = { QrFrameScanner { text -> offMain { vm.scanned(text) } } },
        pinScan = true,
        showLabel = showLabel,
        inviteNote = inviteNote,
    )
}

/** What a step of the pairing says: its place in the three, the one line naming the button on the other device, a picture. */
@Composable
private fun StepHeader(step: Int, title: Int, instruction: Int, picture: PairingPicture?) {
    Muted(stringResource(R.string.pair_step_of, step, STEPS))
    Heading(stringResource(title))
    if (picture != null) PairingDrawing(picture)
    Body(stringResource(instruction))
}

private const val STEPS = 3

@Composable
private fun StepHelp(vararg lines: Int) {
    for (l in lines) Muted(stringResource(l))
}

/** The pairing steps over a state, so each can be drawn without a camera. */
@Composable
fun EnrolBody(
    st: EnrolState,
    onLabel: (String) -> Unit,
    onInviteShown: () -> Unit,
    onBackToInvite: () -> Unit,
    onSeals: (Boolean, Boolean) -> Unit,
    onConfirmSeals: () -> Unit,
    onRestart: () -> Unit,
    scan: @Composable () -> Unit,
    /** Real screens pass true (the host does not scroll then, see [ScanLayout]); the gallery draws inside a scrolling host. */
    pinScan: Boolean = false,
    /** The wallet name box under the invite; off where the wallet already has its name (Change cold level). */
    showLabel: Boolean = true,
    /** One short line under the invite code, for a caller that has something the person must do first. */
    inviteNote: String? = null,
) {
    when (st.step) {
        EnrolStep.INVITE -> {
            // the code first, then the frame count, the name and the button: one screen, nothing above the code
            FrameLoop(st.frames, st.frame)
            if (inviteNote != null) Muted(inviteNote)
            if (showLabel) {
                AppField(st.label, onLabel, stringResource(R.string.enrol_label))
                Muted(stringResource(R.string.enrol_label_hint))
            }
            PinnedBottom { AppButton(stringResource(R.string.enrol_invite_next), onInviteShown, Modifier.fillMaxWidth()) }
        }
        EnrolStep.SCAN -> {
            val top: @Composable ColumnScope.() -> Unit = {
                StepHeader(2, R.string.pair_2_title, R.string.pair_2_instruction, null)
                FrameProgress(st.scanHave, st.scanTotal)
                ErrorText(problemLine(st))
                StepHelp(R.string.pair_help_glare, R.string.pair_help_distance, R.string.pair_help_sides, R.string.pair_help_any_order)
            }
            val bottom: @Composable ColumnScope.() -> Unit = { QuietButton(stringResource(R.string.enrol_back_to_invite), onBackToInvite) }
            if (pinScan) ScanLayout(top, { scan() }, bottom) else ScanInline(top, { scan() }, bottom)
        }
        EnrolStep.COMPARE -> {
            StepHeader(3, R.string.pair_3_title, R.string.pair_3_instruction, PairingPicture.COMPARE)
            if (st.deviceName.isNotEmpty()) Muted(stringResource(R.string.enrol_device_name, st.deviceName))
            InfoCard {
                Heading(stringResource(R.string.enrol_device_seal))
                st.deviceSeal?.let { SealLine(it, 72.dp) }
            }
            InfoCard {
                Heading(stringResource(R.string.enrol_wallet_seal))
                st.walletSeal?.let { SealLine(it, 72.dp) }
            }
            CheckLine(st.deviceSealMatches, stringResource(R.string.enrol_device_match)) { onSeals(it, st.walletSealMatches) }
            CheckLine(st.walletSealMatches, stringResource(R.string.enrol_wallet_match)) { onSeals(st.deviceSealMatches, it) }
            if (st.saveFailed) ErrorText(stringResource(R.string.enrol_save_failed))
            PinnedBottom {
                AppButton(stringResource(R.string.enrol_seals_next), onConfirmSeals, Modifier.fillMaxWidth(), st.deviceSealMatches && st.walletSealMatches)
            }
        }
        EnrolStep.FAILED -> {
            Muted(stringResource(R.string.pair_step_of, 3, STEPS))
            Heading(stringResource(R.string.enrol_failed_title))
            WarningCard(stringResource(R.string.enrol_failed_seed))
            Muted(signerProblemText(st.problem))
            PinnedBottom { AppButton(stringResource(R.string.enrol_restart), onRestart, Modifier.fillMaxWidth()) }
        }
    }
}

/** The line under a scan that did not work: which part of the signer's code failed, and why; or why a frame was refused. */
@Composable
private fun problemLine(st: EnrolState): String? {
    val p = st.problem ?: return st.frameProblem?.let { frameProblemText(it) }
    val part = when (st.part) {
        PairPart.EXPORT -> R.string.pair_part_export
        PairPart.KEY_CHECK -> R.string.pair_part_keycheck
        else -> R.string.pair_part_message
    }
    return stringResource(part) + " " + signerProblemText(p)
}

@Composable
private fun CheckLine(checked: Boolean, text: String, onChange: (Boolean) -> Unit) {
    TickRow(checked, onChange, text, style = MaterialTheme.typography.bodyLarge)
}
