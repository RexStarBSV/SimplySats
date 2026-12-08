// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestoreBoundTest {
    private val invented = "ab".repeat(32)

    @Test
    fun `one operator inventing a use at every address ends the restore scan early, incomplete, blaming nobody`() {
        val addrs = Sample.receive(400)
        val w = World().seal()
        val liar = Behavior.only("blockchain.scripthash.get_history") { _, _ -> Reply.Result("""[{"tx_hash":"$invented","height":0}]""") }
        val rig = Rig(w, mapOf(1 to liar), withChecker = false)
        val scan = RestoreScan(rig.engine).scanChain { addrs[it] }
        assertFalse(scan.complete)
        assertTrue(scan.unproven)
        assertEquals(emptySet(), scan.disagreeing, "the honest operator is not blamed for leaving out what was invented")
        assertTrue(scan.scanned <= 60, "scanned ${scan.scanned}")
        assertTrue(rig.net.sent.size <= 400, "${rig.net.sent.size} requests")
    }

    @Test
    fun `a restore scan that is cancelled asks nothing more`() {
        val addrs = Sample.receive(100)
        val rig = Rig(World().also { it.pay(addrs[5], 1_000, 100) }.seal(), withChecker = false)
        var windows = 0
        val scan = RestoreScan(rig.engine).scanChain({ windows++ }, { windows >= 1 }) { addrs[it] }
        assertFalse(scan.complete)
        assertEquals(1, windows)
        assertEquals(20, scan.scanned)
    }

    @Test
    fun `a pass stops at its byte budget`() {
        val addrs = Sample.receive(40)
        val w = World()
        addrs.forEach { w.pay(it, 1_000, 100) }
        val rig = Rig(w.seal(), withChecker = false, engineConfig = EngineConfig(maxBytesPerPass = 300))
        val report = rig.engine.lookup(addrs, Purpose.ROUTINE)
        assertFalse(report.complete)
        assertTrue(report.answers.values.flatten().any { it is OperatorAnswer.Failed && it.reason == FailReason.LIMIT })
    }

    @Test
    fun `an operator that breaks the connection after some lists cannot skip the tip check on them`() {
        val probe = Rig(World().seal())
        val addrs = Sample.receive(60).filter { probe.spreader.primary(it).id == "op0" }.take(4)
        val w = World()
        addrs.forEach { w.pay(it, 1_000, 100) }
        fun breaking(): Behavior {
            var n = 0
            return Behavior { m, _, honest ->
                if (m == "blockchain.scripthash.listunspent" && n++ >= 1) Reply.Disconnect else Reply.Result(honest)
            }
        }
        val rig = Rig(w.seal(), mapOf(0 to breaking(), 1 to breaking(), 2 to breaking()), withChecker = false, spreadConfig = SpreadConfig(maxBuckets = 1))
        val pass = rig.engine.newPass()
        val report = pass.unspent(addrs, Purpose.ROUTINE, tipCheck = { true })
        val all = report.answers.values.flatten()
        assertTrue(all.none { it is UnspentAnswer.Listed }, "a list given before the break was kept without the tip check: $all")
        assertTrue(all.any { it is UnspentAnswer.Failed && it.reason == FailReason.STALE })
    }

    @Test
    fun `an operator that omits holds a deep wallet incomplete, never complete with coins missed, and blames nobody`() {
        val addrs = Sample.receive(200)
        val w = World()
        for (i in 0 until 50) w.pay(addrs[i], 1_000, 100)
        val omit = Behavior { m, _, honest ->
            if (m == "blockchain.scripthash.get_history" || m == "blockchain.scripthash.listunspent") Reply.Result("[]") else Reply.Result(honest)
        }
        val rig = Rig(w.seal(), mapOf(1 to omit), withChecker = false, operatorCount = 2)
        val scan = RestoreScan(rig.engine).scanChain { addrs[it] }
        assertFalse(scan.complete)
        assertTrue(scan.unproven)
        assertEquals(emptySet(), scan.disagreeing)
    }
}
