// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestoreDeadlineTest {
    private val receive = Sample.receive(260)
    private val change = Sample.change(160)
    private val slow = Behavior { _, _, _ -> Reply.Delay(300) }

    private fun used(r: Int, c: Int) = World().also { w ->
        receive.take(r).forEach { w.pay(it, 1_000, 1) }
        change.take(c).forEach { w.pay(it, 1_000, 1) }
    }.seal()

    private fun restore(rig: Rig, purpose: Purpose): Pair<ChainScan, ChainScan> {
        val source = ElectrumAddressSource(rig.engine, purpose)
        source.beginPass()
        try {
            val scan = RestoreScan(source.lookups())
            return scan.scanChain { receive[it] } to scan.scanChain { change[it] }
        } finally {
            source.endPass()
        }
    }

    private fun slowRig(w: World, config: EngineConfig = EngineConfig()) =
        Rig(w, (0 until 3).associateWith { slow }, withChecker = false, engineConfig = config)

    @Test
    fun `a restore of 200 receive and 100 change addresses over a slow route completes past the engine deadline`() {
        val rig = slowRig(used(200, 100))
        val (r, c) = restore(rig, Purpose.RESTORE)
        assertTrue(r.complete && c.complete, "the restore was cut off")
        assertEquals(199, r.lastUsed)
        assertEquals(99, c.lastUsed)
        assertTrue(rig.clock.ms > EngineConfig().passDeadlineMs, "the run was too short to cross the routine deadline: ${rig.clock.ms}")
    }

    @Test
    fun `an import has no pass deadline either, and a routine pass still has one`() {
        val config = EngineConfig(passDeadlineMs = 60_000)
        val w = used(40, 0)
        val imported = restore(slowRig(w, config), Purpose.SWEEP_IMPORT)
        assertTrue(imported.first.complete)
        assertEquals(39, imported.first.lastUsed)
        val routine = restore(slowRig(w, config), Purpose.ROUTINE)
        assertFalse(routine.first.complete, "a routine pass ran past its deadline")
    }
}
