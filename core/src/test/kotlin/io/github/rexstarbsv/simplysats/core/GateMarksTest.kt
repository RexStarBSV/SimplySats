// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The type-back gate marks which boxes are wrong, and each mark clears when its own box is edited. */
class GateMarksTest {
    private fun atGate(env: TestEnv, passphrase: String? = null): List<String> {
        val s = env.setup
        s.chooseNew(); s.setWordCount(12); s.nextFromOptions()
        if (passphrase != null) { s.setUsePassphrase(true); s.setPassphrase(passphrase); s.setPassphraseConfirm(passphrase) }
        s.nextFromPassphrase(); s.nextFromWords()
        return env.backend.words(s.state.walletId!!)!!
    }

    private fun fill(s: SetupViewModel, words: List<String>) = words.indices.forEach { s.setWord(it, words[it]) }

    @Test
    fun wrongPositionsAreMarkedAndOnlyThose() {
        val env = TestEnv(); val s = env.setup
        val words = atGate(env)
        fill(s, words)
        s.setWord(2, words[5].takeIf { it != words[2] } ?: words[6]); s.setWord(9, words[0].takeIf { it != words[9] } ?: words[1])
        s.submitGate()
        assertEquals(SetupError.MISMATCH, s.state.error)
        assertEquals(listOf(3, 10), s.state.wrongWords)
        assertFalse(s.state.wrongPassphrase)
    }

    @Test
    fun aMarkClearsAsSoonAsThatBoxIsEdited() {
        val env = TestEnv(); val s = env.setup
        val words = atGate(env)
        fill(s, words)
        s.setWord(2, "zoo"); s.setWord(9, "zoo")
        s.submitGate()
        assertEquals(listOf(3, 10), s.state.wrongWords)
        s.setWord(2, words[2])
        assertEquals(listOf(10), s.state.wrongWords)
        s.setWord(9, words[9])
        assertTrue(s.state.wrongWords.isEmpty())
    }

    @Test
    fun blankBoxesAreMarkedOnAnIncompleteCheck() {
        val env = TestEnv(); val s = env.setup
        val words = atGate(env)
        fill(s, words)
        s.setWord(0, ""); s.setWord(11, "")
        s.submitGate()
        assertEquals(SetupError.WORDS_INCOMPLETE, s.state.error)
        assertEquals(listOf(1, 12), s.state.wrongWords)
    }

    @Test
    fun aWrong25thWordMarksOnlyThe25thBox() {
        val env = TestEnv(); val s = env.setup
        val words = atGate(env, "river")
        fill(s, words)
        s.setTypedPassphrase("rivet"); s.submitGate()
        assertEquals(SetupError.GATE_PASSPHRASE_WRONG, s.state.error)
        assertTrue(s.state.wrongWords.isEmpty())
        assertTrue(s.state.wrongPassphrase)
        s.setWord(0, words[0])
        assertTrue(s.state.wrongPassphrase)
        s.setTypedPassphrase("river")
        assertFalse(s.state.wrongPassphrase)
    }

    @Test
    fun aMissing25thWordIsMarkedToo() {
        val env = TestEnv(); val s = env.setup
        val words = atGate(env, "river")
        fill(s, words)
        s.submitGate()
        assertEquals(SetupError.PASSPHRASE_EMPTY, s.state.error)
        assertTrue(s.state.wrongPassphrase)
    }
}
