// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.ReceiveGuard
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The gap guard: no receive address above the highest index a proven payment used, plus 20, whatever the scan says and
 * whatever is tapped. Reported payments, invented ones included, never move the proven depth.
 */
class ReceiveGuardTest {

    @Test
    fun `one gap constant`() {
        assertEquals(20, Keygen.GAP_LIMIT)
        assertEquals(Keygen.GAP_LIMIT, ReceiveGuard.LIMIT)
        assertEquals(15, ReceiveGuard.WARN_AT)
        assertTrue(Keygen.PATH_LINE.contains("gap ${Keygen.GAP_LIMIT}"))
    }

    @Test
    fun `home keeps one address until it is paid, new address moves on by one, warns at 15 and stops at 20`() {
        var cursor = 0L
        var view = ReceiveGuard.view(-1, -1, cursor)
        assertEquals(0L, view.index)
        assertEquals(1, view.outstanding)
        assertFalse(view.warn); assertFalse(view.stopped)
        // No tap, no payment: the same address however often it is asked.
        repeat(5) { assertEquals(0L, ReceiveGuard.view(-1, -1, cursor).index) }
        val taps = ArrayList<Long>()
        while (true) {
            val next = ReceiveGuard.next(view) ?: break
            cursor = next
            view = ReceiveGuard.view(-1, -1, cursor)
            taps += view.index
            assertEquals(view.index + 1, view.outstanding.toLong())
            // Warn from 15 outstanding, with the number left, until the stop.
            assertEquals(view.outstanding in 15..19, view.warn, "outstanding ${view.outstanding}")
            if (view.outstanding == 15) assertEquals(5, view.remaining)
        }
        assertEquals(19L, view.index)                                       // 20 addresses out: 0 to 19
        assertEquals(20, view.outstanding)
        assertTrue(view.stopped); assertFalse(view.warn)
        assertEquals(19, taps.size)
        assertNull(ReceiveGuard.next(view))
        assertEquals((0L..19L).toList(), view.outstandingIndices.toList())
        // Paid and proven: the proven depth moves, the screen moves on, and the limit moves with it.
        val paid = ReceiveGuard.view(5, 5, 19)
        assertEquals(19L, paid.index)
        assertEquals(14, paid.outstanding)                                  // 6 to 19: room again
        assertFalse(paid.stopped); assertFalse(paid.warn)
        val onward = ReceiveGuard.view(5, 5, ReceiveGuard.next(paid)!!)
        assertEquals(20L, onward.index)
        assertEquals(15, onward.outstanding)                                // 6 to 20
        assertTrue(onward.warn)
        assertEquals(5, onward.remaining)
    }

    @Test
    fun `an address seen paid and not proven moves home on, and past the limit it says the address may have been used`() {
        // Reported at 3: the address shown is 4, and it is not past the limit.
        val v = ReceiveGuard.view(-1, 3, 0)
        assertEquals(4L, v.index)
        assertFalse(v.mayHaveBeenUsed)
        // Invented payments to everything up to 40: the screen stays at 19, and says so.
        val invented = ReceiveGuard.view(-1, 40, 0)
        assertEquals(19L, invented.index)
        assertTrue(invented.mayHaveBeenUsed)
        assertTrue(invented.stopped)
        assertEquals(-1L, invented.provenUsed)
    }

    @Test
    fun `the lowest unused change index is always taken`() {
        assertEquals(0L, ReceiveGuard.lowestUnusedChange(emptySet()))
        assertEquals(1L, ReceiveGuard.lowestUnusedChange(setOf(0L)))
        assertEquals(1L, ReceiveGuard.lowestUnusedChange(setOf(0L, 2L, 3L)))          // a hole is filled first
        assertEquals(4L, ReceiveGuard.lowestUnusedChange(setOf(0L, 1L, 2L, 3L)))
        assertEquals(1L, ReceiveGuard.lowestUnusedChange(setOf(5L, 0L)))
    }

    @Test
    fun `property - the address shown never exceeds the proven depth plus 20 under any taps and scan results`() {
        for (seed in 1L..40L) {
            val random = Random(seed)
            var proven = -1L
            var seen = -1L
            var cursor = 0L
            fun check(why: String) {
                val v = ReceiveGuard.view(proven, seen, cursor)
                assertTrue(v.index <= proven + Keygen.GAP_LIMIT, "$why: ${v.index} over ${proven + Keygen.GAP_LIMIT}")
                assertTrue(v.index >= proven + 1, why)
                assertTrue(v.outstanding in 1..Keygen.GAP_LIMIT, "$why: outstanding ${v.outstanding}")
                assertEquals(v.outstanding in 15 until 20, v.warn, why)
                assertEquals(v.outstanding == 20, v.stopped, why)
                assertEquals(v.stopped, ReceiveGuard.next(v) == null, why)
                assertEquals(v.outstanding, v.outstandingIndices.count(), why)
                assertTrue(v.outstandingIndices.all { it in 0..proven + Keygen.GAP_LIMIT }, why)
            }
            repeat(3_000) { step ->
                val before = ReceiveGuard.view(proven, seen, cursor)
                when (random.nextInt(6)) {
                    0, 1 -> ReceiveGuard.next(before)?.let { cursor = it }                       // a tap
                    2 -> proven += random.nextInt(4)                                           // a proven payment
                    3 -> seen = random.nextInt(80) - 1L                                        // reported payments, invented ones too
                    4 -> seen = proven + random.nextInt(60)                                    // invented ones past the depth
                    else -> if (random.nextInt(50) == 0) { proven = -1; seen = -1; cursor = 0 } // a state lost: rebuilt from nothing
                }
                cursor = maxOf(cursor, ReceiveGuard.view(proven, seen, cursor).index.coerceAtMost(proven + Keygen.GAP_LIMIT))
                check("seed $seed step $step")
            }
        }
    }

    @Test
    fun `invented unmined payments never move the depth or let a tap past the limit`() = LedgerRig().use { r ->
        // Every receive address is claimed paid, unmined, by an invention; nothing is proven.
        val invented = HashMap<String, Tx>()
        val scripts = (0L..60L).associate { ChainRig.scripthashOf(r.script(0, it)) to r.script(0, it) }
        r.rig.lie = { m, p, _ ->
            val sh = p.firstOrNull() as? String
            if (m == ChainRig.HISTORY && sh != null && sh in scripts) {
                val fake = invented.getOrPut(sh) { payment(70_000 + invented.size, listOf(scripts.getValue(sh) to 1L)).also { r.rig.add(it) } }
                Reply.Result("""[{"height":0,"tx_hash":"${fake.txidHex()}"}]""")
            } else null
        }
        val ledger = r.ledger()
        var taps = 0
        repeat(80) {
            ledger.refresh()
            val v = ledger.snapshot().receive
            assertEquals(-1L, v.provenUsed)
            assertTrue(v.index <= 19, "shown ${v.index}")
            if (ledger.newAddress()) taps++
            assertTrue(ledger.snapshot().receive.index <= 19)
        }
        val v = ledger.snapshot().receive
        assertEquals(19L, v.index)
        assertTrue(v.stopped)
        assertTrue(v.mayHaveBeenUsed)                                       // the address on screen may already have been used
        assertEquals(0L, ledger.snapshot().proven)
        assertTrue(ledger.snapshot().reported > 0)
        assertFalse(ledger.newAddress())
        assertTrue(taps <= 19)
    }

    @Test
    fun `change takes the lowest unused index, mempool use counted`() = LedgerRig().use { r ->
        r.pay(1, 0, 1_000, mine = true)
        r.pay(1, 2, 1_000, mine = false)
        val ledger = r.ledger()
        ledger.refresh()
        assertEquals(1L, ledger.changeIndex())
        r.pay(1, 1, 1_000, mine = false)
        ledger.refresh()
        assertEquals(3L, ledger.changeIndex())
    }

    @Test
    fun `the screens read the guard through the hub - warning at 15, stop at 20 with the list, no new address after`() = LedgerRig().use { r ->
        val inkan = InkanSealProvider()
        val seals = object : SealProvider by inkan {                          // regtest addresses: the real seals take mainnet ones
            override fun address(address: String) = Seal("address", Hex.encode(Merkle.sha256d(address.toByteArray())))
        }
        val info = WalletInfo("w1", "Test", ColdLevel.THREE, seals.wallet(r.account.pubKey), true, true, 0, false)
        val hub = LedgerHub({ listOf(info) }, { r.xpub }, seals, r.store) { id, _ -> r.ledger(id) }
        assertEquals(r.address(0, 0), hub.receiveAddress("w1")!!.address)
        for (i in 1..14) assertEquals(r.address(0, i.toLong()), hub.nextAddress("w1")!!.address)
        val warn = hub.gap("w1")
        assertEquals(15, warn.unusedOut); assertEquals(5, warn.remaining); assertTrue(warn.warn); assertFalse(warn.stopped)
        for (i in 15..19) assertNotNull(hub.nextAddress("w1"))
        val stop = hub.gap("w1")
        assertTrue(stop.stopped); assertFalse(stop.warn); assertEquals(0, stop.remaining)
        assertNull(hub.nextAddress("w1"))
        assertEquals((0L..19L).map { r.address(0, it) }, hub.outstanding("w1").map { it.address })
        // Reuse one of them: paid and proven, the limit moves with the proven depth.
        r.pay(0, 7, 9_000, mine = true)
        hub.refresh("w1")
        val moved = hub.gap("w1")
        assertFalse(moved.stopped)
        assertEquals(12, moved.unusedOut)                                   // 8 through 19
        assertEquals(r.address(0, 20), hub.nextAddress("w1")!!.address)
        assertEquals(9_000L, hub.balance("w1")!!.proven)
    }
}
