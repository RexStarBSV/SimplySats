// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.radio.RadioReading
import io.github.rexstarbsv.simplysats.core.radio.RadioSettings
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.send.SelectionSecrets
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The fixes from the spending-path review: level 2 review rows, radio values, absence, the broadcast race, a stale check. */
class SpendingReviewFixesTest {
    private fun paper(block: (SendFlowRig) -> Unit) =
        SendFlowRig(account = Keygen.account(PHRASE_12, ""), level = ColdLevel.TWO).use(block)

    private fun SendFlowRig.sign(quote: io.github.rexstarbsv.simplysats.core.model.Quote) =
        spender.sign("w1", quote, PHRASE_12.toCharArray(), CharArray(0))

    // ---- M1 -------------------------------------------------------------------------------------------------------

    @Test
    fun `the level 2 quote carries the same fee, change, seals and total as the level 1 confirm for the same plan`() {
        val account = Keygen.account(PHRASE_12, "")
        val one = SendFlowRig(account = account, level = ColdLevel.ONE)
        val two = SendFlowRig(account = account, level = ColdLevel.TWO)
        one.use { a -> two.use { b ->
            for (r in listOf(a, b)) { r.fund(0, 1_000_000); r.fund(1, 500_000) }
            // an amount that leaves a remainder too small to be change, so the fee line shows what went to it
            for (sats in listOf(200_000L, 1_499_700L)) {
                val q1 = a.ready(sats)
                val q2 = b.ready(sats)
                assertEquals(q1, q2, "the same figures at both levels")
                assertTrue(q2.fee > 0)
                assertEquals(q2.outputs.sumOf { it.sats } + q2.fee, q2.total)
            }
            val q = b.ready(200_000)
            assertNotNull(q.change)
            assertNotNull(q.change!!.seal, "the change is shown with its seal")
            assertTrue(q.outputs.all { it.seal != null })
        } }
    }

    // ---- S2 -------------------------------------------------------------------------------------------------------

    @Test
    fun `wifi_on counts as on only for 1 and 2, and an unknown value counts as on`() {
        val expect = mapOf(0 to false, 1 to true, 2 to true, 3 to false, 4 to true, -1 to true, 99 to true)
        for ((v, on) in expect) assertEquals(on, RadioSettings.wifiOn(v), "wifi_on=$v")
        assertTrue(RadioSettings.wifiOn(null), "unreadable counts as on")
    }

    @Test
    fun `bluetooth_on counts as on for 1, and for 2 only while flight mode is off`() {
        for (flight in listOf(false, true)) {
            assertFalse(RadioSettings.bluetoothOn(0, flight), "0, flight=$flight")
            assertTrue(RadioSettings.bluetoothOn(1, flight), "1, flight=$flight")
            assertEquals(!flight, RadioSettings.bluetoothOn(2, flight), "2, flight=$flight")
            assertTrue(RadioSettings.bluetoothOn(3, flight), "unknown 3, flight=$flight")
            assertTrue(RadioSettings.bluetoothOn(-1, flight), "unknown -1, flight=$flight")
            assertTrue(RadioSettings.bluetoothOn(null, flight), "unreadable, flight=$flight")
        }
    }

    @Test
    fun `a phone in flight mode that had wifi and bluetooth on reads quiet (wifi_on 3, bluetooth_on 2)`() {
        val flight = true
        val reading = RadioReading(flight, RadioSettings.wifiOn(3), RadioSettings.bluetoothOn(2, flight))
        assertTrue(reading.quiet)
        val notFlight = RadioReading(false, RadioSettings.wifiOn(1), RadioSettings.bluetoothOn(2, false))
        assertFalse(notFlight.quiet)
    }

    // ---- S3 -------------------------------------------------------------------------------------------------------

    @Test
    fun `a signed payment is kept through an absence of up to 5 minutes, and dropped after it`() = paper { r ->
        r.fund(0, 1_000_000)
        val txid = assertIs<PaperSignResult.Signed>(r.sign(r.ready(200_000))).txid
        r.spender.keepThroughAbsence("w1")
        r.lr.now += WalletSpender.ABSENCE_MS - 1
        assertEquals(txid, r.spender.signedTxid("w1"), "back inside 5 minutes: the same signed payment, no words typed")
        r.radios.set(wifi = true)
        assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
        r.radios.set(wifi = false)

        paper { q ->
            q.fund(0, 1_000_000)
            assertIs<PaperSignResult.Signed>(q.sign(q.ready(200_000)))
            q.spender.keepThroughAbsence("w1")
            q.lr.now += WalletSpender.ABSENCE_MS + 1
            assertNull(q.spender.signedTxid("w1"))
            assertFalse(q.spender.hasSigned("w1"))
            assertTrue(q.ledger.pending().isEmpty(), "past the limit the coins are given back")
            assertTrue(q.spender.maxSendable("w1") > 0)
        }
    }

    @Test
    fun `the view model keeps a signed payment through a short absence and holds no secret meanwhile`() {
        PaperVmRig().use { rig ->
            rig.review()
            rig.radios.set(flightMode = true, wifi = false, bluetooth = false)
            rig.vm.paperNext()
            rig.typeWords()
            rig.vm.signPaper()
            assertEquals(SendPhase.SIGNED, rig.vm.state.phase)
            val txid = rig.vm.state.txid
            rig.vm.wipe()                      // the app went to the background
            assertTrue(rig.services.paper.hasSigned("w1"))
            val back = SendViewModel(rig.services, SettingsViewModel(rig.services))
            assertEquals(SendPhase.SIGNED, back.state.phase)
            assertEquals(txid, back.state.txid)
            assertEquals(0, back.state.paperFilled, "no word is kept")
            // any other step is dropped by wipe
            back.cancel()
            assertFalse(rig.services.paper.hasSigned("w1"))
        }
    }

    // ---- N2 -------------------------------------------------------------------------------------------------------

    @Test
    fun `a discard while the broadcast starts cannot release the reservation (marked in flight first)`() = paper { r ->
        r.fund(0, 1_000_000)
        assertIs<PaperSignResult.Signed>(r.sign(r.ready(200_000)))
        r.radios.set(wifi = true)
        // the discard lands in the gap that used to exist, while the radios are read at the start of the broadcast
        r.radios.onRead = { r.spender.discard("w1"); r.radios.onRead = {} }
        assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
        assertEquals(1, r.sentTxs.size)
        assertEquals(1, r.ledger.pending().size, "the reservation is still held for the payment that went out")
    }

    @Test
    fun `a discard during the broadcast is ignored, and the payment goes out`() = paper { r ->
        r.fund(0, 1_000_000)
        assertIs<PaperSignResult.Signed>(r.sign(r.ready(200_000)))
        r.radios.set(wifi = true)
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val rig2 = r
        r.radios.onRead = { rig2.radios.onRead = {}; inside.countDown(); release.await(10, TimeUnit.SECONDS) }
        var result: SendResult? = null
        val t = thread { result = r.spender.broadcast("w1") }
        assertTrue(inside.await(10, TimeUnit.SECONDS))
        r.spender.discard("w1")
        release.countDown()
        t.join(20_000)
        assertIs<SendResult.Sent>(result)
        assertEquals(1, r.ledger.pending().size)
    }

    // ---- N3 -------------------------------------------------------------------------------------------------------

    @Test
    fun `the copy of the selection secret used for planning is wiped after use`() {
        val copies = ArrayList<ByteArray>()
        val secrets = object : SelectionSecrets() {
            override fun of(walletId: String): ByteArray = ByteArray(32) { (it + 1).toByte() }.also { copies += it }
        }
        SendFlowRig().use { r ->
            val spender = WalletSpender(
                { r.info }, { r.ledger }, { r.lr.xpub }, r.accounts, { tx, coins -> r.broadcaster.send(tx, coins) },
                r.seals, r.addressVersion, secrets, clock = { r.lr.now },
            )
            r.fund(0, 1_000_000)
            assertIs<Prepared.Ready>(spender.prepare("w1", r.outside, 100_000))
            assertTrue(copies.isNotEmpty())
            assertTrue(copies.all { c -> c.all { it == 0.toByte() } }, "every copy is wiped")
        }
    }

    // ---- N4 -------------------------------------------------------------------------------------------------------

    @Test
    fun `a held payment whose second-operator answer is over 30 minutes old is checked again before it is broadcast`() = paper { r ->
        r.fund(0, 1_000_000)
        assertIs<PaperSignResult.Signed>(r.sign(r.ready(200_000)))
        r.lr.now += WalletSpender.PAPER_MAX_REVIEW_MS + 1
        r.radios.set(wifi = true)
        assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
        assertEquals(listOf("check", "check", "broadcast"), r.events, "asked again first")
    }

    @Test
    fun `a fresh answer is not asked again`() = paper { r ->
        r.fund(0, 1_000_000)
        assertIs<PaperSignResult.Signed>(r.sign(r.ready(200_000)))
        r.lr.now += WalletSpender.PAPER_MAX_REVIEW_MS - 1
        r.radios.set(wifi = true)
        assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
        assertEquals(listOf("check", "broadcast"), r.events)
    }

    @Test
    fun `an old answer re-asked that now says spent refuses the broadcast and gives the coins back`() = paper { r ->
        r.fund(0, 1_000_000)
        val quote = r.ready(200_000)
        assertIs<PaperSignResult.Signed>(r.sign(quote))
        val ask = r.ledger.address(0, 0)
        r.lr.now += WalletSpender.PAPER_MAX_REVIEW_MS + 1
        r.radios.set(wifi = true)
        // the second operator now lists the coin as spent (nothing unspent at the address)
        val second = r.secondHost(ask)
        r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == second) io.github.rexstarbsv.simplysats.core.electrum.Reply.Result("[]") else null }
        assertEquals(SendResult.Refused, r.spender.broadcast("w1"))
        assertTrue(r.sentTxs.isEmpty(), "nothing was broadcast")
        assertFalse(r.spender.hasSigned("w1"))
        assertTrue(r.ledger.pending().isEmpty())
    }
}
