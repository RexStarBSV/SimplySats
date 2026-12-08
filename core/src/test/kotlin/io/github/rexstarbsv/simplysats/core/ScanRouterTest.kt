// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.SendPlanner
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.QuoteOutput
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.ScanClassifier
import io.github.rexstarbsv.simplysats.core.vm.ScanReject
import io.github.rexstarbsv.simplysats.core.vm.ScanRoute
import io.github.rexstarbsv.simplysats.core.vm.ScanRouter
import io.github.rexstarbsv.simplysats.core.vm.Scanned
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanRouterTest {
    @kotlin.test.BeforeTest
    fun on() { io.github.rexstarbsv.simplysats.core.signer.Level3.enabled = true }

    @kotlin.test.AfterTest
    fun off() { io.github.rexstarbsv.simplysats.core.signer.Level3.enabled = false }

    private val address = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"
    private val wif = "KwDiBf89QgGbjEhKnhXJuH7LrciVrZi3qYjgd9M7rFU73sVHnoWn"
    private val bip38 = "6PRVWUbkzzsbcVac2qwfssoUJAN1Xhrg6bNk8J7Nzm5H7kxEbn2Nh2ZoGg"
    private val frames = AnimatedQr.frames(ByteArray(2_000) { it.toByte() })

    @Test
    fun `an address and a link are payments`() {
        assertIs<Scanned.Pay>(ScanClassifier.classify(address))
        assertIs<Scanned.Pay>(ScanClassifier.classify("  bitcoin:$address?amount=0.01 "))
        assertIs<Scanned.Pay>(ScanClassifier.classify("bitcoin:$address"))
    }

    @Test
    fun `a paper key is a WIF or a BIP 38 key`() {
        assertIs<Scanned.PaperKey>(ScanClassifier.classify(wif))
        assertIs<Scanned.PaperKey>(ScanClassifier.classify(bip38))
    }

    @Test
    fun `a signer frame is a frame`() {
        assertIs<Scanned.SignerFrame>(ScanClassifier.classify(frames[0]))
    }

    @Test
    fun `anything else is not recognised`() {
        val bad = address.dropLast(1) + (if (address.last() == '2') '3' else '2')
        val xpub = Bip32.fromSeed(ByteArray(32) { 3 }).derivePath(listOf(44 + Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED)).xpub()
        for (t in listOf("", "  ", "hello", "bitcoin:$bad", "bitcoin:", bad, "me@example.com", xpub, "https://example.com", "6P" + "1".repeat(56), AnimatedQr.PREFIX + "|x")) {
            assertEquals(Scanned.Other, ScanClassifier.classify(t), t)
        }
        assertEquals(Scanned.Other, ScanClassifier.classify("mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn"), "a testnet address is not BSV mainnet")
        assertEquals(Scanned.Other, ScanClassifier.classify(address.repeat(300)))
    }

    private fun env() = TestEnv(seeded = 2)

    private fun router(env: TestEnv, planner: SendPlanner = env.backend): Triple<ScanRouter, SendViewModel, SweepViewModel> {
        val services = Services(env.backend, env.backend, env.backend, env.backend, env.backend, planner, env.lock, SampleWordList(), env.seals, secrets = env.backend) { env.now }
        val send = SendViewModel(services, env.settings)
        val sweep = SweepViewModel(services)
        return Triple(ScanRouter({ send }, { sweep }), send, sweep)
    }

    @Test
    fun `an address or link opens Send filled in, a key opens Sweep`() {
        val env = env()
        val (r, send, sweep) = router(env)
        assertIs<ScanRoute.ToSend>(r.route("bitcoin:$address?amount=0.5"))
        assertEquals("bitcoin:$address?amount=0.5", send.state.input)
        assertEquals("0.50000000", send.state.amountText)
        assertIs<ScanRoute.ToSweep>(r.route(wif))
        assertEquals(wif, sweep.state.key)
        assertIs<ScanRoute.ToSweep>(r.route(bip38))
        assertEquals(bip38, sweep.state.key)
    }

    @Test
    fun `anything else says what it is not and changes nothing`() {
        val env = env()
        val (r, send, sweep) = router(env)
        val out = assertIs<ScanRoute.Rejected>(r.route("just some text"))
        assertEquals(ScanReject.NOT_RECOGNISED, out.why)
        assertEquals("", send.state.input)
        assertEquals("", sweep.state.key)
    }

    private fun waiting(env: TestEnv, quote: Quote?, frames: List<String>) = object : SendPlanner by env.backend {
        override fun waitingQuote(walletId: String): Quote? = quote
        override fun requestFrames(quote: Quote): List<String> = frames
    }

    @Test
    fun `a signer frame with no waiting send is refused plainly`() {
        val env = env()
        val (r, send, _) = router(env)
        val out = assertIs<ScanRoute.Rejected>(r.route(frames[0]))
        assertEquals(ScanReject.NO_WAITING_SEND, out.why)
        assertEquals(SendPhase.EDIT, send.state.phase)
    }

    @Test
    fun `a waiting send the host is not told of asks for its tick again before any answer is taken`() {
        val env = env()
        val quote = Quote(listOf(QuoteOutput(address, 100_000, env.seals.address(address))), 100, null, hostNotTold = true)
        val (r, send, _) = router(env, waiting(env, quote, listOf("request-frame")))
        assertIs<ScanRoute.ToSend>(r.route(frames[0]))
        assertEquals(SendPhase.CONFIRM, send.state.phase, "the review with its tick comes first")
        assertEquals(quote, send.state.quote)
        assertFalse(send.state.hostNotToldTick)
        assertFalse(send.state.answerScanning)
        assertEquals(0, send.state.answerHave, "the frame was not taken")
        send.confirm()
        assertEquals(SendPhase.CONFIRM, send.state.phase, "not ticked: no request, no answer")
        send.setHostNotToldTick(true)
        send.confirm()
        assertEquals(SendPhase.UNLOCK, send.state.phase, "ticked: the review goes on")
        // a new review needs the tick again: going back clears it
        send.cancel()
        assertFalse(send.state.hostNotToldTick)
        assertIs<ScanRoute.ToSend>(r.route(frames[0]))
        assertEquals(SendPhase.CONFIRM, send.state.phase)
    }

    @Test
    fun `a signer frame opens the waiting send and is counted`() {
        val env = env()
        val quote = Quote(listOf(QuoteOutput(address, 100_000, env.seals.address(address))), 100, null)
        val (r, send, _) = router(env, waiting(env, quote, listOf("request-frame")))
        assertIs<ScanRoute.ToSend>(r.route(frames[0]))
        assertEquals(SendPhase.REQUEST, send.state.phase)
        assertEquals(quote, send.state.quote)
        assertTrue(send.state.answerScanning)
        assertEquals(1, send.state.answerHave)
        assertEquals(frames.size, send.state.answerTotal)
        assertIs<ScanRoute.ToSend>(r.route(frames[1]))
        assertEquals(2, send.state.answerHave)
    }

    @Test
    fun `the Home strip keeps its camera and note in the view model`() {
        val env = env()
        val home = HomeViewModel(env.services, env.settings)
        assertFalse(home.state.scanOpen)
        home.openScan()
        assertTrue(home.state.scanOpen)
        home.closeScan()
        assertFalse(home.state.scanOpen)
        home.openScan()
        home.showScanRejected(ScanReject.NOT_RECOGNISED)
        assertFalse(home.state.scanOpen)
        assertEquals(ScanReject.NOT_RECOGNISED, home.state.scanRejected)
        home.dismissScanRejected()
        assertNull(home.state.scanRejected)
    }

    @Test
    fun `Watch a wallet reads an xpub from the camera into the field`() {
        val env = TestEnv()
        val s = env.setup
        s.scanXpub(true)
        assertFalse(s.state.scanningXpub, "only at the Watch step")
        s.chooseWatch()
        assertEquals(SetupStep.WATCH, s.state.step)
        s.scanXpub(true)
        assertTrue(s.state.scanningXpub)
        val xpub = Bip32.fromSeed(ByteArray(32) { 3 }).derivePath(listOf(44 + Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED)).xpub()
        s.scannedXpub(" $xpub\n")
        assertFalse(s.state.scanningXpub)
        assertEquals(xpub, s.state.xpub)
    }
}
