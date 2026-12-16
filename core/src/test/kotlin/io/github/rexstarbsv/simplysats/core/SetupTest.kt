// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vm.Discard
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupTest {
    private fun toWords(env: TestEnv, s: SetupViewModel): List<String> {
        s.chooseNew(); s.setWordCount(12); s.nextFromOptions()
        return emptyList()
    }

    @Test
    fun newWalletFlowWithTwelveWords() {
        val env = TestEnv()
        val s = env.setup
        toWords(env, s)
        assertEquals(SetupStep.PASSPHRASE, s.state.step)
        s.nextFromPassphrase()
        assertEquals(12, s.state.shownWords.size)
        assertEquals("m/44'/0'/0'", s.state.pathLine)
        assertNotNull(s.state.seal)
        s.nextFromWords()
        assertEquals(SetupStep.GATE, s.state.step)
        assertEquals(12, s.state.typed.size)
    }

    @Test
    fun gateRejectsEmptyUnknownAndWrong() {
        val env = TestEnv()
        val s = env.setup
        toWords(env, s); s.nextFromPassphrase(); s.nextFromWords()
        s.submitGate()
        assertEquals(SetupError.WORDS_INCOMPLETE, s.state.error)
        val words = env.backend.words(s.state.walletId!!)!!
        words.indices.forEach { s.setWord(it, words[it]) }
        s.setWord(0, "notaword")
        s.submitGate()
        assertEquals(SetupError.WORD_UNKNOWN, s.state.error)
        s.setWord(0, words[1])
        s.submitGate()
        assertEquals(SetupError.MISMATCH, s.state.error)
        assertEquals(SetupStep.GATE, s.state.step)
    }

    @Test
    fun wordsAreTypedInOrder() {
        val env = TestEnv()
        val s = env.setup
        toWords(env, s); s.nextFromPassphrase(); s.nextFromWords()
        val words = env.backend.words(s.state.walletId!!)!!
        words.reversed().forEachIndexed { i, w -> s.setWord(i, w) }
        s.submitGate()
        assertEquals(SetupError.MISMATCH, s.state.error)
    }

    @Test
    fun passphraseMustBeTypedAgain() {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.nextFromOptions()
        s.setUsePassphrase(true); s.setPassphrase("river"); s.setPassphraseConfirm("rivet")
        s.nextFromPassphrase()
        assertEquals(SetupError.PASSPHRASE_MISMATCH, s.state.error)
        s.setPassphraseConfirm("river"); s.nextFromPassphrase(); s.nextFromWords()
        val words = env.backend.words(s.state.walletId!!)!!
        words.indices.forEach { s.setWord(it, words[it]) }
        s.submitGate()
        assertEquals(SetupError.PASSPHRASE_EMPTY, s.state.error)
        s.setTypedPassphrase("rivet"); s.submitGate()
        // Still refused, and now it says which of the two is wrong: the words match this wallet under
        // its own 25th word, so the 25th word is what differs (sweep finding C6).
        assertEquals(SetupError.GATE_PASSPHRASE_WRONG, s.state.error)
        s.setTypedPassphrase("river"); s.submitGate()
        assertEquals(SetupStep.PASSWORD, s.state.step)
        assertTrue(s.state.shownWords.isEmpty())
    }

    @Test
    fun passwordRules() {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        val words = env.backend.words(s.state.walletId!!)!!
        words.indices.forEach { s.setWord(it, words[it]) }
        s.submitGate()
        s.setLockKind(LockKind.PASSWORD)
        s.setPassword("short"); s.setPasswordConfirm("short"); s.submitPassword()
        assertEquals(SetupError.PASSWORD_SHORT, s.state.error)
        s.setPassword(PASSWORD); s.setPasswordConfirm("other one here"); s.submitPassword()
        assertEquals(SetupError.PASSWORD_MISMATCH, s.state.error)
        // Back at the lock step asks now rather than silently leaving setup (B5); saying no stays put.
        assertTrue(s.back())
        s.cancelDiscard()
        assertEquals(SetupStep.PASSWORD, s.state.step)
        s.setPasswordConfirm(PASSWORD); s.submitPassword()
        assertTrue(s.finished)
        assertTrue(env.lock.isSet)
        assertEquals(LockKind.PASSWORD, env.lock.kind)
    }

    @Test
    fun pinRules() {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        val words = env.backend.words(s.state.walletId!!)!!
        words.indices.forEach { s.setWord(it, words[it]) }
        s.submitGate()
        assertEquals(LockKind.PIN, s.state.lockKind)
        // This wallet keeps keys on the phone, so the floor that applies is 10 and the answer says so
        // at the first press. It used to answer "at least 6", contradicting the body text on the same
        // screen, and 6 digits then drew the real refusal: two presses to learn one number (C10).
        s.setPassword("12345"); s.setPasswordConfirm("12345"); s.submitPassword()
        assertEquals(SetupError.PIN_SHORT_KEYS, s.state.error)
        s.setPassword("12345a"); s.setPasswordConfirm("12345a"); s.submitPassword()
        assertEquals(SetupError.PIN_NOT_DIGITS, s.state.error)
        s.setPassword("123456"); s.setPasswordConfirm("123456"); s.submitPassword()
        assertEquals(SetupError.PIN_SHORT_KEYS, s.state.error)
        // the 6-digit floor is still the rule for a lock that guards no keys
        assertEquals(LockError.PIN_TOO_SHORT, LockRules.check(LockKind.PIN, "12345", forKeys = false))
        assertNull(LockRules.check(LockKind.PIN, "135790", forKeys = false))
        s.setPassword("123456789"); s.setPasswordConfirm("123456789"); s.submitPassword()
        assertEquals(SetupError.PIN_SHORT_KEYS, s.state.error)
        s.setPassword("1357902468"); s.setPasswordConfirm("1357902469"); s.submitPassword()
        assertEquals(SetupError.PASSWORD_MISMATCH, s.state.error)
        s.setPasswordConfirm("1357902468"); s.submitPassword()
        assertTrue(s.finished)
        assertEquals(LockKind.PIN, env.lock.kind)
    }

    @Test
    fun aSixDigitPinStillServesAWatchOnlyFirstRunButNotAKeyHoldingOne() {
        val watch = TestEnv()
        watch.setup.chooseWatch()
        watch.setup.setXpub("xpub" + "A".repeat(40)); watch.setup.submitWatch()
        watch.setup.setPassword("135790"); watch.setup.setPasswordConfirm("135790"); watch.setup.submitPassword()
        assertTrue(watch.setup.finished)
        assertEquals(ColdLevel.THREE, watch.backend.wallets().single().level)
        assertEquals(LockRules.check(LockKind.PIN, "123456", forKeys = true), LockError.PIN_TOO_SHORT_FOR_KEYS)
        assertNull(LockRules.check(LockKind.PIN, "1357902468", forKeys = true))
        assertNull(LockRules.check(LockKind.PASSWORD, "tulip harbour 7", forKeys = true))
    }

    @Test
    fun aLevelOneWalletAfterAWeakLockAsksForAStrongerOneAndThenSaves() {
        val env = TestEnv()
        env.lock.setSecret(LockKind.PIN, "135790")
        val s = env.setup
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        env.backend.words(s.state.walletId!!)!!.let { w -> w.indices.forEach { s.setWord(it, w[it]) } }
        s.submitGate()
        s.setPassword("135790"); s.submitPassword()
        assertEquals(SetupStep.STRENGTHEN, s.state.step)
        // Back here used to return false, which the host reads as "leave setup" and on a first run
        // closes the app, losing a wallet that is not saved until submitStronger. It now asks instead
        // (sweep finding B5); saying no leaves the step exactly as it was.
        assertTrue(s.back())
        assertEquals(Discard.LeaveSetup, s.state.pendingDiscard)
        s.cancelDiscard()
        assertEquals(SetupStep.STRENGTHEN, s.state.step)
        s.setPassword("1234567"); s.setPasswordConfirm("1234567"); s.setLockKind(LockKind.PIN)
        s.setPassword("1234567"); s.setPasswordConfirm("1234567"); s.submitStronger()
        assertEquals(SetupError.PIN_SHORT_KEYS, s.state.error)
        s.setLockKind(LockKind.PASSWORD)
        s.setPassword("a strong password"); s.setPasswordConfirm("a strong password"); s.submitStronger()
        assertTrue(s.finished, "ended at ${s.state.step} with ${s.state.error}")
        assertEquals(LockKind.PASSWORD, env.lock.kind)
        assertEquals("", s.state.currentSecret)
    }

    @Test
    fun levelTwoStillSetsTheLockOnAFirstRunAndForgetsWords() {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.setLevel(ColdLevel.TWO); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        val id = s.state.walletId!!
        val words = env.backend.words(id)!!
        words.indices.forEach { s.setWord(it, words[it]) }
        s.submitGate()
        assertEquals(SetupStep.PASSWORD, s.state.step)
        s.setPassword("135790"); s.setPasswordConfirm("135790"); s.submitPassword()
        assertTrue(s.finished)
        assertNull(env.backend.words(id))
    }

    @Test
    fun levelTwoWithTheLockAlreadySetFinishesAtOnce() {
        val env = TestEnv(passwordSet = true)
        val s = env.setup
        s.chooseNew(); s.setLevel(ColdLevel.TWO); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        val id = s.state.walletId!!
        env.backend.words(id)!!.let { w -> w.indices.forEach { s.setWord(it, w[it]) } }
        s.submitGate()
        assertEquals(SetupStep.PASSWORD, s.state.step, "a saved wallet asks the typed secret once the lock is set")
        assertFalse(s.finished)
        s.setPassword(PASSWORD); s.submitPassword()
        assertTrue(s.finished)
        assertNull(env.backend.words(id))
    }

    @Test
    fun levelOneWithTheLockAlreadySetAsksForItBeforeSaving() {
        val env = TestEnv(passwordSet = true)
        val s = env.setup
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        env.backend.words(s.state.walletId!!)!!.let { w -> w.indices.forEach { s.setWord(it, w[it]) } }
        s.submitGate()
        assertEquals(SetupStep.PASSWORD, s.state.step)
        assertTrue(s.lockIsSet)
        s.setPassword("wrong wrong"); s.submitPassword()
        assertEquals(SetupError.LOCK_WRONG, s.state.error)
        s.setPassword(PASSWORD); s.submitPassword()
        assertTrue(s.finished)
    }

    @Test
    fun levelThreeNewAndRestoreEnrolASigner() = io.github.rexstarbsv.simplysats.core.signer.Level3.with(true) {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.setLevel(ColdLevel.THREE); s.nextFromOptions()
        assertEquals(SetupStep.SIGNER, s.state.step)
        assertEquals(io.github.rexstarbsv.simplysats.core.vm.EnrolStep.INVITE, s.signer.state.step)
        assertTrue(s.back())
        assertEquals(SetupStep.NEW_OPTIONS, s.state.step)
        assertTrue(s.back())
        s.chooseSigner()
        assertEquals(SetupStep.SIGNER, s.state.step)
        assertTrue(s.back())
        assertEquals(SetupStep.CHOOSE, s.state.step)
        assertTrue(env.backend.wallets().isEmpty(), "nothing is saved before the key check")
    }

    @Test
    fun watchOnlyByXpubStillGoesToWatch() {
        val env = TestEnv()
        val s = env.setup
        s.chooseWatch()
        assertEquals(SetupStep.WATCH, s.state.step)
        s.setXpub("nope"); s.submitWatch()
        assertEquals(SetupError.XPUB_INVALID, s.state.error)
        s.setXpub("xpub" + "A".repeat(40)); s.submitWatch()
        assertEquals(SetupStep.PASSWORD, s.state.step)
        s.setPassword("135790"); s.setPasswordConfirm("135790"); s.submitPassword()
        assertTrue(s.finished)
        assertEquals(ColdLevel.THREE, env.backend.wallets().single().level)
    }

    @Test
    fun restoreShowsSealBeforeScanAndMatchesNewWalletSeal() {
        val src = TestEnv()
        val a = src.setup
        a.chooseNew(); a.nextFromOptions(); a.nextFromPassphrase()
        val words = a.state.shownWords
        val sealOfOriginal = a.state.seal!!

        val env = TestEnv()
        val s = env.setup
        s.chooseRestore()
        assertEquals(24, s.state.typed.size)
        words.forEachIndexed { i, w -> s.setWord(i, w) }
        s.submitRestoreWords()
        assertEquals(SetupStep.RESTORE_SEAL, s.state.step)
        assertEquals(sealOfOriginal, s.state.seal)
        assertTrue(env.backend.wallets().isEmpty())
        s.confirmRestoreSeal()
        assertEquals(SetupStep.RESTORE_SCAN, s.state.step)
        s.finishScan()
        assertEquals(SetupStep.RESTORE_SCAN, s.state.step)
        repeat(5) { s.tickScan() }
        s.finishScan()
        assertEquals(SetupStep.PASSWORD, s.state.step)
    }

    @Test
    fun autocompleteSuggestsFromPrefix() {
        val env = TestEnv()
        val s = env.setup
        s.chooseRestore()
        s.setWord(0, "ab")
        assertTrue(s.suggestions(0).isNotEmpty() && s.suggestions(0).all { it.startsWith("ab") })
        s.setWord(0, "abandon")
        assertTrue(s.suggestions(0).isEmpty())
    }

    @Test
    fun gateOffersNoSkip() {
        val names = SetupViewModel::class.java.methods.map { it.name.lowercase() }
        assertTrue(names.none { "skip" in it || "later" in it || "sample" in it || "bypass" in it })
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        s.nextFromWords()
        s.nextFromPassphrase()
        assertEquals(SetupStep.GATE, s.state.step)
        assertFalse(s.finished)
    }

    @Test
    fun diceOnlyKeepsSixSidedDigits() {
        val env = TestEnv()
        env.setup.setDice("1 7 6x3 0")
        assertEquals("163", env.setup.state.dice)
    }
}
