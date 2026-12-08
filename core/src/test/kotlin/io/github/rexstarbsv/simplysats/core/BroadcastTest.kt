// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy
import io.github.rexstarbsv.simplysats.core.bridge.BroadcastExtra
import io.github.rexstarbsv.simplysats.core.electrum.Circuit
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumClient
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport
import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.Traffic
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Broadcast through the ElectrumX sources, against fake operators: which operators are asked, on what circuits, and
 * what each kind of answer means (taken, already known, rejected, unclear, not understood, unreachable).
 */
class BroadcastTest {

    private val rawHex = "01000000021111111111111111111111111111111111111111111111111111111111111111000000000100ffffffff222222" +
        "22222222222222222222222222222222222222222222222222222222220300000003515253feffffff02e803000000000000" +
        "1976a914abababababababababababababababababababab88ac000000000001000007006a047465737420a10700"
    private val tx = txFromHex(rawHex)
    private val coins = listOf(ExtendedFormat.Coin(5000, Hex.decode("76a914" + "cd".repeat(20) + "88ac")),
                               ExtendedFormat.Coin(2_100_000_000_000_000, Hex.decode("51")))
    private val txid = tx.txidHex()

    /** What a fake operator does with one request: the reply line, or an exception for a lost connection. */
    private fun interface Host { fun handle(id: Any?, method: String, params: List<Any?>): ByteArray }

    private class Net(val hosts: Map<String, Host>) : ElectrumTransport {
        val opened = ArrayList<Pair<String, Circuit>>()
        val broadcasts = ArrayList<Pair<String, String>>()
        val unreachable = HashSet<String>()
        val blocked = HashSet<String>()
        val pinMismatched = HashSet<String>()

        override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
            if (endpoint.host in blocked) throw Transport.EgressBlocked("the route is not allowed")
            if (endpoint.host in pinMismatched) throw Transport.PinMismatch("test")
            if (endpoint.host in unreachable) throw IOException("no route")
            opened += endpoint.host to circuit
            val host = hosts.getValue(endpoint.host)
            return object : ElectrumConnection {
                override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                    @Suppress("UNCHECKED_CAST")
                    val req = Json.parse(request) as Map<String, Any?>
                    val method = req["method"] as String
                    @Suppress("UNCHECKED_CAST")
                    val params = req["params"] as List<Any?>
                    if (method == "blockchain.transaction.broadcast") broadcasts += endpoint.host to (params[0] as String)
                    return if (method == "server.version") result(req["id"], """["FakeX 1.0","1.4"]""") else host.handle(req["id"], method, params)
                }

                override fun close() {}
            }
        }
    }

    private companion object {
        fun result(id: Any?, json: String) = """{"jsonrpc":"2.0","id":$id,"result":$json}""".toByteArray()
        fun error(id: Any?, code: Int, message: String) =
            """{"jsonrpc":"2.0","id":$id,"error":{"code":$code,"message":${JsonWriter.write(message)}}}""".toByteArray()
        const val SEED = 11L
    }

    private fun answering(f: (id: Any?) -> ByteArray) = Host { id, _, _ -> f(id) }
    private val takes = answering { id -> result(id, "\"$txid\"") }
    private fun refuses(code: Int, message: String) = answering { id -> error(id, code, message) }
    private val lost = Host { _, _, _ -> throw IOException("connection closed") }

    private val ops = listOf("opA", "opB", "opC").map { Operator(it, listOf(Endpoint("$it.invalid", 50002))) }

    /** The order [Broadcaster] draws its operators in for [SEED]. */
    private val order = ops.shuffled(Random(SEED)).map { it.id }

    private fun net(vararg hosts: Pair<String, Host>) = Net(hosts.associate { (id, h) -> "$id.invalid" to h })
    private fun ungated(net: Net, operators: List<Operator> = ops) =
        Broadcaster(net, operators, Random(SEED), ElectrumClient.Limits()) { _, _ -> }

    private fun allTake() = net(*ops.map { it.id to takes }.toTypedArray())

    @Test
    fun `two different operators are sent the transaction, each on a broadcast circuit of its own`() {
        val n = allTake()
        val sent = ungated(n).send(tx, coins)
        assertEquals(Broadcaster.Sent(txid, order.take(2), Broadcaster.ACCEPTED, everyAnswerTaken = true), sent)
        assertTrue(sent.judgedByNetwork)
        assertEquals(order.take(2).map { "$it.invalid" }, n.broadcasts.map { it.first })
        assertTrue(n.broadcasts.all { it.second == rawHex })
        assertEquals(2, n.opened.size)
        assertTrue(n.opened.all { it.second.traffic == Traffic.BROADCAST })
        assertNotEquals(n.opened[0].second.token, n.opened[1].second.token)
        assertEquals(2, n.opened.map { it.first }.toSet().size)
    }

    private enum class Answer { ACCEPT, KNOWN, REJECT, ERROR, LOST, UNREACHABLE, BLOCKED }

    /** The three operators answer in the order they are drawn: [answers] by position. Returns the result, or the exception. */
    private fun threeOperators(vararg answers: Answer): Result<Broadcaster.Sent> {
        val n = Net(order.mapIndexed { i, id ->
            "$id.invalid" to when (answers[i]) {
                Answer.ACCEPT -> takes
                Answer.KNOWN -> refuses(1, "txn-already-known")
                Answer.REJECT -> refuses(1, "bad-txns-nonfinal")
                Answer.ERROR -> refuses(99, "busy")
                Answer.LOST, Answer.UNREACHABLE, Answer.BLOCKED -> lost
            }
        }.toMap())
        order.forEachIndexed { i, id ->
            if (answers[i] == Answer.UNREACHABLE) n.unreachable += "$id.invalid"
            if (answers[i] == Answer.BLOCKED) n.blocked += "$id.invalid"
        }
        return runCatching { ungated(n).send(tx, coins) }
    }

    @Test
    fun `everyAnswerTaken is true only when each operator asked accepted or already knew, whatever order they are drawn in`() {
        val k = Answer.KNOWN
        val a = Answer.ACCEPT
        // two takes end the round: the third operator is never asked, so its answer cannot count
        for ((answers, expected) in listOf(
            listOf(k, k, Answer.ERROR) to true,
            listOf(a, k, Answer.REJECT) to true,
            listOf(k, a, Answer.UNREACHABLE) to true,
            // a failure before or between the two takes
            listOf(Answer.UNREACHABLE, k, k) to false,
            listOf(Answer.LOST, k, k) to false,
            listOf(Answer.ERROR, k, k) to false,
            listOf(k, Answer.UNREACHABLE, k) to false,
            listOf(k, Answer.LOST, k) to false,
            listOf(k, Answer.ERROR, k) to false,
            listOf(k, Answer.BLOCKED, k) to false,
            // a rejection after one take is not an exception, but it is not a taken answer
            listOf(k, Answer.REJECT, k) to false,
            listOf(a, Answer.REJECT, a) to false,
            listOf(a, Answer.REJECT, k) to false,
        )) {
            val sent = threeOperators(*answers.toTypedArray()).getOrElse { throw AssertionError("$answers: $it") }
            assertEquals(expected, sent.everyAnswerTaken, "$answers")
            assertEquals(2, sent.via.size, "$answers")
            assertEquals(if (a in answers.take(2)) Broadcaster.ACCEPTED else Broadcaster.ALREADY_KNOWN, sent.status, "$answers")
        }
    }

    @Test
    fun `an endpoint whose certificate is not its pinned key stops the round counting as every answer taken, though the send goes on`() {
        val known = refuses(1, "txn-already-known")
        val two = listOf(Operator("opA", listOf(Endpoint("opA1.invalid", 50002), Endpoint("opA2.invalid", 50002))), Operator("opB", listOf(Endpoint("opB.invalid", 50002))))
        for (mismatch in listOf(true, false)) {
            val n = Net(mapOf("opA1.invalid" to known, "opA2.invalid" to known, "opB.invalid" to known))
            if (mismatch) n.pinMismatched += "opA1.invalid"
            val sent = ungated(n, two).send(tx, coins)
            assertEquals(2, sent.via.size)
            assertEquals(if (mismatch) setOf("opA") else emptySet(), sent.pinMismatch)
            assertEquals(!mismatch, sent.everyAnswerTaken, "mismatch=$mismatch")
        }
    }

    @Test
    fun `a rejection or an unclear answer before any take is not a Sent at all`() {
        val k = Answer.KNOWN
        assertTrue(threeOperators(Answer.REJECT, k, k).exceptionOrNull() is Broadcaster.Refused)
        assertTrue(threeOperators(Answer.ERROR, Answer.LOST, Answer.UNREACHABLE).exceptionOrNull() is Broadcaster.NotSent)
        assertTrue(threeOperators(Answer.BLOCKED, k, k).exceptionOrNull() is Broadcaster.NotSent, "a blocked route before any take stops the round")
    }

    @Test
    fun `an operator that says it already holds the transaction has taken it, never refused it`() {
        val known = listOf(
            "the transaction was rejected by network rules.\n\n257: txn-already-known\n[$rawHex]",
            "txn-already-in-mempool", "Transaction already in the mempool", "transaction already in block chain",
            "TXN-ALREADY-KNOWN", "tx already known",
        )
        for (message in known) {
            for (code in listOf(1, 2)) {
                val n = net(*ops.map { it.id to refuses(code, message) }.toTypedArray())
                val sent = ungated(n).send(tx, coins)
                assertEquals(Broadcaster.ALREADY_KNOWN, sent.status, message)
                assertTrue(!sent.judgedByNetwork, "a server may say so from its own store")
                assertEquals(2, sent.via.size)
            }
        }
        // One says known, the other accepted: the transaction counts as judged.
        val mixed = net(order[0] to refuses(1, "txn-already-known"), order[1] to takes, order[2] to takes)
        assertEquals(Broadcaster.ACCEPTED, ungated(mixed).send(tx, coins).status)
    }

    @Test
    fun `a rejection is final and the transaction is not sent on`() {
        for (message in listOf("bad-txns-inputs-missingorspent", "mempool min fee not met", "txn-mempool-conflict",
            "txn-already-known but conflicting: txn-mempool-conflict", "the transaction was rejected by network rules")) {
            for (code in listOf(1, 2)) {
                val n = net(*ops.map { it.id to refuses(code, message) }.toTypedArray())
                val e = assertFailsWith<Broadcaster.Refused>(message) { ungated(n).send(tx, coins) }
                assertEquals(order[0], e.by)
                assertEquals(1, n.broadcasts.size, "the second operator is not asked after a verdict")
            }
        }
    }

    @Test
    fun `a rejection after an operator took it does not undo it`() {
        val n = net(order[0] to takes, order[1] to refuses(1, "txn-mempool-conflict"), order[2] to takes)
        val sent = ungated(n).send(tx, coins)
        assertEquals(listOf(order[0], order[2]), sent.via)
    }

    @Test
    fun `an unclear answer may have gone out, and is said so when nobody else took it`() {
        val unclear = mapOf(
            "lost" to lost,
            "timeout" to Host { _, _, _ -> throw SocketTimeoutException("timed out") },
            "garbage" to answering { "not json".toByteArray() },
            "wrong id" to answering { _ -> result(99, "\"$txid\"") },
            "another txid" to answering { id -> result(id, "\"${"ff".repeat(32)}\"") },
            "no txid" to answering { id -> result(id, "null") },
            "internal error" to refuses(-32603, "internal error"),
            "odd code" to refuses(99, "who knows"),
            "parse error" to refuses(-32700, "parse error"),
            "invalid request" to refuses(-32600, "invalid request"),
            "unknown method" to refuses(-32601, "unknown method"),
            "invalid params" to refuses(-32602, "invalid params"),
        )
        for ((name, host) in unclear) {
            val n = net(*ops.map { it.id to host }.toTypedArray())
            val e = assertFailsWith<Broadcaster.NotSent>(name) { ungated(n).send(tx, coins) }
            assertTrue(e.mayHaveGoneOut, name)
            assertTrue("may have gone out" in e.message!!, name)
            assertEquals(3, n.broadcasts.size, "every operator is tried when none took it ($name)")
            // Another operator then takes it: sent.
            val some = net(order[0] to host, order[1] to takes, order[2] to takes)
            assertEquals(listOf(order[1], order[2]), ungated(some).send(tx, coins).via, name)
        }
    }

    @Test
    fun `a verdict after an unclear answer is said as may have gone out`() {
        val n = net(order[0] to lost, order[1] to refuses(1, "bad-txns-inputs-missingorspent"), order[2] to lost)
        val e = assertFailsWith<Broadcaster.NotSent> { ungated(n).send(tx, coins) }
        assertTrue(e.mayHaveGoneOut)
    }

    @Test
    fun `an operator that cannot be reached was given nothing`() {
        val down = allTake().also { it.unreachable += "${order[0]}.invalid" }
        assertEquals(listOf(order[1], order[2]), ungated(down).send(tx, coins).via)
        // Nobody reachable: not sent, and nothing may hold it.
        val none = allTake().also { n -> ops.forEach { n.unreachable += "${it.id}.invalid" } }
        val e = assertFailsWith<Broadcaster.NotSent> { ungated(none).send(tx, coins) }
        assertTrue(!e.mayHaveGoneOut)
        // One operator that took it and one that cannot be reached: sent, by one.
        val one = net(order[0] to takes, order[1] to refuses(-32601, "x"), order[2] to refuses(-32601, "x"))
        assertEquals(listOf(order[0]), ungated(one).send(tx, coins).via)
    }

    @Test
    fun `two different operators are needed`() {
        val n = allTake()
        val e = assertFailsWith<Broadcaster.NotSent> { ungated(n, ops.take(1)).send(tx, coins) }
        assertTrue(!e.mayHaveGoneOut)
        assertEquals(0, n.opened.size)
        val same = listOf(ops[0], Operator("opA", listOf(Endpoint("other.invalid", 50002))))
        assertFailsWith<Broadcaster.NotSent> { ungated(n, same).send(tx, coins) }
        assertEquals(0, n.opened.size)
    }

    @Test
    fun `a route the policy refuses stops everything and says nothing may be out`() {
        val blocked = object : ElectrumTransport {
            var calls = 0
            override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
                calls++
                throw Transport.EgressBlocked("Tor is not running")
            }
        }
        val e = assertFailsWith<Broadcaster.NotSent> { Broadcaster(blocked, ops, Random(SEED), ElectrumClient.Limits()) { _, _ -> }.send(tx, coins) }
        assertTrue(!e.mayHaveGoneOut)
        assertEquals(1, blocked.calls, "a blocked route is not tried again on the next operator")
    }

    @Test
    fun `what a server says reaches an error as one short line of plain text`() {
        val message = "fee too low\n12:00:00 INFO Tor: READY ‮" + "x".repeat(100_000)
        val n = net(*ops.map { it.id to refuses(1, message) }.toTypedArray())
        val e = assertFailsWith<Broadcaster.Refused> { ungated(n).send(tx, coins) }
        assertTrue(e.reason.startsWith("fee too low 12:00:00 INFO Tor: READY ?xxx"), e.reason)
        assertTrue(e.message!!.length < 300, "${e.message!!.length} characters")
        assertTrue(e.message!!.all { it in ' '..'~' }, "a character outside printable ASCII")
        assertEquals("a b ? c", Broadcaster.said("a\r\n\tb ‮ c"))
        assertEquals(Broadcaster.MAX_SAID + 3, Broadcaster.said("y".repeat(1000))!!.length)
        assertEquals(null, Broadcaster.said(" \n "))
        assertEquals(null, Broadcaster.said(null))
    }

    @Test
    fun `the phone's own check runs before any operator is contacted`() {
        val n = allTake()
        val unsigned = tx
        val real = Broadcaster(n, ops, Random(SEED))
        assertFailsWith<PreBroadcast.Refused> { real.send(unsigned, coins) }
        assertEquals(0, n.opened.size)
    }

    // ---- the user's relay bridge: an extra route, never instead, never a judge

    private fun withBridge(n: Net, answer: () -> BridgeBroadcast?, asked: MutableList<Pair<String, String>> = ArrayList()): Broadcaster =
        ungated(n).also { b -> b.extra = BroadcastExtra { raw, id -> asked += raw to id; answer() } }

    @Test
    fun `the transaction also goes to the bridge, and both operators are still sent it`() {
        val n = allTake()
        val asked = ArrayList<Pair<String, String>>()
        val sent = withBridge(n, { BridgeBroadcast.Accepted(4) }, asked).send(tx, coins)
        assertEquals(BridgeBroadcast.Accepted(4), sent.bridge)
        assertEquals(order.take(2), sent.via)
        assertEquals(order.take(2).map { "$it.invalid" }, n.broadcasts.map { it.first }, "the bridge did not take an operator's place")
        assertEquals(listOf(rawHex to txid), asked)
    }

    @Test
    fun `a bridge that fails, charges, answers nothing or throws changes nothing about the send`() {
        for (answer in listOf<() -> BridgeBroadcast?>(
            { BridgeBroadcast.Failed(BridgeWhy.TXID_MISMATCH, 200) }, { BridgeBroadcast.Charges }, { BridgeBroadcast.Failed(BridgeWhy.TIMEOUT) },
            { throw IllegalStateException("boom") },
        )) {
            val n = allTake()
            val sent = withBridge(n, answer).send(tx, coins)
            assertEquals(Broadcaster.ACCEPTED, sent.status)
            assertEquals(order.take(2), sent.via)
            assertEquals(2, n.broadcasts.size)
        }
        val n = allTake()
        assertEquals(null, withBridge(n, { null }).send(tx, coins).bridge)
        assertEquals(null, ungated(n).send(tx, coins).bridge, "no bridge set")
    }

    @Test
    fun `a verdict of the operators stands unless the bridge took it, and then it may have gone out`() {
        val n = net(*ops.map { it.id to refuses(1, "bad-txns-inputs-missingorspent") }.toTypedArray())
        for (answer in listOf<() -> BridgeBroadcast?>({ BridgeBroadcast.Failed(BridgeWhy.REFUSED, 500) }, { BridgeBroadcast.Charges }, { null })) {
            assertFailsWith<Broadcaster.Refused> { withBridge(n, answer).send(tx, coins) }
        }
        val e = assertFailsWith<Broadcaster.NotSent> { withBridge(n, { BridgeBroadcast.Accepted(1) }).send(tx, coins) }
        assertTrue(e.mayHaveGoneOut, e.message)
    }

    @Test
    fun `when only the bridge took it the send is may have gone out, never not sent`() {
        val n = allTake()
        ops.forEach { n.unreachable += "${it.id}.invalid" }
        val e = assertFailsWith<Broadcaster.NotSent> { withBridge(n, { BridgeBroadcast.Accepted(1) }).send(tx, coins) }
        assertTrue(e.mayHaveGoneOut, e.message)
        // and a bridge that did not take it leaves the plain answer
        val plain = assertFailsWith<Broadcaster.NotSent> { withBridge(n, { BridgeBroadcast.Failed(BridgeWhy.UNREACHABLE) }).send(tx, coins) }
        assertTrue(!plain.mayHaveGoneOut, plain.message)
        for (before in listOf(BridgeWhy.OFFLINE, BridgeWhy.NO_ROUTE)) {
            val none = assertFailsWith<Broadcaster.NotSent> { withBridge(n, { BridgeBroadcast.Failed(before) }).send(tx, coins) }
            assertTrue(!none.mayHaveGoneOut, "$before: the request never left")
        }
        // any other answer came after the bridge had the transaction, and it is untrusted
        val after = listOf<BridgeBroadcast>(BridgeBroadcast.Charges, BridgeBroadcast.Failed(BridgeWhy.REFUSED, 500),
            BridgeBroadcast.Failed(BridgeWhy.BAD_ANSWER), BridgeBroadcast.Failed(BridgeWhy.TXID_MISMATCH, 200), BridgeBroadcast.Failed(BridgeWhy.TIMEOUT))
        for (a in after) {
            val held = assertFailsWith<Broadcaster.NotSent> { withBridge(n, { a }).send(tx, coins) }
            assertTrue(held.mayHaveGoneOut, "$a: the bridge had the bytes")
        }
    }

    @Test
    fun `the bridge is not asked when the wallet's own check or the operator count stops the send`() {
        val asked = ArrayList<Pair<String, String>>()
        val n = allTake()
        val real = Broadcaster(n, ops, Random(SEED)).also { b -> b.extra = BroadcastExtra { raw, id -> asked += raw to id; null } }
        assertFailsWith<PreBroadcast.Refused> { real.send(tx, coins) }
        val one = ungated(n, ops.take(1)).also { b -> b.extra = BroadcastExtra { raw, id -> asked += raw to id; null } }
        assertFailsWith<Broadcaster.NotSent> { one.send(tx, coins) }
        assertTrue(asked.isEmpty())
    }
}
