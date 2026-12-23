// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import androidx.compose.runtime.Composable
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.vm.BranchResult
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportState
import io.github.rexstarbsv.simplysats.core.vm.LeftCoin
import io.github.rexstarbsv.simplysats.core.vm.LeftWhy
import io.github.rexstarbsv.simplysats.core.sweep.SweepBuilder
import io.github.rexstarbsv.simplysats.core.vm.SweepChoice
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import io.github.rexstarbsv.simplysats.core.vm.SweepLine
import io.github.rexstarbsv.simplysats.core.vm.SweepReview
import io.github.rexstarbsv.simplysats.core.vm.Unsent
import io.github.rexstarbsv.simplysats.core.vm.UnsentWhy
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import io.github.rexstarbsv.simplysats.core.vm.SweepState
import io.github.rexstarbsv.simplysats.ui.ImportActions
import io.github.rexstarbsv.simplysats.ui.ImportBody
import io.github.rexstarbsv.simplysats.ui.PassphraseDialog
import io.github.rexstarbsv.simplysats.ui.ScanPermissionBody
import io.github.rexstarbsv.simplysats.ui.ScreenScaffold
import io.github.rexstarbsv.simplysats.ui.SweepActions
import io.github.rexstarbsv.simplysats.ui.SweepBody

/** Debug only: the sweep and import screens drawn from states made by hand, so every state can be looked at without a network. */
object GallerySweep {
    private const val RECEIVE = "14PXoKd325b13Q8hH9MQqHhCEjtV9xjtHR"
    private const val PAPER = "1LqBGSKuX5yYUonjxT5qGfpUsXKYYWeabA"
    private const val PAPER_UNCOMPRESSED = "1EHNa6Q4Jz2uvNExL497mE43ikXhwF6kZm"
    private const val SECOND = "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2"
    private const val TXID = "4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b"

    val sweepStates = listOf(
        null, "passphrase", "wrong-passphrase", "damaged", "network", "decrypting", "looking", "no-coins", "only-reported",
        "too-small", "review", "review-apart", "unsent", "review-two", "review-warning", "sending", "unseen", "rejected", "done", "scan-permission",
    )
    val importStates = listOf(
        null, "error-words", "error-count", "error-checksum", "error-path", "error-both", "read", "read-prefixes", "read-trimmed",
        "read-key", "read-key-depth", "read-path-m", "scanning", "found", "found-trimmed", "nothing", "left", "incomplete",
        "too-small", "sending", "unseen", "done",
    )

    private val noSweep = SweepActions({}, {}, {}, {}, {}, {}, {}, false)
    private val yesSweep = SweepActions({}, {}, {}, {}, {}, {}, {}, true)
    private fun importActions(scan: Boolean, sweep: Boolean) =
        ImportActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, scan, sweep)

    private val left = listOf(LeftCoin(12_000, LeftWhy.UNCONFIRMED), LeftCoin(5_000, LeftWhy.UNPROVEN), LeftCoin(1, LeftWhy.ONE_SAT))

    private fun review(seals: SealProvider, two: Boolean = false, fee: Long = 110) = SweepState(
        key = "KwDiBf89QgGbjEhKnhXJuH7LrciVrZi3qYjgd9M7rFU73sVHnoWn", phase = SweepPhase.REVIEW,
        paperAddresses = if (two) listOf(PAPER_UNCOMPRESSED, PAPER) else listOf(PAPER),
        sourcesAsked = 3, sourcesAnswered = 3, provenSats = 250_000, feeSats = fee, outputSats = 250_000 - fee, inputCount = 2,
        left = left, receiveAddress = RECEIVE, receiveSeal = seals.address(RECEIVE),
    )

    /** The review with the Keep apart choice: two old addresses, one transaction each, the fee of both choices and a fresh address for each. */
    private fun reviewApart(seals: SealProvider): SweepState {
        val lines = listOf(
            SweepLine(150_000, 110, 149_890, 1, RECEIVE, seals.address(RECEIVE)),
            SweepLine(100_000, 110, 99_890, 1, SECOND, seals.address(SECOND)),
        )
        val rv = SweepReview(
            SweepBuilder.Mode.KEEP_APART, lines,
            listOf(
                SweepChoice(SweepBuilder.Mode.KEEP_APART, true, 2, 220, 249_780),
                SweepChoice(SweepBuilder.Mode.ONE_PAYMENT, true, 1, 150, 249_850),
            ),
            emptyList(), 2,
        )
        return review(seals).copy(sweptSats = 250_000, feeSats = rv.totalFeeSats, outputSats = rv.totalOutSats, inputCount = 2, left = emptyList(), review = rv)
    }

    /** A batch of five of which one went out: one refused, one answer lost (Send again helps), two blocked behind them. */
    private fun unsent(seals: SealProvider): SweepState = reviewApart(seals).copy(
        phase = SweepPhase.UNSEEN, txid = TXID, txids = listOf(TXID),
        unsent = listOf(
            Unsent(2, 5, UnsentWhy.REFUSED), Unsent(3, 5, UnsentWhy.ANSWER_LOST),
            Unsent(4, 5, UnsentWhy.BLOCKED), Unsent(5, 5, UnsentWhy.BLOCKED),
        ),
    )

    @Composable
    fun Sweep(state: String?, seals: SealProvider) {
        val key = "KwDiBf89QgGbjEhKnhXJuH7LrciVrZi3qYjgd9M7rFU73sVHnoWn"
        val st = when (state) {
            null -> SweepState()
            "passphrase" -> SweepState(key = "6P" + "f".repeat(56), phase = SweepPhase.PASSPHRASE)
            "wrong-passphrase" -> SweepState(key = "6P" + "f".repeat(56), phase = SweepPhase.PASSPHRASE, error = SweepError.WRONG_PASSPHRASE)
            "damaged" -> SweepState(key = "6P" + "f".repeat(56), error = SweepError.DAMAGED)
            "network" -> SweepState(key = "92Pg46rUhgTT7romnV7iGW6W1gbGdeezqdbJCzShkCsYNzyyNcc", error = SweepError.OTHER_NETWORK)
            "decrypting" -> SweepState(key = "6P" + "f".repeat(56), phase = SweepPhase.DECRYPTING)
            "looking" -> SweepState(key = key, phase = SweepPhase.LOOKING, paperAddresses = listOf(PAPER))
            "no-coins" -> SweepState(key = key, error = SweepError.NOTHING_FOUND, sourcesAsked = 3, sourcesAnswered = 2)
            "only-reported" -> SweepState(key = key, error = SweepError.ONLY_REPORTED, sourcesAsked = 3, sourcesAnswered = 3, left = left)
            "too-small" -> SweepState(key = key, error = SweepError.TOO_SMALL, provenSats = 60, feeSats = 110)
            "review" -> review(seals)
            "review-apart" -> reviewApart(seals)
            "unsent" -> unsent(seals)
            "review-two" -> review(seals, two = true)
            "review-warning" -> review(seals, fee = 40_000).copy(feeWarningPercent = 16)
            "sending" -> review(seals).copy(phase = SweepPhase.SENDING)
            "unseen" -> review(seals).copy(phase = SweepPhase.UNSEEN, txid = TXID)
            "rejected" -> review(seals).copy(error = SweepError.REJECTED)
            "done" -> review(seals).copy(phase = SweepPhase.DONE, txid = TXID, key = "")
            else -> SweepState()
        }
        ScreenScaffold("Sweep", {}) {
            if (state == "scan-permission") ScanPermissionBody({}, {}) else SweepBody(st, AmountUnit.BSV, if (st.phase == SweepPhase.REVIEW) yesSweep else noSweep)
        }
        if (st.phase == SweepPhase.PASSPHRASE) PassphraseDialog(noSweep, st.passphrase, st.error == SweepError.WRONG_PASSPHRASE) {}
    }

    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun result(path: ImportKeys.PathKind, standard: Boolean, found: Long, leftSats: Long, trimmed: Boolean = false, read: Boolean = true) =
        BranchResult(path, standard, trimmed, found, leftSats, if (leftSats > 0) 1 else 0, read)

    private fun readState(seals: SealProvider) = ImportState(
        box = words, phase = ImportPhase.CONFIRM, readAs = words, path = ImportKeys.DEFAULT_PATH,
    )

    private fun found(seals: SealProvider) = ImportState(
        box = words, phase = ImportPhase.RESULT, readAs = words, path = ImportKeys.DEFAULT_PATH, hasPassphrase = true,
        branches = listOf(
            result(ImportKeys.PathKind.DEFAULT, true, 0, 0), result(ImportKeys.PathKind.DEFAULT, false, 400_000, 1_000),
            result(ImportKeys.PathKind.HANDLE, true, 0, 0),
        ),
        provenSats = 400_000, feeSats = 150, outputSats = 399_850, inputCount = 2, receiveAddress = RECEIVE, receiveSeal = seals.address(RECEIVE),
    )

    @Composable
    fun Import(state: String?, seals: SealProvider) {
        val st = when (state) {
            null -> ImportState()
            "error-words" -> ImportState(box = "glimpse basket zzzz", refused = ImportKeys.Why.UNKNOWN_WORD)
            "error-count" -> ImportState(box = "glimpse basket south", refused = ImportKeys.Why.WORD_COUNT)
            "error-checksum" -> ImportState(box = words, refused = ImportKeys.Why.CHECKSUM)
            "error-path" -> ImportState(box = words, pathField = "m/44h/145h/0h", refused = ImportKeys.Why.BAD_PATH)
            "error-both" -> ImportState(box = "$words:m/44'/145'/0':", pathField = "m/0'", refused = ImportKeys.Why.TWICE)
            "read" -> readState(seals)
            "read-prefixes" -> readState(seals).copy(completed = true)
            "read-trimmed" -> readState(seals).copy(hasPassphrase = true, alsoTrimmed = true)
            "read-key" -> ImportState(box = "xprv", phase = ImportPhase.CONFIRM, isKey = true)
            "read-key-depth" -> ImportState(box = "xprv", phase = ImportPhase.CONFIRM, isKey = true, depthWarning = true)
            "read-path-m" -> readState(seals).copy(path = "m", pathMWarning = true)
            "scanning" -> readState(seals).copy(phase = ImportPhase.SCANNING)
            "found" -> found(seals)
            "found-trimmed" -> found(seals).copy(alsoTrimmed = true, branches = found(seals).branches + result(ImportKeys.PathKind.DEFAULT, true, 0, 0, trimmed = true))
            "nothing" -> found(seals).copy(branches = listOf(result(ImportKeys.PathKind.DEFAULT, true, 0, 0), result(ImportKeys.PathKind.DEFAULT, false, 0, 0)), provenSats = 0, outputSats = 0)
            "left" -> found(seals).copy(branches = found(seals).branches + result(ImportKeys.PathKind.CUSTOM, true, 0, 30_000))
            "incomplete" -> found(seals).copy(incomplete = true, branches = found(seals).branches + result(ImportKeys.PathKind.CUSTOM, true, 0, 0, read = false))
            "too-small" -> found(seals).copy(error = SweepError.TOO_SMALL, provenSats = 60, feeSats = 110, outputSats = 0)
            "sending" -> found(seals).copy(phase = ImportPhase.SENDING)
            "unseen" -> found(seals).copy(phase = ImportPhase.UNSEEN, txid = TXID)
            "done" -> found(seals).copy(phase = ImportPhase.DONE, txid = TXID)
            else -> ImportState()
        }
        ScreenScaffold("Import from another wallet", {}) {
            ImportBody(st, AmountUnit.BSV, importActions(scan = true, sweep = st.phase == ImportPhase.RESULT))
        }
    }
}
