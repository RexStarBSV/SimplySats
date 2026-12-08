// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.paymail.HostAnswer
import io.github.rexstarbsv.simplysats.core.paymail.HostOutput
import io.github.rexstarbsv.simplysats.core.vm.SendError
import io.github.rexstarbsv.simplysats.core.vm.SendOutcome
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A PayMail payment from a level 2 wallet through the Send screen's steps: the script confirm, the paper steps, the host. */
class PaperPayMailViewModelTest {
    private val opReturn = Hex.decode("6a0b68656c6c6f20776f726c64")

    private fun run(block: (PaperVmRig, FakeHost) -> Unit) = PaperVmRig().use { r ->
        val host = FakeHost(r.flow.events)
        r.flow.payMail = host
        block(r, host)
    }

    private fun PaperVmRig.start() {
        flow.fund(0, 1_000_000)
        flow.fund(1, 500_000)
        net.route = RouteState.TOR
        vm.setInput("alice@host.example")
        vm.setAmount("100000")
        vm.send()
    }

    private fun PaperVmRig.signAndReturnOnline() {
        net.route = RouteState.NONE
        vm.paperNext()
        typeWords()
        vm.signPaper()
        assertEquals(SendPhase.SIGNED, vm.state.phase, "error ${vm.state.error}")
        radios.set(wifi = true)
        net.route = RouteState.TOR
    }

    @Test
    fun `a script output needs its separate confirm at level 2 before the paper steps, and the host is handed the transaction only at the broadcast`() = run { r, host ->
        host.outputs = { sats -> listOf(HostOutput(opReturn, sats)) }
        r.start()
        assertEquals(SendPhase.CONFIRM_SCRIPTS, r.vm.state.phase, "error ${r.vm.state.error}")
        assertTrue(r.vm.state.quote!!.hasScriptOutputs)
        r.vm.paperNext()
        assertEquals(SendPhase.CONFIRM_SCRIPTS, r.vm.state.phase, "the paper steps wait for the second confirm")
        r.vm.confirmScripts()
        assertEquals(SendPhase.PAPER, r.vm.state.phase)
        r.signAndReturnOnline()
        assertTrue(host.got.isEmpty(), "the host has not seen the transaction while the radios were off")
        r.vm.broadcastPaper()
        assertEquals(SendPhase.DONE, r.vm.state.phase)
        assertEquals(SendOutcome.SENT, r.vm.state.outcome)
        assertEquals(1, host.got.size)
        assertEquals(listOf("offer", "check", "host", "broadcast"), r.flow.events)
    }

    @Test
    fun `a host that refuses ends the level 2 payment as host-rejected, with nothing broadcast and the coins held`() = run { r, host ->
        host.outputs = { sats -> listOf(HostOutput(Address.scriptForP2pkhAddress(r.flow.outside, Address.P2PKH_MAINNET)!!, sats)) }
        host.answer = { HostAnswer.Rejected("no such reference") }
        r.start()
        assertEquals(SendPhase.PAPER, r.vm.state.phase, "error ${r.vm.state.error}")
        r.signAndReturnOnline()
        r.vm.broadcastPaper()
        assertEquals(SendPhase.DONE, r.vm.state.phase)
        assertEquals(SendOutcome.MAY_HAVE_GONE_OUT, r.vm.state.outcome)
        assertEquals(SendError.HOST_REJECTED, r.vm.state.error)
        assertTrue(r.flow.sentTxs.isEmpty())
        assertTrue(r.flow.ledger.pending().single().mayHaveGoneOut, "the host saw the bytes: the coins stay held")
        assertTrue(r.reports.last().startsWith("finished:MAY_HAVE_GONE_OUT"))
    }
}
