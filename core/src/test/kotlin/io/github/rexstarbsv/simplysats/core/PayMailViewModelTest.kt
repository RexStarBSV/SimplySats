// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendPlanner
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.vm.SendError
import io.github.rexstarbsv.simplysats.core.vm.SendOutcome
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The send screen's PayMail steps on the fixture backend: the claim, the second confirm, the direct offer, and each way it ends. */
class PayMailViewModelTest {

    private fun vm(env: TestEnv, planner: SendPlanner = env.backend): SendViewModel {
        val s = env.services
        val services = Services(s.wallets, s.gate, s.backup, s.addresses, s.history, planner, s.lock, s.words, s.seals, s.secrets, s.clock)
        return SendViewModel(services, env.settings)
    }

    private fun filled(v: SendViewModel, handle: String) { v.setInput(handle); v.setAmount("0.00001") }

    @Test
    fun `a PayMail payment shows the name as the host's claim and goes to the unlock after one confirm`() {
        val v = vm(TestEnv(seeded = 1))
        filled(v, "ann@example.org")
        v.send()
        assertEquals(SendPhase.CONFIRM, v.state.phase)
        val quote = v.state.quote!!
        assertEquals("ann@example.org", quote.payMail)
        assertFalse(quote.hasScriptOutputs)
        v.confirmScripts()
        assertEquals(SendPhase.CONFIRM, v.state.phase, "there is no second confirm to give")
        v.confirm()
        assertEquals(SendPhase.UNLOCK, v.state.phase)
    }

    @Test
    fun `an output that is not an address needs a second, separate confirm before the unlock`() {
        val v = vm(TestEnv(seeded = 1))
        filled(v, "ann@script.test")
        v.send()
        assertTrue(v.state.quote!!.hasScriptOutputs)
        assertNull(v.state.quote!!.outputs.single().seal)
        v.confirm()
        assertEquals(SendPhase.CONFIRM_SCRIPTS, v.state.phase)
        v.unlock()
        assertEquals(SendPhase.CONFIRM_SCRIPTS, v.state.phase, "nothing is unlocked from the second confirm")
        v.setPassword("x"); v.confirm()
        assertEquals(SendPhase.CONFIRM_SCRIPTS, v.state.phase)
        v.confirmScripts()
        assertEquals(SendPhase.UNLOCK, v.state.phase)
        // and cancelling from the second confirm starts over
        v.cancel(); filled(v, "ann@script.test"); v.send(); v.confirm()
        v.cancel()
        assertEquals(SendPhase.EDIT, v.state.phase)
        assertNull(v.state.quote)
    }

    @Test
    fun `a host that turns Tor away is asked without Tor only after the user chooses, for that payment only`() {
        val v = vm(TestEnv(seeded = 1))
        filled(v, "ann@tor.test")
        v.sendWithoutTor()
        assertEquals(SendPhase.EDIT, v.state.phase, "not offered before the host refused Tor")
        assertNull(v.state.error)
        v.send()
        assertEquals(SendError.PAYMAIL_TOR_REFUSED, v.state.error)
        assertNull(v.state.quote)
        v.sendWithoutTor()
        assertEquals(SendPhase.CONFIRM, v.state.phase)
        assertEquals("ann@tor.test", v.state.quote!!.payMail)
        // the choice was not kept: the next payment to that host is over Tor again, and is refused again
        v.cancel(); filled(v, "ann@tor.test"); v.send()
        assertEquals(SendError.PAYMAIL_TOR_REFUSED, v.state.error)
        // and an unrelated error does not offer it
        v.setInput("ann@invalid.test"); v.send()
        assertEquals(SendError.PAYMAIL_REFUSED, v.state.error)
        v.sendWithoutTor()
        assertEquals(SendError.PAYMAIL_REFUSED, v.state.error)
    }

    @Test
    fun `the reason a host was refused is carried to the screen, and send max has no meaning for a PayMail`() {
        var asked = 0
        val env = TestEnv(seeded = 1)
        val counting = object : SendPlanner by env.backend {
            override fun preparePayMail(walletId: String, handle: String, sats: Long, direct: Boolean, feePerKb: Long): Prepared {
                asked++
                return Prepared.PayMailRefused(PayMailProblem.WRONG_SUM)
            }
        }
        val v = vm(env, counting)
        filled(v, "ann@example.org")
        v.send()
        assertEquals(SendError.PAYMAIL_REFUSED, v.state.error)
        assertEquals(PayMailProblem.WRONG_SUM, v.state.payMailProblem)
        assertEquals(1, asked)
        v.sendMax(); v.send()
        assertEquals(SendError.PAYMAIL_REFUSED, v.state.error)
        assertEquals(PayMailProblem.NEEDS_AMOUNT, v.state.payMailProblem)
        assertEquals(1, asked, "the host was not asked for an amount that was not typed")
        // an amount typed again clears it
        v.setAmount("0.00001"); v.send()
        assertEquals(PayMailProblem.WRONG_SUM, v.state.payMailProblem)
        v.setInput(""); v.send()
        assertEquals(SendError.ADDRESS_INVALID, v.state.error)
    }

    @Test
    fun `a payment the host did not confirm is said so, a plain refusal by the host ends it, and neither is mistaken for a normal send`() {
        fun run(result: SendResult): SendViewModel {
            val env = TestEnv(seeded = 1)
            val planner = object : SendPlanner by env.backend {
                override fun send(walletId: String, quote: Quote, secret: String, passphrase: String) = result
            }
            val v = vm(env, planner)
            filled(v, "ann@example.org"); v.send(); v.confirm(); v.setPassword(PASSWORD); v.unlock()
            return v
        }
        val unconfirmed = run(SendResult.Sent("ab".repeat(32), judged = true, hostConfirmed = false))
        assertEquals(SendPhase.DONE, unconfirmed.state.phase)
        assertEquals(SendOutcome.SENT_HOST_UNCONFIRMED, unconfirmed.state.outcome)
        assertEquals("ab".repeat(32), unconfirmed.state.txid)
        val confirmed = run(SendResult.Sent("ab".repeat(32), judged = true))
        assertEquals(SendOutcome.SENT, confirmed.state.outcome)
        val rejected = run(SendResult.HostRejected("no"))
        assertEquals(SendPhase.DONE, rejected.state.phase, "the done screen, with the coins held")
        assertEquals(SendOutcome.MAY_HAVE_GONE_OUT, rejected.state.outcome)
        assertEquals(SendError.HOST_REJECTED, rejected.state.error)
        assertNull(rejected.state.quote)
        // a rebuilt screen reads the same outcome back
        val v = vm(TestEnv(seeded = 1))
        v.restoreOutcome(SendOutcome.SENT_HOST_UNCONFIRMED, "cd".repeat(32))
        assertEquals(SendPhase.DONE, v.state.phase)
        assertEquals(SendOutcome.SENT_HOST_UNCONFIRMED, v.state.outcome)
        val w = vm(TestEnv(seeded = 1))
        w.restoreOutcome(SendOutcome.FAILED, SendError.HOST_REJECTED.name)
        assertEquals(SendError.HOST_REJECTED, w.state.error)
        val h = vm(TestEnv(seeded = 1))
        h.restoreOutcome(SendOutcome.MAY_HAVE_GONE_OUT, SendError.REJECTED.name)
        assertEquals(SendPhase.DONE, h.state.phase)
        assertEquals(SendError.REJECTED, h.state.error)
    }

    @Test
    fun `a payment the host is not told of cannot go on until the tick is given, and the tick resets on each review`() {
        val v = vm(TestEnv(seeded = 1))
        filled(v, "ann@basic.test")
        v.send()
        assertEquals(SendPhase.CONFIRM, v.state.phase)
        assertTrue(v.state.quote!!.hostNotTold)
        assertFalse(v.state.hostNotToldTick)
        v.confirm()
        assertEquals(SendPhase.CONFIRM, v.state.phase, "not ticked: no unlock")
        assertEquals(SendError.HOST_NOT_TOLD_UNTICKED, v.state.error)
        v.setHostNotToldTick(true)
        assertNull(v.state.error)
        // the one-source tick is another tick and does not stand in for it
        v.cancel()
        assertFalse(v.state.hostNotToldTick, "cancelling clears the tick")
        filled(v, "ann@basic.test")
        v.send()
        assertFalse(v.state.hostNotToldTick, "a new review starts unticked")
        v.setHostNotToldTick(true)
        v.confirm()
        assertEquals(SendPhase.UNLOCK, v.state.phase)
        v.cancel()
        filled(v, "ann@basic.test")
        v.send()
        v.setHostNotToldTick(true); v.setHostNotToldTick(false)
        v.confirm()
        assertEquals(SendPhase.CONFIRM, v.state.phase, "ticked then unticked")
    }

    @Test
    fun `an ordinary PayMail payment needs no such tick`() {
        val v = vm(TestEnv(seeded = 1))
        filled(v, "ann@example.org")
        v.send()
        assertFalse(v.state.quote!!.hostNotTold)
        v.confirm()
        assertEquals(SendPhase.UNLOCK, v.state.phase)
    }

    @Test
    fun `the spender's refusal of an unticked payment is reported and goes back to the form`() {
        val v = vm(TestEnv(seeded = 1))
        filled(v, "ann@basic.test")
        v.send()
        v.setHostNotToldTick(true); v.confirm()
        v.setHostNotToldTick(false)
        v.setPassword("x")
        v.unlock()
        assertEquals(SendPhase.EDIT, v.state.phase)
        assertEquals(SendError.HOST_NOT_TOLD_UNTICKED, v.state.error)
    }
}
