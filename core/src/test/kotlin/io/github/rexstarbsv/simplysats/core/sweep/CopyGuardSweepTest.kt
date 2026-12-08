// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.guard.CopyVerdict
import io.github.rexstarbsv.simplysats.core.guard.CopyWhy
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A copy found out after a sweep or an import was prepared still sends nothing, and lets go of the keys. */
class CopyGuardSweepTest {
    private val cloner = CopyVerdict(setOf(CopyWhy.PROCESS))
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun rig(block: (SweepRig) -> Unit) = SweepRig().use(block)

    @Test
    fun `a sweep that was ready sends nothing once the copy is flagged and drops the key`() = rig { s ->
        val key = s.key(5)
        val sc = s.script(s.pubs(key, true)[0])
        s.payAll(sc to 30_000L)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true))
        vm.lookup()
        assertEquals(SweepPhase.REVIEW, vm.state.phase)
        s.services.copy = cloner
        vm.confirm()
        assertEquals(SweepError.COPY_REFUSED, vm.state.error)
        assertEquals(SweepPhase.INPUT, vm.state.phase)
        assertNull(vm.keyBytes)
        assertNull(s.sent())
        vm.retry()
        assertNull(s.sent())
    }

    @Test
    fun `an import that was scanned sends nothing once the copy is flagged, and scan and scan deeper are refused`() = rig { s ->
        val std = ImportKeys.account(ImportKeys.parse("$words:m/44'/145'/0':"), true)
        s.payAll(TxBuilder.p2pkhScript(std.child(0).child(3).pubKey) to 50_000L)
        val vm = s.importVm()
        vm.setBox(words); vm.read(); vm.scan()
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertTrue(vm.keysHeld)
        s.services.copy = cloner
        vm.scanDeeper()
        assertEquals(SweepError.COPY_REFUSED, vm.state.error)
        assertEquals(ImportPhase.INPUT, vm.state.phase)
        assertTrue(!vm.keysHeld)
        vm.confirm(); vm.scan()
        assertNull(s.sent())
    }

    @Test
    fun `reading the words for an import is refused before anything is scanned`() = rig { s ->
        s.services.copy = cloner
        val vm = s.importVm()
        vm.setBox(words); vm.read(); vm.scan()
        assertEquals("", vm.state.box)
        assertEquals(SweepError.COPY_REFUSED, vm.state.error)
        assertTrue(s.r.rig.requests.isEmpty())
    }
}
