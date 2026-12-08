// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/** The gap between two buckets is a real wait counted from the end of the one before, however long that bucket took. */
class BucketGapTest {

    private class Timed(val clock: FakeClock, val inner: ElectrumTransport, val roundTripMs: Long) : ElectrumTransport {
        val events = ArrayList<Triple<Long, String, String>>()
        override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
            val key = endpoint.host + "/" + circuit.token.take(6)
            events += Triple(clock.ms, "open", key)
            val c = inner.open(endpoint, circuit)
            return object : ElectrumConnection {
                override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                    clock.ms += roundTripMs
                    val r = c.exchange(request, timeoutMs, maxResponseBytes)
                    events += Triple(clock.ms, "done", key)
                    return r
                }
                override fun close() { events += Triple(clock.ms, "close", key) }
            }
        }
    }

    @Test
    fun `buckets that take longer than their planned gaps still wait a random gap after each other`() {
        val clock = FakeClock()
        val world = World().seal()
        val ops = listOf(Operator("a", listOf(Endpoint("a.invalid", 50002))), Operator("b", listOf(Endpoint("b.invalid", 50002))))
        val inner = FakeNet(clock, mapOf("a.invalid" to FakeServer(world), "b.invalid" to FakeServer(world)))
        val timed = Timed(clock, inner, 800)
        val spreader = Spreader(ops, Sample.SECRET, SpreadConfig(), Random(3))
        val engine = LookupEngine(timed, spreader, EngineConfig(withUnspent = false), { clock.ms }, { clock.ms += it }, Random(4))
        engine.lookup(Sample.receive(40) + Sample.change(24), Purpose.ROUTINE)
        val gaps = ArrayList<Long>()
        var lastEnd = -1L
        var lastKey = ""
        for ((t, what, key) in timed.events) {
            if (what == "open" && lastEnd >= 0 && key != lastKey) gaps += t - lastEnd
            if (what == "done") { lastEnd = t; lastKey = key }
        }
        assertTrue(gaps.size >= 6, "several bucket changes: $gaps")
        assertTrue(gaps.all { it in 400..4000 }, "every gap is a real wait of 0.4 to 4 seconds: $gaps")
        assertTrue(gaps.toSet().size > 1, "the gaps are random, not one value: $gaps")
    }

    @Test
    fun `the unspent round of a check waits the same gaps`() {
        val clock = FakeClock()
        val world = World().seal()
        val ops = List(3) { Operator("op$it", listOf(Endpoint("op$it.invalid", 50002))) }
        val inner = FakeNet(clock, ops.associate { it.endpoints[0].host to FakeServer(world) })
        val timed = Timed(clock, inner, 800)
        val spreader = Spreader(ops, Sample.SECRET, SpreadConfig(), Random(3))
        val engine = LookupEngine(timed, spreader, EngineConfig(), { clock.ms }, { clock.ms += it }, Random(4))
        val pass = engine.newPass()
        pass.unspent(Sample.receive(60), Purpose.PRE_SPEND)
        pass.close()
        val gaps = ArrayList<Long>()
        var lastEnd = -1L
        var lastKey = ""
        for ((t, what, key) in timed.events) {
            if (what == "open" && lastEnd >= 0 && key != lastKey) gaps += t - lastEnd
            if (what == "done") { lastEnd = t; lastKey = key }
        }
        assertTrue(gaps.isNotEmpty())
        assertTrue(gaps.all { it in 400..4000 }, "$gaps")
    }
}
