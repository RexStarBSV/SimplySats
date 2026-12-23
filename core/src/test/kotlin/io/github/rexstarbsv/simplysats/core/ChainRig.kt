// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.Circuit
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumAddressSource
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport
import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.EngineConfig
import io.github.rexstarbsv.simplysats.core.electrum.FakeClock
import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.Purpose
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.Scripthash
import io.github.rexstarbsv.simplysats.core.electrum.SpreadConfig
import io.github.rexstarbsv.simplysats.core.electrum.Spreader
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.Random

/** One request an operator was sent. */
class Req(val host: String, val circuit: Circuit, val method: String, val params: List<Any?>) {
    val first: String? get() = params.firstOrNull() as? String
}

/**
 * ElectrumX servers over a [TestChain] and the transactions they have been shown ([add]): a history is every such
 * transaction that pays the script or spends a coin that did, at the height the chain the store holds gives it (0
 * for the mempool; a block a change of chain left behind puts its transactions back there); transactions and merkle
 * branches from the same. Every operator host serves the same chain. [lie] lets a test answer a request itself, to
 * make the servers lie or fail; [requests] records each one. The engine and the Tor-less transport run on a fake
 * clock, so nothing here waits.
 */
class ChainRig(val chain: TestChain, val operatorCount: Int = 3, val spreadConfig: SpreadConfig = SpreadConfig(), config: EngineConfig? = null,
               private val seed: Long = 5, hosts: List<String>? = null,
               /** The operators in use now, when a test changes them while it runs (the user's own servers). */
               private val liveOperators: (() -> List<Operator>)? = null,
               private val minSources: () -> Int = { 2 }) : AutoCloseable {
    private val known = Collections.synchronizedList(ArrayList<Tx>())
    val requests: MutableList<Req> = Collections.synchronizedList(ArrayList())
    val clock = FakeClock()

    /** A test's own answer for a request (method, params, host), or null for the server's. */
    @Volatile
    var lie: (String, List<Any?>, String) -> Reply? = { _, _, _ -> null }

    /** Per host: a request that makes this host's reply different, for a test of one lying operator. */
    val operators = List(operatorCount) { i -> Operator("op$i", listOf(Endpoint(hosts?.get(i) ?: "op$i.invalid", if (hosts == null) 50002 else 50001, hosts == null))) }
    val secret = ByteArray(32) { (it + 3).toByte() }
    val spreader = Spreader(operators, secret, spreadConfig, Random(seed))
    private val engineConfig = config ?: EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, rateMaxRequests = 1_000_000, passDeadlineMs = Long.MAX_VALUE / 4, withUnspent = false)

    /** An engine over [transport] (the real one, for the egress tests) spreading by [walletSecret]. */
    fun engineOver(transport: ElectrumTransport, walletSecret: ByteArray = secret, version: Int = Address.P2PKH_TESTNET): LookupEngine {
        // each engine its own streams, as the app's SecureRandom gives: engines made with one seed drew the same circuit tokens
        val n = engines.getAndIncrement()
        return LookupEngine(transport, Spreader(liveOperators ?: { operators }, walletSecret, spreadConfig, Random(seed + STREAM_STEP * n), minSources), engineConfig,
            { clock.ms }, { clock.ms += it }, Random(seed + 1 + STREAM_STEP * n), null, version)
    }

    private val engines = java.util.concurrent.atomic.AtomicLong()

    inner class RigNet : ElectrumTransport {
        @Volatile var down = false
        override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
            if (down) throw IOException("no route")
            return object : ElectrumConnection {
                override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray =
                    serve(endpoint.host, circuit, request, timeoutMs)

                override fun close() {}
            }
        }
    }

    val net = RigNet()
    val engine = engineOver(net)

    /** Serves this chain on [socket] as an ElectrumX server: one JSON line in, one line out, until the client closes. */
    fun serveSocket(host: String, socket: java.net.Socket) {
        val inp = socket.getInputStream()
        val out = socket.getOutputStream()
        val circuit = Circuit(io.github.rexstarbsv.simplysats.core.electrum.Traffic.LOOKUP, "socket")
        while (true) {
            val line = java.io.ByteArrayOutputStream()
            while (true) {
                val b = inp.read()
                if (b < 0) return
                if (b == '\n'.code) break
                line.write(b)
            }
            val reply = try { serve(host, circuit, line.toByteArray(), 10_000) } catch (e: IOException) { return }
            out.write(reply + byteArrayOf('\n'.code.toByte()))
            out.flush()
        }
    }

    fun source(purpose: Purpose = Purpose.ROUTINE): ElectrumAddressSource = ElectrumAddressSource(engine, purpose)

    fun add(vararg txs: Tx) { known.addAll(txs) }

    /** The servers forget these unmined transactions (dropped from every mempool). */
    fun drop(txids: Set<String>) { synchronized(known) { known.removeAll { it.txidHex() in txids } } }

    /** The transactions the servers have been shown or sent, in the order they came. */
    fun knownTxs(): List<Tx> = synchronized(known) { known.toList() }

    /** A broadcast is answered as taken but is not kept: the answer, if lost, was the only sign of it. */
    @Volatile
    var swallowBroadcast = false

    /** The honest server acts on the request before a lie replaces its answer: a lost answer to work that was done. */
    @Volatile
    var actBeforeLie = false

    /** Where [txid] is now: its height on the chain the store holds, or 0 if it is not in a block of it. */
    fun heightOf(txid: String): Int {
        val p = chain.placed[txid] ?: return 0
        return if (chain.store.header(p.height)?.hashHex() == p.header.hashHex()) p.height else 0
    }

    fun count(method: String) = requests.count { it.method == method }
    fun count(method: String, first: String) = requests.count { it.method == method && it.first == first }

    /** The scripthashes whose history was asked for, in the order asked. */
    fun historiesAsked(): List<String> = requests.filter { it.method == HISTORY }.map { it.first!! }

    override fun close() {}

    fun serve(host: String, circuit: Circuit, request: ByteArray, timeoutMs: Long): ByteArray {
        @Suppress("UNCHECKED_CAST")
        val req = Json.parse(request) as Map<String, Any?>
        val id = req["id"]
        val method = req["method"] as String
        @Suppress("UNCHECKED_CAST")
        val params = req["params"] as List<Any?>
        requests += Req(host, circuit, method, params)
        val reply = if (actBeforeLie) honest(method, params).let { done -> lie(method, params, host) ?: done }
        else lie(method, params, host) ?: honest(method, params)
        val bytes = when (reply) {
            is Reply.Result -> """{"jsonrpc":"2.0","id":$id,"result":${reply.json}}""".toByteArray()
            is Reply.Raw -> reply.bytes
            is Reply.Error -> error(id, reply.code, reply.message)
            is Reply.Delay -> throw SocketTimeoutException("timed out")
            Reply.Disconnect -> throw IOException("connection closed")
        }
        replyBytes.addAndGet(bytes.size + 1L)                              // the line end the transport strips
        return bytes
    }

    /** Every byte of every reply sent, line ends included. */
    val replyBytes = java.util.concurrent.atomic.AtomicLong()

    private fun error(id: Any?, code: Int, message: String = "x") =
        """{"jsonrpc":"2.0","id":$id,"error":{"code":$code,"message":${JsonWriter.write(message)}}}""".toByteArray()

    private fun honest(method: String, p: List<Any?>): Reply {
        val snapshot = synchronized(known) { known.toList() }
        val byId = snapshot.associateBy { it.txidHex() }
        return when (method) {
            "server.version" -> Reply.Result("""["FakeX 1.0","1.4"]""")
            HISTORY -> {
                val sh = p[0] as String
                val rows = snapshot.filter { tx ->
                    tx.outputs.any { Scripthash.ofScript(it.script) == sh } || tx.inputs.any { input ->
                        byId[Hex.encode(input.prevHash.reversedArray())]?.outputs?.getOrNull(input.prevIndex.toInt())
                            ?.let { Scripthash.ofScript(it.script) == sh } == true
                    }
                }
                Reply.Result(rows.joinToString(",", "[", "]") { """{"height":${heightOf(it.txidHex())},"tx_hash":"${it.txidHex()}"}""" })
            }
            UNSPENT -> {
                val sh = p[0] as String
                val spentNow = snapshot.flatMap { t -> t.inputs.map { Hex.encode(it.prevHash.reversedArray()) to it.prevIndex.toInt() } }.toSet()
                Reply.Result(snapshot.flatMap { tx ->
                    tx.outputs.mapIndexedNotNull { i, o ->
                        if (Scripthash.ofScript(o.script) == sh && (tx.txidHex() to i) !in spentNow)
                            """{"height":${heightOf(tx.txidHex())},"tx_hash":"${tx.txidHex()}","tx_pos":$i,"value":${o.value}}""" else null
                    }
                }.joinToString(",", "[", "]"))
            }
            BROADCAST -> {
                val tx = txFromHex(p[0] as String)
                val taken = snapshot.flatMap { t -> t.inputs.map { Hex.encode(it.prevHash.reversedArray()) to it.prevIndex } }.toSet()
                when {
                    byId.containsKey(tx.txidHex()) -> Reply.Error(1, "257: txn-already-known")
                    tx.inputs.any { (Hex.encode(it.prevHash.reversedArray()) to it.prevIndex) in taken } -> Reply.Error(1, "txn-mempool-conflict")
                    swallowBroadcast -> Reply.Result("\"${tx.txidHex()}\"")
                    else -> { known.add(tx); Reply.Result("\"${tx.txidHex()}\"") }
                }
            }
            "blockchain.headers.subscribe" ->
                Reply.Result("""{"height":${chain.store.tipHeight},"hex":"${Hex.encode(chain.store.tip.raw)}"}""")
            "blockchain.block.headers" -> {
                val start = (p[0] as Long).toInt()
                val count = (p[1] as Long).toInt()
                val raws = (start until start + count).mapNotNull { chain.store.header(it)?.raw }
                Reply.Result("""{"count":${raws.size},"hex":"${raws.joinToString("") { Hex.encode(it) }}","max":2016}""")
            }
            "blockchain.transaction.get" -> byId[p[0] as String]?.let { Reply.Result("\"${it.toHex()}\"") } ?: Reply.Error(2)
            "blockchain.transaction.get_merkle" -> {
                val txid = p[0] as String
                val h = (p[1] as Long).toInt()
                val placed = chain.placed[txid]
                if (placed == null || heightOf(txid) != h) return Reply.Error(2)
                Reply.Result(merkleJson(txid))
            }
            else -> Reply.Error(2)
        }
    }

    /** The merkle reply for a mined [txid] as it was placed (even if a change of chain has left it behind); [tweak] may bend the branch. */
    fun merkleJson(txid: String, tweak: (MutableList<String>) -> Unit = {}): String {
        val placed = chain.placed.getValue(txid)
        var i = placed.index
        val branch = placed.levels.dropLast(1).map { level ->
            val sibling = level.getOrNull(i xor 1) ?: level[i]
            i = i shr 1
            Hex.encode(sibling.reversedArray())
        }.toMutableList()
        tweak(branch)
        return """{"block_height":${placed.height},"merkle":${branch.joinToString(",", "[", "]") { "\"$it\"" }},"pos":${placed.index}}"""
    }

    companion object {
        private const val STREAM_STEP = 7919L
        const val HISTORY = "blockchain.scripthash.get_history"
        const val UNSPENT = "blockchain.scripthash.listunspent"
        const val BROADCAST = "blockchain.transaction.broadcast"
        const val TX = "blockchain.transaction.get"
        const val MERKLE = "blockchain.transaction.get_merkle"
        const val HEADERS = "blockchain.block.headers"

        fun scripthashOf(script: ByteArray) = Scripthash.ofScript(script)
    }
}
