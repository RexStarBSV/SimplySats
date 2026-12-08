// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Base58
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SpreaderTest {
    private fun ops(n: Int) = List(n) { Operator("op$it", listOf(Endpoint("op$it.invalid", 50002))) }

    private fun randomAddresses(seed: Long, n: Int): List<String> {
        val r = Random(seed)
        return List(n) { Base58.encodeCheck(byteArrayOf(0) + ByteArray(20).also(r::nextBytes)) }
    }

    private fun secret(seed: Int) = ByteArray(32) { (it * 7 + seed).toByte() }

    @Test
    fun assignment_for_the_sample_wallet_is_fixed() {
        val s = Spreader(listOf("a", "b", "c").map { Operator("builtin-$it", listOf(Endpoint("electrum-$it.invalid", 50002))) }, Sample.SECRET, random = Random(1))
        val got = Sample.receive(20).joinToString(" ") { s.ranked(it).take(2).joinToString(">") { o -> o.id.removePrefix("builtin-") } }
        assertEquals(EXPECTED, got)
    }

    @Test
    fun reporters_covering_every_operator_use_the_plain_rank_rule() {
        val s = Spreader(ops(2), secret(1), random = Random(1))
        val addrs = randomAddresses(3, 40)
        val both = setOf("op0", "op1")
        for (p in listOf(Purpose.PRE_SPEND, Purpose.SECOND_SOURCE)) {
            val got = s.plan(addrs, p, 1) { both }.batches.flatMap { b -> b.addresses.map { it to b.operator.id } }
            assertEquals(addrs.size, got.size)
            for ((a, o) in got) assertEquals(s.ranked(a)[1].id, o)
        }
        val one = s.plan(addrs, Purpose.PRE_SPEND, 1) { a -> setOf(s.primary(a).id) }.batches.flatMap { b -> b.addresses.map { it to b.operator.id } }
        for ((a, o) in one) assertNotEquals(s.primary(a).id, o)
    }

    @Test
    fun assignment_is_stable() {
        val addrs = randomAddresses(1, 500)
        val a = Spreader(ops(3), secret(1), random = Random(1))
        val b = Spreader(ops(3).reversed(), secret(1), random = Random(99))
        for (x in addrs) {
            assertEquals(a.primary(x).id, a.primary(x).id)
            assertEquals(a.primary(x).id, b.primary(x).id)
            assertEquals(a.ranked(x).map { it.id }, b.ranked(x).map { it.id })
        }
    }

    @Test
    fun assignment_is_balanced() {
        for (n in 2..5) {
            for (seed in 1..3) {
                val s = Spreader(ops(n), secret(seed), random = Random(1))
                val counts = randomAddresses(seed.toLong(), 6000).groupingBy { s.primary(it).id }.eachCount()
                assertEquals(n, counts.size)
                val want = 6000.0 / n
                for (c in counts.values) assertTrue(c > want * 0.88 && c < want * 1.12, "n=$n seed=$seed counts=$counts")
            }
        }
    }

    @Test
    fun assignment_depends_on_the_secret() {
        val addrs = randomAddresses(2, 3000)
        val a = Spreader(ops(3), secret(1), random = Random(1))
        val b = Spreader(ops(3), secret(2), random = Random(1))
        val same = addrs.count { a.primary(it).id == b.primary(it).id }
        assertTrue(same in 800..1200, "same=$same")
        val bit = secret(1).also { it[31] = (it[31].toInt() xor 1).toByte() }
        val c = Spreader(ops(3), bit, random = Random(1))
        assertTrue(addrs.count { a.primary(it).id == c.primary(it).id } in 800..1200)
    }

    @Test
    fun an_observer_without_the_secret_cannot_rebuild_the_grouping() {
        val addrs = randomAddresses(3, 3000)
        val ids = ops(3).map { it.id }
        val s = Spreader(ops(3), secret(5), random = Random(1))
        val guesses = listOf<(String) -> Int>(
            { a -> Math.floorMod(a.hashCode(), 3) },
            { a -> Math.floorMod(java.security.MessageDigest.getInstance("SHA-256").digest(a.toByteArray())[0].toInt(), 3) },
            { a -> Math.floorMod(Address.scriptForP2pkhAddress(a, 0)!![5].toInt(), 3) },
        )
        for (g in guesses) {
            val hit = addrs.count { ids[g(it)] == s.primary(it).id }
            assertTrue(hit in 800..1200, "hit=$hit")
        }
    }

    @Test
    fun the_second_operator_is_always_another_one() {
        val s = Spreader(ops(4), secret(1), random = Random(1))
        for (x in randomAddresses(4, 1000)) {
            val r = s.ranked(x)
            assertEquals(4, r.map { it.id }.toSet().size)
            assertNotEquals(r[0].id, r[1].id)
        }
    }

    @Test
    fun adding_an_operator_moves_only_what_the_new_one_takes() {
        val addrs = randomAddresses(5, 4000)
        val before = Spreader(ops(3), secret(1), random = Random(1))
        val after = Spreader(ops(4), secret(1), random = Random(1))
        var moved = 0
        for (x in addrs) {
            val a = before.primary(x).id
            val b = after.primary(x).id
            if (a != b) { moved++; assertEquals("op3", b) }
        }
        assertTrue(moved in 800..1200, "moved=$moved")
    }

    @Test
    fun routine_gives_each_address_to_one_operator_and_restore_to_two() {
        val addrs = randomAddresses(6, 90)
        val s = Spreader(ops(3), secret(1), random = Random(1))
        fun seen(p: Plan) = p.batches.flatMap { b -> b.addresses.map { it to b.operator.id } }
        val routine = seen(s.plan(addrs, Purpose.ROUTINE))
        assertEquals(90, routine.size)
        assertEquals(90, routine.map { it.first }.toSet().size)
        for ((a, o) in routine) assertEquals(s.primary(a).id, o)
        val restore = seen(s.plan(addrs, Purpose.RESTORE)).groupBy({ it.first }, { it.second })
        for ((a, o) in restore) assertEquals(s.ranked(a).take(2).map { it.id }.toSet(), o.toSet())
        assertTrue(restore.values.all { it.size == 2 })
        for (p in listOf(Purpose.PRE_SPEND, Purpose.SECOND_SOURCE)) {
            for ((a, o) in seen(s.plan(addrs, p))) assertEquals(s.ranked(a)[1].id, o)
        }
    }

    @Test
    fun a_second_operator_is_required_or_it_fails_loud() {
        val s = Spreader(ops(1), secret(1), random = Random(1))
        s.plan(randomAddresses(1, 5), Purpose.ROUTINE)
        for (p in listOf(Purpose.RESTORE, Purpose.PRE_SPEND, Purpose.SECOND_SOURCE)) {
            assertFailsWith<NotEnoughOperators> { s.plan(randomAddresses(1, 5), p) }
        }
    }

    @Test
    fun buckets_have_their_own_circuits_and_random_spaced_starts() {
        val addrs = randomAddresses(7, 120)
        val cfg = SpreadConfig(maxBuckets = 4, minGapMs = 400, maxGapMs = 4000)
        var everUnsorted = false
        for (seed in 1..20) {
            val s = Spreader(ops(3), secret(1), cfg, Random(seed.toLong()))
            val plan = s.plan(addrs, Purpose.ROUTINE)
            assertTrue(plan.batches.size in 3..12)
            for (op in plan.batches.groupBy { it.operator.id }.values) assertTrue(op.size <= 4)
            val tokens = plan.batches.map { it.circuit.token }
            assertEquals(tokens.size, tokens.toSet().size)
            assertTrue(tokens.all { it.length == 32 })
            assertTrue(plan.batches.all { it.circuit.traffic == Traffic.LOOKUP })
            assertTrue(plan.batches.all { it.gapMs in 400..4000 })
            for (b in plan.batches) if (b.addresses != b.addresses.sortedBy { addrs.indexOf(it) }) everUnsorted = true
        }
        assertTrue(everUnsorted)
        val p1 = Spreader(ops(3), secret(1), cfg, Random(1)).plan(addrs, Purpose.ROUTINE)
        val p2 = Spreader(ops(3), secret(1), cfg, Random(2)).plan(addrs, Purpose.ROUTINE)
        assertNotEquals(p1.batches.map { it.circuit.token }, p2.batches.map { it.circuit.token })
    }

    @Test
    fun two_passes_give_the_same_buckets_whatever_the_list_size() {
        val addrs = randomAddresses(9, 120)
        val s = Spreader(ops(3), secret(1), random = Random(1))
        fun groups(list: List<String>, seed: Long) = Spreader(ops(3), secret(1), random = Random(seed))
            .plan(list, Purpose.ROUTINE).batches.map { b -> b.operator.id to b.addresses.toSet() }.toSet()
        assertEquals(groups(addrs, 1), groups(addrs, 2))
        val sub = groups(addrs.take(30), 3)
        val full = groups(addrs, 4)
        for ((op, set) in sub) assertTrue(full.any { (o, f) -> o == op && f.containsAll(set) }, "a smaller list regrouped the addresses")
        assertTrue(s.plan(addrs, Purpose.ROUTINE).batches.size <= 12)
    }

    @Test
    fun each_traffic_kind_has_its_own_credential_space() {
        val addrs = randomAddresses(8, 40)
        val s = Spreader(ops(3), secret(1), random = Random(3))
        val all = Purpose.entries.flatMap { p -> s.plan(addrs, p).batches.map { it.circuit } }
        assertEquals(all.size, all.map { it.token }.toSet().size)
        assertEquals(Purpose.entries.map { it.traffic }.toSet().size, 5)
        // broadcast circuits are made by the broadcaster, never by a lookup purpose
        assertEquals(Traffic.entries.toSet() - Traffic.BROADCAST, Purpose.entries.map { it.traffic }.toSet())
        for (p in Purpose.entries) assertTrue(s.plan(addrs, p).batches.all { it.circuit.traffic == p.traffic })
    }

    @Test
    fun the_sweep_purposes_ask_every_operator_or_two_on_circuits_of_their_own_kind() {
        val addrs = randomAddresses(8, 12)
        val s = Spreader(ops(3), secret(1), random = Random(4))
        val key = s.plan(addrs, Purpose.SWEEP_KEY)
        for (a in addrs) assertEquals(setOf("op0", "op1", "op2"), key.batches.filter { a in it.addresses }.map { it.operator.id }.toSet())
        val imported = s.plan(addrs, Purpose.SWEEP_IMPORT)
        for (a in addrs) {
            assertEquals(s.ranked(a).take(2).map { it.id }.toSet(), imported.batches.filter { a in it.addresses }.map { it.operator.id }.toSet())
        }
        assertTrue((key.batches + imported.batches).all { it.circuit.traffic == Traffic.SWEEP })
        // one operator is enough for a paper key and for an import, unlike a restore
        val one = Spreader(ops(1), secret(1), random = Random(5))
        assertEquals(1, one.plan(addrs, Purpose.SWEEP_KEY).batches.map { it.operator.id }.toSet().size)
        assertEquals(1, one.plan(addrs, Purpose.SWEEP_IMPORT).batches.map { it.operator.id }.toSet().size)
        assertFailsWith<NotEnoughOperators> { one.plan(addrs, Purpose.RESTORE) }
    }

    @Test
    fun caps_defer_and_never_overflow_to_another_operator() {
        val addrs = randomAddresses(9, 300)
        val s = Spreader(ops(3), secret(1), SpreadConfig(maxAddressesPerOperatorPerPass = 50), Random(1))
        val plan = s.plan(addrs, Purpose.ROUTINE)
        for ((_, bs) in plan.batches.groupBy { it.operator.id }) assertEquals(50, bs.sumOf { it.addresses.size })
        assertEquals(150, plan.deferred.size)
        for (d in plan.deferred) assertEquals(s.primary(d.address).id, d.operatorId)
    }

    @Test
    fun bad_setups_are_refused() {
        assertFailsWith<IllegalArgumentException> { Spreader(emptyList(), secret(1)) }
        assertFailsWith<IllegalArgumentException> { Spreader(ops(2) + ops(1), secret(1)) }
        assertFailsWith<IllegalArgumentException> { Spreader(ops(2), ByteArray(15)) }
        assertFailsWith<IllegalArgumentException> { Endpoint("a b", 1) }
        assertFailsWith<IllegalArgumentException> { Endpoint("host", 0) }
        assertFailsWith<IllegalArgumentException> { Operator("x", emptyList()) }
        assertTrue(Endpoint("abcdefghijklmnop.onion", 50001, tls = false).onion)
        val built = BuiltInOperators.mainnet
        assertTrue(built.size >= 2, "restore and the pre-spend check need two operators at the least")
        assertEquals(built.size, built.map { it.id }.toSet().size)
        assertTrue(built.all { it.builtIn })
        assertTrue(built.none { o -> o.endpoints.any { it.host.endsWith(".invalid") || it.host.endsWith(".example") } })
        assertTrue(built.all { o -> o.endpoints.all { it.tls || it.onion } }, "clearnet endpoints are TLS only")
        assertEquals(built.flatMap { o -> o.endpoints.map { it.host } }.size, built.flatMap { o -> o.endpoints.map { it.host } }.toSet().size)
    }

    private companion object {
        const val EXPECTED = "b>a c>a a>b c>a b>a a>b b>c b>c c>b b>a b>a a>c b>c a>c c>a a>b b>c c>b a>c c>b"
    }
}
