// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RestoreProgressTest {
    @Test
    fun `the restore scan reports the addresses it has read after every batch, never fewer than before, ending at what it scanned`() {
        val addrs = Sample.receive(120)
        val w = World()
        w.pay(addrs[3], 1000, 100)
        w.pay(addrs[30], 1000, 100)
        w.seal()
        val rig = Rig(w, withChecker = false)
        val heard = ArrayList<Int>()
        val scan = RestoreScan(rig.engine).scanChain({ heard += it }) { addrs[it] }
        assertTrue(scan.complete)
        assertTrue(heard.size >= 2, "a batch for the first window and one more after the use at 30: $heard")
        assertEquals(heard.sorted(), heard, "monotonic")
        assertEquals(heard.toSet().size, heard.size, "each batch is new addresses")
        assertEquals(scan.scanned, heard.last())
    }

    @Test
    fun `a scan that stops incomplete reports only what it read`() {
        val addrs = Sample.receive(80)
        val w = World()
        w.pay(addrs[2], 1000, 100)
        w.seal()
        val rig = Rig(w, withChecker = false)
        rig.net.unreachable += "op2.invalid"
        val heard = ArrayList<Int>()
        val scan = RestoreScan(rig.engine).scanChain({ heard += it }) { addrs[it] }
        assertEquals(false, scan.complete)
        assertEquals(emptyList(), heard.toList(), "nothing was read, so nothing is claimed")
    }
}
