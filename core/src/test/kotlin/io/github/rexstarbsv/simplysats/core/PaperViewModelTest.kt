// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.radio.FakeRadios
import io.github.rexstarbsv.simplysats.core.vm.SendError
import io.github.rexstarbsv.simplysats.core.vm.SendOutcome
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Level 2 through the view model the Send screen uses: the steps, the radios at each, and what leaving does. */
class PaperViewModelTest {
    private fun run(withPassphrase: Boolean = true, block: (PaperVmRig) -> Unit) = PaperVmRig(withPassphrase = withPassphrase).use(block)

    private val radiosOn = mapOf<String, (FakeRadios) -> Unit>(
        "flight mode off" to { it.set(flightMode = false) },
        "wifi" to { it.set(wifi = true) },
        "bluetooth" to { it.set(bluetooth = true) },
        "nfc" to { it.set(nfcPresent = true, nfc = true) },
    )

    @Test
    fun `plan online, turn the radios off, type the words, sign, then wait for the network and broadcast`() = run { r ->
        r.review()
        val vm = r.vm
        assertTrue(vm.oldPhoneWarning.not())
        assertEquals(SendPhase.PAPER, vm.state.phase)
        vm.paperNext()
        assertEquals(SendPhase.PAPER_WORDS, vm.state.phase)
        r.typeWords()
        assertEquals(24, vm.state.paperFilled)
        assertTrue(vm.state.paperPassphraseFilled)
        vm.signPaper()
        assertEquals(SendPhase.SIGNED, vm.state.phase, "error ${vm.state.error}")
        assertEquals(0, vm.state.paperFilled, "the view model holds no word any more")
        assertTrue(r.flow.spender.hasSigned("w1"))

        // keys are gone; still no network: nothing is sent
        assertFalse(vm.canBroadcastPaper)
        vm.broadcastPaper()
        assertEquals(SendPhase.SIGNED, vm.state.phase)
        assertTrue(r.flow.sentTxs.isEmpty())

        // the radios come back, but the route is not up yet
        r.radios.set(wifi = true)
        vm.broadcastPaper()
        assertTrue(r.flow.sentTxs.isEmpty(), "the route is still down")

        r.net.route = RouteState.TOR
        assertTrue(vm.canBroadcastPaper)
        vm.broadcastPaper()
        assertEquals(SendPhase.DONE, vm.state.phase)
        assertEquals(SendOutcome.SENT, vm.state.outcome)
        assertEquals(1, r.flow.sentTxs.size)
        assertEquals(listOf("started", "finished:SENT"), r.reports)
        assertFalse(r.flow.spender.hasSigned("w1"))
    }

    @Test
    fun `the words step can change the count and the 25th word, and a signed spend corrects the record`() = run { r ->
        assertTrue(r.vault.vault.correctWordShape("w1", 12, false) is io.github.rexstarbsv.simplysats.core.vault.VaultOutcome.Done<*>)
        r.wallets.start()
        r.review()
        val vm = r.vm
        vm.paperNext()
        assertEquals(12, vm.paperWordCount, "as the record says")
        assertFalse(vm.paperNeedsPassphrase)
        vm.setPaperWordCount(7)
        assertEquals(12, vm.paperWordCount, "only the BIP 39 counts")
        vm.setPaperWordCount(24)
        vm.setPaperUses25(true)
        assertEquals(24, vm.paperWordCount)
        assertTrue(vm.paperNeedsPassphrase)
        r.typeWords()
        assertEquals(24, vm.state.paperFilled)
        vm.setPaperWordCount(24)
        assertEquals(0, vm.state.paperFilled, "a change wipes what was typed")
        r.typeWords()
        vm.signPaper()
        assertEquals(SendPhase.SIGNED, vm.state.phase, "error ${vm.state.error}")
        val w = r.wallets.wallets().first()
        assertEquals(24, w.wordCount)
        assertTrue(w.hasPassphrase)
    }

    @Test
    fun `a radio on stops the step that turns the radios off, in each of the four ways`() {
        for ((name, on) in radiosOn) run { r ->
            r.review()
            on(r.radios)
            r.vm.paperNext()
            assertEquals(SendPhase.PAPER, r.vm.state.phase, name)
            assertEquals(SendError.RADIOS_ON, r.vm.state.error, name)
            r.vm.radioTick()
            assertTrue(r.vm.state.radiosOn.isNotEmpty(), name)
            r.radios.set(flightMode = true, wifi = false, bluetooth = false, nfc = false)
            r.vm.paperNext()
            assertEquals(SendPhase.PAPER_WORDS, r.vm.state.phase, name)
        }
    }

    @Test
    fun `a radio that comes on while the words are typed wipes them and goes back a step`() {
        for ((name, on) in radiosOn) run { r ->
            r.review()
            r.vm.paperNext()
            r.typeWords(from = 0)
            assertEquals(24, r.vm.state.paperFilled)
            on(r.radios)
            r.vm.radioTick()
            assertEquals(SendPhase.PAPER, r.vm.state.phase, name)
            assertEquals(SendError.RADIOS_ON, r.vm.state.error, name)
            assertEquals(0, r.vm.state.paperFilled, "$name: typed words are gone")
            assertFalse(r.vm.state.paperPassphraseFilled)
            // words offered while the phase is not the typing one are wiped and ignored
            val w = r.wordArrays()[0]
            r.vm.setPaperWord(0, w)
            assertTrue(w.all { it == '\u0000' })
            assertEquals(0, r.vm.state.paperFilled)
            // signing is refused at once if a radio is on when the button is pressed
            r.radios.set(flightMode = true, wifi = false, bluetooth = false, nfc = false)
            r.vm.paperNext()
            r.typeWords()
            on(r.radios)
            r.vm.signPaper()
            assertEquals(SendPhase.PAPER, r.vm.state.phase, name)
            assertFalse(r.flow.spender.hasSigned("w1"))
        }
    }

    @Test
    fun `an incomplete phrase is not sent to the signer, and wrong words are refused without a hint`() = run { r ->
        r.review()
        r.vm.paperNext()
        r.vm.signPaper()
        assertEquals(SendError.PAPER_INCOMPLETE, r.vm.state.error)
        // all words but the 25th
        r.wordArrays().forEachIndexed { i, w -> r.vm.setPaperWord(i, w) }
        r.vm.signPaper()
        assertEquals(SendError.PAPER_INCOMPLETE, r.vm.state.error, "the 25th word is missing")
        // a wrong 25th word
        r.vm.setPaperPassphrase("not the word".toCharArray())
        r.vm.signPaper()
        assertEquals(SendError.PAPER_MISMATCH, r.vm.state.error)
        assertEquals(SendPhase.PAPER_WORDS, r.vm.state.phase)
        assertEquals(0, r.vm.state.paperFilled, "everything typed was wiped, so it is typed again")
        assertFalse(r.flow.spender.hasSigned("w1"))
        // right words, one swapped
        r.typeWords()
        val swapped = r.wordArrays()[5]
        r.vm.setPaperWord(0, swapped)
        r.vm.signPaper()
        assertEquals(SendError.PAPER_MISMATCH, r.vm.state.error)
        assertTrue(r.flow.sentTxs.isEmpty())
        // and the right ones still work with the same review
        r.typeWords()
        r.vm.signPaper()
        assertEquals(SendPhase.SIGNED, r.vm.state.phase)
    }

    @Test
    fun `a radio that comes on in the middle of signing aborts it, wipes everything and keeps nothing`() {
        for (k in 0..2) run { r ->
            r.review()
            r.vm.paperNext()
            r.typeWords()
            // the view model reads once itself, then the signer reads three times: abort at the k-th of those
            val base = r.radios.reads
            r.radios.onRead = { n -> if (n - base == k + 1) r.radios.set(wifi = true) }
            r.vm.signPaper()
            assertEquals(SendPhase.PAPER, r.vm.state.phase, "read $k")
            assertEquals(SendError.RADIOS_ON, r.vm.state.error)
            assertEquals(0, r.vm.state.paperFilled)
            assertFalse(r.flow.spender.hasSigned("w1"))
            assertTrue(r.flow.ledger.pending().isEmpty())
            assertTrue(r.flow.sentTxs.isEmpty())
        }
    }

    @Test
    fun `leaving before the broadcast discards the signed transaction and the typed words`() = run { r ->
        r.review()
        r.vm.paperNext()
        r.typeWords()
        r.vm.wipe()
        assertEquals(SendPhase.EDIT, r.vm.state.phase)
        assertEquals(0, r.vm.state.paperFilled)

        r.vm.setInput(r.flow.outside)
        r.vm.setAmount("100000")
        r.net.route = RouteState.TOR
        r.vm.send()
        r.net.route = RouteState.NONE
        r.vm.paperNext()
        r.typeWords()
        r.vm.signPaper()
        assertEquals(SendPhase.SIGNED, r.vm.state.phase)
        assertTrue(r.flow.ledger.pending().isNotEmpty())
        r.vm.cancel()
        assertEquals(SendPhase.EDIT, r.vm.state.phase)
        assertFalse(r.flow.spender.hasSigned("w1"))
        assertTrue(r.flow.ledger.pending().isEmpty(), "the coins are free again")
        r.radios.set(wifi = true)
        r.net.route = RouteState.TOR
        r.vm.broadcastPaper()
        assertTrue(r.flow.sentTxs.isEmpty(), "nothing is sent after leaving")
        assertNull(r.vm.state.outcome)
    }

    @Test
    fun `back-to-back level 2 spends through the screen's steps`() = run { r ->
        r.review()
        for (round in 1..2) {
            if (round == 2) {
                r.net.route = RouteState.TOR
                r.radios.set(wifi = false, flightMode = true)
                r.vm.cancel()
                r.vm.setInput(r.flow.outside)
                r.vm.setAmount("100000")
                r.vm.send()
                assertEquals(SendPhase.PAPER, r.vm.state.phase, "round $round: ${r.vm.state.error}")
                r.net.route = RouteState.NONE
            }
            r.vm.paperNext()
            r.typeWords()
            r.vm.signPaper()
            assertEquals(SendPhase.SIGNED, r.vm.state.phase, "round $round: ${r.vm.state.error}")
            r.radios.set(wifi = true)
            r.net.route = RouteState.TOR
            r.vm.broadcastPaper()
            assertEquals(SendPhase.DONE, r.vm.state.phase)
            assertEquals(round, r.flow.sentTxs.size)
        }
        val (a, b) = r.flow.sentTxs
        assertTrue(a.inputs.map { it.prevHash.toList() to it.prevIndex }.intersect(b.inputs.map { it.prevHash.toList() to it.prevIndex }.toSet()).isEmpty())
    }

    @Test
    fun `a copy found out at the words step takes no word and signs nothing, and a signed payment is not broadcast`() = run { r ->
        val cloner = io.github.rexstarbsv.simplysats.core.guard.CopyVerdict(setOf(io.github.rexstarbsv.simplysats.core.guard.CopyWhy.OWNER))
        r.review()
        val vm = r.vm
        vm.paperNext()
        assertEquals(SendPhase.PAPER_WORDS, vm.state.phase)
        r.services.copy = cloner
        r.typeWords()
        assertEquals(0, vm.state.paperFilled, "no word is taken")
        vm.signPaper()
        assertEquals(SendError.COPY_REFUSED, vm.state.error)
        assertFalse(r.flow.spender.hasSigned("w1"))
    }

    @Test
    fun `a signed payment is not broadcast once the copy is flagged`() = run { r ->
        r.review()
        val vm = r.vm
        vm.paperNext(); r.typeWords(); vm.signPaper()
        assertEquals(SendPhase.SIGNED, vm.state.phase)
        r.net.route = RouteState.TOR
        r.services.copy = io.github.rexstarbsv.simplysats.core.guard.CopyVerdict(setOf(io.github.rexstarbsv.simplysats.core.guard.CopyWhy.APP_FILE))
        vm.broadcastPaper()
        assertEquals(SendError.COPY_REFUSED, vm.state.error)
        assertTrue(r.flow.sentTxs.isEmpty())
    }
}
