// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendPlanner
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.SkipReason
import io.github.rexstarbsv.simplysats.core.model.SkippedCoin
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem
import io.github.rexstarbsv.simplysats.core.vm.SendError
import io.github.rexstarbsv.simplysats.core.vm.SendOutcome
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The level 3 send screen's steps: the review first, the request loop, scanning the answer, and each way it goes wrong or ends. */
class SignerViewModelTest {
    private class Scripted(val inner: SendPlanner) : SendPlanner by inner {
        var prepared: (() -> Prepared)? = null
        var frames: List<String> = AnimatedQr.frames("request".toByteArray())
        var answers = ArrayList<SendResult>()
        val seen = ArrayList<String>()
        val ticks = ArrayList<Boolean>()
        var waiting: Quote? = null

        override fun prepare(walletId: String, address: String, sats: Long?, feePerKb: Long): Prepared = prepared?.invoke() ?: inner.prepare(walletId, address, sats, feePerKb)
        override fun waitingQuote(walletId: String): Quote? = waiting
        override fun requestFrames(quote: Quote): List<String> = frames
        override fun acceptResponse(walletId: String, quote: Quote, response: ByteArray): SendResult {
            seen += String(response)
            ticks += quote.oneSourceTicked
            return answers.removeFirst()
        }
    }

    private var net = NetworkSession(startOnline = true)

    private fun vm(planner: (SendPlanner) -> Scripted = { Scripted(it) }): Pair<SendViewModel, Scripted> {
        val env = TestEnv(passwordSet = true)
        env.backend.addWatch("xpub" + "C".repeat(40))
        val s = env.services
        val p = planner(env.backend)
        val services = Services(s.wallets, s.gate, s.backup, s.addresses, s.history, p, s.lock, s.words, s.seals, s.secrets, s.clock)
        services.net = net
        return SendViewModel(services, env.settings) to p
    }

    private val goodAddress = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT"

    private fun SendViewModel.fill(input: String = goodAddress) { setInput(input); setAmount("0.001") }

    @Test
    fun `a resumed request for a payment the host is not told of returns to the review for the tick, and no answer is counted before it`() {
        val (v, p) = vm()
        v.fill(); v.send()
        val quote = v.state.quote!!.copy(hostNotTold = true)
        v.cancel()
        p.waiting = quote
        val answer = AnimatedQr.frames(ByteArray(2000) { it.toByte() }, 300)
        assertTrue(v.openWaiting(answer[0]))
        assertEquals(SendPhase.CONFIRM, v.state.phase, "the review with its tick comes back first")
        assertFalse(v.state.hostNotToldTick)
        assertEquals(0, v.state.answerHave, "the frame scanned now is not counted")
        v.confirm()
        assertEquals(SendPhase.CONFIRM, v.state.phase)
        assertEquals(SendError.HOST_NOT_TOLD_UNTICKED, v.state.error)
        v.setHostNotToldTick(true)
        v.confirm()
        assertEquals(SendPhase.REQUEST, v.state.phase)
        // the tick is checked again at every answer frame: unticking stops the collection
        v.setHostNotToldTick(false)
        v.answerFrame(answer[0])
        assertEquals(SendError.HOST_NOT_TOLD_UNTICKED, v.state.error)
        assertEquals(0, v.state.answerHave)
        assertTrue(p.seen.isEmpty(), "the signer's answer was never submitted")
        v.setHostNotToldTick(true)
        v.answerFrame(answer[0])
        assertEquals(1, v.state.answerHave)
    }

    @Test
    fun `a resumed request for an ordinary payment goes straight to the request loop`() {
        val (v, p) = vm()
        v.fill(); v.send()
        val quote = v.state.quote!!
        v.cancel()
        p.waiting = quote
        assertTrue(v.openWaiting(AnimatedQr.frames(ByteArray(2000) { it.toByte() }, 300)[0]))
        assertEquals(SendPhase.REQUEST, v.state.phase)
    }

    @Test
    fun `the review comes first, then the request loop, then the answer is collected and sent`() {
        val (v, p) = vm()
        v.fill(); v.send()
        assertEquals(SendPhase.CONFIRM, v.state.phase)
        assertTrue(v.state.frames.isEmpty(), "no request is shown before the review is confirmed")
        v.confirm()
        assertEquals(SendPhase.REQUEST, v.state.phase)
        assertEquals(p.frames, v.state.frames)
        assertEquals("1/${p.frames.size}", v.state.frameLabel)
        p.answers += SendResult.Sent("ab".repeat(32), judged = true)
        val answer = AnimatedQr.frames(ByteArray(2000) { it.toByte() }, 300)
        assertTrue(answer.size > 3)
        answer.dropLast(1).forEachIndexed { i, f ->
            v.answerFrame(f)
            assertEquals(i + 1, v.state.answerHave)
            assertEquals(answer.size, v.state.answerTotal)
            assertEquals(SendPhase.REQUEST, v.state.phase)
        }
        v.answerFrame(answer.last())
        assertEquals(SendPhase.DONE, v.state.phase)
        assertEquals(SendOutcome.SENT, v.state.outcome)
        assertEquals(1, p.seen.size)
    }

    @Test
    fun `a one-source level 3 review needs the tick before the request, and the tick goes with the answer`() {
        val (v, p) = vm()
        p.prepared = { Prepared.Ready(p.inner.prepare("w1", goodAddress, 100_000).let { (it as Prepared.Ready).quote.copy(oneSourceOnly = true) }) }
        v.fill(); v.send()
        assertEquals(SendPhase.CONFIRM, v.state.phase)
        assertTrue(v.state.quote!!.oneSourceOnly)
        v.confirm()
        assertEquals(SendPhase.CONFIRM, v.state.phase, "not ticked: the review stays")
        assertEquals(SendError.ONE_SOURCE_UNTICKED, v.state.error)
        v.send()
        v.setOneSourceTick(true)
        v.confirm()
        assertEquals(SendPhase.REQUEST, v.state.phase)
        p.answers += SendResult.Sent("ab".repeat(32), judged = true)
        AnimatedQr.frames("answer".toByteArray()).forEach { v.answerFrame(it) }
        assertEquals(SendPhase.DONE, v.state.phase)
        assertEquals(listOf(true), p.ticks, "the spender was handed the tick")
    }

    @Test
    fun `an answer that does not match stays on the request, says why, and can be scanned again`() {
        val (v, p) = vm()
        v.fill(); v.send(); v.confirm()
        p.answers += SendResult.BadAnswer(SignerProblem.SIGNATURE_COUNT)
        p.answers += SendResult.Sent("cd".repeat(32), judged = true)
        AnimatedQr.frames("answer one".toByteArray()).forEach { v.answerFrame(it) }
        assertEquals(SendPhase.REQUEST, v.state.phase)
        assertEquals(SendError.ANSWER_BAD, v.state.error)
        assertEquals(SignerProblem.SIGNATURE_COUNT, v.state.answerProblem)
        assertEquals(0, v.state.answerHave)
        assertEquals(p.frames, v.state.frames, "the same request is still on screen")
        AnimatedQr.frames("answer two".toByteArray()).forEach { v.answerFrame(it) }
        assertEquals(SendPhase.DONE, v.state.phase)
        assertNull(v.state.error)
        assertEquals(listOf("answer one", "answer two"), p.seen)
    }

    @Test
    fun `frames of two answers, a broken frame and a stray code`() {
        val (v, p) = vm()
        v.fill(); v.send(); v.confirm()
        val a = AnimatedQr.frames(ByteArray(900) { 1 }, 300)
        val b = AnimatedQr.frames(ByteArray(900) { 2 }, 300)
        v.answerFrame("https://example.com")
        assertNull(v.state.error, "a code of another kind is ignored")
        v.answerFrame(a[0])
        v.answerFrame(b[1])
        assertEquals(SendError.FRAME_BAD, v.state.error)
        assertEquals(AnimatedQr.Problem.MIXED, v.state.frameProblem)
        assertEquals(0, v.state.answerHave)
        v.answerFrame(a[1].dropLast(1) + "?")
        assertEquals(AnimatedQr.Problem.BAD_FRAME, v.state.frameProblem)
        p.answers += SendResult.Stale
        a.reversed().forEach { v.answerFrame(it) }
        assertEquals(1, p.seen.size, "out of order is fine")
        assertEquals(SendError.STALE, v.state.error)
        assertEquals(SendPhase.EDIT, v.state.phase, "a review that went stale starts over")
    }

    @Test
    fun `a payment to a script the host chose needs its second confirm before the request`() {
        val (v, _) = vm()
        v.fill("ann@script.test"); v.send()
        assertEquals(SendPhase.CONFIRM, v.state.phase)
        v.confirm()
        assertEquals(SendPhase.CONFIRM_SCRIPTS, v.state.phase)
        v.answerFrame(AnimatedQr.frames("x".toByteArray()).first())
        assertEquals(0, v.state.answerHave, "nothing is collected before the request is shown")
        v.confirmScripts()
        assertEquals(SendPhase.REQUEST, v.state.phase)
    }

    @Test
    fun `coins left out, a request too big, and cancelling from the loop`() {
        val (v, p) = vm()
        val skipped = listOf(SkippedCoin("aa".repeat(32), 1, 5_000, SkipReason.PARENT_TOO_BIG, 9_000))
        p.prepared = { Prepared.SignerParents(skipped) }
        v.fill(); v.send()
        assertEquals(SendError.SIGNER_PARENTS, v.state.error)
        assertEquals(skipped, v.state.skipped)
        p.prepared = { Prepared.RequestTooBig(72, 60) }
        v.send()
        assertEquals(SendError.REQUEST_TOO_BIG, v.state.error)
        assertEquals(72, v.state.tooBigFrames)
        p.prepared = null
        v.send(); v.confirm()
        assertEquals(SendPhase.REQUEST, v.state.phase)
        v.answerFrame(AnimatedQr.frames(ByteArray(900) { 1 }, 300)[0])
        assertEquals(1, v.state.answerHave)
        v.cancel()
        assertEquals(SendPhase.EDIT, v.state.phase)
        assertEquals(0, v.state.answerHave)
        assertTrue(v.state.frames.isEmpty())
    }

    @Test
    fun `offline, planning a level 3 send asks to go online first and plans nothing until the user agrees`() {
        net = NetworkSession()
        val (v, p) = vm()
        var planned = 0
        p.prepared = { planned++; Prepared.Insufficient(0, 1) }
        v.fill(); v.send()
        assertNotNull(net.state.prompt, "Go online?")
        assertEquals(0, planned)
        assertEquals(SendPhase.EDIT, v.state.phase)
        net.accept()
        assertEquals(1, planned, "after yes the same send carries on")
    }

    @Test
    fun `offline, a complete answer waits for the question and is not checked or sent until the user agrees`() {
        val (v, p) = vm()
        v.fill(); v.send(); v.confirm()
        net.goOffline()
        p.answers += SendResult.Sent("ab".repeat(32), judged = true)
        AnimatedQr.frames("the answer".toByteArray()).forEach { v.answerFrame(it) }
        assertNotNull(net.state.prompt, "Go online?")
        assertTrue(p.seen.isEmpty(), "nothing was checked or sent")
        assertEquals(SendPhase.REQUEST, v.state.phase)
        net.accept()
        assertEquals(1, p.seen.size)
        assertEquals(SendPhase.DONE, v.state.phase)
    }
}
