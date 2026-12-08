// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Hex
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Every way a server can lie or fail, and what the engine does with it: catch it, or abstain. Never believe it. */
class LyingServersTest {
    private fun world(): Triple<World, String, String> {
        val w = World()
        val a = Sample.receive(30)
        val t = w.pay(a[0], 50_000, 100)
        w.pay(a[0], 7_000, 0)
        w.pay(a[1], 9_000, 101)
        w.pay(a[2], 1_000, 102)
        return Triple(w.seal(), a[0], t)
    }

    private fun failure(r: LookupReport, address: String): FailReason =
        (r.answers.getValue(address).single() as OperatorAnswer.Failed).reason

    private fun answered(r: LookupReport, address: String) = r.answers.getValue(address).single() as OperatorAnswer.Answered

    private val oneBucket = SpreadConfig(maxBuckets = 1)

    private fun rigFor(w: World, address: String, b: Behavior, withChecker: Boolean = true, spread: SpreadConfig = SpreadConfig()): Pair<Rig, Int> {
        val probe = Rig(w)
        val i = probe.operators.indexOfFirst { it.id == probe.spreader.primary(address).id }
        return Rig(w, mapOf(i to b), withChecker, spreadConfig = spread) to i
    }

    @Test
    fun an_honest_server_gives_proven_and_reported_states() {
        val (w, addr, txid) = world()
        val r = Rig(w).engine.lookup(listOf(addr), Purpose.ROUTINE)
        assertTrue(r.complete)
        val a = answered(r, addr)
        assertEquals(2, a.history.size)
        val states = a.deposits.associateBy { it.txid }
        assertTrue(states.getValue(txid) is DepositState.Proven)
        val mem = a.deposits.single { it !== states[txid] }
        assertTrue(mem is DepositState.Reported && mem.why == ReportedWhy.UNCONFIRMED)
        assertEquals(1, a.unspent.count { it.height == 100 })
    }

    @Test
    fun a_header_we_do_not_hold_keeps_a_deposit_reported() {
        val (w, addr, txid) = world()
        val rig = Rig(w)
        val noHeaders = LookupEngine(rig.net, rig.spreader, EngineConfig(), { rig.clock.ms }, { rig.clock.ms += it }, Random(1), TestChecker(emptyMap()))
        val d = answered(noHeaders.lookup(listOf(addr), Purpose.ROUTINE), addr).deposits.first { it.txid == txid }
        assertTrue(d is DepositState.Reported && d.why == ReportedWhy.NO_HEADER)
    }

    @Test
    fun an_invented_history_line_with_no_transaction_is_never_proven() {
        val (w, addr, _) = world()
        val invented = "ab".repeat(32)
        val (rig, _) = rigFor(w, addr, Behavior.only("blockchain.scripthash.get_history") { _, honest ->
            Reply.Result(honest.dropLast(1) + """,{"height":100,"tx_hash":"$invented"}]""")
        })
        val a = answered(rig.engine.lookup(listOf(addr), Purpose.ROUTINE), addr)
        val d = a.deposits.first { it.txid == invented }
        assertTrue(d is DepositState.Reported && d.why == ReportedWhy.UNAVAILABLE)
        assertTrue(a.deposits.none { it.txid == invented && it is DepositState.Proven })
    }

    @Test
    fun an_invented_transaction_with_made_up_bytes_flags_the_server() {
        val (w, addr, _) = world()
        val invented = "ab".repeat(32)
        val someRaw = w.raw(w.allTxids.first())!!
        val (rig, i) = rigFor(w, addr, Behavior { m, p, honest ->
            when {
                m == "blockchain.scripthash.get_history" -> Reply.Result(honest.dropLast(1) + """,{"height":100,"tx_hash":"$invented"}]""")
                m == "blockchain.transaction.get" && p[0] == invented -> Reply.Result("\"${Hex.encode(someRaw)}\"")
                else -> Reply.Result(honest)
            }
        })
        val r = rig.engine.lookup(listOf(addr), Purpose.ROUTINE)
        assertEquals(FailReason.FORGED, failure(r, addr))
        assertEquals(setOf("op$i"), r.flagged)
        assertFalse(r.complete)
    }

    @Test
    fun a_real_but_unrelated_transaction_is_not_a_deposit() {
        val (w, addr, _) = world()
        val other = w.allTxids.first { t -> w.mined(t).outputs.none { it.script.contentEquals(w.script(addr)) } }
        val h = w.mined(other).height
        val (rig, _) = rigFor(w, addr, Behavior.only("blockchain.scripthash.get_history") { _, honest ->
            Reply.Result(honest.dropLast(1) + """,{"height":$h,"tx_hash":"$other"}]""")
        })
        val a = answered(rig.engine.lookup(listOf(addr), Purpose.ROUTINE), addr)
        assertTrue(a.deposits.first { it.txid == other } is DepositState.NotPaying)
        assertTrue(a.deposits.none { it.txid == other && (it is DepositState.Proven || it is DepositState.Reported) })
    }

    @Test
    fun a_forged_merkle_branch_is_caught_and_the_server_flagged() {
        val (w, addr, _) = world()
        val forgers = listOf<(String) -> String>(
            { honest -> honest.replaceFirst(Regex("\"merkle\":\\[\"[0-9a-f]"), "\"merkle\":[\"0") },
            { honest -> honest.replace(Regex("\"pos\":(\\d+)")) { "\"pos\":${(it.groupValues[1].toInt() xor 1)}" } },
            { honest -> honest.replace(Regex("\"merkle\":\\[[^\\]]*\\]"), "\"merkle\":[]").replace(Regex("\"pos\":\\d+"), "\"pos\":0") },
        )
        for (f in forgers) {
            val (rig, i) = rigFor(w, addr, Behavior.only("blockchain.transaction.get_merkle") { _, honest -> Reply.Result(f(honest)) })
            val r = rig.engine.lookup(listOf(addr), Purpose.ROUTINE)
            assertEquals(FailReason.FORGED, failure(r, addr))
            assertEquals(setOf("op$i"), r.flagged)
        }
    }

    @Test
    fun a_merkle_reply_for_another_height_is_refused() {
        val (w, addr, _) = world()
        val (rig, _) = rigFor(w, addr, Behavior.only("blockchain.transaction.get_merkle") { _, honest ->
            Reply.Result(honest.replace("\"block_height\":100", "\"block_height\":101"))
        })
        val r = rig.engine.lookup(listOf(addr), Purpose.ROUTINE)
        assertEquals(FailReason.FORGED, failure(r, addr))
        assertEquals(1, r.flagged.size)
    }

    @Test
    fun a_sixty_four_byte_leaf_never_proves() {
        val checker = TestChecker(mapOf(5 to ByteArray(32)))
        val raw = ByteArray(64) { 1 }
        val claim = MerkleClaim(io.github.rexstarbsv.simplysats.core.Merkle.sha256d(raw), 5, 0, emptyList())
        assertEquals(ProofOutcome.Invalid, checker.check(raw, claim))
    }

    @Test
    fun an_inflated_unspent_value_is_caught() {
        val (w, addr, _) = world()
        val (rig, i) = rigFor(w, addr, Behavior.only("blockchain.scripthash.listunspent") { _, honest ->
            Reply.Result(honest.replace("\"value\":50000", "\"value\":50001"))
        })
        val r = rig.engine.lookup(listOf(addr), Purpose.ROUTINE)
        assertEquals(FailReason.FORGED, failure(r, addr))
        assertEquals(setOf("op$i"), r.flagged)
    }

    @Test
    fun an_unspent_coin_that_is_not_in_the_history_is_inconsistent() {
        val (w, addr, txid) = world()
        val (rig, _) = rigFor(w, addr, Behavior.only("blockchain.scripthash.get_history") { _, honest ->
            Reply.Result(honest.replace(""",{"height":100,"tx_hash":"$txid"}""", "").also { check(it != honest) })
        }, withChecker = false)
        assertEquals(FailReason.INCONSISTENT, failure(rig.engine.lookup(listOf(addr), Purpose.ROUTINE), addr))
    }

    @Test
    fun an_omitted_transaction_goes_unseen_by_one_operator_but_a_second_catches_it() {
        val (w, addr, txid) = world()
        val omit = Behavior { m, _, honest ->
            when (m) {
                "blockchain.scripthash.get_history", "blockchain.scripthash.listunspent" -> Reply.Result("[]")
                else -> Reply.Result(honest)
            }
        }
        val probe = Rig(w)
        val first = probe.spreader.ranked(addr)[0].id.removePrefix("op").toInt()
        val second = probe.spreader.ranked(addr)[1].id.removePrefix("op").toInt()
        val liar = Rig(w, mapOf(first to omit))
        val routine = liar.engine.lookup(listOf(addr), Purpose.ROUTINE)
        assertTrue(routine.complete)
        assertFalse(routine.merged(addr).used)

        val restore = liar.engine.lookup(listOf(addr), Purpose.RESTORE)
        assertTrue(restore.complete)
        assertTrue(restore.merged(addr).used)
        assertTrue(txid in restore.merged(addr).txids)
        assertEquals(setOf("op$first"), restore.merged(addr).omitted.keys)

        val check = liar.engine.lookup(listOf(addr), Purpose.PRE_SPEND)
        assertEquals(second.toString(), check.answers.getValue(addr).single().operatorId.removePrefix("op"))
        assertTrue(routine.merged(addr, check).used)
        assertEquals(setOf("op$first"), routine.merged(addr, check).omitted.keys)
    }

    @Test
    fun a_restore_scan_with_one_lying_operator_still_finds_every_used_address() {
        val w = World()
        val addrs = Sample.receive(80)
        val withOp1 = addrs.indices.filter { i -> Rig(World().seal()).spreader.ranked(addrs[i]).take(2).any { it.id == "op1" } }
        val first = withOp1[0]
        val last = withOp1.first { it in first + 5..first + 19 }
        w.pay(addrs[first], 1000, 100)
        w.pay(addrs[last], 1000, 100)
        w.seal()
        val omitAll = Behavior { m, _, honest ->
            if (m == "blockchain.scripthash.get_history" || m == "blockchain.scripthash.listunspent") Reply.Result("[]") else Reply.Result(honest)
        }
        val rig = Rig(w, mapOf(1 to omitAll), withChecker = false)
        val scan = RestoreScan(rig.engine, tip = { 100 + LAG_BLOCKS }).scanChain { addrs[it] }
        assertTrue(scan.complete)
        assertEquals(last, scan.lastUsed)
        assertEquals(last + 21, scan.scanned)
        assertEquals(setOf("op1"), scan.disagreeing)
    }

    @Test
    fun a_restore_scan_stops_incomplete_when_an_operator_is_down() {
        val w = World()
        val addrs = Sample.receive(80)
        w.pay(addrs[2], 1000, 100)
        w.seal()
        val rig = Rig(w, withChecker = false)
        rig.net.unreachable += "op2.invalid"
        val scan = RestoreScan(rig.engine).scanChain { addrs[it] }
        assertFalse(scan.complete)
    }

    private val malformed = listOf(
        "garbage", "", "{", "null", "[]", """{"jsonrpc":"2.0","id":1,"result":"x"}""", """{"jsonrpc":"2.0","id":99,"result":[]}""",
        """{"jsonrpc":"2.0","id":1,"result":[{"height":1}]}""", """{"id":1,"result":[]}{"id":2,"result":[]}""",
    )

    @Test
    fun malformed_json_is_never_believed_and_ends_the_connection() {
        val (w, addr, _) = world()
        for (body in malformed) {
            val addrs = Sample.receive(30).filter { Rig(w).spreader.primary(it).id == Rig(w).spreader.primary(addr).id }.take(4)
            val (rig, i) = rigFor(w, addrs[0], Behavior.only("blockchain.scripthash.get_history") { _, _ -> Reply.Raw(body.toByteArray()) }, spread = oneBucket)
            val r = rig.engine.lookup(addrs, Purpose.ROUTINE)
            assertFalse(r.complete, body)
            for (a in addrs) assertEquals(FailReason.MALFORMED, failure(r, a), body)
            assertEquals(setOf("op$i"), r.flagged)
            assertEquals(1, rig.net.sent.count { it.host == "op$i.invalid" && String(it.bytes).contains("get_history") }, body)
        }
    }

    @Test
    fun a_slow_server_times_out_and_the_pass_is_incomplete() {
        val (w, addr, _) = world()
        val (rig, _) = rigFor(w, addr, Behavior.only("blockchain.scripthash.get_history") { _, _ -> Reply.Delay(10 * 60_000) })
        val r = rig.engine.lookup(listOf(addr), Purpose.ROUTINE)
        assertEquals(FailReason.TIMEOUT, failure(r, addr))
        assertFalse(r.complete)
        assertTrue(r.flagged.isEmpty())
    }

    @Test
    fun a_server_that_drips_past_the_pass_deadline_ends_the_pass() {
        val (w, _, _) = world()
        val addrs = Sample.receive(30).filter { Rig(w).spreader.primary(it).id == "op0" }.take(6)
        val cfg = EngineConfig(passDeadlineMs = 30_000)
        val rig = Rig(w, mapOf(0 to Behavior { _, _, h -> Reply.Delay(19_000) }), engineConfig = cfg)
        val r = rig.engine.lookup(addrs, Purpose.ROUTINE)
        assertFalse(r.complete)
        assertTrue(r.answers.values.flatten().any { it is OperatorAnswer.Failed && it.reason == FailReason.DEADLINE })
    }

    @Test
    fun a_server_that_disconnects_mid_batch_loses_only_the_rest() {
        val (w, _, _) = world()
        val addrs = Sample.receive(30).filter { Rig(w).spreader.primary(it).id == "op0" }.take(4)
        var calls = 0
        val rig = Rig(w, mapOf(0 to Behavior { m, _, h ->
            if (m == "blockchain.scripthash.get_history" && ++calls == 2) Reply.Disconnect else Reply.Result(h)
        }), withChecker = false, spreadConfig = oneBucket)
        val r = rig.engine.lookup(addrs, Purpose.ROUTINE)
        assertFalse(r.complete)
        val outcomes = addrs.map { a -> r.answers.getValue(a).single() }
        assertEquals(1, outcomes.count { it is OperatorAnswer.Answered })
        assertTrue(outcomes.any { it is OperatorAnswer.Failed && it.reason == FailReason.UNREACHABLE })
        assertTrue(r.flagged.isEmpty())
    }

    @Test
    fun an_unreachable_operator_fails_all_its_addresses_without_a_guess() {
        val (w, addr, _) = world()
        val rig = Rig(w)
        rig.net.unreachable += rig.spreader.primary(addr).endpoints[0].host
        val r = rig.engine.lookup(listOf(addr), Purpose.ROUTINE)
        assertEquals(FailReason.UNREACHABLE, failure(r, addr))
        assertFalse(r.complete)
    }

    @Test
    fun a_server_that_floods_history_has_its_unspent_list_read_instead_and_the_address_is_used() {
        val (w, addr, txid) = world()
        val flood = (0 until 20_000).joinToString(",", "[", "]") { """{"height":1,"tx_hash":"${"%064x".format(it)}"}""" }
        val (rig, _) = rigFor(w, addr, Behavior.only("blockchain.scripthash.get_history") { _, _ -> Reply.Result(flood) })
        val report = rig.engine.lookup(listOf(addr), Purpose.ROUTINE)
        val busy = report.answers.getValue(addr).single() as OperatorAnswer.Busy
        assertEquals(BusyWhy.LISTED, busy.why)
        assertTrue(txid in busy.unspent!!.map { it.txid })
        assertTrue(report.complete)
        assertTrue(report.merged(addr).used)
    }

    @Test
    fun a_server_that_floods_both_lists_has_the_address_named_busy_and_the_bucket_goes_on() {
        val (w, addr, _) = world()
        val flood = (0 until 20_000).joinToString(",", "[", "]") { """{"height":1,"tx_hash":"${"%064x".format(it)}"}""" }
        val floodUnspent = (0 until 20_000).joinToString(",", "[", "]") { """{"height":1,"tx_hash":"${"%064x".format(it)}","tx_pos":0,"value":1}""" }
        val sh = Scripthash.ofScript(w.script(addr))
        val (rig, _) = rigFor(w, addr, Behavior { m, p, honest ->
            when {
                m == "blockchain.scripthash.get_history" && p[0] == sh -> Reply.Result(flood)
                m == "blockchain.scripthash.listunspent" && p[0] == sh -> Reply.Result(floodUnspent)
                else -> Reply.Result(honest)
            }
        }, spread = oneBucket)
        val other = Sample.receive(30).first { it != addr && rig.spreader.primary(it).id == rig.spreader.primary(addr).id }
        val report = rig.engine.lookup(listOf(addr, other), Purpose.ROUTINE)
        val busy = report.answers.getValue(addr).single() as OperatorAnswer.Busy
        assertEquals(BusyWhy.BOTH_TOO_LONG, busy.why)
        assertEquals(null, busy.unspent)
        assertTrue(report.answers.getValue(other).single() is OperatorAnswer.Answered, "the address after it in the same bucket was read")
    }

    @Test
    fun a_server_that_refuses_one_address_costs_only_that_address() {
        val (w, _, _) = world()
        val addrs = Sample.receive(30).filter { Rig(w).spreader.primary(it).id == "op0" }.take(3)
        var n = 0
        val rig = Rig(w, mapOf(0 to Behavior { m, _, h ->
            if (m == "blockchain.scripthash.get_history" && ++n == 2) Reply.Error(1) else Reply.Result(h)
        }), withChecker = false)
        val r = rig.engine.lookup(addrs, Purpose.ROUTINE)
        assertFalse(r.complete)
        assertEquals(2, r.answers.values.flatten().count { it is OperatorAnswer.Answered })
        assertEquals(1, r.answers.values.flatten().count { it is OperatorAnswer.Failed && it.reason == FailReason.REFUSED })
    }

    @Test
    fun rate_limits_hold_back_a_busy_operator() {
        val (w, _, _) = world()
        val addrs = Sample.receive(60).filter { Rig(w).spreader.primary(it).id == "op0" }.take(12)
        val cfg = EngineConfig(rateMaxRequests = 5, rateWindowMs = 10_000, jitterMinMs = 0, jitterMaxMs = 0)
        val rig = Rig(w, engineConfig = cfg, withChecker = false)
        val t0 = rig.clock.ms
        assertTrue(rig.engine.lookup(addrs, Purpose.ROUTINE).complete)
        val stamps = rig.net.sent.map { it }.size
        assertTrue(stamps > 12)
        assertTrue(rig.clock.ms - t0 >= 10_000)
    }

    @Test
    fun a_request_cap_ends_the_pass_incomplete() {
        val (w, _, _) = world()
        val addrs = Sample.receive(60).filter { Rig(w).spreader.primary(it).id == "op0" }.take(10)
        val rig = Rig(w, engineConfig = EngineConfig(maxRequestsPerOperatorPerPass = 6), withChecker = false)
        val r = rig.engine.lookup(addrs, Purpose.ROUTINE)
        assertFalse(r.complete)
        assertTrue(rig.net.sent.size <= 6 + 4)
        assertNotNull(r.answers.values.flatten().firstOrNull { it is OperatorAnswer.Failed && it.reason == FailReason.LIMIT })
    }

    @Test
    fun a_bad_address_is_refused_before_any_byte_is_sent() {
        val (w, _, _) = world()
        val rig = Rig(w)
        val bad = "n" + Sample.receive(1)[0].drop(1)
        kotlin.test.assertFailsWith<IllegalArgumentException> { rig.engine.lookup(Sample.receive(3) + bad, Purpose.ROUTINE) }
        assertTrue(rig.net.sent.isEmpty() && rig.net.opened.isEmpty())
    }
}
