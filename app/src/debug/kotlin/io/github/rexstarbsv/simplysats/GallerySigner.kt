// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.PairPart
import io.github.rexstarbsv.simplysats.core.signer.SignerInvite
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.vm.EnrolState
import io.github.rexstarbsv.simplysats.core.vm.EnrolStep
import io.github.rexstarbsv.simplysats.ui.AppField
import io.github.rexstarbsv.simplysats.ui.EnrolBody
import io.github.rexstarbsv.simplysats.ui.LocalFieldsStartShown
import io.github.rexstarbsv.simplysats.ui.ScanPermissionBody
import io.github.rexstarbsv.simplysats.ui.ScreenScaffold

/** Debug only: the pairing steps drawn from states made by hand, so each can be looked at without a camera or a signer. */
object GallerySigner {
    val states = listOf(
        null, "label", "scan", "scan-progress", "scan-bad-export", "scan-bad-keycheck", "scan-not-code", "scan-mixed",
        "compare", "compare-ready", "save-failed", "failed-seed", "failed-signature",
    )

    private val DEVICE = "02" + "5a".repeat(32)
    private val invite = SignerInvite("02" + "a6".repeat(32), "std-0123abcd", "My wallet", "My wallet")

    @Composable
    fun Enrol(state: String?, seals: SealProvider) {
        val account = Keygen.account("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about")
        val challenge = SignerWire.challengeText("My wallet", "0123456789abcdef0123456789abcdef", 1_794_564_000, 1_794_564_900)
        val inviteFrames = AnimatedQr.frames(SignerWire.inviteText(invite, challenge).toByteArray())
        val seal = seals.signer(DEVICE)
        val wallet = seals.wallet(account.pubKey)
        val base = EnrolState(step = EnrolStep.INVITE, label = "My wallet", frames = inviteFrames)
        val scanning = base.copy(step = EnrolStep.SCAN, frames = emptyList())
        val comparing = base.copy(step = EnrolStep.COMPARE, frames = emptyList(), deviceName = "Phone", deviceSeal = seal, walletSeal = wallet)
        val st = when (state) {
            "label" -> base.copy(label = "Savings")
            "scan" -> scanning
            "scan-progress" -> scanning.copy(scanHave = 2, scanTotal = 5)
            "scan-bad-export" -> scanning.copy(problem = SignerProblem.EXPORT_SIGNATURE, part = PairPart.EXPORT)
            "scan-bad-keycheck" -> scanning.copy(problem = SignerProblem.BAD_MEMBERS, part = PairPart.KEY_CHECK)
            "scan-not-code" -> scanning.copy(problem = SignerProblem.WRONG_TYPE, part = PairPart.MESSAGE)
            "scan-mixed" -> scanning.copy(frameProblem = AnimatedQr.Problem.MIXED)
            "compare" -> comparing
            "compare-ready" -> comparing.copy(deviceSealMatches = true, walletSealMatches = true)
            "save-failed" -> comparing.copy(deviceSealMatches = true, walletSealMatches = true, saveFailed = true)
            "failed-seed" -> base.copy(step = EnrolStep.FAILED, frames = emptyList(), problem = SignerProblem.KEYCHECK_KEY, part = PairPart.KEY_CHECK)
            "failed-signature" -> base.copy(step = EnrolStep.FAILED, frames = emptyList(), problem = SignerProblem.KEYCHECK_SIGNATURE, part = PairPart.KEY_CHECK)
            else -> base
        }
        ScreenScaffold("Offline signer", null) {
            EnrolBody(
                st, {}, {}, {}, { _, _ -> }, {}, {},
                scan = { ScanPermissionBody(onAllow = {}, onCancel = {}) },
            )
        }
    }

    val fieldStates = listOf("hidden", "shown")

    /** Every kind of field that has the show/hide toggle, hidden as it starts or shown after a tap. */
    @Composable
    fun Fields(state: String?) {
        CompositionLocalProvider(LocalFieldsStartShown provides (state == "shown")) {
            ScreenScaffold("Fields with a toggle", null) {
                AppField("482915", {}, "PIN", numeric = true)
                AppField("a long password", {}, "Password", password = true)
                AppField("river", {}, "25th word", password = true)
                AppField("abandon", {}, "Word 1 of 12 (Spend from paper)", mono = true, kind = FieldKind.WORD, hideable = true)
            }
        }
    }
}
