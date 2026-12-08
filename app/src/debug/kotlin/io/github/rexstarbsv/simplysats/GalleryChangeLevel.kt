// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.vm.ChangeLevelViewModel
import io.github.rexstarbsv.simplysats.core.vm.LevelError
import io.github.rexstarbsv.simplysats.core.vm.LevelStep
import io.github.rexstarbsv.simplysats.core.vm.LevelTarget

/** Debug only: every screen and state of "Change cold level". The first wallet is level 1, "two-" states use the level 2 wallet, "three-" states the level 3 one. */
object GalleryChangeLevel {
    val states = listOf(
        null, "release", "review-two", "review-same", "review-fresh", "words", "words-wrong", "secret", "secret-wrong",
        "secret-throttled", "deletion-failed", "pair", "pair-wrong-wallet", "fresh", "done-two",
        "two-choose", "two-review", "two-words", "two-android", "two-secret", "two-strengthen", "two-strengthen-weak", "two-done",
        "three-choose", "three-review-two", "three-review-one", "three-details", "three-done",
        "watch-choose", "watch-review", "watch-details", "watch-done",
    )

    fun drive(vm: ChangeLevelViewModel, s: Services, state: String?) {
        val typed = List(if (state?.startsWith("two") == true) 12 else 24) { "abandon" }
        fun go(t: LevelTarget, review: Boolean = false) { vm.choose(t); if (!review) vm.confirmReview() }
        fun show(step: LevelStep, error: LevelError? = null, level: ColdLevel? = null) = vm.preview(
            vm.state.copy(
                step = step, error = error, typed = if (step == LevelStep.WORDS) typed else vm.state.typed, waitSeconds = 30,
                done = level?.let { s.wallets.current()!!.copy(level = it) },
            ),
        )
        Level3.enabled = state != "release"
        when (state) {
            "release" -> {}
            "review-two" -> go(LevelTarget.TWO, review = true)
            "review-same" -> go(LevelTarget.SIGNER_SAME, review = true)
            "review-fresh" -> go(LevelTarget.SIGNER_FRESH, review = true)
            "words" -> go(LevelTarget.TWO)
            "words-wrong" -> { go(LevelTarget.TWO); show(LevelStep.WORDS, LevelError.MISMATCH) }
            "secret" -> { go(LevelTarget.TWO); show(LevelStep.SECRET) }
            "secret-wrong" -> { go(LevelTarget.TWO); show(LevelStep.SECRET, LevelError.WRONG_SECRET) }
            "secret-throttled" -> { go(LevelTarget.TWO); show(LevelStep.SECRET, LevelError.THROTTLED) }
            "deletion-failed" -> { go(LevelTarget.TWO); show(LevelStep.SECRET, LevelError.DELETION) }
            "pair" -> go(LevelTarget.SIGNER_SAME)
            "pair-wrong-wallet" -> { go(LevelTarget.SIGNER_SAME); show(LevelStep.PAIR, LevelError.WRONG_XPUB) }
            "fresh" -> go(LevelTarget.SIGNER_FRESH)
            "done-two" -> { go(LevelTarget.TWO); show(LevelStep.DONE, level = ColdLevel.TWO) }
            "two-review" -> go(LevelTarget.ONE, review = true)
            "two-words" -> go(LevelTarget.ONE)
            "two-android" -> vm.preview(vm.state.copy(target = LevelTarget.ONE, error = LevelError.NEEDS_NEWER_ANDROID))
            "two-secret" -> { go(LevelTarget.ONE); show(LevelStep.SECRET) }
            "two-strengthen" -> { go(LevelTarget.ONE); show(LevelStep.STRENGTHEN) }
            "two-strengthen-weak" -> { go(LevelTarget.ONE); show(LevelStep.STRENGTHEN, LevelError.LOCK_WEAK) }
            "two-done" -> { go(LevelTarget.ONE); show(LevelStep.DONE, level = ColdLevel.ONE) }
            "three-review-two" -> go(LevelTarget.TWO, review = true)
            "three-review-one" -> go(LevelTarget.ONE, review = true)
            "three-details" -> go(LevelTarget.TWO)
            "three-done" -> { go(LevelTarget.TWO); show(LevelStep.DONE, level = ColdLevel.TWO) }
            "watch-review" -> go(LevelTarget.TWO, review = true)
            "watch-details" -> go(LevelTarget.TWO)
            "watch-done" -> { go(LevelTarget.TWO); show(LevelStep.DONE, level = ColdLevel.TWO) }
        }
    }
}
