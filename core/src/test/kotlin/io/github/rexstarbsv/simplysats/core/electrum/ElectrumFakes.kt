// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.Merkle
import io.github.rexstarbsv.simplysats.core.Tx
import java.io.IOException
import java.net.SocketTimeoutException

/** A small chain: blocks of transactions that pay addresses, with true roots, histories and merkle branches. */
class World {
    class Mined(val raw: ByteArray, val txid: String, val height: Int, val outputs: List<Tx.Output>, val index: Int)

    private val pending = sortedMapOf<Int, MutableList<ByteArray>>()
    private var counter = 0L
    private val mined = LinkedHashMap<String, Mined>()
    private val blockLeaves = HashMap<Int, List<ByteArray>>()
    val roots = HashMap<Int, ByteArray>()

    private fun build(script: ByteArray, value: Long): ByteArray {
        val prev = Merkle.sha256d(("prev" + counter++).toByteArray())
        return Tx(1, listOf(Tx.Input(prev, 0, byteArrayOf(0x51), 0xffffffffL)), listOf(Tx.Output(value, script)), 0).serialize()
    }

    fun script(address: String) = Address.scriptForP2pkhAddress(address, Address.P2PKH_MAINNET)!!

    /** Queue a payment in the block at [height] (0 for the mempool). Call [seal] before use. */
    fun pay(address: String, sats: Long, height: Int): String {
        val raw = build(script(address), sats)
        pending.getOrPut(height) { ArrayList() } += raw
        return txidOf(raw)
    }

    fun txidOf(raw: ByteArray) = Hex.encode(Merkle.sha256d(raw).reversedArray())

    fun seal(): World {
        for ((h, txs) in pending) {
            val all = if (h > 0) txs + build(byteArrayOf(0x6a), 0) + build(byteArrayOf(0x6a, 0x01), 0) else txs
            val leaves = all.map { Merkle.sha256d(it) }
            if (h > 0) { blockLeaves[h] = leaves; roots[h] = Merkle.root(leaves)!! }
            all.forEachIndexed { i, raw ->
                val tx = Tx.parseExact(raw)
                mined[txidOf(raw)] = Mined(raw, txidOf(raw), h, tx.outputs, i)
            }
        }
        return this
    }

    fun raw(txid: String): ByteArray? = mined[txid]?.raw

    fun forScript(script: ByteArray): List<Mined> = mined.values.filter { m -> m.outputs.any { it.script.contentEquals(script) } }

    fun branch(txid: String): List<ByteArray> {
        val m = mined.getValue(txid)
        var level = blockLeaves.getValue(m.height)
        var i = m.index
        val out = ArrayList<ByteArray>()
        while (level.size > 1) {
            out += if (i xor 1 < level.size) level[i xor 1] else level[i]
            level = (level.indices step 2).map { k -> Merkle.sha256d(level[k] + level[if (k + 1 < level.size) k + 1 else k]) }
            i = i shr 1
        }
        return out
    }

    fun position(txid: String) = mined.getValue(txid).index

    fun mined(txid: String) = mined.getValue(txid)

    val allTxids: List<String> get() = mined.keys.toList()
}

/** The reference proof check the tests use in place of the real proof check: fold against our own roots, refuse 64 byte leaves. */
class TestChecker(private val roots: Map<Int, ByteArray>) : MerkleProofChecker {
    override fun check(rawTx: ByteArray, claim: MerkleClaim): ProofOutcome {
        if (rawTx.size == 64 || !Merkle.sha256d(rawTx).contentEquals(claim.txid)) return ProofOutcome.Invalid
        val root = roots[claim.height] ?: return ProofOutcome.NoHeader
        val folded = Merkle.fold(claim.txid, claim.position, claim.branch)
        return if (folded != null && folded.contentEquals(root)) ProofOutcome.Proven else ProofOutcome.Invalid
    }
}

sealed interface Reply {
    class Result(val json: String) : Reply
    class Raw(val bytes: ByteArray) : Reply
    class Error(val code: Int, val message: String = "x") : Reply
    class Delay(val ms: Long) : Reply
    data object Disconnect : Reply
}

/** Lets a test rewrite what an honest server would say. [honest] is the true JSON result. */
fun interface Behavior {
    fun apply(method: String, params: List<Any?>, honest: String): Reply

    companion object {
        val HONEST = Behavior { _, _, honest -> Reply.Result(honest) }
        fun only(method: String, f: (params: List<Any?>, honest: String) -> Reply) =
            Behavior { m, p, h -> if (m == method) f(p, h) else Reply.Result(h) }
    }
}

class FakeServer(val world: World, var behavior: Behavior = Behavior.HONEST) {
    fun honest(method: String, p: List<Any?>): String = when (method) {
        "server.version" -> """["FakeX 1.0","1.4"]"""
        "blockchain.scripthash.get_history" -> world.byScripthash(p[0] as String).joinToString(",", "[", "]") { m ->
            if (m.height > 0) """{"height":${m.height},"tx_hash":"${m.txid}"}""" else """{"height":0,"tx_hash":"${m.txid}","fee":100}"""
        }
        "blockchain.scripthash.listunspent" -> {
            val sh = p[0] as String
            world.byScripthash(sh).flatMap { m ->
                m.outputs.mapIndexedNotNull { i, o ->
                    if (Scripthash.ofScript(o.script) == sh) """{"height":${m.height},"tx_hash":"${m.txid}","tx_pos":$i,"value":${o.value}}""" else null
                }
            }.joinToString(",", "[", "]")
        }
        "blockchain.transaction.get" -> world.raw(p[0] as String)?.let { "\"${Hex.encode(it)}\"" } ?: "null"
        "blockchain.transaction.get_merkle" -> {
            val m = world.mined(p[0] as String)
            val br = world.branch(m.txid).joinToString(",", "[", "]") { "\"${Hex.encode(it.reversedArray())}\"" }
            """{"block_height":${m.height},"merkle":$br,"pos":${m.index}}"""
        }
        else -> "null"
    }

    fun handle(request: ByteArray, timeoutMs: Long, now: FakeClock): ByteArray {
        @Suppress("UNCHECKED_CAST")
        val req = Json.parse(request) as Map<String, Any?>
        val id = req["id"]
        val method = req["method"] as String
        @Suppress("UNCHECKED_CAST")
        val params = req["params"] as List<Any?>
        val honest = try { honest(method, params) } catch (e: NoSuchElementException) { return error(id, 2) }
        val reply = behavior.apply(method, params, honest)
        if (method == "blockchain.transaction.get" && reply is Reply.Result && reply.json == "null") return error(id, 2)
        return when (val r = reply) {
            is Reply.Result -> """{"jsonrpc":"2.0","id":$id,"result":${r.json}}""".toByteArray()
            is Reply.Raw -> r.bytes
            is Reply.Error -> error(id, r.code, r.message)
            is Reply.Delay -> {
                if (r.ms > timeoutMs) { now.ms += timeoutMs; throw SocketTimeoutException("timed out") }
                now.ms += r.ms
                """{"jsonrpc":"2.0","id":$id,"result":${honest}}""".toByteArray()
            }
            Reply.Disconnect -> throw IOException("connection closed")
        }
    }

    private fun error(id: Any?, code: Int, message: String = "x") =
        """{"jsonrpc":"2.0","id":$id,"error":{"code":$code,"message":${io.github.rexstarbsv.simplysats.core.JsonWriter.write(message)}}}""".toByteArray()
}

private fun World.byScripthash(sh: String): List<World.Mined> =
    allTxids.map { mined(it) }.filter { m -> m.outputs.any { Scripthash.ofScript(it.script) == sh } }

class FakeClock { var ms = 0L }

class Sent(val host: String, val circuit: Circuit, val bytes: ByteArray)

/** Records everything sent, by host and circuit, and serves each host from its own [FakeServer]. */
class FakeNet(val clock: FakeClock, private val servers: Map<String, FakeServer>) : ElectrumTransport {
    val sent = ArrayList<Sent>()
    val opened = ArrayList<Pair<String, Circuit>>()
    val openedAt = ArrayList<Long>()
    val unreachable = HashSet<String>()
    var maxRequests = Int.MAX_VALUE

    override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
        if (endpoint.host in unreachable) throw IOException("no route")
        opened += endpoint.host to circuit
        openedAt += clock.ms
        val server = servers[endpoint.host] ?: throw IOException("unknown host")
        return object : ElectrumConnection {
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                sent += Sent(endpoint.host, circuit, request.copyOf())
                if (sent.size > maxRequests) throw IOException("too many")
                return server.handle(request, timeoutMs, clock)
            }

            override fun close() {}
        }
    }
}
