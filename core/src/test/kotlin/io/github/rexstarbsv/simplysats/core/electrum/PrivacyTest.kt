// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Base58
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrivacyTest {
    private fun contains(hay: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > hay.size) return false
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    private fun run(): Pair<Rig, Map<String, Set<String>>> {
        val w = World()
        val recv = Sample.receive(30)
        val chg = Sample.change(30)
        w.pay(recv[0], 1000, 100)
        w.pay(recv[4], 1000, 100)
        w.pay(chg[1], 1000, 101)
        w.seal()
        val rig = Rig(w)
        val all = recv + chg
        val byScripthash = all.associateBy { Scripthash.ofAddress(it) }
        rig.engine.lookup(all, Purpose.ROUTINE)
        rig.engine.lookup(all, Purpose.RESTORE)
        rig.engine.lookup(recv.take(10), Purpose.PRE_SPEND)
        rig.engine.lookup(all, Purpose.SECOND_SOURCE)
        rig.engine.lookup(recv.take(2), Purpose.SWEEP_KEY)
        rig.engine.lookup(all.take(12), Purpose.SWEEP_IMPORT)
        return rig to byScripthash.mapValues { setOf(it.value) }
    }

    @Test
    fun no_request_byte_holds_xpub_material_or_the_wallet_secret() {
        val (rig, _) = run()
        assertTrue(rig.net.sent.size > 100)
        val raw = Base58.decodeCheck(Sample.xpub)
        assertEquals(78, raw.size)
        val needles = listOf(
            Sample.xpub.toByteArray(), raw, raw.copyOfRange(13, 45), raw.copyOfRange(45, 78), Sample.account.pubKey,
            Sample.SECRET, Sample.WORDS.toByteArray(), "xpub".toByteArray(), "xprv".toByteArray(), "abandon".toByteArray(),
        ).flatMap { n -> listOf(n, Hex.encode(n).toByteArray(), Hex.encode(n).uppercase().toByteArray()) }
        val addresses = (Sample.receive(30) + Sample.change(30)).map { it.toByteArray() }
        for (s in rig.net.sent) {
            for (n in needles) assertFalse(contains(s.bytes, n))
            for (a in addresses) assertFalse(contains(s.bytes, a))
        }
    }

    @Test
    fun every_request_is_one_of_the_five_methods_with_hash_arguments_only() {
        val (rig, _) = run()
        val methods = setOf(
            "server.version", "blockchain.scripthash.get_history", "blockchain.scripthash.listunspent",
            "blockchain.transaction.get", "blockchain.transaction.get_merkle",
        )
        for (s in rig.net.sent) {
            @Suppress("UNCHECKED_CAST")
            val req = Json.parse(s.bytes) as Map<String, Any?>
            assertEquals(setOf("jsonrpc", "id", "method", "params"), req.keys)
            assertTrue(req["method"] in methods)
            @Suppress("UNCHECKED_CAST")
            val params = req["params"] as List<Any?>
            if (req["method"] == "server.version") assertEquals(listOf("electrum/4.5.8", "1.4"), params)
            else assertTrue(params.first().let { it is String && Regex("[0-9a-f]{64}").matches(it) })
        }
    }

    @Test
    fun an_operator_is_only_asked_about_its_own_addresses() {
        val (rig, byHash) = run()
        val perHost = HashMap<String, MutableSet<String>>()
        for (s in rig.net.sent) {
            @Suppress("UNCHECKED_CAST")
            val req = Json.parse(s.bytes) as Map<String, Any?>
            val method = req["method"] as String
            if (!method.startsWith("blockchain.scripthash.")) continue
            val sh = (req["params"] as List<*>)[0] as String
            val address = byHash.getValue(sh).single()
            val rank = rig.spreader.ranked(address).map { "${it.id}.invalid" }
            val allowed = when (s.circuit.traffic) {
                Traffic.LOOKUP -> rank.take(1)
                Traffic.RESTORE -> rank.take(2)
                Traffic.PRE_SPEND, Traffic.SECOND_SOURCE -> rank.drop(1).take(1)
                Traffic.BROADCAST -> emptyList()
                Traffic.SWEEP -> rank
            }
            assertTrue(s.host in allowed, "operator asked about an address it was not assigned")
            perHost.getOrPut("${s.circuit.traffic}/${s.host}") { HashSet() } += sh
        }
        val routine = perHost.filterKeys { it.startsWith("LOOKUP/") }
        assertEquals(3, routine.size)
        assertEquals(60, routine.values.sumOf { it.size })
        for (v in routine.values) assertTrue(v.size in 10..30)
        val restore = perHost.filterKeys { it.startsWith("RESTORE/") }
        assertEquals(120, restore.values.sumOf { it.size })
        for (v in restore.values) assertTrue(v.size in 30..50)
    }

    @Test
    fun each_bucket_has_its_own_circuit_and_no_circuit_serves_two_traffic_kinds_or_operators() {
        val (rig, _) = run()
        val tokens = rig.net.opened.map { it.second.token }
        assertEquals(tokens.size, tokens.toSet().size)
        val byToken = rig.net.sent.groupBy { it.circuit.token }
        for ((_, l) in byToken) {
            assertEquals(1, l.map { it.host }.toSet().size)
            assertEquals(1, l.map { it.circuit.traffic }.toSet().size)
        }
        val lookupKinds = Traffic.entries - Traffic.BROADCAST
        assertEquals(lookupKinds.toSet(), rig.net.opened.map { it.second.traffic }.toSet())
        for (traffic in lookupKinds) {
            val these = rig.net.opened.filter { it.second.traffic == traffic }.map { it.second.token }.toSet()
            val others = rig.net.opened.filter { it.second.traffic != traffic }.map { it.second.token }.toSet()
            assertTrue(these.none { it in others })
        }
    }

    @Test
    fun lookups_are_spread_in_time_with_random_pauses() {
        val (rig, _) = run()
        val starts = rig.net.openedAt
        assertTrue(starts.size > 12)
        val spread = starts.max() - starts.min()
        assertTrue(spread > 10_000, "all lookups ran in one burst")
        assertTrue(rig.sleeps.all { it >= 0 })
        assertTrue(rig.sleeps.toSet().size > 20, "pauses are not varied")
        val perConn = rig.net.sent.groupBy { it.circuit.token }
        assertTrue(perConn.values.all { it.size >= 2 })
    }

    @Test
    fun error_text_never_holds_a_host_an_address_or_a_txid() {
        val w = World()
        val a = Sample.receive(3)
        val txid = w.pay(a[0], 1000, 100)
        w.seal()
        val rig = Rig(w, mapOf(0 to Behavior { _, _, _ -> Reply.Raw("""{"id":1,"result":"${a[0]} $txid op0.invalid"}""".toByteArray()) }, 1 to Behavior { _, _, _ -> Reply.Raw("x".toByteArray()) }))
        val seen = ArrayList<String>()
        for (x in a) {
            val r = rig.engine.lookup(listOf(x), Purpose.ROUTINE)
            seen += r.answers.values.flatten().map { it.toString() } + r.flagged
            r.answers.values.flatten().filterIsInstance<OperatorAnswer.Failed>().forEach { seen += it.reason.name }
        }
        for (t in seen) assertFalse(t.contains(a[0]) || t.contains(txid) || t.contains(".invalid"))
    }
}
