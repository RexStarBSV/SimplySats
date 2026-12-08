// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.Circuit
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport
import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Base64

/** Marks the tests that need a local regtest node: they run only when `SIMPLYSATS_REGTEST` is set. */
interface RegtestNode

/**
 * A regtest node and the ElectrumX-protocol server in front of it, as the regtest tests reach them (see docs/reference/maintaining.md,
 * "Regtest tests"):
 *  - `SIMPLYSATS_REGTEST`: `host:port` of the ElectrumX-protocol endpoint (plain TCP, no TLS), e.g. `127.0.0.1:50001`.
 *  - `SIMPLYSATS_REGTEST_RPC`: the node's JSON-RPC URL with credentials, e.g. `http://user:pass@127.0.0.1:18332`.
 */
class RegtestRig {
    val endpointVar: String? = System.getenv("SIMPLYSATS_REGTEST")
    val rpcVar: String? = System.getenv("SIMPLYSATS_REGTEST_RPC")

    val configured: Boolean get() = !endpointVar.isNullOrBlank() && !rpcVar.isNullOrBlank()

    fun rpc(method: String, vararg params: Any): Any? {
        val url = URL(rpcVar!!)
        val auth = url.userInfo?.let { "Basic " + Base64.getEncoder().encodeToString(it.toByteArray()) }
        val clean = URL(url.protocol, url.host, url.port, url.file)
        val c = clean.openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 10_000
        c.readTimeout = 60_000
        auth?.let { c.setRequestProperty("Authorization", it) }
        c.setRequestProperty("Content-Type", "application/json")
        val list = params.joinToString(",", "[", "]") { if (it is String) "\"$it\"" else it.toString() }
        val body = """{"jsonrpc":"1.0","id":"t","method":"$method","params":$list}"""
        c.outputStream.use { it.write(body.toByteArray()) }
        val text = (if (c.responseCode in 200..299) c.inputStream else c.errorStream).use { it.readBytes().toString(Charsets.UTF_8) }
        val reply = JsonReader.parseObject(text)
        reply["error"]?.let { throw IOException("rpc $method: $it") }
        return reply["result"]
    }

    val host get() = endpointVar!!.substringBeforeLast(':')
    val port get() = endpointVar!!.substringAfterLast(':').toInt()

    /** The ElectrumX endpoint, reached directly: a regtest node is on this machine. */
    val direct = object : ElectrumTransport {
        override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection = line()
    }

    private fun line(): ElectrumConnection {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), 10_000)
        val inp = s.getInputStream()
        return object : ElectrumConnection {
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                s.soTimeout = timeoutMs.toInt()
                s.getOutputStream().write(request + byteArrayOf('\n'.code.toByte()))
                s.getOutputStream().flush()
                val out = ByteArrayOutputStream()
                while (true) {
                    val b = inp.read()
                    if (b < 0) throw IOException("the server closed the connection")
                    if (b == '\n'.code) return out.toByteArray()
                    out.write(b)
                    if (out.size() > maxResponseBytes) throw IOException("reply too long")
                }
            }

            override fun close() = s.close()
        }
    }

    /** The node's chain as a header feed, over the same endpoint (`blockchain.headers.subscribe`, `blockchain.block.headers`). */
    val headers = object : HeaderFeed {
        private var read = 0L
        override val bytesRead: Long get() = read

        private fun call(method: String, params: String): Map<*, *> = line().use { c ->
            c.exchange("""{"jsonrpc":"2.0","id":1,"method":"server.version","params":["simplysats-test","1.4"]}""".toByteArray(), 10_000, 100_000)
            val reply = c.exchange("""{"jsonrpc":"2.0","id":2,"method":"$method","params":$params}""".toByteArray(), 30_000, 8_000_000)
            read += reply.size
            JsonReader.parseObject(reply.toString(Charsets.UTF_8))["result"] as Map<*, *>
        }

        override fun tipHeight(): Int = (call("blockchain.headers.subscribe", "[]")["height"] as Long).toInt()

        override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> {
            val r = call("blockchain.block.headers", "[$start,$limit]")
            if ((r["count"] as Long) == 0L) throw IOException("no headers from $start")
            return RawHeaders.link(Hex.decode(r["hex"] as String), start, parentHash, limit)
        }
    }

    fun waitFor(what: String, seconds: Int = 60, step: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < end) {
            if (step()) return
            Thread.sleep(500)
        }
        throw AssertionError("gave up waiting for: $what")
    }

    /** What the node's wallet has received on [address], in satoshis; the node answers in coins, converted exactly. */
    fun receivedSats(address: String): Long {
        val coins = rpc("getreceivedbyaddress", address) as Number
        val exact = if (coins is Double) BigDecimal.valueOf(coins) else BigDecimal(coins.toString())
        return exact.setScale(8, RoundingMode.UNNECESSARY).movePointRight(8).longValueExact()
    }

    /** Mines [blocks] on the node, then waits until the ElectrumX server's own tip is the node's tip (it polls the node every 5 s). */
    fun mine(blocks: Int = 1, seconds: Int = 60): List<String> {
        val mined = (rpc("generate", blocks) as List<*>).map { it as String }
        val target = (rpc("getblockcount") as Number).toInt()
        var seen = -1
        val end = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < end) {
            seen = headers.tipHeight()
            if (seen == target) return mined
            Thread.sleep(250)
        }
        throw AssertionError("the server's tip is $seen, the node's is $target, after $seconds s")
    }
}
