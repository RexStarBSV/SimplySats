// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.LevelChange
import io.github.rexstarbsv.simplysats.core.data.NewWalletRequest
import io.github.rexstarbsv.simplysats.core.guard.CopyRefused
import io.github.rexstarbsv.simplysats.core.guard.CopyVerdict
import io.github.rexstarbsv.simplysats.core.guard.CopyWhy
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vm.BackupViewModel
import io.github.rexstarbsv.simplysats.core.vm.ChangeLevelViewModel
import io.github.rexstarbsv.simplysats.core.vm.EraseViewModel
import io.github.rexstarbsv.simplysats.core.vm.LevelState
import io.github.rexstarbsv.simplysats.core.vm.SignerEnrolViewModel
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import io.github.rexstarbsv.simplysats.core.vm.LevelError
import io.github.rexstarbsv.simplysats.core.vm.LevelStep
import io.github.rexstarbsv.simplysats.core.vm.SendError
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A copy (or an app in an unusual place) creates nothing, takes no words or keys and spends nothing; watching stays. */
class CopyGuardGatingTest {
    private val flagged = CopyVerdict(setOf(CopyWhy.APP_FILE))
    private val otherSpace = CopyVerdict(setOf(CopyWhy.OTHER_SPACE))
    private val goodAddress = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT"

    private fun env(seeded: Int = 0, copy: CopyVerdict = flagged) = TestEnv(seeded).also { it.services.copy = copy }

    @Test
    fun aNewWalletIsRefused() {
        val env = env()
        val s = env.setup
        s.chooseNew()
        assertEquals(SetupStep.CHOOSE, s.state.step)
        assertEquals(SetupError.COPY_REFUSED, s.state.error)
        assertTrue(env.backend.wallets().isEmpty())
    }

    @Test
    fun aRestoreFromWordsIsRefused() {
        val env = env()
        val s = env.setup
        s.chooseRestore()
        assertEquals(SetupStep.CHOOSE, s.state.step)
        assertEquals(SetupError.COPY_REFUSED, s.state.error)
        assertTrue(env.backend.wallets().isEmpty())
    }

    @Test
    fun wordsAreNotTakenEvenIfTheStepWasReached() {
        val env = TestEnv()
        val s = env.setup
        s.chooseRestore()
        assertEquals(SetupStep.RESTORE_WORDS, s.state.step)
        env.services.copy = flagged
        s.setWord(0, "abandon")
        assertEquals("", s.state.typed[0])
        s.submitRestoreWords()
        assertEquals(SetupError.COPY_REFUSED, s.state.error)
        assertEquals(SetupStep.RESTORE_WORDS, s.state.step)
        s.confirmRestoreSeal()
        assertTrue(env.backend.wallets().isEmpty())
    }

    @Test
    fun theSameStepsWorkWhenNothingIsFlagged() {
        val env = env(copy = CopyVerdict.CLEAR)
        val s = env.setup
        s.chooseRestore()
        assertEquals(SetupStep.RESTORE_WORDS, s.state.step)
        s.setWord(0, "abandon")
        assertEquals("abandon", s.state.typed[0])
    }

    @Test
    fun watchingAWalletByItsXpubIsAllowed() {
        val env = env()
        val s = env.setup
        s.chooseWatch()
        assertEquals(SetupStep.WATCH, s.state.step)
        s.setXpub("xpub" + "A".repeat(40)); s.submitWatch()
        assertEquals(SetupStep.PASSWORD, s.state.step)
        assertEquals(ColdLevel.THREE, env.backend.wallets().single().level)
    }

    @Test
    fun aSpendIsRefusedBeforeAnythingIsPlanned() {
        val env = env(seeded = 1)
        val s = SendViewModel(env.services, env.settings)
        s.setInput(goodAddress); s.setAmount("0.001"); s.send()
        assertEquals(SendError.COPY_REFUSED, s.state.error)
        assertEquals(SendPhase.EDIT, s.state.phase)
        assertEquals(null, s.state.quote)
        s.confirm(); s.unlock()
        assertEquals(SendPhase.EDIT, s.state.phase)
    }

    @Test
    fun theSameSpendWorksWhenNothingIsFlagged() {
        val env = env(seeded = 1, copy = CopyVerdict.CLEAR)
        val s = SendViewModel(env.services, env.settings)
        s.setInput(goodAddress); s.setAmount("0.001"); s.send()
        assertEquals(SendPhase.CONFIRM, s.state.phase)
    }

    @Test
    fun aPaperKeyIsNotTaken() {
        val env = env(seeded = 1)
        val s = SweepViewModel(env.services)
        s.setKey("L1aW4aubDFB7yfras2S1mN3bqg9nwySY8nkoLmJebSLD5BWv3ENZ")
        assertEquals("", s.state.key)
        assertEquals(SweepError.COPY_REFUSED, s.state.error)
        s.lookup()
        assertEquals(SweepPhase.INPUT, s.state.phase)
        assertEquals(SweepError.COPY_REFUSED, s.state.error)
        assertEquals(null, s.keyBytes)
    }

    @Test
    fun simplyCashWordsAreNotTaken() {
        val env = env(seeded = 1)
        val v = ImportViewModel(env.services)
        v.setBox("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about")
        assertEquals("", v.state.box)
        assertEquals(SweepError.COPY_REFUSED, v.state.error)
        v.read(); v.scan()
        assertEquals(ImportPhase.INPUT, v.state.phase)
        assertEquals(SweepError.COPY_REFUSED, v.state.error)
    }

    @Test
    fun aChangeOfLevelIsRefused() {
        val env = env(seeded = 1)
        val v = ChangeLevelViewModel(env.services)
        val target = v.options().first()
        v.choose(target)
        assertEquals(LevelStep.CHOOSE, v.state.step)
        assertEquals(LevelError.COPY_REFUSED, v.state.error)
    }

    @Test
    fun anotherUserSpaceRefusesNothing() {
        val env = env(seeded = 1, copy = otherSpace)
        env.setup.chooseNew()
        assertEquals(SetupStep.NEW_OPTIONS, env.setup.state.step)
        val s = SendViewModel(env.services, env.settings)
        s.setInput(goodAddress); s.setAmount("0.001"); s.send()
        assertEquals(SendPhase.CONFIRM, s.state.phase)
        val sweep = SweepViewModel(env.services)
        sweep.setKey("abc")
        assertEquals("abc", sweep.state.key)
        val levels = ChangeLevelViewModel(env.services)
        levels.choose(levels.options().first())
        assertEquals(LevelStep.REVIEW, levels.state.step)
        assertTrue(env.services.copyGate.refuses.not())
    }

    @Test
    fun theServiceLayerThrowsWhereAScreenForgot() {
        val env = env(seeded = 1)
        val w = env.services.wallets
        assertFailsWith<CopyRefused> { w.beginNew(NewWalletRequest(ColdLevel.ONE, 12, null, null)) }
        assertFailsWith<CopyRefused> { w.commitRestore(listOf("abandon"), null, ColdLevel.ONE) }
        assertFailsWith<CopyRefused> { w.beginFromFile(listOf("abandon"), null, ColdLevel.ONE, "x") }
        assertFailsWith<CopyRefused> { w.previewRestore(listOf("abandon"), null) }
        assertFailsWith<CopyRefused> { w.changeLevel("x", LevelChange.ToOne(listOf("abandon"), null), "1") }
        val id = env.backend.currentId()!!
        assertFailsWith<CopyRefused> { env.services.send.send(id, quote(), "x", "") }
        assertFailsWith<CopyRefused> { env.services.send.acceptResponse(id, quote(), ByteArray(1)) }
        assertFailsWith<CopyRefused> { env.services.sweepNet.open() }
        val words = CharArray(3) { 'a' }
        val pass = CharArray(2) { 'b' }
        assertFailsWith<CopyRefused> { env.services.paper.sign(id, quote(), words, pass) }
        assertTrue(words.all { it == '\u0000' } && pass.all { it == '\u0000' }, "the typed words are wiped when the call is refused")
        assertFailsWith<CopyRefused> { env.services.paper.broadcast(id) }
        env.services.copy = CopyVerdict.CLEAR
        assertEquals(1, env.services.wallets.wallets().size)
    }

    private fun quote() = io.github.rexstarbsv.simplysats.core.model.Quote(emptyList(), 0, null)

    @Test
    fun theEscapeRoutesStayOpenInACloner() {
        val env = env(seeded = 1)
        val b = BackupViewModel(env.services)
        b.unlock(PASSWORD)
        assertEquals(24, b.state.words!!.size, "the words of an existing wallet can still be shown")
        val e = EraseViewModel(env.services, "ERASE")
        e.setPhrase("ERASE"); e.setPassword(PASSWORD); e.confirm()
        assertTrue(e.state.erased)
        assertTrue(env.backend.wallets().isEmpty())
    }

    @Test
    fun levelThreeEnrolmentIsRefused() {
        val env = env()
        val vm = SignerEnrolViewModel(env.services)
        vm.begin("Signer")
        assertTrue(vm.state.copyRefused)
        vm.scanned("anything")
        vm.confirmSeals()
        assertTrue(env.backend.wallets().isEmpty())
    }

    @Test
    fun theLaterStepsOfAChangeOfLevelAreRefused() {
        val env = env(seeded = 1, copy = CopyVerdict.CLEAR)
        val v = ChangeLevelViewModel(env.services)
        v.choose(v.options().first()); v.confirmReview()
        assertEquals(LevelStep.WORDS, v.state.step)
        env.services.copy = flagged
        v.setWord(0, "abandon")
        assertEquals("", v.state.typed[0])
        v.submitWords()
        assertEquals(LevelError.COPY_REFUSED, v.state.error)
        assertEquals(LevelStep.WORDS, v.state.step)
        v.preview(LevelState(step = LevelStep.SECRET, target = v.state.target, secret = "x"))
        v.confirm()
        assertEquals(LevelError.COPY_REFUSED, v.state.error)
        assertEquals(LevelStep.SECRET, v.state.step)
    }
}
